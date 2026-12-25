package com.sextant.app.agent

import ai.koog.agents.core.tools.SimpleTool
import ai.koog.serialization.typeToken
import com.sextant.app.data.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.UUID
import com.sextant.app.ui.util.categoryColorOptions

@Serializable
internal data class PreferenceArgs(val key: String, val value: String)

@Serializable
internal data class ManagementListArgs(val domain: String, val offset: Int = 0)

internal fun managementTools(repository: SextantRepository, store: AgentConversationStore, runId: String,
  attemptId: String?, trace: AgentTraceRecorder): List<SimpleTool<*>> {
  suspend fun enqueue(draft: AgentDraft): String {
    store.update { state ->
      require(state.ownsRun(runId, attemptId)) { "任务已停止" }
      val retained = state.drafts.map {
        if (it.transactionId == draft.transactionId && it.status == "pending") it.copy(status = "superseded") else it
      }
      require(retained.count { it.runId == runId && it.awaitingInput } < 20) { "一次最多准备20项变更" }
      state.copy(drafts = retained + draft)
    }
    return "等待用户确认：" + draft.description
  }
  return listOf(
    object : SimpleTool<PreferenceArgs>(typeToken<PreferenceArgs>(), "set_preference",
      "按用户请求设置黑白主题。仅支持 key=theme，value=system/light/dark，展示可撤销的主题变更卡。") {
      override suspend fun execute(args: PreferenceArgs) = trace.tool(name, Json.encodeToString(args), "正在准备主题变更…") {
        toolResult({ it }) {
          require(args.key == "theme") { "不支持的偏好" }
          require(args.value != "dynamic") { "当前支持跟随系统、浅色和深色" }
          val theme = agentTheme(args.value)
          val previous = repository.loadThemePreference()
          if (previous == theme) "当前已经使用该主题" else {
            val draft = AgentDraft(UUID.randomUUID().toString(), runId,
            "preference", "preference:theme", description = "显示主题：${previous.label()} → ${theme.label()}",
            themeValue = theme.storageValue, previousTheme = previous.storageValue)
            enqueue(draft)
            val saved = store.update { state ->
              require(state.ownsRun(runId, attemptId) && draft in state.drafts) { "任务已停止" }
              val receipt = repository.applyAgentDraft(draft)
              state.copy(drafts = state.drafts.map {
                if (it.id == draft.id) it.copy(status = "applied", result = receipt) else it
              })
            }
            requireNotNull(saved.drafts.single { it.id == draft.id }.result)
          }
        }
      }
    },
    object : SimpleTool<ManagementChange>(typeToken<ManagementChange>(), "prepare_management_change",
      "预算、周期支出、分类或支付来源变更草稿。先用 list_management 查目标 ID。预算 categoryId 留空代表总预算，scope 必填 ThisMonth 或 FromThisMonth。金额单位分，日期 YYYY-MM-DD。编辑仅提供需改变的字段，空字符串移除父分类、周期分类、来源或结束日期。分类 type=expense/income，颜色选项：${categoryColorOptions.joinToString { "${it.second}=${it.first}" }}。周期 cycle=weekly/monthly/quarterly/semiannual/yearly/custom_days。") {
      override suspend fun execute(args: ManagementChange) = trace.tool(name, Json.encodeToString(args), "正在准备管理草稿…") {
        toolResult({ it }) {
          val plan = repository.managementPlan(args)
          val id = UUID.randomUUID().toString()
          val target = when (args.operation) {
            ManagementOperation.SetBudget, ManagementOperation.ClearBudget -> "budget:${args.categoryId.orEmpty()}"
            else -> "management:${args.id ?: id}"
          }
          enqueue(AgentDraft(id, runId, "management", target, description = plan.preview, management = args, managementSnapshot = plan.snapshot))
        }
      }
    },
    object : SimpleTool<ManagementListArgs>(typeToken<ManagementListArgs>(), "list_management",
      "查询指定管理项目的当前记录及 ID，domain 为 categories、methods、recurring 或 budgets。每页最多 50 条，offset 从 0 起。") {
      override suspend fun execute(args: ManagementListArgs) = trace.tool(name, Json.encodeToString(args), "正在读取管理项目…") {
        toolResult({ "已读取管理项目" }) {
          val db = repository.database
          require(args.offset >= 0) { "offset 不能小于零" }
          val rows = when (args.domain) {
            "categories" -> db.categoryDao().listAllForBackup()
            "methods" -> db.paymentMethodDao().listAllForBackup()
            "recurring" -> db.recurringExpenseDao().listAll()
            "budgets" -> db.budgetRuleDao().listAll()
            else -> error("不支持的管理项目")
          }
          "共 ${rows.size} 条，offset=${args.offset}\n" + rows.drop(args.offset).take(50).joinToString("\n")
        }
      }
    },
  )
}
