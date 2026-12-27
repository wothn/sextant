package com.sextant.app

import com.sextant.app.agent.AgentSkillCatalog
import com.sextant.app.agent.AgentTraceRecorder
import com.sextant.app.agent.PiTools
import com.sextant.app.agent.agentSkillTools
import com.sextant.app.agent.parseAgentSkillMarkdown
import com.sextant.app.agent.parseAgentSkillSource
import com.sextant.app.data.AgentConversationStore
import com.sextant.app.data.AgentCustomSkill
import com.sextant.app.data.AgentSettings
import com.sextant.app.data.AgentSkillContent
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AgentSkillRuntimeTest {
  @get:Rule val folder = TemporaryFolder()

  @Test
  fun runtimeOnlyReadsEnabledSkillBodies() = runBlocking {
    val store = AgentConversationStore(folder.root, "skills.json")
    store.update { it.copy(runId = "run", attemptId = "attempt", status = "running") }
    val trace = AgentTraceRecorder(store, "run", "attempt")
    val enabled = AgentCustomSkill("one", AgentSkillContent("核对", "核对账本", "先按日期分组"), enabled = true)
    val disabled = AgentCustomSkill("two", AgentSkillContent("复盘", "复盘月度收支", "不应被读取"))
    val settings = AgentSettings(customSkills = listOf(enabled, disabled))
    val registry = PiTools { agentSkillTools(settings.enabledSkills, store, "run", "attempt", trace).forEach(::tool) }
    val body = registry.execute("read_skill", buildJsonObject { put("id", enabled.id) })
    assertEquals(enabled.content, Json.decodeFromString<AgentSkillContent>(body))
    val denied = registry.execute("read_skill", buildJsonObject { put("id", disabled.id) })
    assertEquals("error", Json.parseToJsonElement(denied).jsonObject.getValue("status").jsonPrimitive.content)
    assertFalse(denied.contains(disabled.content.instructions))
    assertEquals("failed", store.state.value.trace.last().status)
    assertFalse(agentSkillTools(emptyList(), store, "run", "attempt", trace).any { it.name == "read_skill" })
  }

}

class AgentSkillCatalogTest {
  @Test
  fun resolvesPublicFileLinksAndRejectsOtherOrigins() {
    val file = "https://github.com/team/repo/blob/main/skills/review/SKILL.md?plain=1"
    val raw = "https://raw.githubusercontent.com/team/repo/main/skills/review/SKILL.md"
    assertEquals(raw, parseAgentSkillSource(file).download.toString())
    assertEquals(raw, parseAgentSkillSource(raw).url)
    assertEquals(raw, parseAgentSkillSource("https://github.com/team/repo/tree/main/skills/review").url)
    assertEquals("https://skills.sh/api/download/team/repo/review",
      parseAgentSkillSource("https://www.skills.sh/team/repo/review/").download.toString())
    listOf(
      "https://github.com.example/team/repo/blob/main/SKILL.md",
      "https://secret@skills.sh/team/repo/review",
      "http://skills.sh/team/repo/review",
      "https://github.com/team/repo/blob/main/README.md",
    ).forEach { assertTrue(runCatching { parseAgentSkillSource(it) }.isFailure) }
  }

  @Test
  fun findsCandidatesAndReadsOnlyTheSelectedSkillDocument() = runBlocking {
    val markdown = """
      ---
      name: 'receipt-review'
      description: >-
        Match receipts with
        existing entries.
      ---

      # Review

      Use the dates on the receipts.
    """.trimIndent()
    val requests = mutableListOf<String>()
    val client = OkHttpClient.Builder().addInterceptor { chain ->
      val request = chain.request()
      val url = request.url
      requests += url.encodedPath
      assertNull(request.header("Authorization"))
      val body = when (url.encodedPath) {
        "/api/search" -> {
          assertEquals("receipt review", url.queryParameter("q"))
          """{"skills":[{"id":"team/repo/receipt-review","name":"Receipt review"},{"id":"https://untrusted.example","name":"Ignore"}]}"""
        }
        "/api/download/team/repo/receipt-review" -> buildJsonObject {
          putJsonArray("files") {
            add(buildJsonObject { put("path", "scripts/run.sh"); put("contents", "unused") })
            add(buildJsonObject { put("path", "SKILL.md"); put("contents", markdown) })
          }
        }.toString()
        else -> error("Unexpected URL")
      }
      Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
        .code(200).message("OK").body(body.toResponseBody()).build()
    }.build()

    val catalog = AgentSkillCatalog(client)
    val candidate = catalog.search("receipt review").single()
    assertEquals("Receipt review", candidate.name)
    assertEquals(listOf("/api/search"), requests)
    val (source, content) = catalog.load(candidate.url)
    assertEquals("https://skills.sh/team/repo/receipt-review", source)
    assertEquals("receipt-review", content.name)
    assertEquals("Match receipts with existing entries.", content.description)
    assertEquals("# Review\n\nUse the dates on the receipts.", content.instructions)
    assertEquals(listOf("/api/search", "/api/download/team/repo/receipt-review"), requests)
  }

  @Test
  fun refusesToImportAnOrdinaryMarkdownPage() {
    assertTrue(runCatching { parseAgentSkillMarkdown("# Readme") }.isFailure)
  }
}
