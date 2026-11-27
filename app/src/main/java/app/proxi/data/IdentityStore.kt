package app.proxi.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import java.security.SecureRandom

private val Context.proxiPrefs by preferencesDataStore("proxi_prefs")

/**
 * Random installation identity. Never derived from IMEI, serial numbers or
 * Bluetooth MAC addresses. (Rotating discovery IDs are generated per session in the wireless layer.)
 */
object IdentityStore {
    private val KEY = stringPreferencesKey("install_id")

    suspend fun installId(context: Context): String {
        val prefs = context.applicationContext.proxiPrefs
        prefs.data.first()[KEY]?.let { return it }
        val bytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val id = bytes.joinToString("") { "%02x".format(it) }
        prefs.edit { it[KEY] = id }
        return id
    }
}
