package com.ebchat.ui

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ebchat.data.CachedStickerResponse
import com.ebchat.data.StorySticker
import com.ebchat.data.StoryStickerType
import com.ebchat.data.countdownLabel
import com.ebchat.data.pollPercent
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID

// ---------------------------------------------------------------------------
// Composer side: pick a sticker and fill it in.
// ---------------------------------------------------------------------------

/**
 * v7.2 — sticker picker for the story composer.
 *
 * One sticker per add (the composer can add several — each gets its own id).
 * Poll: a question plus 2–4 options. Question: just a prompt, viewers answer
 * in free text. Countdown: a title plus a target date/time, which must be in
 * the future. The [StorySticker.isValid] check gates the Add button, so an
 * unfinished sticker can never be published.
 */
@Composable
fun StoryStickerPickerDialog(
    onAdd: (StorySticker) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var type by remember { mutableStateOf(StoryStickerType.POLL) }
    var question by remember { mutableStateOf("") }
    val options = remember { mutableStateListOf("", "") }
    val defaultTarget = remember {
        Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, 1) }.timeInMillis
    }
    var targetMs by remember { mutableLongStateOf(defaultTarget) }

    // Same pattern as the date picker in AuthScreen: the dialogs are created
    // here and shown from the button clicks below, never during composition.
    val targetCal = Calendar.getInstance().apply { timeInMillis = targetMs }
    val datePickerDialog = DatePickerDialog(
        context,
        { _, year, month, day ->
            val next = Calendar.getInstance().apply {
                timeInMillis = targetMs
                set(Calendar.YEAR, year); set(Calendar.MONTH, month); set(Calendar.DAY_OF_MONTH, day)
            }
            targetMs = next.timeInMillis
        },
        targetCal.get(Calendar.YEAR), targetCal.get(Calendar.MONTH), targetCal.get(Calendar.DAY_OF_MONTH)
    )
    val timePickerDialog = TimePickerDialog(
        context,
        { _, hour, minute ->
            val next = Calendar.getInstance().apply {
                timeInMillis = targetMs
                set(Calendar.HOUR_OF_DAY, hour); set(Calendar.MINUTE, minute)
                set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            }
            targetMs = next.timeInMillis
        },
        targetCal.get(Calendar.HOUR_OF_DAY), targetCal.get(Calendar.MINUTE), false
    )

    val draft = StorySticker(
        id = UUID.randomUUID().toString(),
        type = type,
        question = question,
        options = options.toList(),
        targetEpochMs = targetMs
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("Add a sticker"), fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // v7.3 warm glass: the selected sticker type reads as a warm pill.
                    val warmChipColors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = WarmGlassTokens.Coral,
                        selectedLabelColor = Color.White,
                        selectedLeadingIconColor = Color.White
                    )
                    FilterChip(
                        selected = type == StoryStickerType.POLL,
                        onClick = { type = StoryStickerType.POLL },
                        label = { Text(tr("Poll")) },
                        colors = warmChipColors,
                        leadingIcon = { Icon(Icons.Default.BarChart, null, modifier = Modifier.size(16.dp)) }
                    )
                    FilterChip(
                        selected = type == StoryStickerType.QUESTION,
                        onClick = { type = StoryStickerType.QUESTION },
                        label = { Text(tr("Question")) },
                        colors = warmChipColors,
                        leadingIcon = { Icon(Icons.Default.TextFields, null, modifier = Modifier.size(16.dp)) }
                    )
                    FilterChip(
                        selected = type == StoryStickerType.COUNTDOWN,
                        onClick = { type = StoryStickerType.COUNTDOWN },
                        label = { Text(tr("Countdown")) },
                        colors = warmChipColors,
                        leadingIcon = { Icon(Icons.Default.Timer, null, modifier = Modifier.size(16.dp)) }
                    )
                }
                OutlinedTextField(
                    value = question,
                    onValueChange = { if (it.length <= StorySticker.MAX_QUESTION_CHARS) question = it },
                    label = {
                        Text(
                            when (type) {
                                StoryStickerType.COUNTDOWN -> tr("What are you counting down to?")
                                else -> tr("Ask something…")
                            }
                        )
                    },
                    supportingText = { Text("${question.length}/${StorySticker.MAX_QUESTION_CHARS}") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    shape = RoundedCornerShape(WarmGlassTokens.CornerTile),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = WarmGlassTokens.Coral,
                        unfocusedBorderColor = WarmGlassTokens.Coral.copy(alpha = .35f),
                        cursorColor = WarmGlassTokens.CoralDeep
                    )
                )
                if (type == StoryStickerType.POLL) {
                    options.forEachIndexed { index, option ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = option,
                                onValueChange = { if (it.length <= StorySticker.MAX_OPTION_CHARS) options[index] = it },
                                label = { Text(tr("Option ${index + 1}")) },
                                modifier = Modifier.weight(1f),
                                singleLine = true
                            )
                            if (options.size > StorySticker.MIN_POLL_OPTIONS) {
                                IconButton(onClick = { options.removeAt(index) }) {
                                    Icon(Icons.Default.Close, tr("Remove option"))
                                }
                            }
                        }
                    }
                    if (options.size < StorySticker.MAX_POLL_OPTIONS) {
                        OutlinedButton(
                            onClick = { options.add("") },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Add, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(tr("Add option"))
                        }
                    }
                    Text(
                        tr("2–4 options. Viewers pick one; they can change their vote."),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp
                    )
                }
                if (type == StoryStickerType.QUESTION) {
                    Text(
                        tr("Viewers answer in their own words. Answers are saved on each viewer's device."),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp
                    )
                }
                if (type == StoryStickerType.COUNTDOWN) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { datePickerDialog.show() }, modifier = Modifier.weight(1f)) {
                            Text(SimpleDateFormat("EEE, MMM d", Locale.getDefault()).format(Date(targetMs)))
                        }
                        OutlinedButton(onClick = { timePickerDialog.show() }, modifier = Modifier.weight(1f)) {
                            Text(SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date(targetMs)))
                        }
                    }
                    if (targetMs <= System.currentTimeMillis()) {
                        Text(
                            tr("Pick a date and time in the future."),
                            color = MaterialTheme.colorScheme.error,
                            fontSize = 12.sp
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onAdd(draft.cleaned()) },
                enabled = draft.isValid(),
                shape = RoundedCornerShape(WarmGlassTokens.CornerPill),
                colors = ButtonDefaults.buttonColors(
                    containerColor = WarmGlassTokens.CoralDeep,
                    contentColor = Color.White,
                    disabledContainerColor = WarmGlassTokens.Coral.copy(alpha = .35f)
                )
            ) {
                Text(tr("Add sticker"))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(tr("Cancel")) }
        }
    )
}

