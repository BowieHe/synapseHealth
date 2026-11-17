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
}