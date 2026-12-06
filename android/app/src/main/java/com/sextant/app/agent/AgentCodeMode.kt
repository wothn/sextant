package com.sextant.app.agent

import android.content.Context
import androidx.concurrent.futures.await
import androidx.javascriptengine.IsolateStartupParameters
import androidx.javascriptengine.JavaScriptSandbox
import ai.koog.agents.core.tools.SimpleTool
import ai.koog.serialization.typeToken
import com.sextant.app.data.AgentReport
import com.sextant.app.data.AgentReportFormat
import com.sextant.app.data.AgentDocument
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executor
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

internal const val RUN_LOCAL_ANALYSIS = "run_local_analysis"
private const val MAX_OUTPUT_BYTES = 24 * 1024

@Serializable
internal data class LocalAnalysisArgs(
  val code: String,
  val sql: String? = null,
  val attachmentId: String? = null,
  val useTools: Boolean = false,
)

internal data class LocalAnalysisResult(val summary: String, val report: AgentReport? = null)

@Serializable
private data class ScriptResult(
  val summary: String,
  val csv: ScriptTable? = null,
  val xlsx: ScriptTable? = null,
  val markdown: String? = null,
  val chart: ScriptTable? = null,
)

@Serializable
private data class ScriptTable(val columns: List<String>, val rows: List<List<JsonPrimitive>>, val title: String = "")

/** Script inputs are copied into the VM. No app service or host function is bound to it. */
internal class AgentCodeMode(
  private val tools: AgentTurnTools,
  private val evaluate: suspend (String) -> String,
  private val evaluateWithTools: (suspend (String, suspend (String, String) -> JsonElement) -> String)? = null,
) {
  constructor(attachments: List<AgentDocument>, readAttachment: suspend (AgentDocument) -> String,
    query: suspend (String) -> String, evaluate: suspend (String) -> String) :
    this(AgentTurnTools(attachments, readAttachment, query), evaluate)

  fun instructions(): String = buildString {
    append("需要在设备上执行计算、数据清洗、转换或多步分析时可用 $RUN_LOCAL_ANALYSIS。")
    append("用 sql 指定只读查询（先查看账本结构），或用 attachmentId 选择本轮附件。")
    append("code 是 JavaScript 函数体。input.ledger 包含 columns、rows、truncated；input.attachment 包含 name、text。未提供的数据为 null。")
    append("多步分析可启用 useTools，此时函数体支持 await tools.queryLedger(sql)、await tools.listFiles() 和 await tools.readFile(id)。最多连续调用六次。")
    append("返回 {summary: 简短结果}。只有用户要求导出时才另返回 csv: {columns: [列名], rows: [[值]]}，App 会在回复下方提供预览和保存。")
    append("也可以选 xlsx（和 csv 同结构）、markdown（Markdown 字符串）或 chart（title、两列 [标签, 数值]，每行 [字符串, 有限数字]）。每次只生成一种报告。")
    append("若查询被截断，应改用聚合或缩小范围。处理本地附件时不要在 summary 中重现原始内容，也不要把附件原文放入其他工具参数。")
  }

  fun tool(trace: AgentTraceRecorder, stageReport: (AgentReport) -> Unit) = object : SimpleTool<LocalAnalysisArgs>(
    typeToken<LocalAnalysisArgs>(), RUN_LOCAL_ANALYSIS,
    "在隔离的 JavaScript 环境执行计算、转换或多步分析。输入可包含只读账本查询和本轮设备端附件，返回摘要和可选报告。",
  ) {
    override suspend fun execute(args: LocalAnalysisArgs): String =
      trace.tool(RUN_LOCAL_ANALYSIS, Json.encodeToString(args), "正在本机分析…") {
        toolResult({ "本机分析完成" }) {
          val (summary, report) = run(args)
          report?.let(stageReport)
          buildJsonObject {
            put("summary", summary)
            if (report != null) {
              put("reportFormat", report.format.extension)
              put("reportRows", report.rowCount)
              if (report.format == AgentReportFormat.CSV) put("csvRows", report.rowCount)
            }
          }.toString()
        }
      }
  }

  suspend fun run(args: LocalAnalysisArgs): LocalAnalysisResult {
    require(args.code.toByteArray().size in 1..16_384) { "JavaScript 代码必须在 16 KiB 以内" }
    val attachment = args.attachmentId?.let { tools.readFile(it) }
    val ledger = args.sql?.let { tools.queryLedger(it) }
    val input = buildJsonObject {
      put("ledger", ledger ?: JsonNull)
      put("attachment", attachment ?: JsonNull)
    }
    val inputLiteral = Json.encodeToString(input.toString())
    var truncated = ledger?.get("truncated")?.jsonPrimitive?.booleanOrNull == true
    val output = if (args.useTools) {
      val runWithTools = checkNotNull(evaluateWithTools) { "当前环境没有脚本工具桥接" }
      runWithTools(nestedAnalysisScript(inputLiteral, args.code)) { name, argument ->
        val result = tools.dispatch(name, argument)
        if (name == "query_ledger" && result.jsonObject["truncated"]?.jsonPrimitive?.booleanOrNull == true) truncated = true
        result
      }
    } else evaluate("""
      (function () {
        "use strict";
        const stringify = JSON.stringify;
        const result = (function (input) {
          ${args.code}
        })(JSON.parse($inputLiteral));
        return stringify(result);
      })()
    """.trimIndent())
    require(output.toByteArray().size <= MAX_OUTPUT_BYTES) { "分析结果超过 24 KiB，请缩小范围" }
    val result = try {
      Json.decodeFromString<ScriptResult>(output)
    } catch (_: IllegalArgumentException) {
      error("脚本需要返回包含 summary 和可选 csv 的对象")
    }
    require(result.summary.isNotBlank() && result.summary.length <= 2000) { "摘要需在 1 至 2000 字符之间" }
    val requested = listOfNotNull(result.csv, result.xlsx, result.markdown, result.chart)
    require(requested.size <= 1) { "每次最多生成一份报告" }
    require(requested.isEmpty() || !truncated) { "查询已截断，请缩小范围后再导出" }
    val report = when {
      result.csv != null -> createCsvReport(result.csv.columns, result.csv.rows)
      result.xlsx != null -> result.xlsx.asReport(AgentReportFormat.XLSX)
      result.chart != null -> {
        require(result.chart.columns.size == 2 && result.chart.rows.size in 1..20 &&
          result.chart.rows.all { it.size == 2 && it[0].isString && !it[1].isString &&
            it[1].doubleOrNull?.isFinite() == true }) { "图表需要 1 至 20 组标签和数值" }
        result.chart.asReport(AgentReportFormat.CHART)
      }
      result.markdown != null -> AgentReport(result.markdown, 0, AgentReportFormat.MARKDOWN)
      else -> null
    }
    return LocalAnalysisResult(result.summary, report)
  }

  private fun ScriptTable.asReport(format: AgentReportFormat): AgentReport =
    createCsvReport(columns, rows).copy(format = format, title = title.take(80), columns = columns, rows = rows)
}

