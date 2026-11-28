package app.proxi.data

import android.content.Context
import app.proxi.crypto.Crypto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The installation identity is the ID derived from this phone's public key (see Crypto).
 * It is random, never derived from IMEI, serial numbers or Bluetooth MAC addresses.
 */
object IdentityStore {
    suspend fun installId(context: Context): String = withContext(Dispatchers.IO) { Crypto.identity(context).id }
}
