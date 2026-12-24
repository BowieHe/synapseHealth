package dev.garminhealthsync.worker

import java.time.Duration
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
    fun `schedules daily sync at next 09 00 local window`() {
        val zone = ZoneId.of("Asia/Shanghai")
        val morning = ZonedDateTime.of(2026, 12, 24, 8, 15, 0, 0, zone)
        assertEquals(Duration.ofMinutes(45), delayUntilNextDailyWindow(morning))

        val afternoon = ZonedDateTime.of(2026, 12, 24, 15, 0, 0, 0, zone)
        assertEquals(Duration.ofHours(18), delayUntilNextDailyWindow(afternoon))

        val exactNine = ZonedDateTime.of(2026, 12, 24, 9, 0, 0, 0, zone)
        assertEquals(Duration.ofHours(24), delayUntilNextDailyWindow(exactNine))
    }

    @Test
    fun `skips background sync when manual or previous sync succeeded within 6 hours`() {
        val now = 1_700_000_000_000L
        assertTrue(shouldSkipBackgroundSync(lastSuccessMillis = now - Duration.ofHours(2).toMillis(), nowMillis = now))
        assertFalse(shouldSkipBackgroundSync(lastSuccessMillis = now - Duration.ofHours(7).toMillis(), nowMillis = now))
        assertFalse(shouldSkipBackgroundSync(lastSuccessMillis = 0L, nowMillis = now))
    }
}
