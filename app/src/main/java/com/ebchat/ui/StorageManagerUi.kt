package com.ebchat.ui

import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ebchat.data.StorageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Storage manager screen (v7).
 *
 * Shows the real totals from [StorageManager] — chat text (Room database),
 * images, voice, files and temp cache — plus one row per conversation with
 * its size and a Clear button.
 *
 * SAFE DELETE: tapping Clear first shows a preview of exactly what would be
 * removed (downloaded copies that can be downloaded again) and what would be
 * kept (copies that may be the only copy). Nothing is deleted until the user
 * confirms in that dialog. Messages, the database, sent media and photos
 * whose server copy is gone are never deleted.
 */
@Composable
fun StorageManagerScreen(onBack: () -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var report by remember { mutableStateOf<StorageManager.StorageReport?>(null) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var pendingClear by remember { mutableStateOf<StorageManager.ChatStorage?>(null) }
    var pendingPreview by remember { mutableStateOf<StorageManager.ClearResult?>(null) }
    var pendingClearAll by remember { mutableStateOf(false) }
    var clearAllPreview by remember { mutableStateOf<StorageManager.ClearResult?>(null) }
    var resultMessage by remember { mutableStateOf<String?>(null) }

    fun reload() {
        loading = true
        scope.launch {
            report = withContext(Dispatchers.IO) {
                runCatching { StorageManager.computeStorage(context) }.getOrNull()
            }
            loading = false
        }
    }

    LaunchedEffect(Unit) { reload() }

    // Load the safe-delete preview when a per-chat Clear is tapped.
    LaunchedEffect(pendingClear) {
        val chat = pendingClear ?: return@LaunchedEffect
        pendingPreview = withContext(Dispatchers.IO) {
            runCatching { StorageManager.previewClearCache(context, chat.chatId) }.getOrNull()
        }
    }
    LaunchedEffect(pendingClearAll) {
        if (!pendingClearAll) return@LaunchedEffect
        clearAllPreview = withContext(Dispatchers.IO) {
            runCatching { StorageManager.previewClearAllCache(context) }.getOrNull()
        }
    }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Back") }
            Text("Storage", fontWeight = FontWeight.Black, fontSize = 20.sp, modifier = Modifier.weight(1f))
            if (loading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        }

        val breakdown = report?.breakdown
        // ---- Total used ---------------------------------------------------------
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .5f)).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text("Total used", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                if (breakdown == null) "Calculating…" else Formatter.formatShortFileSize(context, breakdown.totalBytes),
                fontWeight = FontWeight.Black, fontSize = 28.sp
            )
            if (breakdown != null) {
                Text(
                    "${breakdown.chatCount} chats · ${breakdown.messageCount} messages",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // ---- Breakdown by type --------------------------------------------------
        if (breakdown != null) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                StorageTypeRow(Icons.Default.Chat, "Chats (messages)", breakdown.chatTextBytes, context)
                StorageTypeRow(Icons.Default.Image, "Images", breakdown.imageBytes, context)
                StorageTypeRow(Icons.Default.Mic, "Voice messages", breakdown.voiceBytes, context)
                StorageTypeRow(Icons.Default.AttachFile, "Files", breakdown.fileBytes, context)
                StorageTypeRow(Icons.Default.Cached, "Cache (temporary files)", breakdown.cacheBytes, context)
            }
        }

        resultMessage?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 16.sp) }

        // ---- Per-chat rows ------------------------------------------------------
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Chats", fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = { if (!busy) pendingClearAll = true }, enabled = !busy && (breakdown?.totalBytes ?: 0L) > 0) {
                Text("Clear all cache", color = MaterialTheme.colorScheme.error)
            }
        }
        if (report != null && report!!.chats.isEmpty()) {
            Text("No chats stored on this phone yet.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f, fill = false)) {
            items(report?.chats.orEmpty(), key = { it.chatId }) { chat ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .4f)).padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(chat.displayName, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1)
                        Text(
                            "${chat.messageCount} messages · ${Formatter.formatShortFileSize(context, chat.totalBytes)}",
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            "Images ${Formatter.formatShortFileSize(context, chat.imageBytes)} · " +
                                "Voice ${Formatter.formatShortFileSize(context, chat.voiceBytes)} · " +
                                "Files ${Formatter.formatShortFileSize(context, chat.fileBytes)}",
                            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    OutlinedButton(
                        onClick = { pendingClear = chat; pendingPreview = null },
                        enabled = !busy,
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
                    ) { Text("Clear", fontSize = 12.sp) }
                }
            }
        }
        Text(
            "Clearing a chat removes only downloaded copies that can be downloaded again. " +
                "Your messages are never deleted.",
            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 15.sp
        )
    }

    // ---- Per-chat safe-delete confirmation --------------------------------------
    val chatToClear = pendingClear
    if (chatToClear != null) {
        val preview = pendingPreview
        AlertDialog(
            onDismissRequest = { if (!busy) { pendingClear = null; pendingPreview = null } },
            icon = { Icon(Icons.Default.DeleteOutline, null) },
            title = { Text("Clear cached files?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Chat: ${chatToClear.displayName}", fontWeight = FontWeight.SemiBold)
                    when {
                        preview == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                            Text("Checking what can be safely removed…")
                        }
                        preview.deletedFiles == 0 -> Text(
                            "Nothing safe to remove. This chat's downloaded copies are the only " +
                                "copies left (their server copies are gone), so they will be kept."
                        )
                        else -> Text(
                            "This will delete ${preview.deletedFiles} downloaded " +
                                "cop${if (preview.deletedFiles == 1) "y" else "ies"} " +
                                "(${Formatter.formatShortFileSize(context, preview.freedBytes)}) for this chat. " +
                                "Your messages stay, and deleted photos, voice notes and files will " +
                                "download again when you open the chat.",
                            lineHeight = 20.sp
                        )
                    }
                    if (preview != null && preview.skippedFiles > 0) {
                        Text(
                            "${preview.skippedFiles} file${if (preview.skippedFiles == 1) "" else "s"} " +
                                "(${Formatter.formatShortFileSize(context, preview.skippedBytes)}) will be kept " +
                                "because they may be the only copy.",
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 16.sp
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        busy = true
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                runCatching { StorageManager.clearCache(context, chatToClear.chatId) }.getOrNull()
                            }
                            busy = false
                            pendingClear = null
                            pendingPreview = null
                            resultMessage = if (result == null) {
                                "Could not clear this chat's cache. Nothing was deleted."
                            } else {
                                "Freed ${Formatter.formatShortFileSize(context, result.freedBytes)} " +
                                    "(${result.deletedFiles} files removed" +
                                    if (result.skippedFiles > 0) ", ${result.skippedFiles} only-copy files kept" else "" +
                                    ")."
                            }
                            reload()
                        }
                    },
                    enabled = !busy && preview != null && preview.deletedFiles > 0,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE53935))
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { pendingClear = null; pendingPreview = null }, enabled = !busy) { Text("Cancel") }
            }
        )
    }

    // ---- Clear-all-cache confirmation -------------------------------------------
    if (pendingClearAll) {
        val preview = clearAllPreview
        AlertDialog(
            onDismissRequest = { if (!busy) { pendingClearAll = false; clearAllPreview = null } },
            icon = { Icon(Icons.Default.DeleteOutline, null) },
            title = { Text("Clear all cache?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    when {
                        preview == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                            Text("Checking what can be safely removed…")
                        }
                        preview.deletedFiles == 0 -> Text("Nothing safe to remove right now.")
                        else -> Text(
                            "This will delete ${preview.deletedFiles} temporary and re-downloadable " +
                                "files (${Formatter.formatShortFileSize(context, preview.freedBytes)}). " +
                                "Your messages, chats and photos are never deleted.",
                            lineHeight = 20.sp
                        )
                    }
                    if (preview != null && preview.skippedFiles > 0) {
                        Text(
                            "${preview.skippedFiles} file${if (preview.skippedFiles == 1) "" else "s"} " +
                                "(${Formatter.formatShortFileSize(context, preview.skippedBytes)}) will be kept " +
                                "because they may be the only copy.",
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 16.sp
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        busy = true
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                runCatching { StorageManager.clearAllCache(context) }.getOrNull()
                            }
                            busy = false
                            pendingClearAll = false
                            clearAllPreview = null
                            resultMessage = if (result == null) {
                                "Could not clear the cache. Nothing was deleted."
                            } else {
                                "Freed ${Formatter.formatShortFileSize(context, result.freedBytes)} " +
                                    "(${result.deletedFiles} files removed" +
                                    if (result.skippedFiles > 0) ", ${result.skippedFiles} only-copy files kept" else "" +
                                    ")."
                            }
                            reload()
                        }
                    },
                    enabled = !busy && preview != null && preview.deletedFiles > 0,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE53935))
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { pendingClearAll = false; clearAllPreview = null }, enabled = !busy) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun StorageTypeRow(icon: ImageVector, label: String, bytes: Long, context: android.content.Context) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .4f)).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Text(label, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Text(Formatter.formatShortFileSize(context, bytes), fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
    }
}
