package com.sextant.app.data

enum class ThemePreference(val storageValue: String) {
  System("system"),
  Light("light"),
  Dark("dark"),

  /** 兼容旧账本和撤销记录，黑白主题下与 System 一样跟随系统明暗。 */
  Dynamic("dynamic"),
  ;

  companion object {
    fun fromStorage(value: String?): ThemePreference =
      entries.firstOrNull { it.storageValue == value } ?: System
  }
}

internal fun agentTheme(value: String): ThemePreference =
  ThemePreference.entries.singleOrNull { it.storageValue == value } ?: error("不支持的主题")

internal fun ThemePreference.label() = when (this) {
  ThemePreference.System -> "跟随系统"
  ThemePreference.Light -> "浅色"
  ThemePreference.Dark -> "深色"
  ThemePreference.Dynamic -> "跟随系统"
}
