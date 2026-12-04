package com.sextant.app.automation

import android.app.Application
import android.app.Notification
import android.os.UserHandle
import android.service.notification.StatusBarNotification
import com.sextant.app.data.AutomationSettings
import com.sextant.app.data.SextantDatabase
import com.sextant.app.data.SextantRepository
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AlipayPromotionCaptureTest {
  private val context get() = RuntimeEnvironment.getApplication()

  @Before @After
  fun resetDatabase() {
    SextantDatabase.closeForTests()
    context.deleteDatabase("sextant.db")
  }

  @Test fun expiringRedPacketIsSkippedBeforeCapture() = runBlocking {
    val repository = SextantRepository(context)
    repository.updateAutomationSettings(AutomationSettings(enabled = true, alipayEnabled = true))
    val coordinator = AutomationCoordinator(context, repository, this)
    val body = "领最高98元消费红包即将到期，点击查看>"
    for (expanded in listOf(false, true)) {
      val notification = Notification().apply {
        if (expanded) {
          extras.putCharSequence(Notification.EXTRA_TITLE_BIG, "支付宝卡包")
          extras.putCharSequence(Notification.EXTRA_BIG_TEXT, body)
        } else {
          extras.putCharSequence(Notification.EXTRA_TITLE, "支付宝卡包")
          extras.putCharSequence(Notification.EXTRA_TEXT, body)
        }
      }
      val posted = StatusBarNotification(ALIPAY_PACKAGE, ALIPAY_PACKAGE, 1, null, 1000, 1, 0,
        notification, UserHandle.getUserHandleForUid(1000), 1L)
      val captured = notificationsForCapture(posted) { emptyArray() }.single()
      assertEquals(LocalParseOutcome.NotFinancial, NotificationParserRegistry.parse(captured))
      coordinator.receive(captured)
      assertTrue(repository.listAutomationEvents().isEmpty())
    }
  }
}
