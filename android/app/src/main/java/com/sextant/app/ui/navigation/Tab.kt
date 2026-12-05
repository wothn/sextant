package com.sextant.app.ui.navigation

import androidx.annotation.DrawableRes
import com.sextant.app.R

enum class Tab(
  val title: String,
  @get:DrawableRes val icon: Int,
  @get:DrawableRes val selectedIcon: Int = icon,
) {
  Home("概览", R.drawable.symbol_account_balance_wallet, R.drawable.symbol_account_balance_wallet_filled),
  Analytics("分析", R.drawable.symbol_pie_chart, R.drawable.symbol_pie_chart_filled),
  Discover("计划", R.drawable.symbol_receipt_long, R.drawable.symbol_receipt_long_filled),
  Settings("设置", R.drawable.symbol_settings, R.drawable.symbol_settings_filled),
}
