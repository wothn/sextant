package com.sextant.app.nsh

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.sextant.app.agent.AgentCoordinator
import com.sextant.app.agent.agentStickers
import com.sextant.app.data.*
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

internal class AgentAttachments(
  private val activity: ComponentActivity,
  private val agent: AgentCoordinator,
  state: Bundle?,
  private val emit: (String, Any?) -> Unit,
) {
  private val scope = activity.lifecycleScope
  private val cameraDir = File(activity.cacheDir, "agent-camera")
  private var photo = state?.getString("cameraName")?.takeIf { it.matches(Regex("photo[0-9]+\\.jpg")) }
    ?.let { File(cameraDir, it) }
  val images = state?.getStringArrayList("pendingImages")?.toMutableList() ?: mutableListOf()
  val documents = state?.getString("pendingFiles")?.let { Json.decodeFromString<MutableList<AgentDocument>>(it) }
    ?: mutableListOf()
  private var reportId = state?.getString("reportMessage")
  private var reportIndex = state?.getInt("reportIndex") ?: 0
  private var imports = 0
  val importing get() = imports > 0
  private val pickImages = activity.registerForActivityResult(GetMultipleContents()) { import(it, true) }
  private val pickFiles = activity.registerForActivityResult(OpenMultipleDocuments()) { import(it, false) }
  private val capture = activity.registerForActivityResult(TakePicture()) { ok ->
    val file = photo ?: return@registerForActivityResult
    photo = null
    if (ok) import(listOf(contentUri(file)), true, file) else file.delete()
  }
  private val export = activity.registerForActivityResult(StartActivityForResult()) { result ->
    val id = reportId
    reportId = null
    val uri = result.data?.data?.takeIf { result.resultCode == Activity.RESULT_OK } ?: return@registerForActivityResult
    scope.launch {
      try {
        val report = agent.state.value.messages.find { it.id == id }?.reports?.get(reportIndex)
          ?: error("报告已不可用")
        withContext(Dispatchers.IO) {
          check(uri.scheme == "content")
          requireNotNull(activity.contentResolver.openOutputStream(uri, "wt")).use { report.writeTo(it) }
        }
        emit("message", "报告已保存")
      } catch (e: CancellationException) { throw e }
      catch (_: Exception) { emit("message", "保存报告失败，请重新选择位置") }
    }
  }

  private fun contentUri(file: File) = FileProvider.getUriForFile(activity, "${activity.packageName}.agent-camera", file)

  fun save(out: Bundle) {
    out.putString("cameraName", photo?.name)
    out.putStringArrayList("pendingImages", ArrayList(images))
    out.putString("pendingFiles", Json.encodeToString(documents))
    out.putString("reportMessage", reportId)
    out.putInt("reportIndex", reportIndex)
  }

  fun import(uris: List<Uri>, image: Boolean, own: File? = null) {
    if (uris.isEmpty()) return
    imports++
    emit("agentChanged", null)
    scope.launch {
      try {
        for (uri in uris.distinct()) {
          require(uri.scheme == "content" && (own != null || uri.authority?.substringAfterLast('@') !in
            setOf("${activity.packageName}.updates", "${activity.packageName}.agent-camera")))
          if (image) {
            require(images.size < AgentImageStore.MAX_IMAGES)
            val id = agent.images.import(uri)
            if (images.size < AgentImageStore.MAX_IMAGES) images.add(id) else agent.discardPendingImage(id)
          } else {
            require(documents.size < AgentDocumentStore.MAX_FILES)
            val file = agent.documents.import(uri)
            if (documents.size < AgentDocumentStore.MAX_FILES) documents.add(file) else agent.discardPendingDocument(file.id)
          }
        }
      } catch (e: CancellationException) { throw e }
      catch (_: Exception) { emit("message", "部分附件未导入，请检查格式和数量。图片和文件各限 4 个。") }
      finally {
        own?.delete()
        imports--
        emit("agentChanged", null)
      }
    }
  }

  fun pick(kind: String) {
    when (kind) {
      "camera" -> {
        check(images.size < AgentImageStore.MAX_IMAGES) { "每条消息最多 4 张图片" }
        cameraDir.mkdirs()
        val target = File.createTempFile("photo", ".jpg", cameraDir)
        photo = target
        try { capture.launch(contentUri(target)) }
        catch (ex: Exception) { photo = null; target.delete(); throw ex }
      }
      "image" -> pickImages.launch("image/*")
      "file" -> pickFiles.launch(arrayOf("*/*"))
      else -> error("未知附件类型")
    }
  }

  suspend fun thumbnail(id: String, sticker: Boolean, full: Boolean) = withContext(Dispatchers.Default) {
    val original = if (sticker) BitmapFactory.decodeResource(activity.resources, requireNotNull(agentStickers[id]))
    else {
      require(id in images || agent.state.value.messages.any { id in it.images }) { "图片不存在" }
      agent.images.thumbnail(id, full)
    }
    val factor = minOf(1.0, (if (full) 1280.0 else 256.0) / maxOf(original.width, original.height))
    val preview = Bitmap.createScaledBitmap(original, (original.width * factor).toInt().coerceAtLeast(1),
      (original.height * factor).toInt().coerceAtLeast(1), true)
    val data = ByteArrayOutputStream().use {
      preview.compress(if (sticker) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 85, it)
      Base64.encodeToString(it.toByteArray(), Base64.NO_WRAP)
    }
    if (preview != original) preview.recycle()
    original.recycle()
    "data:image/" + (if (sticker) "png" else "jpeg") + ";base64," + data
  }

  fun remove(id: String) {
    if (images.remove(id)) agent.discardPendingImage(id)
    if (documents.removeAll { it.id == id }) agent.discardPendingDocument(id)
    emit("agentChanged", null)
  }

  fun clear(discard: Boolean) {
    if (discard) {
      images.forEach(agent::discardPendingImage)
      documents.forEach { agent.discardPendingDocument(it.id) }
    }
    documents.clear()
    images.clear()
  }

  suspend fun report(message: AgentMessage, index: Int, attach: Boolean) {
    val report = message.reports[index]
    if (attach) {
      check(documents.size < AgentDocumentStore.MAX_FILES) { "每条消息最多 4 个文件" }
      documents.add(agent.documents.copyReport(report))
      emit("agentChanged", null)
    } else {
      reportId = message.id
      reportIndex = index
      export.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
        .setType(report.format.mime).putExtra(Intent.EXTRA_TITLE, "六分仪报告.${report.format.extension}"))
    }
  }
}
