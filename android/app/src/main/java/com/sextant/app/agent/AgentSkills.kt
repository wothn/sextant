package com.sextant.app.agent

import com.sextant.app.data.AgentSkill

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
