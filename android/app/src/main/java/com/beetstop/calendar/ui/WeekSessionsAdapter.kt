package com.beetstop.calendar.ui

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.beetstop.calendar.R
import com.beetstop.calendar.data.AppSettings
import com.beetstop.calendar.data.RaceRound
import com.beetstop.calendar.data.ScheduleUtils
import com.beetstop.calendar.data.SessionWithRound
import com.beetstop.calendar.databinding.ItemWeekSessionBinding
import java.time.Instant

class WeekSessionsAdapter(
    private val onRoundClick: (RaceRound) -> Unit,
) : RecyclerView.Adapter<WeekSessionsAdapter.SessionVH>() {

    private var sessions: List<SessionWithRound> = emptyList()
    private var settings: AppSettings = AppSettings()
    private var now: Instant = Instant.now()
    private var markerIndex: Int = -1

    fun submitList(
        newSessions: List<SessionWithRound>,
        newSettings: AppSettings,
        currentInstant: Instant,
        nowMarkerIndex: Int,
    ) {
        sessions = newSessions
        settings = newSettings
        now = currentInstant
        markerIndex = nowMarkerIndex
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SessionVH {
        val binding = ItemWeekSessionBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return SessionVH(binding)
    }

    override fun onBindViewHolder(holder: SessionVH, position: Int) {
        holder.bind(sessions[position], settings, now, showNowMarker = position == markerIndex, onRoundClick)
    }

    override fun getItemCount(): Int = sessions.size

    class SessionVH(private val b: ItemWeekSessionBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(
            item: SessionWithRound,
            settings: AppSettings,
            now: Instant,
            showNowMarker: Boolean,
            onRoundClick: (RaceRound) -> Unit,
        ) {
            val ctx = b.root.context
            val session = item.session
            val round = item.round
            val isLive = !round.isCancelled && ScheduleUtils.isSessionLive(session, now)
            val isElapsed = ScheduleUtils.isSessionElapsed(session, now)

            if (showNowMarker) {
                b.nowMarkerRow.visibility = View.VISIBLE
                b.nowMarkerTime.text = "NOW · ${ScheduleUtils.formatTime(now, false, settings)}"
            } else {
                b.nowMarkerRow.visibility = View.GONE
            }

            b.seriesBadge.text = ScheduleUtils.formatSeriesBadge(item.series)
            if (isLive || session.isMainRace) {
                b.seriesBadge.backgroundTintList =
                    ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.brand_yellow))
                b.seriesBadge.setTextColor(ContextCompat.getColor(ctx, R.color.brand_ink))
            } else {
                b.seriesBadge.backgroundTintList = null
                b.seriesBadge.setTextColor(ContextCompat.getColor(ctx, R.color.md_theme_onSurface))
            }

            b.weekDateLine.text = ScheduleUtils.formatDate(session.instant, session.isDateOnly, settings)
            b.weekRoundName.text = round.name

            val metaParts = buildList {
                add(session.displayName)
                add(item.series)
                ScheduleUtils.formatDuration(session.durationMinutes)?.let { add(it) }
            }
            b.weekSessionMeta.text = metaParts.joinToString(" · ")
            b.weekTimeText.text = ScheduleUtils.formatTime(session.instant, session.isDateOnly, settings)

            when {
                round.isCancelled -> {
                    b.weekStatusBadge.visibility = View.VISIBLE
                    b.weekStatusBadge.text = "CANCELLED"
                    b.weekStatusBadge.backgroundTintList =
                        ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.md_theme_surfaceContainerHighest))
                    b.weekStatusBadge.setTextColor(ContextCompat.getColor(ctx, R.color.md_theme_onSurfaceVariant))
                    b.sessionCard.alpha = 0.6f
                    b.sessionCard.isEnabled = false
                }
                isLive -> {
                    b.weekStatusBadge.visibility = View.VISIBLE
                    b.weekStatusBadge.text = "LIVE"
                    b.weekStatusBadge.backgroundTintList =
                        ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.live_red))
                    b.weekStatusBadge.setTextColor(ContextCompat.getColor(ctx, android.R.color.white))
                    b.sessionCard.strokeColor = ContextCompat.getColor(ctx, R.color.live_red)
                    b.sessionCard.alpha = 1f
                    b.sessionCard.isEnabled = true
                }
                else -> {
                    b.weekStatusBadge.visibility = View.GONE
                    b.sessionCard.strokeColor = if (session.isMainRace && !isElapsed) {
                        ContextCompat.getColor(ctx, R.color.brand_yellow)
                    } else {
                        ContextCompat.getColor(ctx, R.color.md_theme_outlineVariant)
                    }
                    b.sessionCard.alpha = if (isElapsed) 0.68f else 1f
                    b.sessionCard.isEnabled = true
                }
            }

            b.sessionCard.setOnClickListener {
                if (!round.isCancelled) onRoundClick(round)
            }
        }
    }
}
