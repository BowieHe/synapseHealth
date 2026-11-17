package dev.garminhealthsync.data.healthconnect

import androidx.health.connect.client.records.StepsRecord
import dev.garminhealthsync.domain.GarminHealthMapper
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StepsWriterTest {
    @Test
    fun `missing permission stops write`() = runBlocking {
        val gateway = FakeStepsGateway(false)
        val steps = GarminHealthMapper.steps(LocalDate.parse("2026-03-08"), ZoneId.of("UTC"), 1234)!!

        assertTrue(runCatching { StepsWriter(gateway).write(listOf(steps), 42) }.isFailure)
        assertTrue(gateway.records.isEmpty())
    }

    @Test
    fun `writes records with stable id and supplied version`() = runBlocking {
        val gateway = FakeStepsGateway(true)
        val steps = GarminHealthMapper.steps(LocalDate.parse("2026-03-08"), ZoneId.of("UTC"), 1234)!!

        StepsWriter(gateway).write(listOf(steps), 42)

        assertEquals(1, gateway.records.size)
        assertEquals("garmin-steps-2026-03-08", gateway.records.single().metadata.clientRecordId)
        assertEquals(42L, gateway.records.single().metadata.clientRecordVersion)
    }

    private class FakeStepsGateway(private val permitted: Boolean) : StepsGateway {
        val records = mutableListOf<StepsRecord>()
        override suspend fun hasWritePermission() = permitted
        override suspend fun insert(records: List<StepsRecord>) { this.records.addAll(records) }
    }
}