package com.beetstop.calendar.data

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.time.DayOfWeek
import java.util.Locale

object ScheduleUtils {

    fun parseIsoToInstant(raw: String?, zoneId: ZoneId): Pair<Instant?, Boolean> {
        if (raw.isNullOrBlank()) return null to false
        val trimmed = raw.trim()
        // Date-only strings like "2026-10-01"
        if (trimmed.length == 10 && trimmed[4] == '-' && trimmed[7] == '-') {
            return runCatching {
                LocalDate.parse(trimmed).atStartOfDay(zoneId).toInstant()
            }.getOrNull() to true
        }
        return runCatching { Instant.parse(trimmed) }.getOrNull() to false
    }

    fun resolveSessionDuration(
        sessionName: String,
        roundRaceDuration: Int?,
        roundDurations: Map<String, Int>,
        championshipDurations: Map<String, Int>,
    ): Int? {
        if (sessionName.equals("race", ignoreCase = true) && roundRaceDuration != null) {
            return roundRaceDuration
        }
        val baseName = sessionName.replace(Regex("_[0-9]+$"), "")
        val fpFamily = if (Regex("^FP\\d+$", RegexOption.IGNORE_CASE).matches(sessionName)) "FP" else null

        for (map in listOf(roundDurations, championshipDurations)) {
            map[sessionName]?.let { return it }
            map[baseName]?.let { return it }
            if (fpFamily != null) map[fpFamily]?.let { return it }
        }
        return null
    }

    fun formatDuration(minutes: Int?): String? {
        if (minutes == null || minutes <= 0) return null
        return when {
            minutes >= 60 && minutes % 60 == 0 -> "${minutes / 60}h"
            minutes > 60 -> "${minutes / 60}h ${minutes % 60}m"
            else -> "$minutes min"
        }
    }

    fun isSessionLive(session: RaceSession, now: Instant): Boolean {
        if (session.isDateOnly) return false
        val start = session.instant ?: return false
        val dur = session.durationMinutes ?: return false
        val end = start.plus(Duration.ofMinutes(dur.toLong()))
        return !now.isBefore(start) && now.isBefore(end)
    }

    fun isSessionElapsed(session: RaceSession, now: Instant): Boolean {
        val start = session.instant ?: return false
        val completion = when {
            session.isDateOnly -> start.plus(Duration.ofHours(24))
            session.durationMinutes != null -> start.plus(Duration.ofMinutes(session.durationMinutes.toLong()))
            else -> start
        }
        return !completion.isAfter(now)
    }

    fun isRoundElapsed(round: RaceRound, now: Instant): Boolean {
        val dated = round.sessions.filter { it.instant != null }
        if (dated.isEmpty()) return false
        val last = dated.maxBy { it.instant!! }
        return isSessionElapsed(last, now)
    }

    fun getLiveSessions(sessions: List<SessionWithRound>, now: Instant): List<SessionWithRound> =
        sessions
            .filter { !it.round.isCancelled && isSessionLive(it.session, now) }
            .sortedBy { it.session.instant }

    fun getNextSession(sessions: List<SessionWithRound>, now: Instant): SessionWithRound? =
        sessions
            .filter { !it.round.isCancelled && it.session.instant != null && it.session.instant.isAfter(now) }
            .minByOrNull { it.session.instant!! }

    fun getChampionshipGroups(season: RaceSeason?): List<ChampionshipGroup> {
        if (season == null) return emptyList()
        val groups = LinkedHashMap<String, MutableList<String>>()
        for ((name, champ) in season.championships) {
            if (!champ.isFeeder) {
                groups.putIfAbsent(name, mutableListOf())
            }
        }
        for ((name, champ) in season.championships) {
            if (champ.isFeeder && !champ.parent.isNullOrBlank()) {
                groups.getOrPut(champ.parent) { mutableListOf() }.add(name)
            } else if (champ.isFeeder) {
                groups.putIfAbsent(name, mutableListOf())
            }
        }
        return groups.map { (name, children) -> ChampionshipGroup(name, children) }
    }

    fun getAllSessions(season: RaceSeason?, seriesFilter: String? = null): List<SessionWithRound> {
        if (season == null) return emptyList()
        return season.championships.values.flatMap { champ ->
            champ.rounds.flatMap { round ->
                round.sessions.map { session ->
                    SessionWithRound(session, round, round.series)
                }
            }
        }.filter { item ->
            seriesFilter.isNullOrBlank() ||
                item.series.equals(seriesFilter, ignoreCase = true) ||
                item.round.parentSeries.equals(seriesFilter, ignoreCase = true)
        }
    }

    fun getWeekWindow(now: Instant, zoneId: ZoneId, weekOffset: Int): Pair<Instant, Instant> {
        val today = now.atZone(zoneId).toLocalDate()
        val monday = today
            .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            .plusWeeks(weekOffset.toLong())
        val start = monday.atStartOfDay(zoneId).toInstant()
        // Match web app: Monday through next Monday (8 days)
        val end = monday.plusDays(8).atStartOfDay(zoneId).toInstant()
        return start to end
    }

