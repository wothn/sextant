package com.sextant.app

import com.sextant.app.agent.*
import com.sextant.app.data.AgentTurnTranscript
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class PiProtocolTest {
  @Test fun readsVersionOneTranscriptWithReasoningWebCallsAndNestedToolResults() {
    val messages = Json.parseToJsonElement("""
      [
        {"type":"ai.koog.prompt.message.Message.System","parts":[{"text":"旧上下文"}]},
        {"type":"ai.koog.prompt.message.Message.Assistant","parts":[
          {"type":"ai.koog.prompt.message.MessagePart.Reasoning","content":["推理","内容"]},
          {"type":"ai.koog.prompt.message.MessagePart.Tool.Call","id":"q","tool":"query_ledger","args":"{\"sql\":\"SELECT 1\"}"}
        ]},
        {"type":"ai.koog.prompt.message.Message.User","parts":[
          {"type":"ai.koog.prompt.message.MessagePart.Tool.Result","id":"q","tool":"query_ledger",
           "parts":[{"type":"ai.koog.prompt.message.MessagePart.Text","text":"完整结果"}]}
        ]},
        {"type":"ai.koog.prompt.message.Message.Assistant","parts":[
          {"type":"ai.koog.prompt.message.MessagePart.Text","text":"旧回复"}
        ],"rawResponse":{"sextant_deepseek_web":{"server_tool_calls":[],"reasoning_content":"最后一步",
          "annotations":[{"url_citation":{"url":"https://example.org/","title":"来源"}}]}}}
      ]
    """).jsonArray
    val converted = AgentTranscriptCodec.decode(AgentTurnTranscript("u", "r", messages))
    assertEquals(listOf("system", "assistant", "tool", "assistant"), converted.map { it.textField("role") })
    assertEquals("推理内容", converted[1].textField("reasoning_content"))
    assertEquals("q", AgentTranscriptCodec.pendingCalls(converted.take(2)).single().textField("id"))
    assertTrue(AgentTranscriptCodec.pendingCalls(converted.take(3)).isEmpty())
    assertEquals("完整结果", converted.outputs("query_ledger").single())
    assertEquals("最后一步", converted.last().textField("reasoning_content"))
    assertEquals("旧回复", converted.last().textField("content"))
    assertEquals("来源", deepSeekWebSources(converted).single().title)
    assertEquals(converted, AgentTranscriptCodec.decode(AgentTurnTranscript("u", "r", converted, formatVersion = 2)))
  }

  @Test fun fragmentedSseCallsAreNotExecutableUntilComplete() = runBlocking {
    val stream = DeepSeekStream(null) {}
    suspend fun send(choice: String) = stream.accept(Json.parseToJsonElement("""{"choices":[$choice]}""").jsonObject)
    send("""{"delta":{"reasoning_content":"第一步","tool_calls":[{"index":0,"id":"a","function":{"name":"query","arguments":"{\"sql\":"}}]}}""")
    send("""{"delta":{"tool_calls":[{"index":1,"id":"b","function":{"name":"second","arguments":"{}"}},{"index":0,"function":{"name":"_ledger","arguments":"\"SELECT 1\"}"}}]}}""")
    assertTrue(runCatching { stream.finish() }.isFailure)
    send("""{"delta":{},"finish_reason":"tool_calls"}""")
    val reply = stream.finish()
    val calls = AgentTranscriptCodec.pendingCalls(listOf(reply))
    assertEquals(listOf("a", "b"), calls.map { it.textField("id") })
    assertEquals("第一步", reply.textField("reasoning_content"))
    val first = calls.first().getValue("function").jsonObject
    assertEquals("query_ledger", first.textField("name"))
    assertEquals("""{"sql":"SELECT 1"}""", first.textField("arguments"))
  }

  @Test fun rejectsTruncatedAndDuplicateCalls() = runBlocking {
    for (reason in listOf("length", "tool_calls")) {
      val stream = DeepSeekStream(null) {}
      stream.accept(Json.parseToJsonElement("""
        {"choices":[{"delta":{"tool_calls":[
          {"index":0,"id":"a","function":{"name":"first","arguments":"{}"}},
          {"index":1,"id":"a","function":{"name":"second","arguments":"{}"}}
        ]},"finish_reason":"$reason"}]}
      """).jsonObject)
      assertTrue(runCatching { stream.finish() }.isFailure)
    }
  }
}
