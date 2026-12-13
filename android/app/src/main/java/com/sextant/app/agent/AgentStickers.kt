package com.sextant.app.agent

import com.sextant.app.R
import com.sextant.app.data.AgentMessage

internal val agentStickers = mapOf(
  "收到" to R.drawable.sticker_salute,
  "倾听" to R.drawable.sticker_listen,
  "怀疑" to R.drawable.sticker_doubt,
  "得意" to R.drawable.sticker_smug,
  "计算" to R.drawable.sticker_calculate,
  "核对" to R.drawable.sticker_check,
  "长小票" to R.drawable.sticker_receipt,
  "存钱" to R.drawable.sticker_save,
  "递茶" to R.drawable.sticker_tea,
  "拥抱" to R.drawable.sticker_hug,
  "加油" to R.drawable.sticker_cheer,
  "晚安" to R.drawable.sticker_sleep,
  "扶额" to R.drawable.sticker_sigh,
  "吃惊" to R.drawable.sticker_shock,
  "偷笑" to R.drawable.sticker_laugh,
  "庆祝" to R.drawable.sticker_celebrate,
)

private val marker = Regex("""(?m)^[ \t]*【表情[：:]([^】\r\n]{1,24})】[ \t]*\r?$""")
private val paragraphs = Regex("\\r?\\n[ \\t]*\\r?\\n")

// Keep the original tool transcript intact. Only the display message carries a local sticker.
internal fun AgentMessage.extractSticker(hasDraft: Boolean): AgentMessage {
  if (role != "assistant" || "【表情" !in text || "```" in text || "~~~" in text) return this
  val matches = marker.findAll(text).toList()
  if (matches.isEmpty()) return this
  val chosen = matches.firstOrNull { it.groupValues[1] in agentStickers }
  val before = chosen?.let { marker.replace(text.take(it.range.first), "").trim() }.orEmpty()
  val index = if (before.isEmpty()) 0 else before.split(paragraphs).size
  val content = marker.replace(text, "").trim().replace(Regex("(\\r?\\n){3,}"), "\n\n")
  val allowed = !hasDraft && sources.isEmpty() && reports.isEmpty() && details.isEmpty()
  val label = chosen?.groupValues?.get(1)?.takeIf { allowed }
  return copy(text = when {
    content.isNotBlank() || label != null -> content
    hasDraft -> "请查看下方的确认卡片。"
    else -> "（表情暂不可用）"
  }, sticker = label, stickerIndex = if (label == null) 0 else index)
}

internal fun stickerPreview(output: String, running: Boolean): String {
  if ("【" !in output || "```" in output || "~~~" in output) return output
  val cleaned = marker.replace(output, "")
  val tail = cleaned.substringAfterLast('\n').trimStart()
  return if (running && tail.isNotEmpty() && ("【表情：".startsWith(tail) ||
      (tail.startsWith("【表情") && '】' !in tail && tail.length < 32))) {
    cleaned.substringBeforeLast('\n', "")
  } else cleaned
}
