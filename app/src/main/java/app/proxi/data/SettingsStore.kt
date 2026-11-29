package app.proxi.data

import android.content.Context
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.settingsStore by preferencesDataStore("proxi_settings")

/** Notification and background settings for private messages. */
data class NotifPrefs(
    val enabled: Boolean = true,
    val sound: Boolean = true,
    val vibration: Boolean = true,
    /** Keep discovering and receiving while the app is closed (foreground service). */
    val background: Boolean = true,
    /** Invisible mode: do not advertise; nobody new can find this phone. */
    val invisible: Boolean = false,
    /** Tell people when you have read their messages (two ticks). */
    val readReceipts: Boolean = true
)

/** Translation settings. An empty [target] means "use the phone's language". */
data class TranslationPrefs(val enabled: Boolean = true, val target: String = "")

/** Look of the app. Colours are ARGB integers. */
data class AppearancePrefs(
    val dark: Boolean = true,
    val sentColor: Int = 0xFF3A3A3A.toInt(),
    val receivedColor: Int = 0xFF2A2A2A.toInt(),
    /** "none", a built-in wallpaper id, or "custom" (a photo chosen from the gallery). */
    val wallpaper: String = "none"
)

object SettingsStore {
    private val THEME_DARK = booleanPreferencesKey("theme_dark")
    private val SENT_COLOR = intPreferencesKey("bubble_sent_color")
    private val RECEIVED_COLOR = intPreferencesKey("bubble_received_color")
    private val WALLPAPER = stringPreferencesKey("chat_wallpaper")
    private val TRANSLATION_ENABLED = booleanPreferencesKey("translation_enabled")
    private val TRANSLATION_TARGET = stringPreferencesKey("translation_target")

    private val ENABLED = booleanPreferencesKey("notif_enabled")
    private val SOUND = booleanPreferencesKey("notif_sound")
    private val VIBRATION = booleanPreferencesKey("notif_vibration")
    private val BACKGROUND = booleanPreferencesKey("background_mode")
    private val ASKED = booleanPreferencesKey("notif_permission_asked")
    private val INVISIBLE = booleanPreferencesKey("invisible_mode")
    private val RECEIPTS = booleanPreferencesKey("read_receipts")

    fun flow(context: Context): Flow<NotifPrefs> = context.applicationContext.settingsStore.data.map { p ->
        NotifPrefs(p[ENABLED] ?: true, p[SOUND] ?: true, p[VIBRATION] ?: true, p[BACKGROUND] ?: true, p[INVISIBLE] ?: false, p[RECEIPTS] ?: true)
    }

    private suspend fun update(context: Context, block: (MutablePreferences) -> Unit) {
        context.applicationContext.settingsStore.edit { block(it) }
    }

    suspend fun setEnabled(context: Context, v: Boolean) = update(context) { it[ENABLED] = v }
    suspend fun setSound(context: Context, v: Boolean) = update(context) { it[SOUND] = v }
    suspend fun setVibration(context: Context, v: Boolean) = update(context) { it[VIBRATION] = v }
    suspend fun setBackground(context: Context, v: Boolean) = update(context) { it[BACKGROUND] = v }
    suspend fun setInvisible(context: Context, v: Boolean) = update(context) { it[INVISIBLE] = v }
    suspend fun setReadReceipts(context: Context, v: Boolean) = update(context) { it[RECEIPTS] = v }

    fun translationFlow(context: Context): Flow<TranslationPrefs> =
        context.applicationContext.settingsStore.data.map { p ->
            TranslationPrefs(p[TRANSLATION_ENABLED] ?: true, p[TRANSLATION_TARGET] ?: "")
        }

    suspend fun setTranslationEnabled(context: Context, v: Boolean) = update(context) { it[TRANSLATION_ENABLED] = v }
    suspend fun setTranslationTarget(context: Context, tag: String) = update(context) { it[TRANSLATION_TARGET] = tag }

    fun appearanceFlow(context: Context): Flow<AppearancePrefs> = context.applicationContext.settingsStore.data.map { p ->
        AppearancePrefs(
            p[THEME_DARK] ?: true,
            p[SENT_COLOR] ?: 0xFF3A3A3A.toInt(),
            p[RECEIVED_COLOR] ?: 0xFF2A2A2A.toInt(),
            p[WALLPAPER] ?: "none"
        )
    }

    suspend fun setDark(context: Context, v: Boolean) = update(context) { it[THEME_DARK] = v }
    suspend fun setSentColor(context: Context, v: Int) = update(context) { it[SENT_COLOR] = v }
    suspend fun setReceivedColor(context: Context, v: Int) = update(context) { it[RECEIVED_COLOR] = v }
    suspend fun setWallpaper(context: Context, v: String) = update(context) { it[WALLPAPER] = v }

    suspend fun permissionAsked(context: Context): Boolean =
        context.applicationContext.settingsStore.data.first()[ASKED] ?: false

    suspend fun setPermissionAsked(context: Context) = update(context) { it[ASKED] = true }
}
