package com.goingdark.app.domain

import com.goingdark.app.data.PersistedState
import com.goingdark.app.data.SavedSnapshot
import org.junit.Assert.*
import org.junit.Test

class RecoveryTest {
    private val both = ActualState(false, false, mapOf(3 to false, 8 to false), listOf(3, 8))

    @Test fun missingSimCannotBeReportedOff() {
        val missing = both.copy(radio = mapOf(3 to false))
        assertFalse(missing.fullyOffline)
        assertNull(missing.callsOn)
        assertEquals(StatusKind.PARTIAL, deriveStatus(missing))
        assertTrue(partialExplanation(missing).contains("8"))
    }

    @Test fun missingSimCannotBeReportedFullyOnline() {
        val missing = both.copy(wifi = true, radio = mapOf(8 to true))
        assertEquals(StatusKind.PARTIAL, deriveStatus(missing))
        assertTrue(missing.callsOn == true)
    }

    @Test fun globalReadingCannotStandInForIndividualSims() {
        val global = both.copy(subs = emptyList(), radio = mapOf(-1 to false))
        assertFalse(global.fullyOffline)
        assertFalse(global.verifiedOfflineFor(both.subs))
    }

    @Test fun verificationRequiresEveryOriginalSim() {
        val dropped = both.copy(subs = listOf(3), radio = mapOf(3 to false))
        assertFalse(dropped.verifiedOfflineFor(both.subs))
        val home = dropped.withExpectedSims(both.radio.keys)
        assertEquals(StatusKind.PARTIAL, deriveStatus(home))
        assertEquals(listOf(8), home.missingSubs)
        assertTrue(both.verifiedOfflineFor(both.subs.reversed()))
    }

    @Test fun restoreIsAvailableAfterInterruptionOrPartialFailure() {
        val state = PersistedState(snapshot = SavedSnapshot(true, false, both.radio))
        assertTrue(state.recoveryPending)
        assertFalse(state.copy(intendedOffline = true).recoveryPending)
        assertFalse(state.copy(snapshot = null).recoveryPending)
    }
}
