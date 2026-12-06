package com.sextant.app.automation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AlipayOrderSourceTest {
  private val checkout = listOf("关闭", "支付金额18.30元", "付款")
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

  private fun enteredAlipay() = AlipayOrderSource().apply {
    onForeground("me.ele", 1_000L)
    onForeground(ALIPAY_PACKAGE, 1_100L)
  }
}
