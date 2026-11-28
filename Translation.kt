package app.proxi.translate

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

sealed interface TranslationUi {
    data object Loading : TranslationUi
    data class Done(val from: String, val to: String, val text: String) : TranslationUi
    data class Failed(val message: String) : TranslationUi
}

private suspend fun <T> Task<T>.awaitResult(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { cont.resume(it) }
    addOnFailureListener { cont.resumeWithException(it) }
}

/**
 * Manual, per-message translation. Language detection and translation run on the phone (Google ML Kit);
 * the message text is never sent to a server. Internet is only needed to download a language pack the first time.
 */
object TranslationService {
    private const val OFFLINE =
        "Translation needs the internet the first time you use a language, to download a small language pack (about 30 MB). " +
            "Connect to the internet and try again. Normal messaging is not affected."

    fun displayName(tag: String): String =
        Locale.forLanguageTag(tag).getDisplayLanguage(Locale.getDefault()).replaceFirstChar { it.uppercase() }.ifEmpty { tag }

    fun defaultTarget(): String = TranslateLanguage.fromLanguageTag(Locale.getDefault().language) ?: TranslateLanguage.ENGLISH

    fun allLanguages(): List<String> = TranslateLanguage.getAllLanguages().sortedBy { displayName(it) }

    private fun isOnline(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    suspend fun translate(context: Context, text: String, target: String): TranslationUi {
        val identifier = LanguageIdentification.getClient()
        val detected = try {
            identifier.identifyLanguage(text).awaitResult()
        } catch (e: Exception) {
            "und"
        } finally {
            identifier.close()
        }
        val source = if (detected == "und") null else TranslateLanguage.fromLanguageTag(detected)
        if (source == null) return TranslationUi.Failed("Could not tell which language this message is in.")
        if (source == target) return TranslationUi.Failed("This message is already in ${displayName(target)}.")

        val translator = Translation.getClient(
            TranslatorOptions.Builder().setSourceLanguage(source).setTargetLanguage(target).build()
        )
        return try {
            translator.downloadModelIfNeeded(DownloadConditions.Builder().build()).awaitResult()
            val out = translator.translate(text).awaitResult()
            TranslationUi.Done(displayName(source), displayName(target), out)
        } catch (e: Exception) {
            if (!isOnline(context)) TranslationUi.Failed(OFFLINE) else TranslationUi.Failed("Translation failed. Please try again.")
        } finally {
            translator.close()
        }
    }
}
