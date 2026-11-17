package dev.garminhealthsync.data.garmin

import java.time.LocalDate
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class PersonalApiServiceTest {
    private lateinit var server: MockWebServer
    private lateinit var service: PersonalApiService

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        service = PersonalApiService(server.url("/").toString().trimEnd('/'))
    }

    @After
    fun tearDown() = server.shutdown()

    @Test
    fun `exchanges key and reads daily steps using bearer token`() {
        server.enqueue(MockResponse().setBody("fake-token"))
        server.enqueue(MockResponse().setBody("""[{"calendarDate":"2026-03-08","totalSteps":1234},{"calendarDate":"2026-03-09","totalSteps":null}]"""))

        val token = service.obtainAccessToken("fake-key")
        val steps = service.dailySteps(token, LocalDate.parse("2026-03-08"), LocalDate.parse("2026-03-09"))

        val tokenRequest = server.takeRequest()
        assertEquals("POST", tokenRequest.method)
        assertEquals("/personalapitoken-service/personal-api/personal-api-key/token", tokenRequest.path)
        assertEquals("ApiKey fake-key", tokenRequest.getHeader("Authorization"))
        val stepsRequest = server.takeRequest()
        assertEquals("Bearer fake-token", stepsRequest.getHeader("Authorization"))
        assertEquals("/usersummary-service/stats/steps/daily/2026-03-08/2026-03-09", stepsRequest.path)
        assertEquals(1234L, steps[0].count)
        assertNull(steps[1].count)
    }

    @Test
    fun `server errors do not expose credentials or response body`() {
        server.enqueue(MockResponse().setResponseCode(401).setBody("fake-key secret server detail"))
        val error = runCatching { service.obtainAccessToken("fake-key") }.exceptionOrNull()!!

        assertFalse(error.toString().contains("fake-key"))
        assertFalse(error.toString().contains("secret server detail"))
    }

    @Test
    fun `rate limited requests wait for retry after then retry`() {
        val waits = mutableListOf<Long>()
        val retryingService = PersonalApiService(
            server.url("/").toString().trimEnd('/'),
            waitMillis = { waits.add(it) },
        )
        server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "2"))
        server.enqueue(MockResponse().setBody("fake-token"))

        assertEquals("fake-token", retryingService.obtainAccessToken("fake-key"))
        assertEquals(listOf(2_000L), waits)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `reads activity summary with utc start and metrics`() {
        server.enqueue(MockResponse().setBody("""[{"activityId":42,"activityName":"Workout","activityType":{"typeKey":"running"},"startTimeLocal":"2026-03-08 10:00:00","startTimeGMT":"2026-03-08 02:00:00","duration":1800.0,"elapsedDuration":1900.0,"distance":5000.0,"calories":320.0,"averageHR":145.0,"maxHR":170.0}]"""))

        val activities = service.activityPage("fake-token", LocalDate.parse("2026-03-08"), LocalDate.parse("2026-03-09"), 0)

        assertEquals(1, activities.size)
        assertEquals(42L, activities[0].id)
        assertEquals("running", activities[0].typeKey)
        assertEquals("2026-03-08T02:00:00Z", activities[0].start.toString())
        assertEquals(1900.0, activities[0].elapsedSeconds!!, 0.001)
        assertEquals(320.0, activities[0].calories!!, 0.001)
        assertEquals(145.0, activities[0].averageHeartRate!!, 0.001)
        assertEquals("/activitylist-service/activities/search/activities?start=0&limit=99&startDate=2026-03-08&endDate=2026-03-09&sortOrder=asc&sortBy=startLocal", server.takeRequest().path)
    }
}