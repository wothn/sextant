package com.sextant.app.automation

import android.app.Application
import android.app.Notification
import android.os.UserHandle
import android.service.notification.StatusBarNotification
import com.sextant.app.data.AutomationSettings
import com.sextant.app.data.MerchantCategoryRuleEntity
import com.sextant.app.data.SextantDatabase
import com.sextant.app.data.SextantRepository
import com.sextant.app.data.TransactionType
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AlipaySourceNotificationTest {
  private val context get() = RuntimeEnvironment.getApplication()

  @Before @After
  fun resetDatabase() {
    SextantDatabase.closeForTests()
    context.deleteDatabase("sextant.db")
  }

  @Test fun liveCheckoutNotificationPostsClassifiedMerchantAndMergesRealMerchantPage() = runBlocking {
    val repository = SextantRepository(context)
    repository.updateAutomationSettings(AutomationSettings(enabled = true, alipayEnabled = true,
      paymentPageEnabled = true, resultNotificationsEnabled = false))
    val coordinator = AutomationCoordinator(context, repository, this)
    val database = SextantDatabase.get(context)
    val category = database.categoryDao().listActive().first { it.type == TransactionType.Expense }
    database.merchantCategoryRuleDao().upsert(MerchantCategoryRuleEntity("淘宝", "淘宝", category.id))

    val source = coordinator.alipayOrderSource
    source.onForeground("com.taobao.taobao", 1_000L)
    source.onForeground(ALIPAY_PACKAGE, 1_100L)
    source.inspect(listOf("关闭", "支付金额29.65元", "付款"), null, 1_200L, 100_000L)
    source.onForeground("com.taobao.taobao", 1_300L)
    assertEquals(0L, database.transactionDao().count())

    val notice = Notification().apply {
      `when` = 100_100L
      extras.putCharSequence(Notification.EXTRA_TITLE, "交易提醒")
      extras.putCharSequence(Notification.EXTRA_TEXT, "你有一笔29.65元的支出，点击领3元电费红包。")
    }
    val posted = StatusBarNotification(ALIPAY_PACKAGE, ALIPAY_PACKAGE, 1, null, 1000, 1, 0,
      notice, UserHandle.getUserHandleForUid(1000), 100_100L)
    val captured = coordinator.attributeNotifications(notificationsForCapture(posted) { emptyArray() },
      1_400L, 100_200L) { if (it == "com.taobao.taobao") "淘宝" else null }.single()
    assertEquals("淘宝", captured.orderSourceApp)
    // AndroidKeyStore is not available under Robolectric; exercise the normal captured
    // event and worker pipeline with a placeholder ciphertext and its injected decryptor.
    val encrypted = EncryptedValue(byteArrayOf(1), byteArrayOf(2))
    val event = requireNotNull(repository.automationStore.capture(captured, encrypted))
    assertEquals(ProcessingResult.Success, coordinator.processLocal(event) { captured })
    val row = database.transactionDao().listAllForBackup().single()
    assertEquals("淘宝", row.merchantName)
    assertEquals(category.id, row.categoryId)
    assertEquals(2965L, row.amountCents)
    assertNull(repository.automationStore.capture(captured, encrypted))

    val real = requireNotNull(PaymentPageParser.parse(ALIPAY_PACKAGE,
      listOf("支付成功￥29.65", "支付成功", "29.65", "订单金额", "￥29.65", "付款方式", "信用卡", "完成", "回首页"),
      100_200L)).copy(merchant = "麦当劳", description = "麦当劳")
    val page = CapturedNotification(ALIPAY_PACKAGE, "payment-page:success", 100_200L,
      text = real.description, pageCandidate = real)
    val pageEvent = requireNotNull(repository.automationStore.capture(page, encrypted))
    assertEquals(ProcessingResult.Success, coordinator.processLocal(pageEvent) { page })
    val enriched = database.transactionDao().listAllForBackup().single()
    assertEquals(row.id, enriched.id)
    assertEquals("麦当劳", enriched.merchantName)
    assertFalse(database.automationEventDao().hasOrderSourceMerchant(row.id))
  }

  @Test fun onlyOrdinaryPurchasesWithForegroundCheckoutBorrowTheSourceApp() = runBlocking {
    val repository = SextantRepository(context)
    repository.updateAutomationSettings(AutomationSettings(enabled = true, paymentPageEnabled = true,
      resultNotificationsEnabled = false))
    val coordinator = AutomationCoordinator(context, repository, this)
    val database = SextantDatabase.get(context)
    data class Template(val title: String, val body: String, val eligible: Boolean)
    val templates = listOf(
      Template("自动续费提醒", "已扣费29.65元，订单号：", false),
      Template("交易提醒", "协议代扣，支付成功29.65元，订单号：", false),
      Template("交易提醒", "免密支付，已支付29.65元", true),
      Template("交易提醒", "支付成功29.65元，订单号：OTHER", false),
      Template("交易提醒", "你有一笔29.65元的支出，点击领3元电费红包。", true),
    )
    var id = 0
    for (stage in listOf("app", "switch", "invalid", "checkout")) for ((title, body, eligible) in templates) {
      val reference = "ORDER123${++id}"
      val source = coordinator.alipayOrderSource
      source.clear()
      source.onForeground("com.taobao.taobao", 1_000L)
      if (stage != "app") source.onForeground(ALIPAY_PACKAGE, 1_100L)
      if (stage == "invalid") source.inspect(listOf("支付金额29.65元"), null, 1_200L, 100_000L)
      if (stage == "checkout") {
        source.inspect(listOf("关闭", "支付金额29.65元", "付款", "订单号：$reference"), null, 1_200L, 100_000L)
        source.onForeground("com.taobao.taobao", 1_300L)
      }
      val notice = Notification().apply {
        `when` = 100_100L
        extras.putCharSequence(Notification.EXTRA_TITLE, title)
        extras.putCharSequence(Notification.EXTRA_TEXT, if ("订单号：" in body) body + reference else body)
      }
      val posted = StatusBarNotification(ALIPAY_PACKAGE, ALIPAY_PACKAGE, id, null, 1000, 1, 0,
        notice, UserHandle.getUserHandleForUid(1000), 100_100L)
      val captured = coordinator.attributeNotifications(notificationsForCapture(posted) { emptyArray() },
        1_400L, 100_200L) { "淘宝" }.single()
      val expected = if (stage == "checkout" && eligible) "淘宝" else null
      assertEquals("$stage $body", expected, captured.orderSourceApp)
      assertTrue(NotificationParserRegistry.isPlausibleFinancial(captured))
      val event = requireNotNull(repository.automationStore.capture(captured, EncryptedValue(byteArrayOf(1), byteArrayOf(2))))
      assertEquals(ProcessingResult.Success, coordinator.processLocal(event) { captured })
      val row = database.transactionDao().listAllForBackup().single { it.sourceEventId == event }
      assertEquals(TransactionType.Expense, row.type)
      assertEquals(2965L, row.amountCents)
      assertEquals(expected, row.merchantName)
      assertEquals(if (expected == null) "" else "来源：淘宝", row.description)
    }
    assertEquals(id.toLong(), database.transactionDao().count())
  }

  @Test fun fallbackNeverOverridesRealMerchantOrUserEditedTransaction() = runBlocking {
    val repository = SextantRepository(context)
    repository.updateAutomationSettings(AutomationSettings(enabled = true, alipayEnabled = true,
      paymentPageEnabled = true, resultNotificationsEnabled = false))
    val coordinator = AutomationCoordinator(context, repository, this)
    val database = SextantDatabase.get(context)
    val encrypted = EncryptedValue(byteArrayOf(1), byteArrayOf(2))
    suspend fun post(captured: CapturedNotification) {
      val event = requireNotNull(repository.automationStore.capture(captured, encrypted))
      assertEquals(ProcessingResult.Success, coordinator.processLocal(event) { captured })
    }

    for (edited in listOf(false, true)) {
      val time = if (edited) 300_000L else 100_000L
      val real = requireNotNull(PaymentPageParser.parse(ALIPAY_PACKAGE,
        listOf("支付成功￥29.65", "支付成功", "29.65", "订单金额", "￥29.65", "付款方式", "信用卡", "完成", "回首页"),
        time)).copy(merchant = if (edited) null else "麦当劳", description = if (edited) "" else "麦当劳")
      post(CapturedNotification(ALIPAY_PACKAGE, "payment-page:$time", time, text = real.description, pageCandidate = real))
      val row = database.transactionDao().listAllForBackup().last()
      if (edited) database.transactionDao().update(row.id, row.type, row.amountCents, row.categoryId,
        row.paymentMethodId, "我修改的备注", row.transactionDate, row.updatedAt + 1)
      post(CapturedNotification(ALIPAY_PACKAGE, "notification:$time", time + 100,
        title = "交易提醒", text = "你有一笔29.65元的支出，点击领3元电费红包。",
        notificationWhen = time + 100, orderSourceApp = "淘宝"))
      val after = requireNotNull(database.transactionDao().findById(row.id))
      assertEquals(row.merchantName, after.merchantName)
      assertEquals(if (edited) "我修改的备注" else "麦当劳", after.description)
      assertEquals(if (edited) 2L else 1L, database.transactionDao().count())
      assertFalse(database.automationEventDao().hasOrderSourceMerchant(row.id))
    }
  }

}
