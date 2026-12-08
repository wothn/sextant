package com.sextant.app.ui

import android.graphics.Insets
import android.view.WindowInsets
import androidx.activity.ComponentDialog
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import com.sextant.app.MainActivity
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class QuickEntryKeyboardTest {
  @get:Rule val compose = createEmptyComposeRule()

  @Test fun backWithKeyboardKeepsTheDraftUntilAnotherBack() {
    ActivityScenario.launch(MainActivity::class.java).use {
      compose.waitUntil(15000) { compose.onAllNodesWithText("记一笔").fetchSemanticsNodes().isNotEmpty() }
      compose.onNodeWithText("记一笔").performClick()
      val amount = compose.onNodeWithContentDescription("金额")
      amount.assertIsFocused().performTextInput("12.34")
      val sheet = compose.runOnIdle { ShadowDialog.getLatestDialog() as ComponentDialog }
      fun dispatchIme(visible: Boolean) = compose.runOnIdle {
        val type = WindowInsets.Type.ime()
        val insets = WindowInsets.Builder().setInsets(type, if (visible) Insets.of(0, 0, 0, 300) else Insets.NONE)
          .setVisible(type, visible).build()
        sheet.window!!.decorView.dispatchApplyWindowInsets(insets)
      }
      dispatchIme(true)
      compose.runOnIdle { sheet.onBackPressedDispatcher.onBackPressed() }
      amount.assertTextContains("12.34")
      compose.onNodeWithText("放弃这笔记录？").assertDoesNotExist()
      dispatchIme(false)
      compose.runOnIdle { sheet.onBackPressedDispatcher.onBackPressed() }
      compose.onNodeWithText("放弃这笔记录？").assertExists()
    }
  }
}
