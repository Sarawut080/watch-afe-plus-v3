package com.example.watchsepawv2.domain

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class LocationFilterTest {

    @Test
    fun `rejects invalid coordinates and coarse accuracy`() {
        val filter = LocationFilter()
        assertThat(filter.process(RawLocationSample(0.0, 0.0, 10f, 1_000L))).isNull()
        assertThat(filter.process(RawLocationSample(Double.NaN, 100.5, 10f, 1_000L))).isNull()
        assertThat(filter.process(RawLocationSample(95.0, 100.5, 10f, 1_000L))).isNull()
        assertThat(filter.process(RawLocationSample(13.75, 190.0, 10f, 1_000L))).isNull()
        assertThat(filter.process(RawLocationSample(13.75, 100.5, 0f, 1_000L))).isNull()
        assertThat(filter.process(RawLocationSample(13.75, 100.5, -5f, 1_000L))).isNull()
        assertThat(filter.process(RawLocationSample(13.75, 100.5, 45f, 1_000L))).isNull()
    }

    @Test
    fun `isUsableLastLocation accepts only recent and sharp fixes`() {
        val filter = LocationFilter()
        val now = 200_000L
        assertThat(filter.isUsableLastLocation(RawLocationSample(13.75, 100.5, 25f, now - 60_000L), now)).isTrue()
        assertThat(filter.isUsableLastLocation(RawLocationSample(13.75, 100.5, 30f, now - 120_000L), now)).isTrue()
        // Stale (> 2 min)
        assertThat(filter.isUsableLastLocation(RawLocationSample(13.75, 100.5, 10f, now - 120_001L), now)).isFalse()
        // Coarse (> 30m)
        assertThat(filter.isUsableLastLocation(RawLocationSample(13.75, 100.5, 31f, now - 10_000L), now)).isFalse()
        // Invalid coords
        assertThat(filter.isUsableLastLocation(RawLocationSample(0.0, 0.0, 10f, now - 1_000L), now)).isFalse()
    }

    @Test
    fun `rejects single-sample teleport jump but recovers on 2 consecutive samples`() {
        val filter = LocationFilter()
        val base = filter.process(RawLocationSample(13.7500, 100.5000, 10f, 10_000L))
        assertThat(base).isNotNull()

        // Jump ~222m north in 3 seconds with 10m accuracy -> impossible human speed -> rejected
        val jump1 = filter.process(RawLocationSample(13.7520, 100.5000, 10f, 13_000L))
        assertThat(jump1).isNull()

        // 2nd consecutive sample confirms the new location -> recovers and snaps
        val jump2 = filter.process(RawLocationSample(13.7521, 100.5000, 10f, 16_000L))
        assertThat(jump2).isNotNull()
        assertThat(jump2!!.latitude).isWithin(0.0002).of(13.7521)
    }

    @Test
    fun `accepts legitimate human movement without triggering jump filter`() {
        val filter = LocationFilter()
        assertThat(filter.process(RawLocationSample(13.7500, 100.5000, 8f, 10_000L))).isNotNull()
        // ~11m north in 3 seconds (~3.7 m/s brisk walk/jog)
        val moved = filter.process(RawLocationSample(13.7501, 100.5000, 8f, 13_000L))
        assertThat(moved).isNotNull()
    }

    @Test
    fun `applies accuracy-weighted smoothing within 60s and snaps after 60s gap`() {
        val filter = LocationFilter()
        val first = filter.process(RawLocationSample(13.7500, 100.5000, 10f, 10_000L))!!
        assertThat(first.latitude).isWithin(1e-6).of(13.7500)

        // Noisy 35m fix within 5s should pull lightly toward 13.7502
        val noisy = filter.process(RawLocationSample(13.7502, 100.5000, 35f, 15_000L))!!
        assertThat(noisy.latitude).isGreaterThan(13.7500)
        assertThat(noisy.latitude).isLessThan(13.7501)

        // Sharp 5m fix within 5s should pull strongly toward 13.7503
        val sharp = filter.process(RawLocationSample(13.7503, 100.5000, 5f, 20_000L))!!
        assertThat(sharp.latitude).isGreaterThan(13.7502)

        // After >= 60s gap, snaps directly without lag
        val snapped = filter.process(RawLocationSample(13.7510, 100.5000, 10f, 80_000L))!!
        assertThat(snapped.latitude).isWithin(1e-6).of(13.7510)
    }

    @Test
    fun `BestLocationWindow retains sharpest sample and triggers early stop on excellent fix`() {
        val window = BestLocationWindow()
        // Coarse sample beyond fallback limit ignored
        assertThat(window.offer(RawLocationSample(13.7500, 100.5000, 120f, 1_000L))).isFalse()
        assertThat(window.consumeBest()).isNull()

        // 25m then 18m -> retains 18m, no early stop yet
        assertThat(window.offer(RawLocationSample(13.7501, 100.5000, 25f, 2_000L))).isFalse()
        assertThat(window.offer(RawLocationSample(13.7502, 100.5000, 18f, 3_000L))).isFalse()
        // 30m should not overwrite 18m
        assertThat(window.offer(RawLocationSample(13.7503, 100.5000, 30f, 4_000L))).isFalse()

        val best1 = window.consumeBest()
        assertThat(best1).isNotNull()
        assertThat(best1!!.accuracyMeters).isEqualTo(18f)
        // consumeBest resets window
        assertThat(window.consumeBest()).isNull()

        // Excellent fix <= 12m triggers early stop
        assertThat(window.offer(RawLocationSample(13.7504, 100.5000, 11f, 5_000L))).isTrue()
        assertThat(window.consumeBest()!!.accuracyMeters).isEqualTo(11f)
    }

    @Test
    fun `continuous walking updates stay responsive without excessive Kalman lag`() {
        val filter = LocationFilter()
        var t = 10_000L
        filter.process(RawLocationSample(13.7500, 100.5000, 10f, t))!!
        // จำลองการเดินต่อเนื่อง 5 ก้าว (ทุก 3 วินาที) เพื่อให้ posterior variance ลู่เข้า
        repeat(4) { i ->
            t += 3_000L
            filter.process(RawLocationSample(13.7500 + (i + 1) * 0.0001, 100.5000, 12f, t))
        }
        // ก้าวถัดไปที่ 13.7506 ด้วย acc=20m ต้องขยับตามไปอย่างน้อย 35% (ไม่โดนดึงกลับ 85%)
        val step5 = filter.process(RawLocationSample(13.7506, 100.5000, 20f, t + 3_000L))!!
        assertThat(step5.latitude).isGreaterThan(13.75035)
    }

    @Test
    fun `rejects out-of-order older timestamp and allows small clock skew in lastLocation`() {
        val filter = LocationFilter()
        assertThat(filter.process(RawLocationSample(13.7500, 100.5000, 10f, 20_000L))).isNotNull()
        assertThat(filter.process(RawLocationSample(13.7510, 100.5000, 10f, 15_000L))).isNull()

        val now = 200_000L
        assertThat(filter.isUsableLastLocation(RawLocationSample(13.75, 100.5, 15f, now + 5_000L), now)).isTrue()
        assertThat(filter.isUsableLastLocation(RawLocationSample(13.75, 100.5, 15f, now + 35_000L), now)).isFalse()
    }

    @Test
    fun `BestLocationWindow returns indoor fallback only when no primary fix exists`() {
        val window = BestLocationWindow()
        assertThat(window.offer(RawLocationSample(13.7500, 100.5000, 65f, 1_000L))).isFalse()
        val fallback = window.consumeBest()
        assertThat(fallback).isNotNull()
        assertThat(fallback!!.accuracyMeters).isEqualTo(65f)

        assertThat(window.offer(RawLocationSample(13.7500, 100.5000, 70f, 2_000L))).isFalse()
        assertThat(window.offer(RawLocationSample(13.7501, 100.5000, 32f, 3_000L))).isFalse()
        val primary = window.consumeBest()
        assertThat(primary).isNotNull()
        assertThat(primary!!.accuracyMeters).isEqualTo(32f)
    }

    @Test
    fun `bypassJumpCheck accepts single sharp burst fix without pendingJump`() {
        val filter = LocationFilter()
        assertThat(filter.process(RawLocationSample(13.7500, 100.5000, 10f, 10_000L))).isNotNull()
        val jumped = filter.process(
            RawLocationSample(13.7550, 100.5000, 15f, 15_000L),
            bypassJumpCheck = true
        )
        assertThat(jumped).isNotNull()
        assertThat(jumped!!.latitude).isWithin(1e-6).of(13.7550)
    }
}
