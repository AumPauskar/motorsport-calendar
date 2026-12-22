package com.beetstop.calendar.widget

import com.beetstop.calendar.data.RaceSeason
import com.beetstop.calendar.data.ScheduleUtils
import com.beetstop.calendar.data.SessionWithRound
import com.beetstop.calendar.data.WidgetTarget
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

enum class WidgetMode(val label: String, val pillLabel: String) {
    NEXT_SESSION("Next session", "NEXT SESSION"),
    NEXT_COMPETITIVE("Next competitive (quali / sprint / race)", "COMPETITIVE"),
    NEXT_RACE("Next race", "NEXT RACE"),
    CUSTOM_EVENT("Custom event", "PINNED EVENT"),
    ;

    fun matches(session: com.beetstop.calendar.data.RaceSession): Boolean = when (this) {
        NEXT_SESSION -> true
        NEXT_COMPETITIVE -> ScheduleUtils.isCompetitiveSession(session)
        NEXT_RACE -> ScheduleUtils.isRaceSession(session)
        CUSTOM_EVENT -> true
    }

    companion object {
        fun fromName(raw: String?): WidgetMode =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: NEXT_SESSION
    }
}

enum class CountdownStyle(val label: String) {
    COMPACT("Compact (1d 4h)"),
    FULL("Full (1d 4h 12m)"),
    LIVE_TICK("Live ticker (<48h)"),
    RELATIVE("Relative (Tomorrow · 14:30)"),
    ;

    companion object {
        fun fromName(raw: String?): CountdownStyle =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: LIVE_TICK
    }
}

enum class AccentStyle(val label: String) {
    YELLOW("Yellow"),
    SUBTLE("Subtle"),
    CLEAR("Clear"),
    ;

    companion object {
        fun fromName(raw: String?): AccentStyle =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: YELLOW
    }
}

enum class WidgetDensity(val label: String) {
    AUTO("Auto"),
    COMPACT("Compact"),
    SPACIOUS("Spacious"),
    ;

    companion object {
        fun fromName(raw: String?): WidgetDensity =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: AUTO
    }
}

data class WidgetConfig(
    val mode: WidgetMode = WidgetMode.NEXT_SESSION,
    /** Empty set means all championships. Supports multi-select. */
    val championships: Set<String> = emptySet(),
    val customYear: String? = null,
    val customRoundId: String? = null,
    /** Optional specific session key inside customRoundId. null = next/live or main race. */
    val customSessionName: String? = null,
    val revertCustomAfterElapsed: Boolean = true,
    val includeLive: Boolean = true,
    val showCountdown: Boolean = true,
    val showDateTime: Boolean = true,
    val showChampionshipBadge: Boolean = true,
    val showRoundNumber: Boolean = false,
    val showDuration: Boolean = true,
    val showYearOnRollover: Boolean = true,
    val countdownStyle: CountdownStyle = CountdownStyle.LIVE_TICK,
    val accentStyle: AccentStyle = AccentStyle.YELLOW,
    val density: WidgetDensity = WidgetDensity.AUTO,
) {
    fun scopeLabel(): String = when {
        mode == WidgetMode.CUSTOM_EVENT -> "Pinned event"
        championships.isEmpty() -> "All championships"
        championships.size == 1 -> championships.first()
        else -> "${championships.size} series"
    }

    fun toJson(): String = JSONObject().apply {
        put("mode", mode.name)
        put("championships", JSONArray(championships.toList()))
        customYear?.let { put("customYear", it) }
        customRoundId?.let { put("customRoundId", it) }
        customSessionName?.let { put("customSessionName", it) }
        put("revertCustomAfterElapsed", revertCustomAfterElapsed)
        put("includeLive", includeLive)
        put("showCountdown", showCountdown)
        put("showDateTime", showDateTime)
        put("showChampionshipBadge", showChampionshipBadge)
        put("showRoundNumber", showRoundNumber)
        put("showDuration", showDuration)
        put("showYearOnRollover", showYearOnRollover)
        put("countdownStyle", countdownStyle.name)
        put("accentStyle", accentStyle.name)
        put("density", density.name)
    }.toString()

    companion object {
        fun fromJson(raw: String?): WidgetConfig? {
            if (raw.isNullOrBlank()) return null
            return runCatching {
                val obj = JSONObject(raw)
                val champsArr = obj.optJSONArray("championships")
                val champs = buildSet {
                    if (champsArr != null) {
                        for (i in 0 until champsArr.length()) {
                            val v = champsArr.optString(i).trim()
                            if (v.isNotEmpty()) add(v)
                        }
                    }
                }
                WidgetConfig(
                    mode = WidgetMode.fromName(obj.optString("mode")),
                    championships = champs,
                    customYear = obj.optString("customYear").takeIf { it.isNotBlank() && it != "null" },
                    customRoundId = obj.optString("customRoundId").takeIf { it.isNotBlank() && it != "null" },
                    customSessionName = obj.optString("customSessionName").takeIf { it.isNotBlank() && it != "null" },
                    revertCustomAfterElapsed = obj.optBoolean("revertCustomAfterElapsed", true),
                    includeLive = obj.optBoolean("includeLive", true),
                    showCountdown = obj.optBoolean("showCountdown", true),
                    showDateTime = obj.optBoolean("showDateTime", true),
                    showChampionshipBadge = obj.optBoolean("showChampionshipBadge", true),
                    showRoundNumber = obj.optBoolean("showRoundNumber", false),
                    showDuration = obj.optBoolean("showDuration", true),
                    showYearOnRollover = obj.optBoolean("showYearOnRollover", true),
                    countdownStyle = CountdownStyle.fromName(obj.optString("countdownStyle")),
                    accentStyle = AccentStyle.fromName(obj.optString("accentStyle")),
                    density = WidgetDensity.fromName(obj.optString("density")),
                )
            }.getOrNull()
        }
    }
}

