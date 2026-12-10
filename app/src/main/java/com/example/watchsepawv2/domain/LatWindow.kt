package com.example.watchsepawv2.domain

/** Normalize หน้าต่าง LAT (40 samples × 6 features) แบบ in-place ไม่จองหน่วยความจำใหม่ */
object LatNormalizer {
    const val WINDOW_SIZE = 40
    const val FEATURE_SIZE = 6

    val MEAN = floatArrayOf(
        0.10759267f, -4.56684160f, 1.42213023f, -0.01850153f, -0.01588123f, 0.00818511f
    )
    val STD = floatArrayOf(
        6.97592974f, 4.38509321f, 4.52552319f, 1.57675147f, 1.07482123f, 1.24845302f
    )

    /** raw / out เป็น array แบน [WINDOW_SIZE * FEATURE_SIZE] แบบ interleaved */
    fun normalize(raw: FloatArray, out: FloatArray) {
        require(raw.size >= WINDOW_SIZE * FEATURE_SIZE && out.size >= WINDOW_SIZE * FEATURE_SIZE)
        for (i in 0 until WINDOW_SIZE) {
            val base = i * FEATURE_SIZE
            for (j in 0 until FEATURE_SIZE) {
                val std = if (STD[j] == 0f) 1f else STD[j]
                out[base + j] = (raw[base + j] - MEAN[j]) / std
            }
        }
    }
}

/**
 * ประกอบ window acc+gyro แบบ interleaved [ax,ay,az,gx,gy,gz] × [windowSamples]
 *
 * คง cadence เดิมของระบบ: เก็บ [windowSamples] ตัวอย่างแรก แล้วนับต่อจนครบ [strideSamples]
 * (ทั้ง acc และ gyro) จึงส่ง window ออก — เหมือน SensorFlow(100) ที่เดิมตัดใช้แค่ 40 ตัวแรก
 * แต่ไม่ต้อง boxing เป็น List<Float> และไม่เก็บข้อมูล 60 ตัวที่ทิ้ง
 *
 * ตัวกรองอัตราสุ่ม: ทิ้งตัวอย่างที่ห่างจากตัวก่อนหน้าน้อยกว่า (samplingNs - 5ms)
 * ไม่ thread-safe — เรียกจากเธรดเซ็นเซอร์เธรดเดียว
 */
class ImuWindowAssembler(
    private val samplingMs: Long = 20L,
    private val windowSamples: Int = LatNormalizer.WINDOW_SIZE,
    private val strideSamples: Int = 100,
    private val onWindow: (FloatArray) -> Unit
) {
    init {
        require(strideSamples >= windowSamples)
    }

    private val window = FloatArray(windowSamples * LatNormalizer.FEATURE_SIZE)
    private val minIntervalNs = samplingMs * 1_000_000L - 5_000_000L
    private var accCount = 0
    private var gyrCount = 0
    private var lastAccNs = Long.MIN_VALUE
    private var lastGyrNs = Long.MIN_VALUE

    fun onAccel(timestampNs: Long, x: Float, y: Float, z: Float) {
        if (lastAccNs != Long.MIN_VALUE && timestampNs - lastAccNs < minIntervalNs) return
        lastAccNs = timestampNs
        if (accCount < windowSamples) {
            val b = accCount * LatNormalizer.FEATURE_SIZE
            window[b] = x; window[b + 1] = y; window[b + 2] = z
        }
        if (accCount < strideSamples) accCount++
        emitIfReady()
    }

    fun onGyro(timestampNs: Long, x: Float, y: Float, z: Float) {
        if (lastGyrNs != Long.MIN_VALUE && timestampNs - lastGyrNs < minIntervalNs) return
        lastGyrNs = timestampNs
        if (gyrCount < windowSamples) {
            val b = gyrCount * LatNormalizer.FEATURE_SIZE
            window[b + 3] = x; window[b + 4] = y; window[b + 5] = z
        }
        if (gyrCount < strideSamples) gyrCount++
        emitIfReady()
    }

    private fun emitIfReady() {
        if (accCount >= strideSamples && gyrCount >= strideSamples) {
            accCount = 0
            gyrCount = 0
            onWindow(window)
        }
    }
}
