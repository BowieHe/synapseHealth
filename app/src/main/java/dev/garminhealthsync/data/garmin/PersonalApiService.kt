package dev.garminhealthsync.data.garmin

import java.net.HttpURLConnection
import java.net.URL
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import org.json.JSONArray
import org.json.JSONObject

data class GarminDailySteps(val date: LocalDate, val count: Long?)
data class GarminActivity(
    val id: Long,
    val name: String?,
    val typeKey: String,
    val start: Instant,
    val localStart: LocalDateTime,
    val durationSeconds: Double,
    val elapsedSeconds: Double?,
    val distanceMeters: Double?,
    val calories: Double?,
    val averageHeartRate: Double?,
    val maxHeartRate: Double?,
)

class PersonalApiException(val statusCode: Int) : Exception("Garmin API returned HTTP $statusCode")

class PersonalApiService(
    private val baseUrl: String = "https://personal.connectapi.garmin.com",
    private val waitMillis: (Long) -> Unit = { Thread.sleep(it) },
) {
    fun obtainAccessToken(apiKey: String): String {
        require(apiKey.isNotBlank())
        val token = request(
            "/personalapitoken-service/personal-api/personal-api-key/token",
            "POST",
            "ApiKey $apiKey",
        ).trim()
        check(token.isNotBlank()) { "Garmin returned an empty access token" }
        return token
    }

    fun dailySteps(token: String, start: LocalDate, endInclusive: LocalDate): List<GarminDailySteps> {
        require(!endInclusive.isBefore(start))
        val response = request(
            "/usersummary-service/stats/steps/daily/$start/$endInclusive",
            "GET",
            "Bearer $token",
        )
        val records = JSONArray(response)
        return (0 until records.length()).map { index ->
            val item = records.getJSONObject(index)
            GarminDailySteps(
                date = LocalDate.parse(item.getString("calendarDate")),
                count = if (item.isNull("totalSteps")) null else item.getLong("totalSteps"),
            )
        }
    }

    fun activityPage(token: String, start: LocalDate, endInclusive: LocalDate, offset: Int): List<GarminActivity> {
        require(!endInclusive.isBefore(start) && offset >= 0)
        val response = request(
            "/activitylist-service/activities/search/activities?start=$offset&limit=99&startDate=$start&endDate=$endInclusive&sortOrder=asc&sortBy=startLocal",
            "GET",
            "Bearer $token",
        )
        val items = JSONArray(response)
        val formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
        return (0 until items.length()).map { index ->
            val item = items.getJSONObject(index)
            GarminActivity(
                id = item.getLong("activityId"),
                name = item.optString("activityName").takeIf { it.isNotBlank() },
                typeKey = item.getJSONObject("activityType").getString("typeKey"),
                start = LocalDateTime.parse(item.getString("startTimeGMT"), formatter).toInstant(ZoneOffset.UTC),
                localStart = LocalDateTime.parse(item.getString("startTimeLocal"), formatter),
                durationSeconds = item.getDouble("duration"),
                elapsedSeconds = item.optionalDouble("elapsedDuration"),
                distanceMeters = item.optionalDouble("distance"),
                calories = item.optionalDouble("calories"),
                averageHeartRate = item.optionalDouble("averageHR"),
                maxHeartRate = item.optionalDouble("maxHR"),
            )
        }
    }

    fun activityFile(token: String, activityId: Long): ByteArray =
        requestBytes("/download-service/files/activity/$activityId", "GET", "Bearer $token")

    private fun JSONObject.optionalDouble(name: String): Double? =
        if (isNull(name)) null else getDouble(name)

    private fun request(path: String, method: String, authorization: String): String =
        requestBytes(path, method, authorization).toString(Charsets.UTF_8)

    private fun requestBytes(path: String, method: String, authorization: String): ByteArray {
        var retries = 0
        while (true) {
            try {
                return requestOnce(path, method, authorization)
            } catch (error: RateLimitException) {
                if (retries >= 2) throw PersonalApiException(429)
                val delay = error.retryAfterMillis ?: (30_000L shl retries)
                if (delay > 60_000L) throw PersonalApiException(429)
                waitMillis(delay)
                retries++
            }
        }
    }

    private fun requestOnce(path: String, method: String, authorization: String): ByteArray {
        val connection = URL(baseUrl + path).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = 20_000
            connection.readTimeout = 20_000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Authorization", authorization)
            connection.setRequestProperty("Accept", "*/*")
            val statusCode = connection.responseCode
            if (statusCode == 429) throw RateLimitException(retryAfterMillis(connection.getHeaderField("Retry-After")))
            if (statusCode !in 200..299) throw PersonalApiException(statusCode)
            return connection.inputStream.use { it.readBytes() }
        } finally {
            connection.disconnect()
        }
    }

    private fun retryAfterMillis(value: String?): Long? {
        if (value == null) return null
        val seconds = value.trim().toLongOrNull()
        if (seconds != null) return if (seconds < 0 || seconds > Long.MAX_VALUE / 1_000) null else seconds * 1_000
        return runCatching {
            Duration.between(Instant.now(), ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant())
                .toMillis().coerceAtLeast(0)
        }.getOrNull()
    }

    private class RateLimitException(val retryAfterMillis: Long?) : Exception()
}