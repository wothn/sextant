@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.sextant.app.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Payments
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import android.os.Build
import com.sextant.app.SextantApplication
import com.sextant.app.data.AppState
import com.sextant.app.data.BackupCoordinator
import com.sextant.app.data.BackupException
import com.sextant.app.data.BackupOperationState
import com.sextant.app.data.BackupOutcome
import com.sextant.app.data.BackupSummary
import com.sextant.app.data.SextantRepository
import com.sextant.app.data.ThemePreference
import com.sextant.app.ui.components.CategoryManagement
import com.sextant.app.ui.components.LocalBottomBarInset
import com.sextant.app.ui.components.PaymentMethodManagement
import com.sextant.app.ui.components.SettingsActionSheet
import com.sextant.app.ui.components.SettingsDivider
import com.sextant.app.ui.components.SettingsEntry
import com.sextant.app.ui.components.SettingsGroup
import com.sextant.app.ui.components.SettingsGroupSurface
import com.sextant.app.ui.components.SettingsHeader
import com.sextant.app.ui.components.SettingsRowCopy
import com.sextant.app.ui.components.SextantAlertDialog
import com.sextant.app.ui.components.SextantFlexibleHeader
import com.sextant.app.ui.components.SextantPageContent
import com.sextant.app.ui.components.SextantPredictiveBackHandler
import com.sextant.app.ui.components.SextantSurface
import com.sextant.app.ui.components.SextantTextButton
import com.sextant.app.ui.components.SextantWavyProgressIndicator
import com.sextant.app.ui.theme.SextantColors
import com.sextant.app.ui.theme.SextantFullShape
import com.sextant.app.ui.util.timestampLabel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal enum class SettingsDestination {
  Overview, Automation, CategoryManagement, PaymentMethodManagement, Theme, Backup,
}

@Composable
internal fun SettingsScreen(
  state: AppState,
  repository: SextantRepository,
  backupCoordinator: BackupCoordinator,
  themePreference: ThemePreference,
  onThemePreferenceChanged: (ThemePreference) -> Unit,
  destination: SettingsDestination,
  settingsVisit: String?,
  onNavigate: (SettingsDestination) -> Unit,
) {
  val pages = rememberSaveableStateHolder()
  val backup by backupCoordinator.state.collectAsState()
  val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
    if (uri != null) backupCoordinator.export(uri)
  }
  val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
    if (uri != null) backupCoordinator.inspect(uri)
  }
  val chooseFile = { open.launch(arrayOf("application/json", "text/plain")) }
  val onBack = { onNavigate(SettingsDestination.Overview) }
  SextantPredictiveBackHandler(enabled = destination != SettingsDestination.Overview, onBack = onBack)

  SextantPageContent(targetState = destination, depth = { if (it == SettingsDestination.Overview) 0 else 1 }) { page ->
    pages.SaveableStateProvider(page) {
      when (page) {
        SettingsDestination.Overview -> SettingsOverview(state, repository, themePreference, settingsVisit, onNavigate)
        SettingsDestination.CategoryManagement -> CategoryManagement(state.categories, repository, onBack)
        SettingsDestination.PaymentMethodManagement -> PaymentMethodManagement(state.allPaymentMethods, repository, onBack)
        SettingsDestination.Automation -> AutomationSettingsScreen(state, repository, onBack)
        SettingsDestination.Theme -> ThemeSettings(themePreference, onThemePreferenceChanged, onBack)
        SettingsDestination.Backup -> BackupSettings(backup.isBusy, onBack, chooseFile) {
          val date = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
          export.launch("sextant-backup-$date.json")
        }
      }
    }
  }
  BackupDialogs(backup, backupCoordinator, chooseFile = {
    onNavigate(SettingsDestination.Backup)
    chooseFile()
  })
}

