package com.sextant.app.ui

import android.Manifest
import android.graphics.Insets
import android.view.WindowInsets
import android.view.WindowInsetsAnimation
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import com.sextant.app.MainActivity
import com.sextant.app.SextantApplication
import org.junit.Assert.assertTrue
import kotlin.math.abs
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class AgentComposerTransitionTest {
  @get:Rule val compose = createEmptyComposeRule()

  @Test fun homeAssistantExpandsAndCollapsesTheSameDraft() {
    ActivityScenario.launch(MainActivity::class.java).use { scenario ->
      val coordinator = (RuntimeEnvironment.getApplication() as SextantApplication).agentCoordinator
      compose.waitUntil(15000) { compose.onAllNodesWithText("助手").fetchSemanticsNodes().isNotEmpty() }
      compose.onNodeWithText("助手").performClick()
      compose.waitUntil(15000) { coordinator.ready.value }
      compose.onNodeWithText("账本助手").assertExists()
      val input = compose.onNode(hasSetTextAction())
      val attach = compose.onNodeWithContentDescription("添加附件")
      val imeType = WindowInsets.Type.ime()
      fun imeInsets(bottom: Int) = WindowInsets.Builder()
        .setInsets(imeType, Insets.of(0, 0, 0, bottom)).setVisible(imeType, bottom > 0).build()
      fun dispatchIme(visible: Boolean) = scenario.onActivity { activity ->
        activity.window.decorView.dispatchApplyWindowInsets(imeInsets(if (visible) 300 else 0))
      }

      val compactInput = input.fetchSemanticsNode().boundsInRoot
      val compactAttach = attach.fetchSemanticsNode().boundsInRoot
      assertTrue(compactAttach.right <= compactInput.left)
      compose.onNodeWithContentDescription("本轮工具").assertDoesNotExist()

      val clock = compose.mainClock
      clock.autoAdvance = false
      val movingInput = try {
        input.performClick()
        clock.advanceTimeBy(100)
        input.fetchSemanticsNode().boundsInRoot
      } finally {
        clock.autoAdvance = true
      }
      input.assertIsFocused()
      dispatchIme(true)
      input.performTextInput("午饭 32 元\n交通 8 元")
      val expandedInput = input.fetchSemanticsNode().boundsInRoot
      val expandedAttach = attach.fetchSemanticsNode().boundsInRoot
      assertTrue(movingInput.width > compactInput.width)
      assertTrue(expandedInput.width > movingInput.width)
      assertTrue(expandedAttach.top >= expandedInput.bottom - 1f)
      assertTrue(expandedAttach.bottom < compactAttach.bottom)
      compose.onNodeWithContentDescription("本轮工具").assertExists()
      compose.onNodeWithContentDescription("发送").assertExists()

      // The platform announces the hide destination before delivering the
      // animated insets. Step individual frames, without advancing a local
      // 240ms collapse animation: width must already follow IME height.
      val hide = WindowInsetsAnimation(imeType, null, 300L)
      scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
      clock.autoAdvance = false
      try {
        scenario.onActivity { activity ->
          val decor = activity.window.decorView
          decor.dispatchWindowInsetsAnimationPrepare(hide)
          decor.dispatchApplyWindowInsets(imeInsets(0))
          decor.dispatchWindowInsetsAnimationStart(hide,
            WindowInsetsAnimation.Bounds(Insets.NONE, Insets.of(0, 0, 0, 300)))
        }
        fun frame(bottom: Int) {
          scenario.onActivity { activity ->
            hide.fraction = 1f - bottom / 300f
            activity.window.decorView.dispatchWindowInsetsAnimationProgress(imeInsets(bottom), listOf(hide))
          }
          clock.advanceTimeByFrame()
          compose.waitForIdle()
          val currentWidth = input.fetchSemanticsNode().boundsInRoot.width
          val expectedWidth = compactInput.width + (expandedInput.width - compactInput.width) * bottom / 300f
          assertTrue("IME $bottom: expected $expectedWidth, got $currentWidth", abs(expectedWidth - currentWidth) <= 3f)
          assertTrue("IME $bottom: attachment bottom must share the keyboard frame",
            abs(attach.fetchSemanticsNode().boundsInRoot.bottom - (compactAttach.bottom - bottom)) <= 12f)
        }
        frame(300)
        frame(225)
        frame(150)
        frame(75)
        frame(0)
        scenario.onActivity { it.window.decorView.dispatchWindowInsetsAnimationEnd(hide) }
        clock.advanceTimeByFrame()
        assertTrue(abs(input.fetchSemanticsNode().boundsInRoot.width - compactInput.width) <= 3f)
      } finally {
        clock.autoAdvance = true
      }
      compose.onNodeWithText("账本助手").assertExists()
      input.assertTextContains("午饭 32 元", substring = true)
      assertTrue(attach.fetchSemanticsNode().boundsInRoot.right <= input.fetchSemanticsNode().boundsInRoot.left)
      compose.onNodeWithContentDescription("本轮工具").assertDoesNotExist()

      compose.onNodeWithContentDescription("发送").assertExists()
      input.performClick()
      input.assertIsFocused().assertTextContains("午饭 32 元\n交通 8 元")
      dispatchIme(true)
      compose.waitForIdle()
      dispatchIme(false)
      compose.onNodeWithText("账本助手").assertExists()
      input.assertTextContains("午饭 32 元", substring = true)
      compose.onNodeWithContentDescription("本轮工具").assertDoesNotExist()
      scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
      compose.onNodeWithText("助手").assertExists()
      compose.onNodeWithText("助手").performClick()
      attach.performClick()
      compose.onNodeWithText("拍照").assertExists()
      compose.onNodeWithText("添加图片").assertExists()
      compose.onNodeWithText("添加文件").assertExists()
    }
  }

  @Test fun compactSendStillUsesTheExistingValidationAndKeepsTheDraft() {
    ActivityScenario.launch(MainActivity::class.java).use { scenario ->
      val app = RuntimeEnvironment.getApplication() as SextantApplication
      shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
      compose.waitUntil(15000) { compose.onAllNodesWithText("助手").fetchSemanticsNodes().isNotEmpty() }
      compose.onNodeWithText("助手").performClick()
      compose.waitUntil(15000) { app.agentCoordinator.ready.value }
      val input = compose.onNode(hasSetTextAction())
      input.performClick().performTextInput("测试草稿")
      scenario.onActivity { activity ->
        val type = WindowInsets.Type.ime()
        activity.window.decorView.dispatchApplyWindowInsets(WindowInsets.Builder()
          .setInsets(type, Insets.of(0, 0, 0, 300)).setVisible(type, true).build())
      }
      compose.waitForIdle()
      scenario.onActivity { activity ->
        activity.onBackPressedDispatcher.onBackPressed()
        val type = WindowInsets.Type.ime()
        activity.window.decorView.dispatchApplyWindowInsets(WindowInsets.Builder()
          .setInsets(type, Insets.NONE).setVisible(type, false).build())
      }
      compose.onNodeWithContentDescription("本轮工具").assertDoesNotExist()
      compose.onNodeWithContentDescription("发送").performClick()
      compose.waitUntil(15000) { app.agentCoordinator.error.value?.contains("API Key") == true }
      input.assertTextContains("测试草稿")
    }
  }

  @Test fun expandButtonStillAllowsModelSelection() {
    ActivityScenario.launch(MainActivity::class.java).use {
      val coordinator = (RuntimeEnvironment.getApplication() as SextantApplication).agentCoordinator
      compose.waitUntil(15000) { compose.onAllNodesWithText("助手").fetchSemanticsNodes().isNotEmpty() }
      compose.onNodeWithText("助手").performClick()
      compose.waitUntil(15000) { coordinator.ready.value }
      compose.onNodeWithContentDescription("展开输入").performClick()
      compose.onNode(hasSetTextAction()).assertIsFocused()
      compose.onNodeWithText("deepseek-flash").performClick()
      compose.onNodeWithText("选择模型").assertExists()
    }
  }
}
