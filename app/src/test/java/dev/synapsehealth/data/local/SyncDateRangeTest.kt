package dev.synapsehealth.data.local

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

    @Test
    fun `resolveIncrementalOuterRange always advances end to today`() {
        assertEquals(
            LocalDate.parse("2026-11-28") to LocalDate.parse("2026-12-28"),
            resolveIncrementalOuterRange(LocalDate.parse("2026-12-28")),
        )
        assertEquals(
            LocalDate.parse("2026-11-29") to LocalDate.parse("2026-12-29"),
            resolveIncrementalOuterRange(LocalDate.parse("2026-12-29")),
        )
    }

    @Test
    fun `resolveBackfillRange computes inclusive window ending on today and clamps out of bounds`() {
        val day = LocalDate.parse("2026-12-28")
        assertEquals(LocalDate.parse("2026-12-22") to day, resolveBackfillRange(7, day))
        assertEquals(LocalDate.parse("2026-11-29") to day, resolveBackfillRange(30, day))
        assertEquals(day to day, resolveBackfillRange(0, day))
        assertEquals(LocalDate.parse("2026-11-29") to day, resolveBackfillRange(90, day))
    }
}