@Composable
private fun SettingsOverview(
  state: AppState,
  repository: SextantRepository,
  themePreference: ThemePreference,
  settingsVisit: String?,
  onNavigate: (SettingsDestination) -> Unit,
) {
  val updates = (LocalContext.current.applicationContext as SextantApplication).updateCoordinator
  val stateWithFeedback by updates.state.collectAsState()
  val updateState = stateWithFeedback.feedbackFor(settingsVisit)
  val access = rememberAutomationAccess(repository)
  val automation = automationAvailability(state.automationSettings, access.listener, access.pageAuthorized)
  val listState = rememberLazyListState()
  Column(Modifier.fillMaxSize()) {
    SextantFlexibleHeader(
      title = "设置",
      scrollState = listState,
      modifier = Modifier.padding(horizontal = 20.dp),
      emphasizeExpandedTitle = false,
    )
    LazyColumn(
      state = listState,
      modifier = Modifier.fillMaxSize(),
      contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp + LocalBottomBarInset.current),
      verticalArrangement = Arrangement.spacedBy(15.dp),
    ) {
      item {
        SettingsGroupSurface {
          SettingsEntry("自动记账", Icons.Outlined.AutoAwesome, automation.summary, status = automation.status) {
            onNavigate(SettingsDestination.Automation)
          }
        }
      }
      item {
        SettingsGroup("账本") {
          SettingsEntry("分类管理", Icons.Outlined.Category, "管理收入、支出及子分类") {
            onNavigate(SettingsDestination.CategoryManagement)
          }
          SettingsDivider()
          SettingsEntry("来源管理", Icons.Outlined.Payments, "管理支付来源的启用状态") {
            onNavigate(SettingsDestination.PaymentMethodManagement)
          }
        }
      }
      item {
        SettingsGroup("应用") {
          SettingsEntry("显示主题", Icons.Outlined.LightMode, value = themePreference.label()) {
            onNavigate(SettingsDestination.Theme)
          }
          SettingsDivider()
          SettingsEntry("备份与恢复", Icons.Outlined.Archive) { onNavigate(SettingsDestination.Backup) }
        }
      }
      item {
        SettingsGroup("关于") {
          Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
            SettingsEntry(
              title = when {
                updateState.downloading -> "正在下载更新"
                updateState.ready -> "安装更新"
                updateState.release != null -> "发现新版本"
                else -> "检查更新"
              },
              icon = Icons.Outlined.SystemUpdate,
              value = updates.currentVersion,
              description = when {
                !updates.supported -> "调试版不支持自动更新"
                updateState.checking -> "正在检查更新…"
                updateState.downloading -> "正在下载 ${(updateState.progress * 100).toInt()}%"
                updateState.message != null -> updateState.message
                updateState.ready -> "新版本 ${updateState.release?.version} 已可安装"
                updateState.release != null -> "新版本 ${updateState.release?.version} 可用"
                else -> null
              },
              enabled = updates.supported && !updateState.busy,
              onClick = {
                if (settingsVisit != null) {
                  if (updateState.release != null) updates.showRelease(settingsVisit) else updates.check(settingsVisit = settingsVisit)
                }
              },
            )
          }
        }
      }
    }
  }
}

