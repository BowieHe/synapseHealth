package dev.synapsehealth.ui.mascot

internal fun syncMascotState(busy: Boolean, hasError: Boolean, manualSyncCompleted: Boolean): VaultBoyState = when {
    busy -> VaultBoyState.SYNC
    hasError -> VaultBoyState.CONFUSED
    manualSyncCompleted -> VaultBoyState.THUMBS_UP
    else -> VaultBoyState.IDLE
}
