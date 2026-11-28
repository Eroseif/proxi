package app.proxi.ui

import android.content.Intent
import kotlinx.coroutines.flow.MutableStateFlow

/** Carries "open this chat" requests from notification taps into the Compose navigation. */
object IntentRouter {
    val chat = MutableStateFlow<String?>(null)

    fun handle(intent: Intent?) {
        val id = intent?.getStringExtra("peerId") ?: return
        chat.value = id
        intent.removeExtra("peerId")
    }
}
