package com.ebchat.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ebchat.data.Message
import com.ebchat.data.MessageActions
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Small "Edited" label shown under an edited bubble, with the edit time when known. */
@Composable
fun EditedLabel(message: Message, modifier: Modifier = Modifier) {
    if (!message.edited && message.editedAt == null) return
    val time = message.editedAt?.let {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(it))
    }
    Text(
        text = if (time.isNullOrBlank()) "Edited" else "Edited · $time",
        fontSize = 10.sp,
        fontStyle = FontStyle.Italic,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier
    )
}

/**
 * Edit-message dialog. The Save button stays disabled while the text is blank
 * or unchanged. The caller must already have checked
 * [MessageActions.canEdit]; if the window has just expired the dialog shows the
 * reason instead of saving (the [onSave] result is ignored in that case).
 */
@Composable
fun EditMessageDialog(
    message: Message,
    currentUserId: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var draft by remember(message.messageId) { mutableStateOf(message.text) }
    val nowMs = System.currentTimeMillis()
    val blockedReason = MessageActions.editBlockedReason(message, currentUserId, nowMs)
    val canSave = blockedReason == null && draft.trim().isNotEmpty() && draft.trim() != message.text

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Edit, contentDescription = null) },
        title = { Text("Edit message") },
        text = {
            Column {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Message") },
                    singleLine = false,
                    minLines = 2,
                    maxLines = 6,
                    enabled = blockedReason == null
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = blockedReason
                        ?: "You can edit a message within 5 minutes of sending it. The edited message shows an \"Edited\" label.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(enabled = canSave, onClick = { onSave(draft.trim()) }) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

/** Which delete the user chose in [DeleteMessageDialog]. */
enum class DeleteChoice { FOR_ME, FOR_EVERYONE }

/**
 * Delete dialog. "Delete for everyone" is only offered when
 * [MessageActions.canDeleteForEveryone] allows it; otherwise the button is
 * shown disabled with the 1-hour rule explained underneath, so the user is
 * never left guessing why the option is missing.
 */
@Composable
fun DeleteMessageDialog(
    message: Message,
    currentUserId: String,
    onDelete: (DeleteChoice) -> Unit,
    onDismiss: () -> Unit
) {
    val nowMs = System.currentTimeMillis()
    val canDeleteForEveryone = MessageActions.canDeleteForEveryone(message, currentUserId, nowMs)
    val blockedReason = MessageActions.deleteForEveryoneBlockedReason(message, currentUserId, nowMs)

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Delete, contentDescription = null) },
        title = { Text("Delete message?") },
        text = {
            Column {
                Text(
                    text = if (message.text.isBlank()) "Delete this message?" else "“${message.text.take(120)}”",
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = if (canDeleteForEveryone) {
                        "Delete for everyone removes this message for all participants. " +
                            "You can only do this within 1 hour of sending it."
                    } else {
                        (blockedReason ?: "Delete for everyone is not available for this message.") +
                            " You can still delete it for yourself."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Row {
                TextButton(onClick = { onDelete(DeleteChoice.FOR_ME) }) { Text("Delete for me") }
                TextButton(
                    enabled = canDeleteForEveryone,
                    onClick = { onDelete(DeleteChoice.FOR_EVERYONE) }
                ) { Text("Delete for everyone") }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
