package com.ebchat.data

/**
 * Upload models for Convo Chat v7 resumable uploads.
 *
 * There is NO client-side file-size limit anywhere in this module. A file of
 * any size is split into [RESUMABLE_CHUNK_SIZE_BYTES] chunks and uploaded
 * part by part; the only cap is the server-side quota enforced by the
 * Storage Worker (see `SERVER_QUOTA_BYTES` in firechat-storage-worker.js),
 * which is deliberately set far above any realistic chat file.
 */

/** Size of one upload chunk. 8 MiB keeps every Worker request small. */
const val RESUMABLE_CHUNK_SIZE_BYTES: Long = 8L * 1024L * 1024L

/** Maximum retries for a single chunk before the upload fails. */
const val MAX_CHUNK_RETRIES: Int = 5

/** Upload lifecycle states surfaced to the UI. */
enum class UploadState {
    QUEUED,
    UPLOADING,
    PAUSED,
    FAILED,
    DONE,
    CANCELLED
}

/**
 * One resumable upload job.
 *
 * [localPath] is either a [java.io.File] absolute path or a `content://` Uri
 * string; [ResumableUploadManager] can read chunks from both. The job is
 * persisted in Room ([ResumableUploadEntity]) so an upload can be paused and
 * resumed even after the app process dies — the server also remembers which
 * parts it already has, so resume never re-uploads a finished chunk.
 *
 * No field here imposes a size limit: [totalBytes] is a [Long] and the chunk
 * count is derived from it, so multi-gigabyte files are representable.
 */
data class UploadJob(
    val jobId: String = "up_${System.currentTimeMillis()}_${(1000..9999).random()}",
    val chatId: String = "",
    val fileName: String,
    val localPath: String,
    val contentType: String = "application/octet-stream",
    val bucket: String = "chat_images",
    val kind: String = "attachment",
    val totalBytes: Long,
    val chunkSizeBytes: Long = RESUMABLE_CHUNK_SIZE_BYTES,
    val totalChunks: Int = chunkCount(totalBytes, chunkSizeBytes),
    /** Server-side chunked session id returned by `POST /storage/upload/init`. */
    val serverUploadId: String? = null,
    /** Final Supabase object path, assigned at init time. */
    val objectPath: String? = null,
    /** Indexes (0-based) of chunks the server has confirmed receiving. */
    val receivedChunkIndexes: List<Int> = emptyList(),
    /** Public URL of the finished file; set once the upload is DONE. */
    val publicUrl: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
) {
    /** Bytes already confirmed on the server (never exceeds [totalBytes]). */
    val bytesConfirmed: Long
        get() = (receivedChunkIndexes.size.toLong() * chunkSizeBytes).coerceAtMost(totalBytes)

    /** True when every chunk has been confirmed by the server. */
    val isFullyUploaded: Boolean
        get() = totalChunks > 0 && receivedChunkIndexes.size >= totalChunks

    companion object {
        fun chunkCount(totalBytes: Long, chunkSizeBytes: Long): Int {
            if (totalBytes <= 0L) return 0
            val size = chunkSizeBytes.coerceAtLeast(1L)
            return ((totalBytes + size - 1L) / size).toInt()
        }
    }
}

/**
 * Snapshot of one upload's progress, emitted through
 * [ResumableUploadManager.progress]. The UI reads [percent], [bytesSent] and
 * [totalBytes] from here — never from a stale copy.
 */
data class UploadProgress(
    val jobId: String,
    val fileName: String = "",
    val bytesSent: Long = 0L,
    val totalBytes: Long = 0L,
    val state: UploadState = UploadState.QUEUED,
    val currentChunk: Int = 0,
    val totalChunks: Int = 0,
    val etaSeconds: Long = -1L,
    val publicUrl: String? = null,
    val error: UploadError? = null,
    val updatedAt: Long = System.currentTimeMillis()
) {
    /** 0..100, derived from bytes so the bar and the % text can never disagree. */
    val percent: Int
        get() = if (totalBytes <= 0L) 0 else ((bytesSent * 100L) / totalBytes).toInt().coerceIn(0, 100)

    /** 0f..1f for LinearProgressIndicator / progress rings. */
    val fraction: Float
        get() = if (totalBytes <= 0L) 0f else (bytesSent.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)

    val isFinished: Boolean get() = state == UploadState.DONE
    val isFailed: Boolean get() = state == UploadState.FAILED
    val isPaused: Boolean get() = state == UploadState.PAUSED
}

/** Machine-readable reason an upload failed; [retryable] drives the Retry button. */
enum class UploadErrorCode {
    NETWORK,
    SERVER,
    AUTH,
    HASH_MISMATCH,
    FILE_NOT_FOUND,
    QUOTA_EXCEEDED,
    CANCELLED,
    UNKNOWN
}

