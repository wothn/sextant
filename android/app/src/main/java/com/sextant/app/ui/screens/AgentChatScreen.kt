package com.sextant.app.ui.screens

import android.Manifest
import android.content.ClipData
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.background
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.PickVisualMediaRequest
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.markdownTypography
import com.mikepenz.markdown.model.rememberMarkdownState
import com.sextant.app.R
import com.sextant.app.ui.components.SymbolIcon
import com.sextant.app.ui.components.SextantPageContent
import com.sextant.app.agent.AgentCoordinator
import com.sextant.app.agent.AgentSpeech
import com.sextant.app.agent.AgentSpeechException
import com.sextant.app.agent.parseMcpEndpoint
import com.sextant.app.data.*
import com.sextant.app.ui.components.LocalSnackbarHostState
import com.sextant.app.ui.components.SextantAlertDialog
import com.sextant.app.ui.components.limitBottomSheetHeight
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AgentChatScreen(coordinator: AgentCoordinator, repository: SextantRepository, sharedItem: android.content.Intent?, consumeShare: (android.content.Intent) -> Unit, onBack: () -> Unit) {
  val calendarRequest by com.sextant.app.agent.CalendarAccess.request.collectAsState()
  val calendarPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
    calendarRequest?.complete(com.sextant.app.agent.CalendarAccess.permissions.all { result[it] == true })
  }
  LaunchedEffect(calendarRequest) {
    if (calendarRequest != null) calendarPermission.launch(com.sextant.app.agent.CalendarAccess.permissions)
  }
  val conversation by coordinator.state.collectAsState()
  val commandError by coordinator.error.collectAsState()
  val ready by coordinator.ready.collectAsState()
  val conversationId by coordinator.conversationId.collectAsState()
  val history by coordinator.history.collectAsState()
  var input by rememberSaveable(conversationId) { mutableStateOf("") }
  var pendingImages by rememberSaveable(conversationId) { mutableStateOf(emptyList<String>()) }
  var pendingDocuments by rememberSaveable(conversationId, stateSaver = documentListSaver) { mutableStateOf(emptyList()) }
  var attachmentError by remember(conversationId) { mutableStateOf<String?>(null) }
  var preparingAttachment by remember { mutableStateOf<String?>(null) }
  var showAttachments by remember { mutableStateOf(false) }
  var showWorkspace by rememberSaveable(conversationId) { mutableStateOf(false) }
  var showSkills by rememberSaveable(conversationId) { mutableStateOf(false) }
  var skill by rememberSaveable(conversationId) { mutableStateOf(AgentSkill.NONE) }
  var useMcp by rememberSaveable(conversationId) { mutableStateOf(false) }
  val mcpRequest by coordinator.mcpApproval.request.collectAsState()
  val workspaceFiles = remember(conversation.messages) {
    conversation.messages.flatMap { it.documents }.filter { it.localAnalysis }.distinctBy { it.id }
  }
  val scope = rememberCoroutineScope()
  val snackbarHost = LocalSnackbarHostState.current
  val speech = rememberAgentSpeech(coordinator.settings, conversationId)
  val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(AgentImageStore.MAX_IMAGES)) { uris ->
    if (uris.isNotEmpty()) {
      if (pendingImages.size + uris.size > AgentImageStore.MAX_IMAGES) attachmentError = "每条消息最多4张图片"
      else scope.launch {
        val targetId = conversationId
        val imported = mutableListOf<String>()
        var retained = false
        preparingAttachment = "正在准备图片…"
        attachmentError = null
        try {
          uris.forEach { imported += coordinator.images.import(it) }
          if (targetId == coordinator.conversationId.value) {
            pendingImages = pendingImages + imported
            retained = true
          }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) { attachmentError = error.message ?: "图片读取失败，请重新选择" }
        finally {
          if (!retained) withContext(NonCancellable) { imported.forEach { coordinator.images.removePending(it) } }
          preparingAttachment = null
        }
      }
    }
  }
  val documentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
    if (uris.isEmpty()) return@rememberLauncherForActivityResult
    if (pendingDocuments.size + uris.size > AgentDocumentStore.MAX_FILES) {
      attachmentError = "每条消息最多4个文件"
    } else scope.launch {
      val targetId = conversationId
      val imported = mutableListOf<AgentDocument>()
      var retained = false
      preparingAttachment = "正在准备文件…"
      attachmentError = null
      try {
        uris.forEach { imported += coordinator.documents.import(it) }
        if (targetId == coordinator.conversationId.value) {
          pendingDocuments += imported
          retained = true
        }
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (error: IllegalArgumentException) {
        attachmentError = error.message ?: "文件无法读取，请重新选择"
      } catch (_: Exception) {
        attachmentError = "文件无法读取，请重新选择"
      } finally {
        if (!retained) withContext(NonCancellable) { imported.forEach { coordinator.documents.removePending(it.id) } }
        preparingAttachment = null
      }
    }
  }
  val importing = preparingAttachment != null || sharedItem != null
  val reportPreview = rememberAgentReports(conversation.messages, onReuse = if (!conversation.running && !importing &&
    pendingDocuments.size < AgentDocumentStore.MAX_FILES) { report, selected ->
    scope.launch {
      val target = conversationId
      var document: AgentDocument? = null
      var retained = false
      preparingAttachment = "正在准备报告…"
      try {
        document = coordinator.documents.copyReport(report)
        if (target == coordinator.conversationId.value) {
          pendingDocuments += document
          if (selected.isNotEmpty()) {
            val prompt = "请读取这份对账表。只为我选中的数据行 ${selected.joinToString { (it - 1).toString() }} 生成待确认的新增记账草稿（表头不计）。"
            input = if (input.isBlank()) prompt else "$input\n$prompt"
          }
          retained = true
        }
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (_: Exception) {
        attachmentError = "无法把报告加入消息"
      } finally {
        if (!retained) document?.let { withContext(NonCancellable) { coordinator.documents.removePending(it.id) } }
        preparingAttachment = null
      }
    }
  } else null)
  var showSettings by rememberSaveable { mutableStateOf(false) }
  var showModelMenu by remember { mutableStateOf(false) }
  var settings by remember { mutableStateOf(AgentSettings()) }
  var settingsLoaded by remember { mutableStateOf(false) }
  var savingSettings by remember { mutableStateOf(false) }
  var settingsError by remember { mutableStateOf<String?>(null) }
  LaunchedEffect(coordinator) {
    try {
      settings = coordinator.settings.read()
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (_: Exception) {
      settingsError = "读取连接配置失败，请重新填写 API Key。"
    }
    settingsLoaded = true
  }
  fun saveSettings(updated: AgentSettings, onSaved: () -> Unit = {}) {
    savingSettings = true
    settingsError = null
    scope.launch {
      try {
        coordinator.settings.save(updated)
        settings = updated
        onSaved()
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (_: Exception) {
        settingsError = "保存失败，请重试"
      } finally {
        savingSettings = false
      }
    }
  }
  var showHistory by rememberSaveable { mutableStateOf(false) }
  val traceByRun = remember(conversation.trace) { conversation.trace.groupBy { it.runId } }
  val messages = remember(conversation.messages) { agentVisibleMessages(conversation.messages) }
  val answersByRun = remember(messages) {
    messages.filter { it.role == "assistant" && it.runId != null }.groupBy { it.runId }
  }
  val draftsByMessage = remember(messages, conversation.drafts) { agentDraftsByMessage(messages, conversation.drafts) }
  val lastUserMessage = messages.lastOrNull { it.role == "user" }
  var editingMessageId by rememberSaveable(conversationId) { mutableStateOf<String?>(null) }
  var revisedText by rememberSaveable(conversationId) { mutableStateOf("") }
  val editingMessage = lastUserMessage?.takeIf { it.id == editingMessageId && !conversation.running }
  LaunchedEffect(sharedItem, ready, conversationId, preparingAttachment) {
    val item = sharedItem ?: return@LaunchedEffect
    if (!ready || preparingAttachment != null) return@LaunchedEffect
    editingMessageId = null
    attachmentError = null
    try {
      val uri = item.data
      if (uri != null) {
        require(pendingImages.size < AgentImageStore.MAX_IMAGES) { "每条消息最多4张图片" }
        val id = coordinator.images.import(uri)
        if (conversationId != coordinator.conversationId.value) {
          withContext(NonCancellable) { coordinator.images.removePending(id) }
          return@LaunchedEffect
        }
        pendingImages += id
      }
      val sharedText = item.getStringExtra(android.content.Intent.EXTRA_TEXT).orEmpty()
      if (sharedText.isNotBlank()) input = listOf(input, sharedText).filter { it.isNotBlank() }.joinToString("\n")
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (error: Exception) {
      attachmentError = error.message ?: "分享内容读取失败"
    }
    consumeShare(item)
  }
  val editing = editingMessage != null
  val closeEditing = {
    coordinator.dismissError()
    editingMessageId = null
  }
  val runInterrupted = conversation.status in setOf("interrupted", "cancelled", "failed")
  val streamedPrefix = remember(conversationId, conversation.runId) { mutableStateOf<String?>(null) }
  val chatScroll = rememberAgentChatScrollState(conversationId)
  val list = chatScroll.list
  var ledger by remember { mutableStateOf(AppState()) }
  LaunchedEffect(conversation.drafts, ready) {
    if (ready && conversation.drafts.any { it.status != "superseded" }) ledger = repository.loadState(projection = StateProjection.Settings)
  }
  val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
  Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
    Row(Modifier.widthIn(max = 760.dp).fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
      IconButton(onClick = onBack) { SymbolIcon(R.drawable.symbol_arrow_back, "返回") }
      Text("账本助手", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
      IconButton(onClick = { showHistory = true }, enabled = ready && !importing) { SymbolIcon(R.drawable.symbol_history, "对话历史") }
      IconButton(onClick = { coordinator.newConversation(discardDocuments = pendingDocuments.map { it.id }) }, enabled = ready && !conversation.running && !importing) {
        SymbolIcon(R.drawable.symbol_add_comment, "新对话")
      }
      IconButton(onClick = { showSettings = true }, enabled = settingsLoaded && !savingSettings) { SymbolIcon(R.drawable.symbol_settings, "连接 DeepSeek") }
    }
    HorizontalDivider()
    Box(Modifier.weight(1f).widthIn(max = 760.dp).fillMaxWidth()) {
    // Keep the reading position anchored to the top of the visible message as its text grows.
    LazyColumn(Modifier.fillMaxSize().nestedScroll(chatScroll.userScroll), state = list,
      contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.Bottom)) {
      messages.forEach { message ->
        val answerKey = if (message.runId != null && answersByRun[message.runId]?.lastOrNull()?.id == message.id) {
          "answer-${message.runId}"
        } else message.id
        item(key = answerKey) {
          Column {
            if (message.role == "user") {
              val canEdit = message.id == lastUserMessage?.id && ready && !conversation.running
              AgentUserMessage(
                message, coordinator.images,
                onEdit = if (canEdit) ({
                  revisedText = message.text
                  editingMessageId = message.id
                }) else null,
              )
            } else {
              val prefix = if (message.runId == conversation.runId && answersByRun[message.runId]?.lastOrNull()?.id == message.id)
                streamedPrefix.value else null
              if (prefix != null && prefix != message.text && message.text.startsWith(prefix)) {
                AgentStreamingText(message.text, streamedPrefix, finishing = true)
              } else AgentMessageItem(message, coordinator.images)
            }
            if (message.details.isNotEmpty()) AgentDetailLinks(message.details, repository)
            message.reports.forEachIndexed { index, report ->
              TextButton(onClick = { reportPreview(message.id, index) }) {
                SymbolIcon(R.drawable.symbol_download, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("预览 ${report.format.label}" + if (report.rowCount > 0) " · ${report.rowCount} 行" else "")
              }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
              if (message.role == "assistant" && message.text.isNotBlank()) {
                val speaking = speech.activeMessageId == message.id
                IconButton(onClick = { speech.toggle(message) }, modifier = Modifier.size(32.dp)) {
                  SymbolIcon(if (speaking) R.drawable.symbol_stop else R.drawable.symbol_volume_up,
                    contentDescription = if (speaking) "停止朗读" else "朗读回复",
                    modifier = Modifier.size(16.dp),
                    tint = if (speaking) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
              }
              if (message.sources.isNotEmpty()) AgentSources(message.sources)
            }
          }
        }
        if (message.role == "user" && message.runId != null) {
          val entries = traceByRun[message.runId].orEmpty()
          val running = conversation.running && conversation.runId == message.runId
          if (entries.isNotEmpty() || running) {
            item(key = "process-${message.id}") {
              AgentProcess(message.runId, entries, running,
                status = if (conversation.runId == message.runId) conversation.status else when {
                  entries.any { it.status == "interrupted" } -> "interrupted"
                  entries.any { it.status == "cancelled" } -> "cancelled"
                  entries.lastOrNull()?.status == "failed" -> "failed"
                  else -> "completed"
                },
                activity = if (running) conversation.activity else "",
                chatScroll = chatScroll,
              )
            }
            val interrupted = !running && message.runId !in answersByRun &&
              (conversation.runId != message.runId || runInterrupted)
            val output = if (running || interrupted) agentStreamPreview(entries, running) else ""
            if (output.isNotBlank() && message.runId !in answersByRun) item(key = "answer-${message.runId}") {
              if (running) AgentStreamingText(output, streamedPrefix, finishing = false)
              else AgentPreviewText(output)
            }
          }
          entries.filter { it.title in setOf("create_calendar_event", "set_clock_alarm") && it.status == "completed" }
            .asReversed().forEach { entry ->
              item(key = "device-${entry.id}") {
                OutlinedCard { Text(entry.summary, Modifier.padding(16.dp)) }
              }
            }
        }
        draftItems(draftsByMessage[message.id].orEmpty(), ledger, !conversation.running, coordinator)
      }
      draftItems(draftsByMessage[null].orEmpty(), ledger, !conversation.running, coordinator)
      if (conversation.status == "failed") item(key = "chat-status") {
        Text(conversation.error ?: conversation.activity, color = MaterialTheme.colorScheme.error)
      }
      commandError?.let { error -> item(key = "chat-command-error") {
        Text(error, color = MaterialTheme.colorScheme.error)
        TextButton(onClick = coordinator::dismissError) { Text("知道了") }
      } }
      item(key = "chat-bottom-anchor") { Spacer(Modifier.height(1.dp)) }
    }
    if (ready && input.isBlank() && pendingImages.isEmpty() && pendingDocuments.isEmpty() && messages.isEmpty() && !conversation.running && commandError == null && conversation.error == null && conversation.drafts.isEmpty()) {
      Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
        SymbolIcon(R.drawable.symbol_chat_bubble, null, tint = MaterialTheme.colorScheme.primary)
        Text("想从哪笔账聊起？", Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.titleLarge)
        AssistChip(onClick = { input = "这个月的钱主要花在哪些地方？" }, label = { Text("看看本月开支") })
      }
    }
    if (!chatScroll.following) {
      SmallFloatingActionButton(
        onClick = chatScroll::requestBottom,
        modifier = Modifier.align(Alignment.BottomEnd).padding(end = 20.dp, bottom = 12.dp),
        containerColor = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
      ) {
        SymbolIcon(R.drawable.symbol_arrow_downward, contentDescription = "回到底部")
      }
    }
    if (editing) {
      Box(Modifier.matchParentSize().background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.32f))
        .pointerInput(Unit) { detectTapGestures(onTap = {}) })
    }
    }
    SextantPageContent(
      targetState = editing,
      depth = { if (it) 1 else 0 },
      backTarget = false,
      onBack = closeEditing,
    ) { visibleEditing ->
      val composerFocus = remember { FocusRequester() }
      if (visibleEditing && editing) LaunchedEffect(Unit) { composerFocus.requestFocus() }
      val hasInput = if (visibleEditing && editingMessage != null) {
        revisedText.isNotBlank() || editingMessage.images.isNotEmpty() || editingMessage.documents.isNotEmpty()
      } else input.isNotBlank() || pendingImages.isNotEmpty() || pendingDocuments.isNotEmpty()
      Column(horizontalAlignment = Alignment.CenterHorizontally) {
        if (!visibleEditing && pendingImages.isNotEmpty()) Box(Modifier.padding(horizontal = 20.dp)) {
          AgentMessageImages(pendingImages, coordinator.images, onRemove = if (conversation.running || importing) null else { id ->
            pendingImages = pendingImages - id
            coordinator.discardPendingImage(id)
          })
        }
        if (!visibleEditing && pendingDocuments.isNotEmpty()) Column(Modifier.padding(horizontal = 20.dp)) {
          pendingDocuments.forEach { document ->
            AgentDocumentRow(document, onModeChange = if (conversation.running || importing || !document.supportsLocalAnalysis) null else { local ->
              pendingDocuments = pendingDocuments.map {
                if (it.id == document.id) it.copy(localAnalysis = local) else it
              }
            }, onRemove = if (conversation.running || importing) null else {
              {
                pendingDocuments = pendingDocuments.filterNot { it.id == document.id }
                coordinator.discardPendingDocument(document.id)
              }
            })
          }
        }
        if (!visibleEditing && skill != AgentSkill.NONE) {
          TextButton(onClick = { showSkills = true }, enabled = !conversation.running) {
            Text(skill.label)
          }
        }
        if (!visibleEditing && useMcp) {
          TextButton(onClick = { useMcp = false }, enabled = !conversation.running) { Text("本轮远程 MCP 已启用 · 移除") }
        }
        if (!visibleEditing && (importing || attachmentError != null)) Text(attachmentError ?: preparingAttachment ?: "正在接收分享…",
          modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall,
          color = if (attachmentError != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        Surface(
          modifier = Modifier.widthIn(max = 760.dp).fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
          shape = MaterialTheme.shapes.extraLarge,
          color = MaterialTheme.colorScheme.surfaceContainer,
        ) {
          Column(Modifier.padding(4.dp)) {
            if (visibleEditing) {
              Row(Modifier.fillMaxWidth().padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("正在修改输入", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                IconButton(onClick = closeEditing) { SymbolIcon(R.drawable.symbol_close, "关闭编辑") }
              }
              commandError?.let { Text(it, Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.error) }
            }
            TextField(value = if (visibleEditing) revisedText else input, onValueChange = {
              if (it.length <= 6000) {
                if (visibleEditing) revisedText = it else input = it
              }
            },
              modifier = Modifier.fillMaxWidth().focusRequester(composerFocus), placeholder = { Text(if (visibleEditing || (pendingImages.isEmpty() && pendingDocuments.isEmpty()))
                "说说想记或想了解的…" else "补充说明，或直接发送附件") },
              colors = TextFieldDefaults.colors(
                focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                disabledContainerColor = Color.Transparent, focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent, disabledIndicatorColor = Color.Transparent,
              ),
              maxLines = 5, enabled = ready && !conversation.running)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
              Box {
                IconButton(modifier = Modifier.size(48.dp),
                  enabled = ready && !conversation.running && !importing && !visibleEditing, onClick = { showAttachments = true }) {
                  SymbolIcon(R.drawable.symbol_attach_file, "添加附件")
                }
                DropdownMenu(expanded = showAttachments && visibleEditing == editing, onDismissRequest = { showAttachments = false }) {
                  DropdownMenuItem(text = { Text("添加图片") }, leadingIcon = { SymbolIcon(R.drawable.symbol_add_photo_alternate, null) },
                    enabled = pendingImages.size < AgentImageStore.MAX_IMAGES, onClick = {
                      showAttachments = false
                      picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    })
                  DropdownMenuItem(text = { Text("添加文件") }, leadingIcon = { SymbolIcon(R.drawable.symbol_attach_file, null) },
                    enabled = pendingDocuments.size < AgentDocumentStore.MAX_FILES, onClick = {
                      showAttachments = false
                      documentPicker.launch(arrayOf("*/*"))
                    })
                  DropdownMenuItem(text = { Text("从对话工作区选择") }, enabled = workspaceFiles.isNotEmpty(),
                    onClick = { showAttachments = false; showWorkspace = true })
                  DropdownMenuItem(text = { Text("选择 Skill") },
                    onClick = { showAttachments = false; showSkills = true })
                  if (settings.mcpEndpoint.isNotBlank()) {
                    DropdownMenuItem(text = { Text("启用本轮远程 MCP") }, enabled = !useMcp,
                      onClick = { showAttachments = false; useMcp = true })
                  }
                }
              }
              Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                TextButton(
                  onClick = { showModelMenu = true },
                  enabled = settingsLoaded && !savingSettings && !conversation.running,
                  contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                ) {
                  Text(settings.model, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
              }
              if (showModelMenu && visibleEditing == editing) {
                ModalBottomSheet(onDismissRequest = { showModelMenu = false },
                  modifier = Modifier.limitBottomSheetHeight(),
                  sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
                  Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(start = 24.dp, end = 24.dp, bottom = 24.dp)) {
                    Text("选择模型", style = MaterialTheme.typography.titleLarge)
                    Spacer(Modifier.height(8.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                      (agentModelPresets + listOfNotNull(settings.savedCustomModel())).forEach { model ->
                        AgentModelOption(model, model == settings.model, !savingSettings, Modifier.fillMaxWidth()) {
                          if (model != settings.model) {
                            saveSettings(settings.copy(model = model, customModel = settings.savedCustomModel()))
                          }
                        }
                      }
                    }
                    Spacer(Modifier.height(16.dp))
                    Text("推理强度", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                      AgentReasoning.entries.forEach { reasoning ->
                        AgentModelOption(reasoning.displayName(), reasoning == settings.reasoning, !savingSettings) {
                          if (reasoning != settings.reasoning) saveSettings(settings.copy(reasoning = reasoning))
                        }
                      }
                    }
                    Spacer(Modifier.height(16.dp))
                    Text("联网方式", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                      AgentWebMode.entries.forEach { mode ->
                        val label = if (mode == AgentWebMode.BUILT_IN) "内置联网" else "搜索与抓取"
                        AgentModelOption(label, mode == settings.webMode, !savingSettings) {
                          if (mode != settings.webMode) saveSettings(settings.copy(webMode = mode))
                        }
                      }
                    }
                    Text("内置联网仅适用于 deepseek-flash。使用独立搜索与抓取时，DeepSeek 会按成功请求额外收取 API 费用。",
                      style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                  }
                }
              }
              if (conversation.running || hasInput) {
                FilledIconButton(modifier = Modifier.size(48.dp),
                  enabled = ready && (conversation.running || (!importing && !savingSettings)), onClick = {
                    if (conversation.running) coordinator.stop()
                    else {
                      chatScroll.requestBottom()
                      if (Build.VERSION.SDK_INT >= 33) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                      if (visibleEditing && editingMessage != null) {
                        coordinator.editLastMessage(conversationId, editingMessage.id, revisedText) { editingMessageId = null }
                      } else coordinator.send(input, pendingImages, pendingDocuments, skill = skill, useMcp = useMcp) {
                        input = ""
                        pendingImages = emptyList()
                        pendingDocuments = emptyList()
                        skill = AgentSkill.NONE
                        useMcp = false
                        attachmentError = null
                      }
                    }
                  }) {
                  SymbolIcon(if (conversation.running) R.drawable.symbol_stop else R.drawable.symbol_send,
                    contentDescription = when {
                      conversation.running -> "停止任务"
                      visibleEditing -> "重新发送"
                      else -> "发送"
                    })
                }
              } else {
                Spacer(Modifier.width(48.dp))
              }
            }
          }
        }
      }
    }
  }
  if (!showSettings) settingsError?.let { message ->
    LaunchedEffect(message) {
      snackbarHost.showSnackbar(message)
      if (settingsError == message) settingsError = null
    }
  }
  if (showSettings) AgentConnectionDialog(settings, savingSettings, settingsError,
    onDismiss = { showSettings = false },
    onSave = { updated -> saveSettings(updated) { showSettings = false } })
  if (showWorkspace) {
    SextantAlertDialog(onDismissRequest = { showWorkspace = false }, title = { Text("对话工作区") },
      text = {
        Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
          workspaceFiles.forEach { file ->
            val selected = pendingDocuments.any { it.id == file.id }
            TextButton(enabled = !conversation.running && !importing &&
              (selected || pendingDocuments.size < AgentDocumentStore.MAX_FILES), onClick = {
              pendingDocuments = if (selected) pendingDocuments.filterNot { it.id == file.id } else pendingDocuments + file
            }) { Text(if (selected) "已选 · ${file.name}" else file.name) }
          }
        }
      }, confirmButton = { TextButton(onClick = { showWorkspace = false }) { Text("完成") } })
  }
  if (showSkills) {
    SextantAlertDialog(onDismissRequest = { showSkills = false }, title = { Text("选择 Skill") },
      text = {
        Column {
          AgentSkill.entries.forEach { option ->
            TextButton(onClick = { skill = option; showSkills = false }) {
              Text(if (option == skill) "已选 · ${option.label}" else option.label)
            }
          }
        }
      }, confirmButton = { TextButton(onClick = { showSkills = false }) { Text("关闭") } })
  }
  mcpRequest?.let { request ->
    SextantAlertDialog(onDismissRequest = { request.decide(false) }, title = { Text("执行远程工具？") },
      text = {
        Column(Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState()),
          verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(request.destination)
          Text(request.tool, style = MaterialTheme.typography.titleSmall)
          SelectionContainer { Text(request.arguments, style = MaterialTheme.typography.bodySmall) }
        }
      },
      confirmButton = { TextButton(onClick = { request.decide(true) }) { Text("发送并执行") } },
      dismissButton = { TextButton(onClick = { request.decide(false) }) { Text("拒绝") } })
  }
  if (showHistory) AgentHistorySheet(history, conversationId, conversation.running,
    onDismiss = { showHistory = false },
    onSelect = { id -> coordinator.openConversation(id, discardDocuments = pendingDocuments.map { it.id }) { showHistory = false } })
}

private val documentListSaver = Saver<List<AgentDocument>, String>(
  save = { Json.encodeToString(it) }, restore = { Json.decodeFromString<List<AgentDocument>>(it) },
)

@Composable
private fun AgentDocumentRow(document: AgentDocument, onModeChange: ((Boolean) -> Unit)? = null, onRemove: (() -> Unit)? = null) {
  var showMode by remember(document.id) { mutableStateOf(false) }
  Row(Modifier.fillMaxWidth().heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    SymbolIcon(R.drawable.symbol_attach_file, null, Modifier.size(18.dp))
    Column(Modifier.weight(1f)) {
      Text(document.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
      if (onModeChange != null) {
        Box {
          TextButton(onClick = { showMode = true }, contentPadding = PaddingValues(horizontal = 4.dp)) {
            Text(if (document.localAnalysis) "设备端分析" else "发送时上传至 DeepSeek",
              style = MaterialTheme.typography.labelSmall)
            SymbolIcon(R.drawable.symbol_expand_more, "更改处理方式", Modifier.size(16.dp))
          }
          DropdownMenu(expanded = showMode, onDismissRequest = { showMode = false }) {
            DropdownMenuItem(text = { Text("设备端分析") },
              onClick = { showMode = false; onModeChange(true) })
            DropdownMenuItem(text = { Text("发送时上传至 DeepSeek") },
              onClick = { showMode = false; onModeChange(false) })
          }
        }
      } else if (onRemove != null) {
        Text(if (document.localAnalysis) "设备端分析" else "发送时上传至 DeepSeek",
          style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    }
    if (onRemove != null) IconButton(onClick = onRemove) { SymbolIcon(R.drawable.symbol_close, "移除 ${document.name}") }
  }
}

@Composable
private fun rememberAgentSpeech(settings: AgentSettingsStore, conversationId: String?): AgentSpeechControls {
  val context = LocalContext.current.applicationContext
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  val scope = rememberCoroutineScope()
  val snackbar = LocalSnackbarHostState.current
  val controls = remember(context, settings, snackbar) {
    AgentSpeechControls(AgentSpeech(context, settings), scope, snackbar)
  }
  DisposableEffect(lifecycle, conversationId, controls) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_STOP) controls.stop()
    }
    lifecycle.addObserver(observer)
    onDispose {
      lifecycle.removeObserver(observer)
      controls.stop()
    }
  }
  return controls
}

private class AgentSpeechControls(
  private val speech: AgentSpeech,
  private val scope: CoroutineScope,
  private val snackbar: SnackbarHostState,
) {
  var activeMessageId by mutableStateOf<String?>(null)
    private set
  private var playback: Job? = null
  private val playbackLock = Mutex()

  fun toggle(message: AgentMessage) {
    val wasActive = activeMessageId == message.id
    stop()
    if (wasActive) return

    activeMessageId = message.id
    playback = scope.launch(start = CoroutineStart.LAZY) {
      try {
        playbackLock.withLock { speech.readAloud(message.text) }
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (error: Exception) {
        val feedback = (error as? AgentSpeechException)?.message ?: "朗读失败，请检查网络后重试"
        scope.launch { snackbar.showSnackbar(feedback) }
      } finally {
        if (playback === coroutineContext.job) {
          activeMessageId = null
          playback = null
        }
      }
    }
    playback?.start()
  }

  fun stop() {
    activeMessageId = null
    playback?.cancel()
  }
}

@Composable
private fun AgentUserMessage(
  message: AgentMessage,
  images: AgentImageStore,
  onEdit: (() -> Unit)?,
) {
  val clipboard = LocalClipboard.current
  val scope = rememberCoroutineScope()
  var showMenu by remember { mutableStateOf(false) }
  val hasActions = message.text.isNotBlank() || onEdit != null
  BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
    val bubbleWidth = maxWidth * 0.85f
    val interaction = if (hasActions) Modifier
      .pointerInput(message.id) { detectTapGestures(onLongPress = { showMenu = true }) }
      .semantics { onLongClick(label = "消息操作") { showMenu = true; true } } else Modifier
    Box(Modifier.widthIn(max = bubbleWidth)) {
      Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = interaction) {
        AgentMessageContent(message, images, Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
      }
      DropdownMenu(expanded = showMenu && hasActions, onDismissRequest = { showMenu = false }) {
        if (message.text.isNotBlank()) DropdownMenuItem(text = { Text("复制") }, onClick = {
          showMenu = false
          scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("消息", message.text))) }
        })
        if (onEdit != null) DropdownMenuItem(text = { Text("编辑") }, onClick = {
          showMenu = false
          onEdit()
        })
      }
    }
  }
}

@Composable
private fun AgentMessageItem(message: AgentMessage, images: AgentImageStore) {
  AgentMessageContent(message, images, Modifier.fillMaxWidth().padding(vertical = 4.dp))
}

@Composable
private fun AgentStreamingText(text: String, prefix: MutableState<String?>, finishing: Boolean) {
  val target by rememberUpdatedState(text)
  val visible = prefix.value.orEmpty().takeIf { text.startsWith(it) }.orEmpty()
  LaunchedEffect(prefix, visible != text, finishing) {
    if (visible == text) return@LaunchedEffect
    if (prefix.value == null) prefix.value = ""
    var lastFrame = withFrameNanos { it }
    var credit = 1.0
    while (prefix.value != target) {
      withFrameNanos { now ->
        val current = target
        val start = prefix.value.orEmpty().takeIf { current.startsWith(it) }?.length ?: 0
        val remaining = current.length - start
        val rate = if (finishing) maxOf(100.0, remaining * 5.0) else maxOf(30.0, remaining * 2.0)
        credit += rate * (now - lastFrame).coerceAtMost(32_000_000L) / 1e9
        lastFrame = now
        var end = start + credit.toInt().coerceAtMost(remaining)
        credit -= credit.toInt()
        if (end > start && end < current.length && current[end - 1].isHighSurrogate() && current[end].isLowSurrogate()) end++
        if (end != start || prefix.value == null || !current.startsWith(prefix.value.orEmpty())) {
          prefix.value = current.substring(0, end)
        }
      }
    }
  }
  AgentPreviewText(visible)
}

@Composable
private fun AgentPreviewText(text: String) {
  Text(text, Modifier.fillMaxWidth().padding(vertical = 4.dp), style = MaterialTheme.typography.bodyLarge)
}

@Composable
private fun AgentMessageContent(message: AgentMessage, images: AgentImageStore, modifier: Modifier) {
  Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
    if (message.images.isNotEmpty()) AgentMessageImages(message.images, images)
    message.documents.forEach { AgentDocumentRow(it) }
    if (message.text.isNotBlank() && message.role == "user") {
      Text(message.text, style = MaterialTheme.typography.bodyLarge)
    } else if (message.text.isNotBlank()) SelectionContainer {
      Markdown(
        // Restoring a list offset against an empty, asynchronously parsed answer makes
        // LazyColumn clamp that offset to a different message before the text appears.
        markdownState = rememberMarkdownState(message.text, retainState = true, immediate = true),
        modifier = Modifier.fillMaxWidth(),
        typography = markdownTypography(
          h1 = MaterialTheme.typography.headlineSmall,
          h2 = MaterialTheme.typography.titleLarge,
          h3 = MaterialTheme.typography.titleMedium,
          h4 = MaterialTheme.typography.titleSmall,
          h5 = MaterialTheme.typography.titleSmall,
          h6 = MaterialTheme.typography.titleSmall,
        ),
        error = { Text(message.text, style = MaterialTheme.typography.bodyLarge) },
      )
    }
  }
}

