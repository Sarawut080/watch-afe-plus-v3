package com.example.watchsepawv2.domain

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SkinTempPolicyTest {

    @Test
    fun `API 36 requires READ_SKIN_TEMPERATURE even when BODY_SENSORS and READ_HEART_RATE are granted`() {
        val legacyGranted = setOf(
            PermissionPlan.BODY_SENSORS,
            PermissionPlan.BODY_SENSORS_BACKGROUND,
            PermissionPlan.READ_HEART_RATE,
            PermissionPlan.READ_HEALTH_DATA_IN_BACKGROUND,
            PermissionPlan.FINE_LOCATION,
            PermissionPlan.BACKGROUND_LOCATION,
            PermissionPlan.POST_NOTIFICATIONS
        )
        // จำลองอาการจริงบน Galaxy Watch 5 (Wear OS 6 / API 36): มีสิทธิ์ครบยกเว้น READ_SKIN_TEMPERATURE
        assertThat(PermissionPlan.hasSkinTemperaturePermission(36, legacyGranted)).isFalse()
        assertThat(PermissionPlan.steps(36, legacyGranted))
            .containsExactly(listOf(PermissionPlan.READ_SKIN_TEMPERATURE))

        val fullGranted = legacyGranted + PermissionPlan.READ_SKIN_TEMPERATURE
        assertThat(PermissionPlan.hasSkinTemperaturePermission(36, fullGranted)).isTrue()
        assertThat(PermissionPlan.steps(36, fullGranted)).isEmpty()
    }

    @Test
    fun `API 36 fresh install asks granular health permissions in steps`() {
        val steps = PermissionPlan.steps(36, emptySet())
        assertThat(steps).hasSize(3)
        assertThat(steps[0]).containsExactly(
            PermissionPlan.POST_NOTIFICATIONS,
            PermissionPlan.READ_HEART_RATE,
            PermissionPlan.READ_SKIN_TEMPERATURE,
            PermissionPlan.FINE_LOCATION
        )
        assertThat(steps[1]).containsExactly(PermissionPlan.BACKGROUND_LOCATION)
        assertThat(steps[2]).containsExactly(PermissionPlan.READ_HEALTH_DATA_IN_BACKGROUND)
    }

    @Test
    fun `API 33 still uses BODY_SENSORS for skin temperature`() {
        assertThat(PermissionPlan.hasSkinTemperaturePermission(33, emptySet())).isFalse()
        assertThat(PermissionPlan.hasSkinTemperaturePermission(33, setOf(PermissionPlan.BODY_SENSORS))).isTrue()
    }

    @Test
    fun `canStartService accepts either legacy BODY_SENSORS or API 36 READ_HEART_RATE`() {
        assertThat(
            PermissionPlan.canStartService(setOf(PermissionPlan.FINE_LOCATION, PermissionPlan.READ_HEART_RATE))
        ).isTrue()
        assertThat(
            PermissionPlan.canStartService(setOf(PermissionPlan.FINE_LOCATION, PermissionPlan.BODY_SENSORS))
        ).isTrue()
    }

    @Test
    fun `uses ON_DEMAND first when foreground and no reading yet`() {
        val mode = SkinTempPolicy.desiredMode(
            wanted = true,
            connected = true,
            hasPermission = true,
            continuousSupported = true,
            onDemandSupported = true,
            uiInForeground = true,
            hasValidReading = false,
            onDemandTimedOut = false
        )
        assertThat(mode).isEqualTo(SkinTrackerMode.ON_DEMAND)
    }

    @Test
    fun `switches from ON_DEMAND to CONTINUOUS after first valid reading or background or timeout`() {
        // ได้ค่าแรกแล้ว -> สลับเป็น CONTINUOUS ทันที
        assertThat(
            SkinTempPolicy.desiredMode(
                wanted = true, connected = true, hasPermission = true,
                continuousSupported = true, onDemandSupported = true,
                uiInForeground = true, hasValidReading = true, onDemandTimedOut = false
            )
        ).isEqualTo(SkinTrackerMode.CONTINUOUS)

        // จอดับ/ออกพื้นหลังก่อนวัดด่วนเสร็จ -> ห้ามค้าง ON_DEMAND ใน background ตามกฎ Samsung SDK
        assertThat(
            SkinTempPolicy.desiredMode(
                wanted = true, connected = true, hasPermission = true,
                continuousSupported = true, onDemandSupported = true,
                uiInForeground = false, hasValidReading = false, onDemandTimedOut = false
            )
        ).isEqualTo(SkinTrackerMode.CONTINUOUS)

        // วัดด่วนครบเวลา 25 วิแล้วยังไม่ได้ค่า -> ถอยกลับเป็น CONTINUOUS
        assertThat(
            SkinTempPolicy.desiredMode(
                wanted = true, connected = true, hasPermission = true,
                continuousSupported = true, onDemandSupported = true,
                uiInForeground = true, hasValidReading = false, onDemandTimedOut = true
            )
        ).isEqualTo(SkinTrackerMode.CONTINUOUS)
    }

    @Test
    fun `returns NONE when not wanted or missing permission or disconnected`() {
        assertThat(
            SkinTempPolicy.desiredMode(
                wanted = false, connected = true, hasPermission = true,
                continuousSupported = true, onDemandSupported = true,
                uiInForeground = true, hasValidReading = false, onDemandTimedOut = false
            )
        ).isEqualTo(SkinTrackerMode.NONE)

        assertThat(
            SkinTempPolicy.desiredMode(
                wanted = true, connected = true, hasPermission = false,
                continuousSupported = true, onDemandSupported = true,
                uiInForeground = true, hasValidReading = false, onDemandTimedOut = false
            )
        ).isEqualTo(SkinTrackerMode.NONE)
    }

    @Test
    fun `flush policy only flushes CONTINUOUS mode with cooldown and periodic interval`() {
        // ห้าม flush ถ้าอยู่ในโหมด ON_DEMAND หรือ NONE
        assertThat(SkinTempPolicy.shouldFlush(SkinTrackerMode.ON_DEMAND, 100_000L, 0L, force = true)).isFalse()
        assertThat(SkinTempPolicy.shouldFlush(SkinTrackerMode.NONE, 100_000L, 0L, force = true)).isFalse()

        // CONTINUOUS: force (เช่น เปิดหน้าจอ) ต้องห่างอย่างน้อย 15 วินาที
        assertThat(SkinTempPolicy.shouldFlush(SkinTrackerMode.CONTINUOUS, 10_000L, 1_000L, force = true)).isFalse()
        assertThat(SkinTempPolicy.shouldFlush(SkinTrackerMode.CONTINUOUS, 16_000L, 1_000L, force = true)).isTrue()

        // CONTINUOUS: รอบปกติใน background ทุก 60 วินาที
        assertThat(SkinTempPolicy.shouldFlush(SkinTrackerMode.CONTINUOUS, 59_000L, 1_000L, force = false)).isFalse()
        assertThat(SkinTempPolicy.shouldFlush(SkinTrackerMode.CONTINUOUS, 61_000L, 1_000L, force = false)).isTrue()
    }
}
