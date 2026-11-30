package com.sextant.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sextant.app.data.*
import com.sextant.app.ui.components.*
import com.sextant.app.ui.theme.SextantColors
import com.sextant.app.ui.theme.sextantEmphasized
import com.sextant.app.ui.util.*
import java.time.LocalDate
import java.time.YearMonth

internal enum class CalendarLevel(val label: String, val pageUnit: String, val summaryLabel: String) {
  Day("日", "月", "本月支出"),
  Week("周", "月", "本月支出"),
  Month("月", "年", "全年支出"),
  Year("年", "组", "本组支出");

  fun move(date: LocalDate, step: Long): LocalDate = when (this) {
    Day, Week -> date.plusMonths(step)
    Month -> date.plusYears(step)
    Year -> date.plusYears(12 * step)
  }
}

private val emptySummary = Summary(0, 0)

@Composable
internal fun LedgerCalendarPanel(
  calendar: LedgerCalendar,
  filter: LedgerFilter,
  level: CalendarLevel,
  date: LocalDate,
  today: LocalDate,
  metric: AnalysisMetric,
  onMetric: (AnalysisMetric) -> Unit,
  onNavigate: (LocalDate, CalendarLevel) -> Unit,
) {
  val month = YearMonth.from(date)
  val firstYear = Math.floorDiv(date.year, 12) * 12
  val summary = when (level) {
    CalendarLevel.Day, CalendarLevel.Week -> calendar.months[month]
    CalendarLevel.Month -> calendar.years[date.year]
    CalendarLevel.Year -> Summary(
      (firstYear until firstYear + 12).sumOf { calendar.years[it]?.incomeCents ?: 0 },
      (firstYear until firstYear + 12).sumOf { calendar.years[it]?.expenseCents ?: 0 },
    )
  } ?: emptySummary

  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(
        calendarPeriodLabel(date, level == CalendarLevel.Day || level == CalendarLevel.Week,
          firstYear.takeIf { level == CalendarLevel.Year }),
        Modifier.weight(1f).semantics { heading() },
        style = MaterialTheme.typography.titleLarge.sextantEmphasized(),
      )
      SextantIconButton(onClick = { onNavigate(level.move(date, -1), level) }) {
        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, "上一${level.pageUnit}")
      }
      SextantTextButton(
        onClick = { onNavigate(today, CalendarLevel.Day) },
        enabled = level != CalendarLevel.Day || date != today,
      ) { Text("今天") }
      SextantIconButton(onClick = { onNavigate(level.move(date, 1), level) }) {
        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, "下一${level.pageUnit}")
      }
    }
    if (!filter.isAllTime || filter.hasConditions) {
      Text("仅统计概览筛选内记录 · ${filter.rangeLabel()}", color = SextantColors.TextMuted,
        style = MaterialTheme.typography.bodySmall)
    }
    CalendarPeriodSummary(level.summaryLabel, summary)
    when (level) {
      CalendarLevel.Day -> CalendarMonthGrid(calendar, month, date, today, metric, onMetric) {
        onNavigate(it, CalendarLevel.Day)
      }
      CalendarLevel.Week -> CalendarWeeks(calendar, month) { onNavigate(it, CalendarLevel.Day) }
      CalendarLevel.Month, CalendarLevel.Year -> CalendarComparison(
        calendar, date, firstYear, level, metric, onMetric, onNavigate,
      )
    }
  }
}

@Composable
private fun CalendarPeriodSummary(label: String, summary: Summary) {
  SextantSurface(Modifier.fillMaxWidth(), color = SextantColors.SelectedContainer, shape = RoundedCornerShape(20.dp)) {
    Row(
      Modifier.padding(14.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Column(Modifier.weight(1.15f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = SextantColors.AccentStrong)
        Text(formatCurrency(summary.expenseCents), style = MaterialTheme.typography.headlineSmall.sextantEmphasized())
      }
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        CalendarAmountLine("收入", summary.incomeCents, SextantColors.Success)
        CalendarAmountLine("结余", summary.netCents, SextantColors.Text)
      }
    }
  }
}

