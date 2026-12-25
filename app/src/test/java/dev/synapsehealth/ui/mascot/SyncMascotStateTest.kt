package dev.synapsehealth.ui.mascot

import org.junit.Assert.assertEquals
import org.junit.Test

class SyncMascotStateTest {
    @Test fun `manual completion keeps thumbs up until another operation`() {
        repeat(3) {
            assertEquals(VaultBoyState.THUMBS_UP, syncMascotState(false, false, true))
        }
        assertEquals(VaultBoyState.SYNC, syncMascotState(true, false, true))
        assertEquals(VaultBoyState.CONFUSED, syncMascotState(false, true, true))
    }

    @Test fun `background success does not change idle pose`() {
        assertEquals(VaultBoyState.IDLE, syncMascotState(false, false, false))
    }
}
