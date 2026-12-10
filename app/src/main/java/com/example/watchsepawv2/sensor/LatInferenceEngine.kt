package com.example.watchsepawv2.sensor

import android.content.Context
import android.util.Log
import com.example.watchsepawv2.domain.LatNormalizer
import org.tensorflow.lite.Interpreter
import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/**
 * รันโมเดล LAT (input [1,40,6] → probability) แบบ zero-allocation:
 * buffer ทั้งหมดถูกจองครั้งเดียว และ normalize เขียนลง direct ByteBuffer โดยตรง
 * เรียกจากเธรดเซ็นเซอร์เธรดเดียวเท่านั้น
 */
class LatInferenceEngine(context: Context, modelAsset: String = "lat_model.tflite") : Closeable {

    private val interpreter: Interpreter
    private val normalized = FloatArray(LatNormalizer.WINDOW_SIZE * LatNormalizer.FEATURE_SIZE)
    private val inputBuffer: ByteBuffer =
        ByteBuffer.allocateDirect(normalized.size * 4).order(ByteOrder.nativeOrder())
    private val output = Array(1) { FloatArray(1) }

    init {
        val options = Interpreter.Options()
            .setNumThreads(1) // Exynos W920 มี 2 คอร์ — เหลือคอร์ให้ระบบ/UI
            .setUseXNNPACK(true)
        interpreter = Interpreter(loadModel(context, modelAsset), options)
        Log.d(TAG, "LAT model loaded")
    }

    /** @param rawWindow [40*6] interleaved (ไม่ถูกแก้ไข) */
    fun predict(rawWindow: FloatArray): Float {
        LatNormalizer.normalize(rawWindow, normalized)
        inputBuffer.rewind()
        inputBuffer.asFloatBuffer().put(normalized)
        inputBuffer.rewind()
        interpreter.run(inputBuffer, output)
        return output[0][0]
    }

    override fun close() {
        interpreter.close()
    }

    private fun loadModel(context: Context, fileName: String): ByteBuffer {
        context.assets.openFd(fileName).use { fd ->
            fd.createInputStream().use { stream ->
                return stream.channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
            }
        }
    }

    private companion object {
        const val TAG = "LatInference"
    }
}
