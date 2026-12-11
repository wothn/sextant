package com.sextant.app.agent

import ai.koog.agents.core.tools.SimpleTool
import ai.koog.serialization.typeToken
import com.sextant.app.data.AgentConversationStore
import com.sextant.app.data.AgentCustomSkill
import com.sextant.app.data.AgentSkill
import com.sextant.app.data.AgentSkillContent
import com.sextant.app.data.AgentSkillCandidate
import com.sextant.app.data.AgentSkillProposal
import com.sextant.app.data.AgentSkillResults
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
internal data class ReadSkillArgs(val id: String)

@Serializable
internal data class FindSkillsArgs(val query: String)

@Serializable
internal data class PreviewSkillArgs(val url: String)

internal fun agentSkillTools(
  enabledSkills: List<AgentCustomSkill>, store: AgentConversationStore, runId: String,
  attemptId: String?, trace: AgentTraceRecorder,
): List<SimpleTool<*>> = buildList {
  suspend fun showResults(candidates: List<AgentSkillCandidate>) {
    store.update { state ->
      check(state.ownsRun(runId, attemptId)) { "当前任务已停止或切换" }
      if (candidates.isEmpty()) return@update state
      val previous = state.skillResults?.takeIf { it.runId == runId }?.candidates.orEmpty()
      state.copy(skillResults = AgentSkillResults(runId, (previous + candidates).distinctBy { it.url }))
    }
  }
  add(object : SimpleTool<FindSkillsArgs>(
    typeToken<FindSkillsArgs>(), "find_skills",
    "仅在用户要找可安装技能时，按通用任务关键词搜索 skills.sh。查询会发送到公共目录，不要包含账本数据、个人资料或凭据。",
  ) {
    override suspend fun execute(args: FindSkillsArgs) = trace.tool("find_skills", "", "正在搜索公开技能…") {
      toolResult({ "已搜索技能目录" }) {
        val candidates = AgentSkillCatalog().search(args.query)
        showResults(candidates)
        Json.encodeToString(candidates)
      }
    }
  })
  add(object : SimpleTool<PreviewSkillArgs>(
    typeToken<PreviewSkillArgs>(), "preview_skill_install",
    "在用户要求从公开 GitHub SKILL.md 或 skills.sh 链接安装时展示预览入口。用户点开并确认后才会安装。",
  ) {
    override suspend fun execute(args: PreviewSkillArgs) = trace.tool("preview_skill_install", "", "正在准备安装入口…") {
      toolResult({ "已展示技能安装入口" }) {
        val source = parseAgentSkillSource(args.url)
        showResults(listOf(AgentSkillCandidate("查看技能", source.url)))
        "请用户点击对话中的预览入口查看并安装。"
      }
    }
  })
  if (enabledSkills.isNotEmpty()) add(object : SimpleTool<ReadSkillArgs>(
    typeToken<ReadSkillArgs>(), "read_skill", "读取与当前任务匹配且已启用的技能全文。传入目录中的 id。",
  ) {
    override suspend fun execute(args: ReadSkillArgs) = trace.tool("read_skill", "", "正在读取技能…") {
      toolResult({ "已读取技能" }) {
        val skill = requireNotNull(enabledSkills.firstOrNull { it.id == args.id }) { "该技能不在可用目录中" }
        Json.encodeToString(AgentSkillContent.serializer(), skill.content)
      }
    }
  })
  add(object : SimpleTool<AgentSkillContent>(
    typeToken<AgentSkillContent>(), "draft_skill",
    "仅在用户要求创建技能或保存可复用流程时使用。提交名称、用途和完整 Markdown 指令，交给用户审阅。不要把本次账单明细、个人资料或凭据写进技能。",
  ) {
    override suspend fun execute(args: AgentSkillContent) = trace.tool("draft_skill", "", "正在起草技能…") {
      toolResult({ "已生成待审阅的技能草稿" }) {
        val content = args.trimmed()
        require(content.valid) { "请填写名称（最多 64 字）、用途（最多 240 字）和正文（最多 ${AgentSkillContent.MAX_INSTRUCTIONS} 字）" }
        store.update { state ->
          check(state.ownsRun(runId, attemptId)) { "当前任务已停止或切换" }
          state.copy(skillProposal = AgentSkillProposal(runId, content))
        }
        "技能草稿已展示，等待用户审阅和保存。"
      }
    }
  })
}

internal fun AgentSkill.instructions(): String = when (this) {
  AgentSkill.NONE -> ""
  AgentSkill.RECONCILE -> """
    本轮使用账单对账流程。先确认附件结构、账单周期、币种和金额正负含义。
    只使用授权文件和账本快照。用脚本读取账单并按日期范围查询账本，以整数分和日期比较。
    逐笔一对一匹配，分别列出仅在账单、仅在账本、金额冲突和多笔候选。重复行不能相互抵销。
    范围过大时需分批，核对总数，清楚标明覆盖范围；金额、日期、支付状态缺失时向用户确认。
    在报告中保留供用户核对的行号，确认漏记之后才根据用户选中的记录生成草稿。
    输出 xlsx 时将首列命名为「对账状态」。只给确认为「仅在账单」且金额、日期、方向完整的条目使用「待补记」，用户可在表格中点选这些行。
  """.trimIndent()
  AgentSkill.MONTHLY_REVIEW -> """
    本轮使用月度复盘流程。按设备时区确定月份边界和截至日期。
    使用现有消费统计口径，按分类汇总，并用同等时长的上一期比较；区分预算、已发生流水和计划。
    给出主要变化及其分类依据，报告用 Markdown，适合比较的序列可用条形图。
  """.trimIndent()
  AgentSkill.REIMBURSEMENT -> """
    本轮使用报销整理流程。从已授权文件和用户指定的账本范围提取日期、商户、金额、币种和凭证来源。
    标出缺项、重复候选及未核实条目，分币种汇总。导出时优先使用工作簿，补充来源行号，等待用户核对。
  """.trimIndent()
}.let { if (it.isEmpty()) it else "\n\n$it" }
