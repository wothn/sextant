package com.sextant.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.maxLengthReject
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.ui.unit.dp
import com.sextant.app.R
import com.sextant.app.agent.AgentMemoryActions
import com.sextant.app.data.MemoryMode
import com.sextant.app.agent.AgentMcp
import com.sextant.app.agent.parseMcpEndpoint
import com.sextant.app.data.AgentMcpServer
import com.sextant.app.data.AgentCustomSkill
import com.sextant.app.data.AgentReasoning
import com.sextant.app.data.AgentSettings
import com.sextant.app.data.AgentSkillContent
import com.sextant.app.data.AgentWebMode
import com.sextant.app.ui.components.*
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private enum class AgentSection(val title: String) {
  Memory("六分仪的记忆"),
  Home("助手设置"), Model("模型与联网"), ModelList("模型列表"), Mcp("MCP 服务"), Skills("技能"), Script("JavaScript 执行环境"),
}

@Composable
internal fun AgentSettingsScreen(
  memory: AgentMemoryActions,
  conversation: com.sextant.app.data.AgentConversation,
  settings: AgentSettings,
  saving: Boolean,
  error: String?,
  syncingCatalog: Boolean,
  catalogError: String?,
  onSyncCatalog: () -> Unit,
  onBack: () -> Unit,
  onSave: (AgentSettings, () -> Unit) -> Unit,
  onSkillTaskInChat: (String) -> Unit,
) {
  var section by rememberSaveable { mutableStateOf(AgentSection.Home) }
  val parent = if (section == AgentSection.ModelList) AgentSection.Model else AgentSection.Home
  SextantPageContent(section, depth = { when (it) {
    AgentSection.Home -> 0
    AgentSection.ModelList -> 2
    else -> 1
  } }, modifier = Modifier.fillMaxSize(), backTarget = parent,
    onBack = { section = parent }) { page ->
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
      Box(Modifier.fillMaxWidth()) {
        SettingsHeader(page.title, onBack = { if (page == AgentSection.Home) onBack() else section = parent })
        if (saving && page != AgentSection.Model && page != AgentSection.ModelList) {
          LinearProgressIndicator(Modifier.align(Alignment.BottomCenter).fillMaxWidth())
        }
      }
      Column(
        Modifier.widthIn(max = 680.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
      ) {
        if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
        val save: (AgentSettings) -> Unit = { onSave(it) {} }
        when (page) {
          AgentSection.Memory -> AgentMemorySettings(memory, conversation)
          AgentSection.Home -> {
            SettingsGroup("模型") {
              SettingsEntry("模型与联网", R.drawable.symbol_tune, settings.model,
                status = if (settings.apiKey.isBlank()) "待配置" else "已配置") { section = AgentSection.Model }
            }
            SettingsGroup("能力与扩展") {
              SettingsEntry("六分仪的记忆", R.drawable.symbol_history, "管理跨对话的偏好与计划",
                status = memory.state.collectAsState().value.mode.label) { section = AgentSection.Memory }
              SettingsDivider()
              SettingsEntry("JavaScript 执行环境", R.drawable.symbol_terminal, "本机计算、处理数据和生成报告",
                status = if (settings.scriptEnabled) "已启用" else "已停用") { section = AgentSection.Script }
              SettingsDivider()
              SettingsEntry("MCP 服务", R.drawable.symbol_settings, "管理远程连接与工具目录",
                status = when {
                  settings.remoteServers.isEmpty() -> "未配置"
                  else -> "${settings.remoteServers.count { it.enabled }}/${settings.remoteServers.size} 已启用"
                }) { section = AgentSection.Mcp }
              SettingsDivider()
              SettingsEntry("技能", R.drawable.symbol_school, "创建技能，管理助手可用的工作流程",
                status = "${settings.customSkills.size} 项") { section = AgentSection.Skills }
            }
          }
          AgentSection.Model -> AgentModelSettings(settings, saving, error, onSave) { section = AgentSection.ModelList }
          AgentSection.ModelList -> AgentModelList(settings, saving, syncingCatalog, catalogError, onSyncCatalog, onSave)
          AgentSection.Mcp -> AgentMcpSettings(settings, saving, onSave)
          AgentSection.Skills -> AgentSkillSettings(settings, saving, error, onSave, onSkillTaskInChat)
          AgentSection.Script -> {
            SettingsGroup("运行权限") {
              AgentToggle("允许助手执行 JavaScript", "在设备上的隔离环境中运行", settings.scriptEnabled, !saving) {
                save(settings.copy(scriptEnabled = it))
              }
            }
            SettingsGroup("可用能力") {
              Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SettingsRowCopy("计算与数据处理", "执行计算、清洗、转换和多步分析。脚本可以按需读取本轮设备端附件和只读账本查询结果。")
                SettingsRowCopy("结果与报告", "可返回摘要，或生成表格、Markdown 和图表。生成的报告会出现在对应回复下方。")
                SettingsRowCopy("使用记录", "可在聊天的执行过程里查看本机分析步骤。设备端附件与账单对账技能依赖此环境。")
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun AgentToggle(title: String, detail: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
  Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
    SettingsRowCopy(title, detail, Modifier.weight(1f))
    Switch(checked, onChange, Modifier.semantics { contentDescription = title }, enabled = enabled)
  }
}

@Composable
private fun AgentModelSettings(
  settings: AgentSettings, saving: Boolean, error: String?, onSave: (AgentSettings, () -> Unit) -> Unit,
  onOpenModelList: () -> Unit,
) {
  var edit by rememberSaveable { mutableStateOf(false) }
  SettingsGroup("DeepSeek") {
    SettingsEntry("连接配置", R.drawable.symbol_settings, "API Key") {
      if (!saving) edit = true
    }
    SettingsDivider()
    SettingsEntry("模型列表", R.drawable.symbol_tune, value = settings.modelLabel(settings.model),
      valueMaxWidth = 144.dp) {
      onOpenModelList()
    }
    SettingsDivider()
    AgentSettingChoice("思考强度", settings.reasoning, AgentReasoning.entries, { it.displayName() }, !saving) {
      onSave(settings.copy(reasoning = it)) {}
    }
  }
  SettingsGroup("联网搜索") {
    AgentSettingChoice("搜索方式", settings.webMode, AgentWebMode.entries,
      { if (it == AgentWebMode.BUILT_IN) "模型内置" else "独立搜索" }, !saving) {
      onSave(settings.copy(webMode = it)) {}
    }
  }
  if (edit) AgentConnectionDialog(settings, saving, error, { edit = false }) { updated ->
    onSave(updated) { edit = false }
  }
}

@Composable
private fun AgentModelList(
  settings: AgentSettings,
  saving: Boolean,
  syncing: Boolean,
  syncError: String?,
  onSync: () -> Unit,
  onSave: (AgentSettings, () -> Unit) -> Unit,
) {
  var adding by rememberSaveable { mutableStateOf(false) }
  var draft by rememberSaveable { mutableStateOf("") }
  val models = settings.selectableModels()
  Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    OutlinedButton(onClick = { if (!saving) onSync() }, enabled = settings.apiKey.isNotBlank() && !syncing) {
      Text(if (syncing) "同步中…" else "同步模型")
    }
    OutlinedButton(onClick = {
      if (!saving) {
        draft = ""
        adding = true
      }
    }) { Text("添加模型") }
  }
  if (settings.apiKey.isBlank()) Text("配置 API Key 后即可同步 DeepSeek 模型。")
  syncError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
  SettingsGroup("默认模型") {
    Column(Modifier.selectableGroup()) {
      models.forEachIndexed { index, id ->
        if (index > 0) SettingsDivider()
        val name = settings.modelLabel(id)
        val isDefault = settings.model == id
        Row(Modifier.fillMaxWidth().selectable(selected = isDefault, role = Role.RadioButton) {
          if (!saving && !isDefault) onSave(settings.copy(model = id, customModels = settings.manualModelIds())) {}
        }.heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 12.dp),
          horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
          SettingsRowCopy(name, id.takeUnless { it == name }, Modifier.weight(1f))
          Box(Modifier.size(18.dp)) {
            if (isDefault) SymbolIcon(R.drawable.symbol_check, contentDescription = null,
              modifier = Modifier.fillMaxSize(), tint = MaterialTheme.colorScheme.primary)
          }
        }
      }
    }
  }
  if (adding) {
    val id = draft.trim()
    val duplicate = id in models
    SextantAlertDialog(
      onDismissRequest = { if (!saving) adding = false },
      title = { Text("添加模型") },
      text = {
        OutlinedTextField(draft, { if (it.length <= 100) draft = it }, label = { Text("模型 ID") },
          singleLine = true, enabled = !saving, isError = duplicate,
          supportingText = { if (duplicate) Text("该模型已在列表中") })
      },
      confirmButton = {
        TextButton(enabled = !saving && id.isNotEmpty() && id.none(Char::isWhitespace) && !duplicate, onClick = {
          onSave(settings.copy(customModels = settings.manualModelIds() + id)) { adding = false }
        }) { Text("添加") }
      },
      dismissButton = { TextButton(enabled = !saving, onClick = { adding = false }) { Text("取消") } },
    )
  }
}

@Composable
private fun <T> AgentSettingChoice(title: String, value: T, options: List<T>, label: (T) -> String,
  canOpen: Boolean, onSelect: (T) -> Unit) {
  var expanded by remember { mutableStateOf(false) }
  SettingsEntry(
    title, R.drawable.symbol_tune, value = label(value),
    valueMaxWidth = 144.dp,
    arrowMenu = {
      DropdownMenu(expanded, { expanded = false }) {
        options.forEach { option ->
          val isSelected = option == value
          DropdownMenuItem(
            text = { Text(label(option)) },
            modifier = Modifier.semantics { selected = isSelected },
            trailingIcon = {
              Box(Modifier.size(18.dp)) {
                if (isSelected) {
                  SymbolIcon(R.drawable.symbol_check, contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary)
                }
              }
            },
            onClick = {
              expanded = false
              if (!isSelected) onSelect(option)
            },
          )
        }
      }
    },
  ) { if (canOpen) expanded = true }
}

@Composable
private fun AgentMcpSettings(
  settings: AgentSettings, saving: Boolean, onSave: (AgentSettings, () -> Unit) -> Unit,
) {
  var adding by rememberSaveable { mutableStateOf(false) }
  val servers = settings.remoteServers
  SettingsGroup("远程连接") {
    SettingsEntry("添加服务", R.drawable.symbol_settings, "填写远程服务的 HTTPS 地址", enabled = !saving) { adding = true }
  }
  servers.forEach { server ->
    key(server.id) {
      AgentMcpServerSettings(server, saving,
        onUpdate = { updated, done -> onSave(settings.withMcpServers(servers.map { if (it.id == server.id) updated else it }), done) },
        onRemove = { done -> onSave(settings.withMcpServers(servers.filterNot { it.id == server.id }), done) })
    }
  }
  if (servers.isNotEmpty()) Text("在聊天的本轮工具中选择服务。每次发送工具参数前都会请求确认。",
    style = MaterialTheme.typography.bodySmall)
  if (adding) AgentMcpEditor(null, saving, onDismiss = { adding = false }) { server ->
    onSave(settings.withMcpServers(servers + server)) { adding = false }
  }
}

@Composable
private fun AgentMcpServerSettings(
  server: AgentMcpServer, saving: Boolean,
  onUpdate: (AgentMcpServer, () -> Unit) -> Unit, onRemove: (() -> Unit) -> Unit,
) {
  var editing by rememberSaveable { mutableStateOf(false) }
  var removing by rememberSaveable { mutableStateOf(false) }
  var checking by remember(server.endpoint, server.token) { mutableStateOf(false) }
  var result by remember(server.endpoint, server.token) { mutableStateOf<List<String>?>(null) }
  var failure by remember(server.endpoint, server.token) { mutableStateOf(false) }
  val scope = rememberCoroutineScope()
  SettingsGroup(server.name) {
    AgentToggle("允许在本轮工具中使用", server.endpoint, server.enabled, !saving && !checking) {
      onUpdate(server.copy(enabled = it)) {}
    }
    SettingsDivider()
    SettingsEntry("编辑连接", R.drawable.symbol_settings, enabled = !saving && !checking) { editing = true }
    SettingsDivider()
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Text(when {
        checking -> "正在连接并读取工具…"
        failure -> "读取失败，请检查地址、访问令牌和服务状态后重试。"
        result != null -> "最近一次测试成功 · ${result?.size} 个工具"
        else -> "测试连接后可查看服务提供的工具。"
      }, style = MaterialTheme.typography.bodyMedium)
      result?.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
      OutlinedButton(enabled = !checking && !saving, onClick = {
        checking = true
        failure = false
        result = null
        scope.launch {
          try {
            AgentMcp(parseMcpEndpoint(server.endpoint), server.token,
              confirm = { _, _, _ -> false }, reserveCall = {}).use { client ->
              result = client.discover().keys.map { name ->
                if (server.token.isBlank()) name else name.replace(server.token, "•••")
              }
            }
          } catch (cancelled: CancellationException) {
            throw cancelled
          } catch (_: Exception) {
            failure = true
          } finally {
            checking = false
          }
        }
      }) { Text("测试连接") }
    }
    TextButton(modifier = Modifier.padding(horizontal = 12.dp), enabled = !saving && !checking, onClick = { removing = true }) {
      Text("移除服务", color = MaterialTheme.colorScheme.error)
    }
  }
  if (editing) AgentMcpEditor(server, saving, onDismiss = { editing = false }) { updated ->
    onUpdate(updated) { editing = false }
  }
  if (removing) SextantAlertDialog(onDismissRequest = { if (!saving) removing = false },
    title = { Text("移除 ${server.name}？") }, text = { Text("此服务的连接地址和访问令牌将从本机配置中删除。") },
    confirmButton = { TextButton(enabled = !saving, onClick = {
      onRemove { removing = false }
    }) { Text("移除") } },
    dismissButton = { TextButton(enabled = !saving, onClick = { removing = false }) { Text("取消") } })
}

@Composable
private fun AgentMcpEditor(server: AgentMcpServer?, saving: Boolean, onDismiss: () -> Unit, onSave: (AgentMcpServer) -> Unit) {
  var name by rememberSaveable { mutableStateOf(server?.name.orEmpty()) }
  var endpoint by remember { mutableStateOf(server?.endpoint.orEmpty()) }
  val token = rememberTextFieldState(server?.token.orEmpty())
  var validation by remember { mutableStateOf<String?>(null) }
  SettingsActionSheet(if (server == null) "添加 MCP 服务" else "编辑 MCP 服务",
    onDismiss = { if (!saving) onDismiss() }, actionLabel = "保存",
    actionEnabled = endpoint.isNotBlank() && !saving, onAction = {
      val updatedToken = token.text.toString().trim()
      val checked = runCatching {
        val address = parseMcpEndpoint(endpoint.trim())
        require(updatedToken.all { it.code in 33..126 }) { "Bearer 令牌格式无效" }
        address
      }
      validation = checked.exceptionOrNull()?.message
      checked.getOrNull()?.let { address ->
        onSave(AgentMcpServer(server?.id ?: UUID.randomUUID().toString(),
          name.trim().ifBlank { address.host }, address.toString(), updatedToken, server?.enabled ?: false))
      }
    }) {
    OutlinedTextField(name, { if (it.length <= 64) name = it }, Modifier.fillMaxWidth(),
      label = { Text("服务名称（可选）") }, singleLine = true, enabled = !saving)
    OutlinedTextField(endpoint, { if (it.length <= 1024) endpoint = it }, Modifier.fillMaxWidth(),
      label = { Text("HTTPS 地址") }, singleLine = true, enabled = !saving)
    OutlinedSecureTextField(state = token, modifier = Modifier.fillMaxWidth(),
      label = { Text("Bearer 令牌（可选）") }, enabled = !saving,
      inputTransformation = InputTransformation.maxLengthReject(2048))
    validation?.let { Text(it, color = MaterialTheme.colorScheme.error) }
  }
}

@Composable
private fun AgentSkillSettings(
  settings: AgentSettings, saving: Boolean, error: String?,
  onSave: (AgentSettings, () -> Unit) -> Unit, onSkillTaskInChat: (String) -> Unit,
) {
  var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
  var creating by rememberSaveable { mutableStateOf(false) }
  var importing by rememberSaveable { mutableStateOf(false) }
  var removing by rememberSaveable { mutableStateOf(false) }
  val selected = settings.customSkills.firstOrNull { it.id == selectedId }
  SettingsGroup("我的技能") {
    SettingsEntry("创建技能", R.drawable.symbol_school, enabled = !saving) { creating = true }
    SettingsDivider()
    SettingsEntry("让 AI 起草", R.drawable.symbol_chat_bubble, "在对话中描述要复用的流程", enabled = !saving) {
      onSkillTaskInChat("帮我创建一个技能。想复用的流程是：")
    }
    SettingsDivider()
    SettingsEntry("从链接安装", R.drawable.symbol_school, "GitHub SKILL.md 或 skills.sh", enabled = !saving) { importing = true }
    SettingsDivider()
    SettingsEntry("让 AI 帮忙找", R.drawable.symbol_chat_bubble, "在对话中搜索公开技能", enabled = !saving) {
      onSkillTaskInChat("帮我找可以安装的技能。任务是：")
    }
    settings.customSkills.forEach { skill ->
      SettingsDivider()
      SettingsEntry(skill.content.name, R.drawable.symbol_school, skill.content.description,
        status = if (skill.enabled) "已启用" else "已停用", enabled = !saving) { selectedId = skill.id }
    }
  }
  if (importing) AgentSkillImportSheet("", settings.customSkills, saving, error,
    onDismiss = { importing = false },
    onInstall = { skill -> onSave(settings.copy(customSkills = settings.customSkills + skill)) { importing = false } })
  if (creating || selected != null) {
    AgentSkillEditor(
      title = if (creating) "创建技能" else "编辑技能",
      initialContent = selected?.content, initiallyEnabled = selected?.enabled ?: true, saving = saving, error = error,
      onDismiss = { if (!saving) { creating = false; selectedId = null } },
      onRemove = if (selected != null) ({ removing = true }) else null,
      sourceUrl = selected?.sourceUrl,
      onSave = { content, enabled ->
        val updated = if (selected == null) {
          settings.customSkills + AgentCustomSkill(UUID.randomUUID().toString(), content, enabled)
        } else {
          settings.customSkills.map { if (it.id == selected.id) it.copy(content = content, enabled = enabled) else it }
        }
        onSave(settings.copy(customSkills = updated)) { creating = false; selectedId = null }
      },
    )
  }
  if (removing && selected != null) SextantAlertDialog(
    onDismissRequest = { if (!saving) removing = false },
    title = { Text("移除 ${selected.content.name}？") },
    text = { Text("这个技能将从技能库和助手的可用技能中移除。") },
    confirmButton = { TextButton(enabled = !saving, onClick = {
      onSave(settings.copy(customSkills = settings.customSkills.filterNot { it.id == selected.id })) {
        removing = false
        selectedId = null
      }
    }) { Text("移除") } },
    dismissButton = { TextButton(enabled = !saving, onClick = { removing = false }) { Text("取消") } },
  )
}

@Composable
internal fun AgentSkillEditor(
  title: String, initialContent: AgentSkillContent?, initiallyEnabled: Boolean, saving: Boolean, error: String?,
  onDismiss: () -> Unit, onRemove: (() -> Unit)? = null, sourceUrl: String? = null, actionLabel: String = "保存",
  onSave: (AgentSkillContent, Boolean) -> Unit,
) {
  var name by rememberSaveable(initialContent) { mutableStateOf(initialContent?.name.orEmpty()) }
  var description by rememberSaveable(initialContent) { mutableStateOf(initialContent?.description.orEmpty()) }
  var instructions by rememberSaveable(initialContent) { mutableStateOf(initialContent?.instructions.orEmpty()) }
  var enabled by rememberSaveable(initiallyEnabled) { mutableStateOf(initiallyEnabled) }
  val content = AgentSkillContent(name, description, instructions)
  SettingsActionSheet(title, onDismiss, actionLabel = actionLabel, actionEnabled = !saving && content.valid,
    onAction = { onSave(content.trimmed(), enabled) }) {
    sourceUrl?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    OutlinedTextField(name, { if (it.length <= 64) name = it }, Modifier.fillMaxWidth(),
      label = { Text("名称") }, singleLine = true, enabled = !saving)
    OutlinedTextField(description, { if (it.length <= 240) description = it }, Modifier.fillMaxWidth(),
      label = { Text("用途") }, minLines = 2, maxLines = 3, enabled = !saving)
    OutlinedTextField(instructions, { if (it.length <= AgentSkillContent.MAX_INSTRUCTIONS) instructions = it }, Modifier.fillMaxWidth(),
      label = { Text("指令（Markdown）") }, minLines = 5, maxLines = 12, enabled = !saving)
    AgentToggle("启用技能", "助手可按用途选用，你也可以在本轮引用", enabled, !saving) { enabled = it }
    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    if (onRemove != null) TextButton(enabled = !saving, onClick = onRemove) {
      Text("移除技能", color = MaterialTheme.colorScheme.error)
    }
  }
}

@Composable
internal fun AgentTurnOptions(
  settings: AgentSettings, skillIds: List<String>, mcpServerIds: List<String>,
  onSkill: (String, Boolean) -> Unit, onMcp: (String, Boolean) -> Unit,
  onDismiss: () -> Unit, onManage: () -> Unit,
) {
  SettingsActionSheet("本轮工具", onDismiss, actionLabel = "完成", onAction = onDismiss) {
    SettingsGroup("本轮引用的技能") {
      if (settings.enabledSkills.isEmpty()) {
        Text("可在助手设置中创建和启用技能", Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall)
      }
      settings.enabledSkills.forEachIndexed { index, skill ->
      if (index > 0) SettingsDivider()
        AgentToggle(skill.content.name, skill.content.description, skill.id in skillIds, enabled = true) { onSkill(skill.id, it) }
      }
    }
    SettingsGroup("远程工具") {
      val servers = settings.remoteServers.filter { it.enabled }
      if (servers.isEmpty()) {
        Text("请先在助手设置中启用 MCP 服务", Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall)
      }
      servers.forEachIndexed { index, server ->
        if (index > 0) SettingsDivider()
        AgentToggle(server.name, server.endpoint, server.id in mcpServerIds, enabled = true) { onMcp(server.id, it) }
      }
    }
    TextButton(onClick = onManage) { Text("打开助手设置") }
  }
}
