package dev.synapsehealth.data.garmin

import dev.synapsehealth.data.healthconnect.GarminHeartRateSample
import java.net.HttpURLConnection
import java.net.URL
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.roundToLong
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
    val activeCalories: Double? = null,
    val elevationGainMeters: Double? = null,
)

data class GarminSleepNap(
    val start: Instant,
    val end: Instant,
    val offsetMinutes: Int?,
)

data class GarminSleepSummary(
    val calendarDate: LocalDate,
    val start: Instant,
    val end: Instant,
    val localStart: Instant?,
    val deepSeconds: Int?,
    val lightSeconds: Int?,
    val remSeconds: Int?,
    val awakeSeconds: Int?,
    val naps: List<GarminSleepNap>,
)

data class GarminDailyHeartRate(
    val calendarDate: LocalDate,
    val samples: List<GarminHeartRateSample>,
    val zoneOffset: ZoneOffset?,
    val restingHeartRate: Long? = null,
)

data class GarminSpO2Sample(val time: Instant, val percentage: Double)

data class GarminDailySpO2(
    val calendarDate: LocalDate,
    val samples: List<GarminSpO2Sample>,
    val zoneOffset: ZoneOffset?,
)

data class GarminWeightEntry(
    val time: Instant,
    val weightGrams: Double,
    val bodyFatPercent: Double?,
    val zoneOffset: ZoneOffset?,
    val boneMassGrams: Double? = null,
    val bodyWaterPercent: Double? = null,
    val muscleMassGrams: Double? = null,
)

data class GarminVo2MaxEntry(
    val calendarDate: LocalDate,
    val vo2Max: Double,
    val sport: String?,
)

data class GarminHrvEntry(
    val calendarDate: LocalDate,
    val lastNightAvgMs: Double,
)

