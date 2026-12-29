package com.sextant.app.agent

import com.sextant.app.data.*
import java.text.Normalizer

/** Local ranking only. These rules never handle a chat message or authorize a write. */
internal class AgentMemoryRetriever(state: MemoryState, now: Long = System.currentTimeMillis()) {
  private val available = if (state.mode == MemoryMode.OFF) emptyList() else state.entries.filter { it.usable(now) }

  // Old manual entries can be notes about a conversation. Only a clear request is a standing rule.
  fun agreements(): List<PersonalMemory> = Agreement.entries.mapNotNull { type ->
    val matches = available.filter { !it.historical && !it.automatic && it.text.agreement() == type }
    matches.distinctBy { memoryKey(it.text) }.singleOrNull()
  }

  fun topics(query: String, request: String = query): List<PersonalMemory> {
    if (available.isEmpty() || query.isBlank() || ledgerOnly(request)) return emptyList()
    val topic = Topic(query, request)
    val history = reviewing.containsMatchIn(request) && (!purchaseQuestion.matches(memoryKey(request)) ||
      Regex("曾经|以前|买过|回顾|已完成|已取消|暂缓").containsMatchIn(request))
    return available.mapNotNull { item ->
      if (item.historical && !history) return@mapNotNull null
      val score = topic.score(item)
      if (score > 0) item to score else null
    }.sortedWith(compareByDescending<Pair<PersonalMemory, Int>> { it.second }
      .thenBy { it.first.automatic }.thenByDescending { it.first.time }.thenBy { it.first.id })
      .map { it.first }.distinctBy { it.id }
  }

  fun background(query: String): List<PersonalMemory> = buildList {
    var remaining = 600
    for (item in (agreements() + topics(query)).distinctBy { it.id }) {
      if (item.text.length > remaining) continue
      add(item)
      remaining -= item.text.length
      if (size == 5) break
    }
  }
}

private val address = Regex("""(?:以后|今后|请|平时|你可以|就)*(?:叫我|称呼我|喊我)[\p{L}\p{N}·_-]{1,16}[。！!]?""")
private val replyStyle = Regex("""(?:以后|今后|请|平时|希望你|你可以)*(?:回复|回答|说话|聊天)(?:时|请|尽量|要|用)*(?:简短|简洁|短|详细|直接|温柔|中文|英文|不要用表情)(?:一点|些|点|一些)?[。！!]?""")

private val uncertainName = Regex("什么|随便|都行|可以吗|好吗|行吗|对吗|好不好")
internal enum class Agreement { NAME, REPLY_STYLE }
internal fun String.agreement(): Agreement? = when {
  address.matches(trim()) && !uncertainName.containsMatchIn(this) -> Agreement.NAME
  replyStyle.matches(trim()) -> Agreement.REPLY_STYLE
  else -> null
}

private val punctuation = Regex("""[\s\p{Z}]+|(?<!\d)\p{P}|\p{P}(?!\d)""")
internal fun memoryKey(value: String) = Normalizer.normalize(value, Normalizer.Form.NFKC)
  .lowercase().replace(punctuation, "")

private val ledgerQuery = Regex("""记账|记一笔|查账|账单|流水|收支|支出|开销|花了?多少|花费多少|多少钱|余额|支付了?|付了|扣款|\d+\s*(?:元|块|角|分钱|￥)|[¥￥]\s*\d""")
private val simpleExpense = Regex("""^[^\d]{1,20}\s*\d+(?:\.\d{1,2})?\s*[,，。]?(?:帮我记一下)?[。！! ]*$""")
private val futurePurchase = Regex("打算|准备|计划|攒钱|想要?买|想换|[a-zA-Z]")
internal fun ledgerOnly(text: String) = ledgerQuery.containsMatchIn(text) ||
  (simpleExpense.matches(text) && !futurePurchase.containsMatchIn(text))