    fun getWeekSessions(
        season: RaceSeason?,
        now: Instant,
        zoneId: ZoneId,
        weekOffset: Int,
        seriesFilter: String? = null,
    ): List<SessionWithRound> {
        val (start, end) = getWeekWindow(now, zoneId, weekOffset)
        return getAllSessions(season, seriesFilter)
            .filter { item ->
                val t = item.session.instant ?: return@filter false
                !t.isBefore(start) && t.isBefore(end)
            }
            .sortedBy { it.session.instant }
    }

    fun formatCountdown(target: Instant, now: Instant): String {
        val secs = Duration.between(now, target).seconds
        if (secs <= 0) return "Starting now"
        val days = secs / 86_400
        val hours = (secs % 86_400) / 3_600
        val mins = (secs % 3_600) / 60
        val remSecs = secs % 60
        return when {
            days > 0 -> "${days}d ${hours}h ${mins}m"
            hours > 0 -> "${hours}h ${mins}m"
            else -> "${mins}m ${remSecs.toString().padStart(2, '0')}s"
        }
    }

    fun formatDate(instant: Instant?, isDateOnly: Boolean, settings: AppSettings): String {
        if (instant == null) return "TBD"
        val zdt = instant.atZone(settings.effectiveZoneId)
        val pattern = when {
            settings.dateTimeFormat == "manual" -> when (settings.dateStyle) {
                "mdy" -> "EEE, MM/dd/yyyy"
                "ymd" -> "EEE, yyyy/MM/dd"
                else -> "EEE, dd/MM/yyyy"
            }
            isDateOnly -> "EEE, MMM d, yyyy"
            else -> "EEE, MMM d"
        }
        return DateTimeFormatter.ofPattern(pattern, Locale.getDefault()).format(zdt)
    }

    fun formatShortDate(instant: Instant?, settings: AppSettings): String {
        if (instant == null) return "TBD"
        val zdt = instant.atZone(settings.effectiveZoneId)
        val pattern = if (settings.dateTimeFormat == "manual") {
            when (settings.dateStyle) {
                "mdy" -> "MM/dd/yyyy"
                "ymd" -> "yyyy/MM/dd"
                else -> "dd/MM/yyyy"
            }
        } else {
            "MMM d"
        }
        return DateTimeFormatter.ofPattern(pattern, Locale.getDefault()).format(zdt)
    }

    fun formatTime(instant: Instant?, isDateOnly: Boolean, settings: AppSettings): String {
        if (instant == null) return "TBD"
        if (isDateOnly) return "All day"
        val zdt = instant.atZone(settings.effectiveZoneId)
        val use24 = when (settings.dateTimeFormat) {
            "manual" -> settings.timeStyle == "24"
            else -> true
        }
        val pattern = if (use24) "HH:mm" else "h:mm a"
        return DateTimeFormatter.ofPattern(pattern, Locale.getDefault()).format(zdt)
    }

    fun formatDateRange(start: Instant?, finish: Instant?, settings: AppSettings): String {
        if (start == null) return "Dates TBD"
        val startStr = formatShortDate(start, settings)
        if (finish == null) return startStr
        val endStr = formatShortDate(finish, settings)
        return if (startStr == endStr) startStr else "$startStr – $endStr"
    }

    fun formatWeekTitle(weekOffset: Int, sessions: List<SessionWithRound>, settings: AppSettings): String {
        if (sessions.isEmpty() && weekOffset != 0 && weekOffset != 1 && weekOffset != -1) {
            return "No races this week"
        }
        return when (weekOffset) {
            0 -> "This week"
            1 -> "Next week"
            -1 -> "Last week"
            else -> {
                val first = sessions.firstOrNull()?.session?.instant
                val last = sessions.lastOrNull()?.session?.instant
                if (first != null && last != null) {
                    formatDateRange(first, last, settings)
                } else {
                    "Week +$weekOffset"
                }
            }
        }
    }

    fun formatSeriesBadge(name: String): String {
        val cleaned = name.trim()
        return when {
            cleaned.equals("Formula 1", true) -> "F1"
            cleaned.equals("Formula 2", true) -> "F2"
            cleaned.equals("Formula 3", true) -> "F3"
            cleaned.equals("Formula E", true) -> "FE"
            cleaned.equals("F1 Academy", true) -> "FA"
            cleaned.equals("MotoGP", true) -> "GP"
            cleaned.equals("Moto2", true) -> "M2"
            cleaned.equals("Moto3", true) -> "M3"
            cleaned.equals("WSBK", true) -> "SB"
            cleaned.equals("WEC", true) -> "WE"
            cleaned.equals("WRC", true) -> "RC"
            cleaned.startsWith("IMSA", true) -> "IM"
            cleaned.length >= 2 -> cleaned.take(2).uppercase(Locale.getDefault())
            else -> cleaned.uppercase(Locale.getDefault())
        }
    }

    fun formatLastSync(epochMillis: Long, settings: AppSettings): String {
        if (epochMillis <= 0L) return "Not synced yet"
        val zdt = ZonedDateTime.ofInstant(Instant.ofEpochMilli(epochMillis), settings.effectiveZoneId)
        val date = DateTimeFormatter.ofPattern("MMM d", Locale.getDefault()).format(zdt)
        val time = formatTime(Instant.ofEpochMilli(epochMillis), false, settings)
        return "$date · $time"
    }
}
