package com.ebchat.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Voice-to-text (transcription) UI, v7.0.0.
 *
 * Honesty rule: a transcript is only ever shown when a real transcription
 * service returned it. There is no on-device speech recogniser wired in and
 * no placeholder text — while no key is configured the UI says so plainly:
 * "Transcription needs an API key (Groq Whisper, free tier) — ask admin".
 *
 * Wiring: the coordinator passes [transcribe] when transcription is
 * configured (a Groq API key held server-side / in the admin Secrets panel,
 * called through the Worker or directly with [GroqWhisperClient] from a
 * trusted caller). When [transcribe] is null the button shows the
 * needs-a-key state. No API key is hard-coded anywhere in this file.
 */

sealed interface TranscriptionState {
    data object Idle : TranscriptionState
    data object Loading : TranscriptionState
    data class Done(val text: String) : TranscriptionState
    data class Error(val message: String) : TranscriptionState
    /** No transcription path is configured (no Groq key). */
    data object NeedsApiKey : TranscriptionState
}

/**
 * Minimal Groq Whisper client (OpenAI-compatible audio transcription
 * endpoint, free tier). The caller supplies the API key — it must come from
 * the admin Secrets panel / server, never from source code. Downloads the
 * audio bytes first (remote or content:// URL via OkHttp), then posts them as
 * multipart `file` with model `whisper-large-v3-turbo`.
 */
object GroqWhisperClient {
    private val http = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    suspend fun transcribe(apiKey: String, audioUrl: String): Result<String> {
        if (apiKey.isBlank()) return Result.failure(IllegalStateException("No Groq API key configured"))
        if (audioUrl.isBlank()) return Result.failure(IllegalStateException("No audio to transcribe"))
        return withContext(Dispatchers.IO) {
            runCatching {
                val audioBytes = http.newCall(Request.Builder().url(audioUrl).get().build())
                    .execute().use { response ->
                        if (!response.isSuccessful) throw IllegalStateException("Could not download audio (HTTP ${response.code})")
                        response.body?.bytes() ?: throw IllegalStateException("Empty audio file")
                    }
                val fileName = audioUrl.substringBefore('?').substringAfterLast('/', "voice.m4a")
                    .takeIf { it.contains('.') } ?: "voice.m4a"
                val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                    .addFormDataPart("model", "whisper-large-v3-turbo")
                    .addFormDataPart(
                        "file", fileName,
                        audioBytes.toRequestBody("audio/*".toMediaType())
                    )
                    .build()
                val request = Request.Builder()
                    .url("https://api.groq.com/openai/v1/audio/transcriptions")
                    .header("Authorization", "Bearer $apiKey")
                    .post(body)
                    .build()
                http.newCall(request).execute().use { response ->
                    val json = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        throw IllegalStateException("Groq returned HTTP ${response.code}")
                    }
                    val text = JSONObject(json).optString("text").trim()
                    if (text.isEmpty()) throw IllegalStateException("Groq returned an empty transcript")
                    text
                }
            }
        }
    }
}

/**
 * "Transcribe" section shown under a voice message.
 *
 * @param transcribe when non-null, called with the voice URL and a callback
 *   receiving the real result; when null, the UI shows the needs-a-key state.
 */
@Composable
fun VoiceTranscriptionSection(
    voiceUrl: String,
    messageId: String,
    transcribe: ((String, (Result<String>) -> Unit) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    var state by remember(messageId) { mutableStateOf<TranscriptionState>(TranscriptionState.Idle) }

    Column(modifier = modifier.fillMaxWidth()) {
        when (val s = state) {
            TranscriptionState.Idle -> {
                TextButton(onClick = {
                    if (transcribe == null) {
                        state = TranscriptionState.NeedsApiKey
                    } else {
                        state = TranscriptionState.Loading
                        transcribe(voiceUrl) { result ->
                            state = result.fold(
                                onSuccess = { TranscriptionState.Done(it) },
                                onFailure = {
                                    TranscriptionState.Error(
                                        it.localizedMessage ?: "Transcription failed — try again"
                                    )
                                }
                            )
                        }
                    }
                }) {
                    Icon(Icons.Default.GraphicEq, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Transcribe")
                }
            }
            TranscriptionState.Loading -> {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(8.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Transcribing…", style = MaterialTheme.typography.bodyMedium)
                }
            }
            is TranscriptionState.Done -> {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .6f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(
                            "Transcript",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(s.text, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            is TranscriptionState.Error -> {
                Column(Modifier.padding(horizontal = 8.dp)) {
                    Text(
                        "Transcription failed: ${s.message}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                    TextButton(onClick = { state = TranscriptionState.Idle }) { Text("Retry") }
                }
            }
            TranscriptionState.NeedsApiKey -> {
                Column(Modifier.padding(horizontal = 8.dp)) {
                    Text(
                        "Transcription needs an API key (Groq Whisper, free tier) — ask admin",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    TextButton(onClick = { state = TranscriptionState.Idle }) { Text("Dismiss") }
                }
            }
        }
    }
}
