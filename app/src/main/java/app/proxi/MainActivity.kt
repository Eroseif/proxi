package app.proxi

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.proxi.data.AppearancePrefs
import app.proxi.data.SettingsStore
import app.proxi.ui.IntentRouter
import app.proxi.ui.ProxiApp
import app.proxi.ui.theme.BubbleColors
import app.proxi.ui.theme.LocalBubbles
import app.proxi.ui.theme.ProxiTheme
import app.proxi.wireless.NearbyManager
import app.proxi.wireless.Notifier
import androidx.compose.ui.graphics.Color as ComposeColor

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashReporter.install(applicationContext)
        NearbyManager.init(applicationContext)
        Notifier.ensureChannels(applicationContext)
        IntentRouter.handle(intent)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        setContent {
            val ap by SettingsStore.appearanceFlow(applicationContext).collectAsStateWithLifecycle(AppearancePrefs())
            DisposableEffect(ap.dark) {
                val style = if (ap.dark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                this@MainActivity.enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                onDispose { }
            }
            CompositionLocalProvider(LocalBubbles provides BubbleColors(ComposeColor(ap.sentColor), ComposeColor(ap.receivedColor))) {
                ProxiTheme(dark = ap.dark) { ProxiApp() }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        IntentRouter.handle(intent)
    }
}
