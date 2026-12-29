package dev.synapsehealth.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScaleWeighingFsmTest {
    private val fsm = ScaleWeighingFsm(
        ScaleWeighingPolicy(
            normalDeltaKg = 3.0,
            anomalyDeltaKg = 5.0,
            undoMs = 5_000L,
            impedanceTimeoutMs = 4_500L,
        ),
    )

    @Test
    fun `normal two phase weigh enters five second undo then syncing`() {
        var state: ScaleWeighingState = ScaleWeighingState.Idle
        state = fsm.transition(state, ScaleWeighingEvent.LiveWeight(81.2), 81.30)
        assertTrue(state is ScaleWeighingState.WeighingLive)

        state = fsm.transition(state, ScaleWeighingEvent.WeightLocked(81.10), 81.30)
        assertTrue(state is ScaleWeighingState.WeightLockedWaitImpedance)

        state = fsm.transition(state, ScaleWeighingEvent.ImpedanceResult(81.10, 25.3), 81.30)
        state as ScaleWeighingState.PendingCommit
        assertEquals(25.3, state.bodyFatPercent!!, 0.001)
        assertEquals(-0.2, state.deltaKg, 0.001)
        assertEquals(5_000L, state.remainingMs)

        repeat(49) {
            state = fsm.transition(state, ScaleWeighingEvent.Tick(100L), 81.30)
            assertTrue(state is ScaleWeighingState.PendingCommit)
        }
        state = fsm.transition(state, ScaleWeighingEvent.Tick(100L), 81.30)
        assertTrue(state is ScaleWeighingState.Syncing)
    }

    @Test
    fun `impedance timeout silently degrades to weight only pending commit`() {
        var state = fsm.transition(ScaleWeighingState.Idle, ScaleWeighingEvent.WeightLocked(82.0), 81.30)
        repeat(45) {
            state = fsm.transition(state, ScaleWeighingEvent.Tick(100L), 81.30)
        }
        state as ScaleWeighingState.PendingCommit
        assertEquals(null, state.bodyFatPercent)
        assertEquals(0.7, state.deltaKg, 0.001)
        assertTrue(state.remainingMs == 5_000L)
    }

    @Test
    fun `undo discards pending measurement without writing`() {
        val pending = fsm.transition(
            fsm.transition(ScaleWeighingState.Idle, ScaleWeighingEvent.WeightLocked(80.9), 81.30),
            ScaleWeighingEvent.ImpedanceResult(80.9, 25.0),
            81.30,
        )
        val afterUndo = fsm.transition(pending, ScaleWeighingEvent.Undo, 81.30)
        assertEquals(ScaleWeighingState.Idle, afterUndo)
    }

    @Test
    fun `abnormal delta above five kg requires manual confirmation`() {
        val state = fsm.transition(
            ScaleWeighingState.Idle,
            ScaleWeighingEvent.WeightLocked(87.5),
            81.30,
        )
        state as ScaleWeighingState.AnomalyConfirm
        assertEquals(6.2, state.deltaKg, 0.001)

        val confirmed = fsm.transition(state, ScaleWeighingEvent.ConfirmAnomaly, 81.30)
        assertTrue(confirmed is ScaleWeighingState.Syncing)

        val discarded = fsm.transition(state, ScaleWeighingEvent.DiscardAnomaly, 81.30)
        assertEquals(ScaleWeighingState.Idle, discarded)
    }

    @Test
    fun `sync failure can be retried from error state`() {
        val syncing = ScaleWeighingState.Syncing(81.1, 25.3, -0.2)
        val failed = fsm.transition(syncing, ScaleWeighingEvent.SyncFailed("hc failed"), 81.30)
        failed as ScaleWeighingState.Error
        assertEquals("hc failed", failed.message)
        val retried = fsm.transition(failed, ScaleWeighingEvent.RetrySync, 81.30)
        assertTrue(retried is ScaleWeighingState.Syncing)
    }

    @Test
    fun `step-off before impedance returns to idle and lets reweigh body-fat round win`() {
        var state: ScaleWeighingState = fsm.transition(
            ScaleWeighingState.Idle,
            ScaleWeighingEvent.WeightLocked(80.7),
            80.0,
        )
        assertTrue(state is ScaleWeighingState.WeightLockedWaitImpedance)

        // User steps off before body fat measurement completes.
        state = fsm.transition(state, ScaleWeighingEvent.LiveWeight(0.0), 80.0)
        assertEquals(ScaleWeighingState.Idle, state)

        // Second weigh-in starts impedance measurement at 79.7 kg and finishes with body fat.
        state = fsm.transition(state, ScaleWeighingEvent.LiveWeight(79.5), 80.0)
        assertTrue(state is ScaleWeighingState.WeighingLive)
        state = fsm.transition(state, ScaleWeighingEvent.WeightLocked(79.7), 80.0)
        state as ScaleWeighingState.WeightLockedWaitImpedance
        assertEquals(79.7, state.weightKg, 0.001)

        state = fsm.transition(state, ScaleWeighingEvent.ImpedanceResult(79.7, 21.5), 80.0)
        state as ScaleWeighingState.PendingCommit
        assertEquals(79.7, state.weightKg, 0.001)
        assertEquals(21.5, state.bodyFatPercent!!, 0.001)
    }

    @Test
    fun `pending commit is replaced by a new weigh-in round instead of committing old weight`() {
        val pending: ScaleWeighingState = fsm.transition(
            fsm.transition(ScaleWeighingState.Idle, ScaleWeighingEvent.WeightLocked(80.7), 80.0),
            ScaleWeighingEvent.ImpedanceResult(80.7, 22.0),
            80.0,
        )
        assertTrue(pending is ScaleWeighingState.PendingCommit)

        // User steps back on during the undo countdown.
        val live = fsm.transition(pending, ScaleWeighingEvent.LiveWeight(79.6), 80.0)
        assertTrue(live is ScaleWeighingState.WeighingLive)

        // A fresh lock directly from PendingCommit also restarts impedance wait with the new weight.
        val relocked = fsm.transition(pending, ScaleWeighingEvent.WeightLocked(79.7), 80.0)
        relocked as ScaleWeighingState.WeightLockedWaitImpedance
        assertEquals(79.7, relocked.weightKg, 0.001)
        assertEquals(4_500L, relocked.remainingMs)

        // A new impedance result arriving during PendingCommit updates the pending weight.
        val updatedPending = fsm.transition(pending, ScaleWeighingEvent.ImpedanceResult(79.7, 21.8), 80.0)
        updatedPending as ScaleWeighingState.PendingCommit
        assertEquals(79.7, updatedPending.weightKg, 0.001)
        assertEquals(5_000L, updatedPending.remainingMs)
    }

    @Test
    fun `success state stays in success until a new measurement or sync begins`() {
        val syncing = ScaleWeighingState.Syncing(79.7, 21.8, -0.3)
        val success = fsm.markSyncSucceeded(syncing)
        val afterTicks = fsm.transition(success, ScaleWeighingEvent.Tick(100L), 79.7)
        assertTrue(afterTicks is ScaleWeighingState.Success)

        val nextRound = fsm.transition(success, ScaleWeighingEvent.LiveWeight(80.1), 79.7)
        assertTrue(nextRound is ScaleWeighingState.WeighingLive)
    }
}

