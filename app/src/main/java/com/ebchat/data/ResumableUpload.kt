package com.ebchat.data

import android.content.Context
import android.net.Uri
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.min
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject

/**
 * Resumable, chunked uploads for Convo Chat v7.
 *
 * The old single-shot path hit a wall around 50–95 MB (one HTTP body through
 * the Storage Worker). This manager has **no client-side file-size limit**:
 * any file is split into 8 MiB ([RESUMABLE_CHUNK_SIZE_BYTES]) chunks and
 * uploaded sequentially to the chunked endpoints on the Storage Worker
 * (`POST /storage/upload/init` → `POST /storage/upload/part` →
 * `POST /storage/upload/complete`). The only cap is the documented
 * server-side quota in the Worker, which is set far above any realistic
 * chat file — the client never rejects a file for being too large.
 *
 * Resilience:
 * - Every chunk is SHA-256 hashed before sending; the Worker verifies the
 *   hash and rejects a corrupted part (HTTP 400), which is then retried.
 * - Each chunk is retried up to [MAX_CHUNK_RETRIES] times with exponential
 *   backoff (1s, 2s, 4s, 8s, 16s). Non-retryable failures (auth, quota)
 *   fail immediately.
 * - Progress is persisted in Room after every confirmed chunk, in a
 *   dedicated `resumable_uploads_db` database (separate from [AppDatabase],
 *   so no migration of the main cache is needed). Pause — and even a
 *   process kill — loses nothing: [resume] asks the server which parts it
 *   already has and continues from the first missing chunk.
 * - Uploads are sequential (one chunk in flight) so pause/cancel is always
 *   a clean cut between chunks and memory stays at one 8 MiB buffer.
 *
 * Wiring (done by the coordinator, not here): ChatViewModel should create
 * one manager with the Storage Worker base URL and a Firebase ID-token
 * provider, collect [progress], and call [enqueueFile]/[enqueueUri] instead
 * of the single-shot `uploadBytesWithProgress` for large files. See
 * docs/UPLOADS-V7.md.
 */
