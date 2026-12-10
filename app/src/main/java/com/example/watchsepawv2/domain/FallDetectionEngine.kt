package com.example.watchsepawv2.domain

import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.max
import kotlin.math.sqrt

data class FallDetectionConfig(
    val impactAccelThreshold: Float = 47.40f,   // m/s^2
    val impactGyroThreshold: Float = 9.20f,     // rad/s
    val impactPairingMs: Long = 300L,
    val eulerDeltaThresholdDeg: Float = 71.19f,
    val postureWindowMs: Long = 1500L,
    val cooldownMs: Long = 10_000L
)

/** ผลเมื่อยืนยันการล้ม (ค่าสูงสุดระหว่างเหตุการณ์) */
data class FallEvent(
    val aPeak: Float,
    val gPeak: Float,
    val deltaPitchMax: Float,
    val deltaRollMax: Float,
    val deltaYawMax: Float
) {
    val deltaMax: Float get() = max(deltaPitchMax, max(deltaRollMax, deltaYawMax))
}

/**
 * State machine ตรวจจับการล้ม: IDLE → IMPACT → POSTURE → COOLDOWN
 * ไม่ผูกกับ Android; ส่งเวลาเข้ามาเอง (ms) จึงทดสอบได้แบบ deterministic
 * เรียกจากเธรดเซ็นเซอร์เธรดเดียวเท่านั้น (ไม่ thread-safe)
 */
class FallDetectionEngine(private val config: FallDetectionConfig = FallDetectionConfig()) {

    enum class State { IDLE, IMPACT, POSTURE, COOLDOWN }

    var state: State = State.IDLE
        private set

    private var svmA = 0f
    private var svmG = 0f
    private var pitchDeg = 0f
    private var rollDeg = 0f
    private var yawDeg = 0f

    private var tImpact = 0L
    private var tStateEntered = 0L
    private var pitchAtImpact = 0f
    private var rollAtImpact = 0f
    private var yawAtImpact = 0f
    private var aPeak = 0f
    private var gPeak = 0f
    private var dPitchMax = 0f
    private var dRollMax = 0f
    private var dYawMax = 0f

    fun reset() {
        state = State.IDLE
        svmA = 0f; svmG = 0f
        tImpact = 0L; tStateEntered = 0L
        aPeak = 0f; gPeak = 0f
        dPitchMax = 0f; dRollMax = 0f; dYawMax = 0f
    }

    /** @return FallEvent เมื่อยืนยันการล้มในรอบนี้ มิฉะนั้น null */
    fun onAccel(timestampMs: Long, ax: Float, ay: Float, az: Float): FallEvent? {
        svmA = sqrt(ax * ax + ay * ay + az * az)
        val denomPitch = sqrt(ay * ay + az * az)
        val denomRoll = sqrt(ax * ax + az * az)
        val denomYaw = sqrt(ax * ax + ay * ay)
        pitchDeg = angleDeg(ax, denomPitch)
        rollDeg = angleDeg(ay, denomRoll)
        yawDeg = angleDeg(az, denomYaw)
        return step(timestampMs)
    }

    fun onGyro(timestampMs: Long, gx: Float, gy: Float, gz: Float): FallEvent? {
        svmG = sqrt(gx * gx + gy * gy + gz * gz)
        return step(timestampMs)
    }

    private fun angleDeg(numerator: Float, denominator: Float): Float {
        val ratio = if (denominator == 0f) 0f else numerator / denominator
        return Math.toDegrees(atan(ratio.toDouble())).toFloat()
    }

    private fun transition(newState: State, now: Long) {
        state = newState
        tStateEntered = now
    }

    private fun step(now: Long): FallEvent? {
        when (state) {
            State.IDLE -> {
                if (svmA > config.impactAccelThreshold && svmG > config.impactGyroThreshold) {
                    tImpact = now
                    pitchAtImpact = pitchDeg; rollAtImpact = rollDeg; yawAtImpact = yawDeg
                    aPeak = svmA; gPeak = svmG
                    dPitchMax = 0f; dRollMax = 0f; dYawMax = 0f
                    transition(State.IMPACT, now)
                }
            }
            State.IMPACT -> {
                aPeak = max(aPeak, svmA)
                gPeak = max(gPeak, svmG)
                if (now - tImpact > config.impactPairingMs) transition(State.POSTURE, now)
            }
            State.POSTURE -> {
                val dPitch = abs(pitchDeg - pitchAtImpact)
                val dRoll = abs(rollDeg - rollAtImpact)
                val dYaw = abs(yawDeg - yawAtImpact)
                dPitchMax = max(dPitchMax, dPitch)
                dRollMax = max(dRollMax, dRoll)
                dYawMax = max(dYawMax, dYaw)
                if (max(dPitch, max(dRoll, dYaw)) >= config.eulerDeltaThresholdDeg) {
                    transition(State.COOLDOWN, now)
                    return FallEvent(aPeak, gPeak, dPitchMax, dRollMax, dYawMax)
                } else if (now - tStateEntered > config.postureWindowMs) {
                    transition(State.IDLE, now)
                }
            }
            State.COOLDOWN -> {
                if (now - tStateEntered >= config.cooldownMs) transition(State.IDLE, now)
            }
        }
        return null
    }
}
