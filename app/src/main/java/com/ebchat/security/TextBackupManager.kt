package com.ebchat.security

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.Base64
import com.ebchat.data.AppDatabase
import com.ebchat.data.CachedGroup
import com.ebchat.data.CachedGroupMessage
import com.ebchat.data.CachedMessage
import com.ebchat.data.CachedPost
import com.ebchat.data.CachedStory
import com.ebchat.data.CachedUser
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Encrypted, text-only offline backup (v7).
 *
 * SINGLE-FILE RULE: exactly one backup file ever exists, named [BACKUP_FILE_NAME].
 * It lives in ONE place — the user-chosen SAF folder when one is set, otherwise the
 * app-specific backup directory ([backupDir]). Every backup atomically overwrites
 * that same file (write to a temp file in the same directory + rename); restore
 * reads that same file. No timestamped, suffixed or per-account copies are ever
 * created. Files left behind by v6 (`convo-text-backup-<uid>*.cbackup`, including
 * `…(1)`/`…(2)` copies, the app-private copy and Documents/MediaStore copies)
 * are legacy files: [cleanupLegacyBackups] migrates the newest valid one into the
 * single file and deletes the rest. Media payloads are not included in the backup.
 *
 * FORMAT: unchanged from v6 and backward compatible on read. The file is a JSON
 * envelope (`magic` / `salt` / `iv` / `ciphertext`, AES-GCM, PBKDF2 key from the
 * account uid) around the same inner JSON (`magic = CONVO_TEXT_BACKUP_V1`).
 * v6 backups decrypt and restore exactly as before; v7 only writes the new
 * single file name/location.
 */
object TextBackupManager {
    private const val MAGIC = "CONVO_TEXT_BACKUP_V1"

    /** The one and only backup file name. Never timestamp it, never suffix it. */
    const val BACKUP_FILE_NAME = "convo-chat-backup-v7.json"

    /** Temp file used for the atomic write; same directory as the backup file. */
    private const val TEMP_FILE_NAME = "convo-chat-backup-v7.json.tmp"

    /** App-specific backup directory name (under getExternalFilesDir(), else filesDir). */
    private const val BACKUP_DIR_NAME = "backups"

    // Legacy (v6) file naming, kept only to find and clean up old backups.
    private const val FILE_PREFIX = "convo-text-backup-"
    private const val FILE_SUFFIX = ".cbackup"

    private const val ITERATIONS = 120_000
    private const val KEY_BITS = 256
    private const val GCM_TAG_BITS = 128
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12

    data class Result(val restored: Boolean, val itemCount: Int = 0, val reason: String = "")

    /**
     * Health of the single backup file, from parsing its header only.
     * [verifyBackup] fills this in without touching the local chat database.
     */
    data class BackupHealth(
        val lastBackupAt: Long,
        val sizeBytes: Long,
        val messageCount: Int,
        val isValid: Boolean,
        val reason: String = ""
    )

    /** One entry describing the single backup file. [listBackupFiles] returns at most one. */
    data class BackupFileInfo(
        val name: String,
        val location: String,
        val sizeBytes: Long,
        val lastModified: Long
    )

    /** Outcome of [cleanupLegacyBackups]. */
    data class LegacyCleanupResult(
        val removed: Int,
        val migrated: Boolean,
        val migratedBytes: Long = 0L
    )

    // ---- Single-file location -----------------------------------------------------------

    /** App-specific backup directory. Created on demand; never holds more than one backup. */
    fun backupDir(context: Context): File =
        File(context.getExternalFilesDir(null) ?: context.filesDir, BACKUP_DIR_NAME).apply { mkdirs() }

    /** The single backup file in the app-specific backup directory. */
    fun backupFile(context: Context): File = File(backupDir(context), BACKUP_FILE_NAME)

    /** Where the single backup file lives, for the Settings screen. */
    fun publicLocation(context: Context, uid: String): String {
        @Suppress("UNUSED_PARAMETER")
        uid
        val tree = folderUri(context)
        return if (tree != null) {
            val label = runCatching { DocumentsContract.getTreeDocumentId(tree).substringAfter(':').ifBlank { "Selected folder" } }.getOrDefault("Selected folder")
            "$label/$BACKUP_FILE_NAME"
        } else {
            "App storage/Backups/$BACKUP_FILE_NAME"
        }
    }

    /**
     * The single backup file, wherever it currently lives (SAF folder when set,
     * otherwise the app-specific backup directory). At most one entry — this is
     * the invariant the whole v7 backup feature rests on. Legacy v6 files are
     * NOT listed here; see [cleanupLegacyBackups].
     */
    fun listBackupFiles(context: Context, uid: String): List<BackupFileInfo> {
        @Suppress("UNUSED_PARAMETER")
        uid
        folderUri(context)?.let { tree ->
            // SAF folder set: the single file lives there; a local file from
            // before the folder was chosen is legacy, not the backup file.
            return treeSingleInfo(context, tree)?.let { listOf(it) } ?: emptyList()
        }
        val file = File(backupDir(context), BACKUP_FILE_NAME)
        if (file.exists() && file.length() > 0) {
            return listOf(
                BackupFileInfo(
                    name = BACKUP_FILE_NAME,
                    location = "App storage/Backups/$BACKUP_FILE_NAME",
                    sizeBytes = file.length(),
                    lastModified = file.lastModified()
                )
            )
        }
        return emptyList()
    }

