package dev.synapsehealth.home

/**
 * Enforces a minimum interval between BLE scan starts so Android does not reject
 * scans with SCAN_FAILED_SCANNING_TOO_FREQUENTLY.
 */
class ScanRateLimiter(
    private val minIntervalMs: Long = HomeDesignTokens.BLE_SCAN_MIN_INTERVAL_MS,
) {
    private var lastStartAtMs: Long? = null

    fun delayBeforeNextStart(nowMs: Long): Long {
        val last = lastStartAtMs ?: return 0L
        val elapsed = (nowMs - last).coerceAtLeast(0L)
        return (minIntervalMs - elapsed).coerceAtLeast(0L)
    }

    fun markStarted(nowMs: Long) {
        lastStartAtMs = nowMs
    }

    fun reset() {
        lastStartAtMs = null
    }
}
