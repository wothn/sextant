package com.sextant.app.automation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AlipayOrderSourceTest {
  private val checkout = listOf("关闭", "支付金额18.30元", "付款", "订单号", "ABC123456")
  private val success = requireNotNull(PaymentPageParser.parse(
    ALIPAY_PACKAGE,
    listOf("支付成功￥18.30", "支付成功", "18.30", "订单金额", "￥18.30", "付款方式", "信用卡", "完成", "回首页"),
    10_000L,
  ))

  @Test
  fun attributesOnlyTheSuccessFollowingTheMatchingCheckout() {
    val source = enteredAlipay()
    assertNull(source.inspect(checkout, null, 1_200L))
    assertEquals("me.ele", source.inspect(emptyList(), success, 1_500L))
    assertNull(source.inspect(emptyList(), success, 1_600L))
  }

  @Test
  fun openingOldSuccessPageWithoutCheckoutDoesNotAttributeIt() {
    assertNull(enteredAlipay().inspect(emptyList(), success, 1_500L))
  }

  @Test
  fun leavingDuringPaymentClearsTheOriginalSource() {
    val source = enteredAlipay()
    source.inspect(checkout, null, 1_200L)
    source.onForeground("another.app", 1_300L)
    source.onForeground(ALIPAY_PACKAGE, 1_400L)
    assertNull(source.inspect(emptyList(), success, 1_500L))
  }

  @Test
  fun mismatchedAmountDoesNotAttributePayment() {
    val source = enteredAlipay()
    source.inspect(checkout, null, 1_200L)
    assertNull(source.inspect(emptyList(), success.copy(amountCents = 1_831), 1_500L))
  }

  @Test
  fun directReturnMatchesOnlyFreshSuccessfulNotificationOnce() {
    val source = enteredAlipay()
    source.inspect(checkout, null, 1_200L, 100_000L)
    source.onForeground("me.ele", 1_300L)
    val notice = notification()
    assertEquals(notice to "me.ele", source.matchNotifications(listOf(notice), 1_400L, 100_200L))
    assertNull(source.matchNotifications(listOf(notice), 1_500L, 100_300L))
  }

  @Test
  fun notificationBeforeReturnStillAllowsExistingSuccessPageAttribution() {
    val source = enteredAlipay()
    source.inspect(checkout, null, 1_200L, 100_000L)
    val notice = notification()
    assertEquals(notice to "me.ele", source.matchNotifications(listOf(notice), 1_400L, 100_200L))
    assertEquals("me.ele", source.inspect(emptyList(), success, 1_500L))
  }

  @Test
  fun noCheckoutOrOldNotificationOrWrongAmountDoesNotMatch() {
    val source = enteredAlipay()
    assertNull(source.matchNotifications(listOf(notification()), 1_400L, 100_200L))
    source.inspect(checkout, null, 1_200L, 100_000L)
    assertNull(source.matchNotifications(listOf(notification().copy(notificationWhen = 99_000L)), 1_400L, 100_200L))
    assertNull(source.matchNotifications(listOf(notification("29.65")), 1_400L, 100_200L))
    assertNull(source.matchNotifications(listOf(notification()), 1_500L, 100_300L))
  }

  @Test
  fun cancellationUnrelatedForegroundExpiryAndAmbiguityAllFailClosed() {
    for (invalidate in listOf<(AlipayOrderSource) -> Unit>(
      { it.inspect(listOf("支付已取消"), null, 1_300L) },
      { it.onForeground("another.app", 1_300L) },
      { it.inspect(listOf("关闭", "支付金额18.30元", "支付金额19.30元", "付款"), null, 1_300L) },
    )) {
      val source = enteredAlipay()
      source.inspect(checkout, null, 1_200L, 100_000L)
      invalidate(source)
      assertNull(source.matchNotifications(listOf(notification()), 1_400L, 100_200L))
    }
    val source = enteredAlipay()
    source.inspect(checkout, null, 1_200L, 100_000L)
    source.onForeground("me.ele", 1_300L)
    assertNull(source.matchNotifications(listOf(notification()), 17_000L, 100_200L))
    val ambiguous = enteredAlipay()
    ambiguous.inspect(checkout, null, 1_200L, 100_000L)
    assertNull(ambiguous.matchNotifications(listOf(notification(), notification().copy(notificationKey = "second")), 1_400L, 100_200L))
  }

  @Test
  fun pendingOrRealMerchantNotificationDoesNotSupplyFallback() {
    val source = enteredAlipay()
    source.inspect(checkout, null, 1_200L, 100_000L)
    assertNull(source.matchNotifications(listOf(notification().copy(text = "待付款 18.30元")), 1_400L, 100_200L))
    assertNull(source.matchNotifications(listOf(notification().copy(text = "向麦当劳付款18.30元")), 1_400L, 100_200L))
    assertNull(source.matchNotifications(listOf(notification()), 1_500L, 100_300L))
  }

  @Test fun conflictingReferencesAndAutomaticDebitsNeverMatch() {
    for (field in listOf("订单号：ABC123457",
      "订单号：ABC123456，订单号：ABC999999")) {
      val source = enteredAlipay()
      source.inspect(checkout, null, 1_200L, 100_000L)
      val notice = notification().copy(text = "支付成功18.30元，$field")
      assertNull(source.matchNotifications(listOf(notice), 1_400L, 100_200L))
    }
    for (page in listOf(checkout + "自动续费", checkout + "订单号：ABC999999")) {
      val source = enteredAlipay()
      source.inspect(page, null, 1_200L, 100_000L)
      assertNull(source.matchNotifications(listOf(notification()), 1_400L, 100_200L))
    }
  }

  @Test fun referencesAreOptionalAndOnlyComparableByType() {
    for (page in listOf(checkout.dropLast(2), checkout, checkout + "免密支付")) {
      for (field in listOf("", "交易号：XYZ987654", "订单号：ABC123456")) {
        val source = enteredAlipay()
        source.inspect(page, null, 1_200L, 100_000L)
        val notice = notification().copy(text = "支付成功18.30元，$field")
        assertEquals(notice to "me.ele", source.matchNotifications(listOf(notice), 1_400L, 100_200L))
      }
    }
  }

  @Test fun laterSnapshotCannotEraseConflictingOrderNumber() {
    val source = enteredAlipay()
    source.inspect(checkout, null, 1_200L, 100_000L)
    source.inspect(checkout.dropLast(2), null, 1_250L, 100_050L)
    val notice = notification().copy(text = "支付成功18.30元，订单号：ABC123457")
    assertNull(source.matchNotifications(listOf(notice), 1_400L, 100_200L))
  }

  private fun notification(amount: String = "18.30") = CapturedNotification(
    ALIPAY_PACKAGE, "notification", 100_100L, title = "交易提醒",
    text = "你有一笔${amount}元的支出，点击领3元电费红包。订单号：ABC123456", notificationWhen = 100_100L,
  )

  private fun enteredAlipay() = AlipayOrderSource().apply {
    onForeground("me.ele", 1_000L)
    onForeground(ALIPAY_PACKAGE, 1_100L)
  }
}
