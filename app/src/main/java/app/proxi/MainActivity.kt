package app.proxi

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import app.proxi.ui.IntentRouter
import app.proxi.ui.ProxiApp
import app.proxi.ui.theme.ProxiTheme
import app.proxi.wireless.NearbyManager
import app.proxi.wireless.Notifier

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        NearbyManager.init(applicationContext)
        Notifier.ensureChannels(applicationContext)
        IntentRouter.handle(intent)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        setContent { ProxiTheme { ProxiApp() } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        IntentRouter.handle(intent)
    }
}
