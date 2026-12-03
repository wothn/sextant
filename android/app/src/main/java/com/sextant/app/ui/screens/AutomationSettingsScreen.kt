package com.sextant.app.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.AccessibilityNew
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Storefront
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.sextant.app.SextantApplication
import com.sextant.app.automation.ALIPAY_PACKAGE
import com.sextant.app.automation.ListenerConnectionState
import com.sextant.app.automation.NotificationListenerStatus
import com.sextant.app.automation.WECHAT_PACKAGE
import com.sextant.app.automation.isPaymentPageServiceEnabled
import com.sextant.app.data.AppState
import com.sextant.app.data.AutomationEventStatus
import com.sextant.app.data.AutomationEventSummary
import com.sextant.app.data.AutomationSettings
import com.sextant.app.data.SextantRepository
import com.sextant.app.ui.components.EmptyCard
import com.sextant.app.ui.components.LocalSnackbarHostState
import com.sextant.app.ui.components.SettingsActionSheet
import com.sextant.app.ui.components.SettingsDivider
import com.sextant.app.ui.components.SettingsEntry
import com.sextant.app.ui.components.SettingsGroup
import com.sextant.app.ui.components.SettingsGroupSurface
import com.sextant.app.ui.components.SettingsHeader
import com.sextant.app.ui.components.SettingsRowCopy
import com.sextant.app.ui.components.SextantPageContent
import com.sextant.app.ui.components.SextantPredictiveBackHandler
import com.sextant.app.ui.components.SextantSwitch
import com.sextant.app.ui.components.SextantTextButton
import com.sextant.app.ui.components.rememberAutosave
import com.sextant.app.ui.theme.SextantColors
import com.sextant.app.ui.util.diagnosticChannelLabel
import com.sextant.app.ui.util.diagnosticReasonLabel
import com.sextant.app.ui.util.diagnosticStageLabel
import com.sextant.app.ui.util.diagnosticTimestampLabel
import com.sextant.app.ui.util.timestampLabel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal data class AutomationAccess(
  val listener: NotificationListenerStatus,
  val pageAuthorized: Boolean,
  val resultAuthorized: Boolean,
)

@Composable
internal fun rememberAutomationAccess(repository: SextantRepository, permissionRevision: Int = 0): AutomationAccess {
  val context = LocalContext.current
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  val scope = rememberCoroutineScope()
  val connection = repository.notificationListenerConnection
  val listener by connection.status.collectAsState()
  var pageAuthorized by remember { mutableStateOf(isPaymentPageServiceEnabled(context)) }
  var resultAuthorized by remember(context, permissionRevision) {
    mutableStateOf(Build.VERSION.SDK_INT < 33 ||
      context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
  }
  DisposableEffect(lifecycle, connection, context, permissionRevision) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME) {
        pageAuthorized = isPaymentPageServiceEnabled(context)
        resultAuthorized = Build.VERSION.SDK_INT < 33 ||
          context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        scope.launch { connection.rebind(context) }
      }
    }
    lifecycle.addObserver(observer)
    onDispose { lifecycle.removeObserver(observer) }
  }
  return AutomationAccess(listener, pageAuthorized, resultAuthorized)
}

internal data class AutomationAvailability(val status: String, val summary: String)

internal fun automationAvailability(
  settings: AutomationSettings,
  listener: NotificationListenerStatus,
  pageAuthorized: Boolean,
): AutomationAvailability {
  val notificationReady = listener.authorized && listener.connection == ListenerConnectionState.Connected
  val pageReady = pageAuthorized && settings.paymentPageEnabled
  val apps = listOfNotNull(
    "微信".takeIf { settings.wechatEnabled },
    "支付宝".takeIf { settings.alipayEnabled },
  ).joinToString("、")
  return when {
    !settings.enabled -> AutomationAvailability("已关闭",
      if (listener.authorized || pageAuthorized) "开启后可识别支付信息" else "请先授权一种读取方式")
    apps.isEmpty() -> AutomationAvailability("待设置", "请选择要识别的支付应用")
    notificationReady && pageReady -> AutomationAvailability("运行中", "$apps · 通知和页面读取")
    notificationReady -> AutomationAvailability("运行中", "$apps · 支付通知")
    pageReady -> AutomationAvailability("运行中", "$apps · 支付页面")
    listener.authorized -> AutomationAvailability("待设置", "支付通知监听尚未连接")
    pageAuthorized -> AutomationAvailability("待设置", "请开启支付页面识别")
    else -> AutomationAvailability("待设置", "需要授权一种读取方式")
  }
}