// ---------------------------------------------------------------------------
// Viewer side: render a sticker and let the viewer interact with it.
// ---------------------------------------------------------------------------

/**
 * v7.2 — one sticker inside [FullScreenStoryViewer].
 *
 * Poll: every option shows its real share of the votes stored on this device
 * ([CachedStickerResponse] rows); tapping an option votes, tapping another
 * moves the vote. Question: a free-text answer, one per viewer, replaceable.
 * Countdown: the real time left, ticking once a second from the device clock.
 * Nothing here is faked: with no local votes yet the poll shows 0% everywhere
 * and the label says the counts are from this device only.
 *
 * @param isOwnStory the story owner sees the same real counts, plus the
 *   answers viewers left on this device for a Question sticker.
 */
@Composable
fun StoryStickerCard(
    sticker: StorySticker,
    myUid: String?,
    responses: List<CachedStickerResponse>,
    isOwnStory: Boolean,
    onVote: (Int) -> Unit,
    onAnswer: (String) -> Unit
) {
    val mine = responses.filter { it.stickerId == sticker.id }
    // v7.3 warm glass: a warm coral-tinted glass card with a bright rim, so the
    // sticker reads as part of the warm story viewer instead of plain white glass.
    Surface(
        color = WarmGlassTokens.Coral.copy(alpha = .30f),
        shape = RoundedCornerShape(WarmGlassTokens.CornerTile),
        border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = .45f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    when {
                        sticker.isPoll -> Icons.Default.BarChart
                        sticker.isQuestion -> Icons.Default.TextFields
                        else -> Icons.Default.Timer
                    },
                    null,
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    sticker.question,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    modifier = Modifier.weight(1f)
                )
            }
            when {
                sticker.isPoll -> PollStickerBody(sticker, mine, myUid, onVote)
                sticker.isQuestion -> QuestionStickerBody(sticker, mine, myUid, isOwnStory, onAnswer)
                sticker.isCountdown -> CountdownStickerBody(sticker)
            }
        }
    }
}

