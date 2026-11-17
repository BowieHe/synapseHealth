package dev.garminhealthsync.data.garmin

import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import org.json.JSONArray

data class GarminDailySteps(val date: LocalDate, val count: Long?)

class PersonalApiException(val statusCode: Int) : Exception("Garmin API returned HTTP $statusCode")

class PersonalApiService(
    private val baseUrl: String = "https://personal.connectapi.garmin.com",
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

    private fun request(path: String, method: String, authorization: String): String {
        val connection = URL(baseUrl + path).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = 20_000
            connection.readTimeout = 20_000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Authorization", authorization)
            connection.setRequestProperty("Accept", "*/*")
            val statusCode = connection.responseCode
            if (statusCode !in 200..299) throw PersonalApiException(statusCode)
            return connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }
}