@Composable
private fun CalendarAmountLine(label: String, amount: Long, color: Color) {
  Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.Top) {
    Text(label, style = MaterialTheme.typography.labelMedium, color = SextantColors.TextMuted)
    Text(
      formatCurrency(amount), Modifier.weight(1f), color = color, textAlign = TextAlign.End,
      style = MaterialTheme.typography.labelMedium.sextantEmphasized(),
    )
  }
}

@Composable
private fun CalendarMetricRow(
  metric: AnalysisMetric,
  onMetric: (AnalysisMetric) -> Unit,
  label: @Composable RowScope.() -> Unit,
) {
  Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    label()
    SextantSegmentedButtonGroup(
      AnalysisMetric.entries, metric, onMetric, ::analysisMetricLabel, Modifier.width(112.dp),
      selectedContainerColor = SextantColors.SelectedContainer,
      selectedContentColor = SextantColors.AccentStrong,
      containerColor = SextantColors.SurfaceContainerLow,
    )
  }
}

@Composable
private fun CalendarMonthGrid(
  calendar: LedgerCalendar,
  month: YearMonth,
  date: LocalDate,
  today: LocalDate,
  metric: AnalysisMetric,
  onMetric: (AnalysisMetric) -> Unit,
  onDay: (LocalDate) -> Unit,
) {
  val grid = remember(month) { calendarDays(month).chunked(7) }
  val opposite = if (metric == AnalysisMetric.Expense) AnalysisMetric.Income else AnalysisMetric.Expense
  val oppositeMark = if (opposite == AnalysisMetric.Income) CalendarMark.Income else CalendarMark.Expense
  val hasOther = remember(calendar, month) {
    grid.flatten().filterNotNull().any { day ->
      calendar.summaries[day] == emptySummary
    }
  }
  CalendarMetricRow(metric, onMetric) {
    FlowRow(
      Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      Text("金额（元）", style = MaterialTheme.typography.labelSmall, color = SextantColors.TextMuted)
      CalendarLegend(oppositeMark, "有${analysisMetricLabel(opposite)}")
      if (hasOther) CalendarLegend(CalendarMark.Other, "其他流水")
    }
  }
  Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
    Row(Modifier.fillMaxWidth()) {
      listOf("一", "二", "三", "四", "五", "六", "日").forEach { label ->
        Text(label, Modifier.weight(1f).padding(bottom = 4.dp), textAlign = TextAlign.Center,
          style = MaterialTheme.typography.labelMedium, color = SextantColors.TextMuted)
      }
    }
    SextantDivider(color = SextantColors.SurfaceContainerHighest)
    grid.forEach { week ->
      Row(Modifier.fillMaxWidth()) {
        week.forEach { day ->
          if (day == null) Spacer(Modifier.weight(1f))
          else {
            val summary = calendar.summaries[day]
            val mark = when {
              summary == null -> null
              opposite.amount(summary) != 0L -> oppositeMark
              summary == emptySummary -> CalendarMark.Other
              else -> null
            }
            CalendarDayCell(day, summary, metric, mark, day == date, day == today, Modifier.weight(1f)) {
              onDay(day)
            }
          }
        }
      }
    }
  }
}

private enum class CalendarMark(val shape: Shape) {
  Income(CircleShape), Expense(RoundedCornerShape(1.dp)), Other(CircleShape);

  @Composable
  fun color(): Color = when (this) {
    Income -> SextantColors.Success
    Expense -> SextantColors.AccentStrong
    Other -> SextantColors.TextMuted
  }
}

@Composable
private fun CalendarMarker(mark: CalendarMark, modifier: Modifier = Modifier, color: Color = mark.color()) {
  Box(modifier.size(5.dp).then(
    if (mark == CalendarMark.Other) Modifier.border(1.dp, color, mark.shape)
    else Modifier.background(color, mark.shape)
  ))
}

@Composable
private fun CalendarLegend(mark: CalendarMark, label: String) {
  Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
    CalendarMarker(mark)
    Text(label, style = MaterialTheme.typography.labelSmall, color = SextantColors.TextMuted)
  }
}

