package dev.synapsehealth.data.garmin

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

    @Test
    fun `reads sleep summaries including naps and stage durations`() {
        server.enqueue(
            MockResponse().setBody(
                """
                [
                  {
                    "calendarDate": "2026-03-09",
                    "sleepStartTimestampGMT": 1772982000000,
                    "sleepEndTimestampGMT": 1773009000000,
                    "sleepStartTimestampLocal": 1773010800000,
                    "sleepEndTimestampLocal": 1773037800000,
                    "deepSleepSeconds": 5400,
                    "lightSleepSeconds": 14400,
                    "remSleepSeconds": 4800,
                    "awakeSleepSeconds": 900,
                    "dailyNapDTOS": [
                      {
                        "napStartTimestampGMT": "2026-03-09T05:30:00.0",
                        "napEndTimestampGMT": "2026-03-09T06:00:00.0",
                        "napStartTimeOffset": 480
                      }
                    ]
                  }
                ]
                """.trimIndent(),
            ),
        )

        val sleeps = service.sleepSummaries("fake-token", LocalDate.parse("2026-03-08"), LocalDate.parse("2026-03-09"))

        assertEquals(1, sleeps.size)
        assertEquals(LocalDate.parse("2026-03-09"), sleeps[0].calendarDate)
        assertEquals(5400, sleeps[0].deepSeconds)
        assertEquals(14400, sleeps[0].lightSeconds)
        assertEquals(4800, sleeps[0].remSeconds)
        assertEquals(900, sleeps[0].awakeSeconds)
        assertEquals(1, sleeps[0].naps.size)
        assertEquals(480, sleeps[0].naps[0].offsetMinutes)
        assertEquals("/sleep-service/sleep/dailySleepSummariesByDate?startDate=2026-03-08&endDate=2026-03-09", server.takeRequest().path)
    }

    @Test
    fun `reads daily heart rate and ignores null off-wrist samples`() {
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "calendarDate": "2026-03-09",
                  "restingHeartRate": 54,
                  "startTimestampGMT": "2026-03-08T16:00:00.0",
                  "startTimestampLocal": "2026-03-09T00:00:00.0",
                  "heartRateValueDescriptors": [
                    {"index": 0, "key": "timestamp"},
                    {"index": 1, "key": "heartrate"}
                  ],
                  "heartRateValues": [
                    [1772985600000, 62],
                    [1772985720000, null],
                    [1772985840000, 58]
                  ]
                }
                """.trimIndent(),
            ),
        )

        val dailyHr = service.dailyHeartRate("fake-token", LocalDate.parse("2026-03-09"))!!

        assertEquals(LocalDate.parse("2026-03-09"), dailyHr.calendarDate)
        assertEquals(2, dailyHr.samples.size)
        assertEquals(62L, dailyHr.samples[0].bpm)
        assertEquals(58L, dailyHr.samples[1].bpm)
        assertEquals(54L, dailyHr.restingHeartRate)
        assertEquals(java.time.ZoneOffset.ofHours(8), dailyHr.zoneOffset)
        assertEquals("/wellness-service/wellness/dailyHeartRate?date=2026-03-09", server.takeRequest().path)
    }

    @Test
    fun `reads resting heart rate even when heartRateValues array is null`() {
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "calendarDate": "2026-03-09",
                  "restingHeartRate": 53,
                  "startTimestampGMT": "2026-03-08T16:00:00.0",
                  "startTimestampLocal": "2026-03-09T00:00:00.0",
                  "heartRateValues": null
                }
                """.trimIndent(),
            ),
        )

        val dailyHr = service.dailyHeartRate("fake-token", LocalDate.parse("2026-03-09"))!!

        assertEquals(0, dailyHr.samples.size)
        assertEquals(53L, dailyHr.restingHeartRate)
    }

    @Test
    fun `reads daily spo2 hourly averages and weight entries in grams`() {
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "calendarDate": "2026-03-09",
                  "startTimestampGMT": "2026-03-08T16:00:00.0",
                  "startTimestampLocal": "2026-03-09T00:00:00.0",
                  "spO2HourlyAveragesDescriptorList": [
                    {"spo2ValueDescIndex": 0, "spo2ValueDescKey": "timestamp"},
                    {"spo2ValueDescIndex": 1, "spo2ValueDescKey": "spo2Level"}
                  ],
                  "spO2HourlyAverages": [
                    [1772989200000, 97],
                    [1772992800000, null],
                    [1772996400000, 96]
                  ]
                }
                """.trimIndent(),
            ),
        )
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "dailyWeightSummaries": [
                    {
                      "summaryDate": "2026-03-09",
                      "allWeightMetrics": [
                        {
                          "timestampGMT": 1773014400000,
                          "date": 1773043200000,
                          "weight": 72500.0,
                          "bodyFat": 18.4,
                          "boneMass": 3100.0,
                          "bodyWater": 58.5,
                          "muscleMass": 56200.0
                        }
                      ]
                    }
                  ]
                }
                """.trimIndent(),
            ),
        )

        val spo2 = service.dailySpO2("fake-token", LocalDate.parse("2026-03-09"))!!
        val weights = service.weightRange("fake-token", LocalDate.parse("2026-03-08"), LocalDate.parse("2026-03-09"))

        assertEquals(2, spo2.samples.size)
        assertEquals(97.0, spo2.samples[0].percentage, 0.01)
        assertEquals(96.0, spo2.samples[1].percentage, 0.01)
        assertEquals("/wellness-service/wellness/daily/spo2acclimation/2026-03-09", server.takeRequest().path)

        assertEquals(1, weights.size)
        assertEquals(72500.0, weights[0].weightGrams, 0.01)
        assertEquals(18.4, weights[0].bodyFatPercent!!, 0.01)
        assertEquals(3100.0, weights[0].boneMassGrams!!, 0.01)
        assertEquals(58.5, weights[0].bodyWaterPercent!!, 0.01)
        assertEquals(56200.0, weights[0].muscleMassGrams!!, 0.01)
        assertEquals(java.time.ZoneOffset.ofHours(8), weights[0].zoneOffset)
        assertEquals("/weight-service/weight/range/2026-03-08/2026-03-09?includeAll=true", server.takeRequest().path)
    }

    @Test
    fun `reads vo2 max hrv and hydration ranges and tolerates 204 or 404`() {
        server.enqueue(
            MockResponse().setBody(
                """
                [
                  {
                    "generic": {"calendarDate": "2026-03-08", "vo2MaxPreciseValue": 48.3, "vo2MaxValue": 48.0, "sport": "RUNNING"},
                    "cycling": {"calendarDate": "2026-03-08", "vo2MaxValue": 50.0}
                  }
                ]
                """.trimIndent(),
            ),
        )
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "hrvSummaries": [
                    {"calendarDate": "2026-03-08", "lastNightAvg": 64.5},
                    {"calendarDate": "2026-03-09", "lastNightAvg": null}
                  ]
                }
                """.trimIndent(),
            ),
        )
        server.enqueue(
            MockResponse().setBody(
                """
                [
                  {"calendarDate": "2026-03-08", "valueInML": 2250.0},
                  {"calendarDate": "2026-03-09", "valueInML": 0.0}
                ]
                """.trimIndent(),
            ),
        )
        server.enqueue(MockResponse().setResponseCode(204))
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(MockResponse().setResponseCode(404))

        val start = LocalDate.parse("2026-03-08")
        val end = LocalDate.parse("2026-03-09")
        val vo2 = service.vo2MaxRange("fake-token", start, end)
        val hrv = service.hrvRange("fake-token", start, end)
        val hydration = service.hydrationRange("fake-token", start, end)

        assertEquals(2, vo2.size)
        assertEquals(48.3, vo2[0].vo2Max, 0.01)
        assertEquals("RUNNING", vo2[0].sport)
        assertEquals(50.0, vo2[1].vo2Max, 0.01)
        assertEquals("CYCLING", vo2[1].sport)
        assertEquals("/metrics-service/metrics/maxmet/daily/2026-03-08/2026-03-09", server.takeRequest().path)

        assertEquals(1, hrv.size)
        assertEquals(LocalDate.parse("2026-03-08"), hrv[0].calendarDate)
        assertEquals(64.5, hrv[0].lastNightAvgMs, 0.01)
        assertEquals("/hrv-service/hrv/daily/2026-03-08/2026-03-09", server.takeRequest().path)

        assertEquals(1, hydration.size)
        assertEquals(2250.0, hydration[0].valueInMl, 0.01)
        assertEquals("/usersummary-service/stats/hydration/daily/2026-03-08/2026-03-09", server.takeRequest().path)

        assertEquals(emptyList<GarminVo2MaxEntry>(), service.vo2MaxRange("fake-token", start, end))
        assertEquals(emptyList<GarminHrvEntry>(), service.hrvRange("fake-token", start, end))
        assertEquals(emptyList<GarminHydrationEntry>(), service.hydrationRange("fake-token", start, end))
    }
}