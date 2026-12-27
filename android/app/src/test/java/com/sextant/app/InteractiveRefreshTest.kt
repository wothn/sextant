package com.sextant.app

import android.app.Activity
import android.app.Application
import android.os.Looper
import android.view.Display
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDisplayManager
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class InteractiveRefreshTest {
  @Test fun picksAnAdvertisedRateNear120() {
    assertEquals(0f, interactiveRate(listOf(60.000004f)), 0f)
    assertEquals(90f, interactiveRate(listOf(90f, 60f)), 0f)
    assertEquals(119.88f, interactiveRate(listOf(144f, 119.88f, 90f)), 0f)
    assertEquals(144f, interactiveRate(listOf(60f, 144f)), 0f)
  }

  private fun windowWithRates(vararg rates: Float): android.view.Window {
    val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
    val window = activity.window
    val display = window.decorView.display
    val current = display.mode
    fun mode(id: Int, width: Int, hz: Float): Display.Mode = ReflectionHelpers.callConstructor(
      Display.Mode::class.java,
      ClassParameter.from(Int::class.javaPrimitiveType, id),
      ClassParameter.from(Int::class.javaPrimitiveType, width),
      ClassParameter.from(Int::class.javaPrimitiveType, current.physicalHeight),
      ClassParameter.from(Float::class.javaPrimitiveType, hz),
    )
    val sameSize = rates.mapIndexed { index, hz -> mode(22 + index, current.physicalWidth, hz) }
    ShadowDisplayManager.setSupportedModes(display.displayId, current,
      mode(21, current.physicalWidth / 2, 120f), *sameSize.toTypedArray())
    return window
  }

  @Test fun inputAndFlingShareOneRequestUntilIdleOrPaused() {
    val window = windowWithRates(90f)
    val refresh = InteractiveRefresh(window)
    val main = shadowOf(Looper.getMainLooper())
    refresh.start()
    refresh.interact()
    assertEquals(90f, window.attributes.preferredRefreshRate, 0f)
    main.idleFor(400, TimeUnit.MILLISECONDS)
    refresh.onDraw()
    main.idleFor(200, TimeUnit.MILLISECONDS)
    assertEquals(90f, window.attributes.preferredRefreshRate, 0f)
    main.idleFor(500, TimeUnit.MILLISECONDS)
    assertEquals(0f, window.attributes.preferredRefreshRate, 0f)
    refresh.interact()
    refresh.stop()
    refresh.interact()
    assertEquals(0f, window.attributes.preferredRefreshRate, 0f)
  }

  @Test fun consecutiveDrawsWithoutInputRequest120AndPauseCancelsPendingWork() {
    val window = windowWithRates(90f, 120f, 144f)
    val refresh = InteractiveRefresh(window)
    val main = shadowOf(Looper.getMainLooper())
    main.idleFor(1, TimeUnit.SECONDS)
    refresh.start()
    refresh.onDraw()
    assertEquals(0f, window.attributes.preferredRefreshRate, 0f)
    main.idleFor(16, TimeUnit.MILLISECONDS)
    refresh.onDraw()
    main.idle()
    assertEquals(120f, window.attributes.preferredRefreshRate, 0f)
    refresh.stop()
    refresh.start()
    refresh.onDraw()
    refresh.onDraw()
    refresh.stop()
    main.idle()
    assertEquals(0f, window.attributes.preferredRefreshRate, 0f)
  }
}