    /**
     * Parses the single backup file's header (envelope + inner magic/uid/counts)
     * WITHOUT restoring anything into the database. Returns [BackupHealth] with
     * isValid = false (and a reason) when there is no file or it cannot be read.
     */
    fun verifyBackup(context: Context, uid: String): BackupHealth {
        val prefsLastAt = prefs(context).getLong("last_backup_at", 0L)
        val prefsMessages = prefs(context).getInt("last_backup_messages", 0)
        val bytes = readSingleFileBytes(context) ?: return BackupHealth(
            lastBackupAt = prefsLastAt,
            sizeBytes = 0L,
            messageCount = prefsMessages,
            isValid = false,
            reason = "No backup file yet"
        )
        return runCatching {
            val root = JSONObject(String(decrypt(bytes, uid), StandardCharsets.UTF_8))
            require(root.optString("magic") == MAGIC) { "invalid backup" }
            require(root.optString("uid") == uid) { "backup does not belong to this account" }
            val messages = (root.optJSONArray("messages")?.length() ?: 0) +
                (root.optJSONArray("groupMessages")?.length() ?: 0)
            BackupHealth(
                lastBackupAt = root.optLong("updatedAt").takeIf { it > 0 }
                    ?: root.optLong("createdAt").takeIf { it > 0 } ?: prefsLastAt,
                sizeBytes = bytes.size.toLong(),
                messageCount = messages,
                isValid = true
            )
        }.getOrElse {
            BackupHealth(
                lastBackupAt = prefsLastAt,
                sizeBytes = bytes.size.toLong(),
                messageCount = prefsMessages,
                isValid = false,
                reason = it.message ?: "backup is not readable"
            )
        }
    }

    /**
     * Deletes v6/legacy backup files (timestamped or duplicate `convo-text-backup-*`
     * copies in the SAF folder, Documents/MediaStore, the app-private directory and
     * stray files in the app-specific backup directory).
     *
     * - When the single v7 file already exists and is valid, legacy files are
     *   simply deleted (their content is already in the single file).
     * - When it does not, the NEWEST valid legacy file is migrated into the
     *   single file first, then every legacy file is deleted.
     * - When no legacy file is valid, all but the newest legacy file are deleted
     *   so the newest is kept for manual recovery.
     *
     * Never deletes the single file itself, and never deletes anything before a
     * migration write has succeeded.
     */
    fun cleanupLegacyBackups(context: Context, uid: String): LegacyCleanupResult {
        val candidates = collectLegacyCandidates(context, uid)
        if (candidates.isEmpty()) {
            // Still drop a stale atomic-write temp file left by an interrupted backup.
            val tmp = File(backupDir(context), TEMP_FILE_NAME)
            val staleTmp = tmp.exists() && System.currentTimeMillis() - tmp.lastModified() > 3_600_000L
            if (staleTmp && tmp.delete()) return LegacyCleanupResult(removed = 1, migrated = false)
            return LegacyCleanupResult(removed = 0, migrated = false)
        }
        val singleValid = runCatching {
            readSingleFileBytes(context)?.let { bytes ->
                val root = JSONObject(String(decrypt(bytes, uid), StandardCharsets.UTF_8))
                root.optString("magic") == MAGIC && root.optString("uid") == uid
            } ?: false
        }.getOrDefault(false)

        var migrated = false
        var migratedBytes = 0L
        if (!singleValid) {
            // Newest first; migrate the first one that decrypts and belongs to this account.
            val newestValid = candidates.sortedByDescending { it.lastModified }
                .firstNotNullOfOrNull { candidate ->
                    candidate.read()?.takeIf { bytes -> isValidBackupBytes(bytes, uid) }
                }
            if (newestValid != null) {
                if (writeSingleFile(context, uid, newestValid)) {
                    migrated = true
                    migratedBytes = newestValid.size.toLong()
                } else {
                    // Migration failed: keep the newest legacy file, delete only the rest.
                    val newest = candidates.maxByOrNull { it.lastModified }
                    var removed = 0
                    candidates.filter { it !== newest }.forEach { if (it.delete()) removed++ }
                    return LegacyCleanupResult(removed = removed, migrated = false)
                }
            } else {
                // Nothing readable: keep the newest legacy file, delete only the rest.
                val newest = candidates.maxByOrNull { it.lastModified }
                var removed = 0
                candidates.filter { it !== newest }.forEach { if (it.delete()) removed++ }
                return LegacyCleanupResult(removed = removed, migrated = false)
            }
        }
        var removed = 0
        candidates.forEach { if (it.delete()) removed++ }
        val tmp = File(backupDir(context), TEMP_FILE_NAME)
        if (tmp.exists() && System.currentTimeMillis() - tmp.lastModified() > 3_600_000L && tmp.delete()) removed++
        return LegacyCleanupResult(removed = removed, migrated = migrated, migratedBytes = migratedBytes)
    }

    /** Best-effort deletion of every legacy copy after a successful single-file write. */
    private fun deleteLegacyCopies(context: Context, uid: String) {
        collectLegacyCandidates(context, uid).forEach { runCatching { it.delete() } }
    }

