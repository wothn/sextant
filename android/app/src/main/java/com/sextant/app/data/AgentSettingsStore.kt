package com.sextant.app.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
enum class AgentReasoning { DEFAULT, DISABLED, LOW, HIGH, MAX }

@Serializable
enum class AgentWebMode { BUILT_IN, STANDALONE }

internal const val LEGACY_MCP_SERVER_ID = "legacy"

@Serializable
data class AgentMcpServer(
  val id: String,
  val name: String,
  val endpoint: String,
  val token: String = "",
  val enabled: Boolean = false,
)

@Serializable
data class AgentCatalogModel(val id: String, val name: String? = null)

@Serializable
data class AgentSettings(
  val apiKey: String = "",
  val model: String = "deepseek-flash",
  val reasoning: AgentReasoning = AgentReasoning.DEFAULT,
  val customModel: String? = null,
  val webMode: AgentWebMode = AgentWebMode.BUILT_IN,
  val mcpEndpoint: String = "",
  val mcpToken: String = "",
  val mcpEnabled: Boolean = true,
  val scriptEnabled: Boolean = true,
  val disabledSkills: Set<AgentSkill> = emptySet(),
  val skillNotes: Map<AgentSkill, String> = emptyMap(),
  val mcpServers: List<AgentMcpServer> = emptyList(),
  val customSkills: List<AgentCustomSkill> = emptyList(),
  val modelCatalog: List<AgentCatalogModel> = emptyList(),
  val customModels: List<String> = emptyList(),
) {
  val remoteServers: List<AgentMcpServer>
    get() = if (mcpServers.isEmpty() && mcpEndpoint.isNotBlank()) {
      listOf(AgentMcpServer(LEGACY_MCP_SERVER_ID, "远程 MCP", mcpEndpoint, mcpToken, mcpEnabled))
    } else mcpServers

  val hasEnabledMcp get() = remoteServers.any { it.enabled }
  val enabledSkills get() = customSkills.filter { it.enabled }

  fun withMcpServers(servers: List<AgentMcpServer>) =
    copy(mcpServers = servers, mcpEndpoint = "", mcpToken = "", mcpEnabled = true)

  fun isSkillEnabled(skill: AgentSkill): Boolean = skill == AgentSkill.NONE ||
    (skill !in disabledSkills && (skill != AgentSkill.RECONCILE || scriptEnabled))
}

/** Key 只存于 noBackup 私有目录，使用 Android Keystore AES/GCM 加密。 */
class AgentSettingsStore(context: Context) {
  private val file = AgentAtomicFile(File(context.noBackupFilesDir, "agent-settings.enc"))
  private val mutex = Mutex()

  suspend fun read(): AgentSettings = mutex.withLock { withContext(Dispatchers.IO) {
    if (!file.exists()) return@withContext AgentSettings()
    val parts = String(file.read(), Charsets.UTF_8).split(':', limit = 2)
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)))
    Json.decodeFromString<AgentSettings>(String(cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), Charsets.UTF_8))
  } }

  suspend fun save(settings: AgentSettings) = mutex.withLock { withContext(Dispatchers.IO) {
    require(settings.model.isNotBlank() && settings.model.length <= 100) { "请填写有效的模型名称" }
    require(settings.customSkills.all { it.content.valid } &&
      settings.customSkills.distinctBy { it.id }.size == settings.customSkills.size) { "请检查技能名称、用途和正文" }
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE, key())
    val normalized = settings.withMcpServers(settings.remoteServers)
      .copy(apiKey = settings.apiKey.trim(), model = settings.model.trim())
    val encrypted = cipher.doFinal(Json.encodeToString(AgentSettings.serializer(), normalized).toByteArray(Charsets.UTF_8))
    file.write((Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(encrypted, Base64.NO_WRAP)).toByteArray())
  } }

  private fun key() = agentEncryptionKey("sextant-agent-v1")
}

internal fun agentEncryptionKey(alias: String): SecretKey {
  synchronized(AgentSettingsStore::class.java) {
    val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    (store.getKey(alias, null) as? SecretKey)?.let { return it }
    return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
      init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
    }.generateKey()
  }
}
