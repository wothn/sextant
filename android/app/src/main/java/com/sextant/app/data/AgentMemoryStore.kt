package com.sextant.app.data

import android.content.Context
import java.io.File
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

enum class MemoryMode(val label: String) { OFF("关闭"), MANUAL("手动"), SMART("智能") }

@Serializable
internal data class PersonalMemory(
  val text: String,
  val id: String = UUID.randomUUID().toString(),
  val kind: String = "个人",
  val automatic: Boolean = false,
  val source: String? = null,
  val time: Long = System.currentTimeMillis(),
  val paused: Boolean = false,
  val version: Long = 1,
)

@Serializable
internal data class MemoryState(
  val mode: MemoryMode = MemoryMode.OFF,
  val entries: List<PersonalMemory> = emptyList(),
  val generation: Long = 0,
  val receipts: Map<String, MemoryReceipt> = emptyMap(),
)

@Serializable
internal data class MemoryReceipt(val id: String, val version: Long, val outcome: String)

internal class AgentMemoryStore(private val file: AgentAtomicFile, private val key: () -> SecretKey) {
  constructor(context: Context) : this(AgentAtomicFile(File(context.noBackupFilesDir, "agent-memory.enc")),
    { agentEncryptionKey("sextant-memory-v1") })

  private val lock = Mutex()
  private val current = MutableStateFlow(MemoryState())
  val state = current.asStateFlow()
  private var loaded = false

  suspend fun load() = lock.withLock {
    if (!loaded) {
      current.value = withContext(Dispatchers.IO) {
        if (!file.exists()) return@withContext MemoryState()
        val bytes = file.read()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        Json.decodeFromString(MemoryState.serializer(), cipher.doFinal(bytes, 12, bytes.size - 12).decodeToString())
      }
      loaded = true
    }
  }

  // Confirmations must not overwrite changes made while the dialog was open.
  suspend fun change(expected: Long? = null, transform: (MemoryState) -> MemoryState): Boolean = lock.withLock {
    check(loaded)
    val old = current.value
    if (expected != null && old.generation != expected) return@withLock false
    val updated = transform(old)
    if (updated == old) return@withLock false
    val next = updated.copy(generation = old.generation + 1)
    withContext(Dispatchers.IO) {
      val cipher = Cipher.getInstance("AES/GCM/NoPadding")
      cipher.init(Cipher.ENCRYPT_MODE, key())
      val content = Json.encodeToString(MemoryState.serializer(), next).encodeToByteArray()
      file.write(cipher.iv + cipher.doFinal(content))
      current.value = next
    }
    true
  }
}
