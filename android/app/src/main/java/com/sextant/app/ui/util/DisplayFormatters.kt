package com.sextant.app.ui.util

import com.sextant.app.data.RecurringCycle
import com.sextant.app.data.TransactionType
import com.sextant.app.data.toLocalDate
import java.text.NumberFormat
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Locale

val TransactionType.label: String
  get() = when (this) {
    TransactionType.Expense -> "支出"
    TransactionType.Income -> "收入"
    TransactionType.Transfer -> "转账"
  }

val categoryColorOptions = listOf(
  0xFFFF7043L to "橙",
  0xFF42A5F5L to "蓝",
  0xFFF97316L to "橘",
  0xFF66BB6AL to "绿",
  0xFF26A69AL to "青",
  0xFFD97706L to "金",
  0xFFAB47BCL to "紫",
  0xFF5C6BC0L to "靛蓝",
  0xFFEC407AL to "粉",
  0xFF0F9F9AL to "蓝绿",
  0xFFEF5350L to "红",
)

fun percentageLabel(percent: Double): String = NumberFormat.getNumberInstance(Locale.CHINA).apply {
  maximumFractionDigits = 1
}.format(percent) + "%"

fun formatCurrency(valueCents: Long): String {
  return NumberFormat.getCurrencyInstance(Locale.CHINA).format(valueCents / 100.0)
}

fun formatAmountPlain(valueCents: Long): String {
  return java.math.BigDecimal.valueOf(valueCents, 2).toPlainString()
}

private val weekdayLabels = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

/**
 * 明细日期头。最近三天说「今天 / 昨天 / 前天」，其余用「2月14日 周六」；
 * 只有跨年时才补年份——每个月视图里把「2026年」重复三十遍没有信息量，
 * 而月份和星期仍然保留，方便回想「那天是周末吗」。
 *
 * [today] 显式传入是为了可测；默认取当前日期。
 */
fun dayGroupLabel(dayStartMillis: Long, today: LocalDate = LocalDate.now()): String {
  val date = dayStartMillis.toLocalDate()
  return when (ChronoUnit.DAYS.between(date, today)) {
    0L -> "今天"
    1L -> "昨天"
    2L -> "前天"
    else -> buildString {
      if (date.year != today.year) append(date.year).append('年')
      append(date.monthValue).append('月').append(date.dayOfMonth).append('日')
      append(' ').append(weekdayLabels[date.dayOfWeek.value - 1])
    }
  }
}

/** 未来某天：今天 / 明天 / 后天 / 3月5日 周四。规则与 [dayGroupLabel] 对称，只是朝向未来。 */
fun futureDayLabel(dayStartMillis: Long, today: LocalDate = LocalDate.now()): String {
  val date = dayStartMillis.toLocalDate()
  return when (ChronoUnit.DAYS.between(today, date)) {
    0L -> "今天"
    1L -> "明天"
    2L -> "后天"
    else -> buildString {
      if (date.year != today.year) append(date.year).append('年')
      append(date.monthValue).append('月').append(date.dayOfMonth).append('日')
      append(' ').append(weekdayLabels[date.dayOfWeek.value - 1])
    }
  }
}

/** 周期支出的展示文案。自定义周期把天数带出来，否则「自定义」三个字读不出节奏。 */
fun RecurringCycle.label(customDays: Int?): String = when (this) {
  RecurringCycle.Weekly -> "每周"
  RecurringCycle.Monthly -> "每月"
  RecurringCycle.Quarterly -> "每季度"
  RecurringCycle.Semiannual -> "每半年"
  RecurringCycle.Yearly -> "每年"
  RecurringCycle.CustomDays -> "每 ${customDays?.takeIf { it > 0 } ?: 30} 天"
}
