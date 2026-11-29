package com.ebchat.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.SystemClock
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

/**
 * Records the stack trace of an app crash so it can be shown (and copied/shared) on the next
 * launch. If a crash came from an optional feature that runs at start-up (the guided tour),
 * that feature is switched off so the app cannot get stuck in a crash loop.
 *
 * Phase F (§9, plan §1.2): reports are now rotated (`crashes/crash-<timestamp>.txt`,
 * newest 3 kept) instead of a single file, carry the app version, a `startup=true`
 * flag when the crash happened within 3 s of installing the handler, the full
 * trace (up to 32,000 chars) and the last 200 logcat lines before the crash —
 * the evidence needed to reproduce the reported "Screenshot on = crash".
 * `last_crash.txt` is still written as well, so the existing report dialog
 * keeps working unchanged. Tokens/passwords are masked before writing.
 */
object CrashGuard {
    private const val FILE = "last_crash.txt"
    private const val DIR = "crashes"
    private const val MAX_FILES = 3
    private const val MAX_TRACE_CHARS = 32_000
    private const val STARTUP_WINDOW_MS = 3_000L
    @Volatile private var installed = false
    @Volatile private var installedAtElapsedMs: Long = 0L

    fun install(context: Context) {
        if (installed) return
        installed = true
        installedAtElapsedMs = SystemClock.elapsedRealtime()
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val sw = StringWriter(); error.printStackTrace(PrintWriter(sw))
                val trace = maskSecrets(sw.toString())
                val info = runCatching { app.packageManager.getPackageInfo(app.packageName, 0) }.getOrNull()
                val startup = (SystemClock.elapsedRealtime() - installedAtElapsedMs) < STARTUP_WINDOW_MS
                val logcat = readLogcatTail()
                val versionCode = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) info?.longVersionCode else @Suppress("DEPRECATION") info?.versionCode?.toLong()
                val report = buildString {
                    appendLine("Convo ${info?.versionName ?: "?"} (${versionCode ?: "?"}) • Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT}) • ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}")
                    appendLine("startup=$startup • Thread: ${thread.name}")
                    appendLine()
                    appendLine(trace.take(MAX_TRACE_CHARS))
                    if (logcat.isNotBlank()) {
                        appendLine()
                        appendLine("--- logcat (last 200 lines, warnings and above) ---")
                        appendLine(logcat)
                    }
                }
                File(app.filesDir, FILE).writeText(report)
                val dir = File(app.filesDir, DIR).apply { mkdirs() }
                File(dir, "crash-${System.currentTimeMillis()}.txt").writeText(report)
                dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(MAX_FILES)?.forEach { runCatching { it.delete() } }
                if (trace.contains("CoachMark") || trace.contains("CoachTour")) CoachTour.markDone(app)
            }
            previous?.uncaughtException(thread, error)
        }
    }

    /** Last 200 logcat lines (warnings and above); "" when logcat is unavailable. */
    private fun readLogcatTail(): String = runCatching {
        val process = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-t", "200", "*:W"))
        val text = process.inputStream.bufferedReader().use { it.readText() }
        runCatching { process.waitFor() }
        maskSecrets(text).take(8_000)
    }.getOrDefault("")

    /** Masks token/password/secret values so crash logs can be shared safely. */
    internal fun maskSecrets(text: String): String =
        text.replace(Regex("(?i)(api[_-]?key|token|password|secret|authorization)\\s*[:=]\\s*\\S+"), "$1=***")

    fun pending(context: Context): String? = runCatching {
        File(context.filesDir, FILE).takeIf { it.exists() }?.readText()?.takeIf { it.isNotBlank() }
    }.getOrNull()

    /** Newest rotated crash reports (at most [MAX_FILES]), newest first. */
    fun rotatedReports(context: Context): List<File> = runCatching {
        File(context.filesDir, DIR).listFiles()?.sortedByDescending { it.lastModified() }.orEmpty()
    }.getOrDefault(emptyList())

    fun clear(context: Context) {
        runCatching { File(context.filesDir, FILE).delete() }
        runCatching { File(context.filesDir, DIR).listFiles()?.forEach { it.delete() } }
    }
}

/** Shown once after a crash: lets the user copy or share the technical details. */
@Composable
fun CrashReportDialog() {
    val context = LocalContext.current
    var report by remember { mutableStateOf(CrashGuard.pending(context)) }
    val text = report ?: return
    val dismiss = { CrashGuard.clear(context); report = null }
    AlertDialog(
        onDismissRequest = dismiss,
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
                dismiss()
            }) { Text("Share") }
        },
        dismissButton = {
            TextButton(onClick = {
                (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Convo crash", text))
                android.widget.Toast.makeText(context, "Copied", android.widget.Toast.LENGTH_SHORT).show()
                dismiss()
            }) { Text("Copy") }
        }
    )
}
