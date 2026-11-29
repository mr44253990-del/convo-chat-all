package com.ebchat.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Storage manager (v7): measures what Convo Chat actually keeps on the phone
 * and frees only space that is safe to free.
 *
 * SOURCES (real data only, no estimates presented as measurements):
 * - Chat text: the Room database files (`firechat_offline_cache_db`, plus -wal/-shm).
 * - Per-chat message counts and message text: Room [CachedMessage] /
 *   [CachedGroupMessage] rows.
 * - Images: on-phone copies in `filesDir/chat_media` ([LocalImageStore]) that a
 *   cached message still points at, plus `filesDir/received_media/<chatId>` files.
 * - Voice / files: `filesDir/received_media/<chatId>` files, classified by
 *   their `<messageId>_<suffix>.<ext>` name (image / voice / other).
 * - Cache: `cacheDir` + `externalCacheDir` (Coil image cache, ExoPlayer reel
 *   cache, camera / notification / assistant temp files).
 *
 * WHAT CLEARING NEVER TOUCHES: the Room database, `sent_media` (the sender's
 * preserved copy of sent media) and `chat_media` (a photo whose server copy
 * was deleted after delivery may exist ONLY there). [clearCache] / [clearAllCache]
 * delete a downloaded copy only when the cached message still carries a remote
 * http(s) URL for that media, so it can be downloaded again; anything else is
 * reported as skipped and kept. The caller must confirm with the user first
 * (see [previewClearCache]/[previewClearAllCache] and StorageManagerUi) —
 * this object never shows UI itself.
 */
object StorageManager {

    /** Storage used by one conversation. */
    data class ChatStorage(
        val chatId: String,
        val displayName: String,
        val messageCount: Int,
        val imageBytes: Long,
        val voiceBytes: Long,
        val fileBytes: Long,
        val textBytes: Long,
        val totalBytes: Long
    )

    /** Totals across the whole app. */
    data class StorageBreakdown(
        val chatTextBytes: Long,
        val imageBytes: Long,
        val voiceBytes: Long,
        val fileBytes: Long,
        val cacheBytes: Long,
        val totalBytes: Long,
        val messageCount: Int,
        val chatCount: Int
    )

    data class StorageReport(
        val breakdown: StorageBreakdown,
        val chats: List<ChatStorage>
    )

    /** Outcome of a clear (or of a dry-run preview — same shape, nothing deleted). */
    data class ClearResult(
        val freedBytes: Long,
        val deletedFiles: Int,
        val skippedFiles: Int,
        val skippedBytes: Long
    )

    private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic")
    private val AUDIO_EXTENSIONS = setOf("m4a", "mp3", "ogg", "opus", "aac", "wav", "amr", "flac")

    private fun dirSize(file: File?): Long {
        if (file == null || !file.exists()) return 0L
        if (file.isFile) return file.length()
        return file.listFiles()?.sumOf { dirSize(it) } ?: 0L
    }

    private fun isImageFile(name: String): Boolean =
        IMAGE_EXTENSIONS.contains(name.substringAfterLast('.', "").lowercase())

    private fun isAudioFile(name: String): Boolean =
        AUDIO_EXTENSIONS.contains(name.substringAfterLast('.', "").lowercase())

    private enum class MediaKind { IMAGE, VOICE, FILE }

    private fun classifyReceivedFile(name: String): MediaKind = when {
        name.contains("_image.", ignoreCase = true) -> MediaKind.IMAGE
        name.contains("_voice.", ignoreCase = true) -> MediaKind.VOICE
        isImageFile(name) -> MediaKind.IMAGE
        isAudioFile(name) -> MediaKind.VOICE
        else -> MediaKind.FILE
    }

    private class ChatAcc(
        var messageCount: Int = 0,
        var textBytes: Long = 0L,
        var imageBytes: Long = 0L,
        var voiceBytes: Long = 0L,
        var fileBytes: Long = 0L
    ) {
        val seenImageUrls = HashSet<String>()
    }

    private fun displayNameFor(chatId: String, usersByUid: Map<String, CachedUser>, groupsById: Map<String, CachedGroup>): String {
        groupsById[chatId]?.let { return it.name.ifBlank { "Group" } }
        // 1:1 chats are "<uid>_<uid>" (sorted). Show the other person's name.
        chatId.split("_").firstOrNull { usersByUid.containsKey(it) }?.let { uid ->
            val user = usersByUid.getValue(uid)
            return user.name.ifBlank { user.username.ifBlank { "Chat" } }
        }
        return "Chat • ${chatId.take(10)}"
    }

    /**
     * Measures current storage. Safe to call from the main thread (does its
     * work on Dispatchers.IO); per-chat rows are sorted largest-first.
     */
    suspend fun computeStorage(context: Context): StorageReport = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val dao = AppDatabase.getDatabase(appContext).cacheDao()
        val messages = dao.getAllMessages().first()
        val groups = dao.getAllGroups().first()
        val usersByUid = dao.getAllUsers().first().associateBy { it.uid }
        val groupsById = groups.associateBy { it.id }

