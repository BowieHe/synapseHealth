package dev.synapsehealth.home

import kotlin.math.abs

data class ScaleWeighingPolicy(
    val normalDeltaKg: Double = HomeDesignTokens.NORMAL_DELTA_KG,
    val anomalyDeltaKg: Double = HomeDesignTokens.ANOMALY_DELTA_KG,
    val undoMs: Long = (HomeDesignTokens.UNDO_SECONDS * 1000).toLong(),
    val impedanceTimeoutMs: Long = (HomeDesignTokens.WAIT_IMPEDANCE_SECONDS * 1000).toLong(),
)

sealed interface ScaleWeighingState {
    data object Idle : ScaleWeighingState
    data class WeighingLive(val weightKg: Double) : ScaleWeighingState
    data class WeightLockedWaitImpedance(
        val weightKg: Double,
        val remainingMs: Long,
    ) : ScaleWeighingState

    data class PendingCommit(
        val weightKg: Double,
        val bodyFatPercent: Double?,
        val deltaKg: Double,
        val remainingMs: Long,
    ) : ScaleWeighingState

    data class AnomalyConfirm(
        val weightKg: Double,
        val bodyFatPercent: Double?,
        val deltaKg: Double,
    ) : ScaleWeighingState

    data class Syncing(
        val weightKg: Double,
        val bodyFatPercent: Double?,
        val deltaKg: Double,
    ) : ScaleWeighingState

    data class Success(
        val weightKg: Double,
        val bodyFatPercent: Double?,
        val deltaKg: Double,
    ) : ScaleWeighingState

    data class Error(
        val message: String,
        val weightKg: Double,
        val bodyFatPercent: Double?,
        val deltaKg: Double,
    ) : ScaleWeighingState

    val isCountingDown: Boolean
        get() = this is WeightLockedWaitImpedance || this is PendingCommit
}

sealed interface ScaleWeighingEvent {
    data class LiveWeight(val weightKg: Double) : ScaleWeighingEvent
    data class WeightLocked(val weightKg: Double) : ScaleWeighingEvent
    data class ImpedanceResult(val weightKg: Double, val bodyFatPercent: Double?) : ScaleWeighingEvent
    data class Tick(val stepMs: Long = 100L) : ScaleWeighingEvent
    data object Undo : ScaleWeighingEvent
    data object ConfirmAnomaly : ScaleWeighingEvent
    data object DiscardAnomaly : ScaleWeighingEvent
    data class SyncFailed(val message: String) : ScaleWeighingEvent
    data object RetrySync : ScaleWeighingEvent
    data object Reset : ScaleWeighingEvent
}