// AndroidX permits one sandbox connection per app process at a time.
private val sandboxLock = Mutex()

private suspend fun connectSandbox(context: Context): JavaScriptSandbox = suspendCancellableCoroutine { continuation ->
  val connection = JavaScriptSandbox.createConnectedInstanceAsync(context.applicationContext)
  // Let a late connection complete so cancellation can close it and release the library's process slot.
  connection.addListener({
    try {
      continuation.resume(connection.get()) { _, sandbox, _ -> sandbox.close() }
    } catch (error: ExecutionException) {
      continuation.resumeWithException(error.cause ?: error)
    } catch (error: CancellationException) {
      continuation.cancel(error)
    }
  }, Executor { it.run() })
}

private suspend fun <T> withAgentIsolate(
  context: Context,
  timeoutMillis: Long,
  promises: Boolean,
  block: suspend (androidx.javascriptengine.JavaScriptIsolate) -> T,
): T = sandboxLock.withLock {
  check(JavaScriptSandbox.isSupported()) { "本机不支持 JavaScript 沙箱，请更新 Android System WebView" }
  withTimeoutOrNull(timeoutMillis) {
    try {
      connectSandbox(context).use { sandbox ->
        check(sandbox.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_ISOLATE_MAX_HEAP_SIZE)) {
          "本机沙箱不支持内存限制，请更新 Android System WebView"
        }
        check(!promises || sandbox.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_PROMISE_RETURN)) {
          "本机沙箱不支持异步工具，请更新 Android System WebView"
        }
        val limits = IsolateStartupParameters().apply {
          setMaxHeapSizeBytes(16L * 1024 * 1024)
          setMaxEvaluationReturnSizeBytes(MAX_OUTPUT_BYTES)
        }
        sandbox.createIsolate(limits).use { block(it) }
      }
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (_: androidx.javascriptengine.JavaScriptException) {
      // JS errors can contain arbitrary input data. Keep them out of the model transcript.
      error("脚本执行失败或超过沙箱资源限制，请检查代码后重试")
    }
  } ?: error("脚本分析超时")
}

