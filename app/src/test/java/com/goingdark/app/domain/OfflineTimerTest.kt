package com.goingdark.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineTimerTest {

    @Test
    fun deadlineIsZeroForManualAndOffsetForTimedPresets() {
        val now = 1_700_000_000_000L
        assertEquals(0L, computeOfflineDeadline(now, OfflineDuration.UNTIL_SWITCHED))
        assertEquals(now + 30L * 60_000L, computeOfflineDeadline(now, OfflineDuration.MIN_30))
        assertEquals(now + 60L * 60_000L, computeOfflineDeadline(now, OfflineDuration.HOUR_1))
        assertEquals(now + 120L * 60_000L, computeOfflineDeadline(now, OfflineDuration.HOUR_2))
        assertEquals(now + 480L * 60_000L, computeOfflineDeadline(now, OfflineDuration.HOUR_8))
    }

    @Test
    fun timerExpirationRequiresActiveOfflineSessionAndPositiveDeadline() {
        val now = 1_700_000_000_000L
        assertFalse(isOfflineTimerExpired(intendedOffline = true, offlineUntilMillis = 0L, nowMillis = now))
        assertFalse(isOfflineTimerExpired(intendedOffline = false, offlineUntilMillis = now - 1_000L, nowMillis = now))
        assertFalse(isOfflineTimerExpired(intendedOffline = true, offlineUntilMillis = now + 5_000L, nowMillis = now))
        assertTrue(isOfflineTimerExpired(intendedOffline = true, offlineUntilMillis = now, nowMillis = now))
        assertTrue(isOfflineTimerExpired(intendedOffline = true, offlineUntilMillis = now - 60_000L, nowMillis = now))
    }

    @Test
    fun remainingDurationFormatsMinutesAndHoursCleanly() {
        val now = 1_700_000_000_000L
        assertNull(formatRemainingDuration(0L, now))
        assertEquals("Restoring…", formatRemainingDuration(now, now))
        assertEquals("1 min left", formatRemainingDuration(now + 15_000L, now))
        assertEquals("30 min left", formatRemainingDuration(now + 30L * 60_000L, now))
        assertEquals("1 hr left", formatRemainingDuration(now + 60L * 60_000L, now))
        assertEquals("1 hr 15 min left", formatRemainingDuration(now + 75L * 60_000L, now))
        assertEquals("8 hr left", formatRemainingDuration(now + 480L * 60_000L, now))
    }
}
