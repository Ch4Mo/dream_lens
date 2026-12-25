package com.dreamlens.finder.ui

import android.Manifest
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.hardware.display.DisplayManager
import android.opengl.GLSurfaceView
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.ImageProxy
import com.dreamlens.finder.camera.CameraController
import com.dreamlens.finder.camera.DepthEstimator
import com.dreamlens.finder.core.DepthScale
import com.dreamlens.finder.core.Framing
import com.dreamlens.finder.core.LENSES
import com.dreamlens.finder.core.Optics
import com.dreamlens.finder.core.dilateMax
import com.dreamlens.finder.render.FinderRenderer
import com.dreamlens.finder.render.RenderState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

class MainActivity : ComponentActivity() {
    private lateinit var settings: Settings
    private lateinit var renderer: FinderRenderer
    private lateinit var surface: GLSurfaceView
    private lateinit var hud: OverlayView
    private lateinit var ring: FocusRingView
    private lateinit var camera: CameraController

    private val lensButtons = mutableListOf<Button>()
    private lateinit var modeButton: Button
    private lateinit var monochromeButton: Button
    private lateinit var apertureText: TextView
    private lateinit var distanceButton: Button
    private lateinit var infoText: TextView

    private val handler = Handler(Looper.getMainLooper())
    private val depthExecutor = Executors.newSingleThreadExecutor()
    private val depthBusy = AtomicBoolean(false)

    @Volatile
    private var depthEstimator: DepthEstimator? = null

    private val depthScale = DepthScale()

    /** Point de mesure en coordonnées 0..1 de l'image caméra. */
    @Volatile
    private var anchorX = 0.5f

    @Volatile
    private var anchorY = 0.5f

    /** Distance saisie à la main, en dioptries ; remplace l'autofocus tant qu'elle est définie. */
    private var manualSubject: Double? = null

    /** Format grand côté / petit côté des images de la caméra. */
    @Volatile
    private var frameAspect = 4.0 / 3.0
    private var framing = Framing(1.0, 1.0, 1.0)
    private var cameraStarted = false

