package com.ebchat.ui

import android.content.Context
import com.ebchat.data.Post
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * Phase F (§8.4) — offline reels save (Premium).
 *
 * A Premium member can download a reel's MP4 into the app's private files
 * (`filesDir/offline_reels/<postId>.mp4`) and play it without a connection.
 * The file is the provider's own video URL, downloaded on demand — no
 * re-upload, no shared link, and the provider attribution stays on the reel
 * itself. Free users get a lock + the Premium page, never a fake download.
 *
 * Limits (honest, client-side): at most 10 saved reels; when full, the
 * oldest saved reel is removed to make room. Files live in private storage,
 * so uninstalling the app removes them.
 */
object OfflineReels {
    const val MAX_SAVED = 10
    private const val DIR = "offline_reels"

    data class SavedReel(
        val postId: String,
        val file: File,
        val title: String,
        val senderName: String,
        val savedAt: Long
    )

    private fun dir(context: Context): File = File(context.filesDir, DIR).apply { mkdirs() }

    private fun fileFor(context: Context, postId: String): File =
        File(dir(context), postId.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".mp4")

    fun isSaved(context: Context, postId: String): Boolean = fileFor(context, postId).exists()

    fun list(context: Context): List<SavedReel> = runCatching {
        dir(context).listFiles()
            ?.filter { it.isFile && it.name.endsWith(".mp4") }
            ?.sortedByDescending { it.lastModified() }
            ?.map {
                SavedReel(
                    postId = it.nameWithoutExtension,
                    file = it,
                    title = "",
                    senderName = "",
                    savedAt = it.lastModified()
                )
            }.orEmpty()
    }.getOrDefault(emptyList())

    /** Downloads [post]'s video. Calls [onDone] on the main thread with a message. */
    fun save(context: Context, scope: CoroutineScope, post: Post, onDone: (Boolean, String) -> Unit) {
        val url = post.videoUrl
        if (url.isBlank()) { onDone(false, "This reel has no video to save"); return }
        if (isSaved(context, post.id)) { onDone(false, "Already saved for offline"); return }
        scope.launch(Dispatchers.IO) {
            val result = runCatching {
                // Make room first: oldest saved reel goes when the shelf is full.
                val saved = list(context)
                if (saved.size >= MAX_SAVED) saved.lastOrNull()?.file?.delete()
                val target = fileFor(context, post.id)
                val client = OkHttpClient.Builder()
                    .connectTimeout(20, TimeUnit.SECONDS)
                    .readTimeout(120, TimeUnit.SECONDS)
                    .build()
                val response = client.newCall(Request.Builder().url(url).get().build()).execute()
                response.use { r ->
                    check(r.isSuccessful) { "Download failed (${r.code})" }
                    val body = r.body ?: error("Empty download")
                    target.outputStream().use { out -> body.byteStream().copyTo(out) }
                }
                check(target.length() > 0) { "Downloaded file is empty" }
                target
            }
            withContext(Dispatchers.Main) {
                result.onSuccess { onDone(true, "Saved for offline") }
                    .onFailure { onDone(false, "Could not save: ${it.message ?: "download failed"}") }
            }
        }
    }

    fun delete(context: Context, postId: String): Boolean =
        runCatching { fileFor(context, postId).delete() }.getOrDefault(false)
}