class ScanRateLimiterTest {
    @Test
    fun `enforces thirty second debounce between scan starts`() {
        val limiter = ScanRateLimiter(30_000L)
        assertEquals(0L, limiter.delayBeforeNextStart(1_000L))
        limiter.markStarted(1_000L)
        assertEquals(20_000L, limiter.delayBeforeNextStart(11_000L))
        assertEquals(0L, limiter.delayBeforeNextStart(31_000L))
    }
}

class ScaleDeviceMatcherTest {
    @Test
    fun `identifies scales by service uuid name and manufacturer data without mac`() {
        assertEquals(
            "xiaomi.s400",
            DefaultScaleDeviceMatcher.identify(ScaleBroadcastPacket(deviceName = "SCALE S400")),
        )
        assertEquals(
            "xiaomi.mi-scale",
            DefaultScaleDeviceMatcher.identify(
                ScaleBroadcastPacket(
                    deviceName = "",
                    serviceUuids = setOf("0000181b-0000-1000-8000-00805f9b34fb"),
                ),
            ),
        )
        assertEquals(
            "afu.wl-tz-a1",
            DefaultScaleDeviceMatcher.identify(ScaleBroadcastPacket(deviceName = "AFU-WL-TZ-A1")),
        )
        assertEquals(
            "afu.bh-tz-b1",
            DefaultScaleDeviceMatcher.identify(
                ScaleBroadcastPacket(
                    deviceName = "AFU-BH",
                    serviceUuids = setOf("0000fc50-0000-1000-8000-00805f9b34fb"),
                ),
            ),
        )
    }
}

class SyncPipelineStateTest {
    @Test
    fun `pipeline reflects foreground sync error and paused states`() {
        assertEquals(
            SyncPipelineStatus.Paused,
            syncPipelineState(foreground = false, busy = false, hasError = false, progress = 0f, phase = "").status,
        )
        assertEquals(
            SyncPipelineStatus.Active,
            syncPipelineState(foreground = true, busy = true, hasError = false, progress = 0.5f, phase = "steps").status,
        )
        assertEquals(
            SyncPipelineStatus.Error,
            syncPipelineState(foreground = true, busy = false, hasError = true, progress = 0f, phase = "").status,
        )
    }
}
