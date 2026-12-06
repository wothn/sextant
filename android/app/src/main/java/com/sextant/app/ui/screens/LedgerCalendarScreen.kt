package com.sextant.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.sextant.app.data.*
import com.sextant.app.ui.components.*
import com.sextant.app.R
import com.sextant.app.ui.components.SymbolIcon
import com.sextant.app.ui.theme.SextantColors
import java.time.LocalDate
import java.time.YearMonth

/** A separate destination keeps the overview focused on the ledger. */
@Composable
fun LedgerCalendarScreen(
  state: AppState,
  filter: LedgerFilter,
  onBack: () -> Unit,
  onTransactionClick: (TransactionListItem) -> Unit,
  calendarIconModifier: Modifier = Modifier,
) {
  var level by rememberSaveable { mutableStateOf(CalendarLevel.Day) }
  var selectedDay by rememberSaveable(filter.rangeStart, filter.rangeEnd) {
    mutableStateOf((if (filter.isAllTime) LocalDate.now() else filter.anchorMonthStart.toLocalDate()).toEpochDay())
  }
  var metric by rememberSaveable { mutableStateOf(AnalysisMetric.Expense) }
  val today = LocalDate.now()
  val date = LocalDate.ofEpochDay(selectedDay)
  val calendar = remember(state.transactions) { LedgerCalendar(state.transactions) }
  val categories = remember(state.categories) { state.categories.associateBy { it.id } }
  val listState = rememberLazyListState()
  val entries = if (level == CalendarLevel.Day) calendar.days[date].orEmpty() else emptyList()
  // A new view or drill-down starts at the period header, even after scrolling a long list.
  LaunchedEffect(level, YearMonth.from(date)) { listState.scrollToItem(0) }

  Column(Modifier.fillMaxSize()) {
    Row(
      Modifier.fillMaxWidth().padding(start = 8.dp, end = 16.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      SextantIconButton(onClick = onBack) {
        SymbolIcon(R.drawable.symbol_arrow_back, contentDescription = "返回概览")
      }
      SymbolIcon(
        R.drawable.symbol_calendar_month,
        contentDescription = null,
        modifier = calendarIconModifier.size(24.dp),
        tint = SextantColors.AccentStrong,
      )
      Spacer(Modifier.width(8.dp))
      Text("收支日历", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, color = SextantColors.Text)
    }
    SextantSegmentedButtonGroup(
      CalendarLevel.entries, level, { level = it }, { it.label },
      Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    )
    LazyColumn(
      state = listState,
      modifier = Modifier.fillMaxSize(),
      contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
    ) {
      item {
        LedgerCalendarPanel(
          calendar, filter, level, date, today, metric,
          onMetric = { metric = it },
          onNavigate = { target, targetLevel ->
            selectedDay = target.toEpochDay()
            level = targetLevel
          },
        )
      }
      if (level == CalendarLevel.Day) {
        item {
          CalendarDaySummary(date, entries.size, calendar.summaries[date], Modifier.padding(top = 8.dp))
        }
      }
      items(entries, key = { it.transaction.id }) { item ->
        val category = categories[item.transaction.categoryId]
        LedgerTransactionRow(
          item = item,
          categoryName = category?.name ?: item.categoryName,
          parentName = categories[category?.parentCategoryId]?.name,
          onClick = onTransactionClick,
        )
      }
    }
  }
}