object WidgetTargetResolver {

    /**
     * Resolves the single target session for the Countdown widget, including
     * custom event pinning, regex mode filtering, multi-championship scope,
     * and automatic rollover into next year's cached season JSON.
     */
    fun resolve(
        config: WidgetConfig,
        seasons: Map<String, RaceSeason>,
        now: Instant,
        zoneId: ZoneId,
    ): WidgetTarget? {
        val currentYearInt = ZonedDateTime.now(zoneId).year
        val currentYearStr = currentYearInt.toString()

        // Mode 4: Custom pinned event
        if (config.mode == WidgetMode.CUSTOM_EVENT && !config.customRoundId.isNullOrBlank()) {
            val customMatch = resolveCustomEvent(config, seasons, now)
            if (customMatch != null) {
                val elapsed = ScheduleUtils.isSessionElapsed(customMatch.session, now)
                if (!elapsed || !config.revertCustomAfterElapsed) {
                    val isLive = !customMatch.round.isCancelled && ScheduleUtils.isSessionLive(customMatch.session, now)
                    val isRolled = (customMatch.year.toIntOrNull() ?: currentYearInt) > currentYearInt
                    return WidgetTarget(
                        item = customMatch,
                        isLive = isLive,
                        isRolledOver = isRolled,
                        isCustom = true,
                        currentYear = currentYearStr,
                    )
                }
            }
            // If elapsed & revert enabled (or missing), fall through to next session matching scope
        }

        val allAcrossYears = ScheduleUtils.getAllSessionsAcrossYears(
            seasons = seasons,
            minYear = currentYearInt,
            seriesFilters = config.championships,
        ).filter { !it.round.isCancelled && config.mode.matches(it.session) }

        if (allAcrossYears.isEmpty()) return null

        val live = if (config.includeLive) {
            allAcrossYears.firstOrNull { ScheduleUtils.isSessionLive(it.session, now) }
        } else {
            null
        }
        if (live != null) {
            val isRolled = (live.year.toIntOrNull() ?: currentYearInt) > currentYearInt
            return WidgetTarget(live, isLive = true, isRolledOver = isRolled, isCustom = false, currentYear = currentYearStr)
        }

        val next = allAcrossYears.firstOrNull { it.session.instant != null && it.session.instant.isAfter(now) }
            ?: return null
        val isRolled = (next.year.toIntOrNull() ?: currentYearInt) > currentYearInt
        return WidgetTarget(next, isLive = false, isRolledOver = isRolled, isCustom = false, currentYear = currentYearStr)
    }

