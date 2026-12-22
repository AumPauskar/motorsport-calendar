package com.beetstop.calendar.data

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import com.beetstop.calendar.BuildConfig
import com.beetstop.calendar.sync.ScheduleSyncJobService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.ZoneId

/**
 * Fetches motorsport schedule data exclusively from GitHub Pages.
 * No schedule JSON is bundled inside the APK — cached files live in app storage
 * so the app and home screen widgets stay instant and work offline between syncs.
 */
object RaceRepository {

    const val DATA_BASE_URL: String = BuildConfig.DATA_BASE_URL
    private const val CACHE_DIR_NAME = "season_cache"
    private const val META_PREFS = "beetstop_http_meta"
    private const val SYNC_JOB_ID = 7001
    private const val SYNC_INTERVAL_MS = 12L * 60L * 60L * 1000L // every 12 hours

    private fun cacheDir(context: Context): File =
        File(context.applicationContext.filesDir, CACHE_DIR_NAME).apply { mkdirs() }

    private fun metaPrefs(context: Context) =
        context.applicationContext.getSharedPreferences(META_PREFS, Context.MODE_PRIVATE)

    fun schedulePeriodicSync(context: Context) {
        val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
        val existing = scheduler.getPendingJob(SYNC_JOB_ID)
        if (existing != null) return

        val component = ComponentName(context, ScheduleSyncJobService::class.java)
        val job = JobInfo.Builder(SYNC_JOB_ID, component)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPeriodic(SYNC_INTERVAL_MS)
            .setPersisted(true)
            .build()
        scheduler.schedule(job)
    }

    /** Loads all cached seasons from internal storage (zero network). */
    fun loadCachedSeasons(context: Context, zoneId: ZoneId): Map<String, RaceSeason> {
        val dir = cacheDir(context)
        val result = sortedMapOf<String, RaceSeason>(compareByDescending { it })
        dir.listFiles { file -> file.name.matches(Regex("\\d{4}\\.json")) }?.forEach { file ->
            val year = file.name.removeSuffix(".json")
            runCatching {
                val raw = file.readText()
                parseSeasonJson(year, raw, zoneId)
            }.onSuccess { season ->
                result[year] = season
            }
        }
        return result
    }

    fun getCachedYears(context: Context): List<String> {
        val dir = cacheDir(context)
        val indexFile = File(dir, "index.json")
        if (indexFile.exists()) {
            val fromIndex = runCatching { parseIndexJson(indexFile.readText()).years }.getOrNull()
            if (!fromIndex.isNullOrEmpty()) return fromIndex.sortedDescending()
        }
        return dir.listFiles { file -> file.name.matches(Regex("\\d{4}\\.json")) }
            ?.map { it.name.removeSuffix(".json") }
            ?.sortedDescending()
            .orEmpty()
    }

    /** Syncs index.json and every season JSON from GitHub Pages using conditional HTTP headers. */
    suspend fun syncFromGitHubPages(context: Context, force: Boolean = false): SyncResult =
        withContext(Dispatchers.IO) {
            val appCtx = context.applicationContext
            val dir = cacheDir(appCtx)
            var anyUpdated = false

            try {
                val indexFetch = fetchFile(appCtx, "index.json", File(dir, "index.json"), force)
                if (indexFetch.updated) anyUpdated = true

                val indexFile = File(dir, "index.json")
                if (!indexFile.exists()) {
                    return@withContext SyncResult(
                        success = false,
                        updated = false,
                        years = emptyList(),
                        errorMessage = "Could not load data/index.json from GitHub Pages.",
                    )
                }

                val years = parseIndexJson(indexFile.readText()).years
                    .filter { it.matches(Regex("\\d{4}")) }
                    .sortedDescending()

                for (year in years) {
                    val fileName = "$year.json"
                    val seasonFetch = fetchFile(appCtx, fileName, File(dir, fileName), force)
                    if (seasonFetch.updated) anyUpdated = true
                }

                SettingsStore.setLastSyncMillis(appCtx, System.currentTimeMillis())
                SyncResult(success = true, updated = anyUpdated, years = years)
            } catch (e: Exception) {
                val cachedYears = getCachedYears(appCtx)
                SyncResult(
                    success = false,
                    updated = false,
                    years = cachedYears,
                    errorMessage = e.message ?: "Network error while syncing from GitHub Pages.",
                )
            }
        }

    private data class FetchOutcome(val updated: Boolean, val notModified: Boolean)

