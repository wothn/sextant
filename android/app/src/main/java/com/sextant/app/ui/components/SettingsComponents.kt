@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.sextant.app.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.sextant.app.R
import com.sextant.app.ui.components.SymbolIcon
import com.sextant.app.ui.theme.SextantColors
import com.sextant.app.ui.theme.SextantFullShape
import com.sextant.app.ui.theme.argbColor
import com.sextant.app.ui.util.categoryColorOptions

@Composable
internal fun SettingsHeader(
  title: String,
  onBack: () -> Unit,
  backDescription: String = "返回",
  sharedTitleKey: Any = title,
  actions: @Composable () -> Unit = {},
) {
  Row(
    Modifier.fillMaxWidth().heightIn(min = 58.dp).padding(start = 10.dp, end = 16.dp),
    horizontalArrangement = Arrangement.spacedBy(9.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    SextantIconButton(onClick = onBack) {
      SymbolIcon(R.drawable.symbol_arrow_back, contentDescription = backDescription)
    }
    Box(Modifier.weight(1f)) {
      Text(title, sharedPageBounds(sharedTitleKey).semantics { heading() },
        style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    }
    actions()
  }
  SettingsDivider()
}

@Composable
internal fun SettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
  Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    SettingsGroupTitle(title)
    SettingsGroupSurface(content)
  }
}

@Composable
internal fun SettingsGroupTitle(title: String, modifier: Modifier = Modifier) {
  Text(title, modifier.padding(horizontal = 4.dp).semantics { heading() },
    color = SextantColors.AccentStrong, style = MaterialTheme.typography.labelMedium,
    fontWeight = FontWeight.Bold)
}

@Composable
internal fun SettingsGroupSurface(content: @Composable ColumnScope.() -> Unit) {
  Surface(
    modifier = Modifier.fillMaxWidth(),
    shape = RoundedCornerShape(18.dp),
    color = SextantColors.SurfaceContainerLow,
    contentColor = SextantColors.Text,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
  ) { Column(content = content) }
}

@Composable
internal fun SettingsDivider() {
  HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
internal fun SettingsEntry(
  title: String,
  @DrawableRes icon: Int,
  description: String? = null,
  value: String? = null,
  status: String? = null,
  enabled: Boolean = true,
  valueMaxWidth: Dp = 85.dp,
  arrowMenu: @Composable () -> Unit = {},
  onClick: () -> Unit,
) {
  val muted = if (enabled) SextantColors.TextMuted else SextantColors.TextSubtle
  Row(
    Modifier.fillMaxWidth().heightIn(min = if (status != null) 64.dp else 54.dp)
      .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
      .padding(horizontal = 12.dp, vertical = 7.dp),
    horizontalArrangement = Arrangement.spacedBy(10.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(
      Modifier.size(34.dp).then(
        if (status != null) Modifier.background(SextantColors.AccentSoft, RoundedCornerShape(10.dp)) else Modifier,
      ),
      contentAlignment = Alignment.Center,
    ) {
      SymbolIcon(icon, contentDescription = null, modifier = Modifier.size(20.dp),
        tint = if (enabled) SextantColors.AccentStrong else muted)
    }
    SettingsRowCopy(title, description, Modifier.weight(1f), enabled = enabled, sharedTitleKey = title)
    if (status != null) {
      Text(status, Modifier.widthIn(max = 85.dp)
        .background(SextantColors.AccentSoft, SextantFullShape).padding(horizontal = 7.dp, vertical = 4.dp),
        color = SextantColors.AccentStrong, style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold)
    } else if (value != null) {
      Text(value, Modifier.widthIn(max = valueMaxWidth), color = muted,
        style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.End,
        maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    Box {
      SymbolIcon(R.drawable.symbol_keyboard_arrow_right, contentDescription = null,
        modifier = Modifier.size(16.dp), tint = muted)
      arrowMenu()
    }
  }
}

@Composable
internal fun SettingsRowCopy(
  title: String,
  description: String?,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  sharedTitleKey: Any? = null,
) {
  Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
    Text(title, modifier = sharedTitleKey?.let { sharedPageBounds(it) } ?: Modifier,
      style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
      color = if (enabled) SextantColors.Text else SextantColors.TextSubtle)
    if (description != null) {
      Text(description, style = MaterialTheme.typography.bodySmall, color = SextantColors.TextMuted)
    }
  }
}

@Composable
internal fun SettingsActionSheet(
  title: String,
  onDismiss: () -> Unit,
  actionLabel: String,
  onAction: () -> Unit,
  actionEnabled: Boolean = true,
  destructive: Boolean = false,
  content: @Composable ColumnScope.() -> Unit,
) {
  SextantBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
    Column(
      Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState())
        .padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f).semantics { heading() },
          style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        SextantIconButton(onClick = onDismiss) {
          SymbolIcon(R.drawable.symbol_close, contentDescription = "关闭")
        }
      }
      content()
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
        SextantTextButton(onClick = onDismiss) { Text("取消") }
        SextantButton(
          onClick = onAction,
          enabled = actionEnabled,
          colors = if (destructive) ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.error,
            contentColor = MaterialTheme.colorScheme.onError,
          ) else ButtonDefaults.buttonColors(),
        ) { Text(actionLabel) }
      }
    }
  }
}

@Composable
internal fun SettingsColorMark(color: Color) {
  Box(Modifier.size(14.dp).background(color, SextantFullShape))
}

@Composable
internal fun SettingsColorPicker(color: Long, onSelect: (Long) -> Unit) {
  var expanded by remember { mutableStateOf(false) }
  Box {
    SettingsGroupSurface {
      Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { expanded = true }
          .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text("标识颜色", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        SettingsColorMark(argbColor(color))
        Text(categoryColorOptions.firstOrNull { it.first == color }?.second ?: "当前颜色",
          style = MaterialTheme.typography.bodySmall, color = SextantColors.TextMuted)
        SymbolIcon(R.drawable.symbol_expand_more, contentDescription = null, modifier = Modifier.size(18.dp))
      }
    }
    SextantDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
      categoryColorOptions.forEach { (option, label) ->
        SextantDropdownMenuItem(text = {
          Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            SettingsColorMark(argbColor(option))
            Text(label, Modifier.weight(1f))
            if (option == color) SymbolIcon(R.drawable.symbol_check, contentDescription = "已选", modifier = Modifier.size(18.dp))
          }
        }, onClick = {
          onSelect(option)
          expanded = false
        })
      }
    }
  }
}
