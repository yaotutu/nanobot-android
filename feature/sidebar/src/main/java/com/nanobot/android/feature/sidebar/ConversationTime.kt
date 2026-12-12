package com.nanobot.android.feature.sidebar

import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.nanobot.android.core.model.ChatSummary
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.concurrent.TimeUnit
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** 旧版快照可能没有活动时间。仅在规范活动时间缺失时才用可解析的旧字段回退。 */
internal fun ChatSummary.sidebarActivityTimeMs(): Long? =
    conversationActivityMs?.takeIf { it > 0L }
        ?: updatedAt.toSidebarEpochMillis()
        ?: createdAt.toSidebarEpochMillis()

@OptIn(ExperimentalTime::class)
private fun String?.toSidebarEpochMillis(): Long? =
    this?.let { runCatching { Instant.parse(it).toEpochMilliseconds() }.getOrNull()?.takeIf { ms -> ms > 0L } }

/** 时间单位按经过时间计算，跨午夜不会提前显示「1 天前」，轻微时钟偏差显示为「刚刚」。 */
internal enum class ConversationTimeUnit(val minutes: Long, val plurals: Int) {
    MINUTE(1, R.plurals.conversation_minutes_ago),
    HOUR(60, R.plurals.conversation_hours_ago),
    DAY(24 * 60, R.plurals.conversation_days_ago),
    WEEK(7 * 24 * 60, R.plurals.conversation_weeks_ago);

    companion object {
        fun forAge(ageMinutes: Long): ConversationTimeUnit? = when (ageMinutes) {
            in 1..<HOUR.minutes -> MINUTE
            in HOUR.minutes..<DAY.minutes -> HOUR
            in DAY.minutes..<WEEK.minutes -> DAY
            in WEEK.minutes..(WEEK.minutes * 4) -> WEEK
            else -> null
        }
    }
}

@Composable
internal fun conversationTimeLabel(timestampMs: Long, nowMs: Long): String {
    val elapsedMs = (nowMs - timestampMs).coerceAtLeast(0L)
    val ageMinutes = TimeUnit.MILLISECONDS.toMinutes(elapsedMs)
    if (ageMinutes == 0L) return stringResource(R.string.conversation_just_now)

    val unit = ConversationTimeUnit.forAge(ageMinutes)
    if (unit != null) {
        val count = (ageMinutes / unit.minutes).toInt()
        return pluralStringResource(unit.plurals, count, count)
    }
    // 月日顺序由当前应用语言决定；年份按设备时区判断，让跨年日期在列表里也能识别。
    val locale = LocalConfiguration.current.locales[0]
    return remember(timestampMs, nowMs, locale) {
        val calendar = Calendar.getInstance().apply { timeInMillis = nowMs }
        val currentYear = calendar.get(Calendar.YEAR)
        calendar.timeInMillis = timestampMs
        val skeleton = if (calendar.get(Calendar.YEAR) == currentYear) "MMMd" else "yMMMd"
        SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, skeleton), locale).format(Date(timestampMs))
    }
}
