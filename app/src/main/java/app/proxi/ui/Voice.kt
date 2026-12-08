package app.proxi.ui

import android.content.Context
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.proxi.data.MessageEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.io.File

const val MAX_VOICE_MS = 30_000

fun formatDuration(ms: Int): String {
    val s = ms / 1000
    return "%d:%02d".format(s / 60, s % 60)
}

/** Records mono voice audio, hard-limited to 30 seconds. Prefers Opus (Ogg); falls back to AAC if the phone cannot. */
@Suppress("DEPRECATION")
class VoiceRecorder(private val context: Context) {
    private var recorder: MediaRecorder? = null
    private var file: File? = null
    private var startedAt = 0L

    fun start(id: String, onMax: () -> Unit): Boolean {
        cancel()
        val dir = File(context.filesDir, "media").apply { mkdirs() }
        for (opus in listOf(true, false)) {
            val f = File(dir, "$id.${if (opus) "ogg" else "m4a"}")
            var r: MediaRecorder? = null
            try {
                r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else MediaRecorder()
                r.setAudioSource(MediaRecorder.AudioSource.MIC)
                if (opus) {
                    r.setOutputFormat(MediaRecorder.OutputFormat.OGG)
                    r.setAudioEncoder(MediaRecorder.AudioEncoder.OPUS)
                } else {
                    r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                    r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                }
                r.setAudioChannels(1)
                r.setAudioSamplingRate(16_000)
                r.setAudioEncodingBitRate(24_000)
                r.setMaxDuration(MAX_VOICE_MS)
                r.setOutputFile(f.absolutePath)
                r.setOnInfoListener { _, what, _ ->
                    if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED) onMax()
                }
                r.prepare()
                r.start()
                recorder = r
                file = f
                startedAt = SystemClock.elapsedRealtime()
                return true
            } catch (e: Exception) {
                runCatching { r?.release() }
                f.delete()
            }
        }
        return false
    }

    /** Stops and returns the file and its duration, or null if it was too short or failed. */
    fun stop(): Pair<File, Int>? {
        val r = recorder ?: return null
        val f = file
        val duration = (SystemClock.elapsedRealtime() - startedAt).toInt().coerceAtMost(MAX_VOICE_MS)
        recorder = null
        file = null
        val ok = try { r.stop(); true } catch (e: Exception) { false }
        runCatching { r.release() }
        if (!ok || f == null || duration < 700) {
            f?.delete()
            return null
        }
        return f to duration
    }

    /** Stops and discards the recording; nothing is sent. */
    fun cancel() {
        val r = recorder
        val f = file
        recorder = null
        file = null
        if (r != null) {
            runCatching { r.stop() }
            runCatching { r.release() }
        }
        f?.delete()
    }
}

/** One voice message plays at a time. */
object VoicePlayer {
    private var player: MediaPlayer? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main + kotlinx.coroutines.CoroutineExceptionHandler { _, _ -> })
    private var ticker: Job? = null
    val playingId = MutableStateFlow<String?>(null)
    val position = MutableStateFlow(0)

    fun play(id: String, path: String) {
        stop()
        val mp = MediaPlayer()
        try {
            mp.setDataSource(path)
            mp.setOnCompletionListener { stop() }
            mp.prepare()
            mp.start()
        } catch (e: Exception) {
            runCatching { mp.release() }
            return
        }
        player = mp
        playingId.value = id
        ticker = scope.launch {
            while (true) {
                position.value = runCatching { player?.currentPosition ?: 0 }.getOrDefault(0)
                delay(150)
            }
        }
    }

    fun stop() {
        ticker?.cancel()
        ticker = null
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
        playingId.value = null
        position.value = 0
    }
}

@Composable
fun VoiceContent(m: MessageEntity) {
    val playing by VoicePlayer.playingId.collectAsStateWithLifecycle()
    val pos by VoicePlayer.position.collectAsStateWithLifecycle()
    val path = m.filePath
    if (path == null) {
        val pct = if (m.sizeBytes > 0) m.progress * 100 / m.sizeBytes else 0
        Text("Receiving voice message... $pct%", color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    val isPlaying = playing == m.id
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        IconButton(onClick = { if (isPlaying) VoicePlayer.stop() else VoicePlayer.play(m.id, path) }) {
            Icon(if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (isPlaying) "Pause" else "Play")
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            LinearProgressIndicator(
                progress = { if (isPlaying && m.durationMs > 0) (pos.toFloat() / m.durationMs).coerceIn(0f, 1f) else 0f },
                modifier = Modifier.width(140.dp)
            )
            Text(
                if (isPlaying) "${formatDuration(pos)} / ${formatDuration(m.durationMs)}" else formatDuration(m.durationMs),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * Press and hold to record, release to send, slide left and release to cancel.
 * [onStart] returns false when recording could not begin (for example permission missing).
 */
@Composable
fun HoldToRecordButton(
    recording: Boolean,
    onStart: () -> Boolean,
    onSlide: (cancelling: Boolean) -> Unit,
    onEnd: (cancelled: Boolean) -> Unit
) {
    val start by rememberUpdatedState(onStart)
    val slide by rememberUpdatedState(onSlide)
    val end by rememberUpdatedState(onEnd)
    Box(
        Modifier
            .size(if (recording) 56.dp else 48.dp)
            .clip(CircleShape)
            .background(if (recording) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.surfaceVariant)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    if (!start()) return@awaitEachGesture
                    var cancelled = false
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull() ?: break
                        if (!change.pressed) break
                        cancelled = (down.position.x - change.position.x) > 160f
                        slide(cancelled)
                        change.consume()
                    }
                    end(cancelled)
                }
            },
        contentAlignment = Alignment.Center
    ) { Icon(Icons.Filled.Mic, "Hold to record a voice message") }
}