    private val portrait get() = resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT

    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startCamera() else infoText.text = "Sans accès à la caméra, pas de viseur."
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) {
            display?.let { camera.setRotation(it.rotation) }
        }
    }

    private val refresh = object : Runnable {
        override fun run() {
            update()
            handler.postDelayed(this, 250)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        settings = Settings(this)
        renderer = FinderRenderer(assets, DepthEstimator.SIZE)
        surface = GLSurfaceView(this).apply {
            setEGLContextClientVersion(3)
            setRenderer(renderer)
            renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
        }
        hud = OverlayView(this).apply { onTapView = ::measureAt }
        ring = FocusRingView(this).apply {
            onChange = {
                settings.focus = it
                update()
            }
        }
        camera = CameraController(this, ::onFrame, onReady = ::update, onError = { infoText.text = it })
        setContentView(buildLayout())
        ring.minFocusM = LENSES[settings.lensIndex].minFocusM
        ring.disparity = settings.focus.coerceIn(0.0, 1.0 / ring.minFocusM)

        depthExecutor.execute {
            try {
                depthEstimator = DepthEstimator(this)
            } catch (e: Exception) {
                Log.e(TAG, "Modèle de profondeur", e)
                runOnUiThread { toast("Profondeur indisponible : pas de simulation du flou.") }
            }
        }

        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else {
            permission.launch(Manifest.permission.CAMERA)
        }
    }

    private fun startCamera() {
        cameraStarted = true
        camera.start(display?.rotation ?: 0)
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
        surface.onResume()
        getSystemService(DisplayManager::class.java).registerDisplayListener(displayListener, handler)
        handler.post(refresh)
    }

    override fun onPause() {
        handler.removeCallbacks(refresh)
        getSystemService(DisplayManager::class.java).unregisterDisplayListener(displayListener)
        surface.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        if (cameraStarted) camera.shutdown()
        depthExecutor.execute { depthEstimator?.close() }
        depthExecutor.shutdown()
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    private fun hideSystemBars() {
        window.insetsController?.let {
            it.hide(WindowInsets.Type.systemBars())
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    /** Fil d'analyse de la caméra. */
    private fun onFrame(image: ImageProxy) {
        val plane = image.planes[0]
        frameAspect = maxOf(image.width, image.height).toDouble() / minOf(image.width, image.height)
        renderer.submitFrame(plane.buffer, image.width, image.height, plane.rowStride)
        surface.requestRender()

        val estimator = depthEstimator ?: return
        if (!depthBusy.compareAndSet(false, true)) return
        // La réduction se fait ici, tant que l'image est valide ; l'inférence à côté.
        estimator.prepare(plane.buffer, image.width, image.height, plane.rowStride)
        infer(estimator)
    }

    private fun infer(estimator: DepthEstimator) {
        depthExecutor.execute {
            try {
                val values = estimator.estimate()
                val anchor = relativeAt(values, anchorX, anchorY)
                // Léger débord du premier plan : la carte du réseau s'arrête souvent en deçà du contour.
                renderer.submitDepth(
                    dilateMax(values, DepthEstimator.SIZE, 1),
                    dilateMax(values, DepthEstimator.SIZE, 8),
                )
                runOnUiThread {
                    // Sans autofocus sur ce téléphone, on suppose le centre à la distance de la bague.
                    // Sinon, tant qu'il cherche, on garde l'échelle précédente.
                    val known = subjectDisparity()
                        ?: ring.disparity.takeIf { camera.calibration == CameraController.Calibration.NONE }
                    known?.let { depthScale.update(anchor, it) }
                    renderer.setDepthScale((depthScale.scale ?: 0.0).toFloat())
                    surface.requestRender()
                }
            } catch (e: Exception) {
                Log.e(TAG, "Inférence", e)
            } finally {
                depthBusy.set(false)
            }
        }
    }

    /** Médiane d'un petit carré autour du point de mesure. */
    private fun relativeAt(values: FloatArray, x: Float, y: Float): Double {
        val size = DepthEstimator.SIZE
        val px = (x * size).toInt()
        val py = (y * size).toInt()
        val window = ArrayList<Float>(81)
        for (j in py - 4..py + 4) for (i in px - 4..px + 4) {
            window.add(values[j.coerceIn(0, size - 1) * size + i.coerceIn(0, size - 1)])
        }
        window.sort()
        return window[window.size / 2].toDouble()
    }

    private fun subjectDisparity(): Double? =
        manualSubject ?: camera.reportedDisparity?.let { settings.correction.apply(it) }

    private val resetMeasurePoint = Runnable {
        anchorX = 0.5f
        anchorY = 0.5f
        hud.measurePoint = null
    }

    private fun measureAt(u: Float, v: Float) {
        val x = 0.5f + (u - 0.5f) * renderer.state.cropX
        val y = 0.5f + (v - 0.5f) * renderer.state.cropY
        if (x !in 0f..1f || y !in 0f..1f) return
        anchorX = x
        anchorY = y
        manualSubject = null
        depthScale.reset()
        hud.measurePoint = u to v
        display?.let { camera.focusAt(it, x, y) }
        handler.removeCallbacks(resetMeasurePoint)
        handler.postDelayed(resetMeasurePoint, CameraController.FOCUS_HOLD_SECONDS * 1000)
        update()
    }

    /** Recalcule le cadrage, les textes et l'état du rendu. */
    private fun update() {
        val lensIndex = settings.lensIndex
        val lens = LENSES[lensIndex]
        val aperture = lens.apertures[settings.aperture(lensIndex)]
        val focus = ring.disparity
        val photo = settings.photo

        val filmLong = Optics.filmHalfTan(Optics.FRAME_LONG_MM, lens.focalMm, focus)
        val filmShort = Optics.filmHalfTan(Optics.FRAME_SHORT_MM, lens.focalMm, focus)
        // Le viseur du Canon 7 montre un champ d'environ 32 mm ; le 25 mm demande un viseur externe.
        val finderFocal = if (lens.focalMm < 35) 22.0 else 32.0
        val viewLong = if (photo) filmLong else Optics.FRAME_LONG_MM / 2 / finderFocal
        val viewShort = if (photo) filmShort else Optics.FRAME_SHORT_MM / 2 / finderFocal

        val phone = camera.sensorFov.cropTo(frameAspect)
        framing = Framing.compute(phone, viewLong, viewShort, camera.minZoom, camera.maxZoom)
        camera.setZoom(framing.zoom)

        val aspect = if (portrait) 2f / 3f else 1.5f
        val cropX = if (portrait) framing.cropShort else framing.cropLong
        val cropY = if (portrait) framing.cropLong else framing.cropShort
        // La tache du télémètre reste horizontale, quelle que soit l'orientation.
        val patchX = if (portrait) 0.13f else 0.09f
        val patchY = if (portrait) 0.06f else 0.09f
        // Décalage angulaire base × Δ(1/distance), rapporté à la largeur de l'image caméra.
        val tanWidth = (if (portrait) phone.tanShort else phone.tanLong) / framing.zoom
        val dof = Optics.depthOfField(lens.focalMm, aperture, focus)
        val vignette = Optics.vignette(lens, aperture)

        renderer.state = RenderState(
            photo = photo,
            cropX = cropX.toFloat(),
            cropY = cropY.toFloat(),
            aspect = aspect,
            focusDisparity = focus.toFloat(),
            blurCoefficient = Optics.blurCoefficient(lens.focalMm, aperture, focus).toFloat(),
            vignette = vignette.toFloat(),
            catEye = (vignette * 0.8).toFloat(),
            monochrome = settings.monochrome,
            rangefinderK = (Optics.RANGEFINDER_BASE_M / (2 * tanWidth)).toFloat(),
            patchHalfWidth = patchX,
            patchHalfHeight = patchY,
        )
        surface.requestRender()

        val message = when {
            framing.isTruncated -> "Le téléphone ne voit pas assez large : bords manquants"
            depthEstimator != null && depthScale.scale == null -> "Calcul de la profondeur…"
            photo && subjectDisparity() == null -> "Distance inconnue : le centre est supposé net"
            else -> ""
        }
        hud.content = OverlayView.Content(
            aspect = aspect,
            frameWidth = if (photo) null else ((if (portrait) filmShort else filmLong) /
                (if (portrait) viewShort else viewLong)).toFloat(),
            frameHeight = ((if (portrait) filmLong else filmShort) / (if (portrait) viewLong else viewShort)).toFloat(),
            patchHalfWidth = patchX,
            patchHalfHeight = patchY,
            message = message,
        )

        val subject = subjectDisparity()
        ring.depthOfField = dof
        ring.subjectDisparity = subject
        apertureText.text = formatAperture(aperture)
        lensButtons.forEachIndexed { i, button -> highlight(button, i == lensIndex) }
        modeButton.text = if (photo) "Rendu photo" else "Viseur"
        highlight(monochromeButton, settings.monochrome)

        val source = when {
            manualSubject != null -> "saisi"
            camera.calibration == CameraController.Calibration.UNCALIBRATED &&
                settings.correction.points.isEmpty() -> "à étalonner"
            else -> "AF"
        }
        distanceButton.text = subject?.let { "Sujet ≈ ${formatDisparity(it)}\n($source)" } ?: "Sujet ?\n(saisir)"

        val sharpness = subject?.let {
            val near = 1.0 / dof.nearM
            val far = if (dof.farM.isInfinite()) 0.0 else 1.0 / dof.farM
            if (it in far..near) "✓ sujet net" else "✗ sujet flou"
        } ?: ""
        infoText.text = "Bague ${formatDisparity(focus)} · net de ${formatDistance(dof.nearM)} " +
            "à ${formatDistance(dof.farM)}  $sharpness"
        infoText.setTextColor(if (sharpness.startsWith("✗")) Color.rgb(255, 130, 100) else Color.rgb(220, 215, 200))
    }

    private fun showDistanceDialog() {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            keyListener = android.text.method.DigitsKeyListener.getInstance("0123456789.,")
            hint = "Distance réelle en mètres"
        }
        fun entered(): Double? = input.text.toString().replace(',', '.').toDoubleOrNull()?.takeIf { it in 0.2..1000.0 }

        AlertDialog.Builder(this)
            .setTitle("Distance du sujet")
            .setMessage(
                "Saisir la distance réelle (mètre ruban).\n" +
                    "« Étalonner » corrige l'autofocus du téléphone : visez d'abord le sujet au centre.",
            )
            .setView(input)
            .setPositiveButton("Étalonner") { _, _ ->
                val meters = entered()
                val reported = camera.reportedDisparity
                if (meters == null || reported == null) {
                    toast("Étalonnage impossible : distance ou autofocus manquant.")
                } else {
                    settings.correction = settings.correction.with(reported, 1.0 / meters)
                    manualSubject = null
                    depthScale.reset()
                    toast("Autofocus étalonné à ${formatDistance(meters)}.")
                }
            }
            .setNeutralButton("Utiliser tel quel") { _, _ ->
                entered()?.let {
                    manualSubject = 1.0 / it
                    depthScale.reset()
                }
            }
            .setNegativeButton("Revenir à l'AF") { _, _ ->
                manualSubject = null
                depthScale.reset()
            }
            .setOnDismissListener { hideSystemBars() }
            .show()
    }

    private fun capture() {
        val lensIndex = settings.lensIndex
        val lens = LENSES[lensIndex]
        val aperture = lens.apertures[settings.aperture(lensIndex)]
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(Date())
        val name = "${stamp}_${lens.focalMm.toInt()}mm_${formatAperture(aperture).replace("/", "")}_" +
            formatDisparity(ring.disparity).replace(" ", "")
        renderer.capture { bitmap ->
            val saved = saveToGallery(this, bitmap, name)
            runOnUiThread { toast(if (saved) "Aperçu enregistré" else "Échec de l'enregistrement") }
        }
        surface.requestRender()
    }

    private fun changeAperture(step: Int) {
        val lens = settings.lensIndex
        val index = (settings.aperture(lens) + step).coerceIn(LENSES[lens].apertures.indices)
        settings.setAperture(lens, index)
        update()
    }

    private fun selectLens(index: Int) {
        settings.lensIndex = index
        ring.minFocusM = LENSES[index].minFocusM
        settings.focus = ring.disparity
        update()
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    // --- Mise en page -------------------------------------------------------------------------

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun button(label: String, action: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 13f
        minWidth = 0
        minimumWidth = 0
        setOnClickListener { action() }
    }

    private fun highlight(button: Button, selected: Boolean) {
        button.setTextColor(if (selected) Color.rgb(240, 185, 80) else Color.rgb(220, 220, 220))
    }

    private fun buildLayout(): View {
        lensButtons.clear()
        LENSES.forEachIndexed { index, lens -> lensButtons.add(button(lens.name) { selectLens(index) }) }
        modeButton = button("") {
            settings.photo = !settings.photo
            update()
        }
        monochromeButton = button("N&B") {
            settings.monochrome = !settings.monochrome
            update()
        }
        apertureText = TextView(this).apply {
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
        }
        val apertureRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            addView(button("−") { changeAperture(-1) }, LinearLayout.LayoutParams(dp(44), WRAP_CONTENT))
            addView(apertureText, LinearLayout.LayoutParams(dp(56), WRAP_CONTENT))
            addView(button("+") { changeAperture(1) }, LinearLayout.LayoutParams(dp(44), WRAP_CONTENT))
        }
        distanceButton = button("", ::showDistanceDialog)
        val copyButton = button("→ bague") {
            subjectDisparity()?.let {
                ring.disparity = it.coerceIn(0.0, 1.0 / ring.minFocusM)
                settings.focus = ring.disparity
                if (abs(ring.disparity - it) > 0.01) toast("Sujet plus près que la distance minimale.")
                update()
            }
        }
        val saveButton = button("● Garder", ::capture)
        infoText = TextView(this).apply {
            textSize = 13f
            gravity = Gravity.CENTER
            setPadding(0, dp(2), 0, dp(2))
        }
        val finder = FrameLayout(this).apply {
            addView(surface, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(hud, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }
        val center = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(finder, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            addView(infoText, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(ring, LinearLayout.LayoutParams(MATCH_PARENT, dp(56)))
        }

        val root = LinearLayout(this).apply { setBackgroundColor(Color.BLACK) }
        if (portrait) {
            fun row(vararg views: View) = LinearLayout(this).apply {
                gravity = Gravity.CENTER
                views.forEach { addView(it, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)) }
            }
            root.orientation = LinearLayout.VERTICAL
            root.addView(row(*lensButtons.toTypedArray()))
            root.addView(row(modeButton, monochromeButton, saveButton))
            root.addView(center, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            root.addView(apertureRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            root.addView(row(distanceButton, copyButton))
        } else {
            fun column(vararg views: View) = ScrollView(this).apply {
                isFillViewport = true
                addView(
                    LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER
                        views.forEach { addView(it, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)) }
                    },
                )
            }
            root.addView(
                column(*lensButtons.toTypedArray(), modeButton, monochromeButton),
                LinearLayout.LayoutParams(dp(112), MATCH_PARENT),
            )
            root.addView(center, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
            root.addView(
                column(apertureRow, distanceButton, copyButton, saveButton),
                LinearLayout.LayoutParams(dp(148), MATCH_PARENT),
            )
        }
        // Évite l'encoche et les bords arrondis.
        root.setOnApplyWindowInsetsListener { view, insets ->
            val safe = insets.getInsets(WindowInsets.Type.displayCutout())
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
            insets
        }
        return root
    }

    private companion object {
        const val TAG = "DreamLens"
    }
}
