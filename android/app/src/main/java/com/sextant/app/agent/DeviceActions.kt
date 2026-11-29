package com.sextant.app.agent

import android.Manifest
import android.content.ContentProviderOperation
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Reminders
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable

@Serializable
internal data class CalendarArgs(val title: String, val start: String, val minutes: Int = 30, val weekly: Boolean = false)

@Serializable
internal data class AlarmArgs(val label: String, val hour: Int, val minute: Int, val weekdays: List<Int> = emptyList())

internal object CalendarAccess {
  val permissions = arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
  val request = MutableStateFlow<CompletableDeferred<Boolean>?>(null)

  suspend fun requireAccess(context: Context) {
    if (permissions.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) return
    val pending = CompletableDeferred<Boolean>()
    check(request.compareAndSet(null, pending)) { "已有日历授权请求" }
    try {
      check(withTimeoutOrNull(60_000) { pending.await() } == true) { "需要在聊天页面授予日历权限" }
    } finally {
      request.compareAndSet(pending, null)
    }
  }
}

internal suspend fun createCalendarEvent(context: Context, args: CalendarArgs): String {
  val zone = ZoneId.systemDefault()
  val start = LocalDateTime.parse(args.start).atZone(zone)
  require(args.title.isNotBlank() && args.minutes in 1..1440 && start.toInstant().toEpochMilli() > System.currentTimeMillis()) { "请提供未来的开始时间、有效标题和时长" }
  CalendarAccess.requireAccess(context)
  return withContext(Dispatchers.IO) {
    val resolver = context.contentResolver
    val calendarId = resolver.query(Calendars.CONTENT_URI, arrayOf(Calendars._ID),
      "${Calendars.VISIBLE}=1 AND ${Calendars.CALENDAR_ACCESS_LEVEL}>=?",
      arrayOf(Calendars.CAL_ACCESS_CONTRIBUTOR.toString()), "${Calendars.IS_PRIMARY} DESC, ${Calendars._ID} ASC")
      ?.use { if (it.moveToFirst()) it.getLong(0) else null } ?: error("没有可写入的可见日历")
    val values = ContentValues().apply {
      put(Events.CALENDAR_ID, calendarId)
      put(Events.TITLE, args.title)
      put(Events.EVENT_TIMEZONE, zone.id)
      put(Events.DTSTART, start.toInstant().toEpochMilli())
      if (args.weekly) {
        put(Events.RRULE, "FREQ=WEEKLY")
        put(Events.DURATION, "PT${args.minutes}M")
      } else put(Events.DTEND, start.plusMinutes(args.minutes.toLong()).toInstant().toEpochMilli())
      put(Events.HAS_ALARM, 1)
    }
    resolver.applyBatch(CalendarContract.AUTHORITY, arrayListOf(
      ContentProviderOperation.newInsert(Events.CONTENT_URI).withValues(values).build(),
      ContentProviderOperation.newInsert(Reminders.CONTENT_URI).withValueBackReference(Reminders.EVENT_ID, 0)
        .withValue(Reminders.MINUTES, 0).withValue(Reminders.METHOD, Reminders.METHOD_ALERT).build()
    ))
    "已添加日程 · ${args.title}\n${start.toLocalDate()} ${start.toLocalTime()} · ${args.minutes} 分钟 · " +
      (if (args.weekly) "每周重复" else "仅一次") + " · 开始时提醒"
  }
}

internal fun setClockAlarm(context: Context, args: AlarmArgs): String {
  require(args.label.isNotBlank() && args.weekdays.all { it in 1..7 }) { "请提供闹钟名称和有效星期" }
  val time = LocalTime.of(args.hour, args.minute)
  val days = args.weekdays.distinct().sorted()
  val intent = Intent(AlarmClock.ACTION_SET_ALARM).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    .putExtra(AlarmClock.EXTRA_MESSAGE, args.label).putExtra(AlarmClock.EXTRA_HOUR, args.hour)
    .putExtra(AlarmClock.EXTRA_MINUTES, args.minute).putExtra(AlarmClock.EXTRA_SKIP_UI, true)
  if (days.isNotEmpty()) intent.putIntegerArrayListExtra(AlarmClock.EXTRA_DAYS, ArrayList(days.map { it % 7 + 1 }))
  context.startActivity(intent)
  val repeat = if (days.isEmpty()) "仅一次" else days.joinToString("、") { "周" + "一二三四五六日"[it - 1] }
  return "已向时钟发送闹钟请求 · ${args.label}\n$time · $repeat"
}
