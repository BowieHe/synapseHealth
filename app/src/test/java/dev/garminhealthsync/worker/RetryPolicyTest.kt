package dev.garminhealthsync.worker

import java.time.Duration
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RetryPolicyTest {
    @Test
    fun `timeout rate limit and server errors are retried`() {
        assertTrue(isRetryableGarminStatus(408))
        assertTrue(isRetryableGarminStatus(429))
        assertTrue(isRetryableGarminStatus(503))
    }

    @Test
    fun `invalid and unauthorized requests are not retried`() {
        assertFalse(isRetryableGarminStatus(400))
        assertFalse(isRetryableGarminStatus(401))
    }

    @Test
    fun `parses and sorts unique sync times with 10 00 default`() {
        assertEquals(listOf(LocalTime.of(10, 0)), parseSyncTimes(null))
        assertEquals(listOf(LocalTime.of(10, 0)), parseSyncTimes(""))
        assertEquals(
            listOf(LocalTime.of(10, 0), LocalTime.of(21, 30)),
            parseSyncTimes("21:30,10:00,10:00,bad"),
        )
        assertEquals("10:00,21:30", formatSyncTimes(listOf(LocalTime.of(21, 30), LocalTime.of(10, 0))))
    }

    @Test
    fun `computes delay until next scheduled slot across single and multiple daily times`() {
        val zone = ZoneId.of("Asia/Shanghai")
        val single = listOf(LocalTime.of(10, 0))
        assertEquals(
            Duration.ofMinutes(90),
            delayUntilNextSync(ZonedDateTime.of(2026, 12, 24, 8, 30, 0, 0, zone), single),
        )
        assertEquals(
            Duration.ofHours(24),
            delayUntilNextSync(ZonedDateTime.of(2026, 12, 24, 10, 0, 0, 0, zone), single),
        )

        val multi = listOf(LocalTime.of(10, 0), LocalTime.of(21, 0))
        assertEquals(
            Duration.ofHours(10).plusMinutes(55),
            delayUntilNextSync(ZonedDateTime.of(2026, 12, 24, 10, 5, 0, 0, zone), multi),
        )
        assertEquals(
            Duration.ofHours(12).plusMinutes(30),
            delayUntilNextSync(ZonedDateTime.of(2026, 12, 24, 21, 30, 0, 0, zone), multi),
        )
        assertEquals(
            ZonedDateTime.of(2026, 12, 25, 10, 0, 0, 0, zone),
            nextScheduledDateTime(ZonedDateTime.of(2026, 12, 24, 21, 30, 0, 0, zone), multi),
        )
    }

    @Test
    fun `skips background sync only when a sync succeeded within 30 minutes`() {
        val now = 1_700_000_000_000L
        assertTrue(shouldSkipBackgroundSync(lastSuccessMillis = now - Duration.ofMinutes(15).toMillis(), nowMillis = now))
        assertFalse(shouldSkipBackgroundSync(lastSuccessMillis = now - Duration.ofMinutes(45).toMillis(), nowMillis = now))
        assertFalse(shouldSkipBackgroundSync(lastSuccessMillis = 0L, nowMillis = now))
    }
}