class ResumableUploadManager(
    context: Context,
    storageWorkerBaseUrl: String,
    private val idTokenProvider: suspend () -> String?,
    private val httpClient: OkHttpClient = defaultClient(),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {
    private val workerBase = storageWorkerBaseUrl.trimEnd('/')
    private val appContext = context.applicationContext
    private val dao: ResumableUploadDao by lazy {
        ResumableUploadDatabase.get(appContext).resumableUploadDao()
    }

    private val _progress = MutableStateFlow<Map<String, UploadProgress>>(emptyMap())

    /** Live progress for every known upload, keyed by job id. */
    val progress: StateFlow<Map<String, UploadProgress>> = _progress.asStateFlow()

    /** Same snapshots as a list, newest first — convenient for a UI list. */
    val allProgress: StateFlow<List<UploadProgress>> = _progress
        .map { snapshots -> snapshots.values.sortedByDescending { it.updatedAt } }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** Progress of one upload as its own StateFlow (null until first seen). */
    fun observe(jobId: String): StateFlow<UploadProgress?> =
        _progress.map { it[jobId] }.stateIn(scope, SharingStarted.Eagerly, _progress.value[jobId])

    private val activeJobs = ConcurrentHashMap<String, Job>()

    // ---- Enqueue ----

    /**
     * Starts (or restarts) uploading [job]. Persists it first so a process
     * death mid-upload still leaves a resumable job behind. Returns the job id.
     */
    suspend fun enqueue(job: UploadJob): String {
        if (activeJobs.containsKey(job.jobId)) return job.jobId
        dao.upsert(job.toEntity())
        emit(UploadProgress(job.jobId, job.fileName, 0L, job.totalBytes, UploadState.QUEUED, 0, job.totalChunks))
        activeJobs[job.jobId] = scope.launch { runUpload(job) }
        return job.jobId
    }

    /** Convenience for a file on disk. Throws [IllegalArgumentException] if it does not exist. */
    suspend fun enqueueFile(
        file: File,
        bucket: String,
        kind: String,
        contentType: String,
        chatId: String = ""
    ): String {
        check(file.exists()) { "File does not exist: ${file.absolutePath}" }
        val job = UploadJob(
            fileName = file.name,
            localPath = file.absolutePath,
            contentType = contentType,
            bucket = bucket,
            kind = kind,
            totalBytes = file.length(),
            chatId = chatId
        )
        return enqueue(job)
    }

    /** Convenience for a `content://` Uri (gallery / file picker). Caller supplies size + name. */
    suspend fun enqueueUri(
        uri: Uri,
        fileName: String,
        totalBytes: Long,
        bucket: String,
        kind: String,
        contentType: String,
        chatId: String = ""
    ): String {
        val job = UploadJob(
            fileName = fileName,
            localPath = uri.toString(),
            contentType = contentType,
            bucket = bucket,
            kind = kind,
            totalBytes = totalBytes,
            chatId = chatId
        )
        return enqueue(job)
    }

    // ---- Pause / resume / retry / cancel ----

    /** Pauses an upload between chunks. Progress stays in Room; [resume] continues it. */
    suspend fun pause(jobId: String) {
        val active = activeJobs.remove(jobId)
        active?.cancel()
        active?.join()
        val job = dao.get(jobId)?.toJob()
        val current = _progress.value[jobId]
        if (job != null) {
            dao.upsert(job.toEntity().copy(updatedAt = System.currentTimeMillis()))
            emit(progressOf(job, UploadState.PAUSED, bytesSent = current?.bytesSent ?: job.bytesConfirmed))
        } else if (current != null) {
            emit(current.copy(state = UploadState.PAUSED, updatedAt = System.currentTimeMillis()))
        }
    }

    /**
     * Resumes a paused, failed or process-killed upload. Asks the server
     * which parts it already has and continues from the first missing chunk —
     * finished chunks are never re-uploaded.
     */
    suspend fun resume(jobId: String) {
        if (activeJobs.containsKey(jobId)) return
        val job = dao.get(jobId)?.toJob() ?: return
        if (job.publicUrl != null) return
        emit(progressOf(job, UploadState.QUEUED, bytesSent = job.bytesConfirmed))
        activeJobs[jobId] = scope.launch { runUpload(job) }
    }

    /** Retry after a failure — identical to [resume]. */
    suspend fun retry(jobId: String) = resume(jobId)

    /** Cancels an upload, deletes its staged parts on the server and drops the saved job. */
    suspend fun cancel(jobId: String) {
        val active = activeJobs.remove(jobId)
        active?.cancel()
        active?.join()
        val job = dao.get(jobId)?.toJob()
        if (job?.serverUploadId != null) runCatching { abortSession(job) }
        dao.delete(jobId)
        val current = _progress.value[jobId]
        emit(
            (current ?: UploadProgress(jobId = jobId)).copy(
                state = UploadState.CANCELLED,
                error = UploadError.cancelled(),
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    /**
     * Call once at app start (e.g. from ChatViewModel init). Jobs that were
     * UPLOADING when the process died come back as PAUSED so the user can
     * resume them — nothing auto-restarts without the user.
     */
    suspend fun restoreInterruptedUploads() {
        for (entity in dao.getAll()) {
            val job = entity.toJob()
            emit(progressOf(job, UploadState.PAUSED, bytesSent = job.bytesConfirmed))
        }
    }

    /** The persisted job, or null if it finished / was cancelled / never existed. */
    suspend fun getJob(jobId: String): UploadJob? = dao.get(jobId)?.toJob()

    // ---- Upload pipeline ----

    private suspend fun runUpload(initialJob: UploadJob) {
        var job = initialJob
        val startedAt = System.currentTimeMillis()
        try {
            emit(progressOf(job, UploadState.UPLOADING, bytesSent = job.bytesConfirmed))

            // 1. Open (or reconcile) the server-side session.
            if (job.serverUploadId == null) {
                val session = initSession(job)
                job = job.copy(
                    serverUploadId = session.uploadId,
                    objectPath = session.objectPath,
                    totalChunks = session.totalChunks,
                    chunkSizeBytes = session.chunkSizeBytes,
                    updatedAt = System.currentTimeMillis()
                )
                persist(job)
            } else {
                val status = fetchStatus(job)
                if (status == null) {
                    // Server lost the session (Worker redeploy / expiry): start a
                    // fresh session and re-upload from scratch.
                    val session = initSession(job)
                    job = job.copy(
                        serverUploadId = session.uploadId,
                        objectPath = session.objectPath,
                        totalChunks = session.totalChunks,
                        chunkSizeBytes = session.chunkSizeBytes,
                        receivedChunkIndexes = emptyList(),
                        updatedAt = System.currentTimeMillis()
                    )
                } else {
                    val merged = (job.receivedChunkIndexes + status.receivedIndexes)
                        .toSet().sorted()
                    job = job.copy(receivedChunkIndexes = merged, updatedAt = System.currentTimeMillis())
                }
                persist(job)
            }

            // 2. Upload the missing chunks, sequentially.
            val source = sourceFor(job)
            for (index in 0 until job.totalChunks) {
                currentCoroutineContext().ensureActive()
                if (index in job.receivedChunkIndexes) continue
                uploadChunkWithRetry(job, source, index)
                job = job.copy(
                    receivedChunkIndexes = (job.receivedChunkIndexes + index).sorted(),
                    updatedAt = System.currentTimeMillis()
                )
                persist(job)
                val bytesSent = job.bytesConfirmed
                val elapsedSeconds = ((System.currentTimeMillis() - startedAt) / 1000L).coerceAtLeast(1L)
                val bytesPerSecond = bytesSent / elapsedSeconds
                val eta = if (bytesPerSecond > 0) (job.totalBytes - bytesSent) / bytesPerSecond else -1L
                emit(
                    progressOf(
                        job, UploadState.UPLOADING,
                        bytesSent = bytesSent, currentChunk = index + 1, etaSeconds = eta
                    )
                )
            }

            // 3. Ask the server to assemble the parts into the final object.
            val publicUrl = completeSession(job)
            job = job.copy(publicUrl = publicUrl, updatedAt = System.currentTimeMillis())
            dao.delete(job.jobId) // Done: nothing left to resume.
            emit(progressOf(job, UploadState.DONE, bytesSent = job.totalBytes, publicUrl = publicUrl))
        } catch (e: CancellationException) {
            // Pause / cancel: a normal outcome, not a failure. Persist under
            // NonCancellable so the save is not itself cancelled.
            withContext(NonCancellable) { persist(job) }
            emit(progressOf(job, UploadState.PAUSED, bytesSent = job.bytesConfirmed))
        } catch (e: UploadFailure) {
            withContext(NonCancellable) { persist(job) }
            emit(progressOf(job, UploadState.FAILED, bytesSent = job.bytesConfirmed, error = e.error))
        } catch (e: Exception) {
            withContext(NonCancellable) { persist(job) }
            emit(
                progressOf(
                    job, UploadState.FAILED,
                    bytesSent = job.bytesConfirmed, error = UploadError.fromThrowable(e)
                )
            )
        } finally {
            activeJobs.remove(initialJob.jobId)
        }
    }

    // ---- Worker protocol (init / part / complete / status / abort) ----

    private suspend fun initSession(job: UploadJob): InitResult {
        val token = requireToken()
        val body = JSONObject().apply {
            put("bucket", job.bucket)
            put("kind", job.kind)
            put("filename", job.fileName)
            put("totalBytes", job.totalBytes)
            put("totalChunks", job.totalChunks)
            put("chunkSizeBytes", job.chunkSizeBytes)
            put("contentType", job.contentType)
        }
        val request = Request.Builder()
            .url("$workerBase/storage/upload/init")
            .header("Authorization", "Bearer $token")
            .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaTypeOrNull()))
            .build()
        val (status, bodyStr) = execute(request)
        if (status !in 200..299) throw UploadFailure(UploadError.fromHttpStatus(status, bodyStr))
        val json = JSONObject(bodyStr)
        val uploadId = json.optString("uploadId")
        if (uploadId.isBlank()) throw UploadFailure(UploadError.server(status, "init returned no uploadId"))
        return InitResult(
            uploadId = uploadId,
            objectPath = json.optString("objectPath").ifBlank { null },
            totalChunks = json.optInt("totalChunks", job.totalChunks).coerceAtLeast(1),
            chunkSizeBytes = json.optLong("chunkSizeBytes", job.chunkSizeBytes).coerceAtLeast(1L)
        )
    }

    private suspend fun fetchStatus(job: UploadJob): StatusResult? {
        val token = requireToken()
        val url = "$workerBase/storage/upload/status" +
            "?uploadId=${urlEncode(job.serverUploadId ?: return null)}" +
            "&bucket=${urlEncode(job.bucket)}"
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        val (status, bodyStr) = execute(request)
        if (status == 404) return null
        if (status !in 200..299) throw UploadFailure(UploadError.fromHttpStatus(status, bodyStr))
        val received = mutableListOf<Int>()
        val array = JSONObject(bodyStr).optJSONArray("receivedParts")
        if (array != null) {
            for (i in 0 until array.length()) received += array.optInt(i)
        }
        return StatusResult(received)
    }

    private suspend fun uploadChunkWithRetry(job: UploadJob, source: ChunkSource, index: Int) {
        var bytes = readChunk(job, source, index)
        var shaHex = sha256Hex(bytes)
        var attempt = 0
        var lastError: UploadError = UploadError.network()
        while (attempt < MAX_CHUNK_RETRIES) {
            attempt++
            try {
                uploadPart(job, index, bytes, shaHex)
                return
            } catch (e: UploadFailure) {
                lastError = e.error
                if (!e.error.retryable || attempt >= MAX_CHUNK_RETRIES) throw e
            } catch (e: IOException) {
                lastError = UploadError.fromThrowable(e)
                if (attempt >= MAX_CHUNK_RETRIES) throw UploadFailure(lastError)
            }
            // Exponential backoff before the next attempt; re-read the chunk
            // in case the underlying file changed while we were waiting.
            delay(backoffMs(attempt))
            bytes = readChunk(job, source, index)
            shaHex = sha256Hex(bytes)
        }
        throw UploadFailure(lastError)
    }

    private suspend fun uploadPart(job: UploadJob, index: Int, bytes: ByteArray, shaHex: String) {
        val token = requireToken()
        val url = "$workerBase/storage/upload/part" +
            "?uploadId=${urlEncode(job.serverUploadId ?: error("No server upload session"))}" +
            "&partIndex=$index"
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .header("X-Part-Sha256", shaHex)
            .post(bytes.toRequestBody("application/octet-stream".toMediaTypeOrNull()))
            .build()
        val (status, bodyStr) = execute(request)
        if (status !in 200..299) throw UploadFailure(UploadError.fromHttpStatus(status, bodyStr))
    }

    private suspend fun completeSession(job: UploadJob): String {
        val token = requireToken()
        val body = JSONObject().apply {
            put("uploadId", job.serverUploadId)
            put("bucket", job.bucket)
        }
        val request = Request.Builder()
            .url("$workerBase/storage/upload/complete")
            .header("Authorization", "Bearer $token")
            .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaTypeOrNull()))
            .build()
        val (status, bodyStr) = execute(request)
        if (status !in 200..299) throw UploadFailure(UploadError.fromHttpStatus(status, bodyStr))
        val publicUrl = JSONObject(bodyStr).optString("publicUrl")
        if (publicUrl.isBlank()) {
            throw UploadFailure(UploadError.server(status, "complete returned no publicUrl"))
        }
        return publicUrl
    }

    /** Best-effort server cleanup for a cancelled upload; failures are swallowed. */
    private suspend fun abortSession(job: UploadJob) {
        val token = idTokenProvider() ?: return
        val body = JSONObject().apply {
            put("uploadId", job.serverUploadId)
            put("bucket", job.bucket)
        }
        val request = Request.Builder()
            .url("$workerBase/storage/upload/abort")
            .header("Authorization", "Bearer $token")
            .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaTypeOrNull()))
            .build()
        runCatching { execute(request) }
    }

    // ---- Chunk reading ----

    private fun sourceFor(job: UploadJob): ChunkSource {
        return if (job.localPath.startsWith("content://")) {
            ChunkSource.UriSource(Uri.parse(job.localPath))
        } else {
            val file = File(job.localPath)
            if (!file.exists()) throw UploadFailure(UploadError.fileNotFound(job.localPath))
            ChunkSource.FileSource(file)
        }
    }

    /** Reads one chunk (at most [UploadJob.chunkSizeBytes]) without loading the whole file. */
    private fun readChunk(job: UploadJob, source: ChunkSource, index: Int): ByteArray {
        val offset = index.toLong() * job.chunkSizeBytes
        val remaining = job.totalBytes - offset
        if (remaining <= 0L) throw IOException("Chunk $index is past the end of the file")
        val size = min(job.chunkSizeBytes, remaining).toInt()
        return when (source) {
            is ChunkSource.FileSource -> RandomAccessFile(source.file, "r").use { raf ->
                raf.seek(offset)
                val buffer = ByteArray(size)
                var read = 0
                while (read < size) {
                    val n = raf.read(buffer, read, size - read)
                    if (n < 0) break
                    read += n
                }
                if (read < size) buffer.copyOf(read) else buffer
            }
            is ChunkSource.UriSource -> {
                val stream = appContext.contentResolver.openInputStream(source.uri)
                    ?: throw UploadFailure(UploadError.fileNotFound(source.uri.toString()))
                stream.use { input ->
                    var toSkip = offset
                    while (toSkip > 0L) {
                        val skipped = input.skip(toSkip)
                        if (skipped > 0L) {
                            toSkip -= skipped
                        } else if (input.read() == -1) {
                            break
                        } else {
                            toSkip--
                        }
                    }
                    val buffer = ByteArray(size)
                    var read = 0
                    while (read < size) {
                        val n = input.read(buffer, read, size - read)
                        if (n < 0) break
                        read += n
                    }
                    if (read < size) buffer.copyOf(read) else buffer
                }
            }
        }
    }

    // ---- Helpers ----

    private suspend fun requireToken(): String =
        idTokenProvider() ?: throw UploadFailure(UploadError.auth())

    private suspend fun execute(request: Request): Pair<Int, String> {
        val response = httpClient.newCall(request).awaitResponse()
        response.use { res -> return res.code to (res.body?.string().orEmpty()) }
    }

    /** Non-blocking OkHttp call that honours coroutine cancellation (pause/cancel). */
    private suspend fun Call.awaitResponse(): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { runCatching { cancel() } }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                if (cont.isActive) cont.resume(response)
            }
        })
    }

    private fun backoffMs(attempt: Int): Long =
        min(1000L * (1L shl (attempt - 1)), 30_000L)

    private fun urlEncode(value: String): String = URLEncoder.encode(value, "UTF-8")

    private suspend fun persist(job: UploadJob) {
        dao.upsert(job.toEntity())
    }

    private fun emit(snapshot: UploadProgress) {
        _progress.update { current -> current + (snapshot.jobId to snapshot) }
    }

    private fun progressOf(
        job: UploadJob,
        state: UploadState,
        bytesSent: Long = job.bytesConfirmed,
        currentChunk: Int = job.receivedChunkIndexes.size,
        etaSeconds: Long = -1L,
        publicUrl: String? = job.publicUrl,
        error: UploadError? = null
    ): UploadProgress = UploadProgress(
        jobId = job.jobId,
        fileName = job.fileName,
        bytesSent = bytesSent,
        totalBytes = job.totalBytes,
        state = state,
        currentChunk = currentChunk,
        totalChunks = job.totalChunks,
        etaSeconds = etaSeconds,
        publicUrl = publicUrl,
        error = error,
        updatedAt = System.currentTimeMillis()
    )

    companion object {
        /** SHA-256 of one chunk, lowercase hex — must match the Worker's check. */
        fun sha256Hex(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            return digest.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
        }

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.MINUTES)
            .writeTimeout(5, TimeUnit.MINUTES)
            .build()
    }
}