data class GarminHydrationEntry(
    val calendarDate: LocalDate,
    val valueInMl: Double,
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
                activeCalories = item.optionalDouble("activeCalories"),
                elevationGainMeters = item.optionalDouble("elevationGain"),
            )
        }
    }

    fun activityFile(token: String, activityId: Long): ByteArray =
        requestBytes("/download-service/files/activity/$activityId", "GET", "Bearer $token")

    fun sleepSummaries(token: String, start: LocalDate, endInclusive: LocalDate): List<GarminSleepSummary> {
        require(!endInclusive.isBefore(start))
        val response = requestOptional(
            "/sleep-service/sleep/dailySleepSummariesByDate?startDate=$start&endDate=$endInclusive",
            "Bearer $token",
        ) ?: return emptyList()
        val items = JSONArray(response)
        val results = mutableListOf<GarminSleepSummary>()
        for (index in 0 until items.length()) {
            val raw = items.getJSONObject(index)
            val dto = raw.optJSONObject("dailySleepDTO") ?: raw
            val calendarDateText = dto.optString("calendarDate").ifBlank { raw.optString("calendarDate") }
            val calendarDate = runCatching { LocalDate.parse(calendarDateText) }.getOrNull() ?: continue
            val sleepStart = parseTimestamp(dto.opt("sleepStartTimestampGMT"))
                ?: parseTimestamp(dto.opt("autoSleepStartTimestampGMT"))
                ?: continue
            val sleepEnd = parseTimestamp(dto.opt("sleepEndTimestampGMT"))
                ?: parseTimestamp(dto.opt("autoSleepEndTimestampGMT"))
                ?: continue
            if (!sleepEnd.isAfter(sleepStart)) continue
            val localStart = parseTimestamp(dto.opt("sleepStartTimestampLocal"))

            val naps = mutableListOf<GarminSleepNap>()
            val napArray = dto.optJSONArray("dailyNapDTOS") ?: raw.optJSONArray("dailyNapDTOS")
            if (napArray != null) {
                for (napIdx in 0 until napArray.length()) {
                    val napObj = napArray.optJSONObject(napIdx) ?: continue
                    val napStart = parseTimestamp(napObj.opt("napStartTimestampGMT")) ?: continue
                    val napEnd = parseTimestamp(napObj.opt("napEndTimestampGMT")) ?: continue
                    if (!napEnd.isAfter(napStart)) continue
                    naps.add(
                        GarminSleepNap(
                            start = napStart,
                            end = napEnd,
                            offsetMinutes = napObj.optionalInt("napStartTimeOffset"),
                        ),
                    )
                }
            }

            results.add(
                GarminSleepSummary(
                    calendarDate = calendarDate,
                    start = sleepStart,
                    end = sleepEnd,
                    localStart = localStart,
                    deepSeconds = dto.optionalInt("deepSleepSeconds"),
                    lightSeconds = dto.optionalInt("lightSleepSeconds"),
                    remSeconds = dto.optionalInt("remSleepSeconds"),
                    awakeSeconds = dto.optionalInt("awakeSleepSeconds"),
                    naps = naps,
                ),
            )
        }
        return results
    }

    fun dailyHeartRate(token: String, date: LocalDate): GarminDailyHeartRate? {
        val response = requestOptional(
            "/wellness-service/wellness/dailyHeartRate?date=$date",
            "Bearer $token",
        ) ?: return null
        val json = JSONObject(response)
        val values = json.optJSONArray("heartRateValues")
        val descriptors = json.optJSONArray("heartRateValueDescriptors")
        var timeIdx = 0
        var bpmIdx = 1
        if (descriptors != null) {
            for (i in 0 until descriptors.length()) {
                val desc = descriptors.optJSONObject(i) ?: continue
                when (desc.optString("key").lowercase()) {
                    "timestamp" -> timeIdx = desc.optInt("index", timeIdx)
                    "heartrate" -> bpmIdx = desc.optInt("index", bpmIdx)
                }
            }
        }
        val samples = mutableListOf<GarminHeartRateSample>()
        if (values != null) {
            for (i in 0 until values.length()) {
                val row = values.optJSONArray(i) ?: continue
                if (row.length() <= maxOf(timeIdx, bpmIdx)) continue
                if (row.isNull(timeIdx) || row.isNull(bpmIdx)) continue
                val time = parseTimestamp(row.opt(timeIdx)) ?: continue
                val bpm = (row.opt(bpmIdx) as? Number)?.toLong() ?: continue
                if (bpm in 1L..300L) samples.add(GarminHeartRateSample(time = time, bpm = bpm))
            }
        }
        val restingHr = json.optionalLong("restingHeartRate")?.takeIf { it in 20L..220L }
        if (samples.isEmpty() && restingHr == null) return null
        val gmtStart = parseTimestamp(json.opt("startTimestampGMT"))
        val localStart = parseTimestamp(json.opt("startTimestampLocal"))
        return GarminDailyHeartRate(
            calendarDate = date,
            samples = samples,
            zoneOffset = resolveOffset(gmtStart, localStart),
            restingHeartRate = restingHr,
        )
    }

    fun dailySpO2(token: String, date: LocalDate): GarminDailySpO2? {
        val response = requestOptional(
            "/wellness-service/wellness/daily/spo2acclimation/$date",
            "Bearer $token",
        ) ?: return null
        val json = JSONObject(response)
        val hourly = parseSpO2Series(
            values = json.optJSONArray("spO2HourlyAverages"),
            descriptors = json.optJSONArray("spO2HourlyAveragesDescriptorList"),
            indexField = "spo2ValueDescIndex",
            keyField = "spo2ValueDescKey",
        )
        val samples = if (hourly.isNotEmpty()) {
            hourly
        } else {
            parseSpO2Series(
                values = json.optJSONArray("spO2SingleValues"),
                descriptors = json.optJSONArray("spO2SingleValuesDescriptorList"),
                indexField = "spo2ValueDescriptorIndex",
                keyField = "spo2ValueDescriptorKey",
            )
        }
        if (samples.isEmpty()) return null
        val gmtStart = parseTimestamp(json.opt("startTimestampGMT"))
        val localStart = parseTimestamp(json.opt("startTimestampLocal"))
        return GarminDailySpO2(
            calendarDate = date,
            samples = samples,
            zoneOffset = resolveOffset(gmtStart, localStart),
        )
    }

    fun weightRange(token: String, start: LocalDate, endInclusive: LocalDate): List<GarminWeightEntry> {
        require(!endInclusive.isBefore(start))
        val response = requestOptional(
            "/weight-service/weight/range/$start/$endInclusive?includeAll=true",
            "Bearer $token",
        ) ?: return emptyList()
        val json = JSONObject(response)
        val summaries = json.optJSONArray("dailyWeightSummaries") ?: return emptyList()
        val results = mutableListOf<GarminWeightEntry>()
        for (i in 0 until summaries.length()) {
            val summary = summaries.optJSONObject(i) ?: continue
            val metrics = summary.optJSONArray("allWeightMetrics")
            val metricList = if (metrics != null && metrics.length() > 0) {
                (0 until metrics.length()).mapNotNull { metrics.optJSONObject(it) }
            } else {
                listOfNotNull(summary.optJSONObject("latestWeight"))
            }
            for (metric in metricList) {
                val gmtTime = parseTimestamp(metric.opt("timestampGMT")) ?: continue
                val localTime = parseTimestamp(metric.opt("date"))
                val weightGrams = metric.optionalDouble("weight") ?: continue
                if (weightGrams !in 1_000.0..500_000.0) continue
                results.add(
                    GarminWeightEntry(
                        time = gmtTime,
                        weightGrams = weightGrams,
                        bodyFatPercent = metric.optionalDouble("bodyFat")?.takeIf { it in 1.0..99.0 },
                        zoneOffset = resolveOffset(gmtTime, localTime),
                        boneMassGrams = metric.optionalDouble("boneMass")?.takeIf { it in 100.0..20_000.0 },
                        bodyWaterPercent = metric.optionalDouble("bodyWater")?.takeIf { it in 1.0..99.0 },
                        muscleMassGrams = metric.optionalDouble("muscleMass")?.takeIf { it in 1_000.0..200_000.0 },
                    ),
                )
            }
        }
        return results
    }

    fun vo2MaxRange(token: String, start: LocalDate, endInclusive: LocalDate): List<GarminVo2MaxEntry> {
        require(!endInclusive.isBefore(start))
        val response = requestOptional(
            "/metrics-service/metrics/maxmet/daily/$start/$endInclusive",
            "Bearer $token",
        ) ?: return emptyList()
        val array = JSONArray(response)
        val results = mutableListOf<GarminVo2MaxEntry>()
        val categories = listOf("generic" to "RUNNING", "cycling" to "CYCLING", "rowing" to "ROWING")
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            for ((key, defaultSport) in categories) {
                val dto = item.optJSONObject(key) ?: continue
                val dateText = dto.optString("calendarDate").trim()
                val date = runCatching { LocalDate.parse(dateText) }.getOrNull() ?: continue
                val value = (dto.optionalDouble("vo2MaxPreciseValue") ?: dto.optionalDouble("vo2MaxValue"))
                    ?.takeIf { it in 10.0..100.0 } ?: continue
                val sport = dto.optString("sport").trim().ifBlank { defaultSport }
                results.add(GarminVo2MaxEntry(calendarDate = date, vo2Max = value, sport = sport))
            }
        }
        return results
    }

    fun hrvRange(token: String, start: LocalDate, endInclusive: LocalDate): List<GarminHrvEntry> {
        require(!endInclusive.isBefore(start))
        val response = requestOptional(
            "/hrv-service/hrv/daily/$start/$endInclusive",
            "Bearer $token",
        ) ?: return emptyList()
        val json = JSONObject(response)
        val summaries = json.optJSONArray("hrvSummaries") ?: return emptyList()
        val results = mutableListOf<GarminHrvEntry>()
        for (i in 0 until summaries.length()) {
            val item = summaries.optJSONObject(i) ?: continue
            val date = runCatching { LocalDate.parse(item.optString("calendarDate").trim()) }.getOrNull() ?: continue
            val avgMs = item.optionalDouble("lastNightAvg")?.takeIf { it in 1.0..200.0 } ?: continue
            results.add(GarminHrvEntry(calendarDate = date, lastNightAvgMs = avgMs))
        }
        return results
    }

    fun hydrationRange(token: String, start: LocalDate, endInclusive: LocalDate): List<GarminHydrationEntry> {
        require(!endInclusive.isBefore(start))
        val response = requestOptional(
            "/usersummary-service/stats/hydration/daily/$start/$endInclusive",
            "Bearer $token",
        ) ?: return emptyList()
        val array = JSONArray(response)
        val results = mutableListOf<GarminHydrationEntry>()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val date = runCatching { LocalDate.parse(item.optString("calendarDate").trim()) }.getOrNull() ?: continue
            val ml = (item.optionalDouble("valueInML") ?: item.optionalDouble("totalIntakeInML"))
                ?.takeIf { it in 1.0..20_000.0 } ?: continue
            results.add(GarminHydrationEntry(calendarDate = date, valueInMl = ml))
        }
        return results
    }

    private fun parseSpO2Series(
        values: JSONArray?,
        descriptors: JSONArray?,
        indexField: String,
        keyField: String,
    ): List<GarminSpO2Sample> {
        if (values == null || values.length() == 0) return emptyList()
        var timeIdx = 0
        var valueIdx = 1
        if (descriptors != null) {
            for (i in 0 until descriptors.length()) {
                val desc = descriptors.optJSONObject(i) ?: continue
                val key = desc.optString(keyField).lowercase()
                when {
                    key.contains("timestamp") -> timeIdx = desc.optInt(indexField, timeIdx)
                    key.contains("spo2") || key.contains("reading") -> valueIdx = desc.optInt(indexField, valueIdx)
                }
            }
        }
        val samples = mutableListOf<GarminSpO2Sample>()
        for (i in 0 until values.length()) {
            val row = values.optJSONArray(i) ?: continue
            if (row.length() <= maxOf(timeIdx, valueIdx)) continue
            if (row.isNull(timeIdx) || row.isNull(valueIdx)) continue
            val time = parseTimestamp(row.opt(timeIdx)) ?: continue
            val pct = (row.opt(valueIdx) as? Number)?.toDouble() ?: continue
            if (pct in 1.0..100.0) samples.add(GarminSpO2Sample(time = time, percentage = pct))
        }
        return samples
    }

    private fun parseTimestamp(raw: Any?): Instant? = when (raw) {
        null, JSONObject.NULL -> null
        is Number -> Instant.ofEpochMilli(raw.toLong())
        is String -> {
            val text = raw.trim()
            if (text.isEmpty()) {
                null
            } else {
                runCatching { Instant.parse(text) }.getOrNull()
                    ?: runCatching { OffsetDateTime.parse(text).toInstant() }.getOrNull()
                    ?: runCatching { LocalDateTime.parse(text).toInstant(ZoneOffset.UTC) }.getOrNull()
            }
        }
        is JSONObject -> parseTimestamp(raw.opt("date"))
        else -> null
    }

    private fun resolveOffset(gmt: Instant?, localWallAsUtc: Instant?): ZoneOffset? {
        if (gmt == null || localWallAsUtc == null) return null
        val diffSeconds = Duration.between(gmt, localWallAsUtc).seconds
        if (diffSeconds !in -18L * 3600L..18L * 3600L) return null
        // Round to nearest minute in case of sub-second timestamp skew between GMT and local fields
        val roundedSeconds = ((diffSeconds / 60.0).roundToLong() * 60L).coerceIn(-18L * 3600L, 18L * 3600L)
        return ZoneOffset.ofTotalSeconds(roundedSeconds.toInt())
    }

    private fun JSONObject.optionalDouble(name: String): Double? =
        if (!has(name) || isNull(name)) null else getDouble(name)

    private fun JSONObject.optionalInt(name: String): Int? =
        if (!has(name) || isNull(name)) null else getInt(name)

    private fun JSONObject.optionalLong(name: String): Long? =
        if (!has(name) || isNull(name)) null else getLong(name)

    private fun requestOptional(path: String, authorization: String): String? = try {
        request(path, "GET", authorization).trim().takeIf { it.isNotEmpty() }
    } catch (error: PersonalApiException) {
        if (error.statusCode == 204 || error.statusCode == 404) null else throw error
    }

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
            if (statusCode == 204) return ByteArray(0)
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
