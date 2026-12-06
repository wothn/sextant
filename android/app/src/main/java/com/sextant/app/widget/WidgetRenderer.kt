package com.sextant.app.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import com.sextant.app.R
import com.sextant.app.data.ThemePreference
import com.sextant.app.data.WidgetSnapshot
import com.sextant.app.data.toLocalDate
import com.sextant.app.data.toStartOfDayMillis
import com.sextant.app.ui.theme.SextantWidgetPalette
import com.sextant.app.ui.theme.sextantWidgetPalette
import com.sextant.app.ui.util.*
import kotlin.math.abs

internal object WidgetRenderer {
  fun update(context: Context, kind: WidgetKind, id: Int, snapshot: WidgetSnapshot) {
    val manager = AppWidgetManager.getInstance(context)
    manager.updateAppWidget(id, render(context, kind, id, snapshot))
    WidgetPreferences(context).markUpdated(id, snapshot.updatedAt)
  }

  internal fun render(context: Context, kind: WidgetKind, id: Int, data: WidgetSnapshot): RemoteViews {
    val options = WidgetPreferences(context).get(id)
    val colors = palette(context, options, data.theme)
    val manager = AppWidgetManager.getInstance(context)
    val bounds = manager.getAppWidgetOptions(id)
    val width = bounds.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 300).coerceAtLeast(120)
    val availableHeight = bounds.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 240)
    val height = availableHeight.coerceAtLeast(80)
    val fontScale = context.resources.configuration.fontScale.coerceAtLeast(1f)
    val money: (Long) -> String = { if (options.hideAmounts) "••••" else formatCurrency(it) }
    val date = data.updatedAt.toLocalDate()
    val views = shell(context, kind, colors)
    val openApp = WidgetNavigation.pending(context, "home")
    fun compactLayout() {
      val density = context.resources.displayMetrics.density
      val horizontalPadding = (16 * density).toInt()
      val verticalPadding = ((if (availableHeight < 64) 4 else 10) * density).toInt()
      views.setViewVisibility(R.id.widget_header, View.GONE)
      views.setViewPadding(R.id.widget_container, horizontalPadding, verticalPadding, horizontalPadding, verticalPadding)
    }
    fun text(value: String, size: Float = 13f, color: Int = colors.muted) {
      views.addView(R.id.widget_body, RemoteViews(context.packageName, R.layout.widget_text).apply {
        setTextViewText(R.id.widget_text, value)
        setTextViewTextSize(R.id.widget_text, TypedValue.COMPLEX_UNIT_SP, size)
        setTextColor(R.id.widget_text, color)
        setOnClickPendingIntent(R.id.widget_text, openApp)
      })
    }
    fun stackedAmount(amount: String): Boolean =
      width - 40 - amount.length * 9 * fontScale < 90 * fontScale

    fun row(title: String, subtitle: String, amount: String, divider: Boolean) {
      val row = RemoteViews(context.packageName, R.layout.widget_row).apply {
        setTextViewText(R.id.widget_row_title, title)
        setTextViewText(R.id.widget_row_subtitle, subtitle)
        setTextViewText(R.id.widget_row_amount, amount)
        setTextColor(R.id.widget_row_title, colors.text)
        setTextColor(R.id.widget_row_subtitle, colors.muted)
        setTextColor(R.id.widget_row_amount, colors.text)
        setInt(R.id.widget_row_divider, "setColorFilter", colors.track)
        setViewVisibility(R.id.widget_row_divider, if (divider) View.VISIBLE else View.GONE)
        if (stackedAmount(amount)) {
          setViewVisibility(R.id.widget_row_amount, View.GONE)
          setViewVisibility(R.id.widget_row_stacked_amount, View.VISIBLE)
          setTextViewText(R.id.widget_row_stacked_amount, amount)
          setTextColor(R.id.widget_row_stacked_amount, colors.text)
        }
        setContentDescription(R.id.widget_row, "$title，$subtitle，$amount")
        setOnClickPendingIntent(R.id.widget_row, openApp)
      }
      views.addView(R.id.widget_body, row)
    }
    fun rows(items: List<Triple<String, String, String>>, footerSpace: Int = 0): Int {
      var space = height - 62 - footerSpace * fontScale
      var count = 0
      for ((_, _, amount) in items) {
        val rowHeight = (if (stackedAmount(amount)) 72 else 52) * fontScale
        if (count > 0 && space < rowHeight) break
        space -= rowHeight
        count++
      }
      items.take(count).forEachIndexed { index, (title, subtitle, amount) ->
        row(title, subtitle, amount, divider = index < count - 1)
      }
      return count
    }
    when (kind) {
      WidgetKind.Today -> {
        text(money(data.todaySummary.expenseCents), 28f, colors.text)
        if (height >= 125 * fontScale) {
          text(when {
            options.hideAmounts -> "已隐藏金额"
            data.todayCount == 0 -> "今天还没有消费记录"
            else -> "今天 · ${data.todayCount} 笔"
          }, 12f)
        }
      }
      WidgetKind.Weekly -> {
        val trend = data.weeklyTrend
        val amount = money(trend.sumOf { it.amountCents })
        val showChart = !options.hideAmounts && width >= maxOf(260f, amount.length * 12 * fontScale * 2 + 44)
        compactLayout()
        views.addView(R.id.widget_body, RemoteViews(context.packageName, R.layout.widget_weekly_content).apply {
          setTextViewText(R.id.widget_weekly_amount, amount)
          setTextColor(R.id.widget_weekly_title, colors.muted)
          setTextColor(R.id.widget_weekly_amount, colors.text)
          setViewVisibility(R.id.widget_weekly_chart, if (showChart) View.VISIBLE else View.GONE)
          if (showChart) {
            setImageViewBitmap(R.id.widget_weekly_chart, weeklyBars(trend.map { it.amountCents }, colors))
            val weekdays = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
            setContentDescription(R.id.widget_weekly_chart, trend.zip(weekdays).joinToString("，") { (point, day) ->
              if (point.date > date) "${day}未到" else "$day ${formatCurrency(point.amountCents)}"
            })
          } else {
            setImageViewResource(R.id.widget_weekly_chart, 0)
            setContentDescription(R.id.widget_weekly_chart, null)
          }
          setOnClickPendingIntent(R.id.widget_weekly_content, openApp)
        })
      }
      WidgetKind.Budget -> {
        val limit = data.monthlyBudgetCents ?: 0L
        val spent = data.monthSummary.expenseCents
        val configured = limit > 0
        val over = configured && spent > limit
        val title = when {
          !configured -> kind.title
          over -> "本月预算超出"
          else -> "本月预算剩余"
        }
        val amount = if (configured) money(abs(limit - spent)) else "尚未设置"
        val color = if (over && !options.hideAmounts) colors.danger else colors.text
        val ratio = if (configured) spent.toDouble() / limit else 0.0
        val showProgress = configured && !options.hideAmounts
        val used = "已用 ${percentageLabel(ratio * 100)}"
        val detail = when {
          !configured -> "在应用中设置本月额度"
          over -> used
          else -> "$used · 共 ${money(limit)}"
        }
        if (width >= 260 * fontScale || height < 125 * fontScale) {
          val showDetails = (!configured || showProgress) && width >= maxOf(260f, amount.length * 12 * fontScale * 2 + 44)
          compactLayout()
          views.addView(R.id.widget_body, RemoteViews(context.packageName, R.layout.widget_budget_compact).apply {
            setTextViewText(R.id.widget_budget_title, title)
            setTextViewText(R.id.widget_budget_amount, amount)
            setTextColor(R.id.widget_budget_title, colors.muted)
            setTextColor(R.id.widget_budget_amount, color)
            setViewVisibility(R.id.widget_budget_details, if (showDetails) View.VISIBLE else View.GONE)
            if (showDetails) {
              setTextViewText(R.id.widget_budget_detail, detail)
              setTextColor(R.id.widget_budget_detail, colors.muted)
              setViewVisibility(R.id.widget_budget_progress, if (showProgress) View.VISIBLE else View.GONE)
              if (showProgress) setImageViewBitmap(R.id.widget_budget_progress, progress(ratio, colors, over))
            }
            setOnClickPendingIntent(R.id.widget_budget_compact, openApp)
          })
        } else {
          views.setTextViewText(R.id.widget_title, title)
          text(amount, if (configured) 28f else 20f, color)
          if (!configured) text(detail)
          if (showProgress && height >= 138 * fontScale) {
            views.addView(R.id.widget_body, RemoteViews(context.packageName, R.layout.widget_progress).apply {
              setImageViewBitmap(R.id.widget_progress, progress(ratio, colors, over))
              setContentDescription(R.id.widget_progress, used)
            })
            text(detail, 12f)
          }
        }
      }
      WidgetKind.Month -> {
        views.setTextViewText(R.id.widget_title, "${date.monthValue} 月收支")
        val expense = money(data.monthSummary.expenseCents)
        val income = money(data.monthSummary.incomeCents)
        if (width >= 280 * fontScale && maxOf(expense.length, income.length) <= 12) {
          views.addView(R.id.widget_body, RemoteViews(context.packageName, R.layout.widget_month_metrics).apply {
            setTextViewText(R.id.widget_expense_amount, expense)
            setTextViewText(R.id.widget_income_amount, income)
            for (label in listOf(R.id.widget_expense_label, R.id.widget_income_label)) setTextColor(label, colors.muted)
            for (amount in listOf(R.id.widget_expense_amount, R.id.widget_income_amount)) setTextColor(amount, colors.text)
            setOnClickPendingIntent(R.id.widget_month_expense, openApp)
            setOnClickPendingIntent(R.id.widget_month_income, openApp)
          })
        } else {
          val size = if (height < 125 * fontScale) 14f else 18f
          text("支出 $expense", size, colors.text)
          text("收入 $income", size, colors.text)
        }
        if (height >= 144 * fontScale) {
          val net = money(data.monthSummary.netCents)
          views.addView(R.id.widget_body, RemoteViews(context.packageName, R.layout.widget_month_balance).apply {
            setTextViewText(R.id.widget_balance_amount, net)
            setTextColor(R.id.widget_balance_label, colors.muted)
            setTextColor(R.id.widget_balance_amount, colors.accent)
            setInt(R.id.widget_balance_divider, "setColorFilter", colors.track)
            setOnClickPendingIntent(R.id.widget_balance, openApp)
          })
        }
      }
      WidgetKind.Upcoming -> {
        if (width >= 210 * fontScale) {
          views.setTextViewText(R.id.widget_header_detail, "未来 7 天")
          views.setViewVisibility(R.id.widget_header_detail, View.VISIBLE)
        } else {
          views.setTextViewText(R.id.widget_title, "近期扣费 · 未来 7 天")
        }
        val items = data.upcoming.take(2).map { charge ->
          Triple(charge.expense.name, futureDayLabel(charge.date.toStartOfDayMillis(), date), money(charge.expense.amountCents))
        }
        if (items.isEmpty()) {
          text("未来 7 天没有预计扣费", 16f, colors.text)
        } else {
          val more = data.upcoming.size - rows(items, footerSpace = 28)
          text(if (more > 0) "预计扣费 · 还有 ${more} 笔" else "预计扣费，以实际账单为准", 11f)
        }
      }
      WidgetKind.Recent -> {
        val items = data.recent.take(3).map { item ->
          Triple(item.categoryName, dayGroupLabel(item.transaction.transactionDate, date),
            if (options.hideAmounts) "••••" else "−${formatCurrency(item.transaction.amountCents)}")
        }
        if (items.isEmpty()) text("还没有消费记录", 18f, colors.text) else rows(items)
      }
    }
    return views
  }

  internal fun shell(context: Context, kind: WidgetKind, colors: SextantWidgetPalette): RemoteViews =
    RemoteViews(context.packageName, R.layout.widget_shell).apply {
      setInt(R.id.widget_background, "setColorFilter", colors.surface)
      setImageViewResource(R.id.widget_icon, kind.icon)
      setInt(R.id.widget_icon, "setColorFilter", colors.accent)
      setInt(R.id.widget_icon_background, "setColorFilter", colors.accentSoft)
      setTextViewText(R.id.widget_title, kind.title)
      setTextColor(R.id.widget_title, colors.text)
      setTextColor(R.id.widget_header_detail, colors.muted)
      setViewVisibility(R.id.widget_header_detail, View.GONE)
      setTextColor(R.id.widget_status, colors.muted)
      setViewVisibility(R.id.widget_status, View.GONE)
      removeAllViews(R.id.widget_body)
      val openApp = WidgetNavigation.pending(context, "home")
      for (target in listOf(R.id.widget_root, R.id.widget_header, R.id.widget_body, R.id.widget_status)) {
        setOnClickPendingIntent(target, openApp)
      }
    }

  fun showError(context: Context, kind: WidgetKind, id: Int) {
    val prefs = WidgetPreferences(context)
    val updated = prefs.updated(id)
    val manager = AppWidgetManager.getInstance(context)
    if (updated > 0) {
      manager.partiallyUpdateAppWidget(id, RemoteViews(context.packageName, R.layout.widget_shell).apply {
        setViewVisibility(R.id.widget_status, View.VISIBLE)
        setTextViewText(R.id.widget_status, "更新失败，请打开应用")
        setContentDescription(R.id.widget_status, "更新失败，当前显示上次成功读取的数据，点击打开应用")
      })
    } else {
      val views = shell(context, kind, palette(context, prefs.get(id), ThemePreference.System))
      views.setViewVisibility(R.id.widget_status, View.VISIBLE)
      views.setTextViewText(R.id.widget_status, "读取失败，请打开应用")
      manager.updateAppWidget(id, views)
    }
  }

  private fun palette(context: Context, options: WidgetOptions, theme: ThemePreference): SextantWidgetPalette {
    val dark = when (options.appearance) {
      WidgetAppearance.Dark -> true
      WidgetAppearance.Light -> false
      WidgetAppearance.App -> when (theme) {
        ThemePreference.Dark -> true
        ThemePreference.Light -> false
        ThemePreference.System, ThemePreference.Dynamic ->
          context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
      }
    }
    return sextantWidgetPalette(dark)
  }

  private fun weeklyBars(amounts: List<Long>, colors: SextantWidgetPalette): Bitmap {
    val bitmap = Bitmap.createBitmap(438, 156, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    canvas.scale(3f, 3f)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val peak = (amounts.maxOrNull() ?: 0L).coerceAtLeast(1L).toDouble()
    amounts.forEachIndexed { index, amount ->
      val left = 3.5f + index * 21
      val height = if (amount > 0) (amount / peak * 48).toFloat().coerceAtLeast(3f) else 2f
      paint.color = if (amount > 0) colors.accent else colors.track
      canvas.drawRoundRect(left, 50f - height, left + 11f, 50f, 4f, 4f, paint)
    }
    return bitmap
  }

  private fun progress(ratio: Double, colors: SextantWidgetPalette, over: Boolean): Bitmap {
    val bitmap = Bitmap.createBitmap(300, 8, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.color = colors.track
    canvas.drawRoundRect(0f, 0f, 300f, 8f, 4f, 4f, paint)
    paint.color = if (over) colors.danger else colors.accent
    canvas.drawRoundRect(0f, 0f, (300 * ratio.coerceIn(0.0, 1.0)).toFloat(), 8f, 4f, 4f, paint)
    return bitmap
  }
}