private enum class AutomationPage { Overview, Events, Merchants, Diagnostics }
private enum class AutomationPermission { Listener, Page, Result }

@Composable
internal fun AutomationSettingsScreen(
  state: AppState,
  repository: SextantRepository,
  onNavigateBack: () -> Unit,
) {
  val context = LocalContext.current
  val app = context.applicationContext as SextantApplication
  val scope = rememberCoroutineScope()
  val snackbar = LocalSnackbarHostState.current
  var permissionRevision by remember { mutableIntStateOf(0) }
  val access = rememberAutomationAccess(repository, permissionRevision)
  val connection = repository.notificationListenerConnection
  var destination by rememberSaveable { mutableStateOf(AutomationPage.Overview) }
  var permission by rememberSaveable { mutableStateOf<AutomationPermission?>(null) }
  var draft by remember(state.automationSettings) { mutableStateOf(state.automationSettings) }
  val pages = rememberSaveableStateHolder()
  val systemSettings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
    scope.launch { connection.rebind(context) }
  }
  val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
    permissionRevision++
    if (!granted) scope.launch { snackbar.showSnackbar("未允许结果通知，自动入账仍会继续。") }
  }
  val autosave = rememberAutosave(
    spec = draft,
    load = { repository.loadAutomationSettings() },
    save = { repository.updateAutomationSettings(it as AutomationSettings) },
  )
  val onBack = { destination = AutomationPage.Overview }
  SextantPredictiveBackHandler(enabled = destination != AutomationPage.Overview, onBack = onBack)
  SextantPageContent(targetState = destination, depth = { if (it == AutomationPage.Overview) 0 else 1 }) { page ->
    pages.SaveableStateProvider(page) {
      when (page) {
        AutomationPage.Overview -> {
          val availability = automationAvailability(draft, access.listener, access.pageAuthorized)
          Column(Modifier.fillMaxSize()) {
            SettingsHeader("自动记账", onNavigateBack)
            LazyColumn(
              contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
              verticalArrangement = Arrangement.spacedBy(15.dp),
            ) {
              item {
                SettingsGroupSurface {
                  InlineSwitch("启用自动记账", "${availability.status} · ${availability.summary}", draft.enabled,
                    enabled = access.listener.authorized || access.pageAuthorized || draft.enabled,
                  ) { draft = draft.copy(enabled = it) }
                }
              }
              autosave.failure?.let { reason ->
                item { Text("$reason 再改一次开关会重试。", color = SextantColors.Danger) }
              }
              item {
                SettingsGroup("读取方式") {
                  SettingsEntry("支付通知", Icons.Outlined.Notifications, "读取微信和支付宝的支付通知",
                    value = when {
                      !access.listener.authorized -> "未授权"
                      access.listener.connection == ListenerConnectionState.Connected -> "已连接"
                      else -> "未连接"
                    }) { permission = AutomationPermission.Listener }
                  SettingsDivider()
                  SettingsEntry("支付页面", Icons.Outlined.AccessibilityNew, "通过无障碍服务读取支付信息",
                    value = if (access.pageAuthorized) "已授权" else "未授权") { permission = AutomationPermission.Page }
                }
              }
              item {
                SettingsGroup("记账偏好") {
                  InlineSwitch("微信", null, draft.wechatEnabled) { draft = draft.copy(wechatEnabled = it) }
                  SettingsDivider()
                  InlineSwitch("支付宝", null, draft.alipayEnabled) { draft = draft.copy(alipayEnabled = it) }
                  SettingsDivider()
                  InlineSwitch("识别商户并补全记账", "从支付页面补全商户，保留手动备注", draft.paymentPageEnabled) {
                    draft = draft.copy(paymentPageEnabled = it)
                  }
                  SettingsDivider()
                  InlineSwitch("入账结果通知", "可从通知打开交易或撤销入账", draft.resultNotificationsEnabled) {
                    draft = draft.copy(resultNotificationsEnabled = it)
                  }
                  if (draft.resultNotificationsEnabled && !access.resultAuthorized && Build.VERSION.SDK_INT >= 33) {
                    SettingsDivider()
                    SettingsEntry("允许结果通知", Icons.Outlined.Notifications, value = "未授权") {
                      permission = AutomationPermission.Result
                    }
                  }
                }
              }
              item {
                SettingsGroup("记录与规则") {
                  SettingsEntry("最近处理", Icons.Outlined.History, "查看识别和入账结果") { destination = AutomationPage.Events }
                  SettingsDivider()
                  SettingsEntry("商户分类", Icons.Outlined.Storefront, "管理商户的自动分类") { destination = AutomationPage.Merchants }
                  SettingsDivider()
                  SettingsEntry("识别诊断", Icons.AutoMirrored.Outlined.ReceiptLong, "查看、导出或清空本机日志") { destination = AutomationPage.Diagnostics }
                }
              }
            }
          }
        }
        AutomationPage.Events -> Column(Modifier.fillMaxSize()) {
          SettingsHeader("最近处理", onBack)
          LazyColumn(
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            if (state.automationEvents.isEmpty()) {
              item { EmptyCard("还没有处理记录", "收到支付通知或识别支付页面后，可在这里查看入账结果。") }
            }
            items(state.automationEvents, key = { it.id }) { event ->
              SettingsGroupSurface {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                  AutomationEventRow(event, scope) {
                    val queued = app.automationCoordinator.retry(event.id)
                    if (queued) "已重新加入处理队列。" else "原始信息不可用，请检查账本后手动补记。"
                  }
                }
              }
            }
          }
        }
        AutomationPage.Merchants -> MerchantCategoryRulesScreen(state, repository, onNavigateBack = onBack)
        AutomationPage.Diagnostics -> DiagnosticsSettings(draft, { draft = it }, repository, autosave.failure, onBack)
      }
    }
  }

  permission?.let { selected ->
    val title = when (selected) {
      AutomationPermission.Listener -> "支付通知"
      AutomationPermission.Page -> "支付页面"
      AutomationPermission.Result -> "结果通知"
    }
    SettingsActionSheet(
      title = title, onDismiss = { permission = null },
      actionLabel = if (selected == AutomationPermission.Result) "允许通知" else "打开系统设置",
      onAction = {
        permission = null
        runCatching {
          when (selected) {
            AutomationPermission.Result -> notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            AutomationPermission.Listener -> systemSettings.launch(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            AutomationPermission.Page -> systemSettings.launch(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
          }
        }.onFailure { scope.launch { snackbar.showSnackbar("当前系统无法打开所需的授权设置。") } }
      },
    ) {
      val description = when (selected) {
        AutomationPermission.Listener -> "仅读取微信和支付宝的支付通知。可在 Android 的通知使用权设置中管理授权。"
        AutomationPermission.Page -> if (draft.diagnosticsEnabled && draft.diagnosticContentEnabled)
          "无障碍服务在本机识别支付结果与账单详情。诊断内容记录已开启，会加密保留读取的文字。"
        else "无障碍服务在本机识别支付结果与账单详情，可在 Android 的无障碍设置中管理授权。"
        AutomationPermission.Result -> "授权后，入账结果会显示在 Android 通知栏。"
      }
      Text(description, color = SextantColors.TextMuted)
      if (selected == AutomationPermission.Listener) {
        access.listener.lastCapturedAt?.let {
          Text("最近捕获：${timestampLabel(it)}", color = SextantColors.TextMuted)
        }
      }
      if (selected == AutomationPermission.Page) {
        Text("支付完成后短暂停留，或打开账单详情补记。页面识别目前支持已完成的人民币消费，转账和退款仍通过通知记录。",
          color = SextantColors.TextMuted, style = MaterialTheme.typography.bodyMedium)
      }
    }
  }
}

@Composable
private fun DiagnosticsSettings(
  draft: AutomationSettings,
  onDraftChanged: (AutomationSettings) -> Unit,
  repository: SextantRepository,
  saveError: String?,
  onBack: () -> Unit,
) {
  val context = LocalContext.current
  val exporter = (context.applicationContext as SextantApplication).diagnosticExporter
  val scope = rememberCoroutineScope()
  val snackbar = LocalSnackbarHostState.current
  val count by repository.diagnosticEntryCount.collectAsState(initial = 0)
  val recent by repository.recentDiagnostics.collectAsState(initial = emptyList())
  val writeError by repository.diagnosticWriteError.collectAsState()
  val export by exporter.state.collectAsState()
  var confirmClear by rememberSaveable { mutableStateOf(false) }
  val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
    if (result.resultCode == Activity.RESULT_OK) result.data?.data?.let(exporter::export)
  }
  val openLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
    if (result.resultCode == Activity.RESULT_OK) {
      result.data?.data?.let { uri ->
        val viewLog = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "text/plain")
          .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        runCatching { context.startActivity(viewLog) }.onFailure {
          scope.launch { snackbar.showSnackbar("无法打开日志，请在文件管理器中查看。") }
        }
      }
    }
  }
  LaunchedEffect(Unit) { repository.cleanupAutomationDiagnostics() }
  LaunchedEffect(export.message) {
    export.message?.let {
      snackbar.showSnackbar(it)
      exporter.dismissMessage()
    }
  }

  Column(Modifier.fillMaxSize()) {
    SettingsHeader("识别诊断", onBack)
    LazyColumn(
      contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
      verticalArrangement = Arrangement.spacedBy(15.dp),
    ) {
      item {
        SettingsGroup("记录内容") {
          InlineSwitch("记录诊断日志", "排查重复记账或漏识别", draft.diagnosticsEnabled) { enabled ->
            onDraftChanged(draft.copy(diagnosticsEnabled = enabled, diagnosticContentEnabled = enabled && draft.diagnosticContentEnabled))
          }
          if (draft.diagnosticsEnabled) {
            SettingsDivider()
            InlineSwitch("记录支付内容", "将通知正文和页面文字加密保存在本机", draft.diagnosticContentEnabled) {
              onDraftChanged(draft.copy(diagnosticContentEnabled = it))
            }
          }
        }
      }
      item {
        Text("日志仅保存在本机，最多保留 7 天、5000 条。导出的日志为可读文本，可能包含个人信息。",
          Modifier.padding(horizontal = 4.dp), color = SextantColors.TextMuted,
          style = MaterialTheme.typography.bodyMedium)
      }
      item {
        SettingsGroup("本机日志") {
          SettingsEntry(if (export.busy) "正在导出" else "导出诊断日志", Icons.Outlined.Download, enabled = !export.busy) {
            val intent = diagnosticDocumentIntent(Intent.ACTION_CREATE_DOCUMENT, exporter.lastExportUri)
              .putExtra(Intent.EXTRA_TITLE, "sextant-diagnostics-${System.currentTimeMillis()}.json")
            runCatching { exportLauncher.launch(intent) }.onFailure {
              scope.launch { snackbar.showSnackbar("当前系统无法打开文件保存位置。") }
            }
          }
          SettingsDivider()
          SettingsEntry("查找已导出日志", Icons.Outlined.FolderOpen, enabled = !export.busy) {
            runCatching { openLauncher.launch(diagnosticDocumentIntent(Intent.ACTION_OPEN_DOCUMENT, exporter.lastExportUri)) }
              .onFailure { scope.launch { snackbar.showSnackbar("当前系统无法打开文件选择器。") } }
          }
        }
      }
      item {
        Column {
          if (count > 0) {
            SextantTextButton(onClick = { confirmClear = true }, contentColor = SextantColors.Danger) { Text("清空日志") }
          }
          Text("已有 $count 条日志", Modifier.padding(horizontal = 4.dp), color = SextantColors.TextMuted)
          writeError?.let { Text(it, color = SextantColors.Danger) }
          saveError?.let { Text("$it 再改一次开关会重试。", color = SextantColors.Danger) }
        }
      }
      if (recent.isNotEmpty()) {
        item {
          SettingsGroup("最近日志") {
            recent.forEachIndexed { index, entry ->
              if (index > 0) SettingsDivider()
              SettingsRowCopy(
                "${diagnosticChannelLabel(entry.channel)} · ${diagnosticStageLabel(entry.stage)} · ${diagnosticReasonLabel(entry.reason)}",
                diagnosticTimestampLabel(entry.at),
                Modifier.fillMaxWidth().padding(12.dp),
              )
            }
          }
        }
      }
    }
  }

  if (confirmClear) {
    SettingsActionSheet(
      title = "清空诊断日志？", onDismiss = { confirmClear = false },
      actionLabel = "清空日志", destructive = true,
      onAction = {
        confirmClear = false
        scope.launch {
          runCatching { repository.clearAutomationDiagnostics() }
            .onSuccess { snackbar.showSnackbar("诊断日志已清空。") }
            .onFailure { snackbar.showSnackbar("清空失败，请重试。") }
        }
      },
    ) { Text("将清空本机诊断记录。") }
  }
}

