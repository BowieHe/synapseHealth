package dev.garminhealthsync.worker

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
}