package com.sextant.app.ui

import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.test.core.app.ActivityScenario
import com.sextant.app.MainActivity
import com.sextant.app.SextantApplication
import com.sextant.app.data.AgentConversation
import com.sextant.app.data.AgentConversationStore
import com.sextant.app.data.AgentMessage
import com.sextant.app.data.AgentTraceEntry
import kotlinx.coroutines.runBlocking
import androidx.compose.ui.semantics.SemanticsProperties
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class AgentMarkdownChatTest {
  @get:Rule val compose = createEmptyComposeRule()

  @Test fun rendersChunksAndKeepsFormattingAfterStopAndCompletion() {
    ActivityScenario.launch(MainActivity::class.java).use {
      val coordinator = (RuntimeEnvironment.getApplication() as SextantApplication).agentCoordinator
      val store = ReflectionHelpers.getField<AgentConversationStore>(coordinator, "store")
      fun awaitText(text: String) = compose.waitUntil(15000) {
        compose.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
      }
      awaitText("助手")
      compose.onNodeWithText("助手").performClick()
      compose.waitUntil(15000) { coordinator.ready.value }
      val question = AgentMessage("user", "user", "查看明细", "run")
      val trace = AgentTraceEntry("trace", "run", "model", "生成", text = "# 月度小结\n\n| 分类 | 支出 |\n|")
      fun preview(text: String) = runBlocking {
        store.update { AgentConversation(messages = listOf(question), runId = "run", status = "running",
          trace = listOf(trace.copy(text = text))) }
      }
      // Step Compose frames independently of the recorder's cumulative snapshots.
      val clock = compose.mainClock
      clock.autoAdvance = false
      val slow = "慢速回放一段文字".repeat(9)
      val burst = slow + "👩🏽‍💻中文".repeat(36)
      fun shown(): String = compose.onAllNodesWithText("慢", substring = true, useUnmergedTree = true)
        .fetchSemanticsNodes().single().config[SemanticsProperties.Text].single().text
      try {
        preview("到家了吗？")
        clock.advanceTimeBy(128)
        compose.onNodeWithText("正在输入").assertExists()
        compose.onNodeWithText("到家了吗？").assertDoesNotExist()
        preview(slow)
        clock.advanceTimeBy(128)
        val early = shown()
        assertTrue(early.length in 1 until slow.length && slow.startsWith(early))
        clock.advanceTimeBy(500)
        assertEquals(slow, shown())
        preview(burst)
        clock.advanceTimeBy(96)
        val middle = shown()
        assertTrue(middle.length in slow.length + 1 until burst.length && burst.startsWith(middle))
        val boundaries = android.icu.text.BreakIterator.getCharacterInstance().apply { setText(burst) }
        assertTrue(boundaries.isBoundary(middle.length))
        clock.advanceTimeBy(400)
        assertEquals(burst, shown())
      } finally {
        clock.autoAdvance = true
      }
      preview(trace.text)
      awaitText("月度小结")
      val table = trace.text + " --- | --- |\n| 餐饮 | 30 |\n\n"
      preview(table + "```text\n首行\n未闭合")
      awaitText("餐饮 ")
      awaitText("首行\n未闭合")
      clock.autoAdvance = false
      try {
        preview(table + "```text\n首行\n未闭合但已收到的尾字")
        clock.advanceTimeByFrame()
        compose.onNodeWithContentDescription("停止任务").performClick()
      } finally {
        clock.autoAdvance = true
      }
      compose.waitUntil(15000) { coordinator.state.value.status == "cancelled" }
      awaitText("月度小结")
      awaitText("餐饮 ")
      awaitText("首行\n未闭合但已收到的尾字")
      preview("## 修订结果\n\n**结余**")
      awaitText("修订结果")
      val longReply = "## 修订结果\n\n" + (1..35).joinToString("\n\n") { "明细第${it}行" }
      preview(longReply)
      awaitText("明细第35行")
      compose.onNode(hasScrollToIndexAction()).performTouchInput { swipeDown() }
      compose.onNodeWithContentDescription("回到底部").assertExists()
      val anchor = compose.onNodeWithText("明细第30行", useUnmergedTree = true)
      val beforeAppend = anchor.fetchSemanticsNode().positionInRoot.y
      preview(longReply + "\n\n追加")
      awaitText("追加")
      assertEquals(beforeAppend, anchor.fetchSemanticsNode().positionInRoot.y, 1f)
      compose.onNodeWithContentDescription("回到底部").assertExists().performClick()
      runBlocking { store.update { it.copy(status = "completed", messages = listOf(question,
        AgentMessage("answer", "assistant", "## 修订结果\n\n**最终结余**", "run"))) } }
      awaitText("最终结余")
      compose.onNodeWithContentDescription("朗读回复").assertExists()

      val chat = AgentMessage("next", "user", "刚到家", "chat")
      runBlocking { store.update { AgentConversation(messages = listOf(chat), runId = "chat", status = "running") } }
      awaitText("正在输入")
      clock.autoAdvance = false
      try {
        runBlocking { store.update { it.copy(status = "completed", messages = listOf(chat,
          AgentMessage("reply", "assistant", "辛苦啦。\n\n早点休息。", "chat"))) } }
        clock.advanceTimeBy(160)
        compose.onNodeWithText("辛苦啦。").assertExists()
        compose.onNodeWithText("早点休息。").assertDoesNotExist()
        clock.advanceTimeBy(800)
        compose.onNodeWithText("早点休息。").assertExists()
        compose.onNodeWithText("正在输入").assertDoesNotExist()
        compose.onNodeWithContentDescription("朗读回复").assertExists()
        runBlocking { store.update { it.copy(messages = listOf(chat,
          AgentMessage("solo", "assistant", "", "chat", sticker = "递茶"))) } }
        clock.advanceTimeBy(400)
        compose.onNodeWithContentDescription("六分仪表情：递茶").assertExists()
        compose.onNodeWithContentDescription("朗读回复").assertDoesNotExist()
      } finally {
        clock.autoAdvance = true
      }
    }
  }
}
