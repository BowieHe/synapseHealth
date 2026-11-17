package dev.garminhealthsync.data.healthconnect

import dev.garminhealthsync.domain.GarminHealthMapper
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class StepsRecordMapperTest {
    @Test
    fun `record retains Garmin date id version count and interval`() {
        val daily = GarminHealthMapper.steps(LocalDate.parse("2026-03-08"), ZoneId.of("UTC"), 1234)!!

        val record = StepsRecordMapper.toRecord(daily, 42)

        assertEquals("garmin-steps-2026-03-08", record.metadata.clientRecordId)
        assertEquals(42L, record.metadata.clientRecordVersion)
        assertEquals(1234L, record.count)
        assertEquals(daily.startTime, record.startTime)
        assertEquals(daily.endTime, record.endTime)
    }
}