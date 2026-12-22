package com.beetstop.calendar.data

import java.time.Instant

data class SeasonIndex(
    val years: List<String>,
    val updatedAt: String? = null,
)

data class RaceSeason(
    val year: String,
    val championships: LinkedHashMap<String, Championship>,
)

data class Championship(
    val name: String,
    val isFeeder: Boolean,
    val parent: String?,
    val durationMap: Map<String, Int>,
    val rounds: List<RaceRound>,
)

data class ChampionshipGroup(
    val name: String,
    val children: List<String>,
)

data class RaceRound(
    val roundNumber: Int,
    val name: String,
    val series: String,
    val parentSeries: String,
    val category: String?,
    val location: String?,
    val status: String?,
    val raceDurationMinutes: Int?,
    val durationMap: Map<String, Int>,
    val sessions: List<RaceSession>,
    val startInstant: Instant?,
    val finishInstant: Instant?,
) {
    val isCancelled: Boolean
        get() = status.equals("cancelled", ignoreCase = true)

    val stableId: String
        get() = "$parentSeries|$roundNumber|$name"
}

data class RaceSession(
    val name: String,
    val isoRaw: String?,
    val instant: Instant?,
    val isDateOnly: Boolean,
    val durationMinutes: Int?,
) {
    val displayName: String
        get() = name.replace('_', ' ')

    val isMainRace: Boolean
        get() = name.equals("race", ignoreCase = true)
}

data class SessionWithRound(
    val session: RaceSession,
    val round: RaceRound,
    val series: String,
    val year: String = "",
)

data class WidgetTarget(
    val item: SessionWithRound,
    val isLive: Boolean,
    val isRolledOver: Boolean,
    val isCustom: Boolean,
    val currentYear: String,
)

data class SyncResult(
    val success: Boolean,
    val updated: Boolean,
    val years: List<String>,
    val errorMessage: String? = null,
)
