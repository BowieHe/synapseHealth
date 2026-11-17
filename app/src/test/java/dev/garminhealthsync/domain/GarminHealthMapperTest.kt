package dev.garminhealthsync.domain

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GarminHealthMapperTest {
    @Test
    fun `daily steps use local midnight boundaries and stable id`() {
        val result = GarminHealthMapper.steps(
            LocalDate.parse("2026-03-08"),
            ZoneId.of("America/New_York"),
            1234,
        )!!

        assertEquals("garmin-steps-2026-03-08", result.clientRecordId)
        assertEquals(1234L, result.count)
        assertEquals(Instant.parse("2026-03-08T05:00:00Z"), result.startTime)
        assertEquals(Instant.parse("2026-03-09T04:00:00Z"), result.endTime)
    }

    @Test
    fun `missing and negative steps produce no record`() {
        val day = LocalDate.parse("2026-01-01")
        val zone = ZoneId.of("UTC")

        assertNull(GarminHealthMapper.steps(day, zone, null))
        assertNull(GarminHealthMapper.steps(day, zone, -1))
        assertNull(GarminHealthMapper.steps(day, zone, 0))
        assertNull(GarminHealthMapper.steps(day, zone, 1_000_001))
    }
}