    private fun resolveCustomEvent(
        config: WidgetConfig,
        seasons: Map<String, RaceSeason>,
        now: Instant,
    ): SessionWithRound? {
        val searchSeasons = if (!config.customYear.isNullOrBlank()) {
            listOfNotNull(seasons[config.customYear])
        } else {
            seasons.values.toList()
        }
        for (season in searchSeasons) {
            val round = season.championships.values
                .flatMap { it.rounds }
                .firstOrNull { it.stableId == config.customRoundId }
                ?: continue

            val candidates = round.sessions.map { SessionWithRound(it, round, round.series, season.year) }
            if (!config.customSessionName.isNullOrBlank()) {
                return candidates.firstOrNull { it.session.name == config.customSessionName }
                    ?: candidates.firstOrNull()
            }
            val live = candidates.firstOrNull { ScheduleUtils.isSessionLive(it.session, now) }
            if (live != null) return live
            val next = candidates
                .filter { it.session.instant != null && it.session.instant.isAfter(now) }
                .minByOrNull { it.session.instant!! }
            if (next != null) return next
            return candidates.firstOrNull { it.session.isMainRace } ?: candidates.lastOrNull()
        }
        return null
    }

    /**
     * Resolves the list of sessions for the Agenda / Week widget with mode filtering
     * and automatic rollover into the next available upcoming sessions / next year.
     */
    fun resolveAgenda(
        config: WidgetConfig,
        seasons: Map<String, RaceSeason>,
        now: Instant,
        zoneId: ZoneId,
    ): Pair<List<SessionWithRound>, Boolean> {
        val currentYearInt = ZonedDateTime.now(zoneId).year

        // Custom event mode shows all sessions of that pinned round
        if (config.mode == WidgetMode.CUSTOM_EVENT && !config.customRoundId.isNullOrBlank()) {
            val searchSeasons = if (!config.customYear.isNullOrBlank()) {
                listOfNotNull(seasons[config.customYear])
            } else {
                seasons.values.toList()
            }
            for (season in searchSeasons) {
                val round = season.championships.values
                    .flatMap { it.rounds }
                    .firstOrNull { it.stableId == config.customRoundId }
                if (round != null) {
                    val items = round.sessions
                        .map { SessionWithRound(it, round, round.series, season.year) }
                        .sortedBy { it.session.instant?.toEpochMilli() ?: Long.MAX_VALUE }
                    val isRolled = (season.year.toIntOrNull() ?: currentYearInt) > currentYearInt
                    return items to isRolled
                }
            }
        }

        val allAcrossYears = ScheduleUtils.getAllSessionsAcrossYears(
            seasons = seasons,
            minYear = currentYearInt,
            seriesFilters = config.championships,
        ).filter { !it.round.isCancelled && config.mode.matches(it.session) }

        val upcoming = allAcrossYears.filter { item ->
            val live = config.includeLive && ScheduleUtils.isSessionLive(item.session, now)
            val future = item.session.instant != null && item.session.instant.isAfter(now)
            live || future
        }

        val limited = if (config.mode == WidgetMode.NEXT_SESSION) {
            // Try this week first; if empty, roll over to next upcoming sessions (including next year!)
            val (_, weekEnd) = ScheduleUtils.getWeekWindow(now, zoneId, weekOffset = 0)
            val thisWeek = upcoming.filter { item ->
                val t = item.session.instant ?: return@filter false
                t.isBefore(weekEnd)
            }
            if (thisWeek.isNotEmpty()) thisWeek else upcoming.take(15)
        } else {
            upcoming.take(15)
        }

        val isRolledOver = limited.any { (it.year.toIntOrNull() ?: currentYearInt) > currentYearInt }
        return limited to isRolledOver
    }
}