        val accs = LinkedHashMap<String, ChatAcc>()
        fun acc(chatId: String): ChatAcc = accs.getOrPut(chatId) { ChatAcc() }

        var totalMessages = 0
        var claimedChatMediaBytes = 0L
        for (msg in messages) {
            val a = acc(msg.chatId)
            a.messageCount++
            totalMessages++
            a.textBytes += msg.text.toByteArray(Charsets.UTF_8).size.toLong()
            // On-phone image copy for this message (deduped per chat by URL).
            msg.imageUrl?.takeIf { it.startsWith("http") }?.let { url ->
                if (a.seenImageUrls.add(url)) {
                    LocalImageStore.existing(appContext, url)?.let {
                        a.imageBytes += it.length()
                        claimedChatMediaBytes += it.length()
                    }
                }
            }
        }
        for (group in groups) {
            for (gm in dao.getGroupMessages(group.id).first()) {
                val a = acc(group.id)
                a.messageCount++
                totalMessages++
                a.textBytes += gm.text.toByteArray(Charsets.UTF_8).size.toLong()
                gm.imageUrl?.takeIf { it.startsWith("http") }?.let { url ->
                    if (a.seenImageUrls.add(url)) {
                        LocalImageStore.existing(appContext, url)?.let {
                            a.imageBytes += it.length()
                            claimedChatMediaBytes += it.length()
                        }
                    }
                }
            }
        }

        // Downloaded media per chat: filesDir/received_media/<chatId>/.
        val receivedRoot = File(appContext.filesDir, "received_media")
        var unattributedImageBytes = 0L
        var unattributedVoiceBytes = 0L
        var unattributedFileBytes = 0L
        receivedRoot.listFiles()?.filter { it.isDirectory }?.forEach { chatDir ->
            val a = accs[chatDir.name]
            chatDir.listFiles()?.filter { it.isFile }?.forEach { file ->
                when (classifyReceivedFile(file.name)) {
                    MediaKind.IMAGE -> if (a != null) a.imageBytes += file.length() else unattributedImageBytes += file.length()
                    MediaKind.VOICE -> if (a != null) a.voiceBytes += file.length() else unattributedVoiceBytes += file.length()
                    MediaKind.FILE -> if (a != null) a.fileBytes += file.length() else unattributedFileBytes += file.length()
                }
            }
        }

        // chat_media files no cached message points at any more (e.g. the chat
        // was cleared): still on disk, still counted in the totals, just not
        // in any per-chat row.
        val chatMediaTotal = dirSize(File(appContext.filesDir, "chat_media"))
        val orphanChatMediaBytes = (chatMediaTotal - claimedChatMediaBytes).coerceAtLeast(0L)

        val sentMediaBytes = dirSize(File(appContext.filesDir, "sent_media"))
        val cacheBytes = dirSize(appContext.cacheDir) + dirSize(appContext.externalCacheDir)

        val dbBase = appContext.getDatabasePath("firechat_offline_cache_db")
        val chatTextBytes = dbBase.let { it.length() } +
            File(dbBase.path + "-wal").let { if (it.exists()) it.length() else 0L } +
            File(dbBase.path + "-shm").let { if (it.exists()) it.length() else 0L }

        val imageTotal = accs.values.sumOf { it.imageBytes } + unattributedImageBytes + orphanChatMediaBytes
        val voiceTotal = accs.values.sumOf { it.voiceBytes } + unattributedVoiceBytes
        val fileTotal = accs.values.sumOf { it.fileBytes } + unattributedFileBytes + sentMediaBytes
        val total = chatTextBytes + imageTotal + voiceTotal + fileTotal + cacheBytes

        val chats = accs.entries
            .map { (chatId, a) ->
                val totalBytes = a.textBytes + a.imageBytes + a.voiceBytes + a.fileBytes
                ChatStorage(
                    chatId = chatId,
                    displayName = displayNameFor(chatId, usersByUid, groupsById),
                    messageCount = a.messageCount,
                    imageBytes = a.imageBytes,
                    voiceBytes = a.voiceBytes,
                    fileBytes = a.fileBytes,
                    textBytes = a.textBytes,
                    totalBytes = totalBytes
                )
            }
            .sortedByDescending { it.totalBytes }

