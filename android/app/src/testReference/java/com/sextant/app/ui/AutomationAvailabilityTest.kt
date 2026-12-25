package com.sextant.app.ui

import com.sextant.app.automation.ListenerConnectionState
import com.sextant.app.automation.NotificationListenerStatus
import com.sextant.app.data.AutomationSettings
import com.sextant.app.ui.screens.AutomationAvailability
import com.sextant.app.ui.screens.automationAvailability
import org.junit.Assert.assertEquals
import org.junit.Test

class AutomationAvailabilityTest {
  private val settings = AutomationSettings(enabled = true)
  private val disconnected = NotificationListenerStatus(
    authorized = true,
    connection = ListenerConnectionState.Disconnected,
  )

  @Test
  fun authorizationAloneDoesNotReportRunning() {
    assertEquals(
      AutomationAvailability("待设置", "支付通知监听尚未连接"),
      automationAvailability(settings, disconnected, pageAuthorized = true),
    )
  }

  @Test
  fun pageReadingCanRunWithTheNotificationListenerDisconnected() {
    assertEquals(
      AutomationAvailability("运行中", "微信、支付宝 · 支付页面"),
      automationAvailability(settings.copy(paymentPageEnabled = true), disconnected, pageAuthorized = true),
    )
  }

  @Test
  fun connectedReadersStillRequireAPaymentApp() {
    val connected = disconnected.copy(connection = ListenerConnectionState.Connected)
    assertEquals(
      AutomationAvailability("待设置", "请选择要识别的支付应用"),
      automationAvailability(settings.copy(wechatEnabled = false, alipayEnabled = false), connected, pageAuthorized = true),
    )
  }
}