    /** One legacy backup file, wherever v6 left it, with how to read/delete it. */
    private class LegacyCandidate(
        val lastModified: Long,
        val read: () -> ByteArray?,
        val delete: () -> Boolean
    )

    private fun collectLegacyCandidates(context: Context, uid: String): List<LegacyCandidate> {
        val out = mutableListOf<LegacyCandidate>()
        // 1. App-private copy from older versions.
        legacyPrivateFile(context, uid).takeIf { it.exists() && it.length() > 0 }?.let { file ->
            out += LegacyCandidate(
                lastModified = file.lastModified(),
                read = { runCatching { file.readBytes() }.getOrNull() },
                delete = {
                    val deleted = runCatching { file.delete() }.getOrDefault(false)
                    runCatching { file.parentFile?.takeIf { it.list()?.isEmpty() == true }?.delete() }
                    deleted
                }
            )
        }
        // 2. SAF folder: v6-named files (the v7-named file there IS the single file).
        folderUri(context)?.let { tree ->
            treeLegacyFiles(context, tree, uid).forEach { (uri, _, modified) ->
                out += LegacyCandidate(
                    lastModified = modified,
                    read = { runCatching { context.contentResolver.openInputStream(uri)?.use(InputStream::readBytes) }.getOrNull()?.takeIf { it.isNotEmpty() } },
                    delete = { runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }.getOrDefault(false) }
                )
            }
        }
        // 3. Documents / MediaStore copies (Android 10+).
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            queryPublic(context, uid).forEach { (uri, _, modified) ->
                out += LegacyCandidate(
                    lastModified = modified,
                    read = { runCatching { context.contentResolver.openInputStream(uri)?.use(InputStream::readBytes) }.getOrNull()?.takeIf { it.isNotEmpty() } },
                    delete = { runCatching { context.contentResolver.delete(uri, null, null) > 0 }.getOrDefault(false) }
                )
            }
        } else {
            // 3b. Pre-Android 10 public Documents directory.
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), PUBLIC_DIR)
            dir.listFiles { file -> file.name.startsWith("$FILE_PREFIX$uid") && file.name.endsWith(FILE_SUFFIX) }
                ?.forEach { file ->
                    out += LegacyCandidate(
                        lastModified = file.lastModified(),
                        read = { runCatching { file.readBytes() }.getOrNull()?.takeIf { it.isNotEmpty() } },
                        delete = { runCatching { file.delete() }.getOrDefault(false) }
                    )
                }
        }
        // 4. Stray files in the app-specific backup directory (old names, timestamped
        // variants). The single file itself and its temp file are never candidates —
        // unless a SAF folder is set, in which case the local single file is a
        // leftover from before the folder was chosen and is legacy too.
        if (folderUri(context) != null) {
            File(backupDir(context), BACKUP_FILE_NAME).takeIf { it.exists() && it.length() > 0 }?.let { file ->
                out += LegacyCandidate(
                    lastModified = file.lastModified(),
                    read = { runCatching { file.readBytes() }.getOrNull()?.takeIf { it.isNotEmpty() } },
                    delete = { runCatching { file.delete() }.getOrDefault(false) }
                )
            }
        }
        backupDir(context).listFiles()
            ?.filter { it.isFile && it.name != BACKUP_FILE_NAME && it.name != TEMP_FILE_NAME }
            ?.forEach { file ->
                out += LegacyCandidate(
                    lastModified = file.lastModified(),
                    read = { runCatching { file.readBytes() }.getOrNull()?.takeIf { it.isNotEmpty() } },
                    delete = { runCatching { file.delete() }.getOrDefault(false) }
                )
            }
        return out
    }

    private fun isValidBackupBytes(bytes: ByteArray, uid: String): Boolean = runCatching {
        val root = JSONObject(String(decrypt(bytes, uid), StandardCharsets.UTF_8))
        root.optString("magic") == MAGIC && root.optString("uid") == uid
    }.getOrDefault(false)

    /**
     * Updates the ONE backup file of this account in place. The current local cache is merged
     * with what the file already holds (by message / user / group / post id), so a fresh
     * install that has not restored yet can never shrink the backup, and no extra files are made.
     */
    suspend fun export(context: Context, uid: String): Result = runCatching {
        val dao = AppDatabase.getDatabase(context).cacheDao()
        val previous = readLatest(context, uid)?.let { bytes ->
            runCatching { JSONObject(String(decrypt(bytes, uid), StandardCharsets.UTF_8)) }.getOrNull()
        }?.takeIf { it.optString("magic") == MAGIC && it.optString("uid") == uid }
        fun merged(key: String, idField: String, fresh: List<JSONObject>): JSONArray {
            val byId = LinkedHashMap<String, JSONObject>()
            previous?.optJSONArray(key)?.let { old -> for (i in 0 until old.length()) old.optJSONObject(i)?.let { o -> byId[o.optString(idField)] = o } }
            fresh.forEach { o -> byId[o.optString(idField)] = o }
            byId.remove("")
            return JSONArray(byId.values.toList())
        }
        val root = JSONObject().apply {
            put("magic", MAGIC)
            put("uid", uid)
            put("createdAt", previous?.optLong("createdAt")?.takeIf { it > 0 } ?: System.currentTimeMillis())
            put("updatedAt", System.currentTimeMillis())
            put("users", merged("users", "uid", dao.getAllUsers().first().map(::userJson)))
            put("messages", merged("messages", "messageId", buildMessages(dao)))
            put("groups", merged("groups", "id", dao.getAllGroups().first().map(::groupJson)))
            put("groupMessages", merged("groupMessages", "messageId", buildGroupMessages(dao)))
            // Chats only (v5.2): stories and posts are no longer written to the backup. They are
            // re-downloaded from the server anyway, and leaving them out keeps the single file small.
        }
        val bytes = encrypt(root.toString().toByteArray(StandardCharsets.UTF_8), uid)
        // The single file is the only source of truth. Never silently report success
        // if storage failed; legacy duplicates are removed only after it succeeds.
        if (!writeSingleFile(context, uid, bytes)) error("Could not save the backup file")
        deleteLegacyCopies(context, uid)
        prefs(context).edit().putLong("last_backup_at", System.currentTimeMillis()).putLong("last_backup_bytes", bytes.size.toLong())
            .putInt("last_backup_messages", (root.optJSONArray("messages")?.length() ?: 0) + (root.optJSONArray("groupMessages")?.length() ?: 0)).apply()
        Result(restored = false, itemCount = root.optJSONArray("messages")?.length() ?: 0)
    }.getOrElse { Result(false, reason = it.message ?: "backup failed") }

    // ---- Backup folder chosen by the user (Storage Access Framework) ------------------------
    //
    // Android 10+ hides files an app created before it was uninstalled: after a reinstall the
    // app can neither read nor overwrite its old backup in Documents, so every backup run made
    // another "…(1)", "…(2)" copy and nothing could be restored. A folder the user picks once
    // does not have that problem: the app is granted that folder, always finds the SAME file in
    // it, overwrites it in place, and can read it again after a reinstall (the user re-selects
    // the folder once, because Android forgets grants on uninstall).
    private fun prefs(context: Context) = context.getSharedPreferences("convo_backup", Context.MODE_PRIVATE)

    data class Status(val folderLabel: String, val folderConnected: Boolean, val lastBackupAt: Long, val bytes: Long, val messages: Int)

    fun status(context: Context): Status {
        val tree = folderUri(context)
        val p = prefs(context)
        return Status(
            folderLabel = tree?.let { runCatching { DocumentsContract.getTreeDocumentId(it).substringAfter(':').ifBlank { "Selected folder" } }.getOrDefault("Selected folder") }
                ?: "App storage/Backups",
            folderConnected = tree != null,
            lastBackupAt = p.getLong("last_backup_at", 0L), bytes = p.getLong("last_backup_bytes", 0L), messages = p.getInt("last_backup_messages", 0)
        )
    }

    /** The granted folder, or null when none is set or the grant is gone. */
    fun folderUri(context: Context): Uri? {
        val saved = prefs(context).getString("tree_uri", null)?.let(Uri::parse) ?: return null
        val granted = context.contentResolver.persistedUriPermissions.any { it.uri == saved && it.isWritePermission }
        return saved.takeIf { granted }
    }

    fun setFolder(context: Context, tree: Uri) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                tree, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        }
        // The folder may already hold this account's backup (fresh install): restore it once
        // before the next automatic backup writes to it.
        prefs(context).edit().putString("tree_uri", tree.toString()).putBoolean("pending_restore", true).apply()
    }

    /** True once after a folder was connected; the caller should restore before backing up. */
    fun consumePendingRestore(context: Context): Boolean {
        val p = prefs(context)
        if (!p.getBoolean("pending_restore", false)) return false
        p.edit().putBoolean("pending_restore", false).apply()
        return true
    }

    fun clearFolder(context: Context) {
        prefs(context).getString("tree_uri", null)?.let { saved ->
            runCatching { context.contentResolver.releasePersistableUriPermission(Uri.parse(saved), android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
        }
        prefs(context).edit().remove("tree_uri").apply()
    }

    // ---- Single-file write / read ---------------------------------------------------------

    /**
     * Atomically overwrites the single backup file — and only that file.
     * SAF folder set: the one file inside it. Otherwise: the one file in the
     * app-specific backup directory (temp file + rename, never a new name).
     * Returns false instead of writing anywhere else when the target cannot
     * be written, so a failure can never silently create a second copy.
     */
    private fun writeSingleFile(context: Context, uid: String, bytes: ByteArray): Boolean {
        folderUri(context)?.let { tree -> return writeTree(context, tree, uid, bytes) }
        return runCatching {
            val dir = backupDir(context)
            val target = File(dir, BACKUP_FILE_NAME)
            val tmp = File(dir, TEMP_FILE_NAME)
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(target)) {
                // renameTo can fail across filesystems; same-directory fallback.
                target.writeBytes(bytes)
                tmp.delete()
            }
            true
        }.getOrDefault(false)
    }

    /** Bytes of the single file only (SAF file when set, else the app-specific file). */
    private fun readSingleFileBytes(context: Context): ByteArray? {
        folderUri(context)?.let { tree -> readTreeSingle(context, tree)?.let { return it } }
        val file = File(backupDir(context), BACKUP_FILE_NAME)
        return file.takeIf { it.exists() && it.length() > 0 }
            ?.let { runCatching { it.readBytes() }.getOrNull() }
    }

    /** The single v7 file inside the granted folder, or null. */
    private fun treeSingleUri(context: Context, tree: Uri): Uri? = runCatching {
        val docId = DocumentsContract.getTreeDocumentId(tree)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
        context.contentResolver.query(
            children,
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null, null, null
        )?.use { c ->
            while (c.moveToNext()) {
                if (c.getString(1) == BACKUP_FILE_NAME) {
                    return@runCatching DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0))
                }
            }
        }
        null
    }.getOrNull()

    private fun treeSingleInfo(context: Context, tree: Uri): BackupFileInfo? {
        val uri = treeSingleUri(context, tree) ?: return null
        val label = runCatching { DocumentsContract.getTreeDocumentId(tree).substringAfter(':').ifBlank { "Selected folder" } }.getOrDefault("Selected folder")
        var size = 0L
        var modified = 0L
        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED),
                null, null, null
            )?.use { c ->
                if (c.moveToFirst()) {
                    size = c.getLong(0)
                    modified = c.getLong(1)
                }
            }
        }
        return BackupFileInfo(
            name = BACKUP_FILE_NAME,
            location = "$label/$BACKUP_FILE_NAME",
            sizeBytes = size,
            lastModified = modified
        )
    }

    /** Legacy v6 backup documents of this account inside the granted folder. */
    private fun treeLegacyFiles(context: Context, tree: Uri, uid: String): List<Triple<Uri, String, Long>> = runCatching {
        val docId = DocumentsContract.getTreeDocumentId(tree)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
        val out = mutableListOf<Triple<Uri, String, Long>>()
        context.contentResolver.query(
            children,
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_LAST_MODIFIED),
            null, null, null
        )?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(1).orEmpty()
                val isLegacy = name != BACKUP_FILE_NAME &&
                    ((name.startsWith("$FILE_PREFIX$uid") && name.endsWith(FILE_SUFFIX)) ||
                        (name.startsWith("convo-chat-backup") && name != BACKUP_FILE_NAME))
                if (isLegacy) {
                    out += Triple(DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0)), name, c.getLong(2))
                }
            }
        }
        out.sortedByDescending { it.third }
    }.getOrDefault(emptyList())

    /** Overwrites the ONE file in the granted folder; deletes v6 duplicates there. */
    private fun writeTree(context: Context, tree: Uri, uid: String, bytes: ByteArray): Boolean = runCatching {
        val target = treeSingleUri(context, tree) ?: run {
            val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            DocumentsContract.createDocument(context.contentResolver, parent, "application/octet-stream", BACKUP_FILE_NAME)
                ?: error("Could not create the backup file")
        }
        (context.contentResolver.openOutputStream(target, "wt") ?: error("Could not open the backup file")).use { it.write(bytes); it.flush() }
        // One file only: remove any v6 duplicates of this account in the folder.
        treeLegacyFiles(context, tree, uid).forEach { legacy ->
            runCatching { DocumentsContract.deleteDocument(context.contentResolver, legacy.first) }
        }
        true
    }.getOrDefault(false)

    /** Reads the single v7 file from the granted folder, if it is there. */
    private fun readTreeSingle(context: Context, tree: Uri): ByteArray? =
        treeSingleUri(context, tree)?.let { uri ->
            runCatching { context.contentResolver.openInputStream(uri)?.use(InputStream::readBytes) }.getOrNull()?.takeIf { it.isNotEmpty() }
        }

    /** Reads the newest legacy v6 file from the granted folder, if there is one. */
    private fun readTreeLegacy(context: Context, tree: Uri, uid: String): ByteArray? =
        treeLegacyFiles(context, tree, uid).firstOrNull()?.let { legacy ->
            runCatching { context.contentResolver.openInputStream(legacy.first)?.use(InputStream::readBytes) }.getOrNull()?.takeIf { it.isNotEmpty() }
        }

    suspend fun restoreLatest(context: Context, uid: String): Result = runCatching {
        val bytes = readLatest(context, uid) ?: return@runCatching Result(false, reason = "no backup found")
        val root = JSONObject(String(decrypt(bytes, uid), StandardCharsets.UTF_8))
        if (root.optString("magic") != MAGIC || root.optString("uid") != uid) {
            return@runCatching Result(false, reason = "backup does not belong to this account")
        }
        // Migrate the restored content into the single file, then drop legacy copies.
        runCatching { if (writeSingleFile(context, uid, bytes)) deleteLegacyCopies(context, uid) }
        val dao = AppDatabase.getDatabase(context).cacheDao()
        var count = 0

        val users = root.optJSONArray("users")?.let { array ->
            (0 until array.length()).mapNotNull { index -> runCatching { userFromJson(array.getJSONObject(index)) }.getOrNull() }
        }.orEmpty()
        if (users.isNotEmpty()) { dao.insertUsers(users); count += users.size }

        val messages = root.optJSONArray("messages")?.let { array ->
            (0 until array.length()).mapNotNull { index -> runCatching { messageFromJson(array.getJSONObject(index)) }.getOrNull() }
        }.orEmpty()
        if (messages.isNotEmpty()) { dao.insertMessages(messages); count += messages.size }

        val groups = root.optJSONArray("groups")?.let { array ->
            (0 until array.length()).mapNotNull { index -> runCatching { groupFromJson(array.getJSONObject(index)) }.getOrNull() }
        }.orEmpty()
        if (groups.isNotEmpty()) { dao.insertGroups(groups); count += groups.size }

        val groupMessages = root.optJSONArray("groupMessages")?.let { array ->
            (0 until array.length()).mapNotNull { index -> runCatching { groupMessageFromJson(array.getJSONObject(index)) }.getOrNull() }
        }.orEmpty()
        if (groupMessages.isNotEmpty()) { dao.insertGroupMessages(groupMessages); count += groupMessages.size }

        val stories = root.optJSONArray("stories")?.let { array ->
            (0 until array.length()).mapNotNull { index -> runCatching { storyFromJson(array.getJSONObject(index)) }.getOrNull() }
        }.orEmpty()
        if (stories.isNotEmpty()) { dao.insertStories(stories); count += stories.size }

        val posts = root.optJSONArray("posts")?.let { array ->
            (0 until array.length()).mapNotNull { index -> runCatching { postFromJson(array.getJSONObject(index)) }.getOrNull() }
        }.orEmpty()
        if (posts.isNotEmpty()) { dao.insertPosts(posts); count += posts.size }
        Result(true, count)
    }.getOrElse { Result(false, reason = it.message ?: "restore failed") }

    private suspend fun buildMessages(dao: com.ebchat.data.CacheDao): List<JSONObject> {
        // One ordered snapshot avoids races between conversation-ID and per-chat queries
        // while the app is moving to the background.
        return dao.getAllMessages().first().map(::messageJson)
    }

    private suspend fun buildGroupMessages(dao: com.ebchat.data.CacheDao): List<JSONObject> {
        return dao.getAllGroups().first().flatMap { dao.getGroupMessages(it.id).first() }.map(::groupMessageJson)
    }

    private fun userJson(x: CachedUser) = JSONObject().apply {
        put("uid", x.uid); put("name", x.name); put("dob", x.dob); put("username", x.username)
        put("fcmToken", ""); put("isOnline", false); put("lastActive", x.lastActive)
        put("blockedUsersJson", x.blockedUsersJson); put("createdAt", x.createdAt); put("friendsJson", x.friendsJson)
        put("bio", x.bio); put("followersJson", x.followersJson); put("followingJson", x.followingJson)
        put("role", x.role); put("isPremium", x.isPremium); put("premiumPlan", x.premiumPlan)
        put("premiumUntil", x.premiumUntil); put("premiumApprovedAt", x.premiumApprovedAt)
    }

    private fun userFromJson(x: JSONObject) = CachedUser(
        uid = x.optString("uid"), name = x.optString("name"), dob = x.optString("dob"),
        username = x.optString("username"), fcmToken = "", profileImageUrl = "", isOnline = false,
        lastActive = x.optLong("lastActive"), blockedUsersJson = x.optString("blockedUsersJson", "[]"),
        createdAt = x.optLong("createdAt"), friendsJson = x.optString("friendsJson", "[]"),
        bio = x.optString("bio"), coverImageUrl = "", followersJson = x.optString("followersJson", "[]"),
        followingJson = x.optString("followingJson", "[]"), role = x.optString("role", "user"),
        isPremium = x.optBoolean("isPremium"), premiumPlan = x.optString("premiumPlan"),
        premiumUntil = x.optLong("premiumUntil"), premiumApprovedAt = x.optLong("premiumApprovedAt")
    )

    private fun messageJson(x: CachedMessage) = JSONObject().apply {
        put("messageId", x.messageId); put("senderId", x.senderId); put("senderName", x.senderName)
        put("senderUsername", x.senderUsername); put("text", x.text); put("timestamp", x.timestamp)
        put("edited", x.edited); put("replyToId", x.replyToId); put("replyToText", x.replyToText)
        put("replyToSenderName", x.replyToSenderName); put("seenByRecipient", x.seenByRecipient)
        put("deliveredToRecipient", x.deliveredToRecipient); put("expiresAt", x.expiresAt); put("chatId", x.chatId)
        // Online media links only (never local file paths), so photos / voice / files come back after restore.
        fun web(v: String?) = v?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
        web(x.imageUrl)?.let { put("imageUrl", it) }
        (web(x.remoteVoiceUrl) ?: web(x.voiceUrl))?.let { put("remoteVoiceUrl", it); x.voiceDurationSec?.let { d -> put("voiceDurationSec", d) } }
        (web(x.remoteFileUrl) ?: web(x.fileUrl))?.let { put("remoteFileUrl", it); put("fileName", x.fileName ?: ""); put("fileMimeType", x.fileMimeType ?: ""); x.fileSize?.let { z -> put("fileSize", z) } }
    }

    private fun messageFromJson(x: JSONObject) = CachedMessage(
        messageId = x.optString("messageId"), senderId = x.optString("senderId"), senderName = x.optString("senderName"),
        senderUsername = x.optString("senderUsername"), text = x.optString("text"), timestamp = x.optLong("timestamp"),
        edited = x.optBoolean("edited"), replyToId = x.optNullableString("replyToId"),
        replyToText = x.optNullableString("replyToText"), replyToSenderName = x.optNullableString("replyToSenderName"),
        imageUrl = x.optNullableString("imageUrl"), voiceUrl = x.optNullableString("remoteVoiceUrl"),
        voiceDurationSec = if (x.has("voiceDurationSec")) x.optInt("voiceDurationSec") else null,
        remoteVoiceUrl = x.optNullableString("remoteVoiceUrl"), fileUrl = x.optNullableString("remoteFileUrl"),
        remoteFileUrl = x.optNullableString("remoteFileUrl"), fileName = x.optNullableString("fileName"),
        fileMimeType = x.optNullableString("fileMimeType"), fileSize = if (x.has("fileSize")) x.optLong("fileSize") else null,
        seenByRecipient = x.optBoolean("seenByRecipient"), deliveredToRecipient = x.optBoolean("deliveredToRecipient"),
        expiresAt = x.optLong("expiresAt"), chatId = x.optString("chatId")
    )

    private fun groupJson(x: CachedGroup) = JSONObject().apply {
        put("id", x.id); put("name", x.name); put("membersJson", x.membersJson); put("createdAt", x.createdAt)
        put("lastMessage", x.lastMessage); put("createdBy", x.createdBy)
    }

    private fun groupFromJson(x: JSONObject) = CachedGroup(
        id = x.optString("id"), name = x.optString("name"), profileUrl = "",
        membersJson = x.optString("membersJson", "[]"), createdAt = x.optLong("createdAt"),
        lastMessage = x.optString("lastMessage"), createdBy = x.optString("createdBy")
    )

    private fun groupMessageJson(x: CachedGroupMessage) = JSONObject().apply {
        put("messageId", x.messageId); put("groupId", x.groupId); put("senderId", x.senderId)
        put("senderName", x.senderName); put("text", x.text); put("timestamp", x.timestamp)
        put("replyToId", x.replyToId); put("replyToText", x.replyToText); put("replyToSenderName", x.replyToSenderName)
        put("expiresAt", x.expiresAt)
    }

    private fun groupMessageFromJson(x: JSONObject) = CachedGroupMessage(
        messageId = x.optString("messageId"), groupId = x.optString("groupId"), senderId = x.optString("senderId"),
        senderName = x.optString("senderName"), text = x.optString("text"), timestamp = x.optLong("timestamp"),
        imageUrl = null, voiceUrl = null, voiceDurationSec = null,
        replyToId = x.optNullableString("replyToId"), replyToText = x.optNullableString("replyToText"),
        replyToSenderName = x.optNullableString("replyToSenderName"), expiresAt = x.optLong("expiresAt")
    )

    private fun storyJson(x: CachedStory) = JSONObject().apply {
        put("id", x.id); put("senderId", x.senderId); put("senderName", x.senderName); put("text", x.text)
        put("timestamp", x.timestamp); put("reactionsJson", x.reactionsJson); put("commentsJson", x.commentsJson)
        put("viewersJson", x.viewersJson); put("viewCountsJson", x.viewCountsJson); put("spotlightUntil", x.spotlightUntil)
    }

    private fun storyFromJson(x: JSONObject) = CachedStory(
        id = x.optString("id"), senderId = x.optString("senderId"), senderName = x.optString("senderName"),
        senderProfilePic = "", imageUrl = "", videoUrl = "", text = x.optString("text"), timestamp = x.optLong("timestamp"),
        reactionsJson = x.optString("reactionsJson", "{}"), commentsJson = x.optString("commentsJson", "[]"),
        viewersJson = x.optString("viewersJson", "[]"), viewCountsJson = x.optString("viewCountsJson", "{}"),
        spotlightUntil = x.optLong("spotlightUntil")
    )

    private fun postJson(x: CachedPost) = JSONObject().apply {
        put("id", x.id); put("senderId", x.senderId); put("senderName", x.senderName); put("text", x.text)
        put("timestamp", x.timestamp); put("reactionsJson", x.reactionsJson); put("commentsJson", x.commentsJson)
        put("viewsCount", x.viewsCount); put("isPrivate", x.isPrivate); put("title", x.title)
        put("tagsJson", x.tagsJson); put("taggedUserIdsJson", x.taggedUserIdsJson); put("feeling", x.feeling)
        put("backgroundStyle", x.backgroundStyle); put("textAnimation", x.textAnimation); put("isReel", x.isReel)
        put("expiresAt", x.expiresAt); put("imageUrlsJson", "[]"); put("mediaReactionsJson", x.mediaReactionsJson)
    }

    private fun postFromJson(x: JSONObject) = CachedPost(
        id = x.optString("id"), senderId = x.optString("senderId"), senderName = x.optString("senderName"), senderProfilePic = "",
        text = x.optString("text"), imageUrl = "", audioUrl = "", videoUrl = "", timestamp = x.optLong("timestamp"),
        reactionsJson = x.optString("reactionsJson", "{}"), commentsJson = x.optString("commentsJson", "[]"),
        viewsCount = x.optInt("viewsCount"), isPrivate = x.optBoolean("isPrivate"), title = x.optString("title"),
        tagsJson = x.optString("tagsJson", "[]"), taggedUserIdsJson = x.optString("taggedUserIdsJson", "[]"),
        feeling = x.optString("feeling"), backgroundStyle = x.optString("backgroundStyle", "glass"),
        textAnimation = x.optString("textAnimation", "none"), r2ObjectKeysJson = "[]", isReel = x.optBoolean("isReel"),
        expiresAt = x.optLong("expiresAt"), imageUrlsJson = "[]", mediaReactionsJson = x.optString("mediaReactionsJson", "{}")
    )

    private fun JSONObject.optNullableString(key: String): String? = if (has(key) && !isNull(key)) optString(key) else null

    private fun encrypt(plain: ByteArray, uid: String): ByteArray {
        val salt = ByteArray(SALT_BYTES); val iv = ByteArray(IV_BYTES); SecureRandom().nextBytes(salt); SecureRandom().nextBytes(iv)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, deriveKey(uid, salt), GCMParameterSpec(GCM_TAG_BITS, iv))
        val payload = cipher.doFinal(plain)
        return JSONObject().apply {
            put("magic", MAGIC); put("salt", Base64.encodeToString(salt, Base64.NO_WRAP)); put("iv", Base64.encodeToString(iv, Base64.NO_WRAP))
            put("ciphertext", Base64.encodeToString(payload, Base64.NO_WRAP))
        }.toString().toByteArray(StandardCharsets.UTF_8)
    }

    private fun decrypt(bytes: ByteArray, uid: String): ByteArray {
        val envelope = JSONObject(String(bytes, StandardCharsets.UTF_8))
        require(envelope.optString("magic") == MAGIC) { "invalid backup" }
        val salt = Base64.decode(envelope.getString("salt"), Base64.DEFAULT)
        val iv = Base64.decode(envelope.getString("iv"), Base64.DEFAULT)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, deriveKey(uid, salt), GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(Base64.decode(envelope.getString("ciphertext"), Base64.DEFAULT))
    }

    private fun deriveKey(uid: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(("ConvoChat|" + uid).toCharArray(), salt, ITERATIONS, KEY_BITS)
        val raw = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        return SecretKeySpec(raw, "AES")
    }

    private fun legacyPrivateFile(context: Context, uid: String) =
        File(context.filesDir, "secret_backups/$FILE_PREFIX$uid$FILE_SUFFIX")

    private const val PUBLIC_DIR = "Convo Chat Backups"

    /** Legacy v6 backup files of this account in Documents/MediaStore (uri, name, modified). */
    private fun queryPublic(context: Context, uid: String): List<Triple<Uri, String, Long>> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return emptyList()
        val collection = MediaStore.Files.getContentUri("external")
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.DATE_MODIFIED
        )
        val selection = "${MediaStore.Files.FileColumns.DISPLAY_NAME} LIKE ?"
        val out = mutableListOf<Triple<Uri, String, Long>>()
        runCatching {
            context.contentResolver.query(collection, projection, selection, arrayOf("$FILE_PREFIX$uid%$FILE_SUFFIX"), "${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC")?.use { c ->
                while (c.moveToNext()) out += Triple(Uri.withAppendedPath(collection, c.getLong(0).toString()), c.getString(1), c.getLong(2) * 1000L)
            }
        }
        return out
    }

    /**
     * Reads the newest valid backup for this account. The single v7 file is
     * tried first; v6 legacy copies are only a fallback so an upgrade can
     * still restore, and are migrated into the single file by the caller.
     * Returns null when nothing readable exists.
     */
    private fun readLatest(context: Context, uid: String): ByteArray? {
        // 1. The single file (SAF folder when set, else the app-specific directory).
        readSingleFileBytes(context)?.let { bytes ->
            if (isValidBackupBytes(bytes, uid)) return bytes
        }
        // 2. Legacy copies, newest first.
        folderUri(context)?.let { tree -> readTreeLegacy(context, tree, uid)?.let { bytes -> if (isValidBackupBytes(bytes, uid)) return bytes } }
        val legacy = legacyPrivateFile(context, uid).takeIf { it.exists() && it.length() > 0 }?.let { runCatching { it.readBytes() }.getOrNull() }
        if (legacy != null && isValidBackupBytes(legacy, uid)) return legacy
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            queryPublic(context, uid).forEach { found ->
                runCatching { context.contentResolver.openInputStream(found.first)?.use(InputStream::readBytes) }
                    .getOrNull()?.takeIf { it.isNotEmpty() }?.let { bytes ->
                        if (isValidBackupBytes(bytes, uid)) return bytes
                    }
            }
        } else {
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), PUBLIC_DIR)
            dir.listFiles { file -> file.name.startsWith("$FILE_PREFIX$uid") && file.name.endsWith(FILE_SUFFIX) }
                ?.sortedByDescending { it.lastModified() }
                ?.forEach { file ->
                    runCatching { file.readBytes() }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { bytes ->
                        if (isValidBackupBytes(bytes, uid)) return bytes
                    }
                }
        }
        // Nothing valid: hand back the single file's bytes (if any) so the caller
        // can report "invalid backup" instead of "no backup found".
        return readSingleFileBytes(context) ?: legacy
    }
}

private fun OutputStream.write(bytes: ByteArray) { write(bytes, 0, bytes.size) }
private fun InputStream.readBytes(): ByteArray = java.io.ByteArrayOutputStream().use { output ->
    copyTo(output)
    output.toByteArray()
}