@Composable
private fun CalendarDayCell(
  date: LocalDate,
  summary: Summary?,
  metric: AnalysisMetric,
  mark: CalendarMark?,
  selected: Boolean,
  today: Boolean,
  modifier: Modifier,
  onClick: () -> Unit,
) {
  val color = if (selected) SextantColors.OnAccent else SextantColors.Text
  val dateColor = if (today && !selected) SextantColors.AccentStrong else color
  val shape = RoundedCornerShape(12.dp)
  val entryLabel = when (summary) {
    null -> "无流水"
    emptySummary -> "有流水，未计入收支"
    else -> "支出 ${formatCurrency(summary.expenseCents)}，收入 ${formatCurrency(summary.incomeCents)}"
  }
  Box(
    modifier.heightIn(min = 48.dp).clip(shape)
      .background(if (selected) SextantColors.Accent else Color.Transparent)
      .selectable(selected = selected, role = Role.Button, onClick = onClick)
      .semantics { contentDescription = "${if (today) "今天，" else ""}${calendarDayLabel(date)}，$entryLabel" },
  ) {
    Column(
      Modifier.fillMaxWidth().padding(top = 3.dp).clearAndSetSemantics {},
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      Box(
        Modifier.size(24.dp).then(if (today) Modifier.border(1.dp, dateColor, CircleShape) else Modifier),
        contentAlignment = Alignment.Center,
      ) {
        Text(date.dayOfMonth.toString(), color = dateColor, style = MaterialTheme.typography.labelLarge)
      }
      val amount = summary?.let(metric::amount) ?: 0
      if (amount != 0L) {
        Text(
          calendarAmount(amount), Modifier.fillMaxWidth().padding(horizontal = 1.dp),
          color = when {
            selected -> color
            metric == AnalysisMetric.Income -> SextantColors.Success
            else -> SextantColors.TextMuted
          },
          style = MaterialTheme.typography.labelSmall,
          textAlign = TextAlign.Center, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
          autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = 11.sp, stepSize = 0.5.sp),
        )
      }
    }
    if (mark != null) CalendarMarker(mark, Modifier.align(Alignment.TopEnd).padding(top = 7.dp, end = 3.dp),
      if (selected) color else mark.color())
  }
}

@Composable
internal fun CalendarDaySummary(date: LocalDate, count: Int, summary: Summary?, modifier: Modifier = Modifier) {
  SextantSurface(modifier.fillMaxWidth()) {
    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(calendarDayLabel(date), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        Text("$count 笔", style = MaterialTheme.typography.labelMedium, color = SextantColors.TextMuted)
      }
      if (summary == null) {
        Text("当天没有流水", style = MaterialTheme.typography.bodySmall, color = SextantColors.TextMuted)
      } else {
        CalendarIncomeExpense(summary)
      }
    }
  }
}

@Composable
private fun CalendarIncomeExpense(summary: Summary?, modifier: Modifier = Modifier) {
  FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Text("支出 ${summary?.let { formatCurrency(it.expenseCents) } ?: "—"}", style = MaterialTheme.typography.bodySmall)
    Text("收入 ${summary?.let { formatCurrency(it.incomeCents) } ?: "—"}",
      style = MaterialTheme.typography.bodySmall, color = SextantColors.Success)
  }
}