private val reviewing = Regex("忘|删除|不再记|别再记|回顾|以前|之前|原来|曾经|当时|想过|买过|还记得|修正|更正|改成|更新|恢复|重新|暂缓|完成|取消|归档")
private val purchasing = Regex("想要?买|要买|准备买|准备换|打算买|打算换|买入|攒钱.{0,8}买|购买|想换|计划买|入手")
private val noPurchase = Regex("不(?:再|想|打算|准备|需要|会|用|考虑|要){0,4}买|不购买|不换|不想换|取消.{0,6}(?:买|购|换)")
private val purchaseQuestion = Regex("^(?:你|还在|还|记得|记不记得|我|们|的|之前|以前|上次|原来|现在|有|什么|哪些|准备|打算|计划|想|要|攒钱|都|那个|曾经){0,15}(?:买|购买|换|入手|购物|购置)(?:点|过|个|的|什么|啥|哪些|哪几样|东西|计划|愿望|意向|清单|目标|来着|吗|呢){0,8}$")
private val nameQuestion = Regex("^(?:你|还|记得|记不记得|我|的|怎么|应该|该){0,10}(?:叫我|称呼我|我的名字|昵称|名字|我叫|我是谁|称呼)(?:什么|啥|来着|吗|呢|是){0,6}$")
private val filler = Regex("你还记得|记不记得|还记得|记得|记忆|忘记|忘掉|不要再记|叫什么|什么|怎么|之前|上次|那个|那台|那件|我们|我的|以后|帮我|请问|准备|打算|计划|想要|想买|一个|一台|一本|一只|了一|买了|的事|最近|还在|要不要|喜欢|来着|[我你吗呢呀的了吧]")
private val computer = Regex("电脑|笔电|macbook|laptop|thinkpad")
private val laptopHint = Regex("台|换|配置|内存|显卡|开机|处理器|屏幕|键盘")
private val stationery = Regex("文具|纸|一本|本子|手帐|手账|横线|书写")
private val camera = Regex("相机|微单|单反|无反")

internal fun memoryEntities(text: String): Set<String> = buildSet {
  if (computer.containsMatchIn(text) || ("笔记本" in text && laptopHint.containsMatchIn(text) &&
      !stationery.containsMatchIn(text))) add("电脑")
  if (camera.containsMatchIn(text)) add("相机")
}

// Only contiguous, non-generic phrases count. Keep numbers, models, dates and negation in the text.
private class Topic(query: String, request: String) {
  private val key = memoryKey(query)
  private val purchases = key.length >= 2 && purchaseQuestion.matches(key)
  private val name = nameQuestion.matches(key)
  // A short recall query may omit the classifier the user supplied ("那台笔记本").
  private val aliases = if ("笔记本" in key && "笔记本" in request &&
    laptopHint.containsMatchIn(request) && !stationery.containsMatchIn(request)) memoryEntities("台$key")
    else memoryEntities(key)
  private val parts = key.split(filler).filter { it.length >= 2 || it == "猫" || it == "狗" }
  private val pairs = parts.flatMap { it.windowed(2) }.toSet()

  fun score(item: PersonalMemory): Int {
    val text = memoryKey(item.text)
    if (purchases) return if (item.kind == "计划" && purchasing.containsMatchIn(text) && !noPurchase.containsMatchIn(text)) 1 else 0
    if (name) return if (address.matches(item.text) || "我叫" in text || "我的昵称" in text) 1 else 0
    if (parts.isEmpty()) return 0
    if (key == text) return 1000
    val itemAliases = memoryEntities(text)
    if ("笔记本" in key && stationery.containsMatchIn(key) && "电脑" in itemAliases) return 0
    if ("笔记本" in text && stationery.containsMatchIn(text) && "电脑" in aliases) return 0
    val exact = parts.asSequence().filter { it in text }.maxOfOrNull { it.length }
    if (exact != null) return 500 + exact
    if (aliases.isNotEmpty() && itemAliases.any { it in aliases }) return 300
    if (pairs.isEmpty()) return 0
    return text.split(filler).sumOf { word -> word.windowed(2).count { it in pairs } }
  }
}