/**
 * A user-readable upload failure. Every error carries both a Bengali and an
 * English message so the UI can show the user's language first and the
 * English text as a fallback — no raw exception text is ever shown.
 */
data class UploadError(
    val code: UploadErrorCode,
    val messageEn: String,
    val messageBn: String,
    /** Short technical detail for logs / support; never shown as the main message. */
    val detail: String = "",
    val retryable: Boolean = true
) {
    /** Bengali first, English in parentheses — the standard in-chat rendering. */
    val display: String get() = "$messageBn ($messageEn)"

    companion object {
        fun network(detail: String = "") = UploadError(
            code = UploadErrorCode.NETWORK,
            messageEn = "Network problem. Please check your connection and try again.",
            messageBn = "ইন্টারনেট সংযোগে সমস্যা হয়েছে। সংযোগ দেখে আবার চেষ্টা করুন।",
            detail = detail,
            retryable = true
        )

        fun server(status: Int, detail: String = "") = UploadError(
            code = UploadErrorCode.SERVER,
            messageEn = "Server error (HTTP $status). Please try again in a moment.",
            messageBn = "সার্ভারে সমস্যা হয়েছে (HTTP $status)। একটু পরে আবার চেষ্টা করুন।",
            detail = detail,
            retryable = status >= 500 || status == 429
        )

        fun auth(detail: String = "") = UploadError(
            code = UploadErrorCode.AUTH,
            messageEn = "Your session expired. Please sign in again and retry the upload.",
            messageBn = "আপনার সেশন শেষ হয়ে গেছে। আবার সাইন ইন করে আপলোড করুন।",
            detail = detail,
            retryable = false
        )

        fun hashMismatch(chunkIndex: Int, detail: String = "") = UploadError(
            code = UploadErrorCode.HASH_MISMATCH,
            messageEn = if (chunkIndex >= 0) {
                "Part ${chunkIndex + 1} was corrupted in transit. It will be sent again."
            } else {
                "A part was corrupted in transit. It will be sent again."
            },
            messageBn = if (chunkIndex >= 0) {
                "অংশ ${chunkIndex + 1} পাঠানোর সময় নষ্ট হয়েছে। এটি আবার পাঠানো হবে।"
            } else {
                "একটি অংশ পাঠানোর সময় নষ্ট হয়েছে। এটি আবার পাঠানো হবে।"
            },
            detail = detail,
            retryable = true
        )

        fun fileNotFound(detail: String = "") = UploadError(
            code = UploadErrorCode.FILE_NOT_FOUND,
            messageEn = "The file could not be found on this device any more.",
            messageBn = "ফাইলটি এই ডিভাইসে আর পাওয়া যাচ্ছে না।",
            detail = detail,
            retryable = false
        )

        fun quotaExceeded(detail: String = "") = UploadError(
            code = UploadErrorCode.QUOTA_EXCEEDED,
            messageEn = "The file exceeds the server storage quota.",
            messageBn = "ফাইলটি সার্ভারের সংরক্ষণ সীমা ছাড়িয়ে গেছে।",
            detail = detail,
            retryable = false
        )

        fun cancelled() = UploadError(
            code = UploadErrorCode.CANCELLED,
            messageEn = "Upload cancelled.",
            messageBn = "আপলোড বাতিল করা হয়েছে।",
            retryable = false
        )

        fun unknown(detail: String = "") = UploadError(
            code = UploadErrorCode.UNKNOWN,
            messageEn = "Upload failed for an unknown reason. Please try again.",
            messageBn = "অজানা কারণে আপলোড ব্যর্থ হয়েছে। আবার চেষ্টা করুন।",
            detail = detail,
            retryable = true
        )

        /** Maps an HTTP status from the Storage Worker to a readable error. */
        fun fromHttpStatus(status: Int, body: String): UploadError = when (status) {
            401 -> auth(body.take(160))
            403 -> auth(body.take(160))
            413 -> quotaExceeded(body.take(160))
            400 -> if (body.contains("hash", ignoreCase = true)) {
                hashMismatch(-1, body.take(160))
            } else {
                unknown(body.take(160))
            }
            else -> server(status, body.take(160))
        }

        /** Maps a local exception (I/O, DNS, timeout) to a readable error. */
        fun fromThrowable(error: Throwable): UploadError {
            val message = error.message.orEmpty()
            return when (error) {
                is java.io.FileNotFoundException -> fileNotFound(message)
                is java.io.IOException -> network(message)
                else -> unknown(message)
            }
        }
    }
}
