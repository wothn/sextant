package com.sextant.app.widget

/** RemoteViews are rendered by the launcher. Keep text and graph contrast in both appearances. */
internal data class SextantWidgetPalette(
  val surface: Int, val text: Int, val muted: Int, val accent: Int,
  val accentSoft: Int, val track: Int, val danger: Int,
)

internal fun sextantWidgetPalette(dark: Boolean) = if (dark) SextantWidgetPalette(
  0xF0191A1B.toInt(), 0xFFF9F9FA.toInt(), 0xFFB6B8BC.toInt(), 0xFFF5F5F7.toInt(),
  0xFF38393D.toInt(), 0xFF44454B.toInt(), 0xFFFF9999.toInt(),
) else SextantWidgetPalette(
  0xF0FFFFFF.toInt(), 0xFF101113.toInt(), 0xFF606267.toInt(), 0xFF151619.toInt(),
  0xFFEDEEF0.toInt(), 0xFFE1E2E5.toInt(), 0xFFAC3037.toInt(),
)
