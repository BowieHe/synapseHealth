package dev.garminhealthsync.ui

import dev.garminhealthsync.data.garmin.PersonalApiException
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SyncErrorMessageTest {
    @Test
    fun `unauthorized response asks for new key`() {
        assertEquals("Garmin 密钥无效或已过期，请重新输入。", syncErrorMessage(PersonalApiException(401)))
    }

    @Test
    fun `unexpected errors never expose their messages`() {
        val message = syncErrorMessage(IOException("secret-example"))
        assertFalse(message.contains("secret-example"))
        assertEquals("网络连接失败，请稍后重试。", message)
    }
}