package com.example.watchsepawv2.domain

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class LatWindowTest {

    @Test
    fun `normalize applies mean and std in place without alloc`() {
        val raw = FloatArray(LatNormalizer.WINDOW_SIZE * LatNormalizer.FEATURE_SIZE)
        for (i in 0 until LatNormalizer.WINDOW_SIZE) {
            for (j in 0 until LatNormalizer.FEATURE_SIZE) raw[i * 6 + j] = LatNormalizer.MEAN[j]
        }
        val out = FloatArray(raw.size) { 99f }
        LatNormalizer.normalize(raw, out)
        assertThat(out.all { it == 0f }).isTrue()
    }

    @Test
    fun `normalize scales by std`() {
        val raw = FloatArray(240)
        val out = FloatArray(240)
        raw[0] = LatNormalizer.MEAN[0] + LatNormalizer.STD[0]
        LatNormalizer.normalize(raw, out)
        assertThat(out[0]).isWithin(1e-5f).of(1f)
    }

    private fun feed(a: ImuWindowAssembler, n: Int, startNs: Long = 0L, stepNs: Long = 20_000_000L) {
        for (i in 0 until n) {
            val t = startNs + i * stepNs
            a.onAccel(t, i.toFloat(), 1f, 2f)
            a.onGyro(t, 10f + i, 11f, 12f)
        }
    }

    @Test
    fun `emits one window after stride samples with first 40 interleaved`() {
        val windows = mutableListOf<FloatArray>()
        val a = ImuWindowAssembler { windows += it.copyOf() }
        feed(a, 99)
        assertThat(windows).isEmpty()
        feed(a, 1, startNs = 99 * 20_000_000L)
        assertThat(windows).hasSize(1)
        val w = windows[0]
        assertThat(w).hasLength(240)
        // sample 5: acc x = 5, gyro x = 15
        assertThat(w[5 * 6]).isEqualTo(5f)
        assertThat(w[5 * 6 + 1]).isEqualTo(1f)
        assertThat(w[5 * 6 + 3]).isEqualTo(15f)
        assertThat(w[5 * 6 + 5]).isEqualTo(12f)
        // sample 39 เป็นตัวสุดท้ายที่เก็บ
        assertThat(w[39 * 6]).isEqualTo(39f)
    }

    @Test
    fun `second window needs another full stride`() {
        var count = 0
        val a = ImuWindowAssembler { count++ }
        feed(a, 200)
        assertThat(count).isEqualTo(2)
    }

    @Test
    fun `samples arriving too fast are dropped`() {
        var count = 0
        val a = ImuWindowAssembler { count++ }
        // 5 ms ระหว่างตัวอย่าง (200 Hz) → ครึ่งทางเหลือแค่ ~1 ใน 3 ถึง 4 ตัว ผ่านเกณฑ์ 15 ms
        feed(a, 100, stepNs = 5_000_000L)
        assertThat(count).isEqualTo(0)
    }

    @Test
    fun `window emitted only when both sensors reached stride`() {
        var count = 0
        val a = ImuWindowAssembler { count++ }
        for (i in 0 until 150) a.onAccel(i * 20_000_000L, 0f, 0f, 0f)
        assertThat(count).isEqualTo(0)
        for (i in 0 until 100) a.onGyro(i * 20_000_000L, 0f, 0f, 0f)
        assertThat(count).isEqualTo(1)
    }
}

class ServicePoliciesTest {

    @Test
    fun `backoff doubles up to max and resets`() {
        val b = ReconnectBackoff(2_000, 60_000)
        assertThat(listOf(b.next(), b.next(), b.next())).containsExactly(2_000L, 4_000L, 8_000L).inOrder()
        repeat(10) { b.next() }
        assertThat(b.next()).isEqualTo(60_000L)
        b.reset()
        assertThat(b.next()).isEqualTo(2_000L)
    }

    @Test
    fun `no location means nothing to send`() {
        assertThat(
            UploadPolicy.shouldSendLocation(AfeControlState.STATE_3_ALERT, 1, false, false, 0, 0)
        ).isFalse()
    }

    @Test
    fun `first location is always sent`() {
        assertThat(
            UploadPolicy.shouldSendLocation(AfeControlState.STATE_1_HOME, 0, true, false, 1000, 0)
        ).isTrue()
    }

    @Test
    fun `home sends only while LAT motion`() {
        assertThat(UploadPolicy.shouldSendLocation(AfeControlState.STATE_1_HOME, 0, true, true, 1000, 0)).isFalse()
        assertThat(UploadPolicy.shouldSendLocation(AfeControlState.STATE_1_HOME, 1, true, true, 1000, 0)).isTrue()
    }