class ScaleWeighingFsm(
    val policy: ScaleWeighingPolicy = ScaleWeighingPolicy(),
) {
    fun isAnomaly(deltaKg: Double): Boolean = abs(deltaKg) > policy.anomalyDeltaKg

    fun transition(
        state: ScaleWeighingState,
        event: ScaleWeighingEvent,
        lastCommittedWeightKg: Double?,
    ): ScaleWeighingState {
        if (event is ScaleWeighingEvent.Reset) return ScaleWeighingState.Idle
        return when (event) {
            ScaleWeighingEvent.Reset -> ScaleWeighingState.Idle
            is ScaleWeighingEvent.LiveWeight -> when {
                // Step-off marker before impedance completes: drop the unfinished weight-only
                // lock and return to listening so the next weigh-in can win.
                event.weightKg <= 0.0 -> when (state) {
                    is ScaleWeighingState.WeightLockedWaitImpedance,
                    is ScaleWeighingState.WeighingLive,
                    -> ScaleWeighingState.Idle
                    else -> state
                }
                else -> when (state) {
                    ScaleWeighingState.Idle,
                    is ScaleWeighingState.WeighingLive,
                    is ScaleWeighingState.WeightLockedWaitImpedance,
                    is ScaleWeighingState.PendingCommit,
                    is ScaleWeighingState.Success,
                    is ScaleWeighingState.Error,
                    -> ScaleWeighingState.WeighingLive(event.weightKg)
                    is ScaleWeighingState.AnomalyConfirm,
                    is ScaleWeighingState.Syncing,
                    -> state
                }
            }

            is ScaleWeighingEvent.WeightLocked -> when (state) {
                is ScaleWeighingState.Syncing,
                is ScaleWeighingState.AnomalyConfirm,
                -> state
                else -> {
                    if (event.weightKg <= 0.0) return state
                    val delta = deltaOf(event.weightKg, lastCommittedWeightKg)
                    if (isAnomaly(delta)) {
                        ScaleWeighingState.AnomalyConfirm(event.weightKg, null, delta)
                    } else {
                        ScaleWeighingState.WeightLockedWaitImpedance(event.weightKg, policy.impedanceTimeoutMs)
                    }
                }
            }

            is ScaleWeighingEvent.ImpedanceResult -> when (state) {
                is ScaleWeighingState.Syncing,
                is ScaleWeighingState.AnomalyConfirm,
                -> state
                else -> {
                    if (event.weightKg <= 0.0) return state
                    val delta = deltaOf(event.weightKg, lastCommittedWeightKg)
                    if (isAnomaly(delta)) {
                        ScaleWeighingState.AnomalyConfirm(event.weightKg, event.bodyFatPercent, delta)
                    } else {
                        ScaleWeighingState.PendingCommit(
                            weightKg = event.weightKg,
                            bodyFatPercent = event.bodyFatPercent,
                            deltaKg = delta,
                            remainingMs = policy.undoMs,
                        )
                    }
                }
            }

            is ScaleWeighingEvent.Tick -> when (state) {
                is ScaleWeighingState.WeightLockedWaitImpedance -> {
                    val remaining = state.remainingMs - event.stepMs
                    if (remaining <= 0L) {
                        val delta = deltaOf(state.weightKg, lastCommittedWeightKg)
                        if (isAnomaly(delta)) {
                            ScaleWeighingState.AnomalyConfirm(state.weightKg, null, delta)
                        } else {
                            ScaleWeighingState.PendingCommit(
                                weightKg = state.weightKg,
                                bodyFatPercent = null,
                                deltaKg = delta,
                                remainingMs = policy.undoMs,
                            )
                        }
                    } else {
                        state.copy(remainingMs = remaining)
                    }
                }

                is ScaleWeighingState.PendingCommit -> {
                    val remaining = state.remainingMs - event.stepMs
                    if (remaining <= 0L) {
                        ScaleWeighingState.Syncing(state.weightKg, state.bodyFatPercent, state.deltaKg)
                    } else {
                        state.copy(remainingMs = remaining)
                    }
                }

                else -> state
            }

            ScaleWeighingEvent.Undo -> when (state) {
                is ScaleWeighingState.PendingCommit,
                is ScaleWeighingState.AnomalyConfirm,
                -> ScaleWeighingState.Idle
                else -> state
            }

            ScaleWeighingEvent.ConfirmAnomaly -> when (state) {
                is ScaleWeighingState.AnomalyConfirm ->
                    ScaleWeighingState.Syncing(state.weightKg, state.bodyFatPercent, state.deltaKg)
                else -> state
            }

            ScaleWeighingEvent.DiscardAnomaly -> when (state) {
                is ScaleWeighingState.AnomalyConfirm -> ScaleWeighingState.Idle
                else -> state
            }

            is ScaleWeighingEvent.SyncFailed -> when (state) {
                is ScaleWeighingState.Syncing ->
                    ScaleWeighingState.Error(event.message, state.weightKg, state.bodyFatPercent, state.deltaKg)
                else -> state
            }

            ScaleWeighingEvent.RetrySync -> when (state) {
                is ScaleWeighingState.Error ->
                    ScaleWeighingState.Syncing(state.weightKg, state.bodyFatPercent, state.deltaKg)
                else -> state
            }
        }
    }

    fun markSyncSucceeded(state: ScaleWeighingState.Syncing): ScaleWeighingState.Success =
        ScaleWeighingState.Success(state.weightKg, state.bodyFatPercent, state.deltaKg)

    private fun deltaOf(weightKg: Double, lastCommittedWeightKg: Double?): Double =
        lastCommittedWeightKg?.let { weightKg - it } ?: 0.0
}
