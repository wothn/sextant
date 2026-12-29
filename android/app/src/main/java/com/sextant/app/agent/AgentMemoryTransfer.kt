package com.sextant.app.agent

import com.sextant.app.data.*
import java.time.LocalDate
import kotlinx.serialization.Required
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Explicit personal export, separate from ledger backups. Never import identities or receipts. */
@Serializable
private data class MemoryFile(
  @Required val format: String = "sextant-memories",
  @Required val version: Int = 1,
  val entries: List<PortableMemory>,
)

@Serializable
private data class PortableMemory(
  val text: String, val kind: String, val status: PlanStatus, val archived: Boolean,
  val paused: Boolean, val expiresAt: Long?, val eventDate: String?, val time: Long,
)

internal fun MemoryState.exportMemories() = Json.encodeToString(MemoryFile(entries = entries.map {
  PortableMemory(it.text, it.kind, it.status, it.archived, it.paused, it.expiresAt, it.eventDate, it.time)
}))

internal fun MemoryState.importPreview(content: String): List<PersonalMemory> {
  val file = Json.decodeFromString<MemoryFile>(content)
  require(file.format == "sextant-memories" && file.version == 1 && file.entries.size <= 300)
  val existing = entries.mapTo(mutableSetOf()) { memoryKey(it.text) }
  return file.entries.mapNotNull {
    require(it.kind in memoryKinds && validMemory(it.text) && memoryKey(it.text).isNotEmpty())
    require(it.kind == "计划" || it.status == PlanStatus.ACTIVE)
    it.eventDate?.let(LocalDate::parse)
    if (!existing.add(memoryKey(it.text))) return@mapNotNull null
    // Imported text has not been reviewed as a standing agreement on this device.
    PersonalMemory(it.text, kind = it.kind, status = it.status, archived = it.archived,
      paused = true, expiresAt = it.expiresAt, eventDate = it.eventDate, time = it.time)
  }.also { require(it.size + entries.size <= 300) }
}
