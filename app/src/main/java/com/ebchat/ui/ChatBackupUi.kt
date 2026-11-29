package com.ebchat.ui

import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.ebchat.security.TextBackupManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Chat backup control (v7): exactly ONE encrypted backup file, updated in place
 * every time the app goes to the background. Choosing a folder once makes that
 * single file survive an uninstall; after reinstalling, pick the same folder
 * again and press Restore.
 */
@Composable
fun ChatBackupDialog(viewModel: ChatViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tick by remember { mutableIntStateOf(0) }
    val status = remember(tick) { TextBackupManager.status(context) }
    val myUid = viewModel.currentUserState.collectAsState().value?.uid
    var health by remember { mutableStateOf<TextBackupManager.BackupHealth?>(null) }
    var busy by remember { mutableStateOf("") }
    var showRestoreConfirm by remember { mutableStateOf(false) }
    var cleaning by remember { mutableStateOf(false) }
    var cleanupMessage by remember { mutableStateOf<String?>(null) }

    // Backup health is read from the single file's header only — never a restore.
    LaunchedEffect(tick, myUid) {
        val uid = myUid ?: return@LaunchedEffect
        health = withContext(Dispatchers.IO) {
            runCatching { TextBackupManager.verifyBackup(context, uid) }.getOrNull()
        }
    }

    val folderLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            TextBackupManager.setFolder(context, uri)
            busy = "backup"
            viewModel.exportTextBackup { result ->
                busy = ""; tick++
                Toast.makeText(context, if (result.reason.isBlank()) "Folder connected and backup saved" else "Folder connected, but the backup failed: ${result.reason}", Toast.LENGTH_LONG).show()
            }
        }
        tick++
    }
    Dialog(onDismissRequest = { if (busy.isBlank()) onDismiss() }) {
        Surface(shape = RoundedCornerShape(30.dp), color = MaterialTheme.colorScheme.surface, tonalElevation = 8.dp) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(44.dp).clip(CircleShape).background(Brush.linearGradient(listOf(Color(0xFF6C5CE7), Color(0xFF14A3B8)))), contentAlignment = Alignment.Center) { Icon(Icons.Default.Backup, null, tint = Color.White) }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Chat backup", fontWeight = FontWeight.Black, fontSize = 18.sp)
                        Text("One encrypted file · chats only · automatic", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { if (busy.isBlank()) onDismiss() }) { Icon(Icons.Default.Close, "Close") }
                }

                // ---- Big status card -------------------------------------------------
                val lastAt = health?.lastBackupAt?.takeIf { it > 0 } ?: status.lastBackupAt
                val sizeBytes = health?.sizeBytes?.takeIf { it > 0 } ?: status.bytes
                val messageCount = health?.messageCount ?: status.messages
                val valid = health?.isValid
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
                        .background(
                            when (valid) {
                                true -> Color(0xFF19C37D).copy(alpha = .12f)
                                false -> Color(0xFFE53935).copy(alpha = .10f)
                                null -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .5f)
                            }
                        )
                        .border(
                            1.dp,
                            when (valid) {
                                true -> Color(0xFF19C37D).copy(alpha = .45f)
                                false -> Color(0xFFE53935).copy(alpha = .45f)
                                null -> MaterialTheme.colorScheme.outline.copy(alpha = .35f)
                            },
                            RoundedCornerShape(20.dp)
                        ).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            when (valid) {
                                true -> Icons.Default.VerifiedUser
                                false -> Icons.Default.Warning
                                null -> Icons.Default.Backup
                            },
                            null,
                            tint = when (valid) {
                                true -> Color(0xFF19C37D)
                                false -> Color(0xFFE53935)
                                null -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            when (valid) {
                                true -> "Backup is valid"
                                false -> "Backup is invalid"
                                null -> if (lastAt > 0) "Backup status" else "No backup yet"
                            },
                            fontWeight = FontWeight.Bold, fontSize = 15.sp
                        )
                    }
                    BackupStatusRow("Last backup", if (lastAt > 0) formatBackupTime(lastAt) else "Never")
                    BackupStatusRow("Size", if (sizeBytes > 0) Formatter.formatShortFileSize(context, sizeBytes) else "—")
                    BackupStatusRow("Messages", messageCount.toString())
                    if (valid == false && health?.reason?.isNotBlank() == true) {
                        Text(health!!.reason, fontSize = 12.sp, color = Color(0xFFE53935), lineHeight = 16.sp)
                    }
                    Text(
                        if (status.folderConnected) "Saved in: ${status.folderLabel}. The same single file is updated every time — no extra copies."
                        else "Android hides an app's own files after it is removed. Choose a folder once (for example Documents) and the single backup file will stay readable after a reinstall.",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 16.sp
                    )
                }

                // ---- One file only ---------------------------------------------------
                Text(
                    "One file only — old backups are cleaned up automatically",
                    fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                cleanupMessage?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 16.sp) }

                // ---- Actions ---------------------------------------------------------
                Button(
                    onClick = {
                        busy = "backup"
                        viewModel.exportTextBackup { result ->
                            busy = ""; tick++
                            Toast.makeText(context, if (result.reason.isBlank()) "Backup saved (${result.itemCount} messages)" else "Backup failed: ${result.reason}", Toast.LENGTH_LONG).show()
                        }
                    },
                    enabled = busy.isBlank(), modifier = Modifier.fillMaxWidth(), shape = CircleShape
                ) {
                    if (busy == "backup") CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                    else { Icon(Icons.Default.Backup, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Back up now") }
                }
                OutlinedButton(
                    onClick = { showRestoreConfirm = true },
                    enabled = busy.isBlank(), modifier = Modifier.fillMaxWidth(), shape = CircleShape
                ) { Icon(Icons.Default.Restore, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Restore") }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { runCatching { folderLauncher.launch(null) } },
                        enabled = busy.isBlank(), modifier = Modifier.weight(1f), shape = CircleShape
                    ) { Text(if (status.folderConnected) "Change backup folder" else "Choose backup folder", fontSize = 12.sp) }
                    OutlinedButton(
                        onClick = {
                            val uid = myUid
                            if (uid == null) {
                                Toast.makeText(context, "Sign in first to clean up backups", Toast.LENGTH_SHORT).show()
                                return@OutlinedButton
                            }
                            cleaning = true
                            cleanupMessage = null
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    runCatching { TextBackupManager.cleanupLegacyBackups(context, uid) }.getOrNull()
                                }
                                cleaning = false
                                tick++
                                cleanupMessage = if (result == null) {
                                    "Cleanup failed. Your chats were not touched."
                                } else if (result.removed == 0 && !result.migrated) {
                                    "No old backup files found — there is nothing to clean up."
                                } else {
                                    buildString {
                                        append("Removed ${result.removed} old backup file${if (result.removed == 1) "" else "s"}.")
                                        if (result.migrated) append(" The newest old backup was moved into the single backup file first.")
                                        append(" Your chats were not touched.")
                                    }
                                }
                            }
                        },
                        enabled = busy.isBlank() && !cleaning, modifier = Modifier.weight(1f), shape = CircleShape
                    ) {
                        if (cleaning) CircularProgressIndicator(Modifier.size(15.dp), strokeWidth = 2.dp)
                        else Text("Clean up old backup files", fontSize = 12.sp)
                    }
                }
                if (status.folderConnected) TextButton(onClick = { TextBackupManager.clearFolder(context); tick++ }, enabled = busy.isBlank()) { Text("Disconnect folder", color = MaterialTheme.colorScheme.error) }
                Text("Photos, videos and voice files are not part of this backup. The file is encrypted for your account.", fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 14.sp)
            }
        }
    }

    // ---- Restore confirmation: restoring replaces the current chats. ---------------
    if (showRestoreConfirm) {
        AlertDialog(
            onDismissRequest = { if (busy.isBlank()) showRestoreConfirm = false },
            icon = { Icon(Icons.Default.Warning, null, tint = Color(0xFFFF9D2E)) },
            title = { Text("Restore backup?") },
            text = {
                Text(
                    "Restore will replace current chats with the chats from the backup. " +
                        "Messages on this phone that are not in the backup will be lost. " +
                        "Back up now first if you want to keep them.",
                    lineHeight = 20.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showRestoreConfirm = false
                        busy = "restore"
                        viewModel.restoreTextBackupNow { restored, count, reason ->
                            busy = ""; tick++
                            Toast.makeText(context, if (restored) "Restored $count items" else "Nothing restored: $reason", Toast.LENGTH_LONG).show()
                        }
                    },
                    enabled = busy.isBlank()
                ) { Text("Restore") }
            },
            dismissButton = {
                TextButton(onClick = { showRestoreConfirm = false }, enabled = busy.isBlank()) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun BackupStatusRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontWeight = FontWeight.Bold, fontSize = 13.sp)
    }
}

private fun formatBackupTime(timestamp: Long): String =
    SimpleDateFormat("d MMM yyyy, h:mm a", Locale.getDefault()).format(Date(timestamp))
