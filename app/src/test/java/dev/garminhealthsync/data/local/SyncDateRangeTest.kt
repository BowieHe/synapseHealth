package dev.garminhealthsync.data.local

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class SyncDateRangeTest {
    private val today = LocalDate.parse("2026-12-24")

    @Test
    fun `defaults to recent 30 days when no range is saved`() {
        assertEquals(
            LocalDate.parse("2026-11-24") to today,
            clampSyncDateRange(savedStart = null, savedEnd = null, today = today),
        )
    }

    @Test
    fun `clamps legacy 1 year range to at most 30 days before today`() {
        assertEquals(
            LocalDate.parse("2026-11-24") to today,
            clampSyncDateRange(
                savedStart = today.minusYears(1),
                savedEnd = today,
                today = today,
            ),
        )
    }

    @Test
    fun `preserves custom range within 30 days and clamps future end date`() {
        assertEquals(
            LocalDate.parse("2026-12-10") to LocalDate.parse("2026-12-20"),
            clampSyncDateRange(
                savedStart = LocalDate.parse("2026-12-10"),
                savedEnd = LocalDate.parse("2026-12-20"),
                today = today,
            ),
        )
        assertEquals(
            LocalDate.parse("2026-12-15") to today,
            clampSyncDateRange(
                savedStart = LocalDate.parse("2026-12-15"),
                savedEnd = today.plusDays(5),
                today = today,
            ),
        )
    }
}
