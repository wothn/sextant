package com.sextant.app.data

enum class ThemePreference(val storageValue: String) {
  System("system"),
  Light("light"),
  Dark("dark"),

  /** 跟随系统壁纸取色（Material You，Android 12+）。 */
  Dynamic("dynamic"),
  ;

  companion object {
    fun fromStorage(value: String?): ThemePreference =
      entries.firstOrNull { it.storageValue == value } ?: System
  }
}

internal fun agentTheme(value: String): ThemePreference {
  val theme = ThemePreference.entries.singleOrNull { it.storageValue == value } ?: error("不支持的主题")
  require(theme != ThemePreference.Dynamic || android.os.Build.VERSION.SDK_INT >= 31) { "动态主题需要 Android 12 或更高版本" }
  return theme
}

internal fun ThemePreference.label() = when (this) {
  ThemePreference.System -> "跟随系统"
  ThemePreference.Light -> "浅色"
  ThemePreference.Dark -> "深色"
  ThemePreference.Dynamic -> "壁纸配色"
}
