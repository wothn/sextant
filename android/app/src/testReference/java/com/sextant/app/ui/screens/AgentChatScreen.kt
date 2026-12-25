package com.sextant.app.ui.screens

import android.Manifest
import androidx.compose.foundation.Image
import androidx.compose.ui.res.painterResource
import com.sextant.app.agent.agentStickers
import com.sextant.app.agent.stickerPreview
import androidx.compose.animation.core.*
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.delay
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.content.ReceiveContentListener
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.content.consume
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.PickVisualMediaRequest
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.maxLengthReject
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.core.content.FileProvider
import com.mikepenz.markdown.compose.components.markdownComponents
import com.mikepenz.markdown.compose.elements.MarkdownCodeBackground
import com.mikepenz.markdown.compose.elements.MarkdownCodeFence
import com.mikepenz.markdown.m3.elements.MarkdownCheckBox
import org.intellij.markdown.MarkdownTokenTypes
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.markdownTypography
import com.mikepenz.markdown.model.rememberStreamingMarkdownState
import com.mikepenz.markdown.model.markdownAnimations
import com.mikepenz.markdown.model.rememberMarkdownState
import com.sextant.app.R
import com.sextant.app.ui.components.SymbolIcon
import com.sextant.app.ui.components.SextantPageContent
import com.sextant.app.agent.AgentCoordinator
import com.sextant.app.agent.AgentSpeech
import com.sextant.app.agent.AgentSpeechException
import com.sextant.app.agent.fetchDeepSeekModelCatalog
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException

