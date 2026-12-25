package com.sextant.app.nsh

import android.Manifest
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.longbridge.nsh.NshView
import com.sextant.app.SextantApplication
import com.sextant.app.automation.ListenerConnectionState
import com.sextant.app.automation.isPaymentPageServiceEnabled
import com.sextant.app.data.*
import com.sextant.app.ui.util.diagnosticChannelLabel
import com.sextant.app.ui.util.diagnosticReasonLabel
import com.sextant.app.ui.util.releaseNotesForDisplay
import com.sextant.app.update.UpdateState
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

internal class AndroidServices(
  private val activity: ComponentActivity,
  private val app: SextantApplication,
  private val view: NshView,
  private val ledger: NshLedger,
) {
  private val scope get() = activity.lifecycleScope
  private val repo = app.repository
  private val backup = app.backupCoordinator
  private val update = app.updateCoordinator
  private val diagnostics = app.diagnosticExporter
  private val export = activity.registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) {
    it?.let(backup::export)
  }
  private val import = activity.registerForActivityResult(ActivityResultContracts.OpenDocument()) {
    it?.let(backup::inspect)
  }
  private val log = activity.registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) {
    it?.let(diagnostics::export)
  }
  private val notifications = activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) {
    view.send("automationChanged", null)
  }

  fun start() {
    scope.launch {
      repo.changes.drop(1).collect { view.send("changed", null) }
    }
    scope.launch {
      app.notificationListenerConnection.status.collect { view.send("automationChanged", null) }
    }
    scope.launch {
      backup.state.collect { state ->
        state.preview?.let { preview ->
          val summary = preview.summary
          view.send("backupPreview", mapOf("exportedAt" to preview.exportedAt,
            "transactionCount" to summary.transactionCount, "categoryCount" to summary.categoryCount,
            "paymentMethodCount" to summary.paymentMethodCount, "budgetCount" to summary.budgetCount,
            "recurringExpenseCount" to summary.recurringExpenseCount))
        }
        val outcome = state.outcome ?: return@collect
        val message = when (outcome) {
          BackupOutcome.ExportSucceeded -> "备份已保存"
          is BackupOutcome.ExportFailed -> "写入失败，请检查保存位置"
          is BackupOutcome.PreviewFailed -> (outcome.cause as? BackupException)?.message ?: "无法读取备份文件"
          is BackupOutcome.RestoreFailed -> "恢复失败，原账本已保留"
          is BackupOutcome.RestoreSucceeded -> {
            ledger.invalidateUndo()
            view.send("restored", null)
            "已恢复 ${outcome.summary.transactionCount} 笔流水"
          }
        }
        view.send("message", message)
        backup.dismissOutcome()
      }
    }
    scope.launch {
      diagnostics.state.collect { state ->
        state.message?.let { message -> view.send("message", message); diagnostics.dismissMessage() }
      }
    }
    scope.launch { update.state.collect { view.send("update", version(it)) } }
    update.check(automatic = true)
  }

  fun resume() {
    scope.launch { app.notificationListenerConnection.rebind(activity) }
  }

  suspend fun call(request: String): Any? {
    val args = Json.parseToJsonElement(request).jsonObject
    when (args.text("op")) {
      "copyText" -> {
        // Keep clipboard reads outside the bundle's permissions. The OS
        // preview must not expose private financial details on screen.
        val text = args.text("text")
        require(text.length in 1..200_000) { "请选中较短的内容再复制" }
        val clip = ClipData.newPlainText("六分仪", text)
        clip.description.extras = PersistableBundle().apply {
          putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
        requireNotNull(activity.getSystemService(ClipboardManager::class.java)).setPrimaryClip(clip)
      }
      "export" -> {
        require(!backup.state.value.isBusy) { "正在处理备份" }
        export.launch("sextant-${System.currentTimeMillis()}.json")
      }
      "import" -> {
        require(!backup.state.value.isBusy) { "正在处理备份" }
        import.launch(arrayOf("*/*"))
      }
      "previewClipboardBackup" -> {
        require(!backup.state.value.isBusy) { "正在处理备份" }
        backup.inspectClipboard()
      }
      "restoreBackup" -> {
        require(backup.state.value.preview != null) { "预览已失效，请重新选择备份" }
        backup.confirmRestore()
        // Keep the editor locked until Room finishes replacing the entire book.
        backup.state.first { !it.isBusy }
      }
      "dismissBackup" -> backup.dismissPreview()
      "exportLog" -> log.launch("sextant-diagnostics-${System.currentTimeMillis()}.json")
      "clearLog" -> repo.clearAutomationDiagnostics()
      "automation" -> return automation()
      "retryEvent" -> {
        val id = args.text("id")
        require(repo.listAutomationEvents().any { it.id == id && it.status == AutomationEventStatus.Failed }) {
          "这条识别记录已变化"
        }
        check(app.automationCoordinator.retry(id)) { "原始信息已过期，请核对后手动补记" }
        view.send("message", "已重新提交识别")
      }
      "setAutomation" -> {
        val before = repo.loadAutomationSettings()
        val value = args.flag("value")
        repo.updateAutomationSettings(when (args.text("key")) {
          "enabled" -> before.copy(enabled = value)
          "wechatEnabled" -> before.copy(wechatEnabled = value)
          "alipayEnabled" -> before.copy(alipayEnabled = value)
          "paymentPageEnabled" -> before.copy(paymentPageEnabled = value)
          "resultNotificationsEnabled" -> before.copy(resultNotificationsEnabled = value)
          "diagnosticsEnabled" -> before.copy(diagnosticsEnabled = value,
            diagnosticContentEnabled = value && before.diagnosticContentEnabled)
          "diagnosticContentEnabled" -> before.copy(diagnosticContentEnabled = value && before.diagnosticsEnabled)
          else -> error("未知自动记账设置")
        })
      }
      "rebind" -> app.notificationListenerConnection.rebind(activity)
      "listener" -> activity.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
      "accessibility" -> activity.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
      "notifications" -> if (Build.VERSION.SDK_INT >= 33 && !allowed()) {
        notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
      } else {
        activity.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
          .putExtra(Settings.EXTRA_APP_PACKAGE, activity.packageName))
      }
      "version" -> return version(update.state.value)
      "check" -> update.check()
      "dismissUpdate" -> update.dismiss()
      "download" -> update.download()
      "install" -> if (update.canInstall()) {
        update.installerIntent()?.let { intent -> runCatching { activity.startActivity(intent) }.onFailure { update.installationError() } }
      } else activity.startActivity(update.permissionIntent())
      "project" -> activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/wothn/sextant")))
      else -> error("未知系统操作")
    }
    return null
  }

  private fun version(state: UpdateState) = mapOf(
    "version" to state.release?.version, "notes" to state.release?.let { releaseNotesForDisplay(it.notes, it.version) }, "message" to state.message,
    "progress" to state.progress, "checking" to state.checking, "downloading" to state.downloading,
    "ready" to state.ready, "supported" to update.supported, "show" to state.showDialog,
  )

  private fun allowed() = Build.VERSION.SDK_INT < 33 ||
    activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

  private suspend fun automation(): Map<String, Any?> {
    val settings = repo.loadAutomationSettings()
    val listener = app.notificationListenerConnection.status.value
    return mapOf(
      "settings" to mapOf(
        "enabled" to settings.enabled, "wechatEnabled" to settings.wechatEnabled, "alipayEnabled" to settings.alipayEnabled,
        "paymentPageEnabled" to settings.paymentPageEnabled, "resultNotificationsEnabled" to settings.resultNotificationsEnabled,
        "diagnosticsEnabled" to settings.diagnosticsEnabled, "diagnosticContentEnabled" to settings.diagnosticContentEnabled),
      "authorized" to listener.authorized, "connected" to (listener.connection == ListenerConnectionState.Connected),
      "pageAuthorized" to isPaymentPageServiceEnabled(activity), "results" to allowed(), "captured" to listener.lastCapturedAt,
      "events" to repo.listAutomationEvents().map { event -> mapOf(
        "id" to event.id, "time" to event.postedAt, "status" to event.status.name, "entryId" to event.transactionId,
        "label" to event.parsedSummary, "reason" to event.failureCode,
        "channel" to if (event.parser?.contains("-page-") == true) "支付页面" else "通知",
        "source" to when (event.sourcePackage) {
          "com.tencent.mm" -> "微信"
          "com.eg.android.AlipayGphone" -> "支付宝"
          else -> event.sourcePackage
        }) },
      "count" to repo.diagnosticEntryCount.first(),
      "diagnosticError" to repo.diagnosticWriteError.value,
      "diagnostics" to repo.recentDiagnostics.first().map { entry -> mapOf("at" to entry.at,
        "channel" to diagnosticChannelLabel(entry.channel), "reason" to diagnosticReasonLabel(entry.reason)) },
    )
  }
}
