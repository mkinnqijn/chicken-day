package com.xingheyuzhuan.shiguangschedule.data.api.date

import com.xingheyuzhuan.shiguangschedule.data.repository.AppSettingsRepository
import com.xingheyuzhuan.shiguangschedule.data.model.mergeSkippedDates
import io.ktor.client.*
import io.ktor.client.call.*
import io.ktor.client.plugins.*
import io.ktor.client.plugins.contentnegotiation.*
import io.ktor.client.plugins.logging.*
import io.ktor.client.request.*
import io.ktor.serialization.kotlinx.json.*
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class ApiResponse(
    val code: Int,
    @SerialName("holiday")
    val holidays: Map<String, HolidayInfo>
)

@Serializable
data class HolidayInfo(
    @SerialName("date")
    val date: String,
    @SerialName("holiday")
    val isHoliday: Boolean
)

/**
 * API 导入对象，基于 Ktor 3.0 实现。
 */
object ApiDateImporter {
    private const val BASE_URL = "https://timor.tech/api/holiday/year"

    private val client = HttpClient {
        install(Logging) {
            level = LogLevel.INFO
            logger = Logger.DEFAULT
        }

        install(ContentNegotiation) {
            json(Json {
                ignoreUnknownKeys = true
                coerceInputValues = true
            })
        }

        defaultRequest {
            url(BASE_URL)
            header("User-Agent", "Mozilla/5.0 (Linux; Android 10; SM-G973F) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/91.0.4472.120 Mobile Safari/537.36")
        }

        install(HttpTimeout) {
            requestTimeoutMillis = 15000
            connectTimeoutMillis = 15000
        }
    }

    /**
     * 从 API 获取跳过的日期（假期），并保存到 AppSettingsRepository 中。
     */
    suspend fun importAndSaveSkippedDates(appSettingsRepository: AppSettingsRepository) {
        val year = kotlin.time.Clock.System.now().toLocalDateTime(kotlinx.datetime.TimeZone.currentSystemDefault()).year
        val byYear = fetchOfficialUpdates(year) { target ->
            val response = client.get("$BASE_URL/$target")
            check(response.status.value in 200..299) { "Holiday service: HTTP ${response.status.value}" }
            response.body<ApiResponse>()
        }
        val current = appSettingsRepository.getAppSettingsOnce()
        val official = current.officialSkippedDates.filter { it.take(4).toIntOrNull() !in byYear.keys }.toSet() + byYear.values.flatten()
        appSettingsRepository.insertOrUpdateAppSettings(current.copy(
            officialSkippedDates = official,
            skippedDates = mergeSkippedDates(official, current.manualSkippedDates, current.excludedOfficialSkippedDates)
        ))
    }


    internal suspend fun fetchOfficialUpdates(year: Int, fetch: suspend (Int) -> ApiResponse): Map<Int, Set<String>> {
        val byYear = mutableMapOf<Int, Set<String>>()
        for (target in year..year + 1) {
            val body = fetch(target)
            check(body.code == 0) { "Holiday service: ${body.code}" }
            if (target > year && body.holidays.isEmpty()) continue
            require(body.holidays.isNotEmpty()) { "No holiday data for $target" }
            require(body.holidays.values.all { kotlinx.datetime.LocalDate.parse(it.date).year == target })
            byYear[target] = body.holidays.values.filter { it.isHoliday }.map { it.date }.toSet()
        }
        return byYear
    }

    fun close() = client.close()
}
