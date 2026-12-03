package com.sextant.app.update

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import com.sextant.app.MainActivity
import com.sextant.app.SextantApplication
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class SettingsUpdateDialogTest {
  @get:Rule val compose = createEmptyComposeRule()

  @Test fun manualFeedbackAppearsOnSettingsAndLateResultsStayDismissedAfterNavigation() {
    val app = RuntimeEnvironment.getApplication() as SextantApplication
    app.getSharedPreferences("app_updates", 0).edit().putLong("last_check", System.currentTimeMillis()).commit()
    val response = CompletableDeferred<Unit>()
    var requests = 0
    val client = HttpClient(MockEngine {
      if (++requests == 2) response.await()
      respond("", HttpStatusCode.NotFound)
    })
    val updates = UpdateCoordinator(app, app.applicationScope, GitHubReleaseSource(client))
    // Exercise the release-only action in CI’s debug build, with a controlled GitHub response.
    ReflectionHelpers.setField(updates, "supported", true)
    ReflectionHelpers.setField(app, "updateCoordinator", updates)
    try {
      ActivityScenario.launch(MainActivity::class.java).use {
        fun tab(name: String) = compose.onNodeWithContentDescription(name).performClick()
        fun check() {
          compose.waitUntil(15000) { compose.onAllNodesWithText("检查更新").fetchSemanticsNodes().isNotEmpty() }
          compose.onNodeWithText("检查更新").performScrollTo().performClick()
        }
        tab("设置")
        check()
        compose.waitUntil(15000) { compose.onAllNodesWithText("知道了").fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasText("当前已是最新版本") and hasAnyAncestor(isDialog())).assertIsDisplayed()
        compose.onNodeWithText("知道了").assertIsDisplayed().performClick()
        check()
        tab("概览")
        response.complete(Unit)
        compose.waitUntil(15000) { !updates.state.value.checking }
        compose.onNodeWithText("知道了").assertDoesNotExist()
        tab("设置")
        compose.onNodeWithText("知道了").assertDoesNotExist()
      }
    } finally {
      response.complete(Unit)
      client.close()
    }
  }
}
