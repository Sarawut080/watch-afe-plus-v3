package com.example.watchsepawv2.domain

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ConfigSyncPolicyTest {

    @Test
    fun `first sync always runs immediately`() {
        assertThat(ConfigSyncPolicy.shouldSync(nowMs = 1_000L, lastSyncMs = 0L, force = false)).isTrue()
        assertThat(ConfigSyncPolicy.shouldSync(nowMs = 1_000L, lastSyncMs = 0L, force = true)).isTrue()
    }

    @Test
    fun `force sync respects minimum cooldown`() {
        assertThat(ConfigSyncPolicy.shouldSync(nowMs = 10_000L, lastSyncMs = 1_000L, force = true)).isFalse()
        assertThat(ConfigSyncPolicy.shouldSync(nowMs = 16_000L, lastSyncMs = 1_000L, force = true)).isTrue()
    }

    @Test
    fun `periodic sync waits full 60s interval`() {
        assertThat(ConfigSyncPolicy.shouldSync(nowMs = 59_000L, lastSyncMs = 1_000L, force = false)).isFalse()
        assertThat(ConfigSyncPolicy.shouldSync(nowMs = 61_000L, lastSyncMs = 1_000L, force = false)).isTrue()
    }

    @Test
    fun `detects safe zone changes accurately`() {
        val base = SafeZoneConfig(16.74, 100.19, 100.0, 500.0, "42")
        assertThat(ConfigSyncPolicy.hasChanged(base, base.copy())).isFalse()
        assertThat(ConfigSyncPolicy.hasChanged(base, base.copy(r2 = 1000.0))).isTrue()
        assertThat(ConfigSyncPolicy.hasChanged(base, base.copy(lat = 16.75))).isTrue()
        assertThat(ConfigSyncPolicy.hasChanged(base, base.copy(takecareId = "43"))).isTrue()
    }
}
