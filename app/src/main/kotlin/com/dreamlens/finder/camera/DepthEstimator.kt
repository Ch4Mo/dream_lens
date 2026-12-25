package com.dreamlens.finder.camera

import android.content.Context
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/** MiDaS v2.1 small : disparité relative (plus grand = plus proche) sur une grille 256×256. */
class DepthEstimator(context: Context) : AutoCloseable {
    private val interpreter: Interpreter
    private val input = ByteBuffer.allocateDirect(SIZE * SIZE * 3 * 4).order(ByteOrder.nativeOrder())
    private val output = ByteBuffer.allocateDirect(SIZE * SIZE * 4).order(ByteOrder.nativeOrder())

    init {
        val model = context.assets.openFd("midas.tflite").use { fd ->
            FileInputStream(fd.fileDescriptor).use {
                it.channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
            }
        }
        interpreter = Interpreter(model, Interpreter.Options().setNumThreads(4))
    }

    /** Copie l'image RGBA réduite dans le tampon d'entrée. À appeler avant [estimate]. */
    fun prepare(rgba: ByteBuffer, width: Int, height: Int, rowStride: Int) {
        input.clear()
        for (y in 0 until SIZE) for (x in 0 until SIZE) {
            var r = 0
            var g = 0
            var b = 0
            // Moyenne de quatre échantillons pour limiter le crénelage.
            for (dy in 0..1) for (dx in 0..1) {
                val sx = (x * 4 + 1 + dx * 2) * width / (SIZE * 4)
                val sy = (y * 4 + 1 + dy * 2) * height / (SIZE * 4)
                val index = sy * rowStride + sx * 4
                r += rgba.get(index).toInt() and 0xff
                g += rgba.get(index + 1).toInt() and 0xff
                b += rgba.get(index + 2).toInt() and 0xff
            }
            input.putFloat((r / 4f - 123.675f) / 58.395f)
            input.putFloat((g / 4f - 116.28f) / 57.12f)
            input.putFloat((b / 4f - 103.53f) / 57.375f)
        }
    }

    fun estimate(): FloatArray {
        input.rewind()
        output.rewind()
        interpreter.run(input, output)
        output.rewind()
        val result = FloatArray(SIZE * SIZE)
        output.asFloatBuffer().get(result)
        for (i in result.indices) if (result[i] < 0f) result[i] = 0f
        return result
    }

    override fun close() = interpreter.close()

    companion object {
        const val SIZE = 256
    }
}
