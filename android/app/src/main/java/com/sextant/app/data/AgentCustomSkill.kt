package com.sextant.app.data

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNames

@Serializable
data class AgentSkillContent(val name: String, val description: String, val instructions: String) {
  val valid: Boolean
    get() = name.trim().length in 1..64 && description.trim().length in 1..240 &&
      instructions.trim().length in 1..MAX_INSTRUCTIONS

  internal fun trimmed() = AgentSkillContent(name.trim(), description.trim(), instructions.trim())

  companion object {
    const val MAX_INSTRUCTIONS = 24_000
  }
}

@Serializable
@OptIn(ExperimentalSerializationApi::class)
data class AgentCustomSkill(
  val id: String,
  val content: AgentSkillContent,
  @JsonNames("bound") val enabled: Boolean = false,
  val sourceUrl: String? = null,
)

@Serializable
data class AgentSkillProposal(val runId: String, val content: AgentSkillContent)

@Serializable
data class AgentSkillCandidate(val name: String, val url: String)

@Serializable
data class AgentSkillResults(val runId: String, val candidates: List<AgentSkillCandidate>)
