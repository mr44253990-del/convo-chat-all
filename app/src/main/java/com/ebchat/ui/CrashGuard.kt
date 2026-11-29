package com.ebchat.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Records the stack trace of an app crash so it can be shown (and copied/shared) on the next
 * launch. Installed from [com.ebchat.ConvoApp.onCreate] — the FIRST line there — so even an
 * Application-level crash (e.g. Firebase not configured, F1) is recorded; installing it in
 * MainActivity was too late for those. If a crash came from an optional feature that runs at
 * start-up (the guided tour), that feature is switched off so the app cannot get stuck in a
 * crash loop.
 *
 * Reports rotate: `crashes/crash-<timestamp>.txt`, at most [MAX_FILES] kept. Dismissing the
 * dialog never deletes a report — only the explicit "Clear" button does. Secrets (tokens,
 * passwords, UIDs, Bearer values) are masked before anything is written to disk.
 */
object CrashGuard {
    private const val LEGACY_FILE = "last_crash.txt"
    private const val DIR = "crashes"
    private const val MAX_FILES = 3
    private const val MAX_TRACE_CHARS = 32_000
    private const val LOGCAT_LINES = 200
    private const val STARTUP_WINDOW_MS = 3_000L

    @Volatile private var installed = false
    @Volatile private var installElapsedMs = 0L

    fun install(context: Context) {
        if (installed) return
        installed = true
        installElapsedMs = SystemClock.elapsedRealtime()
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { writeReport(app, thread, error) }
            previous?.uncaughtException(thread, error)
        }
    }

    private fun writeReport(app: Context, thread: Thread, error: Throwable) {
        val sw = StringWriter(); error.printStackTrace(PrintWriter(sw))
        val trace = sw.toString()
        val info = runCatching { app.packageManager.getPackageInfo(app.packageName, 0) }.getOrNull()
        val startup = SystemClock.elapsedRealtime() - installElapsedMs < STARTUP_WINDOW_MS
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US).format(Date())
        val header = buildString {
            append("Convo ${info?.versionName ?: "?"} (${info?.versionCode ?: "?"})")
            append(" • Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})")
            append(" • ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}\n")
            append("Thread: ${thread.name} • startup=$startup\n\n")
        }
        val body = header + trace.take(MAX_TRACE_CHARS) +
            "\n\n--- logcat, last $LOGCAT_LINES lines ---\n" + readLogcatRing()
        val dir = File(app.filesDir, DIR).apply { mkdirs() }
        File(dir, "crash-$stamp.txt").writeText(maskSecrets(body))
        // Rotation: keep only the newest MAX_FILES reports.
        dir.listFiles()
            ?.sortedByDescending { it.lastModified() }
            ?.drop(MAX_FILES)
            ?.forEach { runCatching { it.delete() } }
        if (trace.contains("CoachMark") || trace.contains("CoachTour")) CoachTour.markDone(app)
    }

    /** Best-effort: the app's own recent log lines (no READ_LOGS permission needed for these). */
    private fun readLogcatRing(): String = runCatching {
        val process = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-t", LOGCAT_LINES.toString()))
        if (!process.waitFor(2, TimeUnit.SECONDS)) {
            runCatching { process.destroy() }
            return "(logcat timed out)"
        }
        process.inputStream.bufferedReader().readText().take(20_000).ifBlank { "(logcat empty)" }
    }.getOrElse { "(logcat unavailable: ${it.javaClass.simpleName})" }

    /** Mask credential-looking values so a shared crash report never leaks one. */
    internal fun maskSecrets(text: String): String {
        var out = text
        // Long dotted tokens (JWT-style: three long base64url segments). Segment length >= 10
        // so ordinary dotted names (android.os.Build) are left alone.
        out = out.replace(Regex("[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}"), "***.***.***")
        out = out.replace(Regex("(?i)(Bearer\\s+)[A-Za-z0-9._~+\\-/=]+"), "$1***")
        // key = value / key: value / key "value" for secret-looking keys.
        out = out.replace(
            Regex("(?i)(token|password|passwd|pwd|secret|api[_-]?key|auth[_-]?token|session|uid)([\"'\\s:=]+)[^\\s\",;}\\)]{3,}"),
            "$1$2***"
        )
        return out
    }

    /** Newest pending report, if any (rotated files first, then the pre-rotation legacy file). */
    fun pending(context: Context): String? = runCatching {
        val dir = File(context.filesDir, DIR)
        val newest = dir.listFiles()?.maxByOrNull { it.lastModified() }
            ?.takeIf { it.exists() }?.readText()?.takeIf { it.isNotBlank() }
        newest ?: File(context.filesDir, LEGACY_FILE).takeIf { it.exists() }
            ?.readText()?.takeIf { it.isNotBlank() }
    }.getOrNull()

    /** Deletes every stored crash report. Only called from the dialog's explicit Clear button. */
    fun clear(context: Context) {
        runCatching {
            File(context.filesDir, DIR).listFiles()?.forEach { it.delete() }
            File(context.filesDir, LEGACY_FILE).delete()
        }
    }
}

/** Shown once after a crash: lets the user copy or share the technical details.
 * Dismissing only hides the dialog — the report stays until "Clear" is tapped. */
@Composable
fun CrashReportDialog() {
    val context = LocalContext.current
    var report by remember { mutableStateOf(CrashGuard.pending(context)) }
    val text = report ?: return
    val hide = { report = null }
    AlertDialog(
        onDismissRequest = hide,
        title = { Text("The app closed unexpectedly last time") },
        text = {
            androidx.compose.foundation.layout.Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                Text("Sorry about that. You can copy or share these technical details with the developer so it can be fixed.", fontSize = 13.sp)
                Text(text.take(3000), fontSize = 10.sp, lineHeight = 13.sp, modifier = Modifier.heightIn(min = 40.dp))
            }
        },
        confirmButton = {
            TextButton(onClick = {
                runCatching {
                    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"; putExtra(Intent.EXTRA_SUBJECT, "Convo crash report"); putExtra(Intent.EXTRA_TEXT, text)
                    }, "Share crash report").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                hide()
            }) { Text("Share") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = {
                    runCatching {
                        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Convo crash", text))
                        android.widget.Toast.makeText(context, "Copied", android.widget.Toast.LENGTH_SHORT).show()
                    }
                    hide()
                }) { Text("Copy") }
                TextButton(onClick = { CrashGuard.clear(context); hide() }) { Text("Clear") }
            }
        }
    )
}
