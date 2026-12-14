package com.goingdark.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineLockTest {

    @Test
    fun disablesReEnabledWifiAndDataWhileOffline() {
        val wifiOnly = evaluateOfflineLock(
            intendedOffline = true,
            operationInFlight = false,
            wifiOn = true,
            dataOn = false,
        )
        assertTrue(wifiOnly.any)
        assertTrue(wifiOnly.disableWifi)
        assertFalse(wifiOnly.disableData)

        val dataOnly = evaluateOfflineLock(
            intendedOffline = true,
            operationInFlight = false,
            wifiOn = false,
            dataOn = true,
        )
        assertTrue(dataOnly.any)
        assertFalse(dataOnly.disableWifi)
        assertTrue(dataOnly.disableData)

        val both = evaluateOfflineLock(
            intendedOffline = true,
            operationInFlight = false,
            wifiOn = true,
            dataOn = true,
        )
        assertEquals(OfflineLockTargets(disableWifi = true, disableData = true), both)
    }

    @Test
    fun doesNothingWhenAlreadyOffOrOnline() {
        val alreadyOff = evaluateOfflineLock(
            intendedOffline = true,
            operationInFlight = false,
            wifiOn = false,
            dataOn = false,
        )
        assertFalse(alreadyOff.any)

        val online = evaluateOfflineLock(
            intendedOffline = false,
            operationInFlight = false,
            wifiOn = true,
            dataOn = true,
        )
        assertFalse(online.any)
    }

    @Test
    fun yieldsDuringInFlightTransition() {
        val restoringOnline = evaluateOfflineLock(
            intendedOffline = true,
            operationInFlight = true,
            wifiOn = true,
            dataOn = true,
        )
        assertFalse(restoringOnline.any)
    }

    @Test
    fun detectsWifiEnablingAndEnabledStatesOnly() {
        assertFalse(isWifiStateTurningOnOrOn(0)) // WIFI_STATE_DISABLING
        assertFalse(isWifiStateTurningOnOrOn(1)) // WIFI_STATE_DISABLED
        assertTrue(isWifiStateTurningOnOrOn(2))  // WIFI_STATE_ENABLING
        assertTrue(isWifiStateTurningOnOrOn(3))  // WIFI_STATE_ENABLED
        assertFalse(isWifiStateTurningOnOrOn(4)) // WIFI_STATE_UNKNOWN
    }
}
