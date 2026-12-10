package com.sextant.app.ui

import ai.koog.agents.core.tools.SimpleTool
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import com.sextant.app.MainActivity
import com.sextant.app.SextantApplication
import com.sextant.app.agent.*
import com.sextant.app.data.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class AgentManagementChatTest {
  @get:Rule val compose = createEmptyComposeRule()

  private fun awaitText(text: String) = compose.waitUntil(15000) {
    compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
  }

  @Suppress("UNCHECKED_CAST")
  @Test fun managementToolsWaitForCardAndThemeCanBeUndone() {
    ActivityScenario.launch(MainActivity::class.java).use {
      val app = RuntimeEnvironment.getApplication() as SextantApplication
      val repo = app.repository
      val coordinator = app.agentCoordinator
      val store = ReflectionHelpers.getField<AgentConversationStore>(coordinator, "store")
      val run = "management-test"
      val tools = managementTools(repo, store, run, null, AgentTraceRecorder(store, run))
      val change = tools.single { it.name == "prepare_management_change" } as SimpleTool<ManagementChange>
      val preference = tools.single { it.name == "set_preference" } as SimpleTool<PreferenceArgs>
      awaitText("助手")
      compose.onNodeWithText("助手").performClick()
      compose.waitUntil(15000) { coordinator.ready.value }
      fun begin() = runBlocking { store.update { AgentConversation(runId = run, status = "running",
        messages = listOf(AgentMessage("question", "user", "管理账本", run))) } }
      fun finish() = runBlocking { store.update { it.copy(status = "completed") } }
      fun decide(approve: Boolean) {
        val button = if (approve) "确认保存" else "拒绝"
        awaitText(button)
        compose.onNodeWithText(button).performClick()
        compose.waitUntil(15000) { coordinator.state.value.drafts.single().status == if (approve) "applied" else "rejected" }
      }
      fun propose(args: ManagementChange) {
        begin()
        runBlocking { assertTrue(change.execute(args).contains("等待用户确认")) }
        finish()
      }
      val category = ManagementChange(ManagementOperation.AddCategory, name = "工具测试分类")
      propose(category)
      assertFalse(runBlocking { repo.listCategories().any { it.name == category.name } })
      decide(false)
      assertFalse(runBlocking { repo.listCategories().any { it.name == category.name } })
      propose(category)
      val savedCategoryDraft = coordinator.state.value.drafts.single()
      decide(true)
      // Retrying after the Room receipt was committed must not create another category.
      runBlocking { repo.applyAgentDraft(savedCategoryDraft) }
      val categoryId = runBlocking { repo.listCategories().single { it.name == category.name }.id }
      for (target in listOf(null, categoryId)) {
        propose(ManagementChange(ManagementOperation.SetBudget, categoryId = target, amountCents = 9900, scope = "ThisMonth"))
        decide(true)
        assertTrue(runBlocking { repo.database.budgetRuleDao().listAll().any { it.categoryId == target.orEmpty() && it.amountCents == 9900L && it.onlyThisMonth } })
      }
      propose(ManagementChange(ManagementOperation.AddMethod, name = "工具测试来源"))
      decide(true)
      val method = runBlocking { repo.database.paymentMethodDao().listAllForBackup().single { it.name == "工具测试来源" } }
      propose(ManagementChange(ManagementOperation.AddRecurring, name = "房租", amountCents = 50000,
        startDate = "2026-12-01", categoryId = categoryId, paymentMethodId = method.id))
      decide(true)
      val recurring = runBlocking { repo.database.recurringExpenseDao().listAll().single { it.name == "房租" } }
      assertEquals(method.id, recurring.paymentMethodId)
      propose(ManagementChange(ManagementOperation.PauseRecurring, id = recurring.id))
      runBlocking { repo.setRecurringExpenseActive(recurring.id, false) }
      awaitText("确认保存")
      compose.onNodeWithText("确认保存").performClick()
      awaitText("草稿涉及的数据已变化，请重新生成")
      compose.onNodeWithText("知道了").performClick()
      assertEquals("pending", coordinator.state.value.drafts.single().status)
      propose(ManagementChange(ManagementOperation.EditRecurring, id = recurring.id, note = "已搬家"))
      decide(true)
      assertEquals("已搬家", runBlocking { repo.database.recurringExpenseDao().listAll().single { it.id == recurring.id }.note })
      propose(ManagementChange(ManagementOperation.ClearBudget, categoryId = categoryId, scope = "ThisMonth"))
      decide(true)
      assertEquals(0L, runBlocking { repo.database.budgetRuleDao().listAll().single { it.categoryId == categoryId }.amountCents })
      propose(ManagementChange(ManagementOperation.DisableMethod, id = method.id))
      decide(true)
      assertFalse(runBlocking { repo.database.paymentMethodDao().findById(method.id)!!.isActive })
      propose(ManagementChange(ManagementOperation.ArchiveCategory, id = categoryId))
      decide(true)
      assertFalse(runBlocking { repo.listCategories().any { it.id == categoryId } })
      begin()
      val before = runBlocking { repo.loadThemePreference() }
      runBlocking {
        val builtIn = repo.database.paymentMethodDao().listAllForBackup().first { it.isBuiltIn }
        assertTrue(change.execute(ManagementChange(ManagementOperation.DeleteMethod, id = builtIn.id)).contains("error"))
        assertTrue(change.execute(ManagementChange(ManagementOperation.SetBudget, name = "餐饮", scope = "ThisMonth", amountCents = 100)).contains("error"))
        assertTrue(preference.execute(PreferenceArgs("api_key", "dark")).contains("error"))
        assertTrue(preference.execute(PreferenceArgs("theme", "other")).contains("error"))
        preference.execute(PreferenceArgs("theme", "dark"))
        assertEquals(ThemePreference.Dark, repo.loadThemePreference())
      }
      finish()
      awaitText("撤销")
      compose.onNodeWithText("撤销").performClick()
      compose.waitUntil(15000) { coordinator.state.value.drafts.single().status == "undone" }
      assertEquals(before, runBlocking { repo.loadThemePreference() })
    }
  }
}
