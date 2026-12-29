package com.sextant.app

import com.sextant.app.agent.*
import com.sextant.app.data.*
import org.junit.Assert.*
import org.junit.Test

internal object MemoryExamples {
  private fun item(id: String, kind: String, text: String) =
    PersonalMemory(text, id, kind, automatic = id != "D", time = (7 - "DFEGCBA".indexOf(id)).toLong())

  val initial = MemoryState(MemoryMode.SMART, listOf(
    item("D", "交流", "以后叫我小林"),
    item("F", "经历", "我周末常去爬山"),
    item("E", "偏好", "我喜欢看电影"),
    item("G", "个人", "我养了一只猫"),
    item("C", "计划", "我计划去日本旅行"),
    item("B", "计划", "我想攒钱买富士相机"),
    item("A", "计划", "我们准备买一个新电脑"),
  ))
  val queries = linkedMapOf(
    "新电脑" to "A",
    "那台笔记本先不买了" to "A",
    "那台微单先租着用吧" to "B",
    "还记得我想买什么吗？" to "BA",
    "你还记得我的狗叫什么吗？" to "",
    "我买了一本笔记本，文具，12 元" to "",
    "日本行还在计划中" to "C",
    "午饭 32" to "",
    "最近还在纠结要不要换 MacBook" to "A",
    "帮我看看上周餐饮花了多少" to "",
  )

}

class AgentMemoryRetrievalTest {
  private val initial = MemoryExamples.initial
  private val queries = MemoryExamples.queries

  @Test fun topicCandidates() {
    assertEquals(queries, queries.mapValues { (query, _) -> initial.recall(query).joinToString("") { it.id } })
  }
  private fun MemoryState.paused(id: String) = copy(entries = entries.map { it.copy(paused = it.id == id) })
  private fun List<PersonalMemory>.ids() = joinToString("") { it.id }

  @Test fun agreementsAndTopicsHaveSeparateBudgets() {
    val lookup = AgentMemoryRetriever(initial)
    assertEquals("D", lookup.agreements().ids())
    queries.forEach { (q, ids) -> assertEquals(q, "D$ids", lookup.background(q).ids()) }
    assertEquals("BA", initial.recall("购买计划").ids())
    assertEquals("A", initial.recall("笔记本", "那台笔记本先放一放吧").ids())
    assertEquals("", initial.recall("笔记本", "我放在书桌上的纸质笔记本").ids())
    assertEquals("D", initial.recall("怎么称呼我").ids())
    assertEquals("D", lookup.background("叫我小林").ids())
    assertEquals("BA", AgentMemoryRetriever(initial.paused("D")).background("我想买什么").ids())
    assertTrue(initial.paused("D").recall("小林").isEmpty())
    assertEquals("A", initial.paused("B").recall("想买什么").ids())
    assertTrue(initial.paused("B").recall("微单").isEmpty())
    val off = initial.copy(mode = MemoryMode.OFF)
    assertEquals("", off.contextFor("新电脑"))
    assertTrue(off.recall("新电脑").isEmpty())
  }

  @Test fun onlyExplicitUnambiguousRequestsAreStandingAgreements() {
    val entries = initial.entries + listOf(
      PersonalMemory("我的同事叫我老林", "x", "交流"),
      PersonalMemory("以后回答短一点", "s", "交流"),
      PersonalMemory("叫我小王", "w", "交流", automatic = true),
      PersonalMemory("我觉得这个称呼很有趣", "y", "交流"),
    )
    assertEquals("Ds", AgentMemoryRetriever(initial.copy(entries = entries)).agreements().ids())
    val conflict = entries + PersonalMemory("请叫我阿林")
    assertEquals("s", AgentMemoryRetriever(initial.copy(entries = conflict)).agreements().ids())
  }

  @Test fun wholeEntriesOnlyAndDeterministicOrderingAcrossTheEntireStore() {
    val full = initial.copy(entries = (1..293).map { PersonalMemory("上周坐火车去杭州$it", "z$it", "经历") } + initial.entries)
    assertEquals("A", full.recall("新电脑").ids())
    val entries = (1..6).map {
      PersonalMemory("相机" + "长".repeat(if (it == 5) 6 else 158), "$it", "计划",
        automatic = it != 6, time = if (it == 3) 5L else 1L)
    }
    val contents = initial.copy(entries = entries.reversed() + entries)
    assertEquals("63124", contents.recall("相机").ids())
    assertEquals("6315", AgentMemoryRetriever(contents).background("相机").ids())
    assertTrue(AgentMemoryRetriever(contents).background("相机").sumOf { it.text.length } <= 600)
    val short = contents.copy(entries = entries.map { it.copy(text = "相机 ${it.id}") } + initial.entries.first())
    assertEquals("D6312", AgentMemoryRetriever(short).background("相机").ids())
  }

  @Test fun paraphrasesAndUnrelatedQuestions() {
    mapOf(
      "想换个高配置的笔记本，能想起之前的打算吗" to "A",
      "出门时带那部无反怎么样" to "B",
      "MAC BOOK Pro 14 也在考虑" to "A",
      "那支纸质笔记本放哪了" to "",
      "我最近有点想看电影" to "E",
      "我喜欢看什么电影" to "E",
      "我养的猫呢" to "G",
      "就之前那个" to "",
      "你还记得我吗" to "",
      "买相机上个月花了多少" to "",
      "昨天买电脑付了 6000 元，帮我记账" to "",
    ).forEach { (q, ids) -> assertEquals(q, ids, initial.recall(q).ids()) }
  }
}
