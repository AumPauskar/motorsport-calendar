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
import com.beetstop.calendar.databinding.ItemRoundBinding
import com.beetstop.calendar.databinding.ItemSectionHeaderBinding
import java.time.Instant

sealed class RoundListItem {
    data class Header(val title: String, val count: Int) : RoundListItem()
    data class RoundRow(val round: RaceRound, val isLive: Boolean, val isElapsed: Boolean) : RoundListItem()
}

class RoundsAdapter(
    private val onRoundClick: (RaceRound) -> Unit,
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private var items: List<RoundListItem> = emptyList()
    private var settings: AppSettings = AppSettings()

    fun submitList(newItems: List<RoundListItem>, newSettings: AppSettings) {
        items = newItems
        settings = newSettings
        notifyDataSetChanged()
    }

    override fun getItemViewType(position: Int): Int = when (items[position]) {
        is RoundListItem.Header -> TYPE_HEADER
        is RoundListItem.RoundRow -> TYPE_ROUND
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == TYPE_HEADER) {
            HeaderVH(ItemSectionHeaderBinding.inflate(inflater, parent, false))
        } else {
            RoundVH(ItemRoundBinding.inflate(inflater, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val item = items[position]) {
            is RoundListItem.Header -> (holder as HeaderVH).bind(item)
            is RoundListItem.RoundRow -> (holder as RoundVH).bind(item, settings, onRoundClick)
        }
    }

    override fun getItemCount(): Int = items.size

    private class HeaderVH(private val b: ItemSectionHeaderBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(item: RoundListItem.Header) {
            b.sectionHeaderTitle.text = item.title
            b.sectionHeaderCount.text = item.count.toString()
        }
    }

    private class RoundVH(private val b: ItemRoundBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(
            item: RoundListItem.RoundRow,
            settings: AppSettings,
            onRoundClick: (RaceRound) -> Unit,
        ) {
            val ctx = b.root.context
            val round = item.round
            b.roundNumberText.text = round.roundNumber.toString().padStart(2, '0')
            b.roundNameText.text = round.name
            b.roundDateText.text = ScheduleUtils.formatDateRange(round.startInstant, round.finishInstant, settings)

            if (!round.category.isNullOrBlank()) {
                b.roundCategoryPill.visibility = View.VISIBLE
                b.roundCategoryPill.text = round.category
            } else {
                b.roundCategoryPill.visibility = View.GONE
            }

            val summaryParts = buildList {
                if (!round.location.isNullOrBlank()) add(round.location)
                val sessionCount = round.sessions.size
                if (sessionCount > 0) add("$sessionCount session${if (sessionCount == 1) "" else "s"}")
                round.raceDurationMinutes?.let { ScheduleUtils.formatDuration(it)?.let { d -> add("Race $d") } }
            }
            b.roundSummaryText.text = summaryParts.joinToString(" · ").ifEmpty { "Schedule TBD" }

            when {
                round.isCancelled -> {
                    b.roundStatusPill.visibility = View.VISIBLE
                    b.roundStatusPill.text = ctx.getString(R.string.cancelled)
                    b.roundStatusPill.backgroundTintList =
                        ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.md_theme_surfaceContainerHighest))
                    b.roundStatusPill.setTextColor(ContextCompat.getColor(ctx, R.color.md_theme_onSurfaceVariant))
                    b.root.alpha = 0.6f
                    b.root.isEnabled = false
                }
                item.isLive -> {
                    b.roundStatusPill.visibility = View.VISIBLE
                    b.roundStatusPill.text = "LIVE"
                    b.roundStatusPill.backgroundTintList =
                        ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.live_red))
                    b.roundStatusPill.setTextColor(ContextCompat.getColor(ctx, android.R.color.white))
                    b.root.alpha = 1f
                    b.root.isEnabled = true
                }
                item.isElapsed -> {
                    b.roundStatusPill.visibility = View.VISIBLE
                    b.roundStatusPill.text = "DONE"
                    b.roundStatusPill.backgroundTintList =
                        ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.md_theme_surfaceContainerHighest))
                    b.roundStatusPill.setTextColor(ContextCompat.getColor(ctx, R.color.md_theme_onSurfaceVariant))
                    b.root.alpha = 0.72f
                    b.root.isEnabled = true
                }
                else -> {
                    b.roundStatusPill.visibility = View.GONE
                    b.root.alpha = 1f
                    b.root.isEnabled = true
                }
            }

            b.roundBadgeContainer.backgroundTintList = if (!item.isElapsed && !round.isCancelled) {
                ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.brand_yellow))
            } else {
                null
            }
            if (!item.isElapsed && !round.isCancelled) {
                b.roundNumberText.setTextColor(ContextCompat.getColor(ctx, R.color.brand_ink))
            } else {
                b.roundNumberText.setTextColor(ContextCompat.getColor(ctx, R.color.md_theme_onSurface))
            }

            b.root.setOnClickListener {
                if (!round.isCancelled) onRoundClick(round)
            }
        }
    }

    companion object {
        private const val TYPE_HEADER = 0
        private const val TYPE_ROUND = 1

        fun buildItems(rounds: List<RaceRound>, now: Instant): List<RoundListItem> {
            val active = mutableListOf<RoundListItem.RoundRow>()
            val completed = mutableListOf<RoundListItem.RoundRow>()
            for (round in rounds) {
                val isElapsed = ScheduleUtils.isRoundElapsed(round, now)
                val isLive = !round.isCancelled && round.sessions.any { ScheduleUtils.isSessionLive(it, now) }
                val row = RoundListItem.RoundRow(round, isLive, isElapsed)
                if (isElapsed) completed.add(row) else active.add(row)
            }
            return buildList {
                if (active.isNotEmpty()) {
                    add(RoundListItem.Header("Upcoming", active.size))
                    addAll(active)
                }
                if (completed.isNotEmpty()) {
                    add(RoundListItem.Header("Completed", completed.size))
                    addAll(completed)
                }
            }
        }
    }
}
