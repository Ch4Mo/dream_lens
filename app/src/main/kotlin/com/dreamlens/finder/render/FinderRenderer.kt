package com.dreamlens.finder.render

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Zone affichée : la plus grande au format [aspect] centrée dans la surface. */
fun fitRect(width: Int, height: Int, aspect: Float): IntArray {
    val w = min(width, (height * aspect).roundToInt())
    val h = min(height, (width / aspect).roundToInt())
    return intArrayOf((width - w) / 2, (height - h) / 2, w, h)
}

class FinderRenderer(private val assets: AssetManager, private val depthSize: Int) : GLSurfaceView.Renderer {
    @Volatile
    var state = RenderState()

    private val frameLock = Any()
    private var pendingFrame: ByteBuffer? = null
    private var spareFrame: ByteBuffer? = null
    private var frameWidth = 0
    private var frameHeight = 0
    private var frameDirty = false

    private var depth: FloatBuffer? = null
    private var depthMax = 1f
    private var depthDirty = false

    @Volatile
    private var depthScale = 0f

    @Volatile
    private var captureCallback: ((Bitmap) -> Unit)? = null

    private var refineProgram = 0
    private var refinedTexture = 0
    private var refinedWidth = 0
    private var refinedHeight = 0
    private var uploadedDepthMax = 1f
    private var blurProgram = 0
    private var finalProgram = 0
    private var frameTexture = 0
    private var depthTexture = 0
    private var blurTexture = 0
    private var framebuffer = 0
    private var textureWidth = 0
    private var textureHeight = 0
    private var blurWidth = 0
    private var blurHeight = 0
    private var surfaceWidth = 0
    private var surfaceHeight = 0
    private var hasFrame = false
    private var hasDepth = false

