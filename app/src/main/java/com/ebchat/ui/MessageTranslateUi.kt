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
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.AssistChip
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
import com.ebchat.data.Message
import com.ebchat.data.MessageActions

/** Languages offered by in-chat translate. Codes are BCP-47-style short codes. */
enum class TranslateLanguage(val code: String, val label: String) {
    BENGALI("bn", "বাংলা"),
    ENGLISH("en", "English"),
    ARABIC("ar", "العربية"),
    HINDI("hi", "हिन्दी");

    companion object {
        fun fromCode(code: String): TranslateLanguage =
            entries.firstOrNull { it.code == code } ?: BENGALI
    }
}

sealed interface TranslationUiState {
    data object Idle : TranslationUiState
    data object Loading : TranslationUiState
    data class Done(val text: String, val language: TranslateLanguage) : TranslationUiState
    data class Error(val message: String) : TranslationUiState
    /** No AI path is wired (no Gemini / assistant configured). */
    data object NeedsConfiguration : TranslationUiState
}

/**
 * In-chat translate section, shown under a message after the long-press
 * "Translate" action.
 *
 * The original text is NEVER overwritten: the translation is shown below it,
 * and — when [onTranslated] is supplied — stored in
 * [Message.translationCache] via [MessageActions.withTranslation] so the next
 * open is instant and costs no AI call.
 *
 * @param translate when non-null, the existing AI/Gemini path: the coordinator
 *   wires it to `viewModel.askAssistant("Translate … into <language> …",
 *   emptyList()) { result -> … }` (the same path ChatScreen already uses for
 *   "Translate to Bengali (AI)"). When null the UI explains that translation
 *   needs configuration instead of inventing a translation.
 */
@Composable
fun MessageTranslateSection(
    message: Message,
    translate: ((String, TranslateLanguage, (Result<String>) -> Unit) -> Unit)? = null,
    onTranslated: ((Message) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    var language by remember(message.messageId) {
        mutableStateOf(TranslateLanguage.BENGALI)
    }
    var state by remember(message.messageId) {
        mutableStateOf<TranslationUiState>(
            MessageActions.cachedTranslation(message, language.code)?.let {
                TranslationUiState.Done(it, language)
            } ?: TranslationUiState.Idle
        )
    }

    fun startTranslation(target: TranslateLanguage) {
        language = target
        val cached = MessageActions.cachedTranslation(message, target.code)
        if (cached != null) {
            state = TranslationUiState.Done(cached, target)
            return
        }
        if (translate == null) {
            state = TranslationUiState.NeedsConfiguration
            return
        }
        state = TranslationUiState.Loading
        translate(message.text, target) { result ->
            result.fold(
                onSuccess = { text ->
                    val trimmed = text.trim()
                    if (trimmed.isEmpty()) {
                        state = TranslationUiState.Error("The AI returned an empty translation — try again")
                    } else {
                        state = TranslationUiState.Done(trimmed, target)
                        onTranslated?.invoke(MessageActions.withTranslation(message, target.code, trimmed))
                    }
                },
                onFailure = {
                    state = TranslationUiState.Error(it.localizedMessage ?: "Translation failed — try again")
                }
            )
        }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            "Original",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(message.text, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Translate, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Translate to:", style = MaterialTheme.typography.labelMedium)
        }
        Spacer(Modifier.height(6.dp))
        Row {
            TranslateLanguage.entries.forEach { lang ->
                AssistChip(
                    onClick = { startTranslation(lang) },
                    label = { Text(lang.label) },
                    modifier = Modifier.padding(end = 6.dp)
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        when (val s = state) {
            TranslationUiState.Idle -> {
                TextButton(onClick = { startTranslation(language) }) { Text("Translate") }
            }
            TranslationUiState.Loading -> {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(8.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Translating to ${language.label}…", style = MaterialTheme.typography.bodyMedium)
                }
            }
            is TranslationUiState.Done -> {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .6f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(
                            "Translated · ${s.language.label}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(s.text, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            is TranslationUiState.Error -> {
                Column {
                    Text(
                        "Translation failed: ${s.message}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                    TextButton(onClick = { startTranslation(language) }) { Text("Retry") }
                }
            }
            TranslationUiState.NeedsConfiguration -> {
                Text(
                    "Translation needs configuration — the AI/Gemini path is not set up yet. Ask the admin to configure it.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
