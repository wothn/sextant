package com.sextant.app.ui.screens

import android.icu.text.BreakIterator
import java.util.Locale

/** Schedules display frames independently of trace persistence and Markdown parsing. */
internal class AgentTextReveal {
  private val graphemes = BreakIterator.getCharacterInstance(Locale.ROOT)
  private var offset = 0
  private var limit = 0
  private var previousLength = 0
  private var arrival = 0L
  private var frame = 0L
  private var arrivalRate = 24.0
  private var displayRate = arrivalRate
  private var credit = 0.0

  val hasPending get() = offset < limit

  fun update(text: String, displayed: Int, now: Long) {
    graphemes.setText(text)
    offset = displayed
    limit = text.length
    // A final high surrogate or joiner can be the first half of a split transport chunk.
    if (limit > 0 && text.last().isHighSurrogate()) limit--
    if (limit > displayed && text[limit - 1] == '\u200D') {
      limit = graphemes.preceding(limit).coerceAtLeast(displayed)
    }
    var pending = 0
    var newlyArrived = 0
    var boundary = graphemes.following(displayed)
    while (boundary != BreakIterator.DONE && boundary <= limit) {
      pending++
      if (boundary > previousLength) newlyArrived++
      boundary = graphemes.next()
    }
    val elapsed = (now - arrival) / 1e9
    if (arrival != 0L && elapsed > 0 && text.length > previousLength) {
      val sample = newlyArrived / elapsed
      arrivalRate = arrivalRate * 0.5 + sample.coerceAtMost(600.0) * 0.5
    }
    // Spread a burst across roughly a fifth of a second. During pauses, never bank idle time.
    displayRate = maxOf(20.0, arrivalRate, pending / 0.22)
    if (frame == 0L || displayed >= previousLength) {
      frame = now
      credit = 0.0
    }
    previousLength = text.length
    arrival = now
  }

  fun advance(now: Long): Int {
    credit += displayRate * (now - frame).coerceIn(0L, 50_000_000L) / 1e9
    frame = now
    while (credit >= 1.0 && hasPending) {
      offset = graphemes.following(offset).coerceAtMost(limit)
      credit -= 1.0
    }
    return offset
  }
}