internal suspend fun evaluateAgentScript(context: Context, script: String): String =
  withAgentIsolate(context, 8_000, false) { it.evaluateJavaScriptAsync(script).await() }

private fun nestedAnalysisScript(input: String, code: String): String = """
  const hostBridge = (() => {
    "use strict";
    const stringify = JSON.stringify;
    const events = [];
    let waiter;
    let outstanding;
    function publish(event) {
      const encoded = stringify(event);
      if (waiter) { const notify = waiter; waiter = null; notify(encoded); }
      else events.push(encoded);
    }
    function call(name, argument) {
      if (outstanding) throw Error("Only one tool call at a time");
      if (typeof argument !== "string") throw Error("Expected a string");
      return new Promise((resolve, reject) => {
        outstanding = {resolve, reject};
        publish({kind: "call", name, argument});
      });
    }
    const tools = Object.freeze({
      queryLedger: sql => call("query_ledger", sql),
      readFile: id => call("read_file", id),
      listFiles: () => call("list_workspace", ""),
    });
    const data = JSON.parse($input);
    Promise.resolve().then(() => (async function(input, tools) {
      $code
    })(data, tools)).then(
      result => publish({kind: "done", result}),
      () => publish({kind: "error"})
    );
    return Object.freeze({
      next: () => events.length ? Promise.resolve(events.shift()) : new Promise(resolve => { waiter = resolve; }),
      deliver: (ok, value) => {
        const target = outstanding;
        outstanding = null;
        if (!target) throw Error("No pending call");
        if (ok) target.resolve(value);
        else target.reject(Error(value));
        return "";
      },
    });
  })();
  ""
""".trimIndent()

internal suspend fun evaluateAgentScriptWithTools(
  context: Context,
  script: String,
  dispatch: suspend (String, String) -> JsonElement,
): String = withAgentIsolate(context, 35_000, true) { isolate ->
  suspend fun eval(code: String) = isolate.evaluateJavaScriptAsync(code).await()
  eval(script)
  repeat(7) { index ->
    val event = Json.parseToJsonElement(eval("hostBridge.next()")).jsonObject
    when (event.getValue("kind").jsonPrimitive.content) {
      "done" -> return@withAgentIsolate event.getValue("result").toString()
      "call" -> {
        require(index < 6) { "脚本最多调用六次工具" }
        val name = event.getValue("name").jsonPrimitive.content
        val argument = event.getValue("argument").jsonPrimitive.content
        val response = try {
          true to dispatch(name, argument)
        } catch (cancelled: CancellationException) {
          throw cancelled
        } catch (_: Exception) {
          false to JsonPrimitive("工具调用失败，请检查参数和授权")
        }
        eval("hostBridge.deliver(${response.first}, JSON.parse(${Json.encodeToString(response.second.toString())}))")
      }
      else -> error("脚本执行失败，请检查代码和工具参数")
    }
  }
  error("脚本未返回分析结果")
}

internal fun createCsvReport(columns: List<String>, rows: List<List<JsonPrimitive>>): AgentReport {
  require(columns.size in 1..32 && columns.all { it.isNotBlank() && it.length <= 120 }) { "请提供 1 至 32 个有效列名" }
  require(rows.size <= 500 && rows.all { it.size == columns.size }) { "CSV 最多 500 行，每行列数需一致" }
  val csv = buildString {
    append(columns.joinToString(",") { csvCell(JsonPrimitive(it)) })
    append("\r\n")
    rows.forEach { row ->
      append(row.joinToString(",") { csvCell(it) })
      append("\r\n")
    }
  }
  require(csv.toByteArray().size <= MAX_OUTPUT_BYTES) { "CSV 超过 24 KiB，请缩小范围" }
  return AgentReport(csv, rows.size)
}

private fun csvCell(value: JsonPrimitive): String {
  if (value is JsonNull) return ""
  if (!value.isString) return value.content
  val raw = value.content
  val formula = raw.trimStart().firstOrNull() in listOf('=', '+', '-', '@', '＝', '＋', '－', '＠')
  val text = if (formula || raw.firstOrNull() in listOf('\t', '\r', '\n')) "'$raw" else raw
  return "\"" + text.replace("\"", "\"\"") + "\""
}