    /** Copie une image RGBA (depuis le fil d'analyse de la caméra). */
    fun submitFrame(source: ByteBuffer, width: Int, height: Int, rowStride: Int) {
        val size = width * height * 4
        val target = synchronized(frameLock) {
            val candidate = spareFrame
            spareFrame = null
            candidate?.takeIf { it.capacity() == size }
        } ?: ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder())
        target.clear()
        val view = source.duplicate()
        if (rowStride == width * 4) {
            view.position(0).limit(size)
            target.put(view)
        } else {
            for (y in 0 until height) {
                view.limit(y * rowStride + width * 4).position(y * rowStride)
                target.put(view)
            }
        }
        target.flip()
        synchronized(frameLock) {
            spareFrame = pendingFrame ?: spareFrame
            pendingFrame = target
            frameWidth = width
            frameHeight = height
            frameDirty = true
        }
    }

    /** Disparités relatives et leur version dilatée, sur une grille carrée alignée sur l'image. */
    fun submitDepth(values: FloatArray, dilated: FloatArray) {
        val buffer = ByteBuffer.allocateDirect(values.size * 8).order(ByteOrder.nativeOrder()).asFloatBuffer()
        for (i in values.indices) {
            buffer.put(values[i])
            buffer.put(dilated[i])
        }
        buffer.flip()
        var highest = 1e-3f
        for (value in dilated) highest = max(highest, value)
        synchronized(frameLock) {
            depthMax = highest
            depth = buffer
            depthDirty = true
        }
    }

    fun setDepthScale(scale: Float) {
        depthScale = scale
    }

    fun capture(callback: (Bitmap) -> Unit) {
        captureCallback = callback
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        refineProgram = program("refine.frag")
        blurProgram = program("blur.frag")
        finalProgram = program("final.frag")
        val textures = IntArray(4)
        GLES30.glGenTextures(4, textures, 0)
        frameTexture = textures[0]
        depthTexture = textures[1]
        blurTexture = textures[2]
        refinedTexture = textures[3]
        val buffers = IntArray(1)
        GLES30.glGenFramebuffers(1, buffers, 0)
        framebuffer = buffers[0]
        textureWidth = 0
        blurWidth = 0
        refinedWidth = 0
        hasFrame = false
        hasDepth = false
        parameters(depthTexture, GLES30.GL_LINEAR)
        parameters(blurTexture, GLES30.GL_LINEAR)
        parameters(refinedTexture, GLES30.GL_LINEAR)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        surfaceWidth = width
        surfaceHeight = height
    }

    override fun onDrawFrame(gl: GL10?) {
        upload()
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glViewport(0, 0, surfaceWidth, surfaceHeight)
        GLES30.glClearColor(0f, 0f, 0f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        if (!hasFrame) return

        val current = state
        val (x, y, width, height) = fitRect(surfaceWidth, surfaceHeight, current.aspect)
        // La carte affinée est normalisée par son maximum : l'échelle en tient compte.
        val scale = depthScale * uploadedDepthMax
        if (hasDepth) refineDepth()
        val blur = current.photo && hasDepth && scale > 0f
        if (blur) drawBlur(current, width, height, scale)

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glViewport(x, y, width, height)
        GLES30.glUseProgram(finalProgram)
        commonUniforms(finalProgram, current, if (hasDepth) scale else 0f)
        bind(2, blurTexture, finalProgram, "uBlur")
        int(finalProgram, "uMode", if (current.photo) 1 else 0)
        int(finalProgram, "uBlurReady", if (blur) 1 else 0)
        int(finalProgram, "uMonochrome", if (current.monochrome) 1 else 0)
        float(finalProgram, "uVignette", current.vignette)
        // Sans profondeur, pas de télémètre : mieux vaut rien qu'une image faussement superposée.
        float(finalProgram, "uRangefinderK", if (hasDepth && scale > 0f) current.rangefinderK else 0f)
        val patchVisible = !current.photo && hasDepth && scale > 0f
        GLES30.glUniform4f(
            location(finalProgram, "uPatch"), 0.5f, 0.5f,
            if (patchVisible) current.patchHalfWidth else 0f,
            if (patchVisible) current.patchHalfHeight else 0f,
        )
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)

        captureCallback?.let { callback ->
            captureCallback = null
            callback(readPixels(x, y, width, height))
        }
    }

    /** Carte de profondeur recalée sur les contours de l'image courante. */
    private fun refineDepth() {
        val ratio = min(1f, REFINE_LONG_SIDE / max(textureWidth, textureHeight).toFloat())
        val w = max(1, (textureWidth * ratio).roundToInt())
        val h = max(1, (textureHeight * ratio).roundToInt())
        if (w != refinedWidth || h != refinedHeight) {
            allocate(refinedTexture, w, h)
            refinedWidth = w
            refinedHeight = h
        }
        target(refinedTexture, w, h)
        GLES30.glUseProgram(refineProgram)
        bind(0, frameTexture, refineProgram, "uFrame")
        bind(1, depthTexture, refineProgram, "uDepth")
        float(refineProgram, "uDepthMax", uploadedDepthMax)
        float(refineProgram, "uPixelLod", ln(textureWidth.toFloat() / w) / ln(2f))
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
    }

    private fun allocate(texture: Int, width: Int, height: Int) {
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, width, height, 0,
            GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null,
        )
    }

    private fun target(texture: Int, width: Int, height: Int) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, framebuffer)
        GLES30.glFramebufferTexture2D(
            GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, texture, 0,
        )
        GLES30.glViewport(0, 0, width, height)
    }

    private fun drawBlur(current: RenderState, width: Int, height: Int, scale: Float) {
        // Le flou est calculé à résolution réduite ; les zones nettes restent en pleine résolution.
        val ratio = min(1f, BLUR_LONG_SIDE / max(width, height).toFloat())
        val w = max(1, (width * ratio).roundToInt())
        val h = max(1, (height * ratio).roundToInt())
        if (w != blurWidth || h != blurHeight) {
            allocate(blurTexture, w, h)
            blurWidth = w
            blurHeight = h
        }
        target(blurTexture, w, h)
        GLES30.glUseProgram(blurProgram)
        commonUniforms(blurProgram, current, scale)
        val longSide = max(w, h).toFloat()
        GLES30.glUniform2f(location(blurProgram, "uSize"), w.toFloat(), h.toFloat())
        float(blurProgram, "uRadiusK", current.blurCoefficient * longSide / 2f)
        float(blurProgram, "uMaxRadius", longSide * 0.07f)
        float(blurProgram, "uCatEye", current.catEye)
        float(blurProgram, "uTexelsPerPixel", current.cropX * textureWidth / w)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
    }

    private fun upload() {
        synchronized(frameLock) {
            val frame = pendingFrame
            if (frameDirty && frame != null) {
                if (frameWidth != textureWidth || frameHeight != textureHeight) {
                    val textures = intArrayOf(frameTexture)
                    GLES30.glDeleteTextures(1, textures, 0)
                    GLES30.glGenTextures(1, textures, 0)
                    frameTexture = textures[0]
                    parameters(frameTexture, GLES30.GL_LINEAR_MIPMAP_LINEAR)
                    textureWidth = frameWidth
                    textureHeight = frameHeight
                    val levels = floor(ln(max(frameWidth, frameHeight).toDouble()) / ln(2.0)).toInt() + 1
                    GLES30.glTexStorage2D(
                        GLES30.GL_TEXTURE_2D, levels, GLES30.GL_SRGB8_ALPHA8, frameWidth, frameHeight,
                    )
                }
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, frameTexture)
                GLES30.glTexSubImage2D(
                    GLES30.GL_TEXTURE_2D, 0, 0, 0, frameWidth, frameHeight,
                    GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, frame,
                )
                GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
                frameDirty = false
                hasFrame = true
            }
            val values = depth
            if (depthDirty && values != null) {
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, depthTexture)
                GLES30.glTexImage2D(
                    GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RG16F, depthSize, depthSize, 0,
                    GLES30.GL_RG, GLES30.GL_FLOAT, values,
                )
                depthDirty = false
                uploadedDepthMax = depthMax
                hasDepth = true
            }
        }
    }

    private fun commonUniforms(program: Int, current: RenderState, scale: Float) {
        bind(0, frameTexture, program, "uFrame")
        bind(1, if (hasDepth) refinedTexture else depthTexture, program, "uDepth")
        GLES30.glUniform2f(location(program, "uCrop"), current.cropX, current.cropY)
        float(program, "uDepthScale", scale)
        float(program, "uFocus", current.focusDisparity)
    }

    private fun bind(unit: Int, texture: Int, program: Int, name: String) {
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
        int(program, name, unit)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
    }

    private fun location(program: Int, name: String) = GLES30.glGetUniformLocation(program, name)
    private fun int(program: Int, name: String, value: Int) = GLES30.glUniform1i(location(program, name), value)
    private fun float(program: Int, name: String, value: Float) = GLES30.glUniform1f(location(program, name), value)

    private fun parameters(texture: Int, minFilter: Int) {
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, minFilter)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
    }

    private fun readPixels(x: Int, y: Int, width: Int, height: Int): Bitmap {
        val pixels = ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.nativeOrder())
        GLES30.glReadPixels(x, y, width, height, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixels)
        // OpenGL lit de bas en haut.
        val flipped = ByteBuffer.allocateDirect(pixels.capacity()).order(ByteOrder.nativeOrder())
        val row = ByteArray(width * 4)
        for (line in height - 1 downTo 0) {
            pixels.position(line * width * 4)
            pixels.get(row)
            flipped.put(row)
        }
        flipped.rewind()
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(flipped) }
    }

    private fun source(name: String) = assets.open("shaders/$name").bufferedReader().use { it.readText() }

    private fun program(fragment: String): Int {
        val header = "#version 300 es\nprecision highp float;\n"
        val vertexShader = compile(GLES30.GL_VERTEX_SHADER, source("quad.vert"))
        val fragmentShader = compile(GLES30.GL_FRAGMENT_SHADER, header + source("common.glsl") + source(fragment))
        val program = GLES30.glCreateProgram()
        GLES30.glAttachShader(program, vertexShader)
        GLES30.glAttachShader(program, fragmentShader)
        GLES30.glLinkProgram(program)
        val status = IntArray(1)
        GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, status, 0)
        check(status[0] != 0) { "Édition de liens $fragment : ${GLES30.glGetProgramInfoLog(program)}" }
        return program
    }

    private fun compile(type: Int, code: String): Int {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, code)
        GLES30.glCompileShader(shader)
        val status = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, status, 0)
        check(status[0] != 0) { "Compilation du shader : ${GLES30.glGetShaderInfoLog(shader)}" }
        return shader
    }

    private companion object {
        const val BLUR_LONG_SIDE = 900f
        const val REFINE_LONG_SIDE = 640f
    }
}