@Composable
private fun PollStickerBody(
    sticker: StorySticker,
    responses: List<CachedStickerResponse>,
    myUid: String?,
    onVote: (Int) -> Unit
) {
    val votes = responses.filter { it.optionIndex >= 0 }
    val total = votes.size
    val myVote = votes.firstOrNull { it.voterId == myUid }?.optionIndex
    sticker.options.forEachIndexed { index, option ->
        val count = votes.count { it.optionIndex == index }
        val percent = pollPercent(count, total)
        val selected = myVote == index
        Surface(
            onClick = { onVote(index) },
            color = if (selected) WarmGlassTokens.Coral.copy(alpha = .55f) else Color.White.copy(alpha = .12f),
            shape = RoundedCornerShape(12.dp),
            border = if (selected) androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = .65f)) else null,
            modifier = Modifier.fillMaxWidth()
        ) {
            Box(Modifier.fillMaxWidth()) {
                // Real share of the real local votes — 0% everywhere until someone votes.
                Box(
                    Modifier
                        .fillMaxWidth((percent / 100f).coerceIn(0f, 1f))
                        .height(38.dp)
                        .background(WarmGlassTokens.PinkSoft.copy(alpha = .45f), RoundedCornerShape(12.dp))
                )
                Row(
                    Modifier.fillMaxWidth().height(38.dp).padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (selected) {
                        Icon(Icons.Default.Check, tr("Your vote"), tint = Color.White, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(option, color = Color.White, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Text("$percent%", color = Color.White.copy(alpha = .85f), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
    Text(
        if (total == 0) tr("No votes yet · counted on this device only")
        else tr("$total vote${if (total == 1) "" else "s"} · counted on this device only"),
        color = Color.White.copy(alpha = .7f),
        fontSize = 11.sp
    )
}

@Composable
private fun QuestionStickerBody(
    sticker: StorySticker,
    responses: List<CachedStickerResponse>,
    myUid: String?,
    isOwnStory: Boolean,
    onAnswer: (String) -> Unit
) {
    val myAnswer = responses.firstOrNull { it.voterId == myUid }?.answerText.orEmpty()
    var text by remember(sticker.id, myAnswer) { mutableStateOf(myAnswer) }
    if (!isOwnStory) {
        OutlinedTextField(
            value = text,
            onValueChange = { if (it.length <= StorySticker.MAX_ANSWER_CHARS) text = it },
            placeholder = { Text(tr("Type your answer…"), color = Color.White.copy(alpha = .7f)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = false,
            maxLines = 3,
            shape = RoundedCornerShape(12.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = Color.White,
                unfocusedTextColor = Color.White,
                focusedBorderColor = Color.White.copy(alpha = .75f),
                unfocusedBorderColor = Color.White.copy(alpha = .35f),
                focusedContainerColor = Color.Black.copy(alpha = .25f),
                unfocusedContainerColor = Color.Black.copy(alpha = .25f)
            )
        )
        Button(
            onClick = { onAnswer(text.trim()) },
            enabled = text.isNotBlank() && text.trim() != myAnswer,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(WarmGlassTokens.CornerPill),
            colors = ButtonDefaults.buttonColors(
                containerColor = WarmGlassTokens.CoralDeep,
                contentColor = Color.White,
                disabledContainerColor = WarmGlassTokens.Coral.copy(alpha = .35f)
            )
        ) {
            Text(if (myAnswer.isBlank()) tr("Send answer") else tr("Update answer"))
        }
        if (myAnswer.isNotBlank()) {
            Text(tr("Your answer is saved on this device."), color = Color.White.copy(alpha = .7f), fontSize = 11.sp)
        }
    } else {
        // The owner sees only answers left on this device (responses are local-only).
        val answers = responses.filter { it.answerText.isNotBlank() }
        if (answers.isEmpty()) {
            Text(tr("No answers yet · answers are saved on each viewer's device"), color = Color.White.copy(alpha = .7f), fontSize = 11.sp)
        } else {
            Text(tr("${answers.size} answer${if (answers.size == 1) "" else "s"} on this device:"), color = Color.White.copy(alpha = .85f), fontSize = 12.sp, fontWeight = FontWeight.Bold)
            answers.take(5).forEach { answer ->
                Text(
                    "${answer.voterName.ifBlank { tr("Someone") }}: ${answer.answerText}",
                    color = Color.White,
                    fontSize = 13.sp
                )
            }
        }
    }
}

@Composable
private fun CountdownStickerBody(sticker: StorySticker) {
    // Ticks once a second from the real clock, like MaintenanceCountdownCard.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(sticker.id, sticker.targetEpochMs) {
        while (true) {
            now = System.currentTimeMillis()
            kotlinx.coroutines.delay(1000)
        }
    }
    Text(
        countdownLabel(sticker.targetEpochMs, now),
        color = Color.White,
        fontSize = 22.sp,
        fontWeight = FontWeight.ExtraBold,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth()
    )
    Text(
        SimpleDateFormat("EEE, MMM d · hh:mm a", Locale.getDefault()).format(Date(sticker.targetEpochMs)),
        color = Color.White.copy(alpha = .75f),
        fontSize = 12.sp,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth()
    )
}
