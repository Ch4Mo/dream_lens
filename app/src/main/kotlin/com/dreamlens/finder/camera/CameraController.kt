package com.dreamlens.finder.camera

import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.util.Size
import android.view.Display
import androidx.activity.ComponentActivity
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.DisplayOrientedMeteringPointFactory
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import com.dreamlens.finder.core.PhoneFov
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.hypot

/** Caméra arrière : images RGBA droites, zoom, mesure de distance par l'autofocus. */
@OptIn(ExperimentalCamera2Interop::class)
class CameraController(
    private val activity: ComponentActivity,
    private val onFrame: (ImageProxy) -> Unit,
    private val onReady: () -> Unit,
    private val onError: (String) -> Unit,
) {
    enum class Calibration { NONE, UNCALIBRATED, APPROXIMATE, CALIBRATED }

    private val executor: ExecutorService = Executors.newSingleThreadExecutor()
    private var camera: Camera? = null
    private var analysis: ImageAnalysis? = null
    private var requestedZoom = 0.0
    private val recentFocus = ArrayDeque<Float>()

    /** Champ du capteur entier au zoom 1. */
    var sensorFov = PhoneFov(0.72, 0.54)
        private set
    var calibration = Calibration.NONE
        private set

    /** Disparité (dioptries) annoncée par l'autofocus, ou null tant qu'elle est inconnue. */
    @Volatile
    var reportedDisparity: Double? = null
        private set

    val minZoom: Double get() = camera?.cameraInfo?.zoomState?.value?.minZoomRatio?.toDouble() ?: 1.0
    val maxZoom: Double get() = camera?.cameraInfo?.zoomState?.value?.maxZoomRatio?.toDouble() ?: 1.0

    fun start(rotation: Int) {
        val providerFuture = ProcessCameraProvider.getInstance(activity)
        providerFuture.addListener({
            try {
                bind(providerFuture.get(), rotation)
                onReady()
            } catch (e: Exception) {
                onError("Caméra indisponible : ${e.message}")
            }
        }, ContextCompat.getMainExecutor(activity))
    }

    private fun bind(provider: ProcessCameraProvider, rotation: Int) {
        val builder = ImageAnalysis.Builder()
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
            .setOutputImageRotationEnabled(true)
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setTargetRotation(rotation)
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            Size(1440, 1080),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                        ),
                    )
                    .build(),
            )
        Camera2Interop.Extender(builder)
            // La stabilisation vidéo rognerait l'image et fausserait le champ.
            .setCaptureRequestOption(
                CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF,
            )
            .setSessionCaptureCallback(object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureCompleted(
                    session: CameraCaptureSession,
                    request: CaptureRequest,
                    result: TotalCaptureResult,
                ) = readFocus(result)
            })
        val useCase = builder.build()
        useCase.setAnalyzer(executor) { image -> image.use(onFrame) }

        provider.unbindAll()
        val bound = provider.bindToLifecycle(activity, CameraSelector.DEFAULT_BACK_CAMERA, useCase)
        analysis = useCase
        camera = bound
        requestedZoom = 0.0
        readCharacteristics(Camera2CameraInfo.from(bound.cameraInfo))
    }

    private fun readCharacteristics(info: Camera2CameraInfo) {
        val physical = info.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        val pixels = info.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
        val active = info.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
        val focals = info.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
        if (physical != null && pixels != null && active != null && focals != null && focals.isNotEmpty()) {
            // Au zoom 1, Android utilise le grand-angle principal (environ 25 mm équivalent).
            val diagonal = hypot(physical.width.toDouble(), physical.height.toDouble())
            val focal = focals.minBy { abs(it * 43.27 / diagonal - 25.0) }.toDouble()
            val width = physical.width.toDouble() * active.width() / pixels.width
            val height = physical.height.toDouble() * active.height() / pixels.height
            sensorFov = PhoneFov(maxOf(width, height) / 2 / focal, minOf(width, height) / 2 / focal)
        }

        val minimumFocus = info.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE)
        calibration = if (minimumFocus == null || minimumFocus == 0f) {
            Calibration.NONE
        } else {
            when (info.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_FOCUS_DISTANCE_CALIBRATION)) {
                CameraMetadata.LENS_INFO_FOCUS_DISTANCE_CALIBRATION_CALIBRATED -> Calibration.CALIBRATED
                CameraMetadata.LENS_INFO_FOCUS_DISTANCE_CALIBRATION_APPROXIMATE -> Calibration.APPROXIMATE
                else -> Calibration.UNCALIBRATED
            }
        }
    }

    private fun readFocus(result: CaptureResult) {
        if (calibration == Calibration.NONE) return
        val state = result.get(CaptureResult.CONTROL_AF_STATE)
        if (state == CaptureResult.CONTROL_AF_STATE_PASSIVE_SCAN ||
            state == CaptureResult.CONTROL_AF_STATE_ACTIVE_SCAN
        ) {
            return
        }
        val distance = result.get(CaptureResult.LENS_FOCUS_DISTANCE) ?: return
        synchronized(recentFocus) {
            recentFocus.addLast(distance)
            if (recentFocus.size > 7) recentFocus.removeFirst()
            reportedDisparity = recentFocus.sorted()[recentFocus.size / 2].toDouble()
        }
    }

    fun setZoom(zoom: Double) {
        if (abs(zoom - requestedZoom) < 0.002) return
        requestedZoom = zoom
        camera?.cameraControl?.setZoomRatio(zoom.toFloat())
    }

    fun setRotation(rotation: Int) {
        analysis?.targetRotation = rotation
    }

    /** Mise au point sur un point de l'image affichée, en coordonnées 0..1 de l'image complète. */
    fun focusAt(display: Display, x: Float, y: Float) {
        val current = camera ?: return
        // Les lectures précédentes concernaient un autre point.
        synchronized(recentFocus) {
            recentFocus.clear()
            reportedDisparity = null
        }
        val point = DisplayOrientedMeteringPointFactory(display, current.cameraInfo, 1f, 1f).createPoint(x, y)
        current.cameraControl.startFocusAndMetering(
            FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
                .setAutoCancelDuration(FOCUS_HOLD_SECONDS, TimeUnit.SECONDS)
                .build(),
        )
    }

    fun shutdown() = executor.shutdown()

    companion object {
        const val FOCUS_HOLD_SECONDS = 6L
    }
}
