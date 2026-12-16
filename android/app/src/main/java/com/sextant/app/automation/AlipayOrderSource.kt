package com.sextant.app.automation

import com.sextant.app.data.AutomationKind
import com.sextant.app.data.TransactionType

/** Keeps one short-lived checkout; neither a checkout nor a foreground transition is a payment. */
internal class AlipayOrderSource {
  private var foreground: String? = null
  private var foregroundAt = 0L
  private var source: String? = null
  private var enteredAt = 0L
  private var checkoutAmount: Long? = null
  private val checkoutReferences = mutableMapOf<String, String>()
  private var checkoutWallTime = 0L
  private var returnedAt: Long? = null
  private var notificationConsumed = false

  @Synchronized
  fun onForeground(packageName: String, now: Long) {
    if (packageName == foreground) {
      foregroundAt = now
      return
    }
    if (foreground == ALIPAY_PACKAGE && packageName == source && checkoutAmount != null &&
      now - enteredAt in 0..90_000L) {
      returnedAt = now
      foreground = packageName
      foregroundAt = now
      return
    }
    source = foreground?.takeIf {
      packageName == ALIPAY_PACKAGE && now - foregroundAt in 0..15_000L
    }
    checkoutAmount = null
    checkoutReferences.clear()
    returnedAt = null
    notificationConsumed = false
    enteredAt = now
    foreground = packageName
    foregroundAt = now
  }

  @Synchronized
  fun clear() {
    foreground = null
    source = null
    checkoutAmount = null
    checkoutReferences.clear()
    returnedAt = null
    notificationConsumed = false
  }

  @Synchronized
  fun inspect(text: List<String>, candidate: ParsedTransactionCandidate?, now: Long, wallNow: Long = now): String? {
    if (foreground != ALIPAY_PACKAGE) return null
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
      val amount = text.mapNotNull { checkoutTotal.matchEntire(it)?.groupValues?.get(1) }
        .mapNotNull(::parseAmountCents).distinct().singleOrNull()
      // Keep any complete IDs across scans, even if the next snapshot omits them.
      val checkoutText = text.joinToString("\n")
      if (automaticDebit.containsMatchIn(checkoutText) ||
        !collectReferences(checkoutText, checkoutReferences)) notificationConsumed = true
      if (amount == null || (checkoutAmount != null && checkoutAmount != amount)) {
        this.source = null
        checkoutAmount = null
      } else if (checkoutAmount == null) {
        checkoutAmount = amount
        checkoutWallTime = wallNow
      }
    }
    return null
  }

  /**
   * Bind at notification delivery, not during delayed worker execution. The original
   * notification time rejects old group children/reposts from before this checkout.
   * A notification may arrive just before the direct return or shortly afterwards.
   */
  @Synchronized
  fun matchNotifications(notifications: List<CapturedNotification>, now: Long, wallNow: Long): Pair<CapturedNotification, String>? {
    val source = source ?: return null
    val amount = checkoutAmount ?: return null
    if (notificationConsumed) return null
    if (now - enteredAt !in 0..90_000L ||
      returnedAt?.let { now - it !in 0..15_000L } == true) {
      this.source = null
      return null
    }
    if (foreground != ALIPAY_PACKAGE && foreground != source) return null
    val freshNotifications = notifications.filter { notification ->
      notification.sourcePackage == ALIPAY_PACKAGE && notification.pageCandidate == null &&
        notification.postedAt >= checkoutWallTime && wallNow - notification.postedAt in 0..15_000L &&
        notification.notificationWhen?.let { it in checkoutWallTime..wallNow } != false
    }
    if (freshNotifications.any { notification -> cancellationClues.any(notification.normalizedText()::contains) }) {
      this.source = null
      checkoutAmount = null
      return null
    }
    val purchases = freshNotifications.mapNotNull { notification ->
      if (pendingClues.any(notification.normalizedText()::contains)) return@mapNotNull null
      val candidate = (NotificationParserRegistry.parse(notification) as? LocalParseOutcome.Parsed)?.candidate
        ?: return@mapNotNull null
      if (candidate.direction != TransactionType.Expense || candidate.kind != AutomationKind.Purchase ||
        (candidate.directionEvidence !in confirmedExpenseEvidence &&
          !(candidate.directionEvidence.startsWith("向") && candidate.directionEvidence.endsWith("付款")))) return@mapNotNull null
      notification to candidate
    }
    if (purchases.isEmpty()) return null
    // A group can expose several equally recent purchases. Do not choose one by iteration order.
    notificationConsumed = true
    val (notification, candidate) = purchases.singleOrNull() ?: return null
    val content = notification.normalizedText()
    return (notification to source).takeIf {
      candidate.amountCents == amount && candidate.merchant.isNullOrBlank() &&
        !automaticDebit.containsMatchIn(content) && collectReferences(content, checkoutReferences.toMutableMap())
    }
  }

  private companion object {
    val automaticDebit = Regex("续费|续订|代扣|协议扣|签约扣|自动扣|自动支付|周期扣|定期扣|订阅")
    val referenceField = Regex("""(交易号|订单号|流水号)[:：\s]*([A-Za-z0-9_-]{6,})(?=$|[\s，,。；;])""")

    // IDs are optional. Only compare values in the same namespace.
    fun collectReferences(text: String, references: MutableMap<String, String>): Boolean {
      for (match in referenceField.findAll(text)) {
        val (kind, value) = match.destructured
        val previous = references.putIfAbsent(kind, value)
        if (previous != null && previous != value) return false
      }
      return true
    }

    val confirmedExpenseEvidence = setOf("支出", "支付成功", "付款成功", "成功付款", "已支付", "已付款", "已扣费")
    val pendingClues = setOf("待付款", "待支付", "请付款", "请支付")
    val cancellationClues = setOf("支付失败", "付款失败", "支付取消", "付款取消", "已取消", "取消支付", "交易关闭")
    val terminalPages = setOf("支付失败", "付款失败", "支付已取消", "已取消", "取消支付", "交易关闭")
    val checkoutTotal = Regex("支付金额([0-9]+(?:\\.[0-9]{1,2})?)元")
  }
}
