package com.sextant.app.data

import java.time.Instant
import java.util.TimeZone
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class LedgerDateRangesTest {
  private lateinit var originalZone: TimeZone

  @Before
  fun setUp() {
    originalZone = TimeZone.getDefault()
    TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"))
  }

  @After
  fun tearDown() {
    TimeZone.setDefault(originalZone)
  }

  @Test
  fun localMidnightSelectsTheLocalDateAndConfirmsTheSameInstant() {
    val transaction = Instant.parse("2026-12-06T16:00:00Z").toEpochMilli()

    val selected = localMillisToUtcPickerMillis(transaction)

    assertEquals(Instant.parse("2026-12-07T00:00:00Z").toEpochMilli(), selected)
    assertEquals(transaction, transaction.withUtcPickerDate(selected))
  }

  @Test
  fun selectingADateInANegativeOffsetKeepsTheLocalTime() {
    TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"))
    val transaction = Instant.parse("2026-07-03T03:45:12.345Z").toEpochMilli()
    val selected = Instant.parse("2026-12-07T00:00:00Z").toEpochMilli()

    assertEquals(
      Instant.parse("2026-12-08T04:45:12.345Z").toEpochMilli(),
      transaction.withUtcPickerDate(selected),
    )
  }
}
