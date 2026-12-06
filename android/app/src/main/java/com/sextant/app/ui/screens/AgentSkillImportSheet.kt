package com.sextant.app.ui.screens

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import com.sextant.app.agent.AgentSkillCatalog
import com.sextant.app.agent.parseAgentSkillSource
import com.sextant.app.data.AgentCustomSkill
import com.sextant.app.data.AgentSkillContent
import com.sextant.app.ui.components.SettingsActionSheet
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun AgentSkillImportSheet(
  initialLink: String, installed: List<AgentCustomSkill>, saving: Boolean, saveError: String?,
  onDismiss: () -> Unit, onInstall: (AgentCustomSkill) -> Unit,
) {
  var link by rememberSaveable(initialLink) { mutableStateOf(initialLink) }
  var loading by remember { mutableStateOf(false) }
  var failure by remember { mutableStateOf<String?>(null) }
  var preview by remember { mutableStateOf<Pair<String, AgentSkillContent>?>(null) }
  val scope = rememberCoroutineScope()

  fun loadPreview() {
    if (loading) return
    loading = true
    failure = null
    scope.launch {
      try {
        val source = parseAgentSkillSource(link)
        check(installed.none { it.sourceUrl == source.url }) { "这个技能已安装，可在「我的技能」中管理" }
        preview = AgentSkillCatalog().load(source.url)
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (error: Exception) {
        failure = error.message ?: "读取技能失败，请重试"
      } finally {
        loading = false
      }
    }
  }

  LaunchedEffect(initialLink) {
    if (initialLink.isNotBlank()) loadPreview()
  }

  val loaded = preview
  if (loaded == null) {
    SettingsActionSheet("从链接安装技能", onDismiss, actionLabel = "预览",
      actionEnabled = link.isNotBlank() && !loading, onAction = ::loadPreview) {
      OutlinedTextField(link, { if (it.length <= 2048) link = it }, Modifier.fillMaxWidth(),
        label = { Text("GitHub SKILL.md 或 skills.sh 链接") }, enabled = !loading, maxLines = 3)
      if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
      failure?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
  } else {
    AgentSkillEditor("预览并安装技能", loaded.second, initiallyEnabled = true, saving = saving, error = saveError,
      onDismiss = { if (!saving) onDismiss() }, sourceUrl = loaded.first, actionLabel = "安装",
      onSave = { content, enabled ->
        onInstall(AgentCustomSkill(UUID.randomUUID().toString(), content, enabled, sourceUrl = loaded.first))
      })
  }
}
