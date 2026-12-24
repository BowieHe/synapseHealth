package dev.synapsehealth.data.healthconnect

import dev.synapsehealth.domain.GarminHealthMapper
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Test

class StepsRecordMapperTest {
    @Test
    fun `record retains Garmin date id version count interval and zone offsets`() {
        val zone = ZoneId.of("Asia/Shanghai")
        val daily = GarminHealthMapper.steps(LocalDate.parse("2026-03-08"), zone, 1234)!!

        val record = StepsRecordMapper.toRecord(daily, 42, zone)

        assertEquals("garmin-steps-2026-03-08", record.metadata.clientRecordId)
        assertEquals(42L, record.metadata.clientRecordVersion)
        assertEquals(1234L, record.count)
        assertEquals(daily.startTime, record.startTime)
        assertEquals(daily.endTime, record.endTime)
        assertEquals(ZoneOffset.ofHours(8), record.startZoneOffset)
        assertEquals(ZoneOffset.ofHours(8), record.endZoneOffset)
    }
}