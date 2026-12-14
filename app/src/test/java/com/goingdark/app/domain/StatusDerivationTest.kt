package com.goingdark.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StatusDerivationTest {

    @Test
    fun allOffIsOffline() {
        val actual = ActualState(wifi = false, data = false, radio = mapOf(1 to false), subs = listOf(1))
        assertTrue(actual.fullyOffline)
        assertEquals(StatusKind.OFFLINE, deriveStatus(actual))
    }

    @Test
    fun dualSimRadioOnIsNotOffline() {
        val actual = ActualState(
            wifi = false,
            data = false,
            radio = mapOf(1 to false, 2 to true),
            subs = listOf(1, 2),
        )
        assertFalse(actual.fullyOffline)
        assertEquals(StatusKind.PARTIAL, deriveStatus(actual))
        assertTrue(partialExplanation(actual).contains("radio"))
    }

    @Test
    fun radioOnWithWifiIsOnline() {
        val actual = ActualState(wifi = true, data = false, radio = mapOf(1 to true), subs = listOf(1))
        assertEquals(StatusKind.ONLINE, deriveStatus(actual))
    }

    @Test
    fun unknownStateIsUnknown() {
        assertEquals(StatusKind.UNKNOWN, deriveStatus(null))
    }

    @Test
    fun unreadableFieldsArePartial() {
        val actual = ActualState(wifi = null, data = false, radio = mapOf(1 to false), subs = listOf(1))
        assertEquals(StatusKind.PARTIAL, deriveStatus(actual))
    }
}