@Composable
private fun CalendarWeeks(calendar: LedgerCalendar, month: YearMonth, onDay: (LocalDate) -> Unit) {
  val weeks = remember(calendar, month) { calendar.weeks(month) }
  val maxExpense = weeks.maxOf { it.summary.expenseCents }
  var expandedDay by rememberSaveable(month.year, month.monthValue) { mutableStateOf<Int?>(null) }
  Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
    Text("各周收支", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
    Text("周一为起点 · 仅统计当月", style = MaterialTheme.typography.labelSmall, color = SextantColors.TextMuted)
  }
  weeks.forEach { week ->
    val start = week.dates.first()
    val expanded = expandedDay == start.dayOfMonth
    SextantSurface(Modifier.fillMaxWidth(), color = if (expanded) SextantColors.SelectedContainer else SextantColors.SurfaceContainerLow) {
      Column {
        Column(
          Modifier.fillMaxWidth()
            .clickable(role = Role.Button, onClickLabel = if (expanded) "收起周明细" else "展开周明细") {
              expandedDay = if (expanded) null else start.dayOfMonth
            }
            .padding(horizontal = 12.dp, vertical = 8.dp),
          verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(calendarWeekLabel(start, week.dates.last()), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            Text(if (week.entryCount == 0) "无流水" else "${week.entryCount} 笔",
              style = MaterialTheme.typography.labelSmall, color = SextantColors.TextMuted)
            Icon(if (expanded) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
              contentDescription = null, modifier = Modifier.size(18.dp), tint = SextantColors.TextMuted)
          }
          CalendarIncomeExpense(week.summary.takeIf { week.entryCount != 0 })
          CalendarAmountBar(week.summary.expenseCents, maxExpense, SextantColors.Accent, Modifier.fillMaxWidth(), compact = true)
        }
        if (expanded) {
          if (week.entryCount == 0) {
            Text("本周在当月范围内没有流水", Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
              style = MaterialTheme.typography.bodySmall, color = SextantColors.TextMuted)
          }
          week.dates.forEach { date ->
            val summary = calendar.summaries[date]
            if (summary != null) {
              SextantDivider(Modifier.padding(horizontal = 12.dp), color = SextantColors.SurfaceContainerHighest)
              Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                  .clickable(role = Role.Button, onClickLabel = "查看当天流水") { onDay(date) }
                  .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                Text(calendarDayLabel(date), style = MaterialTheme.typography.labelMedium)
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                  if (summary == emptySummary) {
                    Text("${calendar.days.getValue(date).size} 笔流水", style = MaterialTheme.typography.bodySmall)
                  } else {
                    CalendarIncomeExpense(summary)
                  }
                }
                Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, modifier = Modifier.size(16.dp))
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun CalendarComparison(
  calendar: LedgerCalendar,
  selectedDate: LocalDate,
  firstYear: Int,
  level: CalendarLevel,
  metric: AnalysisMetric,
  onMetric: (AnalysisMetric) -> Unit,
  onNavigate: (LocalDate, CalendarLevel) -> Unit,
) {
  val byMonth = level == CalendarLevel.Month
  val periods = if (byMonth) (1..12).map { LocalDate.of(selectedDate.year, it, 1) }
    else (firstYear until firstYear + 12).map { LocalDate.of(it, 1, 1) }
  val summaries = periods.map { if (byMonth) calendar.months[YearMonth.from(it)] else calendar.years[it.year] }
  val maxAmount = summaries.maxOf { it?.let(metric::amount) ?: 0 }
  val barColor = if (metric == AnalysisMetric.Expense) SextantColors.Accent else SextantColors.Success
  CalendarMetricRow(metric, onMetric) {
    Text("${if (byMonth) "各月" else "各年"}${analysisMetricLabel(metric)}", Modifier.weight(1f).semantics { heading() },
      style = MaterialTheme.typography.titleMedium)
  }
  Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
    periods.zip(summaries).forEach { (period, summary) ->
      val amount = summary?.let(metric::amount)
      val selected = if (byMonth) period.month == selectedDate.month else period.year == selectedDate.year
      val target = if (byMonth) CalendarLevel.Day else CalendarLevel.Month
      val shape = RoundedCornerShape(10.dp)
      Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(shape)
          .background(if (selected) SextantColors.SelectedContainer else Color.Transparent)
          .clickable(role = Role.Button, onClickLabel = if (byMonth) "查看该月日历" else "查看该年各月") {
            onNavigate(period, target)
          }
          .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text(
          if (byMonth) "${period.monthValue}月" else "${period.year}年",
          Modifier.weight(0.55f), style = MaterialTheme.typography.labelLarge,
        )
        CalendarAmountBar(amount ?: 0, maxAmount, barColor, Modifier.weight(1f))
        Text(amount?.let(::formatCurrency) ?: "—", textAlign = TextAlign.End,
          style = MaterialTheme.typography.labelMedium.sextantEmphasized(), modifier = Modifier.weight(1f))
      }
    }
  }
}

@Composable
private fun CalendarAmountBar(amount: Long, max: Long, color: Color, modifier: Modifier, compact: Boolean = false) {
  val ratio = if (max > 0) (amount.toDouble() / max).toFloat().coerceIn(0f, 1f) else 0f
  Box(modifier.height(if (compact) 3.dp else 6.dp).clip(CircleShape).background(SextantColors.SurfaceContainerHighest)) {
    Box(Modifier.fillMaxWidth(ratio).fillMaxHeight().background(color, CircleShape))
  }
}
