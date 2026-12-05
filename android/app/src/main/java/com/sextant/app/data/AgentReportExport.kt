package com.sextant.app.data

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.abs

internal fun AgentReport.writeTo(output: OutputStream) {
  when (format) {
    AgentReportFormat.CSV -> output.write(("\uFEFF" + content).toByteArray())
    AgentReportFormat.MARKDOWN -> output.write(content.toByteArray())
    AgentReportFormat.XLSX -> writeWorkbook(output)
    AgentReportFormat.CHART -> chartBitmap().let { bitmap ->
      try { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) }
      finally { bitmap.recycle() }
    }
  }
}

private fun AgentReport.writeWorkbook(output: OutputStream) {
  ZipOutputStream(output).use { zip ->
    fun part(name: String, xml: String) {
      zip.putNextEntry(ZipEntry(name))
      zip.write(xml.toByteArray())
      zip.closeEntry()
    }
    val packageNs = "http://schemas.openxmlformats.org/package/2006/relationships"
    val officeNs = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    val sheetNs = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
    val sheetPath = "worksheets/sheet1.xml"
    part("[Content_Types].xml", """
      <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
      <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
      <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
      <Override PartName="/xl/$sheetPath" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
      </Types>
    """.trimIndent())
    part("_rels/.rels", """<Relationships xmlns="$packageNs"><Relationship Id="rId1" Type="$officeNs/officeDocument" Target="xl/workbook.xml"/></Relationships>""")
    part("xl/_rels/workbook.xml.rels", """<Relationships xmlns="$packageNs"><Relationship Id="rId1" Type="$officeNs/worksheet" Target="$sheetPath"/></Relationships>""")
    part("xl/workbook.xml", """<workbook xmlns="$sheetNs" xmlns:r="$officeNs"><sheets><sheet name="Sextant" sheetId="1" r:id="rId1"/></sheets></workbook>""")
    part("xl/$sheetPath", buildString {
      append("""<worksheet xmlns="$sheetNs"><sheetData>""")
      (listOf(columns.map(::JsonPrimitive)) + rows).forEachIndexed { rowIndex, row ->
        append("<row r=\"${rowIndex + 1}\">")
        row.forEachIndexed { index, cell ->
          val column = if (index < 26) ('A' + index).toString() else "A${'A' + (index - 26)}"
          val ref = "$column${rowIndex + 1}"
          if (cell != JsonNull) {
            if (!cell.isString && cell.doubleOrNull?.isFinite() == true) append("<c r=\"$ref\"><v>${cell.content}</v></c>")
            else append("<c r=\"$ref\" t=\"inlineStr\"><is><t xml:space=\"preserve\">${xmlText(cell.content)}</t></is></c>")
          }
        }
        append("</row>")
      }
      append("</sheetData></worksheet>")
    })
  }
}

private fun xmlText(value: String): String = buildString {
  value.forEach { char ->
    when (char) {
      '&' -> append("&amp;")
      '<' -> append("&lt;")
      '>' -> append("&gt;")
      else -> if ((!char.isISOControl() || char in "\r\n\t") && char != '\uFFFE' && char != '\uFFFF') append(char)
    }
  }
}

internal fun AgentReport.chartBitmap(): Bitmap {
  val bitmap = Bitmap.createBitmap(900, 90 + rows.size * 52, Bitmap.Config.ARGB_8888)
  val canvas = Canvas(bitmap)
  val paint = Paint(Paint.ANTI_ALIAS_FLAG)
  val max = rows.maxOf { abs(it[1].doubleOrNull ?: 0.0) }.takeIf { it > 0 } ?: 1.0
  canvas.drawColor(Color.WHITE)
  paint.color = Color.rgb(32, 42, 48)
  paint.textSize = 34f
  canvas.drawText(title.ifBlank { columns.lastOrNull().orEmpty() }.take(24), 24f, 52f, paint)
  paint.textSize = 21f
  rows.forEachIndexed { index, row ->
    val y = 100f + index * 52f
    val value = row[1].doubleOrNull ?: 0.0
    val delta = (value / max * 200).toFloat()
    paint.color = Color.rgb(32, 42, 48)
    canvas.drawText(row[0].content.take(12), 24f, y, paint)
    canvas.drawText(row[1].content.take(18), 700f, y, paint)
    paint.color = Color.rgb(43, 105, 142)
    canvas.drawRect(minOf(480f, 480f + delta), y - 23f, maxOf(480f, 480f + delta), y + 2f, paint)
  }
  return bitmap
}
