package ink.qingwu.changting.util

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

object TimeFormat {
    private val zone: ZoneId get() = ZoneId.systemDefault()
    private val hmFmt = DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault())
    private val dateFmt = DateTimeFormatter.ofPattern("yyyy/M/d", Locale.getDefault())
    private val weekNames = arrayOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

    /** 会话列表右上角的时间：今天 HH:mm / 昨天 / 周X / yyyy/M/d */
    fun listTime(ts: Long): String {
        if (ts <= 0L) return ""
        val today = LocalDate.now(zone)
        val dt = Instant.ofEpochMilli(ts).atZone(zone)
        val days = ChronoUnit.DAYS.between(dt.toLocalDate(), today)
        return when {
            days == 0L -> dt.format(hmFmt)
            days == 1L -> "昨天"
            days in 2..6 -> weekNames[dt.dayOfWeek.value - 1]
            else -> dt.format(dateFmt)
        }
    }

    /** 聊天页时间分隔条：今天 HH:mm / 昨天 HH:mm / M月d日 HH:mm / yyyy年M月d日 HH:mm */
    fun chatTime(ts: Long): String {
        val today = LocalDate.now(zone)
        val dt = Instant.ofEpochMilli(ts).atZone(zone)
        val days = ChronoUnit.DAYS.between(dt.toLocalDate(), today)
        val hm = dt.format(hmFmt)
        return when {
            days == 0L -> hm
            days == 1L -> "昨天 $hm"
            dt.year == today.year -> "${dt.monthValue}月${dt.dayOfMonth}日 $hm"
            else -> "${dt.year}年${dt.monthValue}月${dt.dayOfMonth}日 $hm"
        }
    }

    fun relative(ts: Long): String {
        if (ts <= 0L) return "从未"
        val diff = System.currentTimeMillis() - ts
        return when {
            diff < 15_000 -> "刚刚"
            diff < 60_000 -> "${diff / 1000} 秒前"
            diff < 3_600_000 -> "${diff / 60_000} 分钟前"
            else -> listTime(ts)
        }
    }

    fun fileSize(bytes: Long): String = when {
        bytes <= 0 -> ""
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> String.format(Locale.US, "%.1f MB", bytes / 1024.0 / 1024.0)
    }
}
