package com.sextant.app

import com.sextant.app.agent.PUBLIC_WEB_FETCH
import com.sextant.app.agent.PUBLIC_WEB_SEARCH
import com.sextant.app.agent.ledgerInstructions
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LedgerPromptTest {
  @Test
  fun standaloneWebKeepsConversationGuidanceWithoutRemoteToolsOrMemory() {
    val prompt = ledgerInstructions(
      standaloneWeb = true, capabilities = "本轮技能说明", mcpEnabled = false, memory = null,
    )
    assertTrue("不主动问要不要记一笔" in prompt)
    assertTrue("只有应用回执能证明入账成功" in prompt)
    assertTrue("本轮技能说明" in prompt)
    assertTrue(PUBLIC_WEB_SEARCH in prompt && PUBLIC_WEB_FETCH in prompt)
    assertFalse("list_mcp_tools" in prompt)
    assertTrue("本轮长期记忆关闭" in prompt)
  }

  @Test
  fun remoteToolsAndMemoryCanBeEnabledWithoutStandaloneWeb() {
    val prompt = ledgerInstructions(
      standaloneWeb = false, capabilities = "本轮技能说明", mcpEnabled = true, memory = "本轮记忆说明",
    )
    assertFalse(PUBLIC_WEB_SEARCH in prompt || PUBLIC_WEB_FETCH in prompt)
    assertTrue("list_mcp_tools" in prompt)
    assertTrue("本轮记忆说明" in prompt)
    assertFalse("本轮长期记忆关闭" in prompt)
  }
}