    private fun fetchFile(
        context: Context,
        relativePath: String,
        targetFile: File,
        force: Boolean,
    ): FetchOutcome {
        val url = URL("$DATA_BASE_URL$relativePath")
        val prefs = metaPrefs(context)
        val etagKey = "etag_$relativePath"
        val modKey = "mod_$relativePath"

        val connection = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 15_000
            requestMethod = "GET"
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "Beetstop-Android/${BuildConfig.VERSION_NAME}")
            if (!force && targetFile.exists()) {
                prefs.getString(etagKey, null)?.let { setRequestProperty("If-None-Match", it) }
                prefs.getString(modKey, null)?.let { setRequestProperty("If-Modified-Since", it) }
            }
        }

        return try {
            val code = connection.responseCode
            when (code) {
                HttpURLConnection.HTTP_NOT_MODIFIED -> FetchOutcome(updated = false, notModified = true)
                HttpURLConnection.HTTP_OK -> {
                    val body = connection.inputStream.bufferedReader().use { it.readText() }
                    val tmp = File(targetFile.parentFile, "${targetFile.name}.tmp")
                    tmp.writeText(body)
                    if (!tmp.renameTo(targetFile)) {
                        targetFile.writeText(body)
                        tmp.delete()
                    }
                    prefs.edit().apply {
                        connection.getHeaderField("ETag")?.let { putString(etagKey, it) }
                        connection.getHeaderField("Last-Modified")?.let { putString(modKey, it) }
                    }.apply()
                    FetchOutcome(updated = true, notModified = false)
                }
                else -> throw IllegalStateException("HTTP $code for $relativePath")
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun parseIndexJson(raw: String): SeasonIndex {
        val obj = JSONObject(raw)
        val arr = obj.optJSONArray("years") ?: JSONArray()
        val years = buildList {
            for (i in 0 until arr.length()) {
                val value = arr.optString(i).trim()
                if (value.isNotEmpty()) add(value)
            }
        }
        return SeasonIndex(years = years, updatedAt = obj.optString("updatedAt").takeIf { it.isNotBlank() })
    }

    fun parseSeasonJson(year: String, raw: String, zoneId: ZoneId): RaceSeason {
        val root = JSONObject(raw)
        val championships = LinkedHashMap<String, Championship>()
        val seriesKeys = root.keys()

        while (seriesKeys.hasNext()) {
            val seriesName = seriesKeys.next()
            val champObj = root.optJSONObject(seriesName) ?: continue
            val isFeeder = champObj.optBoolean("feeder", false)
            val parent = champObj.optString("parent").takeIf { it.isNotBlank() && it != "null" }
            val champDurations = parseDurationMap(champObj.opt("round-duration"))
            val roundsArray = champObj.optJSONArray("rounds") ?: JSONArray()

            val rounds = buildList {
                for (i in 0 until roundsArray.length()) {
                    val rObj = roundsArray.optJSONObject(i) ?: continue
                    val roundNumber = rObj.optInt("round", i + 1)
                    val roundName = rObj.optString("name", "Round $roundNumber")
                    val category = rObj.optString("category").takeIf { it.isNotBlank() && it != "null" }
                    val location = rObj.optString("location").takeIf { it.isNotBlank() && it != "null" }
                    val status = rObj.optString("status").takeIf { it.isNotBlank() && it != "null" }
                    val raceDuration = rObj.optInt("race-duration", -1).takeIf { it > 0 }
                    val roundDurations = buildMap {
                        putAll(parseDurationMap(rObj.opt("round-duration")))
                        putAll(parseDurationMap(rObj.opt("session-duration")))
                    }
                    val effectiveSeries = if (seriesName == "More Racing" && category != null) {
                        category
                    } else {
                        seriesName
                    }

                    val detailsObj = rObj.optJSONObject("details")
                    val sessions = buildList {
                        if (detailsObj != null) {
                            val dKeys = detailsObj.keys()
                            while (dKeys.hasNext()) {
                                val sName = dKeys.next()
                                val rawValue = if (detailsObj.isNull(sName)) null else detailsObj.optString(sName)
                                val (instant, isDateOnly) = ScheduleUtils.parseIsoToInstant(rawValue, zoneId)
                                val dur = ScheduleUtils.resolveSessionDuration(
                                    sessionName = sName,
                                    roundRaceDuration = raceDuration,
                                    roundDurations = roundDurations,
                                    championshipDurations = champDurations,
                                )
                                add(
                                    RaceSession(
                                        name = sName,
                                        isoRaw = rawValue,
                                        instant = instant,
                                        isDateOnly = isDateOnly,
                                        durationMinutes = dur,
                                    ),
                                )
                            }
                        }
                    }

                    val datedInstants = sessions.mapNotNull { it.instant }.sorted()
                    add(
                        RaceRound(
                            roundNumber = roundNumber,
                            name = roundName,
                            series = effectiveSeries,
                            parentSeries = seriesName,
                            category = category,
                            location = location,
                            status = status,
                            raceDurationMinutes = raceDuration,
                            durationMap = roundDurations,
                            sessions = sessions,
                            startInstant = datedInstants.firstOrNull(),
                            finishInstant = datedInstants.lastOrNull(),
                        ),
                    )
                }
            }.let { list ->
                if (seriesName == "More Racing" || list.any { it.category != null }) {
                    list.sortedWith(compareBy({ it.startInstant?.toEpochMilli() ?: Long.MAX_VALUE }, { it.roundNumber }))
                } else {
                    list.sortedBy { it.roundNumber }
                }
            }

            championships[seriesName] = Championship(
                name = seriesName,
                isFeeder = isFeeder,
                parent = parent,
                durationMap = champDurations,
                rounds = rounds,
            )
        }

        return RaceSeason(year = year, championships = championships)
    }

    private fun parseDurationMap(node: Any?): Map<String, Int> {
        val obj: JSONObject = when (node) {
            is JSONObject -> node
            is JSONArray -> (0 until node.length()).firstNotNullOfOrNull { node.optJSONObject(it) } ?: return emptyMap()
            else -> return emptyMap()
        }
        return buildMap {
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val value = obj.optInt(key, -1)
                if (value > 0) put(key, value)
            }
        }
    }
}
