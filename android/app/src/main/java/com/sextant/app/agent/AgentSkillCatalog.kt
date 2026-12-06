package com.sextant.app.agent

import com.sextant.app.data.AgentSkillCandidate
import com.sextant.app.data.AgentSkillContent
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.*
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

private val registry = "https://skills.sh/".toHttpUrl()
private val gitRaw = "https://raw.githubusercontent.com/".toHttpUrl()
private val registryPart = Regex("[A-Za-z0-9_][A-Za-z0-9_.-]{0,99}")

internal data class AgentSkillSource(val url: String, val download: HttpUrl, val snapshot: Boolean = false)

internal fun parseAgentSkillSource(value: String): AgentSkillSource {
  val url = value.trim().takeIf { it.length <= 2048 }?.toHttpUrlOrNull()
  val unsupported = "请输入公开的 GitHub SKILL.md 或 skills.sh 技能链接"
  require(url != null && url.isHttps && url.port == 443 && url.username.isEmpty() && url.password.isEmpty()) { unsupported }
  val path = url.pathSegments.dropLastWhile { it.isEmpty() }
  return when (url.host) {
    "skills.sh", "www.skills.sh" -> {
      require(path.size in 2..3 && path.all(registryPart::matches)) { unsupported }
      AgentSkillSource(registry.withPath(path).toString(), registry.withPath(listOf("api", "download") + path), snapshot = true)
    }
    "github.com", "www.github.com" -> {
      val rawPath = when {
        path.size == 2 -> path + listOf("HEAD", "SKILL.md")
        path.size >= 4 && path[2] == "tree" -> path.take(2) + path.drop(3) + "SKILL.md"
        path.size >= 5 && path[2] == "blob" && path.last() == "SKILL.md" -> path.take(2) + path.drop(3)
        else -> throw IllegalArgumentException(unsupported)
      }
      val raw = gitRaw.withPath(rawPath)
      AgentSkillSource(raw.toString(), raw)
    }
    "raw.githubusercontent.com" -> {
      require(path.size >= 4 && path.last() == "SKILL.md") { unsupported }
      val raw = gitRaw.withPath(path)
      AgentSkillSource(raw.toString(), raw)
    }
    else -> throw IllegalArgumentException(unsupported)
  }
}

private fun HttpUrl.withPath(parts: List<String>) = newBuilder().apply {
  parts.forEach(::addPathSegment)
}.build()

internal fun parseAgentSkillMarkdown(markdown: String): AgentSkillContent {
  val lines = markdown.removePrefix("\uFEFF").lines()
  require(lines.firstOrNull()?.trim() == "---") { "SKILL.md 缺少技能信息" }
  val closing = lines.indices.drop(1).firstOrNull { lines[it].trimEnd() == "---" }
    ?: throw IllegalArgumentException("SKILL.md 的技能信息不完整")
  val header = lines.subList(1, closing)
  fun field(name: String): String {
    val index = header.indexOfFirst { it.startsWith("$name:") }
    if (index < 0) return ""
    val first = header[index].substringAfter(':').trim()
    val continuation = header.drop(index + 1).takeWhile { it.isBlank() || it.first().isWhitespace() }
      .map(String::trim).filter(String::isNotEmpty)
    if (first.startsWith('|') || first.startsWith('>')) return continuation.joinToString(" ")
    val value = (listOf(first) + continuation).joinToString(" ").trim()
    return when {
      value.startsWith('"') && value.endsWith('"') ->
        runCatching { Json.decodeFromString<String>(value) }.getOrDefault(value.removeSurrounding("\""))
      value.startsWith('\'') && value.endsWith('\'') -> value.removeSurrounding("'").replace("''", "'")
      else -> value.substringBefore(" #").trim()
    }
  }
  val content = AgentSkillContent(field("name").take(64), field("description").take(240),
    lines.drop(closing + 1).joinToString("\n").trim())
  require(content.valid) { "SKILL.md 需要包含名称、用途和正文，正文最多 ${AgentSkillContent.MAX_INSTRUCTIONS} 字" }
  return content
}

internal class AgentSkillCatalog(private val http: OkHttpClient = defaultClient) {
  suspend fun search(query: String): List<AgentSkillCandidate> {
    val keywords = query.trim()
    require(keywords.length in 2..100) { "请输入 2 至 100 个字符的搜索词" }
    val url = registry.withPath(listOf("api", "search")).newBuilder()
      .addQueryParameter("q", keywords).addQueryParameter("limit", "6").build()
    val root = Json.parseToJsonElement(fetch(url)).jsonObject
    val skills = root["skills"] as? JsonArray ?: error("技能目录响应格式有误")
    return skills.mapNotNull { item ->
      val skill = item as? JsonObject ?: return@mapNotNull null
      val id = (skill["id"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
      val parts = id.split('/')
      if (parts.size !in 2..3 || !parts.all(registryPart::matches)) return@mapNotNull null
      val name = (skill["name"] as? JsonPrimitive)?.contentOrNull?.trim()?.take(64).orEmpty()
      AgentSkillCandidate(name.ifBlank { parts.last() }, registry.withPath(parts).toString())
    }.distinctBy { it.url }.take(6)
  }

  suspend fun load(link: String): Pair<String, AgentSkillContent> {
    val source = parseAgentSkillSource(link)
    val content = fetch(source.download)
    val markdown = if (source.snapshot) {
      val files = Json.parseToJsonElement(content).jsonObject["files"] as? JsonArray
      val skillFile = files?.mapNotNull { it as? JsonObject }
        ?.firstOrNull { (it["path"] as? JsonPrimitive)?.contentOrNull == "SKILL.md" }
      (skillFile?.get("contents") as? JsonPrimitive)?.contentOrNull ?: error("此技能缺少公开的 SKILL.md")
    } else content
    return source.url to parseAgentSkillMarkdown(markdown)
  }

  private suspend fun fetch(url: HttpUrl): String = suspendCancellableCoroutine { continuation ->
    val call = http.newCall(Request.Builder().url(url).build())
    continuation.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
      override fun onFailure(call: Call, e: IOException) {
        continuation.resumeWithException(IOException("无法连接技能来源，请稍后重试"))
      }

      override fun onResponse(call: Call, response: Response) {
        try {
          val text = response.use {
            when (it.code) {
              404 -> error("找不到技能，请检查链接或使用 GitHub 的 SKILL.md 文件链接")
              429 -> error("技能来源请求过多，请稍后重试")
            }
            check(it.isSuccessful) { "技能来源暂时不可用（HTTP ${it.code}）" }
            val source = it.body.source()
            require(!source.request(1_048_577L)) { "技能包超过 1 MiB，请使用 GitHub 的 SKILL.md 文件链接" }
            source.readUtf8()
          }
          continuation.resume(text)
        } catch (error: Exception) {
          continuation.resumeWithException(error)
        }
      }
    })
  }

  private companion object {
    val defaultClient = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
      .callTimeout(15, TimeUnit.SECONDS).build()
  }
}
