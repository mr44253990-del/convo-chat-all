package com.ebchat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ebchat.data.AudioTrack
import com.ebchat.data.FlagshipConfig
import com.ebchat.data.StorySticker

/** Longest story text the app already accepts elsewhere (shared-story cap). */
const val MAX_TEXT_STORY_CHARS = 300

/**
 * v7.2 — text story composer.
 *
 * Until now every story the app uploaded carried the fixed text "My Story":
 * photo/video stories had no caption of their own and there was no way to post
 * a text-only story at all. This dialog lets the user write real text (up to
 * [MAX_TEXT_STORY_CHARS] characters) and optionally attach a song from the
 * existing audio library — the same [AudioLibrarySheet] picker the Create hub
 * already uses for photo stories, so no new picker and no new data model.
 *
 * Publishing goes through the existing `uploadStory(text, "", "", audio)`:
 * a text-only story, which [FullScreenStoryViewer] already renders on its
 * gradient background. The preview below mirrors that rendering so what the
 * user sees here is what viewers will see.
 *
 * v7.2 — stickers: the composer can add Poll / Question / Countdown stickers
 * ([StoryStickerPickerDialog]); they publish on the story via `uploadStory`'s
 * `stickers` parameter and render in the viewer as [StoryStickerCard].
 */
@Composable
fun TextStoryDialog(
    config: FlagshipConfig,
    onPublish: (String, AudioTrack?, List<StorySticker>) -> Unit,
    onDismiss: () -> Unit
) {
    var text by remember { mutableStateOf("") }
    var track by remember { mutableStateOf<AudioTrack?>(null) }
    var showAudioSheet by remember { mutableStateOf(false) }
    var stickers by remember { mutableStateOf<List<StorySticker>>(emptyList()) }
    var showStickerPicker by remember { mutableStateOf(false) }

    // Only one sheet at a time: the library replaces this dialog while it is open.
    if (showAudioSheet) {
        AudioLibrarySheet(
            config,
            onPick = { picked -> track = picked; showAudioSheet = false },
            onDismiss = { showAudioSheet = false }
        )
    } else if (showStickerPicker) {
        StoryStickerPickerDialog(
            onAdd = { added -> stickers = stickers + added; showStickerPicker = false },
            onDismiss = { showStickerPicker = false }
        )
    } else {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(tr("Text story"), fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { if (it.length <= MAX_TEXT_STORY_CHARS) text = it },
                        placeholder = { Text(tr("Write something…")) },
                        supportingText = { Text("${text.length}/$MAX_TEXT_STORY_CHARS") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 3,
                        maxLines = 5,
                        shape = RoundedCornerShape(WarmGlassTokens.CornerTile),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = WarmGlassTokens.Coral,
                            unfocusedBorderColor = WarmGlassTokens.Coral.copy(alpha = .35f),
                            cursorColor = WarmGlassTokens.CoralDeep
                        )
                    )
                    // Live preview, rendered exactly like the story viewer does
                    // for a text-only story (warm peach -> coral -> pink gradient,
                    // centred text) — v7.3 warm glass.
                    if (text.isNotBlank()) {
                        Box(
                            Modifier.fillMaxWidth().height(170.dp)
                                .background(
                                    Brush.verticalGradient(
                                        listOf(WarmGlassTokens.Coral, WarmGlassTokens.Pink, WarmGlassTokens.VioletDeep)
                                    ),
                                    shape = RoundedCornerShape(WarmGlassTokens.CornerCard)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text,
                                color = Color.White,
                                style = MaterialTheme.typography.headlineSmall,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(20.dp)
                            )
                        }
                    }
                    val chosen = track
                    if (config.audioLibraryEnabled) {
                        if (chosen != null) {
                            AudioTrackChip(
                                chosen.title, chosen.artist, chosen.artwork, chosen.url, chosen.source,
                                onRemove = { track = null }
                            )
                        }
                        OutlinedButton(
                            onClick = { showAudioSheet = true },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.LibraryMusic, null)
                            Spacer(Modifier.width(6.dp))
                            Text(if (chosen == null) tr("Add music to your story") else tr("Change story music"))
                        }
                    }
                    // v7.2: interactive stickers — Poll, Question, Countdown.
                    // Each added sticker is listed with its prompt and can be removed.
                    stickers.forEach { sticker ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.BarChart, null, modifier = Modifier.padding(end = 8.dp))
                            Text(
                                sticker.question,
                                modifier = Modifier.weight(1f),
                                maxLines = 1
                            )
                            Text(
                                when {
                                    sticker.isPoll -> tr("Poll")
                                    sticker.isQuestion -> tr("Question")
                                    else -> tr("Countdown")
                                },
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            IconButton(onClick = { stickers = stickers - sticker }) {
                                Icon(Icons.Default.Close, tr("Remove sticker"))
                            }
                        }
                    }
                    OutlinedButton(
                        onClick = { showStickerPicker = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.BarChart, null)
                        Spacer(Modifier.width(6.dp))
                        Text(if (stickers.isEmpty()) tr("Add a sticker") else tr("Add another sticker"))
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { onPublish(text.trim(), track, stickers) },
                    enabled = text.isNotBlank(),
                    shape = RoundedCornerShape(WarmGlassTokens.CornerPill),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = WarmGlassTokens.CoralDeep,
                        contentColor = Color.White,
                        disabledContainerColor = WarmGlassTokens.Coral.copy(alpha = .35f)
                    )
                ) {
                    Icon(Icons.Default.TextFields, null)
                    Spacer(Modifier.width(6.dp))
                    Text(tr("Publish"))
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) { Text(tr("Cancel")) }
            }
        )
    }
}