/** Where one chunk's bytes come from. Files seek; content Uris re-open + skip. */
private sealed interface ChunkSource {
    data class FileSource(val file: File) : ChunkSource
    data class UriSource(val uri: Uri) : ChunkSource
}

private class UploadFailure(val error: UploadError) : Exception(error.display)

private data class InitResult(
    val uploadId: String,
    val objectPath: String?,
    val totalChunks: Int,
    val chunkSizeBytes: Long
)

private data class StatusResult(val receivedIndexes: List<Int>)

// ---- Room persistence (dedicated database; the main AppDatabase is untouched) ----

@Entity(tableName = "resumable_upload_jobs")
data class ResumableUploadEntity(
    @PrimaryKey val jobId: String,
    val chatId: String,
    val fileName: String,
    val localPath: String,
    val contentType: String,
    val bucket: String,
    val kind: String,
    val totalBytes: Long,
    val chunkSizeBytes: Long,
    val totalChunks: Int,
    val serverUploadId: String?,
    val objectPath: String?,
    /** JSON array of confirmed chunk indexes, e.g. "[0,1,2]". */
    val receivedChunkIndexesJson: String,
    val createdAt: Long,
    val updatedAt: Long
)

@Dao
interface ResumableUploadDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ResumableUploadEntity)

    @Query("SELECT * FROM resumable_upload_jobs WHERE jobId = :jobId")
    suspend fun get(jobId: String): ResumableUploadEntity?

    @Query("SELECT * FROM resumable_upload_jobs ORDER BY createdAt DESC")
    suspend fun getAll(): List<ResumableUploadEntity>

    @Query("DELETE FROM resumable_upload_jobs WHERE jobId = :jobId")
    suspend fun delete(jobId: String)
}

