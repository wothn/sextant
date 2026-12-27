package com.sextant.app

import android.os.SystemClock
import android.view.ViewTreeObserver
import android.view.Window

// Keep the exact advertised value (e.g. 119.88) for Android versions before 14.
internal fun interactiveRate(rates: List<Float>): Float {
  val high = rates.filter { it.isFinite() && it > 61f }
  return high.filter { it >= 119f }.minOrNull() ?: high.maxOrNull() ?: 0f
}

/** Hint the window, including NSH's child views, without scheduling any extra frames. */
internal class InteractiveRefresh(private val window: Window) : ViewTreeObserver.OnDrawListener {
  private val root = window.decorView
  private var resumed = false
  private var target = 0f
  private var active = false
  private var lastDraw = 0L
  private val boost = Runnable { interact() }
  private val release = object : Runnable {
    override fun run() {
      val remaining = lastDraw + IDLE_MS - SystemClock.uptimeMillis()
      if (remaining > 0) root.postDelayed(this, remaining) else restore()
    }
  }

  fun start() {
    resumed = true
    updateDisplay()
  }

  fun updateDisplay() {
    if (!resumed) return
    // The first onResume can precede attaching the decor view.
    @Suppress("DEPRECATION")
    val display = root.display ?: window.windowManager.defaultDisplay
    val current = display.mode
    val rate = interactiveRate(display.supportedModes.filter {
      it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight
    }.map { it.refreshRate })
    if (rate == target) return
    clear()
    target = rate
    if (target > 0f) root.viewTreeObserver.addOnDrawListener(this)
  }

  override fun onDraw() {
    // Also catch predictive back and transitions initiated without a touch.
    // Never change window attributes from inside the draw traversal.
    val now = SystemClock.uptimeMillis()
    if (!active && lastDraw != 0L && now - lastDraw < 50L) root.post(boost)
    lastDraw = now
  }

  fun interact() {
    if (target == 0f) return
    lastDraw = SystemClock.uptimeMillis()
    if (active) return
    active = true
    window.attributes = window.attributes.apply { preferredRefreshRate = target }
    root.postDelayed(release, IDLE_MS)
  }

  private fun restore() {
    lastDraw = 0L
    if (!active) return
    active = false
    window.attributes = window.attributes.apply { preferredRefreshRate = 0f }
  }

  private fun clear() {
    root.viewTreeObserver.removeOnDrawListener(this)
    root.removeCallbacks(boost)
    root.removeCallbacks(release)
    restore()
    target = 0f
  }

  fun stop() {
    resumed = false
    clear()
  }

  private companion object {
    const val IDLE_MS = 500L
  }
}
