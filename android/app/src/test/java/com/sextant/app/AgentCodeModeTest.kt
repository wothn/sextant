package com.sextant.app

import com.sextant.app.agent.AgentCodeMode
import com.sextant.app.agent.AgentTurnTools
import com.sextant.app.agent.LocalAnalysisArgs
import com.sextant.app.agent.createCsvReport
import com.sextant.app.data.AgentDocument
import com.sextant.app.data.AgentDocumentStore
import com.sextant.app.data.AgentReportFormat
import com.sextant.app.data.writeTo
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.*
import org.junit.Test

class AgentCodeModeTest {
  @Test
  fun selectsLocalHandlingOnlyForSupportedUtf8FilesWithinTheLimit() {
    val content = "金额\n100".toByteArray()
    assertTrue(AgentDocumentStore.supportsLocalDocument("csv", content))
    assertTrue(AgentDocumentStore.supportsLocalDocument("txt", ByteArray(65_536) { 65 }))
    assertFalse(AgentDocumentStore.supportsLocalDocument("txt", ByteArray(65_537) { 65 }))
    assertFalse(AgentDocumentStore.supportsLocalDocument("pdf", content))
    assertFalse(AgentDocumentStore.supportsLocalDocument("csv", byteArrayOf(0xFF.toByte())))
  }

  @Test
  fun rejectsUnselectedAndCloudAttachmentsBeforeReadingAnything() = runBlocking {
    val local = AgentDocument("local", "ledger.csv", localAnalysis = true)
    val cloud = AgentDocument("cloud", "cloud.csv")
    val mode = AgentCodeMode(listOf(local, cloud),
      readAttachment = { error("must not read attachment") },
      query = { error("must not query ledger") },
      evaluate = { error("must not start sandbox") })

    for (id in listOf("previous-turn", cloud.id, "../ledger")) {
      val result = runCatching { mode.run(LocalAnalysisArgs("return {}", "SELECT 1", id)) }
      assertEquals("本轮未授权该附件", result.exceptionOrNull()?.message)
    }
  }

  @Test
  fun passesAuthorizedAttachmentAsDataAndValidatesCsv() = runBlocking {
    val file = AgentDocument("picked", "ledger.csv", localAnalysis = true)
    val mode = AgentCodeMode(listOf(file),
      readAttachment = {
        assertEquals(file, it)
        "饭费\n1200"
      },
      query = { error("SQL was not requested") },
      evaluate = { script ->
        assertTrue(script.contains("JSON.parse("))
        assertTrue(script.contains("饭费"))
        assertFalse(script.contains("饭费\n1200"))
        """{"summary":"一笔支出","csv":{"columns":["金额（分）"],"rows":[[1200]]}}"""
      })

    val result = mode.run(LocalAnalysisArgs("return {summary: 'stub'}", attachmentId = file.id))
    assertEquals("一笔支出", result.summary)
    assertEquals("\"金额（分）\"\r\n1200\r\n", result.report?.content)
  }

  @Test
  fun refusesCsvFromTruncatedSnapshot() = runBlocking {
    val mode = AgentCodeMode(emptyList(),
      readAttachment = { error("attachment was not requested") },
      query = { """{"columns":["amount"],"rows":[[11]],"truncated":true}""" },
      evaluate = { """{"summary":"部分结果","csv":{"columns":["金额"],"rows":[[11]]}}""" })

    val result = runCatching { mode.run(LocalAnalysisArgs("return {}", "SELECT amount FROM transactions")) }
    assertEquals("查询已截断，请缩小范围后再导出", result.exceptionOrNull()?.message)
  }

  @Test
  fun csvEscapesQuotesAndNeutralizesFormulaTextWithoutChangingNumbers() {
    val report = createCsvReport(listOf("备注", "金额", "空"), listOf(
      listOf(JsonPrimitive("餐费,\"咖啡\""), JsonPrimitive(-1200), JsonNull),
      listOf(JsonPrimitive("  =1+1"), JsonPrimitive(23), JsonNull),
    ))
    assertEquals(2, report.rowCount)
    assertEquals("\"备注\",\"金额\",\"空\"\r\n\"餐费,\"\"咖啡\"\"\",-1200,\r\n\"'  =1+1\",23,\r\n", report.content)
  }

  @Test
  fun scriptDispatchReadsOnlySelectedFilesAndCanProduceAWorkbook() = runBlocking {
    val file = AgentDocument("current", "bank.csv", localAnalysis = true)
    val tools = AgentTurnTools(listOf(file),
      readAttachment = { "date,amount\n2026-12-01,1234" },
      query = { """{"columns":["amountCents"],"rows":[[1234]],"truncated":false}""" })
    val mode = AgentCodeMode(tools, evaluate = { error("expected tool bridge") }, evaluateWithTools = { _, call ->
      assertTrue(call("list_workspace", "").toString().contains("current"))
      assertTrue(runCatching { call("read_file", "previous") }.isFailure)
      assertTrue(runCatching { call("prepare_transaction_change", "{}") }.isFailure)
      assertTrue(call("read_file", "current").toString().contains("2026-12-01"))
      assertTrue(call("query_ledger", "SELECT amountCents FROM transactions").toString().contains("1234"))
      """{"summary":"一笔已匹配","xlsx":{"columns":["账单金额","结果"],"rows":[[1234,"=1+1"]]}}"""
    })
    val report = requireNotNull(mode.run(LocalAnalysisArgs("return {}", useTools = true)).report)
    assertEquals(AgentReportFormat.XLSX, report.format)
    val bytes = ByteArrayOutputStream().also { report.writeTo(it) }.toByteArray()
    ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
      var sheet: String? = null
      while (true) {
        val entry = zip.nextEntry ?: break
        if (entry.name == "xl/worksheets/sheet1.xml") sheet = zip.readBytes().decodeToString()
      }
      assertTrue(sheet.orEmpty().contains("<v>1234</v>"))
      assertTrue(sheet.orEmpty().contains("t=\"inlineStr\"><is><t xml:space=\"preserve\">=1+1"))
      assertFalse(sheet.orEmpty().contains("<f>"))
    }
  }
}