private fun diagnosticDocumentIntent(action: String, lastExportUri: Uri?): Intent =
  Intent(action).apply {
    addCategory(Intent.CATEGORY_OPENABLE)
    type = "application/json"
    lastExportUri?.let { putExtra(DocumentsContract.EXTRA_INITIAL_URI, it) }
  }

@Composable
private fun InlineSwitch(
  title: String,
  description: String?,
  checked: Boolean,
  enabled: Boolean = true,
  onCheckedChange: (Boolean) -> Unit,
) {
  Row(
    Modifier.fillMaxWidth().heightIn(min = 54.dp)
      .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
      .padding(horizontal = 14.dp, vertical = 7.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    SettingsRowCopy(title, description, Modifier.weight(1f), enabled)
    SextantSwitch(checked = checked, enabled = enabled, onCheckedChange = null)
  }
}


@Composable
private fun AutomationEventRow(event: AutomationEventSummary, scope: CoroutineScope, onRetry: suspend () -> String) {
  val failed = event.status == AutomationEventStatus.Failed
  var retrying by remember { mutableStateOf(false) }
  var retryMessage by rememberSaveable(event.id, event.status) { mutableStateOf<String?>(null) }
  Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(8.dp)) {
      val captureSource = if (event.parser?.contains("-page-") == true) "页面" else "通知"
      Text("${event.sourcePackage.sourceName()} · $captureSource", style = MaterialTheme.typography.titleMedium)
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (failed) Icon(Icons.Outlined.ErrorOutline, contentDescription = null, tint = SextantColors.Danger, modifier = Modifier.size(18.dp))
        Text(event.status.label(), style = MaterialTheme.typography.labelLarge, color = if (failed) SextantColors.Danger else SextantColors.TextMuted)
      }
    }
    event.parsedSummary?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
    Text(timestampLabel(event.postedAt), color = SextantColors.TextMuted, style = MaterialTheme.typography.bodyMedium)
    if (failed) event.failureCode?.let {
      Text("原因：${it.failureLabel()}", color = SextantColors.Danger, style = MaterialTheme.typography.bodyMedium)
    }
    if (failed && event.failureCode !in setOf("payment_match_ambiguous", "automation_disabled")) {
      SextantTextButton(enabled = !retrying, onClick = {
        retrying = true
        retryMessage = null
        scope.launch {
          try {
            retryMessage = onRetry()
          } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
          } catch (_: Exception) {
            retryMessage = "无法重新加入处理队列，请重试。"
          } finally {
            retrying = false
          }
        }
      }) { Text(if (retrying) "正在重试" else "重试") }
    }
    retryMessage?.let { Text(it, color = SextantColors.TextMuted, style = MaterialTheme.typography.bodyMedium) }
  }
}

private fun String.sourceName() = when (this) {
  WECHAT_PACKAGE -> "微信"

  ALIPAY_PACKAGE -> "支付宝"

  else -> this
}

private fun AutomationEventStatus.label() = when (this) {
  AutomationEventStatus.Captured -> "等待处理"
  AutomationEventStatus.Posted -> "已入账"
  AutomationEventStatus.Duplicate -> "已去重"
  AutomationEventStatus.Failed -> "处理失败"
  AutomationEventStatus.Undone -> "已撤销"
}

private fun String.failureLabel() = when (this) {
  "amount_missing" -> "通知未包含明确金额"
  "amount_ambiguous" -> "通知包含多个可能的金额"
  "direction_missing" -> "无法确定收支方向"
  "payment_match_ambiguous" -> "存在相近的同金额交易，请检查账本后手动补记"
  "automation_disabled" -> "自动记账或对应来源已关闭"
  else -> this
}