@Composable
private fun ThemeSettings(preference: ThemePreference, onSelect: (ThemePreference) -> Unit, onBack: () -> Unit) {
  val modes = buildList {
    add(ThemePreference.System)
    add(ThemePreference.Light)
    add(ThemePreference.Dark)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(ThemePreference.Dynamic)
  }
  Column(Modifier.fillMaxSize()) {
    SettingsHeader("显示主题", onBack)
    LazyColumn(
      contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
      verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
      item { ThemePreview() }
      item {
        Column(Modifier.selectableGroup()) {
          SettingsGroup("主题模式") {
            modes.forEachIndexed { index, mode ->
              if (index > 0) SettingsDivider()
              Row(
                Modifier.fillMaxWidth().heightIn(min = 60.dp)
                  .selectable(selected = mode == preference, role = Role.RadioButton, onClick = { onSelect(mode) })
                  .padding(horizontal = 14.dp, vertical = 9.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                SettingsRowCopy(mode.label(), mode.detail(), Modifier.weight(1f))
                RadioButton(selected = preference == mode, onClick = null)
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun ThemePreview() {
  SettingsGroupSurface {
    Column(Modifier.fillMaxWidth().clearAndSetSemantics {}.padding(17.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.LightMode, null, Modifier.size(18.dp), tint = SextantColors.AccentStrong)
        Box(Modifier.size(width = 48.dp, height = 7.dp).background(SextantColors.AccentMuted, SextantFullShape))
      }
      SextantSurface(Modifier.fillMaxWidth(), color = SextantColors.AccentStrong) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
          Box(Modifier.fillMaxWidth(0.38f).height(9.dp).background(SextantColors.AccentSoft, SextantFullShape))
          Box(Modifier.fillMaxWidth(0.56f).height(6.dp).background(SextantColors.AccentMuted, SextantFullShape))
        }
      }
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        repeat(3) {
          Box(Modifier.weight(1f).height(17.dp).background(SextantColors.SurfaceContainerHigh, SextantFullShape))
        }
      }
    }
  }
}

@Composable
private fun BackupSettings(isBusy: Boolean, onBack: () -> Unit, chooseFile: () -> Unit, export: () -> Unit) {
  Column(Modifier.fillMaxSize()) {
    SettingsHeader("备份与恢复", onBack)
    LazyColumn(
      contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
      verticalArrangement = Arrangement.spacedBy(15.dp),
    ) {
      item {
        SettingsGroup("保存副本") {
          SettingsEntry("导出备份", Icons.Outlined.ArrowDownward, "保存为 JSON 文件", enabled = !isBusy, onClick = export)
        }
      }
      item {
        SettingsGroup("恢复账本") {
          SettingsEntry("选择备份文件", Icons.Outlined.ArrowUpward, "从 JSON 文件恢复",
            enabled = !isBusy, onClick = chooseFile)
        }
      }
      item {
        Text("恢复会替换当前账本。选好文件后，可以先查看备份摘要。",
          Modifier.padding(horizontal = 4.dp), color = SextantColors.TextMuted, style = MaterialTheme.typography.bodyMedium)
      }
      if (isBusy) {
        item {
          Column(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SextantWavyProgressIndicator(Modifier.fillMaxWidth())
            Text("正在处理备份…", color = SextantColors.TextMuted, style = MaterialTheme.typography.bodyMedium)
          }
        }
      }
    }
  }
}

@Composable
private fun BackupDialogs(state: BackupOperationState, coordinator: BackupCoordinator, chooseFile: () -> Unit) {
  state.preview?.let { preview ->
    SettingsActionSheet(
      title = "核对备份", onDismiss = coordinator::dismissPreview,
      actionLabel = "覆盖并恢复", destructive = true, onAction = coordinator::confirmRestore,
    ) {
      SettingsGroupSurface {
        BackupSummaryRow("备份时间", timestampLabel(preview.exportedAt))
        SettingsDivider()
        BackupSummaryRow("流水", "${preview.summary.transactionCount} 笔")
        SettingsDivider()
        BackupSummaryRow("分类 / 来源", "${preview.summary.categoryCount} 个 / ${preview.summary.paymentMethodCount} 个")
      }
      Text("恢复会覆盖当前账本及设置。若需要保留当前数据，请先导出备份。",
        color = SextantColors.Danger, style = MaterialTheme.typography.bodyMedium)
    }
  }

  state.outcome?.let { outcome ->
    SextantAlertDialog(
      onDismissRequest = coordinator::dismissOutcome,
      confirmButton = {
        SextantTextButton(onClick = {
          coordinator.dismissOutcome()
          if (outcome is BackupOutcome.PreviewFailed) chooseFile()
        }) { Text(if (outcome is BackupOutcome.PreviewFailed) "选择其他文件" else "完成") }
      },
      title = { Text(outcome.title()) },
      text = { Text(outcome.body()) },
    )
  }
}

@Composable
private fun BackupSummaryRow(label: String, value: String) {
  Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Text(label, Modifier.weight(1f), color = SextantColors.TextMuted, style = MaterialTheme.typography.bodySmall)
    Text(value, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
  }
}

private fun ThemePreference.label() = when (this) {
  ThemePreference.System -> "跟随系统"
  ThemePreference.Light -> "浅色"
  ThemePreference.Dark -> "深色"
  ThemePreference.Dynamic -> "壁纸配色"
}

private fun ThemePreference.detail() = when (this) {
  ThemePreference.System -> "与 Android 的浅色或深色设置同步"
  ThemePreference.Light -> "始终使用浅色背景"
  ThemePreference.Dark -> "始终使用深色背景"
  ThemePreference.Dynamic -> "从壁纸取色"
}

private fun BackupSummary.restoreMessage() =
  "已恢复 $transactionCount 笔流水、$categoryCount 个分类、$paymentMethodCount 个来源、$budgetCount 项预算和 $recurringExpenseCount 笔周期支出。"

private fun BackupOutcome.title() = when (this) {
  BackupOutcome.ExportSucceeded -> "导出完成"
  is BackupOutcome.ExportFailed -> "导出失败"
  is BackupOutcome.PreviewFailed -> "备份校验失败"
  is BackupOutcome.RestoreSucceeded -> "恢复完成"
  is BackupOutcome.RestoreFailed -> "恢复失败"
}

private fun BackupOutcome.body() = when (this) {
  BackupOutcome.ExportSucceeded -> "完整账本备份已保存。"
  is BackupOutcome.ExportFailed -> cause.toDataErrorMessage()
  is BackupOutcome.PreviewFailed -> "${cause.toDataErrorMessage()} 当前账本未发生变化。"
  is BackupOutcome.RestoreSucceeded -> summary.restoreMessage()
  is BackupOutcome.RestoreFailed -> cause.toDataErrorMessage()
}

private fun Throwable.toDataErrorMessage() = when (this) {
  is BackupException -> message ?: "备份文件无效。"
  else -> "无法读写所选文件，请重试。"
}
