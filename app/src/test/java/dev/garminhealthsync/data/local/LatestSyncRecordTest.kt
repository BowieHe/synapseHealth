package dev.garminhealthsync.data.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LatestSyncRecordTest {
    @Test
    fun `round trips latest sync record with multiple detail lines`() {
        val original = LatestSyncRecord(
            title = "最近同步 · 12:30",
            summary = "运动 3 条 · 睡眠 7 条 · 心率 7 天",
            details = listOf(
                "时间范围：2026-11-24 至 2026-12-24",
                "每日步数：写入 31 天",
                "运动记录：读取 3 条，写入 3 条",
                "日常健康：睡眠 7 条 · 心率 7 天 · 血氧 5 条 · 体重 1 条",
            ),
        )

        val decoded = decodeLatestSyncRecord(encodeLatestSyncRecord(original))

        assertEquals(original, decoded)
    }

    @Test
    fun `returns null for blank or malformed serialized record`() {
        assertNull(decodeLatestSyncRecord(null))
        assertNull(decodeLatestSyncRecord(""))
        assertNull(decodeLatestSyncRecord("only-one-line"))
    }
}
