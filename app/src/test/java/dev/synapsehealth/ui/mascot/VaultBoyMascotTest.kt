package dev.synapsehealth.ui.mascot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultBoyMascotTest {
    @Test
    fun `weighing pose looks down and keeps hand at hip`() {
        assertFalse("称重时不能显示点赞", shouldShowThumbsUp(VaultBoyState.LOOK_DOWN))
        assertTrue("称重时应保持叉腰姿势", keepsHandAtHip(VaultBoyState.LOOK_DOWN))
    }

    @Test
    fun `thumbs up is reserved for a successful sync`() {
        assertTrue(shouldShowThumbsUp(VaultBoyState.THUMBS_UP))
        assertFalse(shouldShowThumbsUp(VaultBoyState.LOOK_DOWN))
        assertFalse(shouldShowThumbsUp(VaultBoyState.CONFUSED))
        assertFalse(shouldShowThumbsUp(VaultBoyState.SYNC))
    }

    @Test
    fun `normal waiting pose keeps hand at hip`() {
        assertTrue(keepsHandAtHip(VaultBoyState.IDLE))
        assertTrue(keepsHandAtHip(VaultBoyState.SYNC))
        assertFalse(keepsHandAtHip(VaultBoyState.THUMBS_UP))
    }
}