@Composable
private fun AgentModelOption(label: String, selected: Boolean, enabled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  Surface(
    selected = selected,
    onClick = onClick,
    modifier = modifier,
    enabled = enabled,
    shape = MaterialTheme.shapes.medium,
    color = if (selected) colors.primary.copy(alpha = 0.14f) else Color.Transparent,
    contentColor = if (selected) colors.primary else colors.onSurface,
  ) {
    Box(Modifier.heightIn(min = 44.dp).padding(horizontal = 16.dp, vertical = 8.dp), contentAlignment = Alignment.CenterStart) {
      Text(label, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
    }
  }
}

private val agentModelPresets = listOf("deepseek-flash", "deepseek-v4-pro")

private fun AgentSettings.savedCustomModel(): String? =
  (customModel ?: model).takeUnless { it in agentModelPresets }

@Composable
private fun AgentConnectionDialog(settings: AgentSettings, saving: Boolean, error: String?, onDismiss: () -> Unit, onSave: (AgentSettings) -> Unit) {
  var key by remember { mutableStateOf(settings.apiKey) }
  var customModel by remember { mutableStateOf(settings.savedCustomModel().orEmpty()) }
  var mcpEndpoint by remember { mutableStateOf(settings.mcpEndpoint) }
  var mcpToken by remember { mutableStateOf(settings.mcpToken) }
  var mcpError by remember { mutableStateOf<String?>(null) }
  SextantAlertDialog(onDismissRequest = { if (!saving) onDismiss() }, title = { Text("Agent 连接") },
    text = { Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Text("使用你自己的 API Key，费用由 DeepSeek 账户承担。Key 加密保存在本机，不进入账本备份。")
      OutlinedTextField(key, { key = it }, label = { Text("API Key") }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(), enabled = !saving)
      OutlinedTextField(customModel, { if (it.length <= 100) customModel = it }, label = { Text("自定义模型（可选）") },
        singleLine = true, enabled = !saving)
    OutlinedTextField(mcpEndpoint, { if (it.length <= 1024) mcpEndpoint = it }, label = { Text("远程 MCP HTTPS 地址（可选）") },
      singleLine = true, enabled = !saving)
    if (mcpEndpoint.isNotBlank()) {
      OutlinedTextField(mcpToken, { if (it.length <= 2048) mcpToken = it }, label = { Text("Bearer 令牌（可选）") },
        singleLine = true, visualTransformation = PasswordVisualTransformation(), enabled = !saving)
    }
    mcpError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
      error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    } },
    confirmButton = { TextButton(enabled = !saving, onClick = {
      val custom = customModel.trim().takeUnless { it.isEmpty() || it in agentModelPresets }
      val model = if (settings.model in agentModelPresets) settings.model else custom ?: agentModelPresets.first()
    val endpoint = mcpEndpoint.trim()
    val token = if (endpoint.isBlank()) "" else mcpToken.trim()
    val validation = runCatching {
      if (endpoint.isNotBlank()) parseMcpEndpoint(endpoint)
      require(token.all { it.code in 33..126 }) { "Bearer 令牌格式无效" }
    }
    mcpError = validation.exceptionOrNull()?.message
    if (validation.isSuccess) onSave(settings.copy(apiKey = key.trim(), model = model, customModel = custom,
      mcpEndpoint = endpoint, mcpToken = token))
    }) {
      Text(if (saving) "保存中…" else "保存")
    } },
    dismissButton = { TextButton(onClick = onDismiss, enabled = !saving) { Text("取消") } })
}

private fun AgentReasoning.displayName(): String = when (this) {
  AgentReasoning.DEFAULT -> "模型默认"
  AgentReasoning.DISABLED -> "关闭思考"
  AgentReasoning.LOW -> "低"
  AgentReasoning.HIGH -> "高"
  AgentReasoning.MAX -> "最高"
}
