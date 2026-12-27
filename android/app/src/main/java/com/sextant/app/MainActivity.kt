package com.sextant.app

import android.content.Intent
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import com.longbridge.nsh.NshView
import com.sextant.app.automation.AutomationNotifier
import com.sextant.app.data.ThemePreference
import com.sextant.app.nsh.AndroidServices
import com.sextant.app.nsh.NshAgent
import com.sextant.app.nsh.NshLedger
import com.sextant.app.widget.WidgetNavigation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** There is one screen tree, owned by NSH. Android only handles OS entry points and local services. */
class MainActivity : ComponentActivity() {
  private lateinit var view: NshView
  private lateinit var services: AndroidServices
  private lateinit var agent: NshAgent
  private lateinit var refresh: InteractiveRefresh
  private var appearance = ThemePreference.System

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    val app = application as SextantApplication
    val ledger = NshLedger(app.repository)
    view = NshView(this)
    services = AndroidServices(this, app, view, ledger)
    agent = NshAgent(this, app, savedInstanceState) { name, value -> view.send(name, value) }
    view.setErrorListener { message ->
      Log.e("Sextant", "NSH stopped: " + message.lineSequence().firstOrNull()?.take(140))
      if (!isFinishing && !isDestroyed) {
        setContentView(TextView(this).apply {
          gravity = Gravity.CENTER
          text = "无法显示六分仪，点按重试"
          setOnClickListener { recreate() }
        })
      }
    }
    // All variants use the same restricted set of host calls.
    check(view.setGrantedCapabilities("""{"host":["ledger","system","agent"],"statusBar":true}"""))
    val ui = getSharedPreferences("sextant_ui", MODE_PRIVATE)
    appearance = ThemePreference.fromStorage(ui.getString("theme_preference", null))
    applyAppearance()
    view.setParams(mapOf("theme" to appearance.storageValue, "version" to app.updateCoordinator.currentVersion))
    view.setLimits(192, 0, 0, 0, 0)
    handle("ledger", ledger::call)
    handle("system", services::call)
    handle("agent", agent::call)
    setContentView(view)
    refresh = InteractiveRefresh(window)
    if (BuildConfig.DEBUG && BuildConfig.NSH_DEV_SERVER.isNotEmpty()) {
      check(view.connectDevServer(BuildConfig.NSH_DEV_SERVER))
    } else {
      view.loadAssetBundle("nsh")
    }
    lifecycleScope.launch {
      app.repository.observeThemeValue().collect {
        val next = ThemePreference.fromStorage(it)
        if (next != appearance) {
          appearance = next
          ui.edit().putString("theme_preference", next.storageValue).apply()
          applyAppearance()
        }
      }
    }
    services.start()
    agent.start()
    if (savedInstanceState == null) dispatch(intent)
    else if (savedInstanceState.getBoolean("agentOpen")) navigate("agent")
  }

  private fun applyAppearance() {
    val dark = when (appearance) {
      ThemePreference.Dark -> true
      ThemePreference.Light -> false
      else -> (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    }
    window.setBackgroundDrawable(ColorDrawable(if (dark) 0xFF08090A.toInt() else 0xFFF2F3F5.toInt()))
    WindowCompat.getInsetsController(window, window.decorView).apply {
      isAppearanceLightStatusBars = !dark
      isAppearanceLightNavigationBars = !dark
    }
  }

  override fun onConfigurationChanged(newConfig: Configuration) {
    super.onConfigurationChanged(newConfig)
    // The edge-to-edge configuration callback resets the icon contrast to
    // the system theme on rotation, even with a per-app appearance override.
    view.post {
      if (!isDestroyed) {
        applyAppearance()
        refresh.updateDisplay()
      }
    }
  }

  private fun handle(name: String, handler: suspend (String) -> Any?) {
    view.handle(name) { data, reply ->
      lifecycleScope.launch {
        try {
          reply.resolve(handler(data as String))
        } catch (ex: CancellationException) {
          reply.reject("操作已取消")
          throw ex
        } catch (ex: Exception) {
          val reason = when (ex) {
            is IllegalStateException, is IllegalArgumentException -> ex.message?.takeIf { (it.firstOrNull()?.code ?: 0) in 0x3400..0x9fff }
            is android.content.ActivityNotFoundException -> "系统无法打开此功能"
            else -> null
          }
          reply.reject(reason ?: "操作失败，请重试")
        }
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    dispatch(intent)
  }

  @Suppress("DEPRECATION")
  private fun dispatch(source: Intent) {
    when {
      source.action == Intent.ACTION_SEND -> {
        val type = source.type.orEmpty()
        if (type != "text/plain" && !type.startsWith("image/")) return
        val clip = source.clipData?.let { if (it.itemCount > 0) it.getItemAt(0) else null }
        val text = (source.getCharSequenceExtra(Intent.EXTRA_TEXT) ?: clip?.text)?.toString().orEmpty()
        val uri = if (type.startsWith("image/")) source.getParcelableExtra<android.net.Uri>(Intent.EXTRA_STREAM) ?: clip?.uri else null
        if (type.startsWith("image/") && (uri?.scheme != "content" ||
            uri.authority?.substringAfterLast('@') in setOf("$packageName.updates", "$packageName.agent-camera"))) {
          view.send("message", "无法读取分享的图片")
          return
        }
        if (uri == null && text.isBlank()) return
        agent.receive(text, uri)
        navigate("agent")
      }
      source.hasExtra(AutomationNotifier.EXTRA_EDIT_TRANSACTION_ID) ->
        navigate("transaction", source.getStringExtra(AutomationNotifier.EXTRA_EDIT_TRANSACTION_ID))
      source.getBooleanExtra("openAgent", false) -> navigate("agent")
      else -> source.getStringExtra(WidgetNavigation.EXTRA_DESTINATION)
        ?.takeIf { it in WidgetNavigation.destinations }
        ?.let { navigate(it, source.getStringExtra(WidgetNavigation.EXTRA_RECURRING_ID)) }
    }
    // A notification or widget press is consumed once, including after recreation.
    setIntent(Intent(this, MainActivity::class.java))
  }

  private fun navigate(destination: String, id: String? = null) {
    view.send("navigate", mapOf("destination" to destination, "id" to id))
  }

  override fun onResume() {
    super.onResume()
    refresh.start()
    services.resume()
  }

  override fun onUserInteraction() {
    super.onUserInteraction()
    refresh.interact()
  }

  override fun onPause() {
    refresh.stop()
    super.onPause()
  }

  override fun onSaveInstanceState(outState: Bundle) {
    agent.save(outState)
    super.onSaveInstanceState(outState)
  }

  @Deprecated("NshView handles predictive back on API 33+")
  @Suppress("DEPRECATION")
  override fun onBackPressed() {
    if (!view.handleBack()) super.onBackPressed()
  }

  override fun onDestroy() {
    view.destroy()
    super.onDestroy()
  }
}
