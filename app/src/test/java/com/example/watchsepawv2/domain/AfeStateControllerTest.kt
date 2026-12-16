package com.example.watchsepawv2.domain

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AfeStateControllerTest {

    private val r1 = 100.0
    private val r2 = 500.0

    @Test
    fun `unknown distance means tracking`() {
        val d = AfeStateController().evaluate(null, r1, r2)
        assertThat(d.state).isEqualTo(AfeControlState.STATE_2_TRACKING)
        assertThat(d.sound).isNull()
    }

    @Test
    fun `state boundaries follow r1 and r2`() {
        assertThat(AfeStateController.stateFor(50.0, r1, r2)).isEqualTo(AfeControlState.STATE_1_HOME)
        assertThat(AfeStateController.stateFor(100.0, r1, r2)).isEqualTo(AfeControlState.STATE_1_HOME)
        assertThat(AfeStateController.stateFor(101.0, r1, r2)).isEqualTo(AfeControlState.STATE_2_TRACKING)
        assertThat(AfeStateController.stateFor(500.0, r1, r2)).isEqualTo(AfeControlState.STATE_2_TRACKING)
        assertThat(AfeStateController.stateFor(501.0, r1, r2)).isEqualTo(AfeControlState.STATE_3_ALERT)
    }

    @Test
    fun `leaving home plays homeOut once and not again while still outside`() {
        val c = AfeStateController()
        c.evaluate(50.0, r1, r2)
        val out = c.evaluate(200.0, r1, r2)
        assertThat(out.sound).isEqualTo(AlertSound.HOME_OUT)
        assertThat(out.safeZoneChanged).isTrue()
        val again = c.evaluate(250.0, r1, r2)
        assertThat(again.sound).isNull()
        assertThat(again.safeZoneChanged).isFalse()
    }

    @Test
    fun `leaving the area plays safeZoneOut and returning plays safeZoneIn`() {
        val c = AfeStateController()
        assertThat(c.evaluate(900.0, r1, r2).sound).isEqualTo(AlertSound.SAFE_ZONE_OUT)
        assertThat(c.evaluate(10.0, r1, r2).sound).isEqualTo(AlertSound.SAFE_ZONE_IN)
    }

    @Test
    fun `coming back from outside area into tracking zone is silent`() {
        val c = AfeStateController()
        c.evaluate(900.0, r1, r2)
        assertThat(c.evaluate(300.0, r1, r2).sound).isNull()
    }

    @Test
    fun `stateChanged only when state actually changes`() {
        val c = AfeStateController()
        assertThat(c.evaluate(10.0, r1, r2).stateChanged).isTrue()
        assertThat(c.evaluate(20.0, r1, r2).stateChanged).isFalse()
        assertThat(c.evaluate(300.0, r1, r2).stateChanged).isTrue()
    }

    @Test
    fun `requires 2 consecutive out-of-area readings when confirmation is enabled`() {
        val c = AfeStateController(outOfAreaConfirmCount = 2)
        c.evaluate(50.0, r1, r2)

        val first = c.evaluate(600.0, r1, r2)
        assertThat(first.state).isEqualTo(AfeControlState.STATE_2_TRACKING)
        assertThat(first.safeZoneStatus).isNotEqualTo(SafeZoneStatus.OUT_OF_AREA)
        assertThat(first.sound).isNotEqualTo(AlertSound.SAFE_ZONE_OUT)
        assertThat(first.pendingAlertConfirmation).isTrue()

        val second = c.evaluate(620.0, r1, r2)
        assertThat(second.state).isEqualTo(AfeControlState.STATE_3_ALERT)
        assertThat(second.safeZoneStatus).isEqualTo(SafeZoneStatus.OUT_OF_AREA)
        assertThat(second.sound).isEqualTo(AlertSound.SAFE_ZONE_OUT)
        assertThat(second.pendingAlertConfirmation).isFalse()
    }

    @Test
    fun `resets out-of-area confirmation counter if next reading returns inside`() {
        val c = AfeStateController(outOfAreaConfirmCount = 2)
        c.evaluate(50.0, r1, r2)

        val spike = c.evaluate(600.0, r1, r2)
        assertThat(spike.pendingAlertConfirmation).isTrue()

        val backInside = c.evaluate(80.0, r1, r2)
        assertThat(backInside.state).isEqualTo(AfeControlState.STATE_1_HOME)
        assertThat(backInside.pendingAlertConfirmation).isFalse()

        val anotherSpike = c.evaluate(610.0, r1, r2)
        assertThat(anotherSpike.state).isEqualTo(AfeControlState.STATE_2_TRACKING)
        assertThat(anotherSpike.pendingAlertConfirmation).isTrue()
    }
}

class LatTriggerBufferTest {

    @Test
    fun `zeros before any one are ignored`() {
        val b = LatTriggerBuffer()
        repeat(20) { assertThat(b.update(0)).isFalse() }
    }

    @Test
    fun `triggers when at least 6 of 10 are ones`() {
        val b = LatTriggerBuffer()
        val results = listOf(1, 1, 1, 1, 1, 1, 0, 0, 0, 0).map { b.update(it) }
        assertThat(results.dropLast(1).none { it }).isTrue()
        assertThat(results.last()).isTrue()
    }

    @Test
    fun `does not trigger with only 5 ones`() {
        val b = LatTriggerBuffer()
        val results = listOf(1, 1, 1, 1, 1, 0, 0, 0, 0, 0).map { b.update(it) }
        assertThat(results.last()).isFalse()
    }

    @Test
    fun `buffer resets after each decision`() {
        val b = LatTriggerBuffer()
        repeat(10) { b.update(1) }
        assertThat(b.update(0)).isFalse() // เริ่มรอบใหม่ — 0 ก่อน 1 ถูกข้าม
    }
}
