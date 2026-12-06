package com.sextant.app.automation

/** Keeps only the foreground transition and checkout needed to attribute the next success page. */
internal class AlipayOrderSource {
  private var foreground: String? = null
  private var foregroundAt = 0L
  private var source: String? = null
  private var enteredAt = 0L
  private var checkoutAmount: Long? = null

  fun onForeground(packageName: String, now: Long) {
    if (packageName == foreground) {
      foregroundAt = now
      return
    }
    source = foreground?.takeIf {
      packageName == ALIPAY_PACKAGE && now - foregroundAt in 0..15_000L
    }
    checkoutAmount = null
    enteredAt = now
    foreground = packageName
    foregroundAt = now
  }

  fun clear() {
    foreground = null
    source = null
    checkoutAmount = null
  }

  fun inspect(text: List<String>, candidate: ParsedTransactionCandidate?, now: Long): String? {
    val source = source ?: return null
    if (now - enteredAt !in 0..90_000L ||
      text.any { it in terminalPages } || ("首页" in text && "扫一扫" in text)) {
      this.source = null
      checkoutAmount = null
      return null
    }
    if (candidate != null) {
      this.source = null
      return source.takeIf {
        candidate.hasFinalPageTotal && !candidate.hasExactTime && !candidate.enrichmentOnly &&
          checkoutAmount == candidate.amountCents
      }
    }
    if ("付款" in text && ("关闭" in text || "使用密码" in text)) {
      checkoutAmount = text.mapNotNull { checkoutTotal.matchEntire(it)?.groupValues?.get(1) }
        .mapNotNull(::parseAmountCents).distinct().singleOrNull()
    }
    return null
  }

  private companion object {
    val terminalPages = setOf("支付失败", "付款失败", "支付已取消", "已取消", "取消支付", "交易关闭")
    val checkoutTotal = Regex("支付金额([0-9]+(?:\\.[0-9]{1,2})?)元")
  }
}
