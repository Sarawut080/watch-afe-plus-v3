package com.example.watchsepawv2.domain

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class FallDetectionEngineTest {

    private val engine = FallDetectionEngine()

    /** ส่งตัวอย่างนิ่ง (แรงโน้มถ่วง) เพื่อตั้งค่ามุมเริ่มต้น */
    private fun rest(t: Long, ax: Float = 0f, ay: Float = 0f, az: Float = 9.8f) =
        engine.onAccel(t, ax, ay, az)

    private fun impact(t: Long) {
        engine.onGyro(t, 10f, 0f, 0f)             // svmG = 10 > 9.2
        engine.onAccel(t, 0f, 0f, 50f)            // svmA = 50 > 47.4
    }

    @Test
    fun `starts in IDLE and stays IDLE on normal motion`() {
        rest(0)
        engine.onGyro(10, 0.1f, 0.1f, 0.1f)
        assertThat(engine.state).isEqualTo(FallDetectionEngine.State.IDLE)
    }

    @Test
    fun `accel spike alone does not trigger impact`() {
        engine.onAccel(0, 0f, 0f, 60f)
        assertThat(engine.state).isEqualTo(FallDetectionEngine.State.IDLE)
    }

    @Test
    fun `accel plus gyro spike enters IMPACT`() {
        impact(0)
        assertThat(engine.state).isEqualTo(FallDetectionEngine.State.IMPACT)
    }

    @Test
    fun `impact moves to POSTURE after pairing window`() {
        impact(0)
        engine.onAccel(301, 0f, 0f, 9.8f)
        assertThat(engine.state).isEqualTo(FallDetectionEngine.State.POSTURE)
    }

    @Test
    fun `large orientation change in posture window confirms fall`() {
        impact(0)
        engine.onAccel(301, 0f, 0f, 9.8f) // เข้า POSTURE (pitch ที่ impact = 0°)
        // นอนตะแคง: แรงโน้มถ่วงย้ายไปแกน X → pitch ~ 90°
        val event = engine.onAccel(600, 9.8f, 0f, 0.1f)
        assertThat(event).isNotNull()
        assertThat(event!!.deltaMax).isAtLeast(71.19f)
        assertThat(engine.state).isEqualTo(FallDetectionEngine.State.COOLDOWN)
    }

    @Test
    fun `no posture change within window returns to IDLE without fall`() {
        impact(0)
        engine.onAccel(301, 0f, 0f, 9.8f)
        val event = engine.onAccel(301 + 1501, 0f, 0f, 9.8f)
        assertThat(event).isNull()
        assertThat(engine.state).isEqualTo(FallDetectionEngine.State.IDLE)
    }

    @Test
    fun `cooldown suppresses repeated events then returns to IDLE`() {
        impact(0)
        engine.onAccel(301, 0f, 0f, 9.8f)
        engine.onAccel(600, 9.8f, 0f, 0.1f) // confirmed @600
        // ระหว่าง cooldown มี impact อีก ต้องไม่เกิด event
        impact(1000)
        assertThat(engine.state).isEqualTo(FallDetectionEngine.State.COOLDOWN)
        engine.onAccel(600 + 10_000, 0f, 0f, 9.8f)
        assertThat(engine.state).isEqualTo(FallDetectionEngine.State.IDLE)
    }

    @Test
    fun `zero vector does not produce NaN angles`() {
        impact(0)
        engine.onAccel(301, 0f, 0f, 9.8f)
        val event = engine.onAccel(400, 0f, 0f, 0f)
        assertThat(event).isNull()
    }

    @Test
    fun `reset returns to IDLE`() {
        impact(0)
        engine.reset()
        assertThat(engine.state).isEqualTo(FallDetectionEngine.State.IDLE)
    }
}