    @Test
    fun `tracking sends every 3 minutes`() {
        val s = AfeControlState.STATE_2_TRACKING
        assertThat(UploadPolicy.shouldSendLocation(s, 0, true, true, 100_000, 0)).isFalse()
        assertThat(UploadPolicy.shouldSendLocation(s, 0, true, true, 180_000, 0)).isTrue()
    }

    @Test
    fun `alert sends every tick and no vitals`() {
        val s = AfeControlState.STATE_3_ALERT
        assertThat(UploadPolicy.shouldSendLocation(s, 0, true, true, 1, 0)).isTrue()
        assertThat(UploadPolicy.shouldSendVitals(s)).isFalse()
        assertThat(UploadPolicy.shouldSendVitals(AfeControlState.STATE_1_HOME)).isTrue()
    }

    @Test
    fun `new location sends immediately in home and tracking states`() {
        assertThat(
            UploadPolicy.shouldSendLocation(
                AfeControlState.STATE_1_HOME, 0, true, true, 1_000L, 0L, hasNewLocation = true
            )
        ).isTrue()
        assertThat(
            UploadPolicy.shouldSendLocation(
                AfeControlState.STATE_2_TRACKING, 0, true, true, 10_000L, 5_000L, hasNewLocation = true
            )
        ).isTrue()
        assertThat(
            UploadPolicy.shouldSendLocation(
                AfeControlState.STATE_2_TRACKING, 0, true, true, 10_000L, 5_000L, hasNewLocation = false
            )
        ).isFalse()
    }

    @Test
    fun `permission plan on API 33 asks foreground then background steps`() {
        val steps = PermissionPlan.steps(33, emptySet())
        assertThat(steps).hasSize(3)
        assertThat(steps[0]).containsExactly(
            PermissionPlan.POST_NOTIFICATIONS, PermissionPlan.BODY_SENSORS, PermissionPlan.FINE_LOCATION
        )
        assertThat(steps[1]).containsExactly(PermissionPlan.BACKGROUND_LOCATION)
        assertThat(steps[2]).containsExactly(PermissionPlan.BODY_SENSORS_BACKGROUND)
    }

    @Test
    fun `permission plan on API 30 has no notification or body sensor background`() {
        val steps = PermissionPlan.steps(30, emptySet())
        assertThat(steps).hasSize(2)
        assertThat(steps[0]).containsExactly(PermissionPlan.BODY_SENSORS, PermissionPlan.FINE_LOCATION)
    }

    @Test
    fun `permission plan skips what is granted`() {
        val granted = setOf(
            PermissionPlan.BODY_SENSORS, PermissionPlan.FINE_LOCATION, PermissionPlan.POST_NOTIFICATIONS,
            PermissionPlan.BACKGROUND_LOCATION, PermissionPlan.BODY_SENSORS_BACKGROUND
        )
        assertThat(PermissionPlan.steps(33, granted)).isEmpty()
        assertThat(PermissionPlan.canStartService(granted)).isTrue()
        assertThat(PermissionPlan.canStartService(setOf(PermissionPlan.FINE_LOCATION))).isFalse()
    }

    @Test
    fun `forceImmediate sends location in home and tracking states only when location exists`() {
        assertThat(
            UploadPolicy.shouldSendLocation(
                AfeControlState.STATE_1_HOME, 0, hasLocation = true, firstLocationSent = true,
                nowMs = 1_000L, lastSentMs = 0L, forceImmediate = true
            )
        ).isTrue()
        assertThat(
            UploadPolicy.shouldSendLocation(
                AfeControlState.STATE_2_TRACKING, 0, hasLocation = true, firstLocationSent = true,
                nowMs = 10_000L, lastSentMs = 5_000L, forceImmediate = true
            )
        ).isTrue()
        assertThat(
            UploadPolicy.shouldSendLocation(
                AfeControlState.STATE_1_HOME, 0, hasLocation = false, firstLocationSent = true,
                nowMs = 1_000L, lastSentMs = 0L, forceImmediate = true
            )
        ).isFalse()
    }

    @Test
    fun `on-demand location policy enforces cooldown and deduplicates requestedAt`() {
        val policy = OnDemandLocationPolicy(cooldownMs = 15_000L)
        assertThat(policy.shouldTrigger(requested = false, requestedAt = 100L, nowMs = 1_000L)).isFalse()
        assertThat(policy.shouldTrigger(requested = true, requestedAt = 100L, nowMs = 1_000L)).isTrue()
        assertThat(policy.shouldTrigger(requested = true, requestedAt = 100L, nowMs = 20_000L)).isFalse()
        assertThat(policy.shouldTrigger(requested = true, requestedAt = 200L, nowMs = 10_000L)).isFalse()
        assertThat(policy.shouldTrigger(requested = true, requestedAt = 200L, nowMs = 16_000L)).isTrue()
    }
}
