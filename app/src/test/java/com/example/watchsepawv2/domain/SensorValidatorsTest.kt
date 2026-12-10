package com.example.watchsepawv2.domain

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SensorValidatorsTest {

    @Test
    fun `heart rate zero is rejected`() {
        assertThat(SensorValidators.validateHeartRate(0f, 3, 50, 120)).isNull()
    }

    @Test
    fun `heart rate with no contact is rejected`() {
        assertThat(SensorValidators.validateHeartRate(70f, SensorValidators.SENSOR_STATUS_NO_CONTACT, 50, 120)).isNull()
    }

    @Test
    fun `heart rate NaN and absurd values are rejected`() {
        assertThat(SensorValidators.validateHeartRate(Float.NaN, 3, 50, 120)).isNull()
        assertThat(SensorValidators.validateHeartRate(400f, 3, 50, 120)).isNull()
    }

    @Test
    fun `heart rate status low normal high`() {
        assertThat(SensorValidators.validateHeartRate(40f, 3, 50, 120)!!.status).isEqualTo(-1)
        assertThat(SensorValidators.validateHeartRate(70f, 3, 50, 120)!!.status).isEqualTo(0)
        assertThat(SensorValidators.validateHeartRate(130f, 3, 50, 120)!!.status).isEqualTo(1)
        assertThat(SensorValidators.validateHeartRate(120f, 3, 50, 120)!!.status).isEqualTo(0)
    }

    @Test
    fun `skin temperature rejects failed measurement`() {
        assertThat(SensorValidators.validateSkinTemperature(33f, -1, 37f)).isNull()
    }

    @Test
    fun `skin temperature rejects zero and out of range`() {
        assertThat(SensorValidators.validateSkinTemperature(0f, 0, 37f)).isNull()
        assertThat(SensorValidators.validateSkinTemperature(60f, 0, 37f)).isNull()
        assertThat(SensorValidators.validateSkinTemperature(Float.NaN, 0, 37f)).isNull()
    }

    @Test
    fun `skin temperature fever flag follows max`() {
        assertThat(SensorValidators.validateSkinTemperature(36.5f, 0, 37f)!!.status).isEqualTo(0)
        assertThat(SensorValidators.validateSkinTemperature(37.5f, 0, 37f)!!.status).isEqualTo(1)
    }
}

class DistanceCalculatorTest {
    @Test
    fun `same point is zero`() {
        assertThat(DistanceCalculator.metersBetween(13.75, 100.5, 13.75, 100.5)).isEqualTo(0)
    }

    @Test
    fun `one degree of latitude is about 111 km`() {
        val km = DistanceCalculator.kilometersBetween(0.0, 0.0, 1.0, 0.0)
        assertThat(km).isWithin(0.5).of(111.19)
    }

    @Test
    fun `bangkok to chiang mai is about 580 km`() {
        val km = DistanceCalculator.kilometersBetween(13.7563, 100.5018, 18.7883, 98.9853)
        assertThat(km).isWithin(15.0).of(583.0)
    }

    @Test
    fun `antipodal points do not produce NaN`() {
        val km = DistanceCalculator.kilometersBetween(0.0, 0.0, 0.0, 180.0)
        assertThat(km.isNaN()).isFalse()
        assertThat(km).isWithin(1.0).of(20015.0)
    }

    @Test
    fun `small distance in meters`() {
        // ~0.001 deg lat ≈ 111 m
        assertThat(DistanceCalculator.metersBetween(13.0, 100.0, 13.001, 100.0)).isIn(110..112)
    }
}

class AppNavigationPolicyTest {
    @Test
    fun `not logged in goes to login`() {
        assertThat(AppNavigationPolicy.destination(false, false)).isEqualTo(AppNavigationPolicy.Destination.LOGIN)
        assertThat(AppNavigationPolicy.destination(false, true)).isEqualTo(AppNavigationPolicy.Destination.LOGIN)
    }

    @Test
    fun `logged in without selected mode asks for mode`() {
        assertThat(AppNavigationPolicy.destination(true, false)).isEqualTo(AppNavigationPolicy.Destination.SERVICE_SELECTION)
    }

    @Test
    fun `logged in with selected mode skips selection`() {
        assertThat(AppNavigationPolicy.destination(true, true)).isEqualTo(AppNavigationPolicy.Destination.STANDBY)
    }
}
