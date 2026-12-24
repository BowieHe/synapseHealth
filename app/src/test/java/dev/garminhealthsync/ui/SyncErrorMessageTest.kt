package dev.garminhealthsync.ui

import dev.garminhealthsync.R
import dev.garminhealthsync.data.garmin.PersonalApiException
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Test

class SyncErrorMessageTest {
    @Test
    fun `sync asks for a key before checking health connect`() {
        assertEquals(SyncAction.EnterKey, syncAction(hasKey = false, available = false, permissionGranted = false))
    }

    @Test
    fun `sync checks availability and permissions when key is saved`() {
        assertEquals(SyncAction.Unavailable, syncAction(hasKey = true, available = false, permissionGranted = false))
        assertEquals(SyncAction.PermissionRequired, syncAction(hasKey = true, available = true, permissionGranted = false))
        assertEquals(SyncAction.Sync, syncAction(hasKey = true, available = true, permissionGranted = true))
    }

    @Test
    fun `maps error categories to localized string resources without leaking messages`() {
        assertEquals(R.string.error_key_invalid, syncErrorMessageRes(PersonalApiException(401)))
        assertEquals(R.string.error_rate_limited, syncErrorMessageRes(PersonalApiException(429)))
        assertEquals(R.string.error_garmin_unavailable, syncErrorMessageRes(PersonalApiException(503)))
        assertEquals(R.string.error_network, syncErrorMessageRes(IOException("secret-example")))
        assertEquals(R.string.error_permission_revoked, syncErrorMessageRes(SecurityException("denied")))
        assertEquals(R.string.error_generic, syncErrorMessageRes(IllegalStateException("internal")))
    }
}
