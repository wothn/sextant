package com.sextant.app

import com.sextant.app.data.AgentSettings
import com.sextant.app.agent.enabledMcpEndpoints
import com.sextant.app.data.AgentSkill
import com.sextant.app.data.AgentMessage
import com.sextant.app.data.AgentMcpServer
import com.sextant.app.data.AgentCustomSkill
import com.sextant.app.data.AgentSkillContent
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class AgentSettingsTest {
  @Test
  fun globalMcpUsesOnlyEnabledDestinationsAndPinsThemForRetries() {
    val one = AgentMcpServer("one", "一", "https://one.example.org", "token", enabled = true)
    val two = AgentMcpServer("two", "二", "https://two.example.org/mcp", enabled = true)
    val settings = AgentSettings(mcpServers = listOf(one, two, AgentMcpServer("off", "关", "")))
    val sent = AgentMessage("message", "user", "查询", mcpServerEndpoints = settings.enabledMcpEndpoints())
    val changed = settings.withMcpServers(listOf(two))
    assertEquals(mapOf("two" to two.endpoint), changed.enabledMcpEndpoints())
    assertEquals(mapOf("one" to "https://one.example.org/", "two" to two.endpoint), sent.selectedMcpServers())
    assertFalse(Json.encodeToString(sent).contains("token"))
  }

  @Test
  fun skillLibraryPreservesAvailabilityFromEarlierSettings() {
    val disabled = AgentCustomSkill("draft", AgentSkillContent("草稿", "核对账单", "先读取明细"))
    val enabled = AgentCustomSkill("review", AgentSkillContent("月末核对", "核对本月收支", "先确认日期范围"), enabled = true)
    val settings = AgentSettings(customSkills = listOf(disabled, enabled))
    val serialized = Json.encodeToString(settings)
    val restored = Json.decodeFromString<AgentSettings>(serialized)
    val migrated = Json.decodeFromString<AgentSettings>(serialized.replace("\"enabled\":true", "\"bound\":true"))
    val message = AgentMessage("message", "user", "查一下本月", referencedSkills = listOf(enabled.content))

    assertEquals(listOf(disabled, enabled), restored.customSkills)
    assertEquals(settings, migrated)
    assertEquals(listOf(enabled), migrated.enabledSkills)
    assertEquals(message, Json.decodeFromString<AgentMessage>(Json.encodeToString(message)))
    assertFalse(enabled.content.copy(instructions = "  ").valid)
  }

  @Test
  fun existingConfigurationKeepsCapabilitiesAvailable() {
    val settings = Json.decodeFromString<AgentSettings>(
      """{"mcpEndpoint":"https://example.org/mcp","mcpToken":"secret"}""",
    )

    assertTrue(settings.hasEnabledMcp)
    val migratedServer = settings.remoteServers.single()
    assertEquals("https://example.org/mcp", migratedServer.endpoint)
    assertEquals("secret", migratedServer.token)
    assertTrue(settings.scriptEnabled)
    assertTrue(settings.isSkillEnabled(AgentSkill.RECONCILE))
    assertTrue(settings.isSkillEnabled(AgentSkill.MONTHLY_REVIEW))
  }

  @Test
  fun savingMultipleServicesPreservesLegacyMessageSelection() {
    val endpoint = "https://example.org/mcp"
    val oldMessage = Json.decodeFromString<AgentMessage>(
      """{"id":"1","role":"user","text":"查询","useMcp":true,"mcpEndpoint":"$endpoint"}""",
    )
    val settings = AgentSettings(mcpEndpoint = endpoint, mcpToken = "legacy-token")
    val second = AgentMcpServer("second", "第二个服务", "https://other.example.org/mcp", "other-token")
    val updated = settings.withMcpServers(settings.remoteServers + second)
    val restored = Json.decodeFromString<AgentSettings>(Json.encodeToString(AgentSettings.serializer(), updated))

    assertEquals(settings.remoteServers + second, restored.remoteServers)
    assertTrue(restored.mcpEndpoint.isEmpty())
    assertTrue(restored.mcpToken.isEmpty())
    assertEquals(mapOf(restored.remoteServers.first().id to endpoint), oldMessage.selectedMcpServers())
    assertTrue(restored.withMcpServers(emptyList()).remoteServers.isEmpty())
  }

  @Test
  fun disabledCapabilitiesRetainTheirConfiguration() {
    val settings = AgentSettings(
      mcpEndpoint = "https://example.org/mcp",
      mcpToken = "secret",
      mcpEnabled = false,
      scriptEnabled = false,
      disabledSkills = setOf(AgentSkill.REIMBURSEMENT),
      skillNotes = mapOf(AgentSkill.REIMBURSEMENT to "按项目分组"),
    )
    val restored = Json.decodeFromString<AgentSettings>(Json.encodeToString(AgentSettings.serializer(), settings))

    assertEquals(settings, restored)
    assertFalse(restored.hasEnabledMcp)
    assertFalse(restored.isSkillEnabled(AgentSkill.RECONCILE))
    assertFalse(restored.isSkillEnabled(AgentSkill.REIMBURSEMENT))
    assertTrue(restored.isSkillEnabled(AgentSkill.MONTHLY_REVIEW))
    assertTrue(restored.copy(mcpEnabled = true).hasEnabledMcp)
    assertTrue(restored.copy(scriptEnabled = true).isSkillEnabled(AgentSkill.RECONCILE))
  }
}