@Database(entities = [ResumableUploadEntity::class], version = 1, exportSchema = false)
abstract class ResumableUploadDatabase : RoomDatabase() {
    abstract fun resumableUploadDao(): ResumableUploadDao

    companion object {
        @Volatile
        private var INSTANCE: ResumableUploadDatabase? = null

        fun get(context: Context): ResumableUploadDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    ResumableUploadDatabase::class.java,
                    "resumable_uploads_db"
                ).fallbackToDestructiveMigration().build()
                INSTANCE = instance
                instance
            }
        }
    }
}

private fun UploadJob.toEntity(): ResumableUploadEntity = ResumableUploadEntity(
    jobId = jobId,
    chatId = chatId,
    fileName = fileName,
    localPath = localPath,
    contentType = contentType,
    bucket = bucket,
    kind = kind,
    totalBytes = totalBytes,
    chunkSizeBytes = chunkSizeBytes,
    totalChunks = totalChunks,
    serverUploadId = serverUploadId,
    objectPath = objectPath,
    receivedChunkIndexesJson = JSONArray(receivedChunkIndexes).toString(),
    createdAt = createdAt,
    updatedAt = updatedAt
)

private fun ResumableUploadEntity.toJob(): UploadJob {
    val received = mutableListOf<Int>()
    runCatching {
        val array = JSONArray(receivedChunkIndexesJson)
        for (i in 0 until array.length()) received += array.optInt(i)
    }
    return UploadJob(
        jobId = jobId,
        chatId = chatId,
        fileName = fileName,
        localPath = localPath,
        contentType = contentType,
        bucket = bucket,
        kind = kind,
        totalBytes = totalBytes,
        chunkSizeBytes = chunkSizeBytes,
        totalChunks = totalChunks,
        serverUploadId = serverUploadId,
        objectPath = objectPath,
        receivedChunkIndexes = received,
        publicUrl = null,
        createdAt = createdAt,
        updatedAt = updatedAt
    )
}
