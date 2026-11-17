package dev.garminhealthsync.data.garmin

import java.time.LocalDate
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class PersonalApiLiveTest {
    @Test
    fun `personal api can read a recent steps window`() {
        assumeTrue(System.getenv("GARMIN_LIVE_TEST") == "1")
        val key = System.getenv("GARMIN_API_KEY")
        require(!key.isNullOrBlank()) { "GARMIN_API_KEY is required for the live test" }
        val api = PersonalApiService()
        val token = api.obtainAccessToken(key)
        val end = LocalDate.now()
        val start = end.minusDays(6)

        val steps = api.dailySteps(token, start, end)

        assertTrue(steps.all { !it.date.isBefore(start) && !it.date.isAfter(end) })
    }
}