        StorageReport(
            breakdown = StorageBreakdown(
                chatTextBytes = chatTextBytes,
                imageBytes = imageTotal,
                voiceBytes = voiceTotal,
                fileBytes = fileTotal,
                cacheBytes = cacheBytes,
                totalBytes = total,
                messageCount = totalMessages,
                chatCount = accs.size
            ),
            chats = chats
        )
    }

    /**
     * Dry run for [clearCache]: exactly what would be freed for this chat,
     * without deleting anything. Show this to the user before confirming.
     */
    suspend fun previewClearCache(context: Context, chatId: String): ClearResult =
        clearCacheInternal(context, chatId, delete = false)

    /**
     * Deletes only the re-downloadable cached copies of one chat:
     * `received_media/<chatId>` files whose cached message still carries a
     * remote http(s) URL for that media. Copies that may be the only copy
     * (no remote URL, or the message is gone from Room) are kept and reported
     * as skipped. Never deletes messages, the database, `chat_media` or
     * `sent_media`. The caller must confirm with the user first.
     */
    suspend fun clearCache(context: Context, chatId: String): ClearResult =
        clearCacheInternal(context, chatId, delete = true)

    private suspend fun clearCacheInternal(context: Context, chatId: String, delete: Boolean): ClearResult =
        withContext(Dispatchers.IO) {
            val appContext = context.applicationContext
            val dao = AppDatabase.getDatabase(appContext).cacheDao()
            val messagesById = dao.getMessagesForChat(chatId).first().associateBy { it.messageId }
            val groupMessagesById = runCatching {
                dao.getGroupMessages(chatId).first().associateBy { it.messageId }
            }.getOrDefault(emptyMap())

            var freed = 0L
            var deleted = 0
            var skipped = 0
            var skippedBytes = 0L
            val chatDir = File(appContext.filesDir, "received_media/$chatId")
            chatDir.listFiles()?.filter { it.isFile }?.forEach { file ->
                val messageId = file.name.substringBefore('_')
                val msg = messagesById[messageId]
                val groupMsg = groupMessagesById[messageId]
                // Re-downloadable only when the cached row still has the remote URL.
                val reDownloadable = when (classifyReceivedFile(file.name)) {
                    MediaKind.IMAGE -> (msg?.imageUrl ?: groupMsg?.imageUrl)?.startsWith("http") == true
                    MediaKind.VOICE -> listOfNotNull(msg?.remoteVoiceUrl, msg?.voiceUrl, groupMsg?.voiceUrl)
                        .any { it.startsWith("http") }
                    MediaKind.FILE -> listOfNotNull(msg?.remoteFileUrl, msg?.fileUrl)
                        .any { it.startsWith("http") }
                }
                if (reDownloadable) {
                    val size = file.length()
                    if (delete) {
                        if (file.delete()) {
                            freed += size
                            deleted++
                        }
                    } else {
                        freed += size
                        deleted++
                    }
                } else {
                    skipped++
                    skippedBytes += file.length()
                }
            }
            if (delete) runCatching { chatDir.takeIf { it.list()?.isEmpty() == true }?.delete() }
            ClearResult(freedBytes = freed, deletedFiles = deleted, skippedFiles = skipped, skippedBytes = skippedBytes)
        }

    /** Dry run for [clearAllCache]: what would be freed, without deleting anything. */
    suspend fun previewClearAllCache(context: Context): ClearResult =
        clearAllCacheInternal(context, delete = false)

    /**
     * Clears all regenerable cache: everything under `cacheDir` /
     * `externalCacheDir`, plus every chat's re-downloadable downloaded copies
     * (same rule as [clearCache]). Never deletes messages, the database,
     * `chat_media` or `sent_media`. The caller must confirm with the user first.
     */
    suspend fun clearAllCache(context: Context): ClearResult =
        clearAllCacheInternal(context, delete = true)

    private suspend fun clearAllCacheInternal(context: Context, delete: Boolean): ClearResult =
        withContext(Dispatchers.IO) {
            val appContext = context.applicationContext
            var freed = 0L
            var deleted = 0
            var skipped = 0
            var skippedBytes = 0L

            // 1. App temp cache (Coil, ExoPlayer, camera, notification, assistant).
            listOfNotNull(appContext.cacheDir, appContext.externalCacheDir).forEach { dir ->
                dir.listFiles()?.forEach { child ->
                    val size = dirSize(child)
                    if (delete) {
                        if (runCatching { child.deleteRecursively() }.getOrDefault(false)) {
                            freed += size
                            deleted++
                        }
                    } else {
                        freed += size
                        deleted++
                    }
                }
            }

            // 2. Per-chat re-downloadable downloaded copies, every chat.
            val dao = AppDatabase.getDatabase(appContext).cacheDao()
            val chatIds = dao.getConversationChatIds().first().toMutableSet()
            File(appContext.filesDir, "received_media").listFiles()
                ?.filter { it.isDirectory }?.forEach { chatIds += it.name }
            dao.getAllGroups().first().forEach { chatIds += it.id }
            for (chatId in chatIds) {
                val perChat = clearCacheInternal(appContext, chatId, delete)
                freed += perChat.freedBytes
                deleted += perChat.deletedFiles
                skipped += perChat.skippedFiles
                skippedBytes += perChat.skippedBytes
            }
            ClearResult(freedBytes = freed, deletedFiles = deleted, skippedFiles = skipped, skippedBytes = skippedBytes)
        }
}
