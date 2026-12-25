package dev.synapsehealth.home

enum class SyncPipelineStatus { Idle, Active, Error, Paused }

data class SyncPipelineState(
    val status: SyncPipelineStatus = SyncPipelineStatus.Idle,
    val progress: Float = 0f,
    val phase: String = "",
)

fun syncPipelineState(
    foreground: Boolean,
    busy: Boolean,
    hasError: Boolean,
    progress: Float,
    phase: String,
): SyncPipelineState = when {
    !foreground -> SyncPipelineState(SyncPipelineStatus.Paused)
    busy -> SyncPipelineState(SyncPipelineStatus.Active, progress.coerceIn(0f, 1f), phase)
    hasError -> SyncPipelineState(SyncPipelineStatus.Error, progress.coerceIn(0f, 1f), phase)
    else -> SyncPipelineState(SyncPipelineStatus.Idle, progress.coerceIn(0f, 1f), phase)
}