private fun ClipData.imageUris(): List<Uri> {
  if (!description.hasMimeType("image/*")) return emptyList()
  return (0 until itemCount).mapNotNull { index ->
    getItemAt(index).uri?.takeIf { it.scheme == "content" }
  }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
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
  val input = rememberSaveable(conversationId, saver = TextFieldState.Saver) { TextFieldState() }
  var pendingImages by rememberSaveable(conversationId) { mutableStateOf(emptyList<String>()) }
  var pendingDocuments by rememberSaveable(conversationId, stateSaver = documentListSaver) { mutableStateOf(emptyList()) }
  var attachmentError by remember(conversationId) { mutableStateOf<String?>(null) }
  var preparingAttachment by remember { mutableStateOf<String?>(null) }
  var showAttachments by remember { mutableStateOf(false) }
  var showWorkspace by rememberSaveable(conversationId) { mutableStateOf(false) }
  var showSkills by rememberSaveable(conversationId) { mutableStateOf(false) }
  var skillIds by rememberSaveable(conversationId) { mutableStateOf(emptyList<String>()) }
  var reviewingSkill by rememberSaveable(conversationId) { mutableStateOf<String?>(null) }
  var importingSkillLink by rememberSaveable(conversationId) { mutableStateOf<String?>(null) }
  var mcpServerIds by rememberSaveable(conversationId) { mutableStateOf(emptyList<String>()) }
  val mcpRequest by coordinator.mcpApproval.request.collectAsState()
  val workspaceFiles = remember(conversation.messages) {
    conversation.messages.flatMap { it.documents }.filter { it.localAnalysis }.distinctBy { it.id }
  }
  val scope = rememberCoroutineScope()
  val context = LocalContext.current
  val snackbarHost = LocalSnackbarHostState.current
  val memoryState by coordinator.memory.state.collectAsState()
  LaunchedEffect(coordinator, snackbarHost) {
    coordinator.memoryEvents.collect { entry ->
      if (snackbarHost.showSnackbar("已记住 · ${entry.text.take(28)}", "撤销",
          duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) {
        try { coordinator.memory.remove(entry) }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) { snackbarHost.showSnackbar("撤销失败，请在助手设置中检查记忆") }
      }
    }
  }
  val speech = rememberAgentSpeech(coordinator.settings, conversationId)
  var cameraPhotoPath by rememberSaveable { mutableStateOf<String?>(null) }
  var cameraConversationId by rememberSaveable { mutableStateOf<String?>(null) }
  var cameraPhotoCaptured by rememberSaveable { mutableStateOf(false) }
  val cameraAuthority = "${context.packageName}.agent-camera"
  fun importImages(uris: List<Uri>, failureMessage: String, cameraPhoto: File? = null) {
    if (uris.isEmpty() || preparingAttachment != null || sharedItem != null ||
      conversationId != coordinator.conversationId.value || coordinator.state.value.running) {
      cameraPhoto?.delete()
      return
    }
    if (pendingImages.size + uris.size > AgentImageStore.MAX_IMAGES) {
      cameraPhoto?.delete()
      attachmentError = "每条消息最多4张图片"
      return
    }
    preparingAttachment = "正在准备图片…"
    attachmentError = null
    scope.launch(start = CoroutineStart.UNDISPATCHED) {
      val imported = mutableListOf<String>()
      var retained = false
      try {
        uris.forEach { imported += coordinator.images.import(it) }
        if (conversationId == coordinator.conversationId.value) {
          pendingImages += imported
          retained = true
        }
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (error: Exception) {
        if (conversationId == coordinator.conversationId.value) {
          attachmentError = (error as? IllegalArgumentException)?.message ?: failureMessage
        }
      } finally {
        cameraPhoto?.delete()
        if (!retained) withContext(NonCancellable) { imported.forEach { coordinator.images.removePending(it) } }
        preparingAttachment = null
      }
    }
  }
  val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(AgentImageStore.MAX_IMAGES)) { uris ->
    importImages(uris, "图片读取失败，请重新选择")
  }
  val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { captured ->
    if (captured) {
      cameraPhotoCaptured = true
    } else {
      cameraPhotoPath?.let { File(it).delete() }
      cameraPhotoPath = null
      cameraConversationId = null
    }
  }
  LaunchedEffect(ready, conversationId, cameraPhotoCaptured) {
    if (!ready || conversationId == null || !cameraPhotoCaptured) return@LaunchedEffect
    cameraPhotoCaptured = false
    val photo = cameraPhotoPath?.let(::File) ?: return@LaunchedEffect
    val target = cameraConversationId
    cameraPhotoPath = null
    cameraConversationId = null
    if (target == conversationId && target == coordinator.conversationId.value) {
      val uri = FileProvider.getUriForFile(context, cameraAuthority, photo)
      importImages(listOf(uri), "照片读取失败，请重新拍照", photo)
    } else {
      photo.delete()
    }
  }
  fun takePhoto() {
    if (cameraPhotoPath != null) return
    var photo: File? = null
    var launched = false
    try {
      val directory = File(context.cacheDir, "agent-camera").apply { mkdirs() }
      photo = File.createTempFile("photo-", ".jpg", directory)
      cameraPhotoPath = photo.path
      cameraConversationId = conversationId
      val uri = FileProvider.getUriForFile(context, cameraAuthority, photo)
      attachmentError = null
      camera.launch(uri)
      launched = true
    } catch (_: ActivityNotFoundException) {
      attachmentError = "此设备没有可用的相机应用"
    } catch (_: SecurityException) {
      attachmentError = "无法打开相机，请重试"
    } catch (_: IOException) {
      attachmentError = "无法保存照片，请重试"
    } finally {
      if (!launched) {
        photo?.delete()
        cameraPhotoPath = null
        cameraConversationId = null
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
            input.setTextAndPlaceCursorAtEnd(if (input.text.isBlank()) prompt else "${input.text}\n$prompt")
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
  var catalogRefresh by remember { mutableIntStateOf(0) }
  var syncingCatalog by remember { mutableStateOf(false) }
  var catalogError by remember { mutableStateOf<String?>(null) }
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
    if (savingSettings) return
    savingSettings = true
    settingsError = null
    scope.launch {
      try {
        coordinator.settings.save(updated)
        skillIds = updated.enabledSkills.map { it.id }.filter { it in skillIds }
        val oldServers = settings.remoteServers.associateBy { it.id }
        mcpServerIds = updated.remoteServers.filter { it.enabled && it.id in mcpServerIds &&
          it.endpoint == oldServers[it.id]?.endpoint }.map { it.id }
        val keyChanged = settings.apiKey != updated.apiKey
        settings = updated
        if (keyChanged) catalogRefresh++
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
  LaunchedEffect(settingsLoaded, settings.apiKey, catalogRefresh) {
    val apiKey = settings.apiKey
    catalogError = null
    if (!settingsLoaded || apiKey.isBlank() || (catalogRefresh == 0 && settings.modelCatalog.isNotEmpty())) {
      return@LaunchedEffect
    }
    syncingCatalog = true
    try {
      val catalog = fetchDeepSeekModelCatalog(apiKey)
      snapshotFlow { savingSettings }.first { !it }
      if (settings.apiKey == apiKey) {
        saveSettings(settings.copy(modelCatalog = catalog, customModels = settings.manualModelIds()))
      }
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (_: Exception) {
      catalogError = "无法同步 DeepSeek 模型，请检查网络和 API Key 后重试。"
    } finally {
      syncingCatalog = false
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
  val revisedText = rememberSaveable(conversationId, saver = TextFieldState.Saver) { TextFieldState() }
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
      if (sharedText.isNotBlank()) input.setTextAndPlaceCursorAtEnd(
        listOf(input.text, sharedText).filter { it.isNotBlank() }.joinToString("\n"),
      )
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
  val chatScroll = rememberAgentChatScrollState(conversationId)
  var liveRun by remember(conversationId) { mutableStateOf<String?>(null) }
  LaunchedEffect(conversation.running, conversation.runId) {
    if (conversation.running) liveRun = conversation.runId
  }
  val latest = messages.lastOrNull()
  val fresh = latest?.role == "assistant" && liveRun != null && latest.runId == liveRun
  val parts = remember(latest, fresh, draftsByMessage) {
    if (fresh) latest.displayParts(draftsByMessage[latest.id].isNullOrEmpty()) else emptyList()
  }
  var shown by remember(latest?.id) { mutableIntStateOf(1) }
  LaunchedEffect(parts) {
    while (shown < parts.size) {
      delay(320L + parts[shown - 1].text.length * 8L)
      shown++
    }
    if (parts.isNotEmpty()) {
      delay(240)
      liveRun = null
    }
  }
  val list = chatScroll.list
  val skillProposal = conversation.skillProposal?.takeUnless { proposal ->
    settings.customSkills.any { it.id == proposal.runId }
  }
  var ledger by remember { mutableStateOf(AppState()) }
  LaunchedEffect(conversation.drafts, ready) {
    if (ready && conversation.drafts.any { it.status != "superseded" }) ledger = repository.loadState(projection = StateProjection.Settings)
  }
  val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
  SextantPageContent(
    targetState = showSettings,
    depth = { if (it) 1 else 0 },
    modifier = Modifier.fillMaxSize(),
    backTarget = false,
    onBack = { showSettings = false },
  ) { settingsPage ->
    if (settingsPage) {
      AgentSettingsScreen(coordinator.memory, conversation, settings, savingSettings, settingsError,
        syncingCatalog = syncingCatalog, catalogError = catalogError,
        onSyncCatalog = { catalogRefresh++ },
        onBack = { showSettings = false },
        onSave = ::saveSettings,
        onSkillTaskInChat = { prompt ->
          val request = if (input.text.isBlank()) prompt else "$prompt\n${input.text}"
          if (request.length <= 6000) input.setTextAndPlaceCursorAtEnd(request)
          showSettings = false
        })
      return@SextantPageContent
    }
  Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
    Row(Modifier.widthIn(max = 760.dp).fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
      IconButton(onClick = onBack) { SymbolIcon(R.drawable.symbol_arrow_back, "返回") }
      Text(if (conversation.temporaryMemory) "临时对话" else "账本助手", Modifier.weight(1f),
        style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
      IconButton(onClick = { showHistory = true }, enabled = ready && !importing) { SymbolIcon(R.drawable.symbol_history, "对话历史") }
      IconButton(onClick = { coordinator.newConversation(discardDocuments = pendingDocuments.map { it.id }) }, enabled = ready && !conversation.running && !importing) {
        SymbolIcon(R.drawable.symbol_add_comment, "新对话")
      }
      IconButton(onClick = { showSettings = true }, enabled = settingsLoaded && !savingSettings && !conversation.running) { SymbolIcon(R.drawable.symbol_settings, "助手设置") }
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
                  revisedText.setTextAndPlaceCursorAtEnd(message.text)
                  editingMessageId = message.id
                }) else null,
              )
            } else {
              val bubbles = if (message.id == latest?.id && fresh) parts
                else remember(message, draftsByMessage[message.id]) {
                  message.displayParts(draftsByMessage[message.id].isNullOrEmpty())
                }
              if (bubbles.isEmpty()) AgentMessageItem(message, coordinator.images)
              else AgentChatBubbles(bubbles, if (fresh && latest.id == message.id) shown else null)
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
              if (message.role == "assistant" && message.text.isNotBlank() &&
                (message.id != latest?.id || shown >= parts.size)) {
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
            val output = if (running || interrupted) stickerPreview(agentStreamPreview(entries, running), running) else ""
            if (running && (output.isBlank() || agentChatParts(output).isNotEmpty()) &&
              message.runId !in answersByRun) {
              item(key = "typing-${message.runId}") { AgentTyping() }
            } else if (output.isNotBlank() && message.runId !in answersByRun) item(key = "answer-${message.runId}") {
              SelectionContainer {
                val modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                if (running) AgentStreamingMarkdown(output, modifier) else AgentMarkdown(output, modifier)
              }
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
      skillProposal?.let { proposal ->
        item(key = "skill-proposal-${proposal.runId}") {
          OutlinedCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
              Text(proposal.content.name, style = MaterialTheme.typography.titleSmall)
              Text(proposal.content.description, style = MaterialTheme.typography.bodyMedium)
              Row {
                TextButton(enabled = settingsLoaded && !savingSettings, onClick = {
                  settingsError = null
                  reviewingSkill = proposal.runId
                }) { Text("审阅技能草稿") }
                TextButton(onClick = { coordinator.dismissSkillProposal(proposal) }) { Text("舍弃") }
              }
            }
          }
        }
      }
      conversation.skillResults?.takeUnless { conversation.running && conversation.runId == it.runId }?.let { results ->
        item(key = "skill-results-${results.runId}") {
          OutlinedCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
              Text("可安装的技能", style = MaterialTheme.typography.titleSmall)
              results.candidates.forEach { candidate ->
                val installed = settings.customSkills.any { it.sourceUrl == candidate.url }
                Row(verticalAlignment = Alignment.CenterVertically) {
                  Column(Modifier.weight(1f)) {
                    Text(candidate.name, style = MaterialTheme.typography.bodyMedium)
                    Text(candidate.url.removePrefix("https://"), style = MaterialTheme.typography.bodySmall,
                      maxLines = 2, overflow = TextOverflow.Ellipsis)
                  }
                  TextButton(enabled = settingsLoaded && !savingSettings && !installed, onClick = {
                    settingsError = null
                    importingSkillLink = candidate.url
                  }) { Text(if (installed) "已安装" else "预览安装") }
                }
              }
            }
          }
        }
      }
      commandError?.let { error -> item(key = "chat-command-error") {
        Text(error, color = MaterialTheme.colorScheme.error)
        TextButton(onClick = coordinator::dismissError) { Text("知道了") }
      } }
      item(key = "chat-bottom-anchor") { Spacer(Modifier.height(1.dp)) }
    }
    if (ready && input.text.isBlank() && pendingImages.isEmpty() && pendingDocuments.isEmpty() && messages.isEmpty() && !conversation.running && commandError == null && conversation.error == null && conversation.drafts.isEmpty()) {
      Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
        SymbolIcon(R.drawable.symbol_chat_bubble, null, tint = MaterialTheme.colorScheme.primary)
        Text("想从哪笔账聊起？", Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.titleLarge)
        if (memoryState.mode != MemoryMode.OFF || conversation.temporaryMemory) {
          FilterChip(selected = conversation.temporaryMemory, onClick = { coordinator.temporary(!conversation.temporaryMemory) },
            label = { Text("临时对话 · 不读写长期记忆") })
          if (conversation.temporaryMemory) Text("聊天记录仍保存在本机", style = MaterialTheme.typography.bodySmall)
        }
        AssistChip(onClick = { input.setTextAndPlaceCursorAtEnd("这个月的钱主要花在哪些地方？") }, label = { Text("看看本月开支") })
      }
    }
    if (!chatScroll.following && list.canScrollForward) {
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
      val focusManager = LocalFocusManager.current
      val keyboard = LocalSoftwareKeyboardController.current
      val imeVisible = WindowInsets.isImeVisible
      val ime = WindowInsets.ime
      val imeSource = WindowInsets.imeAnimationSource
      val imeTarget = WindowInsets.imeAnimationTarget
      val density = LocalDensity.current
      var composerFocused by remember { mutableStateOf(false) }
      // Keep the completed IME-driven collapse latched until the next focus acquisition,
      // so the local expansion animation cannot start a second, delayed collapse.
      var imeSession by remember { mutableStateOf(false) }
      var imeDismissed by remember { mutableStateOf(false) }
      val imeBottom = ime.getBottom(density)
      val targetBottom = imeTarget.getBottom(density)
      val collapseProgress: () -> Float? = {
        val current = ime.getBottom(density)
        val source = imeSource.getBottom(density)
        val target = imeTarget.getBottom(density)
        when {
          visibleEditing -> null
          imeDismissed -> 0f
          source > 0 && target == 0 && (composerFocused || imeSession) ->
            (current.toFloat() / source).coerceIn(0f, 1f)
          imeSession && current == 0 && target == 0 -> 0f
          else -> null
        }
      }
      val imeProgress = collapseProgress()
      // Focus still starts the original expansion immediately. During dismissal,
      // leave it in place until the IME reaches zero; the layout follows its
      // live inset rather than starting a separate animation on visibility change.
      LaunchedEffect(imeBottom, targetBottom, composerFocused) {
        if (composerFocused && imeBottom > 0) imeSession = true
        if (imeSession && imeBottom == 0 && targetBottom == 0 && !visibleEditing) {
          imeDismissed = true
          imeSession = false
          if (composerFocused) focusManager.clearFocus()
        }
      }
      val composerExpanded = visibleEditing || ((composerFocused || (imeSession && imeBottom > 0)) && imeProgress != 0f)
      BackHandler(enabled = !showSettings && !editing && !visibleEditing && composerFocused && (imeVisible || imeBottom > 0)) {
        keyboard?.hide()
      }
      if (visibleEditing && editing) LaunchedEffect(Unit) { composerFocus.requestFocus() }
      val hasInput = if (visibleEditing && editingMessage != null) {
        revisedText.text.isNotBlank() || editingMessage.images.isNotEmpty() || editingMessage.documents.isNotEmpty()
      } else input.text.isNotBlank() || pendingImages.isNotEmpty() || pendingDocuments.isNotEmpty()
      Column(horizontalAlignment = Alignment.CenterHorizontally) {
        if (conversation.running && input.text.isNotBlank() && !visibleEditing) {
          TextButton(enabled = ready, onClick = {
            val sent = input.text.toString()
            chatScroll.requestBottom()
            coordinator.interruptAndSend(conversation.runId, sent) {
              if (input.text.toString() == sent) input.clearText()
            }
          }) { Text("停止当前回复并发送") }
        }
        if (!visibleEditing && pendingImages.isNotEmpty()) Box(Modifier.padding(horizontal = 20.dp)) {
          AgentMessageImages(pendingImages, coordinator.images, onRemove = if (conversation.running || importing) null else { id ->
            pendingImages = pendingImages - id
            coordinator.discardPendingImage(id)
          })
        }
        if (!visibleEditing && pendingDocuments.isNotEmpty()) Column(Modifier.padding(horizontal = 20.dp)) {
          pendingDocuments.forEach { document ->
            AgentDocumentRow(document, scriptEnabled = settings.scriptEnabled, onModeChange = if (conversation.running || importing || !document.supportsLocalAnalysis) null else { local ->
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
        if (!visibleEditing && skillIds.isNotEmpty()) {
          TextButton(onClick = { showSkills = true }, enabled = !conversation.running) {
            Text(settings.enabledSkills.filter { it.id in skillIds }.joinToString("、") { it.content.name },
              maxLines = 1, overflow = TextOverflow.Ellipsis)
          }
        }
        if (!visibleEditing && mcpServerIds.isNotEmpty()) {
          TextButton(onClick = { showSkills = true }, enabled = !conversation.running) {
            Text("本轮已选 ${mcpServerIds.size} 个 MCP 服务")
          }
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
            val receiveImages = if (visibleEditing || editing) Modifier else Modifier.contentReceiver(
              ReceiveContentListener { content ->
                val images = content.clipEntry.clipData.imageUris()
                if (images.isEmpty()) content else {
                  importImages(images, "图片读取失败，请重新复制后再粘贴")
                  content.consume { it.uri in images }
                }
              },
            )
            AgentComposerLayout(
              expanded = composerExpanded,
              imeCollapseProgress = collapseProgress,
              field = {
                TextField(state = if (visibleEditing) revisedText else input,
                  inputTransformation = InputTransformation.maxLengthReject(6000),
                  modifier = Modifier.fillMaxWidth().focusRequester(composerFocus)
                    .onFocusChanged {
                      if (it.isFocused && !composerFocused) {
                        imeSession = false
                        imeDismissed = false
                      }
                      composerFocused = it.isFocused
                    }.then(receiveImages),
                  placeholder = { Text(if (visibleEditing || (pendingImages.isEmpty() && pendingDocuments.isEmpty()))
                    "想聊点什么…" else "补充说明，或直接发送附件",
                    maxLines = 1, overflow = TextOverflow.Ellipsis) },
                  colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                    disabledContainerColor = Color.Transparent, focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent, disabledIndicatorColor = Color.Transparent,
                  ),
                  lineLimits = if (composerExpanded) TextFieldLineLimits.MultiLine(maxHeightInLines = 5)
                    else TextFieldLineLimits.SingleLine, enabled = ready)
              },
              attachment = {
                Box {
                  IconButton(modifier = Modifier.size(48.dp),
                    enabled = ready && !conversation.running && !importing && !visibleEditing, onClick = { showAttachments = true }) {
                    SymbolIcon(R.drawable.symbol_attach_file, "添加附件")
                  }
                  DropdownMenu(expanded = showAttachments && visibleEditing == editing, onDismissRequest = { showAttachments = false }) {
                    DropdownMenuItem(text = { Text("拍照") }, leadingIcon = { SymbolIcon(R.drawable.symbol_photo_camera, null) },
                      enabled = cameraPhotoPath == null && pendingImages.size < AgentImageStore.MAX_IMAGES, onClick = {
                        showAttachments = false
                        takePhoto()
                      })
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
                  }
                }
              },
              options = {
                IconButton(
                  enabled = settingsLoaded && !savingSettings && !conversation.running && !visibleEditing,
                  onClick = { showSkills = true },
                ) { SymbolIcon(R.drawable.symbol_tune, "本轮工具") }
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                  TextButton(
                    onClick = { showModelMenu = true },
                    enabled = settingsLoaded && !savingSettings && !conversation.running,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                  ) {
                    Text(settings.model, maxLines = 1, overflow = TextOverflow.Ellipsis)
                  }
                }
              },
              send = {
                if (conversation.running || hasInput) {
                  FilledIconButton(modifier = Modifier.size(48.dp),
                    enabled = ready && (conversation.running || (!importing && !savingSettings)), onClick = {
                      if (conversation.running) coordinator.stop()
                      else {
                        chatScroll.requestBottom()
                        if (Build.VERSION.SDK_INT >= 33) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                        if (visibleEditing && editingMessage != null) {
                          coordinator.editLastMessage(conversationId, editingMessage.id, revisedText.text.toString()) { editingMessageId = null }
                        } else {
                          val sent = input.text.toString()
                          coordinator.send(sent, pendingImages, pendingDocuments, skillIds = skillIds, mcpServerIds = mcpServerIds) {
                            if (input.text.toString() == sent) input.clearText()
                            pendingImages = emptyList()
                            pendingDocuments = emptyList()
                            skillIds = emptyList()
                            mcpServerIds = emptyList()
                            attachmentError = null
                          }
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
                } else if (!composerExpanded) {
                  IconButton(
                    modifier = Modifier.size(48.dp),
                    enabled = ready,
                    onClick = { composerFocus.requestFocus(); keyboard?.show() },
                  ) {
                    SymbolIcon(R.drawable.symbol_expand_more, "展开输入", Modifier.rotate(180f))
                  }
                } else {
                  Spacer(Modifier.size(48.dp))
                }
              },
            )
            if (showModelMenu && visibleEditing == editing) {
              ModalBottomSheet(onDismissRequest = { showModelMenu = false },
                modifier = Modifier.limitBottomSheetHeight(),
                sheetState = rememberBottomSheetState(
                  initialValue = SheetValue.Hidden,
                  enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
                )) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                  .padding(start = 24.dp, end = 24.dp, bottom = 24.dp)) {
                  Text("选择模型", style = MaterialTheme.typography.titleLarge)
                  Spacer(Modifier.height(8.dp))
                  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    settings.selectableModels().forEach { model ->
                      AgentModelOption(settings.modelLabel(model), model == settings.model, !savingSettings, Modifier.fillMaxWidth()) {
                        if (model != settings.model) {
                          saveSettings(settings.copy(model = model, customModels = settings.manualModelIds()))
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
    AgentTurnOptions(settings, skillIds, mcpServerIds, onSkill = { id, selected ->
      skillIds = if (selected) (skillIds + id).distinct() else skillIds - id
    }, onMcp = { id, selected ->
      mcpServerIds = if (selected) (mcpServerIds + id).distinct() else mcpServerIds - id
    },
      onDismiss = { showSkills = false },
      onManage = { showSkills = false; showSettings = true })
  }
  skillProposal?.takeIf { it.runId == reviewingSkill }?.let { proposal ->
    AgentSkillEditor("审阅技能草稿", proposal.content, initiallyEnabled = true, saving = savingSettings,
      error = settingsError, onDismiss = { if (!savingSettings) reviewingSkill = null },
      onSave = { content, enabled ->
        val updated = settings.customSkills + AgentCustomSkill(proposal.runId, content, enabled)
        saveSettings(settings.copy(customSkills = updated)) {
          reviewingSkill = null
          coordinator.dismissSkillProposal(proposal)
        }
      })
  }
  importingSkillLink?.let { link ->
    AgentSkillImportSheet(link, settings.customSkills, savingSettings, settingsError,
      onDismiss = { importingSkillLink = null },
      onInstall = { skill ->
        saveSettings(settings.copy(customSkills = settings.customSkills + skill)) { importingSkillLink = null }
      })
  }
  val memoryRequest by coordinator.memoryApproval.request.collectAsState()
  memoryRequest?.let { request ->
    SextantAlertDialog(onDismissRequest = { request.decide(false) },
      title = { Text(request.title) },
      text = { Text(request.detail, Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState())) },
      confirmButton = { TextButton(onClick = { request.decide(true) }) { Text("确认") } },
      dismissButton = { TextButton(onClick = { request.decide(false) }) { Text("取消") } })
  }
  mcpRequest?.let { request ->
    SextantAlertDialog(onDismissRequest = { request.decide(false) }, title = { Text("执行远程工具？") },
      text = {
        Column(Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState()),
          verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(request.serverName, style = MaterialTheme.typography.titleSmall)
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
private fun AgentDocumentRow(document: AgentDocument, scriptEnabled: Boolean = true, onModeChange: ((Boolean) -> Unit)? = null, onRemove: (() -> Unit)? = null) {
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
            DropdownMenuItem(text = { Text(if (scriptEnabled) "设备端分析" else "设备端分析（JavaScript 已关闭）") }, enabled = scriptEnabled,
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
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          if (message.referencedSkills.isNotEmpty()) {
            Text("技能 · " + message.referencedSkills.joinToString("、") { it.name },
              style = MaterialTheme.typography.labelSmall)
          }
          AgentMessageContent(message, images, Modifier)
        }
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
private fun AgentTyping() {
  val pulse = rememberInfiniteTransition(label = "输入提示")
  Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
    Text("正在输入", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    repeat(3) { index ->
      val opacity by pulse.animateFloat(0.25f, 1f,
        infiniteRepeatable(tween(420), RepeatMode.Reverse, StartOffset(index * 130)), label = "输入点")
      Box(Modifier.size(4.dp).graphicsLayer { alpha = opacity }
        .background(MaterialTheme.colorScheme.primary, androidx.compose.foundation.shape.CircleShape))
    }
  }
}

@Composable
private fun AgentChatBubbles(parts: List<ChatPart>, shown: Int?) {
  BoxWithConstraints(Modifier.fillMaxWidth()) {
    val width = maxWidth * 0.85f
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
      parts.take(shown ?: parts.size).forEach { part ->
        val entrance = remember { Animatable(if (shown == null) 1f else 0f) }
        LaunchedEffect(Unit) { entrance.animateTo(1f, tween(210)) }
        val animated = Modifier.widthIn(max = width).graphicsLayer {
          alpha = entrance.value
          translationY = (1f - entrance.value) * 8.dp.toPx()
        }
        val drawable = part.sticker?.let { agentStickers[it] }
        if (drawable != null) {
          Image(painterResource(drawable), "六分仪表情：${part.sticker}", animated.size(128.dp))
        } else if (part.sticker != null) {
          Text("（表情暂不可用）", animated)
        } else Surface(animated, shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
          SelectionContainer { Text(part.text, Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            style = MaterialTheme.typography.bodyLarge) }
        }
      }
      if (shown != null && shown < parts.size) AgentTyping()
    }
  }
}

@Composable
private fun AgentMessageItem(message: AgentMessage, images: AgentImageStore) {
  AgentMessageContent(message, images, Modifier.fillMaxWidth().padding(vertical = 4.dp))
}

@Composable
private fun AgentStreamingMarkdown(text: String, modifier: Modifier) {
  var revision by remember { mutableIntStateOf(0) }
  key(revision) {
    val state = rememberStreamingMarkdownState()
    val reveal = remember(state) { AgentTextReveal() }
    LaunchedEffect(state, text) {
      // A retry may replace the preview. Only append snapshots that extend this parser's input.
      if (!text.startsWith(state.content)) revision++
      else {
        val start = state.content.length
        reveal.update(text, start, withFrameNanos { it })
        while (reveal.hasPending) {
          val from = state.content.length
          val end = withFrameNanos { reveal.advance(it) }
          if (end > from) state.append(text.substring(from, end))
        }
      }
    }
    // Fresh text is already paced above. Animating each block's width clips its new glyphs.
    Markdown(streamingMarkdownState = state, modifier = modifier, typography = agentMarkdownTypography(),
      components = agentMarkdownComponents(), animations = markdownAnimations { this })
  }
}

@Composable
private fun agentMarkdownComponents() = markdownComponents(
  checkbox = { MarkdownCheckBox(it.content, it.node, it.typography.text) },
  codeFence = { model ->
    val node = model.node
    if (node.children.any { it.type == MarkdownTokenTypes.CODE_FENCE_END }) {
      MarkdownCodeFence(model.content, node, model.typography.code)
    } else {
      // The default fence renderer excludes the final child as a closing delimiter.
      // An unfinished fence ends in actual code, including when the user stops generation.
      val firstLine = node.children.firstOrNull { it.type == MarkdownTokenTypes.CODE_FENCE_CONTENT }
      if (firstLine != null) {
        val code = model.content.substring(firstLine.startOffset, node.endOffset).trimEnd('\n', '\r')
        MarkdownCodeBackground(color = MaterialTheme.colorScheme.surfaceContainer,
          shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
          Text(code, Modifier.horizontalScroll(rememberScrollState()).padding(12.dp), style = model.typography.code)
        }
      }
    }
  },
)

@Composable
private fun agentMarkdownTypography() = markdownTypography(
  h1 = MaterialTheme.typography.headlineSmall,
  h2 = MaterialTheme.typography.titleLarge,
  h3 = MaterialTheme.typography.titleMedium,
  h4 = MaterialTheme.typography.titleSmall,
  h5 = MaterialTheme.typography.titleSmall,
  h6 = MaterialTheme.typography.titleSmall,
)

@Composable
private fun AgentMarkdown(text: String, modifier: Modifier) {
  // Parse the terminal snapshot immediately so the list never measures an empty answer at handoff.
  Markdown(
    markdownState = rememberMarkdownState(text, retainState = true, immediate = true),
    modifier = modifier,
    typography = agentMarkdownTypography(),
    components = agentMarkdownComponents(),
    error = { Text(text, style = MaterialTheme.typography.bodyLarge) },
  )
}

@Composable
private fun AgentMessageContent(message: AgentMessage, images: AgentImageStore, modifier: Modifier) {
  Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
    if (message.images.isNotEmpty()) AgentMessageImages(message.images, images)
    message.documents.forEach { AgentDocumentRow(it) }
    if (message.text.isNotBlank() && message.role == "user") {
      Text(message.text, style = MaterialTheme.typography.bodyLarge)
    } else if (message.text.isNotBlank()) SelectionContainer {
      AgentMarkdown(message.text, Modifier.fillMaxWidth())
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

internal val agentModelPresets = listOf("deepseek-flash", "deepseek-v4-pro")

internal fun AgentSettings.manualModelIds(): List<String> {
  val legacy = customModel ?: model.takeIf {
    modelCatalog.isEmpty() && customModels.isEmpty() && it !in agentModelPresets
  }
  return (customModels + listOfNotNull(legacy)).filter { it.isNotBlank() }.distinct()
}

internal fun AgentSettings.selectableModels(): List<String> =
  ((modelCatalog.map { it.id }.ifEmpty { agentModelPresets }) + manualModelIds() + model).distinct()

internal fun AgentSettings.modelLabel(id: String): String =
  modelCatalog.firstOrNull { it.id == id }?.name?.takeIf { it.isNotBlank() } ?: id

@Composable
internal fun AgentConnectionDialog(settings: AgentSettings, saving: Boolean, error: String?, onDismiss: () -> Unit, onSave: (AgentSettings) -> Unit) {
  val key = rememberTextFieldState(settings.apiKey)
  SextantAlertDialog(onDismissRequest = { if (!saving) onDismiss() }, title = { Text("DeepSeek 连接") },
    text = { Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Text("使用你自己的 API Key，费用由 DeepSeek 账户承担。Key 加密保存在本机，不进入账本备份。")
      OutlinedSecureTextField(state = key, label = { Text("API Key") }, enabled = !saving)
      error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    } },
    confirmButton = { TextButton(enabled = !saving, onClick = {
      onSave(settings.copy(apiKey = key.text.toString().trim()))
    }) {
      Text(if (saving) "保存中…" else "保存")
    } },
    dismissButton = { TextButton(onClick = onDismiss, enabled = !saving) { Text("取消") } })
}

internal fun AgentReasoning.displayName(): String = when (this) {
  AgentReasoning.DEFAULT -> "模型默认"
  AgentReasoning.DISABLED -> "关闭思考"
  AgentReasoning.LOW -> "低"
  AgentReasoning.HIGH -> "高"
  AgentReasoning.MAX -> "最高"
}
