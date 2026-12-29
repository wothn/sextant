package com.sextant.app.nsh

import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.lifecycle.lifecycleScope
import com.sextant.app.agent.*
import com.sextant.app.data.PersonalMemory
import java.io.ByteArrayOutputStream
import java.util.UUID
import kotlinx.coroutines.*

internal class AgentMemoryFiles(
  private val activity: ComponentActivity, private val memory: AgentMemoryActions,
  private val emit: (String, Any?) -> Unit,
) {
  private data class Preview(val generation: Long, val items: List<PersonalMemory>, val id: String = UUID.randomUUID().toString())
  private var pending: Preview? = null
  private var exportGeneration: Long? = null
  private val save = activity.registerForActivityResult(CreateDocument("application/json")) { uri ->
    val generation = exportGeneration
    exportGeneration = null
    if (uri != null) activity.lifecycleScope.launch {
      try {
        withContext(Dispatchers.IO) {
          val state = memory.state.value
          require(uri.scheme == "content" && state.generation == generation)
          requireNotNull(activity.contentResolver.openOutputStream(uri, "wt")).bufferedWriter().use {
            it.write(state.exportMemories())
          }
        }
        emit("message", "记忆文件已保存")
      } catch (cancelled: CancellationException) { throw cancelled }
      catch (_: Exception) { emit("message", "记忆有变化或无法写入，请重新导出") }
    }
  }
  private val open = activity.registerForActivityResult(OpenDocument()) { uri ->
    if (uri != null) activity.lifecycleScope.launch {
      try {
        val preview = withContext(Dispatchers.IO) {
          require(uri.scheme == "content")
          val content = ByteArrayOutputStream()
          requireNotNull(activity.contentResolver.openInputStream(uri)).use { input ->
            val buffer = ByteArray(8192)
            while (true) {
              val count = input.read(buffer)
              if (count < 0) break
              require(content.size() + count <= 512 * 1024)
              content.write(buffer, 0, count)
            }
          }
          val state = memory.state.value
          Preview(state.generation, state.importPreview(content.toByteArray().decodeToString(throwOnInvalidSequence = true)))
        }
        if (preview.items.isEmpty()) emit("message", "文件里没有新记忆")
        else {
          pending = preview
          emit("memoryImport", mapOf("id" to preview.id, "count" to preview.items.size))
        }
      } catch (cancelled: CancellationException) { throw cancelled }
      catch (_: Exception) { emit("message", "无法导入，请检查记忆文件和剩余容量") }
    }
  }

  fun export() {
    exportGeneration = memory.state.value.generation
    save.launch("六分仪的记忆.json")
  }
  fun choose() {
    pending = null
    open.launch(arrayOf("application/json"))
  }
  suspend fun decide(id: String, approve: Boolean) {
    val preview = pending?.takeIf { it.id == id } ?: return
    pending = null
    if (approve) memory.importMemories(preview.generation, preview.items)
  }
}
