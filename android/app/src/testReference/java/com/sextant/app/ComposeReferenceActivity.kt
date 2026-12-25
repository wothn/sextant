package com.sextant.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.sextant.app.data.ThemePreference
import com.sextant.app.ui.LedgerViewModel
import com.sextant.app.ui.SextantApp
import com.sextant.app.ui.theme.SextantTheme
import org.robolectric.Robolectric

/**
 * A test-only reference for interactions that predate the NSH migration.
 * No CLI/Android JNI library is loaded by host-side Robolectric tests.
 */
class ComposeReferenceActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    val app = application as SextantApplication
    val ledger = ViewModelProvider(this, object : ViewModelProvider.Factory {
      override fun <T : ViewModel> create(modelClass: Class<T>): T =
        modelClass.cast(LedgerViewModel(app.repository))!!
    })[LedgerViewModel::class.java]
    setContent {
      var theme by remember { mutableStateOf(ThemePreference.System) }
      SextantTheme(themePreference = theme) {
        SextantApp(app.repository, ledger, app.backupCoordinator, theme, { theme = it })
      }
    }
  }
}

internal class ComposeReference : AutoCloseable {
  private val controller = Robolectric.buildActivity(ComposeReferenceActivity::class.java).setup()
  fun onActivity(action: (ComposeReferenceActivity) -> Unit) = action(controller.get())
  override fun close() { controller.pause().stop().destroy() }
}
