package com.ebchat.ui

import android.app.Application
import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkRequest
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.util.Log
import com.ebchat.BuildConfig
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ebchat.R
import com.ebchat.data.*
import com.ebchat.call.CallEngine
import com.ebchat.security.PrivacyPreferences
import com.ebchat.security.TextBackupManager
import com.ebchat.security.AccountCredentialVault
import com.ebchat.service.scheduleMessage
import com.google.firebase.auth.AuthCredential
import com.google.firebase.auth.FirebaseAuth
import com.google.android.gms.tasks.Tasks
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ServerValue
import com.google.firebase.database.ValueEventListener
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.SetOptions
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import android.os.VibrationEffect
import android.os.Vibrator
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class InAppNotificationData(
    val senderId: String = "",
    val senderName: String = "",
    val text: String = "",
    val timestamp: Long = 0L
)

data class GatewayHealth(
    val checking: Boolean = false,
    val configured: Boolean = false,
    val message: String = "Not checked",
    val projectId: String = "",
    val version: String = "",
    val r2Configured: Boolean = false,
    val turnConfigured: Boolean = false,
    val sfuConfigured: Boolean = false
)

data class PresenceWorkerHealth(
    val checking: Boolean = false,
    val configured: Boolean = false,
    val message: String = "Not checked",
    val version: String = ""
)

data class PresenceMonitorUser(
    val uid: String = "",
    val name: String = "Convo Chat user",
    val username: String = "",
    val status: String = "offline",
    val lastActive: Long = 0L,
    val lastProbeReceivedAt: Long = 0L,
    val hasFcmToken: Boolean = false
)

data class PresenceDashboard(
    val checking: Boolean = false,
    val message: String = "No presence API configured",
    val totalUsers: Int = 0,
    val activeUsers: Int = 0,
    val foregroundUsers: Int = 0,
    val reachableUsers: Int = 0,
    val registeredDevices: Int = 0,
    val lastProbeAt: Long = 0L,
    val users: List<PresenceMonitorUser> = emptyList(),
    val nextCursor: String? = null,
    val query: String = ""
)

data class StorageSetupHealth(
    val checking: Boolean = false,
    val ok: Boolean = false,
    val message: String = "Not tested",
    val projectHost: String = "",
    val bucketChecks: List<String> = emptyList(),
    val instructions: List<String> = emptyList()
)

/** A photo / voice / file that is still uploading — shown as a bubble in the chat right away. */
data class OutgoingUpload(
    val id: String,
    val chatId: String,
    val kind: String,              // "photo" | "voice" | "file"
    val label: String,
    val preview: String? = null,   // local uri/path for photo thumbnails
    val totalBytes: Long = 0L,
    val percent: Int = 0,
    val etaSeconds: Long = -1L,
    val durationSec: Int = 0,
    val failed: Boolean = false,
    val error: String = "",
    val startedAt: Long = System.currentTimeMillis()
)

data class R2MediaResult(
    val publicUrl: String,
    val key: String,
    val expiresAt: Long,
    val kind: String
)

data class ActiveUploadState(
    val fileName: String = "",
    val percent: Int = 0,
    val etaSeconds: Long = 0L,
    val active: Boolean = false
)

data class AdminReelImportState(
    val importing: Boolean = false,
    val processed: Int = 0,
    val imported: Int = 0,
    val skipped: Int = 0,
    val failed: Int = 0,
    val message: String = ""
)

private class ProgressBytesRequestBody(
    private val bytes: ByteArray,
    private val type: MediaType?,
    private val progress: (Int, Long) -> Unit
) : RequestBody() {
    override fun contentType() = type
    override fun contentLength() = bytes.size.toLong()
    override fun writeTo(sink: BufferedSink) {
        val started = System.currentTimeMillis()
        var offset = 0
        val chunk = 64 * 1024
        while (offset < bytes.size) {
            val count = minOf(chunk, bytes.size - offset)
            sink.write(bytes, offset, count); offset += count
            val elapsed = (System.currentTimeMillis() - started).coerceAtLeast(1L)
            val rate = offset * 1000.0 / elapsed
            val remaining = if (rate > 0) ((bytes.size - offset) / rate).toLong() else 0L
            progress((offset * 100L / bytes.size).toInt(), remaining)
        }
    }
}

private class ProgressUriRequestBody(
    private val context: Context, private val uri: Uri, private val length: Long,
    private val type: MediaType?, private val progress: (Int, Long) -> Unit
) : RequestBody() {
    override fun contentType() = type
    override fun contentLength() = length.takeIf { it >= 0 } ?: -1
    override fun writeTo(sink: BufferedSink) {
        val started = System.currentTimeMillis(); var written = 0L
        context.contentResolver.openInputStream(uri)?.use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer); if (count < 0) break
                sink.write(buffer, 0, count); written += count
                if (length > 0) {
                    val rate = written * 1000.0 / (System.currentTimeMillis() - started).coerceAtLeast(1)
                    progress((written * 100 / length).toInt(), if (rate > 0) ((length - written) / rate).toLong() else 0)
                }
            }
        } ?: error("Could not open selected file")
    }
}

data class UserNote(val text: String = "", val updatedAt: Long = 0L, val audioUrl: String = "", val audioTitle: String = "", val audioArtist: String = "")

class ChatViewModel(application: Application) : AndroidViewModel(application) {

    /** Null-safe Firebase user lookup: FirebaseAuth.getInstance() throws when FirebaseApp was
     * never initialised (no google-services.json). Every currentUser read in this class goes
     * through here so offline mode degrades instead of crashing (F1/F3). */
    private fun currentFirebaseUser() =
        runCatching { FirebaseAuth.getInstance().currentUser }.getOrNull()

    private val sharedPrefs = application.getSharedPreferences("firechat_prefs", Context.MODE_PRIVATE)
    private val localUploadFiles = ConcurrentHashMap<String, String>()

    private fun outgoingExpiryAt(sentAt: Long = System.currentTimeMillis()): Long {
        val seconds = PrivacyPreferences.settings.value.disappearingMessageSeconds
        return if (seconds > 0) sentAt + seconds * 1000L else 0L
    }

    private fun isVisibleMessage(expiresAt: Long, now: Long = System.currentTimeMillis()): Boolean =
        expiresAt <= 0L || expiresAt > now

    private fun restoreTextBackup(uid: String) {
        if (uid.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            val result = TextBackupManager.restoreLatest(getApplication(), uid)
            if (result.restored) {
                Log.i("TEXT_BACKUP", "Restored ${result.itemCount} cached text records")
            } else if (result.reason != "no backup found") {
                Log.w("TEXT_BACKUP", "Restore skipped: ${result.reason}")
            }
            // A backup may have been created before the latest incoming message was
            // written to Room. Rehydrate recent text messages from the server as an
            // idempotent safety net; media URLs remain intentionally excluded.
            syncRecentTextConversations(uid)
        }
    }

    private fun syncRecentTextConversations(uid: String) {
        FirebaseFirestore.getInstance().collection("users").document(uid).get()
            .addOnSuccessListener { profile ->
                val friendIds = (profile.get("friends") as? List<*>)
                    ?.mapNotNull { it as? String }
                    ?.filter { it.isNotBlank() && it != uid }
                    ?.distinct()
                    ?.take(100)
                    .orEmpty()
                friendIds.forEach { peerId ->
                    val chatId = listOf(uid, peerId).sorted().joinToString("_")
                    // Cloud backup ON: restore text history from Cloudflare D1 (fresh install / new phone).
                    viewModelScope.launch(Dispatchers.IO) {
                        val on = kotlinx.coroutines.withTimeoutOrNull(8_000L) { CloudMessageStore.enabled.first { it } } ?: false
                        if (!on) return@launch
                        val rows = CloudMessageStore.history(chatId, 0L, 300)
                        if (rows.isEmpty()) return@launch
                        val existing = rows.map { it.id }.chunked(400).flatMap { ids ->
                            runCatching { cacheDao.getReceiptRows(ids) }.getOrDefault(emptyList()).map { it.messageId }
                        }.toSet()
                        val restored = rows.filter { it.id !in existing }.map { r ->
                            Message(messageId = r.id, senderId = r.senderId, text = r.text, timestamp = r.ts, deliveredToRecipient = true, seenByRecipient = true)
                        }
                        if (restored.isNotEmpty()) runCatching { cacheMessagesPreservingReceipts(restored, chatId) }
                    }
                    getDatabaseInstance().getReference("chats").child(chatId).child("messages")
                        .orderByChild("timestamp").limitToLast(300).get()
                        .addOnSuccessListener { snapshot ->
                            val messages = snapshot.children.mapNotNull { child ->
                                runCatching {
                                    child.getValue(Message::class.java)?.copy(messageId = child.key.orEmpty())
                                }.getOrNull()
                            }.filter { message ->
                                message.messageId.isNotBlank() && message.text.isNotBlank() &&
                                    isVisibleMessage(message.expiresAt)
                            }
                            if (messages.isNotEmpty()) {
                                viewModelScope.launch(Dispatchers.IO) {
                                    runCatching {
                                        cacheMessagesPreservingReceipts(messages, chatId)
                                    }.onFailure { error ->
                                        Log.w("TEXT_RESTORE", "Failed to cache $chatId", error)
                                    }
                                }
                            }
                        }
                        .addOnFailureListener { error ->
                            Log.w("TEXT_RESTORE", "Failed to sync $chatId", error)
                        }
                }
            }
            .addOnFailureListener { error ->
                Log.w("TEXT_RESTORE", "Could not load friend list for text sync", error)
            }
    }

    /** Manual restore from the single backup file (Settings → Chat backup). */
    fun restoreTextBackupNow(onDone: (restored: Boolean, count: Int, reason: String) -> Unit) {
        val uid = currentFirebaseUser()?.uid
            ?: return onDone(false, 0, "not signed in")
        viewModelScope.launch(Dispatchers.IO) {
            val result = TextBackupManager.restoreLatest(getApplication(), uid)
            withContext(Dispatchers.Main) { onDone(result.restored, result.itemCount, result.reason) }
        }
    }

    fun exportTextBackup(onComplete: (TextBackupManager.Result) -> Unit = {}) {
        val uid = currentFirebaseUser()?.uid ?: return
        viewModelScope.launch(Dispatchers.IO) {
            // A backup folder was just connected: bring its chats back first, then back up.
            if (TextBackupManager.consumePendingRestore(getApplication())) {
                runCatching { TextBackupManager.restoreLatest(getApplication(), uid) }
            }
            val result = TextBackupManager.export(getApplication(), uid)
            withContext(Dispatchers.Main) { onComplete(result) }
        }
    }

    // Offline Cache DB & Dao — a failed first open must not crash the launch: the cache
    // falls back to a session-only in-memory database and the state below reports it (§1.5).
    private val _isLocalCacheAvailable = MutableStateFlow(true)
    val isLocalCacheAvailable: StateFlow<Boolean> = _isLocalCacheAvailable.asStateFlow()
    private val appDb = AppDatabase.getDatabase(application).also {
        _isLocalCacheAvailable.value = !AppDatabase.diskCacheFailed
    }
    private val cacheDao = appDb.cacheDao()

    // Themes
    private val _themeState = MutableStateFlow(sharedPrefs.getString("app_theme", "default") ?: "default")
    val themeState: StateFlow<String> = _themeState.asStateFlow()

    private val _notificationSoundsEnabled = MutableStateFlow(sharedPrefs.getBoolean("notification_sounds", true))
    val notificationSoundsEnabled: StateFlow<Boolean> = _notificationSoundsEnabled.asStateFlow()
    private val _typingSoundsEnabled = MutableStateFlow(sharedPrefs.getBoolean("typing_sounds", true))
    val typingSoundsEnabled: StateFlow<Boolean> = _typingSoundsEnabled.asStateFlow()
    private val _mutedUserIds = MutableStateFlow(sharedPrefs.getStringSet("muted_users", emptySet())?.toSet() ?: emptySet())
    val mutedUserIds: StateFlow<Set<String>> = _mutedUserIds.asStateFlow()
    private val _savedPostIds = MutableStateFlow(sharedPrefs.getStringSet("saved_posts", emptySet())?.toSet() ?: emptySet())
    val savedPostIds: StateFlow<Set<String>> = _savedPostIds.asStateFlow()

    fun toggleSavedPost(postId: String) {
        val updated = _savedPostIds.value.toMutableSet().apply { if (!add(postId)) remove(postId) }.toSet()
        _savedPostIds.value = updated
        sharedPrefs.edit().putStringSet("saved_posts", updated).apply()
    }

    // Network tracking (defaults to true for maximum compatibility on emulators)
    private val _isNetworkAvailable = MutableStateFlow(true)
    val isNetworkAvailable: StateFlow<Boolean> = _isNetworkAvailable.asStateFlow()
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    // Stories state
    private val _storiesState = MutableStateFlow<List<Story>>(emptyList())
    val storiesState: StateFlow<List<Story>> = _storiesState.asStateFlow()

    // Social Feed Posts state
    private val _postsState = MutableStateFlow<List<Post>>(emptyList())
    val postsState: StateFlow<List<Post>> = _postsState.asStateFlow()
    private val _loadingMorePosts = MutableStateFlow(false)
    val loadingMorePosts: StateFlow<Boolean> = _loadingMorePosts.asStateFlow()
    private val _hasMorePosts = MutableStateFlow(true)
    val hasMorePosts: StateFlow<Boolean> = _hasMorePosts.asStateFlow()
    private var postsPageCursor: DocumentSnapshot? = null
    private var postsHeadListener: ListenerRegistration? = null
    private val loadedPagedPosts = linkedMapOf<String, Post>()
    private var postsPageGeneration = 0
    private val postsPageSize = 30

    // Groups state
    private val _groupsState = MutableStateFlow<List<Group>>(emptyList())
    val groupsState: StateFlow<List<Group>> = _groupsState.asStateFlow()

    // Active Group state
    private val _activeGroup = MutableStateFlow<Group?>(null)
    val activeGroup: StateFlow<Group?> = _activeGroup.asStateFlow()

    // Group Messages state
    private val _groupMessagesState = MutableStateFlow<List<GroupMessage>>(emptyList())
    val groupMessagesState: StateFlow<List<GroupMessage>> = _groupMessagesState.asStateFlow()
    private val _groupVoiceRecorders = MutableStateFlow<Set<String>>(emptySet())
    val groupVoiceRecorders: StateFlow<Set<String>> = _groupVoiceRecorders.asStateFlow()

    // Admin state
    private val _userIsAdmin = MutableStateFlow(false)
    val userIsAdmin: StateFlow<Boolean> = _userIsAdmin.asStateFlow()

    // Observables for UI
    private val _currentUserState = MutableStateFlow<User?>(null)
    val currentUserState: StateFlow<User?> = _currentUserState.asStateFlow()
    init {
        // Mentions and share pickers are friends-only everywhere.
        viewModelScope.launch { _currentUserState.collect { u -> Mentions.friendIds = u?.friends?.toSet().orEmpty() } }
    }

    private val _activeRecipientUser = MutableStateFlow<User?>(null)
    val activeRecipientUser: StateFlow<User?> = _activeRecipientUser.asStateFlow()



    private val _usersState = MutableStateFlow<List<User>>(emptyList())
    val usersState: StateFlow<List<User>> = _usersState.asStateFlow()
    private val _adminDirectoryUsers = MutableStateFlow<List<User>>(emptyList())
    val adminDirectoryUsers: StateFlow<List<User>> = _adminDirectoryUsers.asStateFlow()
    private val _adminDirectoryLoading = MutableStateFlow(false)
    val adminDirectoryLoading: StateFlow<Boolean> = _adminDirectoryLoading.asStateFlow()
    private val _adminDirectoryHasMore = MutableStateFlow(true)
    val adminDirectoryHasMore: StateFlow<Boolean> = _adminDirectoryHasMore.asStateFlow()
    private var adminDirectoryCursor: DocumentSnapshot? = null
    private var adminDirectoryGeneration = 0
    private val adminDirectoryPageSize = 50

    private val _friendNotesState = MutableStateFlow<Map<String, UserNote>>(emptyMap())
    val friendNotesState: StateFlow<Map<String, UserNote>> = _friendNotesState.asStateFlow()
    private val noteListeners = mutableMapOf<String, ListenerRegistration>()

    private val _filteredUsersState = MutableStateFlow<List<User>>(emptyList())
    val filteredUsersState: StateFlow<List<User>> = _filteredUsersState.asStateFlow()

    /**
     * Receipt flags are monotonic: once a message is delivered/seen it never falls back to one
     * tick, even when a stale RTDB snapshot or cache write (with the original false flags)
     * arrives later, e.g. after the recipient goes offline.
     */
    private val receiptLedger = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private fun recordReceipt(messageId: String, level: Int) {
        if (messageId.isBlank() || level <= 0) return
        receiptLedger.merge(messageId, level) { old, new -> maxOf(old, new) }
    }
    private fun applyReceipts(message: Message): Message {
        val known = receiptLedger[message.messageId] ?: 0
        val own = (if (message.seenByRecipient) 2 else if (message.deliveredToRecipient) 1 else 0)
        if (own > known) recordReceipt(message.messageId, own)
        val level = maxOf(own, known)
        return if (level == own) message else message.copy(deliveredToRecipient = level >= 1, seenByRecipient = level >= 2)
    }
    private suspend fun cacheMessagesPreservingReceipts(messages: List<Message>, chatId: String) {
        if (messages.isEmpty()) return
        messages.map { it.messageId }.filter { it.isNotBlank() }.chunked(400).forEach { ids ->
            runCatching { cacheDao.getReceiptRows(ids) }.getOrDefault(emptyList()).forEach { row ->
                recordReceipt(row.messageId, if (row.seenByRecipient) 2 else if (row.deliveredToRecipient) 1 else 0)
            }
        }
        cacheDao.insertMessages(messages.map { CachedMessage.fromMessage(applyReceipts(it), chatId) })
    }
    private val _chatMessagesState = MutableStateFlow<List<Message>>(emptyList())
    val chatMessagesState: StateFlow<List<Message>> = _chatMessagesState
        .map { list -> list.map(::applyReceipts) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Local-only delivery state for optimistic sends; server message schema remains unchanged. */
    private val _messageDeliveryStates = MutableStateFlow<Map<String, String>>(emptyMap())
    val messageDeliveryStates: StateFlow<Map<String, String>> = _messageDeliveryStates.asStateFlow()

    private val _unreadCountsState = MutableStateFlow<Map<String, Int>>(emptyMap())
    val unreadCountsState: StateFlow<Map<String, Int>> = _unreadCountsState.asStateFlow()

    private val _conversationUserIds = MutableStateFlow<Set<String>>(emptySet())
    val conversationUserIds: StateFlow<Set<String>> = _conversationUserIds.asStateFlow()

    /** Conversation partners ordered by latest message, newest first (chat list ordering). */
    private val _conversationOrder = MutableStateFlow<List<String>>(emptyList())
    val conversationOrder: StateFlow<List<String>> = _conversationOrder.asStateFlow()

    private val _chatBackgroundImages = MutableStateFlow<List<ChatBackgroundImage>>(emptyList())
    val chatBackgroundImages: StateFlow<List<ChatBackgroundImage>> = _chatBackgroundImages.asStateFlow()
    private var chatBackgroundsListener: ListenerRegistration? = null
    private var soundConfigListener: ListenerRegistration? = null
    private val _globalSoundUrls = MutableStateFlow<Map<String, String>>(emptyMap())
    val globalSoundUrls: StateFlow<Map<String, String>> = _globalSoundUrls.asStateFlow()
    private var profileViewsListener: com.google.firebase.database.ChildEventListener? = null
    private var profileViewsRef: com.google.firebase.database.DatabaseReference? = null

    private val _isRecipientTyping = MutableStateFlow(false)
    val isRecipientTyping: StateFlow<Boolean> = _isRecipientTyping.asStateFlow()
    private val _isRecipientVoiceRecording = MutableStateFlow(false)
    val isRecipientVoiceRecording: StateFlow<Boolean> = _isRecipientVoiceRecording.asStateFlow()
    private val _recipientUploadState = MutableStateFlow<ActiveUploadState?>(null)
    val recipientUploadState: StateFlow<ActiveUploadState?> = _recipientUploadState.asStateFlow()
    private val _chatTheme = MutableStateFlow("Aurora")
    val chatTheme: StateFlow<String> = _chatTheme.asStateFlow()
    /** Conversation-wide quick reaction ("knock" emoji): changing it updates both people. */
    private val _chatQuickReaction = MutableStateFlow<String?>(null)
    val chatQuickReaction: StateFlow<String?> = _chatQuickReaction.asStateFlow()
    private var activeQuickReactionListener: Pair<com.google.firebase.database.DatabaseReference, ValueEventListener>? = null
    /**
     * Message reactions live in chat_settings/{chatId}/reactions/{messageId}/{uid}. The message
     * node itself is deleted from RTDB once the recipient stores it locally, so writing reactions
     * there silently failed validation — that is why new reactions never appeared.
     */
    private val _chatReactions = MutableStateFlow<Map<String, Map<String, String>>>(emptyMap())
    val chatReactions: StateFlow<Map<String, Map<String, String>>> = _chatReactions.asStateFlow()
    private var activeReactionsListener: Pair<com.google.firebase.database.DatabaseReference, ValueEventListener>? = null

    private val _inAppNotification = MutableStateFlow<InAppNotificationData?>(null)
    val inAppNotification: StateFlow<InAppNotificationData?> = _inAppNotification.asStateFlow()

    private val _activityNotifications = MutableStateFlow<List<ActivityNotification>>(emptyList())
    val activityNotifications: StateFlow<List<ActivityNotification>> = _activityNotifications.asStateFlow()
    private val _openActivityCenterSignal = MutableStateFlow(0L)
    val openActivityCenterSignal: StateFlow<Long> = _openActivityCenterSignal.asStateFlow()

    private val _friendRequests = MutableStateFlow<List<FriendRequest>>(emptyList())
    val friendRequests: StateFlow<List<FriendRequest>> = _friendRequests.asStateFlow()
    private val _sentFriendRequestIds = MutableStateFlow<Set<String>>(emptySet())
    val sentFriendRequestIds: StateFlow<Set<String>> = _sentFriendRequestIds.asStateFlow()

    private val _messageRequests = MutableStateFlow<List<MessageRequest>>(emptyList())
    val messageRequests: StateFlow<List<MessageRequest>> = _messageRequests.asStateFlow()
    private val _pendingMessageRequestRecipients = MutableStateFlow<Set<String>>(emptySet())
    val pendingMessageRequestRecipients: StateFlow<Set<String>> = _pendingMessageRequestRecipients.asStateFlow()

    /** Phase B: in-memory guard for admin → stranger first messages (bulk is not allowed). */
    private val adminStrangerLimiter = AdminMessageRateLimiter()

    /**
     * Phase B (plan §3): true when this chat skips the message-request flow
     * because one side is the admin — the admin (Custom Claim) or the other
     * side (admin-marked user doc). Everyone else keeps the old request flow.
     */
    fun isAdminBypass(recipient: User): Boolean =
        AdminMessagingGate.bypassFor(AdminAccess.isAdmin(), recipient)

    private val _selectedProfile = MutableStateFlow<User?>(null)
    val selectedProfile: StateFlow<User?> = _selectedProfile.asStateFlow()

    private val _flagshipConfig = MutableStateFlow(FlagshipConfig())
    init {
        // Mirror remote feature switches into a process-wide holder that leaf composables read.
        viewModelScope.launch {
            _flagshipConfig.collect { cfg ->
                AppFeatureFlags.aiEnabled.value = cfg.assistantEnabled
                AppFeatureFlags.locationSharingEnabled.value = cfg.locationSharingEnabled
                AppFeatureFlags.typingSoundEnabled.value = cfg.typingSoundEnabled
                if (!cfg.typingSoundEnabled) stopTypingLoop()
                // FirebaseMessagingService runs without the ViewModel: mirror reminder switches.
                getApplication<Application>().getSharedPreferences("convo_remote_flags", Context.MODE_PRIVATE).edit()
                    .putBoolean("reminder_on", cfg.messageReminderEnabled)
                    .putInt("reminder_minutes", cfg.messageReminderMinutes.coerceIn(1, 240))
                    .apply()
            }
        }
    }
    val flagshipConfig: StateFlow<FlagshipConfig> = _flagshipConfig.asStateFlow()
    private val _featureRequests = MutableStateFlow<List<FeatureRequest>>(emptyList())
    val featureRequests: StateFlow<List<FeatureRequest>> = _featureRequests.asStateFlow()
    private val _premiumRequests = MutableStateFlow<List<PremiumRequest>>(emptyList())
    val premiumRequests: StateFlow<List<PremiumRequest>> = _premiumRequests.asStateFlow()
    private val _deviceSessions = MutableStateFlow<List<DeviceSession>>(emptyList())
    val deviceSessions: StateFlow<List<DeviceSession>> = _deviceSessions.asStateFlow()
    private val _adminReports = MutableStateFlow<List<UserReport>>(emptyList())
    val adminReports: StateFlow<List<UserReport>> = _adminReports.asStateFlow()
    private val _forcedLogout = MutableStateFlow(false)
    val forcedLogout: StateFlow<Boolean> = _forcedLogout.asStateFlow()

    /** Two-step verification gate: non-null = this device session must verify (method, masked e-mail). */
    private val _mfaGate = MutableStateFlow<MfaStatus?>(null)
    val mfaGate: StateFlow<MfaStatus?> = _mfaGate.asStateFlow()
    private var mfaCheckRunning = false
    private fun checkMfaGate(enabled: Boolean, method: String) {
        val app = getApplication<Application>()
        if (!enabled) { _mfaGate.value = null; return }
        if (MfaClient.cachedVerified(app) || mfaCheckRunning) return
        mfaCheckRunning = true
        viewModelScope.launch {
            val status = MfaClient.status(app)
            mfaCheckRunning = false
            when {
                status == null -> _mfaGate.value = MfaStatus(enabled = true, method = method.ifBlank { "email" }, sessionVerified = false) // fail closed; the gate can retry
                status.enabled && !status.sessionVerified -> _mfaGate.value = status
                else -> { MfaClient.rememberVerified(app, true); _mfaGate.value = null }
            }
        }
    }
    fun mfaVerified() { MfaClient.rememberVerified(getApplication(), true); _mfaGate.value = null }
    private val _accountBanned = MutableStateFlow(false)
    val accountBanned: StateFlow<Boolean> = _accountBanned.asStateFlow()
    private val _rememberedAccounts = MutableStateFlow(loadRememberedAccounts())
    val rememberedAccounts: StateFlow<List<RememberedAccount>> = _rememberedAccounts.asStateFlow()
    private val _adminReelImportState = MutableStateFlow(AdminReelImportState())
    val adminReelImportState: StateFlow<AdminReelImportState> = _adminReelImportState.asStateFlow()

    private fun loadRememberedAccounts(): List<RememberedAccount> = runCatching {
        val array = JSONArray(sharedPrefs.getString("remembered_accounts", "[]"))
        (0 until array.length())
            .map { array.getJSONObject(it) }
            .map {
                RememberedAccount(
                    it.optString("uid"), it.optString("name"), it.optString("email"),
                    it.optString("photoUrl"), it.optString("provider", "password"),
                    it.optLong("lastUsedAt"), it.optInt("unread")
                )
            }
            .sortedByDescending { it.lastUsedAt }
    }.getOrDefault(emptyList())
    private fun rememberAccount(user:User){
        val auth=currentFirebaseUser()?:return;val provider=if(auth.providerData.any{it.providerId=="google.com"})"google" else "password"
        val item=RememberedAccount(user.uid,user.name,auth.email.orEmpty(),user.profileImageUrl,provider,System.currentTimeMillis(),0)
        val updated=(listOf(item)+_rememberedAccounts.value.filterNot{it.uid==item.uid}).take(8);_rememberedAccounts.value=updated
        val a=JSONArray();updated.forEach{a.put(JSONObject().put("uid",it.uid).put("name",it.name).put("email",it.email).put("photoUrl",it.photoUrl).put("provider",it.provider).put("lastUsedAt",it.lastUsedAt).put("unread",it.unread))};sharedPrefs.edit().putString("remembered_accounts",a.toString()).apply()
    }
    fun forgetRememberedAccount(uid: String) {
        val removed = _rememberedAccounts.value.firstOrNull { it.uid == uid }
        removed?.email?.takeIf { it.isNotBlank() }?.let { AccountCredentialVault.remove(getApplication(), it) }
        _rememberedAccounts.value = _rememberedAccounts.value.filterNot { it.uid == uid }
        val a = JSONArray()
        _rememberedAccounts.value.forEach {
            a.put(JSONObject().put("uid", it.uid).put("name", it.name).put("email", it.email)
                .put("photoUrl", it.photoUrl).put("provider", it.provider)
                .put("lastUsedAt", it.lastUsedAt).put("unread", it.unread))
        }
        sharedPrefs.edit().putString("remembered_accounts", a.toString()).apply()
    }

    fun loginRememberedAccount(account: RememberedAccount, onSuccess: () -> Unit) {
        if (account.provider.equals("google", ignoreCase = true)) {
            _authError.value = "Select this Google account to continue"
            return
        }
        val password = AccountCredentialVault.load(getApplication(), account.email)
        if (password.isNullOrBlank()) {
            _authError.value = "For security, enter this account password once"
            return
        }
        login(account.email, password, onSuccess = onSuccess)
    }

    private val _authLoading = MutableStateFlow(false)
    val authLoading: StateFlow<Boolean> = _authLoading.asStateFlow()

    private val _authError = MutableStateFlow<String?>(null)
    val authError: StateFlow<String?> = _authError.asStateFlow()

    private val _isFirebaseConfigured = MutableStateFlow(true)
    val isFirebaseConfigured: StateFlow<Boolean> = _isFirebaseConfigured.asStateFlow()

    private val _currentTabState = MutableStateFlow(0)
    val currentTabState: StateFlow<Int> = _currentTabState.asStateFlow()
    private val _settingsPageRequest = MutableStateFlow("")
    val settingsPageRequest: StateFlow<String> = _settingsPageRequest.asStateFlow()
    fun requestSettingsPage(page: String) { _settingsPageRequest.value = page.take(40) }
    fun consumeSettingsPageRequest() { _settingsPageRequest.value = "" }

    private val _selectedReelPostId = MutableStateFlow<String?>(null)
    val selectedReelPostId: StateFlow<String?> = _selectedReelPostId.asStateFlow()
    private var pendingComposerMode: String = "post"
    private var pendingExternalShare: IncomingSharePayload? = null

    fun prepareComposer(mode: String) { pendingComposerMode = mode }
    fun consumeComposerMode(): String = pendingComposerMode.also { pendingComposerMode = "post" }
    fun prepareExternalShare(payload: IncomingSharePayload) { pendingExternalShare = payload }
    fun consumeExternalShare(): IncomingSharePayload? = pendingExternalShare.also { pendingExternalShare = null }

    fun setCurrentTab(tab: Int) { _currentTabState.value = tab }

    fun openReel(postId: String? = null) {
        _selectedReelPostId.value = postId
        _currentTabState.value = 6
    }

    private val defaultWebhookUrl = "https://convo-chat-companion.mr4425390.workers.dev/"

    private val storedGatewayUrl = sharedPrefs.getString("webhook_url", null).orEmpty()
    // Normalize on startup too, so a cached retired primary never gets used even before RTDB loads.
    private val _webhookUrl = MutableStateFlow(WorkerRouter.normalizePrimary(storedGatewayUrl))
    val webhookUrl: StateFlow<String> = _webhookUrl.asStateFlow()

    /** Base URL for a service, honouring the admin's multi-worker routing (falls back to primary). */
    private fun routed(service: String): String {
        WorkerRouter.setPrimary(_webhookUrl.value)
        return WorkerRouter.resolve(service, _webhookUrl.value.trimEnd('/'))
    }
    val workerPool: StateFlow<List<WorkerRouter.WorkerNode>> = WorkerRouter.nodes

    /** Runs a request on the routed worker; on network error or 5xx from a secondary, retries on the primary. */
    private fun executeRouted(service: String, client: OkHttpClient, build: (String) -> Request): Response {
        WorkerRouter.setPrimary(_webhookUrl.value)
        return WorkerRouter.execute(service, client, _webhookUrl.value.trimEnd('/'), build)
    }

    fun saveWorkerPoolMode(mode: String) {
        if (!isCurrentAdmin()) return
        WorkerRouter.setMode(mode)
        getDatabaseInstance().getReference("config").child("app_settings").child("workerPoolMode").setValue(if (mode == "manual") "manual" else "smart")
        AdminAudit.log("worker_pool_mode", mode)
    }

    fun saveWorkerPool(nodes: List<WorkerRouter.WorkerNode>, onDone: (Boolean, String) -> Unit) {
        if (!isCurrentAdmin()) return onDone(false, "Admin only")
        val bad = nodes.firstOrNull { it.url.isNotBlank() && !it.valid }
        if (bad != null) return onDone(false, "Worker URL must start with https:// (${bad.label.ifBlank { bad.id }})")
        // Never keep a retired worker or a duplicate of the primary in the pool.
        val usable = WorkerRouter.cleanPool(nodes, _webhookUrl.value)
        getDatabaseInstance().getReference("config").child("app_settings").child("workerPool")
            .setValue(WorkerRouter.toMap(usable))
            .addOnSuccessListener { WorkerRouter.setNodes(usable); AdminAudit.log("worker_pool_save", usable.joinToString { "${it.label.ifBlank { it.id }}:${it.services.joinToString("+")}" }); onDone(true, "Worker routing saved") }
            .addOnFailureListener { onDone(false, it.localizedMessage ?: "Save failed") }
    }

    /** Lightweight reachability probe for a worker URL: any HTTP answer within 8 s counts as up. */
    fun probeWorker(url: String, onResult: (Boolean, String) -> Unit) {
        val clean = url.trim().trimEnd('/')
        if (!clean.startsWith("https://")) return onResult(false, "Invalid URL")
        viewModelScope.launch(Dispatchers.IO) {
            val started = System.currentTimeMillis()
            val result = runCatching {
                OkHttpClient.Builder().callTimeout(8, TimeUnit.SECONDS).build()
                    .newCall(Request.Builder().url("$clean/health").get().build()).execute().use { it.code }
            }
            val ms = System.currentTimeMillis() - started
            withContext(Dispatchers.Main) {
                result.fold(
                    { code -> if (code < 500) { WorkerRouter.markHealthy(clean); onResult(true, "Online · HTTP $code · ${ms} ms") } else onResult(false, "HTTP $code") },
                    { onResult(false, it.localizedMessage ?: "Unreachable") }
                )
            }
        }
    }

    private val _gatewayHealth = MutableStateFlow(GatewayHealth())
    val gatewayHealth: StateFlow<GatewayHealth> = _gatewayHealth.asStateFlow()

    private val _presenceWorkerUrl = MutableStateFlow(
        sharedPrefs.getString("presence_worker_url", "").orEmpty()
            .trim().trimEnd('/').takeIf { it.startsWith("https://") }.orEmpty()
    )
    val presenceWorkerUrl: StateFlow<String> = _presenceWorkerUrl.asStateFlow()
    private val _presenceWorkerHealth = MutableStateFlow(PresenceWorkerHealth())
    val presenceWorkerHealth: StateFlow<PresenceWorkerHealth> = _presenceWorkerHealth.asStateFlow()
    private val _presenceDashboard = MutableStateFlow(PresenceDashboard())
    val presenceDashboard: StateFlow<PresenceDashboard> = _presenceDashboard.asStateFlow()
    private val _storageRoutingConfig = MutableStateFlow(StorageRoutingConfig())
    val storageRoutingConfig: StateFlow<StorageRoutingConfig> = _storageRoutingConfig.asStateFlow()
    private val _storageSetupHealth = MutableStateFlow(StorageSetupHealth())
    val storageSetupHealth: StateFlow<StorageSetupHealth> = _storageSetupHealth.asStateFlow()

    private var activeChatListener: ValueEventListener? = null
    private var activeChatId: String? = null
    private var activeTypingListener: ValueEventListener? = null
    private var activeTypingChatId: String? = null
    private var activeTypingRecipientUid: String? = null
    private var activeVoiceRecordingListener: ValueEventListener? = null
    private var activeVoiceRecordingChatId: String? = null
    private var activeVoiceRecordingRecipientUid: String? = null
    private var activeUploadListener: ValueEventListener? = null
    private var activeUploadChatId: String? = null
    private var activeUploadRecipientUid: String? = null
    private var activeGroupVoiceListener: ValueEventListener? = null
    private var activeGroupVoiceId: String? = null
    private var activeChatThemeListener: ValueEventListener? = null
    private var activeReceiptListener: ValueEventListener? = null
    private var globalNotificationListener: ValueEventListener? = null
    // A single host/re-entry must not fan out duplicate notifications for the same room.
    private val dispatchedGroupCallRooms = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    private var presenceListener: ValueEventListener? = null
    private var activityNotificationListener: ListenerRegistration? = null
    private var currentUserProfileListener: ListenerRegistration? = null
    private var flagshipListener: ListenerRegistration? = null
    private var storageConfigListener: ListenerRegistration? = null
    private var flagshipRtdbListener: ValueEventListener? = null
    private var flagshipRtdbRef: com.google.firebase.database.DatabaseReference? = null
    private var featureRequestListener: ListenerRegistration? = null
    private var premiumRequestListener: ListenerRegistration? = null
    private var friendRequestListener: ListenerRegistration? = null
    private var sentFriendRequestListener: ListenerRegistration? = null
    private var messageRequestListener: ListenerRegistration? = null
    private var sentMessageRequestListener: ListenerRegistration? = null
    private var notificationCacheJob: kotlinx.coroutines.Job? = null
    private var conversationIdsJob: kotlinx.coroutines.Job? = null

    private fun getDatabaseInstance(): FirebaseDatabase {
        return try {
            FirebaseDatabase.getInstance()
        } catch (e: Exception) {
            try {
                FirebaseDatabase.getInstance("https://chat-4e1d0-default-rtdb.asia-southeast1.firebasedatabase.app")
            } catch (ex: Exception) {
                Log.e("DATABASE", "Failed to get default database or URL database: ${ex.message}")
                throw ex
            }
        }
    }

    init {
        ChatPreferences.load(getApplication())
        checkFirebaseConfiguration()
        // Both listeners call FirebaseFirestore.getInstance() unguarded: without a Firebase
        // config that throws and would kill the ViewModel (and the launch) — offline mode
        // must keep running instead.
        runCatching { listenFlagshipControl() }
            .onFailure { Log.e("ChatViewModel", "Flagship config listener unavailable (offline mode)", it) }
        runCatching { listenStorageRoutingConfig() }
            .onFailure { Log.e("ChatViewModel", "Storage config listener unavailable (offline mode)", it) }
        registerNetworkCallback(application)
        // v7 wiring: once the Storage Worker URL is known, restore any
        // resumable upload that was interrupted by a process kill as PAUSED
        // (nothing auto-restarts without the user — see docs/UPLOADS-V7.md).
        viewModelScope.launch {
            _storageRoutingConfig.first { it.storageWorkerUrl.isNotBlank() }
            runCatching { resumableManager()?.restoreInterruptedUploads() }
        }
    }

    private fun registerNetworkCallback(context: Context) {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (cm != null) {
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            try {
                networkCallback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
                val callback = object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        setNetworkStatus(true)
                        viewModelScope.launch(Dispatchers.Main) {
                            kotlinx.coroutines.delay(1_500)
                            autoResendAfterReconnect()
                        }
                    }
                    override fun onLost(network: Network) {
                        setNetworkStatus(false)
                    }
                }
                cm.registerNetworkCallback(request, callback)
                networkCallback = callback
            } catch (e: Exception) {
                Log.e("NETWORK_CALLBACK", "Error registering network callback: ${e.message}")
            }
        }
    }

    /**
     * Back online: re-send messages that failed (or have been stuck "pending" for a while) and
     * retry failed media uploads, so things written offline go out automatically.
     */
    private fun autoResendAfterReconnect() {
        val me = currentFirebaseUser()?.uid ?: return
        _outgoingUploads.value.filter { it.failed }.forEach { retryOutgoingUpload(it.id) }
        val recipient = _activeRecipientUser.value ?: return
        val states = _messageDeliveryStates.value
        val now = System.currentTimeMillis()
        _chatMessagesState.value
            .filter { it.senderId == me }
            .filter { msg ->
                val st = states[msg.messageId]
                st == "failed" || (st == "pending" && now - msg.timestamp > 15_000L)
            }
            .take(30)
            .forEach { retryMessage(recipient, it) }
    }

    fun selectRecipient(user: User?) {
        _activeRecipientUser.value = user
        if (user != null) {
            val currentUid = currentFirebaseUser()?.uid
            if (currentUid != null) {
                getDatabaseInstance().getReference("unread_counts")
                    .child(currentUid).child(user.uid).setValue(0)
            }
            ensureChatListening(user.uid)
            startListeningToChatTheme()
        } else {
            stopListeningToChat()
            stopListeningToTyping()
        }
    }

    fun updatePresenceWorkerUrl(url: String, onComplete: (Boolean, String) -> Unit = { _, _ -> }) {
        if (!isCurrentAdmin()) {
            onComplete(false, "Admin access required")
            return
        }
        val cleanUrl = url.trim().trimEnd('/')
        val parsed = runCatching { Uri.parse(cleanUrl) }.getOrNull()
        if (!cleanUrl.startsWith("https://", ignoreCase = true) || parsed?.host.isNullOrBlank()) {
            _presenceWorkerHealth.value = PresenceWorkerHealth(message = "Enter a valid HTTPS presence API URL")
            onComplete(false, "Enter a valid HTTPS presence API URL")
            return
        }
        getDatabaseInstance().getReference("config").child("app_settings")
            .updateChildren(mapOf("presenceWorkerUrl" to cleanUrl))
            .addOnSuccessListener {
                _presenceWorkerUrl.value = cleanUrl
                sharedPrefs.edit().putString("presence_worker_url", cleanUrl).apply()
                _presenceDashboard.value = PresenceDashboard(message = "Presence API URL saved. Refresh the user list to load presence.")
                onComplete(true, "Presence API URL saved")
                testPresenceWorker(cleanUrl)
            }
            .addOnFailureListener { error ->
                _presenceWorkerHealth.value = PresenceWorkerHealth(message = "Could not save presence API URL: ${error.localizedMessage}")
                onComplete(false, error.localizedMessage ?: "Could not save Worker URL")
            }
    }

    fun testPresenceWorker(url: String = _presenceWorkerUrl.value) {
        val cleanUrl = url.trim().trimEnd('/')
        if (!cleanUrl.startsWith("https://", ignoreCase = true) || runCatching { Uri.parse(cleanUrl).host.isNullOrBlank() }.getOrDefault(true)) {
            _presenceWorkerHealth.value = PresenceWorkerHealth(message = "Enter a valid HTTPS presence API URL")
            return
        }
        _presenceWorkerHealth.value = PresenceWorkerHealth(checking = true, message = "Checking presence API…")
        val request = Request.Builder().url("$cleanUrl/health").get().build()
        OkHttpClient.Builder().callTimeout(12, TimeUnit.SECONDS).build()
            .newCall(request).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    _presenceWorkerHealth.value = PresenceWorkerHealth(message = "Presence API unreachable: ${e.localizedMessage}")
                }
                override fun onResponse(call: Call, response: Response) {
                    response.use {
                        val json = try { JSONObject(it.body?.string().orEmpty()) } catch (_: Exception) { JSONObject() }
                        val ready = it.isSuccessful && json.optBoolean("ok", false)
                        _presenceWorkerHealth.value = PresenceWorkerHealth(
                            configured = ready,
                            message = when {
                                ready && json.optString("platform") == "supabase-edge-function" && !json.optBoolean("cronSecretConfigured", true) ->
                                    "Edge Function is ready, but PRESENCE_CRON_SECRET is missing · the five-minute Supabase Cron cannot call it yet"
                                ready && json.optString("platform") == "supabase-edge-function" ->
                                    "Supabase Edge Function is ready · keep exactly one five-minute Supabase Cron active"
                                ready -> "Presence API is ready · confirm that exactly one five-minute Cron is active"
                                else -> json.optString("error", "Presence API is reachable but its service-account secret is not configured")
                            },
                            version = json.optString("version")
                        )
                    }
                }
            })
    }

    fun loadPresenceUsers(query: String = "", cursor: String? = null) {
        if (!isCurrentAdmin()) {
            _presenceDashboard.value = _presenceDashboard.value.copy(checking = false, message = "Admin access required")
            return
        }
        val baseUrl = _presenceWorkerUrl.value.trimEnd('/')
        if (baseUrl.isBlank()) {
            _presenceDashboard.value = PresenceDashboard(message = "Save a presence API URL first")
            return
        }
        val authUser = currentFirebaseUser()
        if (authUser == null) {
            _presenceDashboard.value = _presenceDashboard.value.copy(checking = false, message = "Sign in as admin to view users")
            return
        }
        val normalizedQuery = query.trim().take(100)
        val previous = _presenceDashboard.value
        _presenceDashboard.value = previous.copy(
            checking = true,
            message = if (cursor == null) "Loading Firebase user presence…" else "Loading more users…",
            query = normalizedQuery
        )
        authUser.getIdToken(false).addOnSuccessListener { tokenResult ->
            val idToken = tokenResult.token
            if (idToken.isNullOrBlank()) {
                _presenceDashboard.value = _presenceDashboard.value.copy(checking = false, message = "Could not create admin session token")
                return@addOnSuccessListener
            }
            val cursorParam = Uri.encode(cursor ?: "0")
            val queryParam = Uri.encode(normalizedQuery)
            val endpoint = "$baseUrl/admin/users?limit=50&cursor=$cursorParam&q=$queryParam"
            val request = Request.Builder().url(endpoint).header("Authorization", "Bearer $idToken").get().build()
            OkHttpClient.Builder().callTimeout(25, TimeUnit.SECONDS).build()
                .newCall(request).enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        _presenceDashboard.value = _presenceDashboard.value.copy(checking = false, message = "Could not load presence list: ${e.localizedMessage}")
                    }
                    override fun onResponse(call: Call, response: Response) {
                        response.use {
                            val body = it.body?.string().orEmpty()
                            val json = try { JSONObject(body) } catch (_: Exception) { JSONObject() }
                            if (!it.isSuccessful || !json.optBoolean("ok", false)) {
                                _presenceDashboard.value = _presenceDashboard.value.copy(
                                    checking = false,
                                    message = json.optString("error", "Presence request failed (${it.code})")
                                )
                                return
                            }
                            val resultUsers = json.optJSONArray("users") ?: JSONArray()
                            val users = (0 until resultUsers.length()).mapNotNull { index ->
                                val item = resultUsers.optJSONObject(index) ?: return@mapNotNull null
                                PresenceMonitorUser(
                                    uid = item.optString("uid"),
                                    name = item.optString("name", "Convo Chat user"),
                                    username = item.optString("username"),
                                    status = item.optString("status", "offline"),
                                    lastActive = item.optLong("lastActive"),
                                    lastProbeReceivedAt = item.optLong("lastProbeReceivedAt"),
                                    hasFcmToken = item.optBoolean("hasFcmToken")
                                )
                            }
                            val nextCursor = json.opt("nextCursor")
                                ?.takeUnless { value -> value == JSONObject.NULL || value.toString().isBlank() }
                                ?.toString()
                            val append = cursor != null && previous.query == normalizedQuery
                            val mergedUsers = if (append) previous.users + users else users
                            _presenceDashboard.value = PresenceDashboard(
                                checking = false,
                                message = "Presence list updated",
                                totalUsers = json.optInt("totalUsers"),
                                activeUsers = json.optInt("activeUsers"),
                                foregroundUsers = json.optInt("foregroundUsers"),
                                reachableUsers = json.optInt("reachableUsers"),
                                registeredDevices = json.optInt("registeredDevices"),
                                lastProbeAt = json.optLong("lastProbeAt"),
                                users = mergedUsers.distinctBy { user -> user.uid },
                                nextCursor = nextCursor,
                                query = normalizedQuery
                            )
                        }
                    }
                })
        }.addOnFailureListener { error ->
            _presenceDashboard.value = _presenceDashboard.value.copy(checking = false, message = "Admin token error: ${error.localizedMessage}")
        }
    }

    fun updateWebhookUrl(url: String) {
        val clean = WorkerRouter.normalizePrimary(url)
        _webhookUrl.value = clean
        sharedPrefs.edit().putString("webhook_url", clean).apply()

        try {
            getDatabaseInstance().getReference("config")
                .child("app_settings")
                .updateChildren(mapOf("webhookUrl" to clean, "workerUrl" to clean))
                .addOnSuccessListener {
                    Log.d("RTDB_CONFIG", "Successfully saved webhook URL to RTDB")
                }
                .addOnFailureListener { e ->
                    Log.e("RTDB_CONFIG", "Failed to save webhook URL to RTDB: ${e.message}")
                }
        } catch (e: Exception) {
            Log.e("RTDB_CONFIG", "Error updating global config in RTDB: ${e.message}")
        }
        testFcmGateway(clean)
    }

    fun testFcmGateway(url: String = _webhookUrl.value) {
        if (!url.startsWith("https://")) {
            _gatewayHealth.value = GatewayHealth(message = "A valid HTTPS Worker URL is required")
            return
        }
        _gatewayHealth.value = GatewayHealth(checking = true, message = "Checking gateway…")
        val request = Request.Builder().url(url).get().build()
        OkHttpClient.Builder().callTimeout(12, TimeUnit.SECONDS).build()
            .newCall(request).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    _gatewayHealth.value = GatewayHealth(message = "Gateway unreachable: ${e.localizedMessage}")
                }
                override fun onResponse(call: Call, response: Response) {
                    response.use {
                        val body = it.body?.string().orEmpty()
                        val json = try { JSONObject(body) } catch (_: Exception) { JSONObject() }
                        val configured = it.isSuccessful && json.optBoolean("serviceAccountConfigured", false)
                        _gatewayHealth.value = GatewayHealth(
                            configured = configured,
                            message = when {
                                configured -> "Direct FCM gateway is ready"
                                it.code == 405 -> "Worker is online but outdated—deploy the new worker file"
                                else -> json.optString("error", "Worker secret is missing or invalid")
                            },
                            projectId = json.optString("projectId"),
                            version = json.optString("version"),
                            r2Configured = json.optBoolean("r2Configured"),
                            turnConfigured = json.optBoolean("turnConfigured"),
                            sfuConfigured = json.optBoolean("sfuConfigured")
                        )
                    }
                }
            })
    }

    fun startAudioCall(recipient: User, onReady: (String) -> Unit) = startCall(recipient, false, onReady)
    fun startVideoCall(recipient: User, onReady: (String) -> Unit) = startCall(recipient, true, onReady)

    fun endCall(recipient: User, callId: String) {
        CallEngine.end()
        val caller = getCurrentUserOrFallback() ?: return
        withUserFcmToken(recipient.uid, recipient.fcmToken) { token ->
            triggerFcmGatewayNotification(
                gatewayUrl = routed("calls"), targetToken = token,
                senderName = caller.name, messageBody = "Call ended",
                senderId = caller.uid, senderProfileUrl = caller.profileImageUrl,
                notificationType = "call_cancelled", targetId = callId
            )
        }
    }

    private fun startCall(recipient: User, video: Boolean, onReady: (String) -> Unit) {
        val caller = getCurrentUserOrFallback() ?: return
        // A pending message request blocks calls too, wherever the call is started from —
        // unless one side is the admin (Phase B, plan §3: admin chats need no request).
        if (recipient.uid in _pendingMessageRequestRecipients.value && !isAdminBypass(recipient)) {
            android.widget.Toast.makeText(getApplication(), "${recipient.name.ifBlank { "This person" }} has not accepted your message request yet", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        try {
        CallEngine.startOutgoing(getApplication(), recipient.uid, recipient.name, recipient.profileImageUrl, video = video) { callId ->
            withUserFcmToken(recipient.uid, recipient.fcmToken) { token ->
                triggerFcmGatewayNotification(
                    gatewayUrl = routed("calls"),
                    targetToken = token,
                    senderName = caller.name,
                    messageBody = if (video) "Incoming Convo Chat video call" else "Incoming Convo Chat audio call",
                    senderId = caller.uid,
                    senderProfileUrl = caller.profileImageUrl,
                    notificationType = if (video) "incoming_video_call" else "incoming_call",
                    targetId = callId
                )
            }
            val chatId = listOf(caller.uid, recipient.uid).sorted().joinToString("_")
            val historyMessage = Message(
                messageId = "call_$callId", senderId = caller.uid, senderName = caller.name,
                senderUsername = caller.username, text = if (video) "Convo Chat video call" else "Convo Chat audio call",
                timestamp = System.currentTimeMillis(), deliveredToRecipient = false
            )
            getDatabaseInstance().getReference("chats").child(chatId).child("messages")
                .child(historyMessage.messageId).setValue(historyMessage)
            viewModelScope.launch(Dispatchers.IO) {
                cacheDao.insertMessage(CachedMessage.fromMessage(historyMessage, chatId))
            }
            onReady(callId)
            // Second delivery path for people who have the app open: a realtime signal that does
            // not depend on push delivery at all (pushes are sometimes delayed by the phone).
            runCatching {
                getDatabaseInstance().getReference("notifications").child(recipient.uid).setValue(
                    mapOf(
                        "senderId" to caller.uid, "senderName" to caller.name, "senderImage" to caller.profileImageUrl,
                        "text" to (if (video) "Incoming video call" else "Incoming audio call"), "timestamp" to System.currentTimeMillis(),
                        "type" to "incoming_call", "callId" to callId, "video" to video
                    )
                )
            }
            // Push retry: if the phone has not reported "ringing" after a few seconds, send the push
            // again with a freshly loaded device token (the cached one may be out of date).
            viewModelScope.launch {
                for (attempt in 1..2) {
                    kotlinx.coroutines.delay(if (attempt == 1) 5_000 else 7_000)
                    val state = CallEngine.state.value
                    if (state.callId != callId || state.status != "calling") break
                    withUserFcmToken(recipient.uid) { token ->
                        triggerFcmGatewayNotification(
                            gatewayUrl = routed("calls"), targetToken = token, senderName = caller.name,
                            messageBody = if (video) "Incoming Convo Chat video call" else "Incoming Convo Chat audio call",
                            senderId = caller.uid, senderProfileUrl = caller.profileImageUrl,
                            notificationType = if (video) "incoming_video_call" else "incoming_call", targetId = callId
                        )
                    }
                }
            }
            viewModelScope.launch {
                kotlinx.coroutines.delay(30_000)
                if (CallEngine.state.value.callId == callId && CallEngine.state.value.status == "ringing") {
                    CallEngine.timeout()
                }
            }
        }
        } catch (error: Throwable) {
            Log.e("CALL_ENGINE", "Call launch failed", error)
            CallEngine.reportFailure("Could not start call: ${error.message ?: error.javaClass.simpleName}")
        }
    }

    /** Generates an image through the authenticated Worker; OVH credentials never enter this app. */
    fun generateAssistantImage(prompt: String, onResult: (File?, String) -> Unit) {
        val user = currentFirebaseUser() ?: return onResult(null, "Please sign in again.")
        val cleanPrompt = prompt.trim().take(1200)
        if (cleanPrompt.isBlank()) return onResult(null, "Describe the image first.")
        if (!PrivacyPreferences.settings.value.allowAiProcessing) return onResult(null, "AI processing is disabled in Privacy & Security.")
        if (!_flagshipConfig.value.assistantEnabled) return onResult(null, "AI features are currently disabled by the admin.")
        user.getIdToken(false).addOnSuccessListener { tokenResult ->
            val token = tokenResult.token ?: return@addOnSuccessListener onResult(null, "Could not authenticate image request.")
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    val payload = JSONObject().put("prompt", cleanPrompt)
                    val client = OkHttpClient.Builder().callTimeout(120, TimeUnit.SECONDS).build()
                    executeRouted("ai", client) { base ->
                        Request.Builder().url("$base/ai/image")
                            .header("Authorization", "Bearer $token")
                            .post(payload.toString().toRequestBody("application/json".toMediaTypeOrNull())).build()
                    }.use { response ->
                        val body = response.body
                        if (!response.isSuccessful) {
                            val detail = body?.string().orEmpty()
                            val message = runCatching { JSONObject(detail).optString("error") }.getOrNull()
                                ?.takeIf { it.isNotBlank() } ?: "Image generation failed (${response.code})"
                            return@use withContext(Dispatchers.Main) { onResult(null, message) }
                        }
                        val bytes = body?.bytes() ?: byteArrayOf()
                        if (bytes.isEmpty()) return@use withContext(Dispatchers.Main) { onResult(null, "The image provider returned an empty response.") }
                        if (bytes.size > 20 * 1024 * 1024) return@use withContext(Dispatchers.Main) { onResult(null, "Generated image is too large to display safely.") }
                        val extension = when {
                            response.header("Content-Type").orEmpty().contains("png", true) -> "png"
                            response.header("Content-Type").orEmpty().contains("jpeg", true) -> "jpg"
                            bytes.size >= 8 && bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() -> "png"
                            bytes.size >= 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() -> "jpg"
                            else -> "img"
                        }
                        val dir = File(getApplication<Application>().cacheDir, "assistant_images").apply { mkdirs() }
                        val file = File(dir, "generated_${System.currentTimeMillis()}.$extension")
                        file.writeBytes(bytes)
                        withContext(Dispatchers.Main) { onResult(file, "") }
                    }
                } catch (error: Throwable) {
                    withContext(Dispatchers.Main) { onResult(null, error.localizedMessage ?: "Image generation connection failed") }
                }
            }
        }.addOnFailureListener { onResult(null, it.localizedMessage ?: "Image authentication failed") }
    }

    fun askAssistant(prompt: String, memory: List<String>, onResult: (String) -> Unit) {
        val user = currentFirebaseUser() ?: return onResult("Please sign in again.")
        if (!PrivacyPreferences.settings.value.allowAiProcessing) return onResult("AI processing is disabled in Privacy & Security. Enable it before sending private chat content to the assistant.")
        if (!_flagshipConfig.value.assistantEnabled) return onResult("Assistant is currently disabled by the admin.")
        user.getIdToken(false).addOnSuccessListener { tokenResult ->
            val token = tokenResult.token ?: return@addOnSuccessListener onResult("Could not authenticate assistant.")
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    val payload = JSONObject().apply {
                        put("message", prompt.take(4000))
                        // No model here: the Worker always uses the model chosen on the admin AI providers page.
                        put("aiv", AiPublicInfo.info.value.version)
                        put("systemPrompt", _flagshipConfig.value.aiSystemPrompt.take(2000))
                        put("memory", JSONArray(memory.takeLast(24)))
                        put("humanStyle", _flagshipConfig.value.aiHumanStyle)
                    }
                    executeRouted("ai", OkHttpClient.Builder().callTimeout(90, TimeUnit.SECONDS).build()) { base ->
                        Request.Builder().url("$base/ai/chat")
                            .header("Authorization", "Bearer $token")
                            .post(payload.toString().toRequestBody("application/json".toMediaTypeOrNull())).build()
                    }.use { response ->
                        val body = response.body?.string().orEmpty()
                        val text = if (response.isSuccessful) JSONObject(body).optString("reply")
                        else JSONObject(body.ifBlank { "{}" }).optString("error", "Assistant unavailable (${response.code})")
                        withContext(Dispatchers.Main) { onResult(text.ifBlank { "I could not generate a response." }) }
                    }
                } catch (error: Throwable) {
                    withContext(Dispatchers.Main) { onResult(error.localizedMessage ?: "Assistant connection failed") }
                }
            }
        }.addOnFailureListener { onResult(it.localizedMessage ?: "Assistant authentication failed") }
    }

    fun askAssistantStreaming(prompt: String, memory: List<String>, onDelta: (String) -> Unit, onDone: (String?) -> Unit) {
        val user = currentFirebaseUser() ?: return onDone("Please sign in again")
        if (!PrivacyPreferences.settings.value.allowAiProcessing) return onDone("AI processing is disabled in Privacy & Security")
        if (!_flagshipConfig.value.assistantEnabled) return onDone("Assistant is disabled")
        user.getIdToken(false).addOnSuccessListener { tokenResult ->
            val token = tokenResult.token ?: return@addOnSuccessListener onDone("Could not authenticate")
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    val payload = JSONObject().apply { put("message", prompt.take(4000)); put("aiv", AiPublicInfo.info.value.version); put("systemPrompt", _flagshipConfig.value.aiSystemPrompt.take(2000)); put("memory", JSONArray(memory.takeLast(24))); put("stream", true); put("humanStyle", _flagshipConfig.value.aiHumanStyle) }
                    executeRouted("ai", OkHttpClient.Builder().callTimeout(2, TimeUnit.MINUTES).build()) { base ->
                        Request.Builder().url("$base/ai/chat").header("Authorization", "Bearer $token").post(payload.toString().toRequestBody("application/json".toMediaTypeOrNull())).build()
                    }.use { response ->
                        if (!response.isSuccessful) {
                            val err = runCatching { JSONObject(response.body?.string().orEmpty()).optString("error") }.getOrNull().orEmpty()
                            return@use withContext(Dispatchers.Main) { onDone(err.ifBlank { "Assistant unavailable (${response.code})" }) }
                        }
                        var gotDelta = false
                        val raw = StringBuilder()
                        response.body?.charStream()?.buffered()?.useLines { seq ->
                            for (line in seq) {
                                if (line.startsWith("data:") && !line.endsWith("[DONE]")) {
                                    val delta = runCatching { JSONObject(line.removePrefix("data:").trim()).optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("delta")?.optString("content").orEmpty() }.getOrDefault("")
                                    if (delta.isNotEmpty()) { gotDelta = true; withContext(Dispatchers.Main) { onDelta(delta) } }
                                } else if (!gotDelta && raw.length < 20_000) raw.append(line)
                            }
                        }
                        // Some providers ignore stream=true and answer with one JSON body.
                        if (!gotDelta) {
                            val json = runCatching { JSONObject(raw.toString()) }.getOrNull()
                            val reply = json?.optString("reply").orEmpty().ifBlank { json?.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.optString("content").orEmpty() }
                            if (reply.isNotBlank()) withContext(Dispatchers.Main) { onDelta(reply) }
                            else return@use withContext(Dispatchers.Main) { onDone(json?.optString("error")?.ifBlank { null } ?: "The AI provider returned an empty answer") }
                        }
                        withContext(Dispatchers.Main) { onDone(null) }
                    }
                } catch (error: Throwable) { withContext(Dispatchers.Main) { onDone(error.localizedMessage ?: "Streaming failed") } }
            }
        }.addOnFailureListener { onDone(it.localizedMessage ?: "Authentication failed") }
    }

    private fun workerSecurityPost(path: String, payload: JSONObject, onResult: (Boolean, JSONObject) -> Unit) {
        val user = currentFirebaseUser() ?: return onResult(false, JSONObject().put("error", "Not signed in"))
        user.getIdToken(false).addOnSuccessListener { tokenResult ->
            val token = tokenResult.token ?: return@addOnSuccessListener onResult(false, JSONObject().put("error", "Missing token"))
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    fun build(b: String) = Request.Builder().url(b + path).header("Authorization", "Bearer $token").post(payload.toString().toRequestBody("application/json".toMediaTypeOrNull())).build()
                    val client = OkHttpClient.Builder().callTimeout(45, TimeUnit.SECONDS).build()
                    // Smart pool: random healthy worker, automatic failover to the others.
                    executeRouted("database", client, ::build).use { response ->
                        val json = com.ebchat.data.WorkerHealth.normalize(response.code, runCatching { JSONObject(response.body?.string().orEmpty()) }.getOrDefault(JSONObject()))
                        withContext(Dispatchers.Main) { onResult(response.isSuccessful && !json.optBoolean("outdatedWorker"), json) }
                    }
                } catch (e: Throwable) { withContext(Dispatchers.Main) { onResult(false, JSONObject().put("error", e.localizedMessage ?: "Request failed")) } }
            }
        }.addOnFailureListener { onResult(false, JSONObject().put("error", it.localizedMessage ?: "Authentication failed")) }
    }

    fun syncPresenceToWorker(active: Boolean = true, foreground: Boolean = true) {
        // Called from MainActivity.onStart: FirebaseAuth.getInstance() throws when
        // FirebaseApp was never initialised (no google-services.json) — offline mode
        // must skip the heartbeat instead of crashing the launch.
        if (currentFirebaseUser() == null) return
        presenceWorkerPost(
            "/presence/heartbeat",
            JSONObject().put("active", active).put("foreground", foreground)
        ) { ok, json ->
            if (!ok) Log.w("FCM_PRESENCE", "Worker heartbeat was not accepted: ${json.optString("error", "request failed")}")
        }
    }

    fun sendPresenceProbeNow(onComplete: (Boolean, String) -> Unit = { _, _ -> }) {
        if (!isCurrentAdmin()) return onComplete(false, "Admin access required")
        presenceWorkerPost("/admin/probe", JSONObject()) { ok, json ->
            val result = if (ok) "FCM accepted ${json.optInt("acceptedByFcm")} of ${json.optInt("devicesTargeted")} device sends; acceptance does not confirm receipt. Refresh later for acknowledgements."
            else json.optString("error", "Could not send presence probe")
            onComplete(ok, result)
        }
    }

    private fun presenceWorkerPost(path: String, payload: JSONObject, onResult: (Boolean, JSONObject) -> Unit) {
        val baseUrl = _presenceWorkerUrl.value.trimEnd('/')
        if (!baseUrl.startsWith("https://", ignoreCase = true) || runCatching { Uri.parse(baseUrl).host.isNullOrBlank() }.getOrDefault(true)) {
            return onResult(false, JSONObject().put("error", "Save a valid HTTPS Presence Worker URL first"))
        }
        val user = currentFirebaseUser() ?: return onResult(false, JSONObject().put("error", "Not signed in"))
        user.getIdToken(false).addOnSuccessListener { tokenResult ->
            val token = tokenResult.token ?: return@addOnSuccessListener onResult(false, JSONObject().put("error", "Missing Firebase ID token"))
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    val request = Request.Builder()
                        .url(baseUrl + path)
                        .header("Authorization", "Bearer $token")
                        .post(payload.toString().toRequestBody("application/json".toMediaTypeOrNull()))
                        .build()
                    OkHttpClient.Builder().callTimeout(45, TimeUnit.SECONDS).build().newCall(request).execute().use { response ->
                        val json = runCatching { JSONObject(response.body?.string().orEmpty()) }.getOrDefault(JSONObject())
                        withContext(Dispatchers.Main) { onResult(response.isSuccessful && json.optBoolean("ok", response.isSuccessful), json) }
                    }
                } catch (error: Throwable) {
                    withContext(Dispatchers.Main) { onResult(false, JSONObject().put("error", error.localizedMessage ?: "Presence Worker request failed")) }
                }
            }
        }.addOnFailureListener { error -> onResult(false, JSONObject().put("error", error.localizedMessage ?: "Authentication failed")) }
    }

    fun registerDeviceSession() {
        val authUid = currentFirebaseUser()?.uid ?: return
        // Lets the admin see which Convo version every user runs (Admin → Users).
        FirebaseFirestore.getInstance().collection("users").document(authUid).update(mapOf(
            "appVersion" to BuildConfig.VERSION_NAME, "appVersionCode" to BuildConfig.VERSION_CODE.toLong(),
            "appVersionAt" to System.currentTimeMillis(), "deviceModel" to "${Build.MANUFACTURER} ${Build.MODEL}".take(80),
            "androidVersion" to "Android ${Build.VERSION.RELEASE}"
        ))
        val prefs = getApplication<Application>().getSharedPreferences("convo_device_session", Context.MODE_PRIVATE)
        val id = prefs.getString("id", null) ?: UUID.randomUUID().toString().also { prefs.edit().putString("id", it).putLong("firstSeen", System.currentTimeMillis()).apply() }
        val localSession = DeviceSession(id, "${Build.MANUFACTURER} ${Build.MODEL}", "Android ${Build.VERSION.RELEASE}", BuildConfig.VERSION_NAME, prefs.getLong("firstSeen", System.currentTimeMillis()), System.currentTimeMillis(), true, "Protected", "Waiting for secure sync")
        if (_deviceSessions.value.none { it.sessionId == id }) _deviceSessions.value = listOf(localSession) + _deviceSessions.value
        com.google.firebase.messaging.FirebaseMessaging.getInstance().token.addOnCompleteListener { fcmTask -> val fcm = if (fcmTask.isSuccessful) fcmTask.result.orEmpty() else ""
        workerSecurityPost("/sessions/register", JSONObject().put("sessionId", id).put("fcmToken", fcm).put("deviceName", "${Build.MANUFACTURER} ${Build.MODEL}").put("androidVersion", "Android ${Build.VERSION.RELEASE}").put("appVersion", BuildConfig.VERSION_NAME).put("firstSeenAt", prefs.getLong("firstSeen", System.currentTimeMillis()))) { ok, _ -> if (ok) refreshDeviceSessions() } }
    }

    fun refreshDeviceSessions() = workerSecurityPost("/sessions/list", JSONObject()) { ok, json ->
        if (!ok) return@workerSecurityPost
        val array = json.optJSONArray("sessions") ?: JSONArray()
        _deviceSessions.value = (0 until array.length()).map { i -> array.optJSONObject(i) ?: JSONObject() }.map { item -> DeviceSession(item.optString("sessionId"), item.optString("deviceName", "Android device"), item.optString("androidVersion"), item.optString("appVersion"), item.optLong("firstSeenAt"), item.optLong("lastSeenAt"), item.optBoolean("active", true), item.optString("maskedIp"), item.optString("city", "Unknown"), item.optString("region"), item.optString("country"), item.optDouble("latitude"), item.optDouble("longitude")) }
    }

    fun deleteDeviceSession(sessionId: String, onComplete: (Boolean, String) -> Unit = { _, _ -> }) {
        if (sessionId.isBlank()) return onComplete(false, "Invalid device session")
        workerSecurityPost("/sessions/delete", JSONObject().put("sessionId", sessionId)) { ok, json ->
            if (ok) _deviceSessions.value = _deviceSessions.value.filterNot { it.sessionId == sessionId }
            onComplete(ok, if (ok) "Device history deleted" else json.optString("error", "Could not delete device history"))
        }
    }

    fun clearDeviceSessions(onComplete: (Boolean, String) -> Unit = { _, _ -> }) {
        workerSecurityPost("/sessions/clear", JSONObject()) { ok, json ->
            if (ok) _deviceSessions.value = emptyList()
            onComplete(ok, if (ok) "All device history deleted from the database" else json.optString("error", "Could not clear device history"))
        }
    }

    fun logoutAllDevices(onComplete: (Boolean, String) -> Unit) = workerSecurityPost("/sessions/revoke-all", JSONObject()) { ok, json ->
        if (!ok && json.optBoolean("outdatedWorker")) {
            // Outdated Worker: fall back to the app-level sign-out signal every device listens to.
            val uid = currentFirebaseUser()?.uid
            if (uid != null) {
                FirebaseFirestore.getInstance().collection("users").document(uid).update("forceLogoutAt", System.currentTimeMillis())
                    .addOnSuccessListener { onComplete(true, "Signed out on every device"); logout {} }
                    .addOnFailureListener { onComplete(false, json.optString("error")) }
                return@workerSecurityPost
            }
        }
        onComplete(ok, if (ok) "All device sessions revoked" else json.optString("error", "Could not revoke sessions"))
        if (ok) logout {}
    }

    fun submitUserReport(targetUid: String, category: String, description: String, onComplete: (Boolean, String) -> Unit) = workerSecurityPost("/reports/create", JSONObject().put("targetUid", targetUid).put("category", category).put("description", description)) { ok, json -> onComplete(ok, if (ok) "Report sent to ADMIN RAKIB" else json.optString("error", "Report failed")) }

    fun loadAdminReports() = workerSecurityPost("/admin/reports/list", JSONObject()) { ok, json ->
        if (!ok) return@workerSecurityPost
        val a = json.optJSONArray("reports") ?: JSONArray(); _adminReports.value = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { UserReport(it.optString("id"), it.optString("reporterId"), it.optString("reporterEmail"), it.optString("targetUid"), it.optString("category"), it.optString("description"), it.optString("status", "pending"), it.optLong("createdAt")) }
    }

    fun setUserBanned(uid: String, banned: Boolean, reason: String = "", onComplete: (Boolean, String) -> Unit) = workerSecurityPost(if (banned) "/admin/user/ban" else "/admin/user/unban", JSONObject().put("uid", uid).put("reason", reason)) { ok, json ->
        if (!ok && json.optBoolean("outdatedWorker") && isCurrentAdmin()) {
            val now = System.currentTimeMillis()
            val fields: Map<String, Any> = if (banned) mapOf("banned" to true, "banReason" to reason.take(500), "bannedAt" to now, "forceLogoutAt" to now) else mapOf("banned" to false, "bannedAt" to 0L)
            FirebaseFirestore.getInstance().collection("users").document(uid).update(fields)
                .addOnSuccessListener { onComplete(true, if (banned) "Account banned (app-level)" else "Account restored") }
                .addOnFailureListener { onComplete(false, json.optString("error")) }
            return@workerSecurityPost
        }
        onComplete(ok, if (ok) if (banned) "Account banned" else "Account restored" else json.optString("error", "Action failed"))
    }

    fun sendAdminTestNotification() {
        val admin = getCurrentUserOrFallback() ?: run {
            _gatewayHealth.value = GatewayHealth(message = "Admin session is not authenticated")
            return
        }
        withUserFcmToken(admin.uid, admin.fcmToken) { token ->
            triggerFcmGatewayNotification(
                gatewayUrl = routed("push"),
                targetToken = token,
                senderName = "Convo Chat Diagnostics",
                messageBody = "Direct FCM gateway test completed successfully",
                senderId = admin.uid,
                senderProfileUrl = admin.profileImageUrl,
                notificationType = "gateway_test",
                targetId = "test_${System.currentTimeMillis()}"
            )
        }
    }

    private fun listenStorageRoutingConfig() {
        // Phase F (plan §1.3): without Firebase config getInstance() throws;
        // an unconfigured build must stay offline, not crash in init.
        try {
        storageConfigListener?.remove()
        storageConfigListener = FirebaseFirestore.getInstance().collection("app_config").document("storage")
            .addSnapshotListener { document, error ->
                if (error != null) {
                    Log.w("STORAGE_CONFIG", "Storage config listener failed: ${error.message}")
                } else if (document != null && document.exists()) {
                    document.toObject(StorageRoutingConfig::class.java)?.let { remote ->
                        val normalized = remote.copy(
                            provider = if (remote.provider.equals("supabase", true)) "supabase" else "legacy",
                            supabaseUrl = remote.supabaseUrl.trim().trimEnd('/'),
                            storageWorkerUrl = remote.storageWorkerUrl.trim().trimEnd('/'),
                            bucketAvatars = remote.bucketAvatars.trim().lowercase(),
                            bucketChatImages = remote.bucketChatImages.trim().lowercase(),
                            bucketVoiceNotes = remote.bucketVoiceNotes.trim().lowercase(),
                            bucketPosts = remote.bucketPosts.trim().lowercase(),
                            bucketReels = remote.bucketReels.trim().lowercase(),
                            bucketThumbnails = remote.bucketThumbnails.trim().lowercase(),
                            bucketUpdates = remote.bucketUpdates.trim().lowercase()
                        )
                        if (normalized.updatedAt > _storageRoutingConfig.value.updatedAt) {
                            _storageSetupHealth.value = StorageSetupHealth(
                                message = if (normalized.provider == "supabase") "Storage settings changed; run Save + test to verify the new project and buckets" else "Supabase routing is off; the existing mixed storage route is active"
                            )
                        }
                        _storageRoutingConfig.value = normalized
                    }
                } else if (document != null) {
                    _storageRoutingConfig.value = StorageRoutingConfig()
                    _storageSetupHealth.value = StorageSetupHealth(message = "No saved storage settings; existing mixed storage route is active")
                }
            }
        } catch (e: Exception) {
            Log.w("STORAGE_CONFIG", "Firebase not configured — storage routing unavailable: ${e.message}")
        }
    }

    fun saveStorageRoutingConfig(
        provider: String,
        supabaseUrl: String,
        storageWorkerUrl: String,
        autoCreateBuckets: Boolean = true,
        bucketAvatars: String = "avatars",
        bucketChatImages: String = "chat_images",
        bucketVoiceNotes: String = "voice_notes",
        bucketPosts: String = "posts",
        bucketReels: String = "reels",
        bucketThumbnails: String = "thumbnails",
        bucketUpdates: String = "updates",
        onComplete: (Boolean, String) -> Unit
    ) {
        val admin = currentFirebaseUser()
        if (admin == null || !AdminAccess.isAdmin(admin)) {
            return onComplete(false, "Admin account required")
        }
        val normalizedProvider = if (provider.equals("supabase", true)) "supabase" else "legacy"
        val cleanSupabase = supabaseUrl.trim().trimEnd('/')
        val cleanWorker = storageWorkerUrl.trim().trimEnd('/')
        val bucketNames = listOf(bucketAvatars, bucketChatImages, bucketVoiceNotes, bucketPosts, bucketReels, bucketThumbnails, bucketUpdates)
            .map { it.trim().lowercase() }
        val bucketIdPattern = Regex("^[a-z0-9][a-z0-9_-]{1,62}$")
        if (normalizedProvider == "supabase") {
            val projectUri = runCatching { Uri.parse(cleanSupabase) }.getOrNull()
            val projectAuthority = cleanSupabase.substringAfter("://", "").substringBefore('/')
            if (projectUri?.scheme != "https" || projectUri.host.isNullOrBlank() || !projectUri.query.isNullOrBlank() || !projectUri.fragment.isNullOrBlank() || projectAuthority.contains('@')) {
                return onComplete(false, "Enter a valid HTTPS Supabase API base URL. Custom domains and path prefixes are allowed; omit query strings and fragments.")
            }
            val workerUri = runCatching { Uri.parse(cleanWorker) }.getOrNull()
            val workerAuthority = cleanWorker.substringAfter("://", "").substringBefore('/')
            if (workerUri?.scheme != "https" || workerUri.host.isNullOrBlank() || !workerUri.query.isNullOrBlank() || !workerUri.fragment.isNullOrBlank() || workerAuthority.contains('@')) {
                return onComplete(false, "Enter a valid HTTPS Storage Worker base URL. Custom domains and path prefixes are allowed.")
            }
            if (bucketNames.any { !bucketIdPattern.matches(it) }) {
                return onComplete(false, "Bucket IDs must be 2–63 lowercase letters, digits, underscores, or hyphens, and start with a letter or digit")
            }
            if (bucketNames.distinct().size != bucketNames.size) {
                return onComplete(false, "Each storage category must use a unique bucket ID")
            }
        }
        val config = StorageRoutingConfig(
            provider = normalizedProvider,
            supabaseUrl = cleanSupabase,
            storageWorkerUrl = cleanWorker,
            bucketAvatars = bucketNames[0],
            bucketChatImages = bucketNames[1],
            bucketVoiceNotes = bucketNames[2],
            bucketPosts = bucketNames[3],
            bucketReels = bucketNames[4],
            bucketThumbnails = bucketNames[5],
            bucketUpdates = bucketNames[6],
            autoCreateBuckets = autoCreateBuckets,
            updatedAt = System.currentTimeMillis(),
            updatedBy = admin.uid
        )
        FirebaseFirestore.getInstance().collection("app_config").document("storage")
            .set(config, SetOptions.merge())
            .addOnSuccessListener {
                _storageRoutingConfig.value = config
                _storageSetupHealth.value = StorageSetupHealth(
                    message = if (normalizedProvider == "supabase") "Settings saved to Firebase; tap Save + test to validate the Worker and buckets" else "Supabase is disabled; the existing mixed storage route is active"
                )
                onComplete(true, if (normalizedProvider == "supabase") "Storage settings saved. The Worker reads the new config automatically." else "Legacy storage routing restored")
            }
            .addOnFailureListener { error -> onComplete(false, error.localizedMessage ?: "Could not save storage settings") }
    }

    fun testStorageRoutingConfig(workerUrl: String, onComplete: ((Boolean, String) -> Unit)? = null) {
        val admin = currentFirebaseUser()
        if (admin == null || !AdminAccess.isAdmin(admin)) {
            val message = "Admin account required"
            _storageSetupHealth.value = StorageSetupHealth(ok = false, message = message)
            onComplete?.invoke(false, message)
            return
        }
        val cleanWorker = workerUrl.trim().trimEnd('/')
        val workerUri = runCatching { Uri.parse(cleanWorker) }.getOrNull()
        val workerAuthority = cleanWorker.substringAfter("://", "").substringBefore('/')
        if (workerUri?.scheme != "https" || workerUri.host.isNullOrBlank() || !workerUri.query.isNullOrBlank() || !workerUri.fragment.isNullOrBlank() || workerAuthority.contains('@')) {
            val message = "Enter a valid HTTPS Storage Worker base URL; custom domains and path prefixes are allowed"
            _storageSetupHealth.value = StorageSetupHealth(ok = false, message = message)
            onComplete?.invoke(false, message)
            return
        }
        _storageSetupHealth.value = StorageSetupHealth(checking = true, message = "Checking Worker, Supabase credentials, buckets, and upload permissions…")
        admin.getIdToken(false)
            .addOnSuccessListener { tokenResult ->
                val idToken = tokenResult.token
                if (idToken.isNullOrBlank()) {
                    val message = "Could not authenticate the storage test"
                    _storageSetupHealth.value = StorageSetupHealth(ok = false, message = message)
                    onComplete?.invoke(false, message)
                    return@addOnSuccessListener
                }
                val request = Request.Builder()
                    .url("$cleanWorker/admin/storage/test")
                    .header("Authorization", "Bearer $idToken")
                    .post(JSONObject().put("createMissingBuckets", _storageRoutingConfig.value.autoCreateBuckets).toString()
                        .toRequestBody("application/json".toMediaTypeOrNull()))
                    .build()
                OkHttpClient.Builder().callTimeout(90, TimeUnit.SECONDS).build().newCall(request)
                    .enqueue(object : Callback {
                        override fun onFailure(call: Call, e: IOException) {
                            val message = "Storage Worker could not be reached: ${e.localizedMessage ?: "network error"}. Check its deployed HTTPS URL and Cloudflare route."
                            _storageSetupHealth.value = StorageSetupHealth(ok = false, message = message, instructions = listOf("Deploy firechat-storage-worker.js", "Save the correct Worker URL, then test again"))
                            onComplete?.invoke(false, message)
                        }
                        override fun onResponse(call: Call, response: Response) {
                            val raw = response.body?.string().orEmpty()
                            val json = runCatching { JSONObject(raw) }.getOrElse { JSONObject() }
                            val ok = response.isSuccessful && json.optBoolean("ok", json.optBoolean("success", false))
                            val buckets = mutableListOf<String>()
                            json.optJSONArray("buckets")?.let { array ->
                                for (index in 0 until array.length()) {
                                    val item = array.optJSONObject(index) ?: continue
                                    val id = item.optString("id", "bucket")
                                    val ready = item.optBoolean("ready", item.optBoolean("write", false))
                                    val created = item.optBoolean("created", false)
                                    val message = item.optString("message")
                                    buckets += "$id: ${if (ready) if (created) "created + upload/delete OK" else "upload/delete OK" else message.ifBlank { "not ready" }}"
                                }
                            }
                            val instructions = mutableListOf<String>()
                            json.optJSONArray("instructions")?.let { array -> for (index in 0 until array.length()) array.optString(index).takeIf(String::isNotBlank)?.let(instructions::add) }
                            val projectHost = json.optString("projectHost")
                            val message = json.optString("message").ifBlank {
                                json.optString("error").ifBlank { if (ok) "Supabase storage is ready" else "Storage setup failed (HTTP ${response.code})" }
                            }
                            val state = StorageSetupHealth(
                                checking = false,
                                ok = ok,
                                message = message,
                                projectHost = projectHost,
                                bucketChecks = buckets,
                                instructions = instructions
                            )
                            _storageSetupHealth.value = state
                            onComplete?.invoke(ok, message)
                            response.close()
                        }
                    })
            }
            .addOnFailureListener { error ->
                val message = "Could not obtain an admin Firebase token: ${error.localizedMessage ?: "sign in again"}"
                _storageSetupHealth.value = StorageSetupHealth(ok = false, message = message)
                onComplete?.invoke(false, message)
            }
    }

    private fun listenFlagshipControl() {
        // Phase F (plan §1.3): without Firebase config getInstance() throws;
        // an unconfigured build must stay offline, not crash in init.
        try {
        CloudMessageStore.init(getApplication())
        AiPublicInfo.listen()
        flagshipListener?.remove()
        flagshipListener = FirebaseFirestore.getInstance().collection("app_config").document("flagship")
            .addSnapshotListener { document, error ->
                if (error != null) Log.e("FLAGSHIP", "Firestore config listener failed: ${error.message}")
                else document?.toObject(FlagshipConfig::class.java)?.let { incoming ->
                    val legacyBrand = "Fire" + "Chat"
                    val normalized = incoming.copy(
                        aiDisplayName = incoming.aiDisplayName.replace(legacyBrand, "Convo Chat"),
                        aiSystemPrompt = incoming.aiSystemPrompt.replace(legacyBrand, "Convo Chat")
                    )
                    if (normalized.updatedAt >= _flagshipConfig.value.updatedAt) { _flagshipConfig.value = normalized; AuthMethodConfig.store(getApplication(), normalized) }
                }
            }
        val ref = getDatabaseInstance().getReference("config").child("flagship")
        flagshipRtdbListener?.let { flagshipRtdbRef?.removeEventListener(it) }
        flagshipRtdbRef = ref
        flagshipRtdbListener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                snapshot.getValue(FlagshipConfig::class.java)?.let { incoming ->
                    val legacyBrand = "Fire" + "Chat"
                    val normalized = incoming.copy(
                        aiDisplayName = incoming.aiDisplayName.replace(legacyBrand, "Convo Chat"),
                        aiSystemPrompt = incoming.aiSystemPrompt.replace(legacyBrand, "Convo Chat")
                    )
                    if (normalized.updatedAt >= _flagshipConfig.value.updatedAt) { _flagshipConfig.value = normalized; AuthMethodConfig.store(getApplication(), normalized) }
                }
            }
            override fun onCancelled(error: DatabaseError) { Log.e("FLAGSHIP", "RTDB config failed: ${error.message}") }
        }.also { ref.addValueEventListener(it) }
        listenFeatureRequestsIfAdmin()
        } catch (e: Exception) {
            Log.w("FLAGSHIP", "Firebase not configured — flagship config unavailable: ${e.message}")
        }
    }

    private fun listenFeatureRequestsIfAdmin() {
        val admin = staffCan("support") || staffCan("premium")
        featureRequestListener?.remove(); featureRequestListener = null
        premiumRequestListener?.remove(); premiumRequestListener = null
        if (!admin) { _featureRequests.value = emptyList(); _premiumRequests.value = emptyList(); return }
        if (staffCan("support")) featureRequestListener = FirebaseFirestore.getInstance().collection("feature_requests")
            .addSnapshotListener { snapshot, _ ->
                _featureRequests.value = snapshot?.documents?.mapNotNull { it.toObject(FeatureRequest::class.java) }
                    ?.sortedByDescending { it.createdAt } ?: emptyList()
            }
        if (staffCan("premium")) premiumRequestListener = FirebaseFirestore.getInstance().collection("premium_requests")
            .whereEqualTo("status", "pending")
            .addSnapshotListener { snapshot, _ ->
                _premiumRequests.value = snapshot?.documents?.mapNotNull { it.toObject(PremiumRequest::class.java) }
                    ?.sortedByDescending { it.createdAt } ?: emptyList()
            }
    }

    fun submitPremiumRequest(plan: String, method: String, transactionId: String, paymentProofUrl: String = "", onComplete: (Boolean, String) -> Unit) {
        val user = getCurrentUserOrFallback() ?: return onComplete(false, "Please sign in again")
        val config = _flagshipConfig.value
        val normalizedPlan = plan.lowercase().takeIf {
            (it == "monthly" && config.premiumMonthlyEnabled) || (it == "yearly" && config.premiumYearlyEnabled) || (it == "lifetime" && config.premiumLifetimeEnabled)
        } ?: return onComplete(false, "Plan is unavailable")
        val normalizedMethod = method.lowercase().takeIf {
            (it == "bkash" && config.premiumBkashEnabled) || (it == "nagad" && config.premiumNagadEnabled) || (it == "rocket" && config.premiumRocketEnabled)
        } ?: return onComplete(false, "Payment method is unavailable")
        val cleanTx = transactionId.trim().uppercase().replace(Regex("[^A-Z0-9-]"), "").take(40)
        if (cleanTx.length < 6) return onComplete(false, "Enter a valid transaction ID")
        val amount = when (normalizedPlan) { "monthly" -> config.premiumMonthlyPrice; "yearly" -> config.premiumYearlyPrice; else -> config.premiumLifetimePrice }
        val requestKey = "${normalizedMethod}_${cleanTx}".lowercase()
        val ref = FirebaseFirestore.getInstance().collection("premium_requests").document(requestKey)
        val request = PremiumRequest(
            id = ref.id, userId = user.uid, userName = user.name,
            userEmail = currentFirebaseUser()?.email.orEmpty(), userImageUrl = user.profileImageUrl,
            plan = normalizedPlan, paymentMethod = normalizedMethod, transactionId = cleanTx,
            paymentProofUrl = paymentProofUrl.takeIf { it.startsWith("https://") }.orEmpty(),
            amount = amount, status = "pending", createdAt = System.currentTimeMillis()
        )
        FirebaseFirestore.getInstance().runTransaction { transaction ->
            if (transaction.get(ref).exists()) error("This transaction ID was already submitted")
            transaction.set(ref, request)
        }.addOnSuccessListener { onComplete(true, "Premium request submitted") }
            .addOnFailureListener { onComplete(false, it.localizedMessage ?: "Request failed") }
    }

    fun reviewPremiumRequest(request: PremiumRequest, approve: Boolean, note: String = "", onComplete: (Boolean) -> Unit = {}) {
        val admin = currentFirebaseUser() ?: return onComplete(false)
        if (!staffCan("premium")) return onComplete(false)
        val now = System.currentTimeMillis()
        val until = when (request.plan) {
            "monthly" -> now + 30L * 24 * 60 * 60 * 1000
            "yearly" -> now + 365L * 24 * 60 * 60 * 1000
            else -> Long.MAX_VALUE
        }
        val firestore = FirebaseFirestore.getInstance(); val batch = firestore.batch()
        batch.update(firestore.collection("premium_requests").document(request.id), mapOf("status" to if (approve) "approved" else "rejected", "reviewedAt" to now, "reviewedBy" to admin.uid, "adminNote" to note.take(500)))
        if (approve) batch.update(firestore.collection("users").document(request.userId), mapOf("isPremium" to true, "premiumPlan" to request.plan, "premiumUntil" to until, "premiumApprovedAt" to now))
        batch.commit().addOnSuccessListener {
            createActivityNotification(request.userId, if (approve) "premium_approved" else "premium_rejected", request.id, if (approve) "আপনার Convo Chat Premium চালু হয়েছে " else "Premium request was not approved")
            onComplete(true)
        }.addOnFailureListener { onComplete(false) }
    }

    fun grantPremiumGift(userIds: List<String>, days: Int, onComplete: (Boolean) -> Unit = {}) {
        val admin = currentFirebaseUser() ?: return onComplete(false)
        if (!staffCan("premium") || days !in 1..365 || userIds.isEmpty()) return onComplete(false)
        val now = System.currentTimeMillis(); val firestore = FirebaseFirestore.getInstance(); val batch = firestore.batch()
        userIds.distinct().take(100).forEach { uid -> batch.update(firestore.collection("users").document(uid), mapOf("isPremium" to true, "premiumPlan" to "gift", "premiumUntil" to now + days * 86_400_000L, "premiumApprovedAt" to now, "premiumSource" to "admin_gift")) }
        batch.commit().addOnSuccessListener { userIds.distinct().take(100).forEach { createActivityNotification(it, "premium_gift", "gift_$now", "ADMIN RAKIB gifted you $days days of Convo Chat Premium") }; onComplete(true) }.addOnFailureListener { onComplete(false) }
    }

    fun revokePremium(uid: String, onComplete: (Boolean) -> Unit = {}) {
        val admin = currentFirebaseUser() ?: return onComplete(false)
        if (!staffCan("premium")) return onComplete(false)
        FirebaseFirestore.getInstance().collection("users").document(uid).update(mapOf("isPremium" to false, "premiumPlan" to "", "premiumUntil" to 0L, "premiumSource" to "revoked"))
            .addOnSuccessListener { createActivityNotification(uid, "premium_revoked", uid, "Your Premium access was cancelled by ADMIN RAKIB"); onComplete(true) }.addOnFailureListener { onComplete(false) }
    }

    /** Subscribe only to the signed-in user's own note and notes of known friends. */
    fun observeFriendNotes(uids: List<String>) {
        val me = currentFirebaseUser()?.uid
        if (me.isNullOrBlank()) {
            noteListeners.values.forEach { it.remove() }
            noteListeners.clear()
            _friendNotesState.value = emptyMap()
            return
        }
        val wanted = (listOf(me) + uids).filter { it.isNotBlank() }.distinct().take(100).toSet()
        (noteListeners.keys - wanted).toList().forEach { uid ->
            noteListeners.remove(uid)?.remove()
            _friendNotesState.value = _friendNotesState.value - uid
        }
        wanted.forEach { uid ->
            if (uid in noteListeners) return@forEach
            noteListeners[uid] = FirebaseFirestore.getInstance().collection("user_notes").document(uid)
                .addSnapshotListener { doc, error ->
                    if (error != null) return@addSnapshotListener
                    val note = if (doc?.exists() == true) UserNote(
                        doc.getString("note").orEmpty().take(80), doc.getLong("noteAt") ?: 0L,
                        doc.getString("audioUrl").orEmpty(), doc.getString("audioTitle").orEmpty(), doc.getString("audioArtist").orEmpty()
                    ) else UserNote()
                    _friendNotesState.value = _friendNotesState.value + (uid to note)
                }
        }
    }

    /** Update a short-lived note stored separately so Firestore rules can enforce friend-only reads. */
    fun publishNote(text: String, audio: com.ebchat.data.AudioTrack? = null, onComplete: (Boolean) -> Unit = {}) {
        val user = currentFirebaseUser() ?: return onComplete(false)
        val clean = text.trim().take(80)
        val at = if (clean.isBlank()) 0L else System.currentTimeMillis()
        val ref = FirebaseFirestore.getInstance().collection("user_notes").document(user.uid)
        val plain = mapOf("note" to clean, "noteAt" to at)
        val sound = audio?.takeIf { clean.isNotBlank() && it.url.startsWith("http") }
        val withSound = plain + mapOf("audioUrl" to sound?.url.orEmpty().take(600), "audioTitle" to sound?.title.orEmpty().take(80), "audioArtist" to sound?.artist.orEmpty().take(80))
        fun done(saved: UserNote) { _friendNotesState.value = _friendNotesState.value + (user.uid to saved); onComplete(true) }
        // A note with a sound uses three extra fields. If the server still has the older security
        // rules (which only allow the two original fields) the note is saved without the sound.
        ref.set(withSound).addOnSuccessListener { done(UserNote(clean, at, sound?.url.orEmpty(), sound?.title.orEmpty(), sound?.artist.orEmpty())) }
            .addOnFailureListener {
                ref.set(plain).addOnSuccessListener { done(UserNote(clean, at)) }.addOnFailureListener { onComplete(false) }
            }
    }

    fun submitFeatureRequest(title: String, description: String, onComplete: (Boolean) -> Unit = {}) {
        val user = getCurrentUserOrFallback() ?: return onComplete(false)
        if (title.isBlank() || description.isBlank()) return onComplete(false)
        val ref = FirebaseFirestore.getInstance().collection("feature_requests").document()
        ref.set(FeatureRequest(ref.id, user.uid, user.name, title.trim(), description.trim(), "pending", "", System.currentTimeMillis(), System.currentTimeMillis()))
            .addOnSuccessListener { onComplete(true) }.addOnFailureListener { onComplete(false) }
    }

    fun updateFeatureRequest(requestId: String, status: String, adminNote: String = "") {
        if (!staffCan("support")) return
        val ref = FirebaseFirestore.getInstance().collection("feature_requests").document(requestId)
        ref.update(mapOf("status" to status, "adminNote" to adminNote, "updatedAt" to System.currentTimeMillis()))
            .addOnSuccessListener {
                ref.get().addOnSuccessListener { doc ->
                    createActivityNotification(doc.getString("requesterId") ?: "", "feature_request_$status", requestId, "Your feature request is now $status")
                }
            }
    }

    fun publishFlagshipConfig(config: FlagshipConfig, onComplete: (Boolean) -> Unit = {}) {
        val user = currentFirebaseUser() ?: return onComplete(false)
        if (!AdminAccess.isAdmin(user)) return onComplete(false)
        if (config.updateEnabled && !config.apkUrl.startsWith("https://")) return onComplete(false)

        val now = System.currentTimeMillis()
        // Publishing an enabled update always starts a new campaign, even when
        // the APK versionCode is intentionally unchanged. Non-admin users must
        // complete this campaign once; admins always retain emergency access.
        val published = if (config.updateEnabled) {
            config.copy(
                mandatoryUpdate = true,
                updateId = UUID.randomUUID().toString(),
                updatePublishedAt = now,
                updatedAt = now,
                updatedBy = user.uid
            )
        } else {
            config.copy(mandatoryUpdate = false, updatedAt = now, updatedBy = user.uid)
        }
        FirebaseFirestore.getInstance().collection("app_config").document("flagship")
            .set(published)
            .addOnSuccessListener {
                getDatabaseInstance().getReference("config").child("flagship").setValue(published)
                    .addOnFailureListener { Log.e("FLAGSHIP", "RTDB mirror failed: ${it.message}") }
                if (published.updateEnabled) _usersState.value.forEach { target ->
                    createActivityNotification(target.uid, "app_update", published.updateId, "Required Convo Chat ${published.versionName} update is available")
                }
                onComplete(true)
            }.addOnFailureListener { onComplete(false) }
    }

    fun updateFlagshipFields(fields: Map<String, Any>, onComplete: (Boolean) -> Unit = {}) {
        val user = currentFirebaseUser() ?: return onComplete(false)
        if (!AdminAccess.isAdmin(user)) return onComplete(false)
        val updates = fields + mapOf("updatedAt" to System.currentTimeMillis(), "updatedBy" to user.uid)
        // Sign-in methods must be readable BEFORE login: mirror them to a public doc.
        if (fields.keys.any { it in setOf("phoneAuthEnabled", "emailAuthEnabled", "defaultCountryCode") }) {
            FirebaseFirestore.getInstance().collection("app_config").document("auth_public").set(
                mapOf(
                    "phoneAuthEnabled" to (fields["phoneAuthEnabled"] ?: _flagshipConfig.value.phoneAuthEnabled),
                    "emailAuthEnabled" to (fields["emailAuthEnabled"] ?: _flagshipConfig.value.emailAuthEnabled),
                    "defaultCountryCode" to (fields["defaultCountryCode"] ?: _flagshipConfig.value.defaultCountryCode),
                    "updatedAt" to System.currentTimeMillis()
                ), com.google.firebase.firestore.SetOptions.merge()
            )
        }
        FirebaseFirestore.getInstance().collection("app_config").document("flagship").update(updates)
            .addOnSuccessListener { getDatabaseInstance().getReference("config").child("flagship").updateChildren(updates); AdminAudit.log("flagship_update", fields.entries.joinToString { "${it.key}=${it.value}" }); onComplete(true) }
            .addOnFailureListener { onComplete(false) }
    }

    private fun listenToGlobalConfig() {
        try {
            val configRef = getDatabaseInstance().getReference("config").child("app_settings")
            configRef.addValueEventListener(object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    if (snapshot.exists()) {
                        val configured = (snapshot.child("workerUrl").value as? String)
                            ?: (snapshot.child("webhookUrl").value as? String)
                        // Self-heal: a retired primary (old script name / typo'd subdomain) is replaced with
                        // the canonical new Worker, and the pool is pruned of retired / duplicate nodes so
                        // only the new primary remains.
                        val url = WorkerRouter.normalizePrimary(configured)
                        val rawNodes = WorkerRouter.parse(snapshot.child("workerPool").value)
                        val cleanNodes = WorkerRouter.cleanPool(rawNodes, url)
                        _webhookUrl.value = url
                        WorkerRouter.setPrimary(url)
                        WorkerRouter.setNodes(cleanNodes)
                        WorkerRouter.setMode(snapshot.child("workerPoolMode").value as? String)
                        sharedPrefs.edit().putString("webhook_url", url).apply()
                        val configuredPresenceUrl = snapshot.child("presenceWorkerUrl").getValue(String::class.java)
                        val presenceUrl = configuredPresenceUrl?.trim()?.trimEnd('/')
                            ?.takeIf { it.startsWith("https://", ignoreCase = true) }
                            ?: _presenceWorkerUrl.value
                        _presenceWorkerUrl.value = presenceUrl
                        if (presenceUrl.isNotBlank()) sharedPrefs.edit().putString("presence_worker_url", presenceUrl).apply()
                        // Persist the correction once (admin only — RTDB rules require the admin email).
                        // After this writes, the listener re-fires with clean data and makes no further write.
                        if (isCurrentAdmin()) {
                            val fixes = mutableMapOf<String, Any>()
                            if (configured != url) { fixes["webhookUrl"] = url; fixes["workerUrl"] = url }
                            if (cleanNodes.size != rawNodes.size) { fixes["workerPool"] = WorkerRouter.toMap(cleanNodes) }
                            if (fixes.isNotEmpty()) {
                                configRef.updateChildren(fixes)
                                Log.d("RTDB_CONFIG", "Auto-migrated worker config: primary=$url pool=${cleanNodes.size}")
                            }
                        }
                        Log.d("RTDB_CONFIG", "Loaded direct FCM gateway URL")
                    } else if (isCurrentAdmin()) {
                        configRef.setValue(mapOf("webhookUrl" to defaultWebhookUrl, "workerUrl" to defaultWebhookUrl))
                    }
                }
                override fun onCancelled(error: DatabaseError) {
                    Log.e("RTDB_CONFIG", "Listen to RTDB config failed: ${error.message}")
                }
            })
        } catch (e: Exception) {
            Log.e("RTDB_CONFIG", "Error subscribing to global RTDB config: ${e.message}")
        }
    }

    private fun checkFirebaseConfiguration() {
        try {
            val auth = FirebaseAuth.getInstance()
            listenToGlobalConfig()
            if (auth.currentUser != null) {
                val uid = auth.currentUser!!.uid
                loadCurrentUserProfile(uid)
                setupPresence(uid)
                loadAllUsers()
                listenToAllPresences()
                listenForInAppNotifications()
                registerDeviceSession()
                restoreTextBackup(uid)
            }
        } catch (e: Exception) {
            Log.e("FirebaseConfig", "Firebase initialization failed: ${e.message}")
            _isFirebaseConfigured.value = false
        }
    }

    /**
     * One-tap switch to another account saved on this phone (used by the "Switch account"
     * notification when a message or call arrives for a different saved account).
     */
    fun switchToRememberedAccount(uid: String, onResult: (Boolean) -> Unit) {
        val account = _rememberedAccounts.value.firstOrNull { it.uid == uid }
        val password = account?.takeIf { !it.provider.equals("google", ignoreCase = true) && it.email.isNotBlank() }
            ?.let { AccountCredentialVault.load(getApplication(), it.email) }
        if (account == null || password.isNullOrBlank()) { onResult(false); return }
        logout { }
        login(account.email, password, onSuccess = { onResult(true) }, onFailure = { onResult(false) })
    }

    fun login(email: String, password: String, onFailure: (() -> Unit)? = null, onSuccess: () -> Unit) {
        if (!_isFirebaseConfigured.value) {
            _authError.value = "Firebase is not configured properly."
            return
        }

        if (email.isBlank() || password.isBlank()) {
            _authError.value = "Please fill in all fields"
            return
        }

        viewModelScope.launch {
            _authLoading.value = true
            _authError.value = null
            try {
                FirebaseAuth.getInstance().signInWithEmailAndPassword(email, password)
                    .addOnSuccessListener { authResult ->
                        val uid = authResult.user?.uid ?: ""
                        AccountCredentialVault.save(getApplication(), email, password)
                        retrieveFCMTokenAndStore(uid)
                        loadCurrentUserProfile(uid)
                        setupPresence(uid)
                        loadAllUsers()
                        listenToAllPresences()
                        listenForInAppNotifications()
                        registerDeviceSession()
                        restoreTextBackup(uid)
                        _authLoading.value = false
                        onSuccess()
                    }
                    .addOnFailureListener { exception ->
                        _authError.value = exception.localizedMessage ?: "Login failed"
                        _authLoading.value = false
                        onFailure?.invoke()
                    }
            } catch (e: Exception) {
                _authError.value = e.localizedMessage ?: "Login Error"
                _authLoading.value = false
                onFailure?.invoke()
            }
        }
    }

    fun signInWithGoogleCredential(credential: AuthCredential, onSuccess: () -> Unit) {
        _authLoading.value = true
        _authError.value = null
        // FirebaseAuth.getInstance() throws IllegalStateException when FirebaseApp was
        // never configured (no google-services.json): fail honestly instead of crashing.
        val auth = runCatching { FirebaseAuth.getInstance() }.getOrNull()
        if (auth == null) {
            _authLoading.value = false
            _authError.value = "Firebase is not configured properly."
            return
        }
        auth.signInWithCredential(credential)
            .addOnSuccessListener { result ->
                val authUser = result.user
                if (authUser == null) {
                    _authLoading.value = false
                    _authError.value = "Google account could not be loaded"
                    return@addOnSuccessListener
                }
                val usernameBase = (authUser.email?.substringBefore("@") ?: authUser.displayName ?: "user")
                    .lowercase().replace("[^a-z0-9_]".toRegex(), "")
                val profile = User(
                    uid = authUser.uid,
                    name = authUser.displayName ?: usernameBase,
                    username = usernameBase,
                    profileImageUrl = authUser.photoUrl?.toString() ?: "",
                    createdAt = authUser.metadata?.creationTimestamp ?: System.currentTimeMillis()
                )
                val now = System.currentTimeMillis()
                val firstGoogleLogin = kotlin.math.abs((authUser.metadata?.lastSignInTimestamp ?: now) - (authUser.metadata?.creationTimestamp ?: 0L)) < 60_000L
                val profileValues = mutableMapOf<String, Any>(
                    "uid" to profile.uid, "name" to profile.name, "username" to profile.username,
                    "profileImageUrl" to profile.profileImageUrl, "createdAt" to profile.createdAt
                ).apply {
                    if (firstGoogleLogin) putAll(mapOf(
                        "isPremium" to true, "premiumPlan" to "trial", "premiumUntil" to now + 14L * 86_400_000L,
                        "premiumApprovedAt" to now, "premiumTrialClaimed" to true, "premiumSource" to "signup_trial"
                    ))
                }
                FirebaseFirestore.getInstance().collection("users").document(authUser.uid)
                    .set(profileValues, SetOptions.merge())
                    .addOnCompleteListener {
                        retrieveFCMTokenAndStore(authUser.uid)
                        loadCurrentUserProfile(authUser.uid)
                        setupPresence(authUser.uid)
                        loadAllUsers()
                        listenToAllPresences()
                        listenForInAppNotifications()
                        registerDeviceSession()
                        restoreTextBackup(authUser.uid)
                        _authLoading.value = false
                        onSuccess()
                    }
            }
            .addOnFailureListener {
                _authLoading.value = false
                _authError.value = it.localizedMessage ?: "Google sign-in failed"
            }
    }

    /**
     * Phone-number sign-in / sign-up (Firebase Phone Auth). A new number creates the account and
     * a profile with the same 14-day trial as e-mail sign-up; an existing number just signs in.
     */
    fun signInWithPhoneCredential(credential: com.google.firebase.auth.PhoneAuthCredential, name: String, e164: String, onSuccess: () -> Unit) {
        _authLoading.value = true
        _authError.value = null
        // FirebaseAuth.getInstance() throws IllegalStateException when FirebaseApp was
        // never configured (no google-services.json): fail honestly instead of crashing.
        val auth = runCatching { FirebaseAuth.getInstance() }.getOrNull()
        if (auth == null) {
            _authLoading.value = false
            _authError.value = "Firebase is not configured properly."
            return
        }
        auth.signInWithCredential(credential)
            .addOnSuccessListener { result ->
                val authUser = result.user
                if (authUser == null) {
                    _authLoading.value = false
                    _authError.value = "Phone sign-in returned no account"
                    return@addOnSuccessListener
                }
                val uid = authUser.uid
                val hash = com.ebchat.ui.PhoneNumbers.hash(e164.ifBlank { authUser.phoneNumber.orEmpty() })
                val users = FirebaseFirestore.getInstance().collection("users").document(uid)
                val finish: () -> Unit = {
                    retrieveFCMTokenAndStore(uid)
                    loadCurrentUserProfile(uid)
                    setupPresence(uid)
                    loadAllUsers()
                    listenToAllPresences()
                    listenForInAppNotifications()
                    registerDeviceSession()
                    restoreTextBackup(uid)
                    _authLoading.value = false
                    onSuccess()
                }
                users.get().addOnCompleteListener { task ->
                    val exists = task.isSuccessful && task.result?.exists() == true
                    if (exists) {
                        if (hash.isNotBlank()) users.set(mapOf("phoneHash" to hash), SetOptions.merge())
                        finish()
                    } else {
                        val now = System.currentTimeMillis()
                        val display = name.trim().ifBlank { "Convo user " + e164.takeLast(4) }
                        val base = display.lowercase().replace("[^a-z0-9_]".toRegex(), "").ifBlank { "user" }.take(16)
                        val newUser = User(
                            uid = uid, name = display, username = "${base}_${(1000..9999).random()}", createdAt = now,
                            isPremium = true, premiumPlan = "trial", premiumUntil = now + 14L * 86_400_000L,
                            premiumApprovedAt = now, premiumTrialClaimed = true, premiumSource = "signup_trial",
                            phoneHash = hash
                        )
                        users.set(newUser)
                            .addOnSuccessListener { _currentUserState.value = newUser; finish() }
                            .addOnFailureListener { e ->
                                _authLoading.value = false
                                _authError.value = "Failed to save profile: ${e.localizedMessage}"
                            }
                    }
                }
            }
            .addOnFailureListener { e ->
                _authLoading.value = false
                _authError.value = when {
                    e.message?.contains("invalid", true) == true && e.message?.contains("code", true) == true -> "Wrong code. Check the SMS and try again."
                    else -> e.localizedMessage ?: "Phone sign-in failed"
                }
            }
    }

    /** Stores the verified number's hash on the signed-in profile so contacts can find this account. */
    fun savePhoneHash(e164: String, onDone: (Boolean) -> Unit = {}) {
        val uid = currentFirebaseUser()?.uid ?: return onDone(false)
        val hash = com.ebchat.ui.PhoneNumbers.hash(e164)
        if (hash.isBlank()) return onDone(false)
        FirebaseFirestore.getInstance().collection("users").document(uid)
            .set(mapOf("phoneHash" to hash), SetOptions.merge())
            .addOnSuccessListener {
                _currentUserState.value = _currentUserState.value?.copy(phoneHash = hash)
                onDone(true)
            }
            .addOnFailureListener { onDone(false) }
    }

    fun clearAuthError() { _authError.value = null }

    fun signup(
        email: String,
        name: String,
        dob: String,
        password: String,
        profileImageUrl: String,
        onSuccess: () -> Unit,
        profileImageBytes: ByteArray? = null
    ) {
        if (!_isFirebaseConfigured.value) {
            _authError.value = "Firebase is not configured properly."
            return
        }
        if (email.isBlank() || name.isBlank() || dob.isBlank() || password.isBlank()) {
            _authError.value = "Please fill in all fields"
            return
        }
        if (password.length < 6) {
            _authError.value = "Password must be at least 6 characters"
            return
        }

        viewModelScope.launch {
            _authLoading.value = true
            _authError.value = null
            try {
                FirebaseAuth.getInstance().createUserWithEmailAndPassword(email, password)
                    .addOnSuccessListener { authResult ->
                        val uid = authResult.user?.uid.orEmpty()
                        if (uid.isBlank()) {
                            _authError.value = "Firebase created no user ID"
                            _authLoading.value = false
                            return@addOnSuccessListener
                        }
                        val cleanName = name.lowercase().replace("\\s".toRegex(), "")
                        val generatedUsername = "${cleanName}_${(1000..9999).random()}"
                        val createdAt = System.currentTimeMillis()
                        val persistProfile: (String) -> Unit = { finalProfileImageUrl ->
                            val newUser = User(
                                uid = uid, name = name, dob = dob, username = generatedUsername,
                                profileImageUrl = finalProfileImageUrl, createdAt = createdAt,
                                isPremium = true, premiumPlan = "trial",
                                premiumUntil = createdAt + 14L * 86_400_000L,
                                premiumApprovedAt = createdAt, premiumTrialClaimed = true,
                                premiumSource = "signup_trial"
                            )
                            FirebaseFirestore.getInstance().collection("users").document(uid)
                                .set(newUser)
                                .addOnSuccessListener {
                                    AccountCredentialVault.save(getApplication(), email, password)
                                    retrieveFCMTokenAndStore(uid)
                                    _currentUserState.value = newUser
                                    setupPresence(uid)
                                    loadAllUsers()
                                    listenToAllPresences()
                                    listenForInAppNotifications()
                                    registerDeviceSession()
                                    restoreTextBackup(uid)
                                    loadStories()
                                    loadPosts()
                                    loadGroups()
                                    listenToUnreadCounts()
                                    _authLoading.value = false
                                    onSuccess()
                                }
                                .addOnFailureListener { exception ->
                                    _authError.value = "Failed to save profile: ${exception.localizedMessage}"
                                    _authLoading.value = false
                                }
                        }

                        val pendingPhoto = profileImageBytes?.takeIf { it.isNotEmpty() }
                        if (pendingPhoto != null) {
                            uploadFileToSupabase(
                                bucket = "avatars",
                                fileName = "signup_${uid}_${System.currentTimeMillis()}.jpg",
                                fileBytes = pendingPhoto,
                                contentType = "image/jpeg",
                                onSuccess = persistProfile,
                                onFailure = { error ->
                                    Log.w("SIGNUP_PHOTO", "Profile photo upload failed; finishing signup without it: $error")
                                    persistProfile("")
                                }
                            )
                        } else {
                            persistProfile(profileImageUrl)
                        }
                    }
                    .addOnFailureListener { exception ->
                        _authError.value = exception.localizedMessage ?: "Signup failed"
                        _authLoading.value = false
                    }
            } catch (e: Exception) {
                _authError.value = e.localizedMessage ?: "Signup Error"
                _authLoading.value = false
            }
        }
    }

    fun resetPassword(email: String, onSuccess: () -> Unit, onFailure: (String) -> Unit) {
        if (email.isBlank()) {
            onFailure("Please enter your email address")
            return
        }
        viewModelScope.launch {
            try {
                FirebaseAuth.getInstance().sendPasswordResetEmail(email)
                    .addOnSuccessListener { onSuccess() }
                    .addOnFailureListener { e -> onFailure(e.localizedMessage ?: "Failed to send reset link") }
            } catch (e: Exception) {
                onFailure(e.localizedMessage ?: "Error sending reset link")
            }
        }
    }

    fun logout(onSuccess: () -> Unit) {
        noteListeners.values.forEach { it.remove() }
        noteListeners.clear()
        _friendNotesState.value = emptyMap()
        try {
            val uid = currentFirebaseUser()?.uid
            if (uid != null) {
                // Instantly set offline status in RTDB status node before signing out
                getDatabaseInstance().getReference("status").child(uid)
                    .setValue(mapOf("isOnline" to false, "lastActive" to System.currentTimeMillis(), "onlineUntil" to 0L, "offlineSince" to System.currentTimeMillis(), "connected" to false))
            }
            if (uid != null) syncPresenceToWorker(active = false, foreground = false)
            // A new sign-in is a new device session: two-step verification is asked again.
            runCatching {
                val app = getApplication<Application>()
                app.getSharedPreferences("convo_mfa", Context.MODE_PRIVATE).edit().clear().apply()
                app.getSharedPreferences("convo_device_session", Context.MODE_PRIVATE).edit().remove("id").apply()
            }
            _mfaGate.value = null
            FirebaseAuth.getInstance().signOut()
            currentUserProfileListener?.remove()
            currentUserProfileListener = null
            _currentUserState.value = null
            _usersState.value = emptyList()
            _filteredUsersState.value = emptyList()
            _chatMessagesState.value = emptyList()
            activeChatId = null
            stopListeningToChat()
            stopListeningToTyping()
            CloudMessageStore.stop()
            AiPublicInfo.stop()
            onSuccess()
        } catch (e: Exception) {
            Log.e("Auth", "Logout failed: ${e.message}")
        }
    }

    private fun retrieveFCMTokenAndStore(uid: String) {
        try {
            FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
                if (!task.isSuccessful) {
                    Log.w("FCM_TOKEN", "Fetching FCM registration token failed", task.exception)
                    return@addOnCompleteListener
                }
                val token = task.result
                val firestore = FirebaseFirestore.getInstance()
                // Recipient routing token is kept on the user profile as requested so an
                // authenticated sender can include it directly in the Worker POST body.
                firestore.collection("users").document(uid)
                    .update(mapOf("fcmToken" to token, "fcmTokenUpdatedAt" to System.currentTimeMillis()))
                    .addOnSuccessListener {
                        _currentUserState.value = _currentUserState.value?.copy(fcmToken = token)
                    }
            }
        } catch (e: Exception) {
            Log.e("FCM_TOKEN", "Messaging not initialized: ${e.message}")
        }
    }

    private fun loadCurrentUserProfile(uid: String) {
        listenStorageRoutingConfig()
        conversationIdsJob?.cancel()
        conversationIdsJob = viewModelScope.launch {
            cacheDao.getConversationChatIds().collect { chatIds ->
                val ordered = chatIds.flatMap { it.split("_") }.filter { it.isNotBlank() && it != uid }.distinct()
                _conversationOrder.value = ordered
                _conversationUserIds.value = ordered.toSet()
            }
        }
        listenChatBackgrounds()
        listenGlobalSounds()
        listenProfileViews(uid)
        val profileRef = FirebaseFirestore.getInstance().collection("users").document(uid)
        currentUserProfileListener?.remove()
        currentUserProfileListener = profileRef.addSnapshotListener { document, error ->
            if (error != null) {
                Log.e("FIRESTORE_PROFILE", "Live profile failed: ${error.message}")
            } else if (document != null && document.exists()) {
                _accountBanned.value = document.getBoolean("banned") == true
                if (_accountBanned.value) return@addSnapshotListener
                // Admin "Force logout": any session signed in before forceLogoutAt must sign out.
                val forceAt = document.getLong("forceLogoutAt") ?: 0L
                val signedInAt = currentFirebaseUser()?.metadata?.lastSignInTimestamp ?: 0L
                _forcedLogout.value = forceAt > 0L && signedInAt in 1 until forceAt
                checkMfaGate(document.getBoolean("mfaEnabled") == true, document.getString("mfaMethod").orEmpty())
                runCatching { document.toObject(User::class.java) }.getOrNull()?.let { parsed ->
                    val liveUser = parsed.copy(
                        isPremium = document.getBoolean("isPremium") ?: parsed.isPremium,
                        premiumPlan = document.getString("premiumPlan") ?: parsed.premiumPlan,
                        premiumUntil = document.getLong("premiumUntil") ?: parsed.premiumUntil,
                        premiumApprovedAt = document.getLong("premiumApprovedAt") ?: parsed.premiumApprovedAt
                    )
                    _currentUserState.value = liveUser
                    rememberAccount(liveUser)
                    refreshStaffAccess(liveUser)
                }
            }
        }
        profileRef.get()
            .addOnSuccessListener { document ->
                if (document != null && document.exists()) {
                    val user = try {
                        document.toObject(User::class.java)
                    } catch (e: Exception) {
                        try {
                            User(
                                uid = document.getString("uid") ?: document.id,
                                name = document.getString("name") ?: "",
                                dob = document.getString("dob") ?: "",
                                username = document.getString("username") ?: "",
                                fcmToken = document.getString("fcmToken") ?: "",
                                profileImageUrl = document.getString("profileImageUrl") ?: "",
                                blockedUsers = (document.get("blockedUsers") as? List<*>)?.mapNotNull { it as? String } ?: emptyList(),
                                createdAt = document.getLong("createdAt") ?: 0L
                            )
                        } catch (ex: Exception) {
                            null
                        }
                    }
                    _currentUserState.value = user?.copy(
                        isPremium = document.getBoolean("isPremium") ?: user.isPremium,
                        premiumPlan = document.getString("premiumPlan") ?: user.premiumPlan,
                        premiumUntil = document.getLong("premiumUntil") ?: user.premiumUntil,
                        premiumApprovedAt = document.getLong("premiumApprovedAt") ?: user.premiumApprovedAt
                    )
                    listenToActivityCenter(uid)
                    
                    // Identify the admin by the `admin` Custom Claim (server-side), never by e-mail.
                    val admin = AdminAccess.isAdmin()
                    _userIsAdmin.value = admin
                    if (admin && user?.role != "moderator") document.reference.update("role", "moderator")
                    // The claim may still be loading on a fresh sign-in: re-check once it arrives.
                    viewModelScope.launch {
                        if (AdminAccess.isAdminFresh()) {
                            _userIsAdmin.value = true
                            if (user?.role != "moderator") document.reference.update("role", "moderator")
                        }
                    }
                    listenFeatureRequestsIfAdmin()
                }
                
                // Load other channels unconditionally
                loadStories()
                loadPosts()
                loadGroups()
                listenToUnreadCounts()
            }
            .addOnFailureListener { e ->
                Log.e("FIRESTORE_PROFILE", "Failed to load user profile: ${e.message}")
                // Load channels unconditionally even on failure
                loadStories()
                loadPosts()
                loadGroups()
                listenToUnreadCounts()
            }
    }

    private fun listenToUnreadCounts() {
        val currentUid = currentFirebaseUser()?.uid ?: return
        getDatabaseInstance().getReference("unread_counts").child(currentUid)
            .addValueEventListener(object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    val counts = mutableMapOf<String, Int>()
                    for (child in snapshot.children) {
                        val senderId = child.key ?: continue
                        val count = child.getValue(Int::class.java) ?: 0
                        counts[senderId] = count
                    }
                    _unreadCountsState.value = counts
                    // This device is online and just learned about unread messages: mark them
                    // delivered (✓✓) for the senders even though the chats are not open yet.
                    counts.filter { it.value > 0 }.keys.forEach { com.ebchat.service.DeliveryAck.ackFrom(it) }
                }
                override fun onCancelled(error: DatabaseError) {}
            })
    }

    private fun getCurrentUserOrFallback(): User? {
        val currentLocal = _currentUserState.value
        if (currentLocal != null) return currentLocal
        val authUser = currentFirebaseUser() ?: return null
        return User(
            uid = authUser.uid,
            name = authUser.displayName ?: authUser.email?.substringBefore("@") ?: "User",
            dob = "",
            username = authUser.email?.substringBefore("@") ?: "user",
            profileImageUrl = authUser.photoUrl?.toString() ?: "",
            createdAt = System.currentTimeMillis()
        )
    }

    /** Admin directory pages only the users screen; main-app friend/profile behavior is unchanged. */
    fun loadAdminUsersPage(reset: Boolean = false) {
        val signedIn = currentFirebaseUser()
        val allowed = AdminAccess.isAdmin(signedIn) || staffCan("users")
        if (!allowed) return
        if (reset) {
            adminDirectoryGeneration++
            adminDirectoryCursor = null
            _adminDirectoryUsers.value = emptyList()
            _adminDirectoryHasMore.value = true
            _adminDirectoryLoading.value = false
        }
        if (_adminDirectoryLoading.value || !_adminDirectoryHasMore.value) return
        _adminDirectoryLoading.value = true
        val generation = adminDirectoryGeneration
        var query: Query = FirebaseFirestore.getInstance().collection("users")
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .limit(adminDirectoryPageSize.toLong())
        adminDirectoryCursor?.let { query = query.startAfter(it) }
        query.get()
            .addOnSuccessListener { snapshot ->
                if (generation != adminDirectoryGeneration) return@addOnSuccessListener
                val currentUid = signedIn?.uid.orEmpty()
                val page = snapshot.documents.mapNotNull { doc ->
                    runCatching {
                        val parsed = doc.toObject(User::class.java) ?: return@runCatching null
                        parsed.copy(
                            uid = doc.getString("uid")?.takeIf { it.isNotBlank() } ?: parsed.uid.ifBlank { doc.id },
                            isPremium = doc.getBoolean("isPremium") ?: parsed.isPremium,
                            premiumPlan = doc.getString("premiumPlan") ?: parsed.premiumPlan,
                            premiumUntil = doc.getLong("premiumUntil") ?: parsed.premiumUntil,
                            premiumApprovedAt = doc.getLong("premiumApprovedAt") ?: parsed.premiumApprovedAt
                        )
                    }.getOrNull()?.takeIf { it.uid.isNotBlank() && it.uid != currentUid }
                }
                adminDirectoryCursor = snapshot.documents.lastOrNull()
                _adminDirectoryHasMore.value = snapshot.size() >= adminDirectoryPageSize
                _adminDirectoryUsers.value = (_adminDirectoryUsers.value + page).distinctBy { it.uid }
                _adminDirectoryLoading.value = false
            }
            .addOnFailureListener { error ->
                if (generation == adminDirectoryGeneration) {
                    _adminDirectoryLoading.value = false
                    Log.e("ADMIN_USERS", "Directory page failed: ${error.message}")
                }
            }
    }

    private fun loadAllUsers() {
        val currentUid = currentFirebaseUser()?.uid ?: return
        FirebaseFirestore.getInstance().collection("users")
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    Log.e("FIRESTORE", "Listen failed: ${error.message}")
                    return@addSnapshotListener
                }

                if (snapshot != null) {
                    val allUsersList = mutableListOf<User>()
                    for (doc in snapshot.documents) {
                        val user = try {
                            doc.toObject(User::class.java)
                        } catch (e: Exception) {
                            try {
                                User(
                                    uid = doc.getString("uid") ?: doc.id,
                                    name = doc.getString("name") ?: "",
                                    dob = doc.getString("dob") ?: "",
                                    username = doc.getString("username") ?: "",
                                    fcmToken = doc.getString("fcmToken") ?: "",
                                    profileImageUrl = doc.getString("profileImageUrl") ?: "",
                                    blockedUsers = (doc.get("blockedUsers") as? List<*>)?.mapNotNull { it as? String } ?: emptyList(),
                                    createdAt = doc.getLong("createdAt") ?: 0L
                                )
                            } catch (ex: Exception) {
                                null
                            }
                        }
                        val hydratedUser = user?.copy(
                            isPremium = doc.getBoolean("isPremium") ?: user.isPremium,
                            premiumPlan = doc.getString("premiumPlan") ?: user.premiumPlan,
                            premiumUntil = doc.getLong("premiumUntil") ?: user.premiumUntil,
                            premiumApprovedAt = doc.getLong("premiumApprovedAt") ?: user.premiumApprovedAt
                        )
                        if (hydratedUser != null && hydratedUser.uid != currentUid) {
                            allUsersList.add(hydratedUser)
                        }
                    }
                    // Profile pictures never "load" in front of the user: keep the cached picture
                    // on screen and swap to a new one only after it has been downloaded.
                    val app = getApplication<Application>()
                    for (index in allUsersList.indices) {
                        val person = allUsersList[index]
                        val display = com.ebchat.data.AvatarSwap.display(app, person.uid, person.profileImageUrl) { readyUid, readyUrl ->
                            viewModelScope.launch(Dispatchers.Main) {
                                _usersState.value = _usersState.value.map { if (it.uid == readyUid) it.copy(profileImageUrl = readyUrl) else it }
                                _filteredUsersState.value = _filteredUsersState.value.map { if (it.uid == readyUid) it.copy(profileImageUrl = readyUrl) else it }
                            }
                        }
                        if (display != person.profileImageUrl) allUsersList[index] = person.copy(profileImageUrl = display)
                    }
                    _usersState.value = allUsersList

                    val myBlocked = _currentUserState.value?.blockedUsers ?: emptyList()
                    val filteredList = allUsersList.filter { user ->
                        !myBlocked.contains(user.uid) && !user.blockedUsers.contains(currentUid) && isUserDiscoverable(user, currentUid)
                    }
                    _filteredUsersState.value = filteredList
                }
            }
    }

    fun searchUsers(query: String) {
        val currentUid = currentFirebaseUser()?.uid ?: ""
        val myBlocked = _currentUserState.value?.blockedUsers ?: emptyList()
        val allowedUsers = _usersState.value.filter { user ->
            !myBlocked.contains(user.uid) && !user.blockedUsers.contains(currentUid) && isUserDiscoverable(user, currentUid)
        }
        if (query.isBlank()) {
            _filteredUsersState.value = allowedUsers
        } else {
            _filteredUsersState.value = allowedUsers.filter { user ->
                user.username.contains(query, ignoreCase = true) ||
                        user.name.contains(query, ignoreCase = true)
            }
        }
    }

    private fun isUserDiscoverable(user: User, currentUid: String): Boolean {
        if (!user.profileHidden && user.profileVisibility != "friends_only") return true
        val current = _currentUserState.value
        val isFriend = current?.friends?.contains(user.uid) == true || user.friends.contains(currentUid)
        val hasConversation = _conversationUserIds.value.contains(user.uid)
        return isFriend || hasConversation
    }

    /**
     * "Tell me when they come online": when I message someone who is offline, leave a small
     * marker at online_watch/{them}/{me}. Their app notifies me (via push) the next time it
     * connects, then removes the marker.
     */
    // ---- Admin AI auto-reply (runs on the Worker; config in app_config/admin_ai_reply) ----
    @Volatile private var adminAiConfig: Map<String, Any?>? = null
    @Volatile private var adminAiConfigAt = 0L

    private fun maybeRequestAdminAutoReply(recipient: User, chatId: String, messageId: String, text: String, me: User) {
        if (recipient.uid == me.uid) return
        fun proceed(cfg: Map<String, Any?>) {
            if (cfg["enabled"] != true || cfg["adminUid"] != recipient.uid) return
            val adminOnline = _usersState.value.firstOrNull { it.uid == recipient.uid }?.isOnline == true
            if (cfg["onlyWhenOffline"] == true && adminOnline) return
            val history = org.json.JSONArray()
            _chatMessagesState.value.takeLast(9).dropLast(1).forEach { m ->
                if (m.text.isNotBlank()) history.put((if (m.senderId == recipient.uid) "admin: " else "user: ") + m.text.take(400))
            }
            val payload = JSONObject()
                .put("recipientUid", recipient.uid)
                .put("chatId", chatId)
                .put("messageId", messageId)
                .put("text", text.take(2000))
                .put("senderName", me.name)
                .put("callerToken", me.fcmToken)
                .put("databaseUrl", getDatabaseInstance().reference.toString().trimEnd('/'))
                .put("history", history)
            workerSecurityPost("/ai/admin-autoreply", payload) { ok, json ->
                if (!ok) Log.w("ADMIN_AI_REPLY", json.optString("error", "skipped"))
            }
        }
        val cached = adminAiConfig
        if (cached != null && System.currentTimeMillis() - adminAiConfigAt < 5 * 60_000L) return proceed(cached)
        FirebaseFirestore.getInstance().collection("app_config").document("admin_ai_reply").get()
            .addOnSuccessListener { doc ->
                val cfg = doc.data ?: emptyMap()
                adminAiConfig = cfg; adminAiConfigAt = System.currentTimeMillis()
                proceed(cfg)
            }
    }

    private val awayRequestAt = ConcurrentHashMap<String, Long>()
    /** Server-side away reply: the Worker answers for the recipient even if their phone is off. */
    private fun maybeRequestAwayReply(recipient: User, chatId: String, me: User) {
        val profile = _usersState.value.firstOrNull { it.uid == recipient.uid } ?: recipient
        val now = System.currentTimeMillis()
        if (!profile.awayReplyEnabled || profile.awayReplyText.isBlank()) return
        if (profile.awayReplyUntil in 1..now) return
        if (now - (awayRequestAt[recipient.uid] ?: 0L) < 10 * 60_000L) return
        awayRequestAt[recipient.uid] = now
        val payload = JSONObject()
            .put("recipientUid", recipient.uid)
            .put("chatId", chatId)
            .put("callerToken", me.fcmToken)
            .put("databaseUrl", getDatabaseInstance().reference.toString().trimEnd('/'))
        workerSecurityPost("/autoreply/away", payload) { ok, json -> if (!ok) Log.w("AWAY_REPLY", json.optString("error", "skipped")) }
    }

    private fun registerOnlineWatchIfOffline(recipientUid: String, me: User) {
        if (!NotificationExtrasPrefs.onlineAlertsEnabled(getApplication())) return
        val recipientOnline = _usersState.value.firstOrNull { it.uid == recipientUid }?.isOnline == true
        if (recipientOnline) return
        getDatabaseInstance().getReference("online_watch").child(recipientUid).child(me.uid)
            .setValue(mapOf("at" to System.currentTimeMillis(), "name" to me.name.take(60)))
            .addOnFailureListener { Log.w("ONLINE_WATCH", "watch not saved (deploy database.rules.json)", it) }
    }

    @Volatile private var lastOnlineWatchCheck = 0L
    private fun notifyOnlineWatchers(uid: String) {
        val now = System.currentTimeMillis()
        if (now - lastOnlineWatchCheck < 60_000L) return
        lastOnlineWatchCheck = now
        val ref = getDatabaseInstance().getReference("online_watch").child(uid)
        ref.get().addOnSuccessListener { snapshot ->
            if (!snapshot.exists()) return@addOnSuccessListener
            val me = _currentUserState.value
            val shareStatus = com.ebchat.security.PrivacyPreferences.load(getApplication()).showOnlineStatus
            snapshot.children.forEach { child ->
                val watcherUid = child.key ?: return@forEach
                val at = child.child("at").getValue(Long::class.java) ?: 0L
                // Only fresh watches (3 days) and only if I share my active status.
                if (me != null && shareStatus && now - at < 3 * 24 * 3600_000L && watcherUid != uid) {
                    withUserFcmToken(watcherUid) { token ->
                        triggerFcmGatewayNotification(
                            gatewayUrl = routed("push"),
                            targetToken = token,
                            senderName = me.name,
                            messageBody = "${me.name.substringBefore(' ').ifBlank { "Your friend" }} is online now - your message can be seen",
                            senderId = me.uid,
                            senderProfileUrl = me.profileImageUrl,
                            notificationType = "online_alert",
                            targetId = me.uid
                        )
                    }
                }
            }
            ref.removeValue()
        }
    }

    // Online Presence handling
    private fun setupPresence(uid: String) {
        val database = getDatabaseInstance()
        val statusRef = database.getReference("status").child(uid)
        val connectedRef = database.getReference(".info/connected")

        connectedRef.addValueEventListener(object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val connected = snapshot.getValue(Boolean::class.java) ?: false
                if (connected) {
                    val now = System.currentTimeMillis()
                    statusRef.updateChildren(mapOf("isOnline" to true, "lastActive" to now, "onlineUntil" to now + com.ebchat.service.PRESENCE_LEASE_MS, "offlineSince" to 0L, "connected" to true))
                    // Losing the socket (Doze, app swiped away, network switch) must not hide an
                    // internet-connected user. Only record the disconnect; the lease decides.
                    statusRef.onDisconnect().updateChildren(mapOf("connected" to false, "lastDisconnectAt" to ServerValue.TIMESTAMP))
                    syncPresenceToWorker(active = true, foreground = true)
                    viewModelScope.launch { kotlinx.coroutines.delay(4_000); notifyOnlineWatchers(uid) }
                }
            }
            override fun onCancelled(error: DatabaseError) {}
        })
    }

    private data class RawPresence(val explicitOnline: Boolean, val lastActive: Long, val onlineUntil: Long, val recordedOffline: Long)
    @Volatile private var rawPresence: Map<String, RawPresence> = emptyMap()
    private var presenceTicker: kotlinx.coroutines.Job? = null

    private fun listenToAllPresences() {
        val statusRef = getDatabaseInstance().getReference("status")
        presenceListener = statusRef.addValueEventListener(object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val leaseMs = com.ebchat.service.PRESENCE_LEASE_MS
                rawPresence = snapshot.children.mapNotNull { child ->
                    val uid = child.key ?: return@mapNotNull null
                    val lastActive = child.child("lastActive").getValue(Long::class.java) ?: 0L
                    uid to RawPresence(
                        explicitOnline = child.child("isOnline").getValue(Boolean::class.java) ?: false,
                        lastActive = lastActive,
                        onlineUntil = child.child("onlineUntil").getValue(Long::class.java) ?: (lastActive + leaseMs),
                        recordedOffline = child.child("offlineSince").getValue(Long::class.java) ?: 0L
                    )
                }.toMap()
                applyPresence()
            }
            override fun onCancelled(error: DatabaseError) {}
        })
        // Leases expire without any new RTDB event, so re-evaluate on a timer. This is what
        // turns a user offline exactly when their 5-minute reachability lease runs out.
        presenceTicker?.cancel()
        presenceTicker = viewModelScope.launch {
            while (true) {
                kotlinx.coroutines.delay(5_000L) // v5.7: was 20 s — the green dot now reacts within 5 s
                if (rawPresence.isNotEmpty()) applyPresence()
            }
        }
    }

    private fun applyPresence() {
        val now = System.currentTimeMillis()
        val statusMap = rawPresence
        var changed = false
        val updatedUsers = _usersState.value.map { user ->
            val raw = statusMap[user.uid]
            val updated = if (raw != null) {
                // Active = the user's own heartbeat or a push/probe acknowledgement renewed the
                // lease, i.e. the phone is connected to the internet (foreground or background).
                val online = raw.explicitOnline && raw.lastActive > 0L && now <= raw.onlineUntil
                val offlineSince = if (online) 0L else when {
                    raw.recordedOffline > 0L -> raw.recordedOffline
                    raw.explicitOnline && raw.onlineUntil > 0L -> raw.onlineUntil
                    else -> raw.lastActive
                }
                user.copy(isOnline = online, lastActive = raw.lastActive, onlineUntil = raw.onlineUntil, offlineSince = offlineSince)
            } else {
                user.copy(isOnline = false, lastActive = 0L, onlineUntil = 0L, offlineSince = user.offlineSince.takeIf { it > 0L } ?: now)
            }
            if (updated != user) changed = true
            updated
        }
        if (!changed && _filteredUsersState.value.isNotEmpty()) return

        // Active contacts rise to the top; stale leases remain visible but are sorted below.
        val sortedUsers = updatedUsers.sortedWith(
            compareByDescending<User> { it.role == "moderator" }
                .thenByDescending { it.isPremium && (it.premiumPlan == "lifetime" || it.premiumUntil > now) }
                .thenByDescending { it.isOnline }
                .thenByDescending { it.lastActive }
        )
        _usersState.value = sortedUsers

        val currentUid = currentFirebaseUser()?.uid ?: ""
        val myBlocked = _currentUserState.value?.blockedUsers ?: emptyList()
        _filteredUsersState.value = sortedUsers.filter { user ->
            !myBlocked.contains(user.uid) && !user.blockedUsers.contains(currentUid)
        }
    }

    private fun localizeIncomingMedia(message: Message, chatId: String): Message {
        fun download(url: String?, suffix: String, deleteAfterSave: Boolean): String? {
            if (url.isNullOrBlank() || !url.startsWith("http")) return url
            return try {
                val extension = url.substringBefore('?').substringAfterLast('.', "bin").take(5)
                val directory = File(getApplication<Application>().filesDir, "received_media/$chatId").apply { mkdirs() }
                val file = File(directory, "${message.messageId}_${suffix}.$extension")
                if (!file.exists() || file.length() == 0L) {
                    val response = OkHttpClient().newCall(Request.Builder().url(url).get().build()).execute()
                    response.use {
                        if (!it.isSuccessful) return url
                        val bytes = it.body?.bytes() ?: return url
                        file.writeBytes(bytes)
                    }
                }
                if (file.exists() && file.length() > 0L) {
                    if (deleteAfterSave) deleteSupabaseObject(url)
                    file.toURI().toString()
                } else url
            } catch (e: Exception) {
                Log.w("MEDIA_CACHE", "Incoming media download failed: ${e.message}")
                url
            }
        }
        val originalVoiceUrl = message.voiceUrl?.takeIf { it.startsWith("http") }
        return message.copy(
            imageUrl = download(message.imageUrl, "image", deleteAfterSave = true),
            voiceUrl = download(message.voiceUrl, "voice", deleteAfterSave = false),
            remoteVoiceUrl = originalVoiceUrl ?: message.remoteVoiceUrl
        )
    }

    fun acknowledgeVoicePlayed(messageId: String, remoteVoiceUrl: String?) {
        if (remoteVoiceUrl.isNullOrBlank() || !remoteVoiceUrl.startsWith("http")) return
        viewModelScope.launch(Dispatchers.IO) {
            if (deleteSupabaseObject(remoteVoiceUrl)) {
                cacheDao.clearRemoteVoiceUrl(messageId)
                _chatMessagesState.value = _chatMessagesState.value.map {
                    if (it.messageId == messageId) it.copy(remoteVoiceUrl = null) else it
                }
            }
        }
    }

    private fun deleteSupabaseObject(publicUrl: String): Boolean {
        val config = _storageRoutingConfig.value
        if (config.provider.equals("supabase", true) && config.supabaseUrl.isNotBlank() && publicUrl.startsWith("${config.supabaseUrl.trimEnd('/')}/storage/v1/object/public/")) {
            return try {
                val user = currentFirebaseUser() ?: return false
                val token = runBlocking(Dispatchers.IO) { Tasks.await(user.getIdToken(false)).token } ?: return false
                val payload = JSONObject().put("url", publicUrl).toString()
                val request = Request.Builder()
                    .url("${config.storageWorkerUrl.trimEnd('/')}/storage/delete")
                    .header("Authorization", "Bearer $token")
                    .post(payload.toRequestBody("application/json".toMediaTypeOrNull()))
                    .build()
                OkHttpClient().newCall(request).execute().use { it.isSuccessful || it.code == 404 }
            } catch (e: Exception) {
                Log.w("SUPABASE_DELETE", "Storage Worker cleanup failed: ${e.message}")
                false
            }
        }
        val marker = "/storage/v1/object/public/"
        val objectPath = publicUrl.substringAfter(marker, "")
        if (objectPath.isBlank()) return false
        return try {
            val request = Request.Builder()
                .url("https://srfztgcdejfaesrvkarg.supabase.co/storage/v1/object/$objectPath")
                .header("apikey", "sb_publishable_BcH2xwywnUCVG48LYjPOLQ_8-y2InGA")
                .header("Authorization", "Bearer sb_publishable_BcH2xwywnUCVG48LYjPOLQ_8-y2InGA")
                .delete()
                .build()
            OkHttpClient().newCall(request).execute().use { it.isSuccessful || it.code == 404 }
        } catch (e: Exception) {
            Log.w("SUPABASE_DELETE", "Object cleanup failed: ${e.message}")
            false
        }
    }

    // Chat Message Streams
    fun startListeningToChat(recipientUid: String) {
        val currentUid = currentFirebaseUser()?.uid ?: return
        stopListeningToChat()

        val sortedUids = listOf(currentUid, recipientUid).sorted()
        val chatId = "${sortedUids[0]}_${sortedUids[1]}"
        activeChatId = chatId

        // Attach each transient interaction listener exactly once. Chat can be opened through
        // deep links, notifications, or restored navigation, so registration must be idempotent.
        startListeningToTyping(recipientUid)
        startListeningToVoiceRecording(recipientUid)
        startListeningToUpload(recipientUid)

        // Load initial local cache quickly (non-blocking)
        viewModelScope.launch {
            try {
                cacheDao.getMessagesForChat(chatId).firstOrNull()?.let { cached ->
                    if (_chatMessagesState.value.isEmpty()) {
                        _chatMessagesState.value = cached.map { it.toMessage() }
                            .filter { isVisibleMessage(it.expiresAt) }
                    }
                }
            } catch (e: Exception) {
                Log.e("CHAT_CACHE", "Failed to load cached messages: ${e.message}")
            }
        }

        val chatRef = getDatabaseInstance().getReference("chats")
            .child(chatId)
            .child("messages")

        activeChatListener = chatRef.orderByChild("timestamp")
            .addValueEventListener(object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    val messages = mutableListOf<Message>()
                    for (childSnapshot in snapshot.children) {
                        val message = try {
                            childSnapshot.getValue(Message::class.java)
                        } catch (e: Exception) {
                            try {
                                Message(
                                    messageId = childSnapshot.child("messageId").value as? String ?: childSnapshot.key ?: "",
                                    senderId = childSnapshot.child("senderId").value as? String ?: "",
                                    senderName = childSnapshot.child("senderName").value as? String ?: "",
                                    senderUsername = childSnapshot.child("senderUsername").value as? String ?: "",
                                    text = childSnapshot.child("text").value as? String ?: "",
                                    timestamp = (childSnapshot.child("timestamp").value as? Long) ?: 0L,
                                    edited = childSnapshot.child("edited").value as? Boolean ?: false,
                                    replyToId = childSnapshot.child("replyToId").value as? String,
                                    replyToText = childSnapshot.child("replyToText").value as? String,
                                    replyToSenderName = childSnapshot.child("replyToSenderName").value as? String,
                                    imageUrl = childSnapshot.child("imageUrl").value as? String,
                                    voiceUrl = childSnapshot.child("voiceUrl").value as? String,
                                    voiceDurationSec = (childSnapshot.child("voiceDurationSec").value as? Long)?.toInt(),
                                    remoteVoiceUrl = childSnapshot.child("remoteVoiceUrl").value as? String,
                                    fileUrl = childSnapshot.child("fileUrl").value as? String,
                                    remoteFileUrl = childSnapshot.child("remoteFileUrl").value as? String,
                                    fileName = childSnapshot.child("fileName").value as? String,
                                    fileMimeType = childSnapshot.child("fileMimeType").value as? String,
                                    fileSize = childSnapshot.child("fileSize").value as? Long,
                                    seenByRecipient = childSnapshot.child("seenByRecipient").value as? Boolean ?: false,
                                    deliveredToRecipient = childSnapshot.child("deliveredToRecipient").value as? Boolean ?: false,
                                    expiresAt = (childSnapshot.child("expiresAt").value as? Long) ?: 0L
                                )
                            } catch (ex: Exception) {
                                null
                            }
                        }
                        if (message != null && isVisibleMessage(message.expiresAt)) {
                            messages.add(message)
                        }
                    }
                    val localById = _chatMessagesState.value.associateBy { it.messageId }
                    // Cloud-backed bodies: fill from the on-device cache right away (no flicker).
                    for (i in messages.indices) {
                        val m = messages[i]
                        if (m.cloudText && m.text.isBlank()) messages[i] = m.copy(
                            text = CloudMessageStore.cached(m.messageId) ?: localById[m.messageId]?.text.orEmpty(),
                            replyToText = m.replyToText ?: m.replyToId?.let { rid -> localById[rid]?.text }
                        )
                    }
                    val merged = messages.filterNot { it.cloudText && it.text.isBlank() }.map { remote ->
                        val local = localById[remote.messageId]
                        if (local == null) remote else remote.copy(
                            // RTDB message nodes intentionally keep their original false
                            // receipt flags; the separate receipt listener and Room cache
                            // are authoritative after an offline recipient reconnects.
                            deliveredToRecipient = remote.deliveredToRecipient || local.deliveredToRecipient,
                            seenByRecipient = remote.seenByRecipient || local.seenByRecipient,
                            imageUrl = remote.imageUrl ?: local.imageUrl,
                            voiceUrl = remote.voiceUrl ?: local.voiceUrl,
                            remoteVoiceUrl = remote.remoteVoiceUrl ?: local.remoteVoiceUrl,
                            fileUrl = remote.fileUrl ?: local.fileUrl,
                            remoteFileUrl = remote.remoteFileUrl ?: local.remoteFileUrl
                        )
                    }.toMutableList().apply {
                        addAll(_chatMessagesState.value.filter { local -> messages.none { it.messageId == local.messageId } })
                    }.distinctBy { it.messageId }.sortedBy { it.timestamp }
                    _chatMessagesState.value = merged

                    // Persist before acknowledgement. Incoming RTDB payload is removed only after
                    // Room confirms the durable local copy; a tiny receipt remains for the sender.
                    viewModelScope.launch(Dispatchers.IO) {
                        // Resolve cloud bodies from D1 before persisting/acknowledging. Anything that
                        // cannot be resolved yet stays in RTDB (not acked) and is retried next update.
                        val pendingCloud = messages.filter { it.cloudText && it.text.isBlank() }.map { it.messageId }
                        val fetchedCloud = if (pendingCloud.isNotEmpty()) CloudMessageStore.fetch(chatId, pendingCloud) else emptyMap()
                        val resolvedMessages = messages.mapNotNull { m ->
                            if (m.cloudText && m.text.isBlank()) fetchedCloud[m.messageId]?.let { m.copy(text = it) } else m
                        }
                        val localized = resolvedMessages.map { remote ->
                            if (remote.senderId != currentUid) localizeIncomingMedia(remote, chatId)
                            else _chatMessagesState.value.find { it.messageId == remote.messageId } ?: remote
                        }
                        cacheMessagesPreservingReceipts(localized, chatId)
                        _chatMessagesState.value = (_chatMessagesState.value + localized)
                            .associateBy { it.messageId }.values.sortedBy { it.timestamp }
                        localized.filter { it.senderId != currentUid }.forEach { incoming ->
                            // The open-chat listener is also a delivery acknowledgement path. This
                            // covers devices where a background notification payload does not wake
                            // FirebaseMessagingService. Persist the message first, then acknowledge
                            // both delivery and visibility without losing a prior receipt.
                            val acknowledgedAt = System.currentTimeMillis()
                            getDatabaseInstance().getReference("delivery_receipts")
                                .child(incoming.senderId).child(chatId).child(incoming.messageId)
                                .updateChildren(
                                    mapOf(
                                        "delivered" to true,
                                        "deliveredAt" to acknowledgedAt,
                                        "seen" to true,
                                        "seenAt" to acknowledgedAt
                                    )
                                )
                                .addOnSuccessListener { chatRef.child(incoming.messageId).removeValue() }
                                .addOnFailureListener { error ->
                                    Log.w("DELIVERY_RECEIPT", "Failed to acknowledge ${incoming.messageId}", error)
                                }
                        }
                    }
                }

                override fun onCancelled(error: DatabaseError) {}
            })

        val receiptRef = getDatabaseInstance().getReference("delivery_receipts").child(currentUid).child(chatId)
        activeReceiptListener = receiptRef.addValueEventListener(object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                snapshot.children.forEach { receipt ->
                    val messageId = receipt.key ?: return@forEach
                    val seen = receipt.child("seen").getValue(Boolean::class.java) == true
                    val delivered = seen || receipt.child("delivered").getValue(Boolean::class.java) == true
                    recordReceipt(messageId, if (seen) 2 else if (delivered) 1 else 0)
                    val stampedAt = receipt.child("seenAt").getValue(Long::class.java)
                        ?: receipt.child("deliveredAt").getValue(Long::class.java) ?: 0L
                    viewModelScope.launch(Dispatchers.IO) {
                        // Only consume the receipt once the durable Room row really carries it.
                        // If the sent message is not cached yet (race on a fresh send) the
                        // receipt stays in RTDB and is re-applied the next time the chat opens.
                        val rows = runCatching {
                            if (seen) cacheDao.markMessageSeen(messageId) else if (delivered) cacheDao.markMessageDelivered(messageId) else 0
                        }.getOrDefault(0)
                        val stale = stampedAt > 0L && System.currentTimeMillis() - stampedAt > 14L * 24 * 60 * 60 * 1000
                        // Delivered-only receipts are kept so a later "seen" can merge into the same node.
                        if ((rows > 0 && seen) || stale) receipt.ref.removeValue()
                    }
                    val current = _chatMessagesState.value
                    if (current.any { it.messageId == messageId && (it.seenByRecipient != seen && seen || it.deliveredToRecipient != delivered && delivered) }) {
                        _chatMessagesState.value = current.map {
                            if (it.messageId == messageId) it.copy(
                                seenByRecipient = it.seenByRecipient || seen,
                                deliveredToRecipient = it.deliveredToRecipient || delivered
                            ) else it
                        }
                    }
                }
            }
            override fun onCancelled(error: DatabaseError) {}
        })
    }

    // Chat screens attach/detach with a reference count. Navigation can compose the new chat
    // screen BEFORE the old one is disposed (notification tap, profile → message, transitions);
    // the old screen's dispose used to stop the listener the new screen had just started, so new
    // incoming messages stopped appearing until the chat was reopened.
    private val chatScreenRefs = HashMap<String, Int>()
    private fun chatIdWith(recipientUid: String): String? {
        val uid = currentFirebaseUser()?.uid ?: return null
        return listOf(uid, recipientUid).sorted().joinToString("_")
    }

    fun attachChatScreen(recipientUid: String) {
        if (recipientUid.isBlank()) return
        chatScreenRefs[recipientUid] = (chatScreenRefs[recipientUid] ?: 0) + 1
        ensureChatListening(recipientUid)
    }

    /** Re-attaches the live listener if it is missing (e.g. after resume). Idempotent. */
    fun ensureChatListening(recipientUid: String) {
        val chatId = chatIdWith(recipientUid) ?: return
        if (activeChatId != chatId || activeChatListener == null) startListeningToChat(recipientUid)
        else if (activeTypingListener == null && PrivacyPreferences.settings.value.showTypingStatus) startListeningToTyping(recipientUid)
    }

    fun detachChatScreen(recipientUid: String) {
        val left = (chatScreenRefs[recipientUid] ?: 1) - 1
        if (left <= 0) chatScreenRefs.remove(recipientUid) else chatScreenRefs[recipientUid] = left
        if (left > 0) return
        if (activeChatId == chatIdWith(recipientUid)) stopListeningToChat()
    }

    fun stopListeningToChat() {
        stopListeningToTyping()
        stopListeningToVoiceRecording()
        stopListeningToUpload()
        val chatId = activeChatId
        if (chatId != null) {
            activeChatListener?.let {
                getDatabaseInstance().getReference("chats").child(chatId).child("messages").removeEventListener(it)
            }
            activeReceiptListener?.let {
                val uid = currentFirebaseUser()?.uid.orEmpty()
                getDatabaseInstance().getReference("delivery_receipts").child(uid).child(chatId).removeEventListener(it)
            }
        }
        _chatMessagesState.value = emptyList()
        activeChatListener = null
        activeReceiptListener = null
        activeChatId = null
    }

    // Typing Status Handling
    fun refreshTypingStatus(recipientUid: String) {
        if (recipientUid.isBlank()) return
        if (!PrivacyPreferences.settings.value.showTypingStatus) {
            setTypingState(false)
            stopListeningToTyping()
        } else if (activeChatId != null) {
            startListeningToTyping(recipientUid)
        }
    }

    fun setTypingState(isTyping: Boolean) {
        val currentUid = currentFirebaseUser()?.uid ?: return
        val chatId = activeChatId ?: return
        val ref = getDatabaseInstance().getReference("typing").child(chatId).child(currentUid)
        if (isTyping && !PrivacyPreferences.settings.value.showTypingStatus) {
            ref.removeValue()
            return
        }
        if (isTyping) {
            ref.setValue(mapOf("active" to true, "updatedAt" to ServerValue.TIMESTAMP))
            ref.onDisconnect().removeValue()
        } else {
            ref.removeValue()
        }
    }

    /** Writes a separate, short-lived voice-recording signal so recipients can distinguish
     * a voice note from ordinary typing. The message schema remains unchanged. */
    fun setVoiceRecordingState(isRecording: Boolean) {
        val currentUid = currentFirebaseUser()?.uid ?: return
        val chatId = activeChatId ?: return
        val ref = getDatabaseInstance().getReference("voiceRecording").child(chatId).child(currentUid)
        if (isRecording) {
            ref.setValue(mapOf("active" to true, "updatedAt" to ServerValue.TIMESTAMP))
            ref.onDisconnect().removeValue()
        } else {
            ref.removeValue()
        }
    }

    /** Publishes live attachment progress under an ephemeral RTDB path. */
    fun setFileUploadState(fileName: String, percent: Int, etaSeconds: Long, active: Boolean) {
        val currentUid = currentFirebaseUser()?.uid ?: return
        val chatId = activeChatId ?: return
        val ref = getDatabaseInstance().getReference("uploads").child(chatId).child(currentUid)
        if (active) {
            ref.setValue(
                mapOf(
                    "fileName" to fileName.take(120),
                    "percent" to percent.coerceIn(0, 100),
                    "etaSeconds" to etaSeconds.coerceAtLeast(0L),
                    "active" to true
                )
            )
        } else {
            ref.removeValue()
        }
    }

    private fun startListeningToTyping(recipientUid: String) {
        stopListeningToTyping()
        if (!PrivacyPreferences.settings.value.showTypingStatus) {
            _isRecipientTyping.value = false
            return
        }
        val chatId = activeChatId ?: return
        activeTypingChatId = chatId
        activeTypingRecipientUid = recipientUid
        val typingRef = getDatabaseInstance().getReference("typing")
            .child(chatId)
            .child(recipientUid)

        activeTypingListener = typingRef.addValueEventListener(object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                // Ignore late callbacks from a previous chat. Firebase can deliver one final
                // callback after removeEventListener; writing that value into the next chat's
                // Compose state was the main source of the typing-screen crash.
                if (activeTypingChatId != chatId || activeTypingRecipientUid != recipientUid || activeChatId != chatId) return
                val isTyping = runCatching {
                    (snapshot.value as? Boolean) ?: run {
                        val active = snapshot.child("active").value as? Boolean ?: false
                        val updatedAt = (snapshot.child("updatedAt").value as? Number)?.toLong()
                        // The sender refreshes this lease every 8 s while text sits in the composer;
                        // 45 s tolerates clock skew while still dropping a crashed peer.
                        active && (updatedAt == null || kotlin.math.abs(System.currentTimeMillis() - updatedAt) < 45_000L)
                    }
                }.getOrDefault(false)
                val wasTyping = _isRecipientTyping.value
                _isRecipientTyping.value = isTyping
                if (isTyping) lastTypingSignalAt = System.currentTimeMillis()
                // The typing sound loops for as long as the peer keeps typing and stops the
                // moment the signal clears (or goes stale), the chat closes or the app pauses.
                if (isTyping && !wasTyping) runCatching { startTypingLoop() }
                if (!isTyping) stopTypingLoop()
            }
            override fun onCancelled(error: DatabaseError) {
                if (activeTypingChatId == chatId && activeTypingRecipientUid == recipientUid) {
                    _isRecipientTyping.value = false
                }
            }
        })
    }

    private fun startListeningToUpload(recipientUid: String) {
        stopListeningToUpload()
        val chatId = activeChatId ?: return
        activeUploadChatId = chatId
        activeUploadRecipientUid = recipientUid
        val uploadRef = getDatabaseInstance().getReference("uploads").child(chatId).child(recipientUid)
        activeUploadListener = uploadRef.addValueEventListener(object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                if (!snapshot.exists() || snapshot.child("active").getValue(Boolean::class.java) != true) {
                    _recipientUploadState.value = null
                    return
                }
                _recipientUploadState.value = ActiveUploadState(
                    fileName = snapshot.child("fileName").getValue(String::class.java).orEmpty(),
                    percent = snapshot.child("percent").getValue(Int::class.java) ?: 0,
                    etaSeconds = snapshot.child("etaSeconds").getValue(Long::class.java) ?: 0L,
                    active = true
                )
            }
            override fun onCancelled(error: DatabaseError) {
                _recipientUploadState.value = null
            }
        })
    }

    private fun stopListeningToUpload() {
        val chatId = activeUploadChatId
        val recipientUid = activeUploadRecipientUid
        activeUploadListener?.let { listener ->
            if (!chatId.isNullOrBlank() && !recipientUid.isNullOrBlank()) {
                getDatabaseInstance().getReference("uploads").child(chatId).child(recipientUid).removeEventListener(listener)
            }
        }
        activeUploadListener = null
        activeUploadChatId = null
        activeUploadRecipientUid = null
        _recipientUploadState.value = null
    }

    private fun startListeningToVoiceRecording(recipientUid: String) {
        stopListeningToVoiceRecording()
        val chatId = activeChatId ?: return
        activeVoiceRecordingChatId = chatId
        activeVoiceRecordingRecipientUid = recipientUid
        val voiceRef = getDatabaseInstance().getReference("voiceRecording")
            .child(chatId)
            .child(recipientUid)
        activeVoiceRecordingListener = voiceRef.addValueEventListener(object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val active = runCatching {
                    snapshot.getValue(Boolean::class.java)
                        ?: run {
                            val isActive = snapshot.child("active").getValue(Boolean::class.java) == true
                            val updatedAt = snapshot.child("updatedAt").getValue(Long::class.java)
                            isActive && updatedAt != null &&
                                (System.currentTimeMillis() - updatedAt).coerceAtLeast(0L) < 20_000L
                        }
                }.getOrDefault(false)
                _isRecipientVoiceRecording.value = active
            }
            override fun onCancelled(error: DatabaseError) {
                _isRecipientVoiceRecording.value = false
            }
        })
    }

    private var typingLoopPlayer: android.media.MediaPlayer? = null
    private var typingWatchdog: kotlinx.coroutines.Job? = null
    @Volatile private var lastTypingSignalAt = 0L

    private fun startTypingLoop() {
        if (!_typingSoundsEnabled.value || !AppFeatureFlags.typingSoundEnabled.value || typingLoopPlayer != null) return
        val app = getApplication<Application>()
        typingLoopPlayer = runCatching {
            val custom = AppSoundStore.activeFile(app, AppSoundStore.TYPING)
            val player = if (custom != null) android.media.MediaPlayer().apply {
                setDataSource(custom.absolutePath); prepare()
            } else android.media.MediaPlayer.create(app, R.raw.typing_soft)
            player?.apply { isLooping = true; setVolume(.32f, .32f); start() }
        }.getOrNull()
        typingWatchdog?.cancel()
        typingWatchdog = viewModelScope.launch {
            while (typingLoopPlayer != null) {
                kotlinx.coroutines.delay(2_000)
                // A peer that crashed mid-typing never clears the flag: stop after 25 s without a lease refresh.
                if (System.currentTimeMillis() - lastTypingSignalAt > 25_000L) {
                    _isRecipientTyping.value = false
                    stopTypingLoop()
                }
            }
        }
    }

    fun stopTypingLoop() {
        typingWatchdog?.cancel(); typingWatchdog = null
        typingLoopPlayer?.let { runCatching { it.stop() }; runCatching { it.release() } }
        typingLoopPlayer = null
    }

    private fun stopListeningToTyping() {
        stopTypingLoop()
        val chatId = activeTypingChatId
        val recipientUid = activeTypingRecipientUid
        activeTypingListener?.let { listener ->
            if (!chatId.isNullOrBlank() && !recipientUid.isNullOrBlank()) {
                getDatabaseInstance().getReference("typing")
                    .child(chatId)
                    .child(recipientUid)
                    .removeEventListener(listener)
            }
        }
        activeTypingListener = null
        activeTypingChatId = null
        activeTypingRecipientUid = null
        _isRecipientTyping.value = false
    }

    private fun stopListeningToVoiceRecording() {
        val chatId = activeVoiceRecordingChatId
        val recipientUid = activeVoiceRecordingRecipientUid
        activeVoiceRecordingListener?.let { listener ->
            if (!chatId.isNullOrBlank() && !recipientUid.isNullOrBlank()) {
                getDatabaseInstance().getReference("voiceRecording")
                    .child(chatId)
                    .child(recipientUid)
                    .removeEventListener(listener)
            }
        }
        activeVoiceRecordingListener = null
        activeVoiceRecordingChatId = null
        activeVoiceRecordingRecipientUid = null
        _isRecipientVoiceRecording.value = false
    }

    private fun startListeningToChatTheme() {
        val chatId = activeChatId ?: return
        activeChatThemeListener?.let {
            getDatabaseInstance().getReference("chat_settings").child(chatId).child("theme").removeEventListener(it)
        }
        listenChatQuickReaction(chatId)
        val ref = getDatabaseInstance().getReference("chat_settings").child(chatId).child("theme")
        activeChatThemeListener = ref.addValueEventListener(object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                _chatTheme.value = snapshot.getValue(String::class.java)?.takeIf { it.isNotBlank() }
                    ?: ChatPreferences.defaultChatTheme.value
            }
            override fun onCancelled(error: DatabaseError) { _chatTheme.value = ChatPreferences.defaultChatTheme.value }
        })
    }

    fun updateChatQuickReaction(emoji: String) {
        val chatId = activeChatId ?: return
        val clean = emoji.trim().take(32)
        if (clean.isBlank()) return
        _chatQuickReaction.value = clean
        getDatabaseInstance().getReference("chat_settings").child(chatId).child("quickReaction").setValue(clean)
    }

    private fun listenChatQuickReaction(chatId: String) {
        activeQuickReactionListener?.let { (ref, l) -> ref.removeEventListener(l) }
        _chatQuickReaction.value = null
        val ref = getDatabaseInstance().getReference("chat_settings").child(chatId).child("quickReaction")
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) { _chatQuickReaction.value = (snapshot.value as? String)?.takeIf { it.isNotBlank() } }
            override fun onCancelled(error: DatabaseError) {}
        }
        ref.addValueEventListener(listener)
        activeQuickReactionListener = ref to listener

        activeReactionsListener?.let { (r, l) -> r.removeEventListener(l) }
        _chatReactions.value = emptyMap()
        val reactionsRef = getDatabaseInstance().getReference("chat_settings").child(chatId).child("reactions")
        val reactionsListener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                _chatReactions.value = snapshot.children.mapNotNull { msg ->
                    val key = msg.key ?: return@mapNotNull null
                    val byUser = msg.children.mapNotNull { u -> (u.value as? String)?.let { v -> (u.key ?: "") to v } }
                        .filter { it.first.isNotBlank() && it.second.isNotBlank() }.toMap()
                    if (byUser.isEmpty()) null else key to byUser
                }.toMap()
            }
            override fun onCancelled(error: DatabaseError) {}
        }
        reactionsRef.addValueEventListener(reactionsListener)
        activeReactionsListener = reactionsRef to reactionsListener
    }

    fun updateChatTheme(theme: String) {
        val chatId = activeChatId ?: return
        getDatabaseInstance().getReference("chat_settings").child(chatId).child("theme").setValue(theme)
    }

    // Sound effect players
    fun updateSoundPreferences(notificationSounds: Boolean, typingSounds: Boolean) {
        _notificationSoundsEnabled.value = notificationSounds
        _typingSoundsEnabled.value = typingSounds
        sharedPrefs.edit().putBoolean("notification_sounds", notificationSounds)
            .putBoolean("typing_sounds", typingSounds).apply()
    }

    fun playNotificationSound() {
        if (!_notificationSoundsEnabled.value) return
        if (AppSoundStore.playCustom(getApplication(), AppSoundStore.NOTIFICATION)) return
        try {
            val toneG = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 80)
            toneG.startTone(ToneGenerator.TONE_PROP_BEEP, 120)
        } catch (e: Exception) {
            Log.e("SOUND", "Error playing beep tone: ${e.message}")
        }
    }

    fun toggleMuteUser(uid: String) {
        val updated = _mutedUserIds.value.toMutableSet().apply { if (!add(uid)) remove(uid) }.toSet()
        _mutedUserIds.value = updated
        sharedPrefs.edit().putStringSet("muted_users", updated).apply()
    }

    fun playTypingSound() {
        if (!_typingSoundsEnabled.value) return
        if (AppSoundStore.playCustom(getApplication(), AppSoundStore.TYPING, .45f)) return
        try {
            android.media.MediaPlayer.create(getApplication(), R.raw.typing_soft)?.apply {
                setVolume(.35f, .35f)
                setOnCompletionListener { it.release() }
                start()
            }
        } catch (e: Exception) {
            Log.e("SOUND", "Error playing typing sound: ${e.message}")
        }
    }

    // Global in-app incoming message notifications (For chats other than the active screen)
    fun listenForInAppNotifications() {
        val currentUid = currentFirebaseUser()?.uid ?: return
        val notifRef = getDatabaseInstance().getReference("notifications").child(currentUid)

        globalNotificationListener = notifRef.addValueEventListener(object : ValueEventListener {
            private var isFirstLoad = true
            override fun onDataChange(snapshot: DataSnapshot) {
                if (snapshot.exists()) {
                    val senderId = snapshot.child("senderId").value as? String ?: ""
                    val senderName = snapshot.child("senderName").value as? String ?: ""
                    val text = snapshot.child("text").value as? String ?: ""
                    val timestamp = snapshot.child("timestamp").value as? Long ?: 0L

                    // Realtime incoming-call signal (works even when the push is late or lost).
                    if (snapshot.child("type").value == "incoming_call") {
                        val callId = snapshot.child("callId").value as? String ?: ""
                        val fresh = System.currentTimeMillis() - timestamp < 40_000L
                        if (!isFirstLoad && fresh && callId.isNotBlank() && senderId.isNotBlank()) {
                            val video = snapshot.child("video").value == true
                            val image = snapshot.child("senderImage").value as? String ?: ""
                            viewModelScope.launch {
                                // Give the normal push a moment; act only if it has not arrived.
                                kotlinx.coroutines.delay(2500)
                                val idle = CallEngine.state.value.status in listOf("idle", "ended", "declined", "missed", "failed")
                                if (idle && com.ebchat.service.IncomingCallRegistry.firstTime(callId)) {
                                    val app = getApplication<Application>()
                                    runCatching {
                                        getDatabaseInstance().getReference("calls").child(callId).child("status").get().addOnSuccessListener { status ->
                                            if (status.getValue(String::class.java) in listOf("calling", "ringing")) {
                                                getDatabaseInstance().getReference("calls").child(callId).child("status").setValue("ringing")
                                                com.ebchat.service.CallRingtoneController.start(app, callId)
                                                app.startActivity(
                                                    android.content.Intent(app, com.ebchat.call.IncomingCallActivity::class.java).apply {
                                                        action = "com.ebchat.SHOW_CALL"
                                                        flags = android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP
                                                        putExtra("callId", callId); putExtra("callerId", senderId)
                                                        putExtra("callerName", senderName.ifBlank { "Convo Chat user" }); putExtra("callerImage", image); putExtra("videoCall", video)
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        isFirstLoad = false
                        return
                    }

                    // Skip first load or notifications from the current active chat
                    if (!isFirstLoad && senderId.isNotBlank() && senderId != activeRecipientUser.value?.uid) {
                        _inAppNotification.value = InAppNotificationData(senderId, senderName, text, timestamp)
                        playNotificationSound()
                    }
                }
                isFirstLoad = false
            }
            override fun onCancelled(error: DatabaseError) {}
        })
    }

    fun dismissInAppNotification() {
        _inAppNotification.value = null
    }

    /**
     * Firestore is used only as a delivery queue. Every received item is first persisted
     * in Room and only then acknowledged by deleting the remote document.
     */
    private fun listenToActivityCenter(uid: String) {
        activityNotificationListener?.remove()
        friendRequestListener?.remove()
        notificationCacheJob?.cancel()

        notificationCacheJob = viewModelScope.launch {
            cacheDao.getNotifications(uid).collect { cached ->
                _activityNotifications.value = cached.map { it.toModel() }
            }
        }

        val inbox = FirebaseFirestore.getInstance().collection("users")
            .document(uid).collection("notifications")
        activityNotificationListener = inbox.addSnapshotListener { snapshot, error ->
            if (error != null || snapshot == null) return@addSnapshotListener
            snapshot.documents.forEach { doc ->
                val item = try {
                    ActivityNotification(
                        id = doc.id,
                        ownerId = doc.getString("ownerId") ?: uid,
                        actorId = doc.getString("actorId") ?: "",
                        actorName = doc.getString("actorName") ?: "Someone",
                        actorImageUrl = doc.getString("actorImageUrl") ?: "",
                        type = doc.getString("type") ?: "activity",
                        targetId = doc.getString("targetId") ?: "",
                        text = doc.getString("text") ?: "New activity",
                        timestamp = doc.getLong("timestamp") ?: System.currentTimeMillis()
                    )
                } catch (_: Exception) { null }
                if (item != null) {
                    viewModelScope.launch(Dispatchers.IO) {
                        try {
                            cacheDao.insertNotification(CachedActivityNotification.fromModel(item))
                            doc.reference.delete()
                        } catch (e: Exception) {
                            Log.e("ACTIVITY_CENTER", "Notification cache failed: ${e.message}")
                        }
                    }
                }
            }
        }

        friendRequestListener = FirebaseFirestore.getInstance().collection("friend_requests")
            .whereEqualTo("receiverId", uid)
            .addSnapshotListener { snapshot, _ ->
                _friendRequests.value = snapshot?.documents?.mapNotNull { doc ->
                    try {
                        FriendRequest(
                            id = doc.id,
                            senderId = doc.getString("senderId") ?: return@mapNotNull null,
                            receiverId = uid,
                            senderName = doc.getString("senderName") ?: "User",
                            senderImageUrl = doc.getString("senderImageUrl") ?: "",
                            status = doc.getString("status") ?: "pending",
                            timestamp = doc.getLong("timestamp") ?: 0L
                        )
                    } catch (_: Exception) { null }
                }?.filter { it.status == "pending" }?.sortedByDescending { it.timestamp } ?: emptyList()
            }

        sentFriendRequestListener?.remove()
        sentFriendRequestListener = FirebaseFirestore.getInstance().collection("friend_requests")
            .whereEqualTo("senderId", uid)
            .addSnapshotListener { snapshot, _ ->
                _sentFriendRequestIds.value = snapshot?.documents
                    ?.filter { (it.getString("status") ?: "pending") == "pending" }
                    ?.map { it.id }?.toSet() ?: emptySet()
            }

        messageRequestListener?.remove()
        messageRequestListener = FirebaseFirestore.getInstance().collection("message_requests")
            .whereEqualTo("receiverId", uid)
            .addSnapshotListener { snapshot, _ ->
                _messageRequests.value = snapshot?.documents?.mapNotNull { doc ->
                    try {
                        MessageRequest(
                            id = doc.id,
                            senderId = doc.getString("senderId") ?: return@mapNotNull null,
                            receiverId = uid,
                            senderName = doc.getString("senderName") ?: "User",
                            preview = doc.getString("preview") ?: "Message request",
                            status = doc.getString("status") ?: "pending",
                            timestamp = doc.getLong("timestamp") ?: 0L
                        )
                    } catch (_: Exception) { null }
                }?.filter { it.status == "pending" }?.sortedByDescending { it.timestamp } ?: emptyList()
            }

        sentMessageRequestListener?.remove()
        sentMessageRequestListener = FirebaseFirestore.getInstance().collection("message_requests")
            .whereEqualTo("senderId", uid)
            .addSnapshotListener { snapshot, _ ->
                _pendingMessageRequestRecipients.value = snapshot?.documents
                    ?.filter { (it.getString("status") ?: "pending") == "pending" }
                    ?.mapNotNull { it.getString("receiverId") }?.toSet() ?: emptySet()
            }
    }

    /** token → uid it was resolved for, so every push can carry who it is addressed to. */
    private val fcmTokenOwners = java.util.concurrent.ConcurrentHashMap<String, String>()

    private fun withUserFcmToken(uid: String, knownToken: String = "", onToken: (String) -> Unit) {
        if (knownToken.isNotBlank()) {
            fcmTokenOwners[knownToken] = uid
            onToken(knownToken)
            return
        }
        FirebaseFirestore.getInstance().collection("users").document(uid).get()
            .addOnSuccessListener { document ->
                val token = document.getString("fcmToken").orEmpty()
                if (token.isBlank()) {
                    Log.w("FCM_GATEWAY", "Recipient $uid has no FCM token")
                    _gatewayHealth.value = GatewayHealth(message = "Recipient has not registered an FCM token yet")
                } else { fcmTokenOwners[token] = uid; onToken(token) }
            }
            .addOnFailureListener {
                Log.e("FCM_GATEWAY", "Could not load recipient token: ${it.message}")
                _gatewayHealth.value = GatewayHealth(message = "Could not load recipient notification token")
            }
    }


    /** Sends an activity notification to everyone tagged with @username (max 10 per message). */
    fun notifyMentionedUsers(text: String, targetId: String, where: String, allowedUids: List<String>? = null) {
        val handles = Mentions.mentionedUsernames(text)
        if (handles.isEmpty()) return
        val me = getCurrentUserOrFallback() ?: return
        _usersState.value
            .filter { it.username.lowercase() in handles && it.uid != me.uid && (allowedUids == null || it.uid in allowedUids) }
            .take(10)
            .forEach { createActivityNotification(it.uid, "mention", targetId, "${me.name} mentioned you $where") }
    }

    private fun createActivityNotification(ownerId: String, type: String, targetId: String, text: String) {
        val actor = getCurrentUserOrFallback() ?: return
        if (ownerId.isBlank() || ownerId == actor.uid) return
        val ref = FirebaseFirestore.getInstance().collection("users")
            .document(ownerId).collection("notifications").document()
        ref.set(ActivityNotification(
            id = ref.id,
            ownerId = ownerId,
            actorId = actor.uid,
            actorName = actor.name,
            actorImageUrl = actor.profileImageUrl,
            type = type,
            targetId = targetId,
            text = text,
            timestamp = System.currentTimeMillis()
        )).addOnSuccessListener {
            withUserFcmToken(ownerId) { recipientToken ->
                triggerFcmGatewayNotification(
                    gatewayUrl = routed("push"),
                    targetToken = recipientToken,
                    senderName = actor.name,
                    messageBody = text,
                    senderId = actor.uid,
                    senderProfileUrl = actor.profileImageUrl,
                    notificationType = type,
                    targetId = targetId
                )
            }
        }.addOnFailureListener { Log.e("ACTIVITY_CENTER", "Delivery failed: ${it.message}") }
    }

    fun requestOpenActivityCenter() { _openActivityCenterSignal.value = System.currentTimeMillis() }

    fun markAllActivityRead() {
        val uid = currentFirebaseUser()?.uid ?: return
        viewModelScope.launch(Dispatchers.IO) { cacheDao.markAllNotificationsRead(uid) }
    }

    fun markActivityRead(id: String) {
        viewModelScope.launch(Dispatchers.IO) { cacheDao.markNotificationRead(id) }
    }

    fun selectProfile(user: User?) { _selectedProfile.value = user }

    fun loadUserById(uid: String, onResult: (User?) -> Unit) {
        val cleanUid = uid.trim()
        if (cleanUid.isBlank()) {
            onResult(null)
            return
        }
        FirebaseFirestore.getInstance().collection("users").document(cleanUid).get()
            .addOnSuccessListener { document ->
                val user = if (document.exists()) {
                    runCatching { document.toObject(User::class.java) }.getOrNull()
                } else null
                onResult(user)
            }
            .addOnFailureListener { error ->
                Log.w("PROFILE_LOOKUP", "Could not load scanned profile: ${error.message}")
                onResult(null)
            }
    }

    fun sendFriendRequest(target: User, onResult: (Boolean, String) -> Unit = { _, _ -> }) {
        val me = getCurrentUserOrFallback() ?: return onResult(false, "Please sign in again")
        if (target.uid == me.uid || me.friends.contains(target.uid)) return onResult(false, "Already connected")
        val requestId = "${me.uid}_${target.uid}"
        val request = FriendRequest(requestId, me.uid, target.uid, me.name, me.profileImageUrl, "pending", System.currentTimeMillis())
        FirebaseFirestore.getInstance().collection("friend_requests").document(requestId).set(request)
            .addOnSuccessListener {
                createActivityNotification(target.uid, "friend_request", requestId, "sent you a friend request")
                onResult(true, "Friend request sent")
            }.addOnFailureListener { onResult(false, it.localizedMessage ?: "Request failed") }
    }

    fun toggleFollow(target: User) {
        val me = getCurrentUserOrFallback() ?: return
        if (target.uid == me.uid) return
        val following = me.following.contains(target.uid)
        val firestore = FirebaseFirestore.getInstance()
        val batch = firestore.batch()
        batch.update(firestore.collection("users").document(me.uid), "following", if (following) FieldValue.arrayRemove(target.uid) else FieldValue.arrayUnion(target.uid))
        batch.update(firestore.collection("users").document(target.uid), mapOf(
            "followers" to if (following) FieldValue.arrayRemove(me.uid) else FieldValue.arrayUnion(me.uid),
            "followerGrowth" to FieldValue.increment(if (following) -1L else 1L)
        ))
        batch.commit().addOnSuccessListener {
            if (!following) createActivityNotification(target.uid, "new_follower", me.uid, "started following you")
        }
    }

    fun cancelFriendRequest(targetUid: String, onComplete: (Boolean) -> Unit = {}) {
        val myUid = currentFirebaseUser()?.uid ?: return onComplete(false)
        FirebaseFirestore.getInstance().collection("friend_requests").document("${myUid}_${targetUid}")
            .delete().addOnSuccessListener { onComplete(true) }.addOnFailureListener { onComplete(false) }
    }

    fun respondToFriendRequest(request: FriendRequest, accept: Boolean) {
        val myUid = currentFirebaseUser()?.uid ?: return
        val firestore = FirebaseFirestore.getInstance()
        if (accept) {
            val batch = firestore.batch()
            batch.update(firestore.collection("users").document(myUid), "friends", FieldValue.arrayUnion(request.senderId))
            batch.update(firestore.collection("users").document(request.senderId), "friends", FieldValue.arrayUnion(myUid))
            batch.delete(firestore.collection("friend_requests").document(request.id))
            batch.commit().addOnSuccessListener {
                _currentUserState.value = _currentUserState.value?.copy(
                    friends = (_currentUserState.value?.friends.orEmpty() + request.senderId).distinct()
                )
                createActivityNotification(request.senderId, "friend_accepted", myUid, "accepted your friend request")
            }
        } else {
            firestore.collection("friend_requests").document(request.id).delete()
        }
    }

    fun respondToMessageRequest(request: MessageRequest, accept: Boolean) {
        val myUid = currentFirebaseUser()?.uid ?: return
        val ref = FirebaseFirestore.getInstance().collection("message_requests").document(request.id)
        if (!accept) {
            ref.delete()
            return
        }
        val chatId = listOf(myUid, request.senderId).sorted().joinToString("_")
        val messageRef = getDatabaseInstance().getReference("chats").child(chatId).child("messages")
        val messageId = messageRef.push().key ?: UUID.randomUUID().toString()
        val message = Message(
            messageId = messageId,
            senderId = request.senderId,
            senderName = request.senderName,
            text = request.preview,
            timestamp = request.timestamp
        )
        messageRef.child(messageId).setValue(message).addOnSuccessListener {
            ref.delete()
            createActivityNotification(request.senderId, "message_accepted", myUid, "accepted your message request")
        }
    }

    fun replyToMessageRequest(request: MessageRequest, reply: String, onComplete: (Boolean) -> Unit = {}) {
        val me = getCurrentUserOrFallback() ?: return onComplete(false)
        if (reply.isBlank()) return onComplete(false)
        val chatId = listOf(me.uid, request.senderId).sorted().joinToString("_")
        val messagesRef = getDatabaseInstance().getReference("chats").child(chatId).child("messages")
        val originalId = messagesRef.push().key ?: UUID.randomUUID().toString()
        val replyId = messagesRef.push().key ?: UUID.randomUUID().toString()
        val original = Message(messageId = originalId, senderId = request.senderId, senderName = request.senderName, text = request.preview, timestamp = request.timestamp)
        val response = Message(messageId = replyId, senderId = me.uid, senderName = me.name, senderUsername = me.username, text = reply.trim(), timestamp = System.currentTimeMillis())
        messagesRef.updateChildren(mapOf(originalId to original, replyId to response)).addOnSuccessListener {
            FirebaseFirestore.getInstance().collection("message_requests").document(request.id).delete()
            createActivityNotification(request.senderId, "message_accepted", me.uid, "replied to and accepted your message request")
            withUserFcmToken(request.senderId) { token -> triggerFcmGatewayNotification(routed("push"), token, me.name, reply.trim(), me.uid, me.profileImageUrl, "message", replyId) }
            onComplete(true)
        }.addOnFailureListener { onComplete(false) }
    }

    fun spotlightStory(story: Story, onResult: (Boolean, String) -> Unit = { _, _ -> }) {
        val me = getCurrentUserOrFallback() ?: return onResult(false, "Sign in again")
        val active = me.isPremium && (me.premiumPlan == "lifetime" || me.premiumUntil > System.currentTimeMillis())
        if (!active || story.senderId != me.uid) return onResult(false, "Premium is required")
        val weekAgo = System.currentTimeMillis() - 7L * 24 * 60 * 60 * 1000
        val usedThisWeek = _storiesState.value.any { it.senderId == me.uid && it.spotlightUntil > weekAgo }
        if (usedThisWeek) return onResult(false, "Weekly spotlight already used")
        val until = System.currentTimeMillis() + 24L * 60 * 60 * 1000
        FirebaseFirestore.getInstance().collection("stories").document(story.id).update("spotlightUntil", until)
            .addOnSuccessListener { onResult(true, "Story spotlighted for 24 hours") }
            .addOnFailureListener { onResult(false, it.localizedMessage ?: "Spotlight failed") }
    }

    /**
     * Phase F (§8.4): Premium story highlight — pins one of your own stories so it
     * never expires after 12 hours. Premium-gated and own-story-only, mirroring
     * [spotlightStory]; a free user gets "Premium is required", never a fake pin.
     */
    fun toggleStoryHighlight(story: Story, onResult: (Boolean, String) -> Unit = { _, _ -> }) {
        val me = getCurrentUserOrFallback() ?: return onResult(false, "Sign in again")
        val active = hasActivePremiumEntitlement()
        if (!active || story.senderId != me.uid) return onResult(false, "Story highlights are part of Convo Premium")
        FirebaseFirestore.getInstance().collection("stories").document(story.id)
            .update("highlighted", !story.highlighted)
            .addOnSuccessListener { onResult(true, if (story.highlighted) "Highlight removed" else "Story highlighted — it will not expire") }
            .addOnFailureListener { onResult(false, it.localizedMessage ?: "Highlight failed") }
    }
    /**
     * v7.1 Phase F — Premium profile music (§8.4): one audio-library track on the
     * owner's profile. Premium-gated here, not just in the UI. Firestore rules let
     * an owner update these three fields on their own doc (they are not in the
     * blocked list in firestore.rules), so no rules change is needed.
     */
    fun setProfileMusic(track: AudioTrack, onDone: (Boolean, String) -> Unit = { _, _ -> }) {
        val me = getCurrentUserOrFallback() ?: return onDone(false, "Sign in again")
        if (!me.isPremiumActive()) return onDone(false, "Premium is required for profile music")
        val uid = me.uid
        FirebaseFirestore.getInstance().collection("users").document(uid)
            .update(
                mapOf(
                    "profileMusicUrl" to track.url.take(500),
                    "profileMusicTitle" to track.title.take(120),
                    "profileMusicArtist" to track.artist.take(120)
                )
            )
            .addOnSuccessListener {
                _currentUserState.value = me.copy(
                    profileMusicUrl = track.url,
                    profileMusicTitle = track.title,
                    profileMusicArtist = track.artist
                )
                onDone(true, "Profile music saved")
            }
            .addOnFailureListener { onDone(false, it.localizedMessage ?: "Could not save profile music") }
    }

    fun clearProfileMusic(onDone: (Boolean, String) -> Unit = { _, _ -> }) {
        val me = getCurrentUserOrFallback() ?: return onDone(false, "Sign in again")
        val uid = me.uid
        FirebaseFirestore.getInstance().collection("users").document(uid)
            .update(mapOf("profileMusicUrl" to "", "profileMusicTitle" to "", "profileMusicArtist" to ""))
            .addOnSuccessListener {
                _currentUserState.value = me.copy(profileMusicUrl = "", profileMusicTitle = "", profileMusicArtist = "")
                onDone(true, "Profile music removed")
            }
            .addOnFailureListener { onDone(false, it.localizedMessage ?: "Could not remove profile music") }
    }

    fun recordStoryView(story: Story) {
        val me = getCurrentUserOrFallback() ?: return
        val premiumActive = me.isPremium && (me.premiumPlan == "lifetime" || me.premiumUntil > System.currentTimeMillis())
        val anonymous = premiumActive && sharedPrefs.getBoolean("premium_anonymous_story", false)
        if (story.senderId == me.uid || anonymous) return
        val ref = FirebaseFirestore.getInstance().collection("stories").document(story.id)
        ref.update(mapOf(
            "viewers" to FieldValue.arrayUnion(me.uid),
            "viewCounts.${me.uid}" to FieldValue.increment(1)
        )).addOnSuccessListener {
            if (!story.viewers.contains(me.uid)) createActivityNotification(story.senderId, "story_view", story.id, "viewed your story")
        }
    }

    // Sending, editing, and replying to messages
    private fun ensureDirectChatMembership(chatId: String, firstUid: String, secondUid: String) {
        getDatabaseInstance().getReference("chats").child(chatId).child("members")
            .updateChildren(mapOf(firstUid to true, secondUid to true))
    }

    fun sendMessage(
        recipientUser: User,
        text: String,
        imageUrl: String? = null,
        voiceUrl: String? = null,
        voiceDurationSec: Int? = null,
        fileUrl: String? = null,
        fileName: String? = null,
        fileMimeType: String? = null,
        fileSize: Long? = null,
        viewOnce: Boolean = false,
        replyToId: String? = null,
        replyToText: String? = null,
        replyToSenderName: String? = null,
        messageIdOverride: String? = null
    ) {
        val currentUser = _currentUserState.value ?: return
        val chatId = activeChatId ?: return
        if (text.isBlank() && imageUrl == null && voiceUrl == null && fileUrl == null) return

        val isEstablishedConversation = currentUser.friends.contains(recipientUser.uid) || _chatMessagesState.value.isNotEmpty()
        // Phase B (plan §3): admin ↔ anyone skips the request flow entirely —
        // the admin may message a stranger, and anyone may message the admin.
        // Non-admin → non-admin stranger keeps the old request flow below.
        if (!isEstablishedConversation && !AdminMessagingGate.bypassFor(AdminAccess.isAdmin(), recipientUser)) {
            val preview = when {
                text.isNotBlank() -> text.trim()
                imageUrl != null -> "Photo request"
                voiceUrl != null -> "Voice message request"
                fileUrl != null -> "File request"
                else -> "Message request"
            }
            val requestId = "${currentUser.uid}_${recipientUser.uid}"
            FirebaseFirestore.getInstance().collection("message_requests").document(requestId)
                .set(MessageRequest(requestId, currentUser.uid, recipientUser.uid, currentUser.name, preview, "pending", System.currentTimeMillis()))
                .addOnSuccessListener {
                    createActivityNotification(recipientUser.uid, "message_request", requestId, "sent you a message request")
                }
            return
        }
        // Phase B: the admin may message strangers without a request, but never in
        // bulk — at most 10 first messages to new people a minute (broadcast is a
        // separate feature). Replies inside an established chat are never limited.
        if (!isEstablishedConversation && AdminAccess.isAdmin() && !adminStrangerLimiter.trySend(System.currentTimeMillis())) {
            android.widget.Toast.makeText(getApplication(), "Slow down — you can message up to 10 new people a minute", android.widget.Toast.LENGTH_LONG).show()
            return
        }

        ensureDirectChatMembership(chatId, currentUser.uid, recipientUser.uid)
        val chatRef = getDatabaseInstance().getReference("chats")
            .child(chatId)
            .child("messages")

        val messageId = messageIdOverride ?: chatRef.push().key ?: UUID.randomUUID().toString()
        val sentAt = System.currentTimeMillis()
        _messageDeliveryStates.update { it + (messageId to "pending") }
        val message = Message(
            messageId = messageId,
            senderId = currentUser.uid,
            senderName = currentUser.name,
            senderUsername = currentUser.username,
            text = text,
            timestamp = sentAt,
            edited = false,
            replyToId = replyToId,
            replyToText = replyToText,
            replyToSenderName = replyToSenderName,
            imageUrl = imageUrl,
            voiceUrl = voiceUrl,
            voiceDurationSec = voiceDurationSec,
            fileUrl = fileUrl, remoteFileUrl = fileUrl, fileName = fileName,
            fileMimeType = fileMimeType, fileSize = fileSize,
            viewOnce = viewOnce,
            deliveredToRecipient = false,
            expiresAt = outgoingExpiryAt(sentAt)
        )

        // Sender owns an immediate durable copy; uploaded media points to the app-private file.
        val localMessage = message.copy(
            imageUrl = imageUrl?.let { localUploadFiles[it] ?: it },
            voiceUrl = voiceUrl?.let { localUploadFiles[it] ?: it },
            fileUrl = fileUrl?.let { localUploadFiles[it] ?: it }
        )
        viewModelScope.launch(Dispatchers.IO) {
            cacheDao.insertMessage(CachedMessage.fromMessage(localMessage, chatId))
        }
        _chatMessagesState.value = (_chatMessagesState.value.filterNot { it.messageId == messageId } + localMessage).sortedBy { it.timestamp }

        fun relay(payload: Message) = chatRef.child(messageId).setValue(payload)
            .addOnSuccessListener {
                _messageDeliveryStates.update { it + (messageId to "sent") }
                // Update unread count for recipient
                val unreadRef = getDatabaseInstance().getReference("unread_counts")
                    .child(recipientUser.uid).child(currentUser.uid)
                unreadRef.get().addOnSuccessListener { snapshot ->
                    val currentCount = snapshot.getValue(Int::class.java) ?: 0
                    unreadRef.setValue(currentCount + 1)
                }

                // Instantly notify recipient under /notifications RTDB key
                getDatabaseInstance().getReference("notifications").child(recipientUser.uid)
                    .setValue(mapOf(
                        "senderId" to currentUser.uid,
                        "senderName" to currentUser.name,
                        "text" to if (payload.cloudText) "New message" else if (fileUrl != null) "File: ${fileName ?: "attachment"}" else if (voiceUrl != null) "Voice message" else if (imageUrl != null) "Photo" else if (com.ebchat.location.LocationShare.parse(text) != null) (if (com.ebchat.location.LocationShare.parse(text)!!.isLive) "Shared a live location" else "Shared a location") else text,
                        "timestamp" to System.currentTimeMillis()
                    ))

                // Sender resolves the recipient profile token and posts it directly to the
                // authenticated Worker. The Worker performs no Firestore lookup.
                withUserFcmToken(recipientUser.uid, recipientUser.fcmToken) { recipientToken ->
                    triggerFcmGatewayNotification(
                        gatewayUrl = routed("push"),
                        targetToken = recipientToken,
                        senderName = currentUser.name,
                        messageBody = if (fileUrl != null) "File: ${fileName ?: "attachment"}" else if (voiceUrl != null) "Voice message" else if (imageUrl != null) "Photo" else if (com.ebchat.location.LocationShare.parse(text) != null) (if (com.ebchat.location.LocationShare.parse(text)!!.isLive) "Shared a live location" else "Shared a location") else text,
                        senderId = currentUser.uid,
                        senderProfileUrl = currentUser.profileImageUrl,
                        notificationType = "message",
                        targetId = messageId,
                        // Rich notification: the recipient's phone shows the photo itself.
                        extraData = imageUrl?.takeIf { it.startsWith("https://") }
                            ?.let { mapOf("imageUrl" to it, "previewKind" to "photo") } ?: emptyMap()
                    )
                }
                registerOnlineWatchIfOffline(recipientUser.uid, currentUser)
                if (text.isNotBlank() && imageUrl == null && voiceUrl == null && fileUrl == null) {
                    maybeRequestAdminAutoReply(recipientUser, chatId, messageId, text, currentUser)
                }
                maybeRequestAwayReply(recipientUser, chatId, currentUser)
            }
            .addOnFailureListener { error ->
                _messageDeliveryStates.update { it + (messageId to "failed") }
                Log.w("ChatViewModel", "Message send failed: $messageId", error)
            }

        // Cloud backup ON: plain text/emoji bodies go to Cloudflare D1 first; the RTDB relay then
        // carries only metadata. Any cloud failure falls back to the classic RTDB payload.
        val cloudEligible = CloudMessageStore.enabled.value && text.isNotBlank() && imageUrl == null && voiceUrl == null && fileUrl == null
        if (!cloudEligible) relay(message)
        else viewModelScope.launch {
            val stored = CloudMessageStore.put(chatId, messageId, text, sentAt)
            relay(if (stored) message.copy(text = "", cloudText = true, replyToText = null) else message)
        }
    }

    fun scheduleMessage(
        recipientUser: User,
        text: String,
        triggerAt: Long,
        onScheduled: (String) -> Unit = {}
    ) {
        val currentUser = _currentUserState.value ?: return
        val chatId = activeChatId ?: return
        val cleaned = text.trim().take(10000)
        if (cleaned.isBlank() || triggerAt <= System.currentTimeMillis() + 5_000L) return
        val id = getApplication<Application>().scheduleMessage(
            senderId = currentUser.uid,
            senderName = currentUser.name,
            senderUsername = currentUser.username,
            recipientUid = recipientUser.uid,
            chatId = chatId,
            text = cleaned,
            triggerAt = triggerAt,
            expiresAt = outgoingExpiryAt(triggerAt)
        )
        onScheduled(id)
    }

    fun retryMessage(recipientUser: User, message: Message) {
        sendMessage(
            recipientUser = recipientUser,
            text = message.text,
            imageUrl = message.imageUrl?.takeIf { it.startsWith("http") },
            voiceUrl = (message.remoteVoiceUrl ?: message.voiceUrl)?.takeIf { it.startsWith("http") },
            voiceDurationSec = message.voiceDurationSec,
            fileUrl = (message.remoteFileUrl ?: message.fileUrl)?.takeIf { it.startsWith("http") },
            fileName = message.fileName,
            fileMimeType = message.fileMimeType,
            fileSize = message.fileSize,
            replyToId = message.replyToId,
            replyToText = message.replyToText,
            replyToSenderName = message.replyToSenderName,
            messageIdOverride = message.messageId
        )
    }

    fun forwardMessage(target: User, original: Message) {
        val sender = getCurrentUserOrFallback() ?: return
        val chatId = listOf(sender.uid, target.uid).sorted().joinToString("_")
        val ref = getDatabaseInstance().getReference("chats").child(chatId).child("messages")
        val id = ref.push().key ?: UUID.randomUUID().toString()
        val forwardImage = original.imageUrl?.takeIf { it.startsWith("http") }
        val forwardVoice = (original.remoteVoiceUrl ?: original.voiceUrl)?.takeIf { it.startsWith("http") }
        val text = when {
            original.text.isNotBlank() -> original.text
            forwardImage != null -> "Forwarded photo"
            forwardVoice != null -> "Forwarded voice message"
            else -> "Forwarded attachment is only available on the original device"
        }
        val message = Message(
            messageId = id, senderId = sender.uid, senderName = sender.name,
            senderUsername = sender.username, text = text, timestamp = System.currentTimeMillis(),
            imageUrl = forwardImage, voiceUrl = forwardVoice, voiceDurationSec = original.voiceDurationSec,
            deliveredToRecipient = false,
            expiresAt = outgoingExpiryAt()
        )
        ref.child(id).setValue(message).addOnSuccessListener {
            viewModelScope.launch(Dispatchers.IO) { cacheDao.insertMessage(CachedMessage.fromMessage(message, chatId)) }
            withUserFcmToken(target.uid, target.fcmToken) { token ->
                triggerFcmGatewayNotification(
                    gatewayUrl = routed("push"), targetToken = token,
                    senderName = sender.name, messageBody = "Forwarded: $text",
                    senderId = sender.uid, senderProfileUrl = sender.profileImageUrl,
                    notificationType = "message", targetId = id
                )
            }
        }
    }

    fun sendExternalShareToUser(target: User, payload: IncomingSharePayload, onComplete: (Boolean, String) -> Unit = { _, _ -> }) {
        val me=getCurrentUserOrFallback()?:return onComplete(false,"Sign in again")
        fun write(text:String,fileUrl:String?=null,fileName:String?=null,mime:String?=null,size:Long?=null,imageUrl:String?=null){
            val chatId=listOf(me.uid,target.uid).sorted().joinToString("_");val ref=getDatabaseInstance().getReference("chats").child(chatId).child("messages");val id=ref.push().key?:UUID.randomUUID().toString()
            val msg=Message(messageId=id,senderId=me.uid,senderName=me.name,senderUsername=me.username,text=text,timestamp=System.currentTimeMillis(),imageUrl=imageUrl,fileUrl=fileUrl,remoteFileUrl=fileUrl,fileName=fileName,fileMimeType=mime,fileSize=size,deliveredToRecipient=false,expiresAt=outgoingExpiryAt())
            ref.child(id).setValue(msg).addOnSuccessListener{withUserFcmToken(target.uid,target.fcmToken){token->triggerFcmGatewayNotification(routed("push"),token,me.name,if(fileUrl!=null||imageUrl!=null)"Shared an attachment" else text,me.uid,me.profileImageUrl,"message",id)};onComplete(true,"Sent to ${target.name}")}.addOnFailureListener{onComplete(false,"Send failed")}
        }
        val uri=payload.uris.firstOrNull()
        if(uri==null){write(payload.text);return}
        val resolver=getApplication<Application>().contentResolver;var name="shared_${System.currentTimeMillis()}";var size=-1L
        resolver.query(uri,arrayOf(android.provider.OpenableColumns.DISPLAY_NAME,android.provider.OpenableColumns.SIZE),null,null,null)?.use{if(it.moveToFirst()){name=it.getString(0)?:name;if(!it.isNull(1))size=it.getLong(1)}}
        val mime=resolver.getType(uri)?:payload.mimeType
        // v5.5: the shared file gets a live upload bubble (percent + time left) inside the chat it
        // is going to, exactly like files picked from inside the chat. Before, nothing was shown.
        val shareChatId = listOf(me.uid, target.uid).sorted().joinToString("_")
        val uploadId = "up_${System.currentTimeMillis()}_${(1000..9999).random()}"
        val kind = if (mime.startsWith("image/")) "photo" else "file"
        _outgoingUploads.update { it + OutgoingUpload(uploadId, shareChatId, kind, name, uri.toString().takeIf { mime.startsWith("image/") }, size.coerceAtLeast(0L)) }
        fun run() {
            uploadUriToSupabase(uri, name, mime, size,
                { percent, eta -> updateOutgoingUpload(uploadId, percent, eta) },
                { url ->
                    dismissOutgoingUpload(uploadId)
                    if (mime.startsWith("image/")) write(payload.text, imageUrl = url) else write(payload.text, url, name, mime, size)
                },
                { error -> failOutgoingUpload(uploadId, error) { run() }; onComplete(false, error) }
            )
        }
        run()
    }

    fun sendPostToUser(target: User, post: Post, onComplete: (Boolean) -> Unit = {}) {
        val me = getCurrentUserOrFallback() ?: return onComplete(false)
        val chatId = listOf(me.uid, target.uid).sorted().joinToString("_")
        val ref = getDatabaseInstance().getReference("chats").child(chatId).child("messages")
        val id = ref.push().key ?: UUID.randomUUID().toString()
        val link = "convochat://post/${post.id}"
        val message = Message(messageId=id,senderId=me.uid,senderName=me.name,senderUsername=me.username,text="Shared post: ${post.title.ifBlank { "Shared a post" }}\n${post.text.take(220)}\n$link",timestamp=System.currentTimeMillis(),imageUrl=post.imageUrl.takeIf{it.isNotBlank()},deliveredToRecipient=false,expiresAt=outgoingExpiryAt())
        ref.child(id).setValue(message).addOnSuccessListener { withUserFcmToken(target.uid,target.fcmToken){token->triggerFcmGatewayNotification(routed("push"),token,me.name,"Shared a Convo post",me.uid,me.profileImageUrl,"message",id)};onComplete(true) }.addOnFailureListener{onComplete(false)}
    }

    fun editMessage(recipientUid: String, messageId: String, newText: String) {
        val currentUid = currentFirebaseUser()?.uid ?: return
        val sortedUids = listOf(currentUid, recipientUid).sorted()
        val chatId = "${sortedUids[0]}_${sortedUids[1]}"

        val messageRef = getDatabaseInstance().getReference("chats")
            .child(chatId)
            .child("messages")
            .child(messageId)

        val cleanedText = newText.trim().take(10000)
        if (cleanedText.isBlank()) return
        // Optimistic local update so the edit shows immediately even after the relay node is gone.
        _chatMessagesState.value = _chatMessagesState.value.map { if (it.messageId == messageId) it.copy(text = cleanedText, edited = true) else it }
        viewModelScope.launch(Dispatchers.IO) { runCatching { cacheDao.getMessagesForChat(chatId).firstOrNull()?.firstOrNull { it.messageId == messageId }?.let { row -> cacheDao.insertMessage(CachedMessage.fromMessage(row.toMessage().copy(text = cleanedText, edited = true), chatId)) } } }
        if (CloudMessageStore.enabled.value) {
            viewModelScope.launch {
                if (CloudMessageStore.put(chatId, messageId, cleanedText, System.currentTimeMillis())) {
                    messageRef.get().addOnSuccessListener { snap ->
                        if (snap.exists()) messageRef.updateChildren(mapOf("text" to "", "cloudText" to true, "edited" to true))
                    }
                }
            }
            return
        }
        messageRef.get().addOnSuccessListener { snapshot ->
            val previousText = snapshot.child("text").getValue(String::class.java).orEmpty()
            val existingHistory = snapshot.child("editHistory").children.mapNotNull { item ->
                val text = item.child("text").getValue(String::class.java) ?: return@mapNotNull null
                MessageEditRecord(
                    text = text,
                    editedAt = item.child("editedAt").getValue(Long::class.java) ?: 0L,
                    editedBy = item.child("editedBy").getValue(String::class.java).orEmpty()
                )
            }.toMutableList()
            if (previousText.isNotBlank() && previousText != cleanedText) {
                existingHistory += MessageEditRecord(
                    text = previousText,
                    editedAt = System.currentTimeMillis(),
                    editedBy = currentUid
                )
            }
            messageRef.updateChildren(
                mapOf(
                    "text" to cleanedText,
                    "edited" to true,
                    "editHistory" to existingHistory.takeLast(20).map { record ->
                        mapOf("text" to record.text, "editedAt" to record.editedAt, "editedBy" to record.editedBy)
                    }
                )
            )
        }
    }

    fun deleteMessage(recipientUid: String, messageId: String) {
        val currentUid = currentFirebaseUser()?.uid ?: return
        val sortedUids = listOf(currentUid, recipientUid).sorted()
        val chatId = "${sortedUids[0]}_${sortedUids[1]}"

        val messageRef = getDatabaseInstance().getReference("chats")
            .child(chatId)
            .child("messages")
            .child(messageId)
        
        messageRef.removeValue()
        if (CloudMessageStore.enabled.value) viewModelScope.launch { CloudMessageStore.delete(chatId, listOf(messageId)) }
    }

    // ---- v7 smart features: persist an already-transformed Message copy ----
    // (MessageActions.applyEdit / applyDeleteForEveryone / markViewOnceOpened /
    // withTranslation all return a copy; this writes that copy to RTDB + the
    // local Room cache and updates the in-memory list optimistically. The
    // plain-text edit path still goes through editMessage(), which also keeps
    // editHistory and the CloudMessageStore in sync.)

    /** Persists a full [Message] copy (edit / delete-for-everyone / view-once / translation). */
    fun updateMessage(message: Message, recipientUid: String? = null) {
        val chatId = activeChatId ?: recipientUid?.let { chatIdWith(it) } ?: return
        _chatMessagesState.value = _chatMessagesState.value.map { if (it.messageId == message.messageId) message else it }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { cacheDao.insertMessage(CachedMessage.fromMessage(message, chatId)) }
        }
        getDatabaseInstance().getReference("chats").child(chatId).child("messages")
            .child(message.messageId).setValue(message)
    }

    /** Delete for everyone (v7): clears the body/media, keeps a "deleted" placeholder. */
    fun deleteMessageForEveryone(recipientUid: String, message: Message) {
        val currentUid = currentFirebaseUser()?.uid ?: return
        val deleted = MessageActions.applyDeleteForEveryone(message, System.currentTimeMillis(), currentUid) ?: return
        updateMessage(deleted, recipientUid)
        if (CloudMessageStore.enabled.value) {
            chatIdWith(recipientUid)?.let { chatId ->
                viewModelScope.launch { CloudMessageStore.delete(chatId, listOf(message.messageId)) }
            }
        }
    }

    /** Delete for me (v7): local only — the server copy is untouched. */
    fun hideMessageForMe(messageId: String) {
        _chatMessagesState.value = _chatMessagesState.value.filterNot { it.messageId == messageId }
    }

    /** View-once opened (v7): strips the media URL from the stored message BEFORE the viewer shows it. */
    fun markViewOnceOpened(recipientUid: String, message: Message): Message? {
        val currentUid = currentFirebaseUser()?.uid ?: return null
        val opened = MessageActions.markViewOnceOpened(message, System.currentTimeMillis()) ?: return null
        updateMessage(opened, recipientUid)
        return opened
    }

    // ---- v7 resumable uploads (docs/UPLOADS-V7.md) ----
    // No client-side size limit: files go up in 8 MiB chunks with pause /
    // resume / retry. Falls back to the single-shot path when the Storage
    // Worker is not configured (or the file size is unknown).

    private val _resumableProgress = MutableStateFlow<Map<String, UploadProgress>>(emptyMap())
    /** Live progress for every resumable upload, keyed by job id. */
    val resumableUploads: StateFlow<Map<String, UploadProgress>> = _resumableProgress.asStateFlow()
    private var resumableManagerUrl: String? = null
    private var resumableManagerInstance: ResumableUploadManager? = null
    /** jobId -> recipient uid, so ChatScreen can show a job only in its own chat. */
    private val resumableJobRecipients = ConcurrentHashMap<String, String>()
    /** jobId -> (recipient, fileName, mime, size, viewOnce); consumed once on DONE. */
    private val resumableJobContext = ConcurrentHashMap<String, ResumableJobContext>()
    private val resumableCompleted = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())

    private data class ResumableJobContext(
        val recipient: User,
        val fileName: String,
        val mime: String,
        val size: Long,
        val viewOnce: Boolean
    )

    private suspend fun currentIdToken(): String? {
        val user = currentFirebaseUser() ?: return null
        return runCatching {
            withContext(Dispatchers.IO) { Tasks.await(user.getIdToken(false)) }.token
        }.getOrNull()
    }

    /** One manager per Storage Worker URL; recreated if the admin changes the URL. */
    fun resumableManager(): ResumableUploadManager? {
        val url = _storageRoutingConfig.value.storageWorkerUrl.trim().trimEnd('/')
        if (url.isBlank()) return null
        if (resumableManagerInstance == null || resumableManagerUrl != url) {
            resumableManagerUrl = url
            val manager = ResumableUploadManager(
                context = getApplication(),
                storageWorkerBaseUrl = url,
                idTokenProvider = { currentIdToken() }
            )
            resumableManagerInstance = manager
            viewModelScope.launch { manager.progress.collect { _resumableProgress.value = it } }
        }
        return resumableManagerInstance
    }

    /** Which chat a resumable job belongs to (recipient uid), or null if unknown. */
    fun resumableJobRecipient(jobId: String): String? = resumableJobRecipients[jobId]

    fun pauseResumableUpload(jobId: String) {
        viewModelScope.launch { runCatching { resumableManager()?.pause(jobId) } }
    }

    fun resumeResumableUpload(jobId: String) {
        viewModelScope.launch { runCatching { resumableManager()?.resume(jobId) } }
    }

    fun retryResumableUpload(jobId: String) {
        viewModelScope.launch { runCatching { resumableManager()?.retry(jobId) } }
    }

    fun cancelResumableUpload(jobId: String) {
        viewModelScope.launch {
            runCatching { resumableManager()?.cancel(jobId) }
            resumableJobRecipients.remove(jobId)
            resumableJobContext.remove(jobId)
        }
    }

    /**
     * Sends a file attachment through the resumable uploader. Progress is
     * published on [resumableUploads] and rendered by ChatScreen as a
     * ResumableUploadBubble (pause / resume / retry / cancel). On DONE the
     * message is sent with the assembled public URL — exactly once.
     */
    fun sendResumableFile(uri: Uri, fileName: String, contentType: String, contentLength: Long, recipient: User, viewOnce: Boolean = false) {
        val manager = resumableManager()
        if (manager == null || contentLength <= 0L) {
            // Storage Worker not configured (or size unknown): existing
            // single-shot path, with its outgoing bubble + Retry.
            val upId = startOutgoingUpload("file", fileName, contentLength)
            fun attempt() {
                uploadUriToSupabase(uri, fileName, contentType, contentLength,
                    onProgress = { percent, eta -> updateOutgoingUpload(upId, percent, eta) },
                    onSuccess = { url ->
                        val wanted = isOutgoingUploadActive(upId)
                        dismissOutgoingUpload(upId)
                        if (wanted) sendMessage(recipient, "", fileUrl = url, fileName = fileName, fileMimeType = contentType, fileSize = contentLength, viewOnce = viewOnce)
                    },
                    onFailure = { error -> failOutgoingUpload(upId, error) { attempt() } }
                )
            }
            attempt()
            return
        }
        viewModelScope.launch {
            val jobId = runCatching {
                manager.enqueueUri(uri, fileName, contentLength, bucket = "chat_images", kind = "attachment", contentType = contentType, chatId = activeChatId.orEmpty())
            }.getOrNull() ?: return@launch
            resumableJobRecipients[jobId] = recipient.uid
            resumableJobContext[jobId] = ResumableJobContext(recipient, fileName, contentType, contentLength, viewOnce)
            // Waits for a terminal state (DONE / CANCELLED); FAILED stays
            // resumable from the bubble, so the coroutine just keeps waiting.
            val done = manager.observe(jobId).first { it?.state == UploadState.DONE || it?.state == UploadState.CANCELLED }
            resumableJobRecipients.remove(jobId)
            val ctx = resumableJobContext.remove(jobId)
            if (done?.state == UploadState.DONE && done.publicUrl != null && ctx != null && resumableCompleted.add(jobId)) {
                sendMessage(ctx.recipient, "", fileUrl = done.publicUrl, fileName = ctx.fileName, fileMimeType = ctx.mime, fileSize = ctx.size, viewOnce = ctx.viewOnce)
            }
        }
    }

    fun playLikeSound() = LikeSound.play(getApplication())

    fun addReaction(recipientUid: String, messageId: String, reaction: String) {
        val currentUid = currentFirebaseUser()?.uid ?: return
        playLikeSound()
        val sortedUids = listOf(currentUid, recipientUid).sorted()
        val chatId = "${sortedUids[0]}_${sortedUids[1]}"

        val current = _chatReactions.value[messageId]?.get(currentUid)
            ?: _chatMessagesState.value.firstOrNull { it.messageId == messageId }?.reactions?.get(currentUid)
        val removing = current == reaction
        // Optimistic: show immediately, the listener confirms a moment later.
        val updated = _chatReactions.value.toMutableMap()
        val forMessage = (updated[messageId] ?: emptyMap()).toMutableMap()
        if (removing) forMessage.remove(currentUid) else forMessage[currentUid] = reaction
        if (forMessage.isEmpty()) updated.remove(messageId) else updated[messageId] = forMessage
        _chatReactions.value = updated
        val ref = getDatabaseInstance().getReference("chat_settings").child(chatId)
            .child("reactions").child(messageId).child(currentUid)
        val task = if (removing) ref.removeValue() else ref.setValue(reaction)
        task.addOnFailureListener { e -> Log.w("REACTIONS", "Reaction write failed", e) }
    }

    // Profile Settings Customization
    fun updateUserProfile(
        name: String,
        dob: String,
        profileImageUrl: String,
        bio: String? = null,
        coverImageUrl: String? = null,
        coverScale: Float = 1f,
        coverOffsetY: Float = 0f,
        profileHidden: Boolean? = null,
        profileVisibility: String? = null,
        activeProfileType: String? = null,
        pronouns: String? = null,
        professionalTitle: String? = null,
        publicContactEmail: String? = null,
        awayReplyEnabled: Boolean? = null,
        awayReplyText: String? = null,
        awayReplyUntil: Long? = null,
        socialLinks: Map<String, String>? = null,
        onSuccess: () -> Unit,
        onFailure: (String) -> Unit
    ) {
        val currentUid = currentFirebaseUser()?.uid ?: return
        val userRef = FirebaseFirestore.getInstance().collection("users").document(currentUid)

        val updates = mutableMapOf<String, Any>(
            "name" to name,
            "dob" to dob,
            "profileImageUrl" to profileImageUrl
        ).apply {
            bio?.let { put("bio", it) }
            coverImageUrl?.let { put("coverImageUrl", it) }
            put("coverScale", coverScale.coerceIn(1f, 2f)); put("coverOffsetY", coverOffsetY.coerceIn(-1f, 1f))
            profileHidden?.let { put("profileHidden", it) }
            profileVisibility?.let { put("profileVisibility", it) }
            activeProfileType?.let { put("activeProfileType", it.take(32)) }
            pronouns?.let { put("pronouns", it.take(40)) }
            professionalTitle?.let { put("professionalTitle", it.take(80)) }
            publicContactEmail?.let { put("publicContactEmail", it.take(160)) }
            awayReplyEnabled?.let { put("awayReplyEnabled", it) }
            awayReplyText?.let { put("awayReplyText", it.take(280)) }
            awayReplyUntil?.let { put("awayReplyUntil", it.coerceAtLeast(0L)) }
            socialLinks?.let { links ->
                put("socialLinks", links.filterValues { value -> value.isNotBlank() }.mapValues { (_, value) -> value.take(240) })
            }
        }

        userRef.update(updates)
            .addOnSuccessListener {
                _currentUserState.value = _currentUserState.value?.copy(
                    name = name,
                    dob = dob,
                    profileImageUrl = profileImageUrl,
                    bio = bio ?: _currentUserState.value?.bio.orEmpty(),
                    coverImageUrl = coverImageUrl ?: _currentUserState.value?.coverImageUrl.orEmpty(),
                    coverScale = coverScale.coerceIn(1f, 2f), coverOffsetY = coverOffsetY.coerceIn(-1f, 1f),
                    profileHidden = profileHidden ?: _currentUserState.value?.profileHidden ?: false,
                    profileVisibility = profileVisibility ?: _currentUserState.value?.profileVisibility.orEmpty().ifBlank { "everyone" },
                    activeProfileType = activeProfileType ?: _currentUserState.value?.activeProfileType.orEmpty().ifBlank { "Personal" },
                    pronouns = pronouns ?: _currentUserState.value?.pronouns.orEmpty(),
                    professionalTitle = professionalTitle ?: _currentUserState.value?.professionalTitle.orEmpty(),
                    publicContactEmail = publicContactEmail ?: _currentUserState.value?.publicContactEmail.orEmpty(),
                    awayReplyEnabled = awayReplyEnabled ?: _currentUserState.value?.awayReplyEnabled ?: false,
                    awayReplyText = awayReplyText ?: _currentUserState.value?.awayReplyText.orEmpty(),
                    awayReplyUntil = awayReplyUntil ?: _currentUserState.value?.awayReplyUntil ?: 0L,
                    socialLinks = socialLinks ?: _currentUserState.value?.socialLinks.orEmpty()
                )
                onSuccess()
            }
            .addOnFailureListener { e ->
                onFailure(e.localizedMessage ?: "Failed to update profile")
            }
    }

    // Block/Unblock users
    fun blockUser(targetUid: String, onSuccess: () -> Unit) {
        try {
            val currentUid = currentFirebaseUser()?.uid ?: return
            val userRef = FirebaseFirestore.getInstance().collection("users").document(currentUid)

            val currentBlocked = _currentUserState.value?.blockedUsers?.toMutableList() ?: mutableListOf()
            if (!currentBlocked.contains(targetUid)) {
                currentBlocked.add(targetUid)
            }

            userRef.update("blockedUsers", currentBlocked)
                .addOnSuccessListener {
                    _currentUserState.value = _currentUserState.value?.copy(blockedUsers = currentBlocked)
                    loadAllUsers()
                    onSuccess()
                }
                .addOnFailureListener { e ->
                    Log.e("BLOCK_USER", "Failed to block user: ${e.message}")
                }
        } catch (e: Exception) {
            Log.e("BLOCK_USER", "Error blocking user: ${e.message}")
        }
    }

    fun unblockUser(targetUid: String, onSuccess: () -> Unit) {
        try {
            val currentUid = currentFirebaseUser()?.uid ?: return
            val userRef = FirebaseFirestore.getInstance().collection("users").document(currentUid)

            val currentBlocked = _currentUserState.value?.blockedUsers?.toMutableList() ?: mutableListOf()
            currentBlocked.remove(targetUid)

            userRef.update("blockedUsers", currentBlocked)
                .addOnSuccessListener {
                    _currentUserState.value = _currentUserState.value?.copy(blockedUsers = currentBlocked)
                    loadAllUsers()
                    onSuccess()
                }
                .addOnFailureListener { e ->
                    Log.e("UNBLOCK_USER", "Failed to unblock user: ${e.message}")
                }
        } catch (e: Exception) {
            Log.e("UNBLOCK_USER", "Error unblocking user: ${e.message}")
        }
    }

    private fun cacheOutgoingMedia(publicUrl: String, fileName: String, bytes: ByteArray) {
        try {
            val directory = File(getApplication<Application>().filesDir, "sent_media").apply { mkdirs() }
            val safeName = fileName.substringAfterLast('/').replace("[^A-Za-z0-9._-]".toRegex(), "_")
            val file = File(directory, safeName)
            file.writeBytes(bytes)
            localUploadFiles[publicUrl] = file.toURI().toString()
        } catch (e: Exception) {
            Log.w("MEDIA_CACHE", "Could not preserve outgoing media: ${e.message}")
        }
    }

    private fun canonicalStorageBucket(input: String, config: StorageRoutingConfig): String? = when (input.lowercase().trim()) {
        "avatars", "avatar", "profile", "profile_images" -> config.bucketAvatars
        "chat_images", "chat", "stories", "story_media" -> config.bucketChatImages
        "voice_notes", "voice" -> config.bucketVoiceNotes
        "posts", "post" -> config.bucketPosts
        "reels", "reel" -> config.bucketReels
        "thumbnails", "thumbnail" -> config.bucketThumbnails
        "updates", "update", "apk" -> config.bucketUpdates
        else -> null
    }

    /** All Supabase uploads are proxied through the authenticated Storage Worker; the service-role key never reaches Android. */
    private fun uploadThroughStorageWorker(
        requestBody: RequestBody,
        bucket: String,
        fileName: String,
        contentType: String,
        uploadKind: String = "attachment",
        onSuccess: (JSONObject) -> Unit,
        onFailure: (String) -> Unit
    ) {
        val config = _storageRoutingConfig.value
        if (!config.provider.equals("supabase", true)) return onFailure("Supabase storage is not the selected provider")
        if (config.supabaseUrl.isBlank()) return onFailure("Supabase Project URL is missing in Admin Settings")
        if (config.storageWorkerUrl.isBlank()) return onFailure("Storage Worker URL is missing in Admin Settings")
        val safeBucket = canonicalStorageBucket(bucket, config) ?: return onFailure("Unsupported storage bucket: $bucket")
        val user = currentFirebaseUser() ?: return onFailure("Please sign in again")
        user.getIdToken(false).addOnSuccessListener { tokenResult ->
            val token = tokenResult.token
            if (token.isNullOrBlank()) return@addOnSuccessListener onFailure("Could not authenticate upload")
            val query = "bucket=${Uri.encode(safeBucket)}&filename=${Uri.encode(fileName.takeLast(180))}&kind=${Uri.encode(uploadKind)}"
            val request = Request.Builder()
                .url("${config.storageWorkerUrl.trimEnd('/')}/storage/upload?$query")
                .header("Authorization", "Bearer $token")
                .header("Content-Type", contentType.ifBlank { "application/octet-stream" })
                .post(requestBody)
                .build()
            OkHttpClient.Builder().callTimeout(30, TimeUnit.MINUTES).build().newCall(request)
                .enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        val message = "Storage Worker upload failed: ${e.localizedMessage ?: "network error"}"
                        viewModelScope.launch(Dispatchers.Main) { onFailure(message) }
                    }
                    override fun onResponse(call: Call, response: Response) {
                        val raw = response.body?.string().orEmpty()
                        val json = runCatching { JSONObject(raw) }.getOrElse { JSONObject() }
                        val ok = response.isSuccessful && json.optBoolean("ok", json.optBoolean("success", false))
                        response.close()
                        viewModelScope.launch(Dispatchers.Main) {
                            if (ok) onSuccess(json) else {
                                val details = mutableListOf<String>()
                                json.optString("message").takeIf(String::isNotBlank)?.let(details::add)
                                json.optString("error").takeIf(String::isNotBlank)?.let { if (it !in details) details.add(it) }
                                json.optJSONArray("instructions")?.let { array ->
                                    for (index in 0 until array.length()) array.optString(index).takeIf(String::isNotBlank)?.let(details::add)
                                }
                                onFailure(details.distinct().joinToString("\n").ifBlank { "Storage upload failed (HTTP ${response.code})" })
                            }
                        }
                    }
                })
        }.addOnFailureListener { error -> onFailure(error.localizedMessage ?: "Upload authentication failed") }
    }

    fun uploadMediaToR2(
        bytes: ByteArray,
        contentType: String,
        kind: String,
        extension: String,
        tags: String = "",
        onProgress: (Int, Long) -> Unit = { _, _ -> },
        onSuccess: (R2MediaResult) -> Unit,
        onFailure: (String) -> Unit
    ) {
        val uploadKind = when (kind) { "reel" -> "reel"; "thumbnail" -> "thumbnail"; "update" -> "update"; else -> "post" }
        if (_storageRoutingConfig.value.provider.equals("supabase", true)) {
            val bucket = when (uploadKind) {
                "reel" -> "reels"
                "thumbnail" -> "thumbnails"
                "update" -> "updates"
                else -> "posts"
            }
            val fileName = "${uploadKind}_${System.currentTimeMillis()}_${UUID.randomUUID()}.$extension"
            val body = ProgressBytesRequestBody(bytes, contentType.toMediaTypeOrNull()) { percent, eta ->
                viewModelScope.launch(Dispatchers.Main) { onProgress(percent, eta) }
            }
            uploadThroughStorageWorker(body, bucket, fileName, contentType, uploadKind,
                onSuccess = { json ->
                    onSuccess(R2MediaResult(
                        publicUrl = json.optString("publicUrl"),
                        key = json.optString("key"),
                        expiresAt = json.optLong("expiresAt"),
                        kind = json.optString("kind", uploadKind)
                    ))
                },
                onFailure = onFailure
            )
            return
        }
        val user = currentFirebaseUser() ?: return onFailure("Please sign in again")
        user.getIdToken(false).addOnSuccessListener { tokenResult ->
            val idToken = tokenResult.token ?: return@addOnSuccessListener onFailure("Could not authenticate upload")
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    executeRouted("storage", OkHttpClient.Builder().callTimeout(3, TimeUnit.MINUTES).build()) { base ->
                        Request.Builder().url("$base/media/upload?kind=$uploadKind&extension=$extension")
                            .header("Authorization", "Bearer $idToken")
                            .header("X-Media-Tags", tags.take(400).replace("[^A-Za-z0-9,# _-]".toRegex(), ""))
                            .post(ProgressBytesRequestBody(bytes, contentType.toMediaTypeOrNull()) { percent, eta ->
                                viewModelScope.launch(Dispatchers.Main) { onProgress(percent, eta) }
                            })
                            .build()
                    }.use { response ->
                        val body = response.body?.string().orEmpty()
                        if (!response.isSuccessful) return@use withContext(Dispatchers.Main) {
                            val message = runCatching {
                                val errorJson = JSONObject(body)
                                listOf(errorJson.optString("error"), errorJson.optString("details")).filter { it.isNotBlank() }.joinToString(": ")
                            }.getOrDefault("").ifBlank { "R2 upload failed (${response.code})" }
                            onFailure(message)
                        }
                        val json = JSONObject(body)
                        val result = R2MediaResult(json.getString("publicUrl"), json.getString("key"), json.getLong("expiresAt"), json.getString("kind"))
                        withContext(Dispatchers.Main) { onSuccess(result) }
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) { onFailure(e.localizedMessage ?: "R2 upload failed") }
                }
            }
        }.addOnFailureListener { onFailure(it.localizedMessage ?: "Upload authentication failed") }
    }

    fun discardR2Media(key: String) = deleteR2Object(key)

    private fun deleteR2Object(key: String, onComplete: (() -> Unit)? = null) {
        val user = currentFirebaseUser() ?: return onComplete?.invoke() ?: Unit
        user.getIdToken(false).addOnSuccessListener { tokenResult ->
            val token = tokenResult.token ?: return@addOnSuccessListener onComplete?.invoke() ?: Unit
            val isSupabaseObject = key.startsWith("supabase:")
            val storageConfig = _storageRoutingConfig.value
            val endpoint = if (isSupabaseObject) {
                if (storageConfig.storageWorkerUrl.isBlank()) return@addOnSuccessListener onComplete?.invoke() ?: Unit
                "${storageConfig.storageWorkerUrl.trimEnd('/')}/storage/delete"
            } else {
                routed("storage") + "/media/delete"
            }
            val payload = JSONObject().put("key", key).toString()
            val request = Request.Builder().url(endpoint)
                .header("Authorization", "Bearer $token")
                .post(payload.toRequestBody("application/json".toMediaTypeOrNull())).build()
            OkHttpClient().newCall(request).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) { onComplete?.invoke() }
                override fun onResponse(call: Call, response: Response) { response.close(); onComplete?.invoke() }
            })
        }.addOnFailureListener { onComplete?.invoke() }
    }

    /** Streams arbitrary attachments; there is no app-imposed size cap. */
    fun uploadUriToSupabase(
        uri: Uri, fileName: String, contentType: String, contentLength: Long,
        onProgress: (Int, Long) -> Unit, onSuccess: (String) -> Unit, onFailure: (String) -> Unit
    ) {
        if (_storageRoutingConfig.value.provider.equals("supabase", true)) {
            val body = ProgressUriRequestBody(getApplication(), uri, contentLength, contentType.toMediaTypeOrNull()) { percent, eta ->
                viewModelScope.launch(Dispatchers.Main) { onProgress(percent, eta) }
            }
            uploadThroughStorageWorker(body, "chat_images", fileName, contentType, "attachment",
                onSuccess = { json ->
                    val publicUrl = json.optString("publicUrl")
                    if (publicUrl.isBlank()) onFailure("Storage Worker returned no public URL")
                    else { localUploadFiles[publicUrl] = uri.toString(); onSuccess(publicUrl) }
                },
                onFailure = onFailure
            )
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val safe = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_").takeLast(180)
                val objectName = "${currentFirebaseUser()?.uid.orEmpty()}/${System.currentTimeMillis()}_${UUID.randomUUID()}_$safe"
                val encoded = objectName.split('/').joinToString("/") { java.net.URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
                val base = "https://srfztgcdejfaesrvkarg.supabase.co/storage/v1/object"
                val body = ProgressUriRequestBody(getApplication(), uri, contentLength, contentType.toMediaTypeOrNull()) { p, eta ->
                    viewModelScope.launch(Dispatchers.Main) { onProgress(p, eta) }
                }
                val request = Request.Builder().url("$base/chat_images/$encoded")
                    .header("apikey", "sb_publishable_BcH2xwywnUCVG48LYjPOLQ_8-y2InGA")
                    .header("Authorization", "Bearer sb_publishable_BcH2xwywnUCVG48LYjPOLQ_8-y2InGA")
                    .post(body).build()
                OkHttpClient.Builder().callTimeout(30, TimeUnit.MINUTES).build().newCall(request).execute().use { response ->
                    val result = response.body?.string().orEmpty()
                    if (!response.isSuccessful) error("Upload failed (${response.code}): ${result.take(160)}")
                    val publicUrl = "$base/public/chat_images/$encoded"
                    localUploadFiles[publicUrl] = uri.toString()
                    withContext(Dispatchers.Main) { onSuccess(publicUrl) }
                }
            } catch (e: Throwable) { withContext(Dispatchers.Main) { onFailure(e.localizedMessage ?: "File upload failed") } }
        }
    }

    private val deliveredImageDeletes = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())

    /** The receiver's phone has saved this chat photo: remove the server copy (admin switch). */
    fun acknowledgeImageDelivered(remoteUrl: String) {
        if (!_flagshipConfig.value.deleteDeliveredMedia || !remoteUrl.startsWith("http") || !deliveredImageDeletes.add(remoteUrl)) return
        viewModelScope.launch(Dispatchers.IO) {
            if (com.ebchat.data.LocalImageStore.existing(getApplication(), remoteUrl) == null) { deliveredImageDeletes.remove(remoteUrl); return@launch }
            val removed = runCatching { deleteSupabaseObject(remoteUrl) }.getOrDefault(false)
            if (!removed) deliveredImageDeletes.remove(remoteUrl)
        }
    }

    fun acknowledgeFileConsumed(messageId: String, remoteUrl: String?) {
        if (remoteUrl.isNullOrBlank() || !remoteUrl.startsWith("http")) return
        viewModelScope.launch(Dispatchers.IO) {
            if (deleteSupabaseObject(remoteUrl)) {
                cacheDao.clearRemoteFileUrl(messageId)
                _chatMessagesState.value = _chatMessagesState.value.map { if (it.messageId == messageId) it.copy(remoteFileUrl = null) else it }
            }
        }
    }

    // General file upload helper to Supabase Storage via REST
    fun uploadFileToSupabase(
        bucket: String,
        fileName: String,
        fileBytes: ByteArray,
        contentType: String,
        onSuccess: (String) -> Unit,
        onFailure: (String) -> Unit
    ) {
        if (_storageRoutingConfig.value.provider.equals("supabase", true)) {
            uploadThroughStorageWorker(
                fileBytes.toRequestBody(contentType.toMediaTypeOrNull()),
                bucket,
                fileName,
                contentType,
                "attachment",
                onSuccess = { json ->
                    val publicUrl = json.optString("publicUrl")
                    if (publicUrl.isBlank()) onFailure("Storage Worker returned no public URL")
                    else { cacheOutgoingMedia(publicUrl, fileName, fileBytes); onSuccess(publicUrl) }
                },
                onFailure = onFailure
            )
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val url = "https://srfztgcdejfaesrvkarg.supabase.co/storage/v1/object/$bucket/$fileName"
                val client = OkHttpClient()
                val requestBody = fileBytes.toRequestBody(contentType.toMediaTypeOrNull())

                val request = Request.Builder()
                    .url(url)
                    .header("apikey", "sb_publishable_BcH2xwywnUCVG48LYjPOLQ_8-y2InGA")
                    .header("Authorization", "Bearer sb_publishable_BcH2xwywnUCVG48LYjPOLQ_8-y2InGA")
                    .post(requestBody)
                    .build()

                client.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        val publicUrl = "https://srfztgcdejfaesrvkarg.supabase.co/storage/v1/object/public/$bucket/$fileName"
                        cacheOutgoingMedia(publicUrl, fileName, fileBytes)
                        withContext(Dispatchers.Main) {
                            onSuccess(publicUrl)
                        }
                    } else {
                        val bodyStr = response.body?.string() ?: ""
                        Log.e("SUPABASE_UPLOAD", "Failed code: ${response.code} body: $bodyStr")
                        // If file already exists, return the public url directly
                        if (response.code == 400 && bodyStr.contains("Duplicate")) {
                            val publicUrl = "https://srfztgcdejfaesrvkarg.supabase.co/storage/v1/object/public/$bucket/$fileName"
                            cacheOutgoingMedia(publicUrl, fileName, fileBytes)
                            withContext(Dispatchers.Main) {
                                onSuccess(publicUrl)
                            }
                        } else {
                            withContext(Dispatchers.Main) {
                                onFailure("Upload failed [${response.code}]: $bodyStr")
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                Log.e("SUPABASE_UPLOAD", "Exception: ${e.message}")
                withContext(Dispatchers.Main) {
                    onFailure(e.localizedMessage ?: "Unknown network upload error")
                }
            }
        }
    }

    // ---- Visible outgoing uploads (photo / voice / file bubbles with progress + ETA) ----
    private val _outgoingUploads = MutableStateFlow<List<OutgoingUpload>>(emptyList())
    val outgoingUploads: StateFlow<List<OutgoingUpload>> = _outgoingUploads.asStateFlow()
    private val outgoingRetries = ConcurrentHashMap<String, () -> Unit>()

    private fun patchUpload(id: String, block: (OutgoingUpload) -> OutgoingUpload) {
        _outgoingUploads.update { list -> list.map { if (it.id == id) block(it) else it } }
    }

    /** For streamed uploads (files) that report their own progress. Returns the bubble id. */
    fun startOutgoingUpload(kind: String, label: String, totalBytes: Long, preview: String? = null): String {
        val id = "up_${System.currentTimeMillis()}_${(1000..9999).random()}"
        _outgoingUploads.update { it + OutgoingUpload(id, activeChatId.orEmpty(), kind, label, preview, totalBytes.coerceAtLeast(0L)) }
        return id
    }
    fun updateOutgoingUpload(id: String, percent: Int, etaSeconds: Long) = patchUpload(id) { it.copy(percent = percent, etaSeconds = etaSeconds) }
    fun failOutgoingUpload(id: String, error: String, retry: (() -> Unit)? = null) {
        if (retry != null) outgoingRetries[id] = retry
        patchUpload(id) { it.copy(failed = true, error = WorkerHealth.friendly(error)) }
    }
    fun isOutgoingUploadActive(id: String): Boolean = _outgoingUploads.value.any { it.id == id }

    fun dismissOutgoingUpload(id: String) {
        outgoingRetries.remove(id)
        _outgoingUploads.update { list -> list.filterNot { it.id == id } }
    }

    fun retryOutgoingUpload(id: String) {
        val retry = outgoingRetries[id] ?: return
        patchUpload(id) { it.copy(failed = false, error = "", percent = 0, etaSeconds = -1L, startedAt = System.currentTimeMillis()) }
        retry()
    }

    /**
     * Uploads [bytes] while a placeholder bubble shows progress and the estimated time left.
     * On success [onUploaded] receives the public URL (send the message there) and the bubble
     * disappears as the real message takes its place. Failures stay visible with Retry.
     */
    fun sendTrackedUpload(
        kind: String,
        label: String,
        bucket: String,
        fileName: String,
        bytes: ByteArray,
        contentType: String,
        preview: String? = null,
        durationSec: Int = 0,
        onUploaded: (String) -> Unit
    ) {
        val id = "up_${System.currentTimeMillis()}_${(1000..9999).random()}"
        val chatId = activeChatId.orEmpty()
        _outgoingUploads.update { it + OutgoingUpload(id, chatId, kind, label, preview, bytes.size.toLong(), durationSec = durationSec) }
        val attempt: () -> Unit = {
            uploadBytesWithProgress(
                bucket, fileName, bytes, contentType,
                onProgress = { percent, eta -> patchUpload(id) { it.copy(percent = percent, etaSeconds = eta) } },
                onSuccess = { url ->
                    // Cancelled while uploading → don't send.
                    val stillWanted = isOutgoingUploadActive(id)
                    dismissOutgoingUpload(id)
                    if (stillWanted) onUploaded(url)
                },
                onFailure = { err -> patchUpload(id) { it.copy(failed = true, error = WorkerHealth.friendly(err)) } }
            )
        }
        outgoingRetries[id] = attempt
        attempt()
    }

    /**
     * Suspending variant used for albums (keeps photo order). Returns the URL when the first
     * attempt succeeds; on failure returns null and leaves a Retry bubble whose later success
     * is delivered to [onLateUpload].
     */
    suspend fun awaitTrackedUpload(
        kind: String, label: String, bucket: String, fileName: String, bytes: ByteArray,
        contentType: String, preview: String? = null, onLateUpload: (String) -> Unit
    ): String? {
        val id = startOutgoingUpload(kind, label, bytes.size.toLong(), preview)
        val url = kotlinx.coroutines.suspendCancellableCoroutine<String?> { cont ->
            uploadBytesWithProgress(
                bucket, fileName, bytes, contentType,
                onProgress = { p, eta -> updateOutgoingUpload(id, p, eta) },
                onSuccess = { if (cont.isActive) cont.resumeWith(Result.success(it)) },
                onFailure = { err ->
                    failOutgoingUpload(id, err) {
                        uploadBytesWithProgress(
                            bucket, fileName, bytes, contentType,
                            onProgress = { p, eta -> updateOutgoingUpload(id, p, eta) },
                            onSuccess = { late -> val wanted = isOutgoingUploadActive(id); dismissOutgoingUpload(id); if (wanted) onLateUpload(late) },
                            onFailure = { again -> failOutgoingUpload(id, again) }
                        )
                    }
                    if (cont.isActive) cont.resumeWith(Result.success(null))
                }
            )
        }
        if (url == null) return null
        val wanted = isOutgoingUploadActive(id)
        dismissOutgoingUpload(id)
        return if (wanted) url else null
    }

    /** Same storage routing as [uploadFileToSupabase] but reports progress (percent, seconds left). */
    fun uploadBytesWithProgress(
        bucket: String,
        fileName: String,
        fileBytes: ByteArray,
        contentType: String,
        onProgress: (Int, Long) -> Unit,
        onSuccess: (String) -> Unit,
        onFailure: (String) -> Unit
    ) {
        val progressBody = ProgressBytesRequestBody(fileBytes, contentType.toMediaTypeOrNull()) { percent, eta ->
            viewModelScope.launch(Dispatchers.Main) { onProgress(percent, eta) }
        }
        if (_storageRoutingConfig.value.provider.equals("supabase", true)) {
            uploadThroughStorageWorker(
                progressBody, bucket, fileName, contentType, "attachment",
                onSuccess = { json ->
                    val publicUrl = json.optString("publicUrl")
                    if (publicUrl.isBlank()) onFailure("Storage Worker returned no public URL")
                    else { cacheOutgoingMedia(publicUrl, fileName, fileBytes); onSuccess(publicUrl) }
                },
                onFailure = onFailure
            )
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val url = "https://srfztgcdejfaesrvkarg.supabase.co/storage/v1/object/$bucket/$fileName"
                val request = Request.Builder()
                    .url(url)
                    .header("apikey", "sb_publishable_BcH2xwywnUCVG48LYjPOLQ_8-y2InGA")
                    .header("Authorization", "Bearer sb_publishable_BcH2xwywnUCVG48LYjPOLQ_8-y2InGA")
                    .post(progressBody)
                    .build()
                OkHttpClient.Builder().callTimeout(10, TimeUnit.MINUTES).build().newCall(request).execute().use { response ->
                    val bodyStr = response.body?.string().orEmpty()
                    if (response.isSuccessful || (response.code == 400 && bodyStr.contains("Duplicate"))) {
                        val publicUrl = "https://srfztgcdejfaesrvkarg.supabase.co/storage/v1/object/public/$bucket/$fileName"
                        cacheOutgoingMedia(publicUrl, fileName, fileBytes)
                        withContext(Dispatchers.Main) { onSuccess(publicUrl) }
                    } else {
                        withContext(Dispatchers.Main) { onFailure("Upload failed [${response.code}]: ${bodyStr.take(160)}") }
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { onFailure(e.localizedMessage ?: "Network upload error") }
            }
        }
    }

    private fun triggerFcmGatewayNotification(
        gatewayUrl: String,
        targetToken: String,
        senderName: String,
        messageBody: String,
        senderId: String,
        senderProfileUrl: String = "",
        notificationType: String = "message",
        targetId: String = "",
        extraData: Map<String, String> = emptyMap(),
        tried: Set<String> = emptySet()
    ) {
        if (gatewayUrl.isBlank() || !gatewayUrl.startsWith("https://")) {
            Log.w("FCM_GATEWAY", "Direct FCM gateway URL is not configured.")
            return
        }

        val authUser = currentFirebaseUser() ?: return
        // Captured synchronously: several accounts on one phone share a token, so the owner
        // must be read before another lookup can overwrite it.
        val recipientUid = fcmTokenOwners[targetToken].orEmpty()
        authUser.getIdToken(false).addOnSuccessListener { tokenResult ->
            val callerToken = tokenResult.token ?: return@addOnSuccessListener
            viewModelScope.launch {
                try {
                    val client = OkHttpClient()
                
                // Formats in 12-hour AM/PM Bangladesh local time
                val sdf = SimpleDateFormat("yyyy-MM-dd hh:mm:ss a", Locale.getDefault()).apply {
                    timeZone = TimeZone.getTimeZone("Asia/Dhaka")
                }
                val formattedTime = sdf.format(Date())

                val jsonObject = JSONObject().apply {
                    put("token", targetToken)
                    put("title", if (notificationType == "message") "Convo Chat • $senderName" else "$senderName • Convo Chat")
                    put("body", messageBody)
                    put("text", messageBody)
                    put("senderId", senderId)
                    put("senderName", senderName)
                    put("senderProfileUrl", senderProfileUrl)
                    put("notificationType", notificationType)
                    put("targetId", targetId)
                    // Phase B (§9): stable server event id — retries carry the same id,
                    // so the phone can drop the duplicate instead of buzzing twice.
                    put("eventId", targetId.ifBlank { "" })
                    put("timestamp", System.currentTimeMillis())
                    put("formattedTime", formattedTime)
                    if (recipientUid.isNotBlank() && notificationType != "gateway_test") {
                        put("recipientUid", recipientUid)
                        // Older Workers only forward whitelisted keys; chatId is one of them.
                        if (!extraData.containsKey("chatId") && senderId.isNotBlank() && senderId != recipientUid) {
                            put("chatId", listOf(senderId, recipientUid).sorted().joinToString("_"))
                        }
                    }
                    extraData.forEach { (key, value) -> put(key, value) }
                }

                val body = jsonObject.toString().toRequestBody("application/json; charset=utf-8".toMediaTypeOrNull())
                val request = Request.Builder()
                    .url(gatewayUrl)
                    .header("Authorization", "Bearer $callerToken")
                    .post(body)
                    .build()

                client.newCall(request).enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        Log.e("FCM_GATEWAY", "Gateway request failed: ${e.message}")
                        if (retryOnPrimary(false)) return
                        _gatewayHealth.value = GatewayHealth(message = "Notification gateway error: ${e.localizedMessage}")
                    }

                    /** Worker failed: let it rest and resend through the next worker in the smart pool (max 3 tries). */
                    fun retryOnPrimary(limit: Boolean): Boolean {
                        val primary = _webhookUrl.value.trimEnd('/')
                        val failed = gatewayUrl.trimEnd('/')
                        val done = tried + failed
                        WorkerRouter.markFailed(failed, limit)
                        if (done.size >= 3) return false
                        val next = WorkerRouter.candidates("push", primary).firstOrNull { it !in done }
                            ?: primary.takeIf { it !in done } ?: return false
                        triggerFcmGatewayNotification(next, targetToken, senderName, messageBody, senderId, senderProfileUrl, notificationType, targetId, if (recipientUid.isBlank()) extraData else extraData + ("recipientUid" to recipientUid), done)
                        return true
                    }

                    override fun onResponse(call: Call, response: Response) {
                        if (response.code >= 500 || response.code == 404 || response.code == 429) { response.close(); if (retryOnPrimary(response.code == 429)) return }
                        val respBody = runCatching { response.body?.string() }.getOrNull() ?: ""
                        Log.d("FCM_GATEWAY", "FCM gateway response [${response.code}]: $respBody")
                        if (response.isSuccessful) {
                            _gatewayHealth.value = _gatewayHealth.value.copy(
                                configured = true,
                                message = if (notificationType == "gateway_test") "Test notification accepted by FCM" else "Direct FCM gateway is ready"
                            )
                        } else {
                            val error = try { JSONObject(respBody).optString("error") } catch (_: Exception) { "HTTP ${response.code}" }
                            _gatewayHealth.value = GatewayHealth(message = "FCM delivery failed: $error")
                        }
                    }
                })
                } catch (e: Exception) {
                    Log.e("FCM_GATEWAY", "Exception during FCM gateway request: ${e.message}")
                }
            }
        }.addOnFailureListener { Log.e("FCM_GATEWAY", "Could not authenticate gateway call: ${it.message}") }
    }

    // --- Dynamic Themes & Network ---

    fun hasActivePremiumEntitlement(): Boolean {
        val user = getCurrentUserOrFallback() ?: return false
        return user.isPremium && (user.premiumPlan == "lifetime" || user.premiumUntil > System.currentTimeMillis())
    }

    fun updateTheme(themeName: String): Boolean {
        val premiumTheme = themeName in PREMIUM_APP_THEMES
        if (premiumTheme && (!_flagshipConfig.value.advancedThemesEnabled || !hasActivePremiumEntitlement())) return false
        _themeState.value = themeName
        sharedPrefs.edit().putString("app_theme", themeName).apply()
        return true
    }

    fun setNetworkStatus(online: Boolean) {
        _isNetworkAvailable.value = online
        if (online) {
            // Automatically synchronize on reconnection
            val uid = currentFirebaseUser()?.uid
            if (uid != null) {
                loadCurrentUserProfile(uid)
                loadAllUsers()
                loadStories()
                loadPosts()
                loadGroups()
            }
        } else {
            // Collect from offline caches
            viewModelScope.launch {
                cacheDao.getAllStories().collect { cached ->
                    _storiesState.value = cached.map { it.toStory() }
                }
            }
            viewModelScope.launch {
                cacheDao.getAllPosts().collect { cached ->
                    _postsState.value = cached.map { it.toPost() }
                }
            }
            viewModelScope.launch {
                cacheDao.getAllGroups().collect { cached ->
                    _groupsState.value = cached.map { it.toGroup() }
                }
            }
        }
    }

    // --- Stories Logic ---

    fun loadStories() {
        // Quick initial load from local cache
        viewModelScope.launch {
            try {
                cacheDao.getAllStories().firstOrNull()?.let { cached ->
                    if (_storiesState.value.isEmpty()) {
                        val now = System.currentTimeMillis()
                        _storiesState.value = cached.map { it.toStory() }.filter { now - it.timestamp <= 12 * 60 * 60 * 1000 || it.highlighted }
                    }
                }
            } catch (e: Exception) {
                Log.e("FIRESTORE_STORIES", "Cache load failed: ${e.message}")
            }
        }

        FirebaseFirestore.getInstance().collection("stories")
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    Log.e("FIRESTORE_STORIES", "Load failed: ${error.message}")
                    return@addSnapshotListener
                }
                if (snapshot != null) {
                    val list = mutableListOf<Story>()
                    val now = System.currentTimeMillis()
                    for (doc in snapshot.documents) {
                        val story = try {
                            val commentsList = (doc.get("comments") as? List<*>)?.mapNotNull { item ->
                                val map = item as? Map<*, *> ?: return@mapNotNull null
                                StoryComment(
                                    commentId = map["commentId"] as? String ?: "",
                                    senderId = map["senderId"] as? String ?: "",
                                    senderName = map["senderName"] as? String ?: "",
                                    text = map["text"] as? String ?: "",
                                    timestamp = (map["timestamp"] as? Long) ?: 0L
                                )
                            } ?: emptyList()

                            Story(
                                id = doc.id,
                                senderId = doc.getString("senderId") ?: "",
                                senderName = doc.getString("senderName") ?: "",
                                senderProfilePic = doc.getString("senderProfilePic") ?: "",
                                imageUrl = doc.getString("imageUrl") ?: "",
                                videoUrl = doc.getString("videoUrl") ?: "",
                                text = doc.getString("text") ?: "",
                                timestamp = doc.getLong("timestamp") ?: 0L,
                                reactions = (doc.get("reactions") as? Map<*, *>)?.map { it.key.toString() to it.value.toString() }?.toMap() ?: emptyMap(),
                                comments = commentsList,
                                viewers = (doc.get("viewers") as? List<*>)?.mapNotNull { it as? String } ?: emptyList(),
                                viewCounts = (doc.get("viewCounts") as? Map<*, *>)?.mapNotNull { (key, value) -> (value as? Number)?.toInt()?.let { key.toString() to it } }?.toMap() ?: emptyMap(),
                                spotlightUntil = doc.getLong("spotlightUntil") ?: 0L,
                                // Story music (plan §5): the doc holds the song; it used to be
                                // dropped here, so music vanished on every reload.
                                audioUrl = doc.getString("audioUrl") ?: "",
                                audioTitle = doc.getString("audioTitle") ?: "",
                                audioArtist = doc.getString("audioArtist") ?: "",
                                audioProvider = doc.getString("audioProvider") ?: "",
                                // Phase F (§8.4): Premium highlight.
                                highlighted = doc.getBoolean("highlighted") ?: false,
                                // v7.2: interactive stickers travel on the story doc
                                // (owner-created, signed-in read). Missing on old
                                // stories — they simply have no sticker.
                                stickers = StorySticker.fromDocList(doc.get("stickers"))
                            )
                        } catch (e: Exception) {
                            null
                        }

                        if (story != null) {
                            // 12 hours check (12h = 12 * 60 * 60 * 1000 ms).
                            // Phase F (§8.4): a Premium-highlighted story never expires —
                            // it is kept (and its media is not deleted) past 12 hours.
                            if (now - story.timestamp <= 12 * 60 * 60 * 1000 || story.highlighted) {
                                list.add(story)
                            } else {
                                // Expired story: remove media storage first, then metadata/cache.
                                viewModelScope.launch(Dispatchers.IO) {
                                    listOf(story.imageUrl, story.videoUrl).filter { it.isNotBlank() }.forEach(::deleteSupabaseObject)
                                    cacheDao.deleteStory(story.id)
                                    cacheDao.deleteStickerResponses(story.id)
                                    FirebaseFirestore.getInstance().collection("stories").document(story.id).delete()
                                }
                            }
                        }
                    }
                    // Sort locally
                    list.sortByDescending { it.timestamp }
                    _storiesState.value = list

                    // Cache to Room Database
                    viewModelScope.launch(Dispatchers.IO) {
                        cacheDao.insertStories(list.map { CachedStory.fromStory(it) })
                    }
                }
            }
    }

    fun uploadStory(text: String, imageUrl: String, videoUrl: String, audio: com.ebchat.data.AudioTrack? = null, stickers: List<StorySticker> = emptyList(), onComplete: () -> Unit) {
        val user = getCurrentUserOrFallback() ?: return
        val storyId = UUID.randomUUID().toString()
        val story = Story(
            id = storyId,
            senderId = user.uid,
            senderName = user.name,
            senderProfilePic = user.profileImageUrl,
            imageUrl = imageUrl,
            videoUrl = videoUrl,
            text = text,
            timestamp = System.currentTimeMillis(),
            audioUrl = audio?.url.orEmpty(), audioTitle = audio?.title.orEmpty(), audioArtist = audio?.artist.orEmpty(),
            audioProvider = audio?.source.orEmpty(),
            // v7.2: only valid, cleaned stickers are published; an invalid one
            // is dropped rather than failing the whole story.
            stickers = stickers.map { it.cleaned() }.filter { it.isValid() }
        )

        FirebaseFirestore.getInstance().collection("stories").document(storyId)
            .set(story)
            .addOnSuccessListener {
                onComplete()
                loadStories()
            }
    }

    fun reactToStory(storyId: String, reactionType: String) {
        val user = getCurrentUserOrFallback() ?: return
        if (reactionType == "💖✨" && (!user.isPremium || (user.premiumPlan != "lifetime" && user.premiumUntil <= System.currentTimeMillis()))) return
        val storyRef = FirebaseFirestore.getInstance().collection("stories").document(storyId)
        storyRef.get().addOnSuccessListener { doc ->
            if (doc.exists()) {
                val currentReactions = (doc.get("reactions") as? Map<*, *>)?.entries?.associate { it.key.toString() to it.value.toString() }?.toMutableMap() ?: mutableMapOf()
                if (currentReactions[user.uid] == reactionType) {
                    currentReactions.remove(user.uid) // Toggle reaction off
                } else {
                    currentReactions[user.uid] = reactionType
                }
                storyRef.update("reactions", currentReactions).addOnSuccessListener {
                    if (currentReactions[user.uid] == reactionType) {
                        createActivityNotification(
                            doc.getString("senderId") ?: "", "story_reaction", storyId,
                            "reacted $reactionType to your story"
                        )
                    }
                }
            }
        }
    }

    fun commentOnStory(storyId: String, text: String) {
        val user = getCurrentUserOrFallback() ?: return
        val comment = StoryComment(
            commentId = UUID.randomUUID().toString(),
            senderId = user.uid,
            senderName = user.name,
            text = text,
            timestamp = System.currentTimeMillis()
        )
        val storyRef = FirebaseFirestore.getInstance().collection("stories").document(storyId)
        storyRef.get().addOnSuccessListener { doc ->
            if (doc.exists()) {
                val commentsList = (doc.get("comments") as? List<*>)?.mapNotNull { item ->
                    val map = item as? Map<*, *> ?: return@mapNotNull null
                    StoryComment(
                        commentId = map["commentId"] as? String ?: "",
                        senderId = map["senderId"] as? String ?: "",
                        senderName = map["senderName"] as? String ?: "",
                        text = map["text"] as? String ?: "",
                        timestamp = (map["timestamp"] as? Long) ?: 0L
                    )
                }?.toMutableList() ?: mutableListOf()

                commentsList.add(comment)
                storyRef.update("comments", commentsList).addOnSuccessListener {
                    createActivityNotification(
                        doc.getString("senderId") ?: "", "story_comment", storyId,
                        "commented on your story"
                    )
                }
            }
        }
    }

    // --- v7.2 story sticker responses (local-only) ---
    //
    // Poll votes and Question answers are stored in Room, not Firestore: the
    // `stories` security rules only let a non-owner update `views` / `viewers` /
    // `reactions` / `comments` on someone else's story, so writing a vote into
    // the story document would be rejected by the server. Syncing responses
    // across devices needs a rules change first (allow non-owners to update a
    // `stickerResponses` field, or a `stickerResponses` subcollection) — until
    // then every count the viewer shows is a real count of rows on THIS device,
    // and the UI says so instead of pretending the total is global.

    /** Live local responses for one story, for the viewer to count from. */
    fun stickerResponses(storyId: String): Flow<List<CachedStickerResponse>> =
        cacheDao.getStickerResponses(storyId)

    /** Vote (or change a vote) in a Poll sticker. One row per viewer per sticker. */
    fun voteOnPoll(storyId: String, sticker: StorySticker, optionIndex: Int, onResult: (Boolean, String) -> Unit = { _, _ -> }) {
        val me = getCurrentUserOrFallback() ?: return onResult(false, "Sign in again")
        if (!sticker.isPoll || optionIndex !in sticker.options.indices) return onResult(false, "That poll option is not available")
        viewModelScope.launch(Dispatchers.IO) {
            cacheDao.insertStickerResponse(
                CachedStickerResponse(storyId, sticker.id, me.uid, me.name, optionIndex, "", System.currentTimeMillis())
            )
            withContext(Dispatchers.Main) { onResult(true, "Vote saved on this device") }
        }
    }

    /** Answer (or replace an answer to) a Question sticker. One row per viewer per sticker. */
    fun answerQuestion(storyId: String, sticker: StorySticker, answer: String, onResult: (Boolean, String) -> Unit = { _, _ -> }) {
        val me = getCurrentUserOrFallback() ?: return onResult(false, "Sign in again")
        val clean = answer.trim().take(StorySticker.MAX_ANSWER_CHARS)
        if (!sticker.isQuestion || clean.isBlank()) return onResult(false, "Write an answer first")
        viewModelScope.launch(Dispatchers.IO) {
            cacheDao.insertStickerResponse(
                CachedStickerResponse(storyId, sticker.id, me.uid, me.name, -1, clean, System.currentTimeMillis())
            )
            withContext(Dispatchers.Main) { onResult(true, "Answer saved on this device") }
        }
    }

    fun deleteStory(storyId: String) {
        val ref = FirebaseFirestore.getInstance().collection("stories").document(storyId)
        ref.get().addOnSuccessListener { doc ->
            val media = listOfNotNull(doc.getString("imageUrl"), doc.getString("videoUrl")).filter { it.isNotBlank() }
            viewModelScope.launch(Dispatchers.IO) {
                media.forEach(::deleteSupabaseObject)
                cacheDao.deleteStory(storyId)
                // v7.2: a deleted story takes its local sticker responses with it.
                cacheDao.deleteStickerResponses(storyId)
                ref.delete().addOnSuccessListener { loadStories() }
            }
        }
    }

    // --- Social Posts Logic ---

    /** True for the admin, or a sub-admin whose staffPermissions include [permission]. */
    fun staffCan(permission: String): Boolean {
        if (isCurrentAdmin()) return true
        val me = _currentUserState.value ?: return false
        return me.staffRole == "sub_admin" && permission in me.staffPermissions
    }

    private var lastStaffKey = ""
    /** Re-attach permission-scoped listeners when the admin changes this user's staff access. */
    fun refreshStaffAccess(user: User?) {
        val key = if (user == null) "" else "${user.staffRole}|${user.staffPermissions.sorted().joinToString()}"
        if (key == lastStaffKey) return
        val wasStaff = lastStaffKey.startsWith("sub_admin")
        lastStaffKey = key
        if (user?.staffRole == "sub_admin" || wasStaff) listenFeatureRequestsIfAdmin()
    }

    private fun isCurrentAdmin(): Boolean = AdminAccess.isAdmin()

    private fun youtubeVideoId(url: String): String? = runCatching {
        val uri = java.net.URI(url)
        val host = uri.host?.lowercase(Locale.US).orEmpty()
        val pathParts = uri.path.orEmpty().trim('/').split('/').filter { it.isNotBlank() }
        val candidate = when {
            host == "youtu.be" -> pathParts.firstOrNull()
            host == "youtube.com" || host == "www.youtube.com" || host == "m.youtube.com" || host == "youtube-nocookie.com" || host == "www.youtube-nocookie.com" || host.endsWith(".youtube.com") -> when {
                pathParts.firstOrNull() == "shorts" -> pathParts.getOrNull(1)
                pathParts.firstOrNull() == "embed" -> pathParts.getOrNull(1)
                else -> uri.rawQuery.orEmpty().split('&').firstOrNull { it.startsWith("v=") }?.substringAfter('=')
            }
            else -> null
        }
        candidate?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{6,20}")) }
    }.getOrNull()

    private fun normalizeImportUrl(raw: String): String? = runCatching {
        val value = raw.trim()
        val uri = java.net.URI(value)
        require(uri.scheme.equals("https", ignoreCase = true))
        require(!uri.host.isNullOrBlank())
        value.take(2048)
    }.getOrNull()

    private fun sanitizeOEmbedHtml(raw: String): String {
        val iframe = Regex("(?is)<iframe\\b[^>]*\\bsrc\\s*=\\s*[\\\"'](https://[^\\\"']+)[\\\"'][^>]*>\\s*</iframe>")
            .find(raw)?.let { match ->
                val src = match.groupValues[1].replace("&amp;", "&").replace("\"", "&quot;")
                "<iframe src=\"$src\" width=\"100%\" height=\"100%\" frameborder=\"0\" allowfullscreen></iframe>"
            }
        return iframe.orEmpty()
    }

    private fun discoverOEmbed(sourceUrl: String): JSONObject? {
        val client = OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).build()
        youtubeVideoId(sourceUrl)?.let {
            val youtubeEndpoint = "https://www.youtube.com/oembed?url=" + java.net.URLEncoder.encode(sourceUrl, "UTF-8") + "&format=json"
            val request = Request.Builder().url(youtubeEndpoint).header("User-Agent", "ConvoChat/4.1 oEmbed importer").get().build()
            return client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) null else JSONObject(response.body?.string().orEmpty())
            }
        }
        val page = Request.Builder().url(sourceUrl).header("User-Agent", "ConvoChat/4.1 oEmbed importer").get().build()
        val html = client.newCall(page).execute().use { response ->
            if (!response.isSuccessful) return null
            response.body?.string().orEmpty().take(1_500_000)
        }
        val href = sequenceOf(
            Regex("(?is)<link[^>]+href=[\\\"']([^\\\"']+)[\\\"'][^>]+type=[\\\"']application/json\\+oembed[\\\"']"),
            Regex("(?is)<link[^>]+type=[\\\"']application/json\\+oembed[\\\"'][^>]+href=[\\\"']([^\\\"']+)[\\\"']")
        ).mapNotNull { it.find(html)?.groupValues?.getOrNull(1) }.firstOrNull() ?: return null
        val endpoint = java.net.URI(sourceUrl).resolve(href).toString()
        val separator = if (endpoint.contains('?')) '&' else '?'
        val requestUrl = endpoint + separator + "url=" + java.net.URLEncoder.encode(sourceUrl, "UTF-8") + "&format=json&maxwidth=1080&maxheight=1920"
        val request = Request.Builder().url(requestUrl).header("User-Agent", "ConvoChat/4.1 oEmbed importer").get().build()
        return client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) null else JSONObject(response.body?.string().orEmpty())
        }
    }

    @Deprecated("Admin link-based Reels are disabled because provider embeds are not reliable in the native feed.")
    fun importAdminReelsFromText(text: String, postEverywhere: Boolean = false) {
        _adminReelImportState.value = AdminReelImportState(message = "Admin link-based Reels are disabled. Create a native Reel instead.")
        return
        if (!isCurrentAdmin()) {
            _adminReelImportState.value = AdminReelImportState(message = "Only the configured administrator can import Reels.")
            return
        }
        val urls = text.lineSequence()
            .map { it.trim().removePrefix("\uFEFF") }
            .filter { it.isNotBlank() && !it.startsWith('#') }
            .mapNotNull(::normalizeImportUrl)
            .distinct()
            .take(500)
            .toList()
        if (urls.isEmpty()) {
            _adminReelImportState.value = AdminReelImportState(message = "No valid HTTPS links were found.")
            return
        }
        _adminReelImportState.value = AdminReelImportState(importing = true, message = "Reading provider metadata…")
        val admin = getCurrentUserOrFallback() ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val records = mutableListOf<Pair<String, Map<String, Any?>>>()
            var skipped = 0
            var failed = 0
            val failureDetails = mutableListOf<String>()
            urls.forEachIndexed { index, sourceUrl ->
                runCatching {
                    val metadata = discoverOEmbed(sourceUrl) ?: youtubeVideoId(sourceUrl)?.let { id ->
                        JSONObject().apply {
                            put("type", "video")
                            put("title", "YouTube video")
                            put("provider_name", "YouTube")
                            put("url", "https://www.youtube.com/embed/$id")
                        }
                    } ?: error("No public oEmbed response")
                    val type = metadata.optString("type", "link")
                    val title = metadata.optString("title").ifBlank { sourceUrl }
                    val youtubeId = youtubeVideoId(sourceUrl)
                    val discoveredEmbed = sanitizeOEmbedHtml(metadata.optString("html"))
                    val embedHtml = discoveredEmbed.ifBlank {
                        youtubeId?.let { id -> "<iframe src=\"https://www.youtube.com/embed/$id?rel=0&modestbranding=1\" width=\"100%\" height=\"100%\" frameborder=\"0\" allow=\"accelerometer; autoplay; clipboard-write; encrypted-media; gyroscope; picture-in-picture; web-share\" allowfullscreen></iframe>" }.orEmpty()
                    }
                    val thumbnail = metadata.optString("thumbnail_url").takeIf { it.startsWith("https://") }.orEmpty()
                    val directUrl = metadata.optString("url").takeIf { it.startsWith("https://") && type == "video" }.orEmpty()
                    if (embedHtml.isBlank() && directUrl.isBlank() && thumbnail.isBlank()) error("Provider returned no usable media")
                    val docId = "admin_${sha256(sourceUrl).take(40)}"
                    val data = hashMapOf<String, Any?>(
                        "senderId" to admin.uid,
                        "senderName" to (admin.name.ifBlank { "Convo Admin" }),
                        "senderProfilePic" to admin.profileImageUrl,
                        "text" to title,
                        "title" to title,
                        "imageUrl" to thumbnail,
                        "imageUrls" to listOfNotNull(thumbnail.takeIf { it.isNotBlank() }),
                        "videoUrl" to directUrl,
                        "sourceUrl" to sourceUrl,
                        "embedHtml" to embedHtml,
                        "providerName" to metadata.optString("provider_name", "External provider"),
                        "thumbnailUrl" to thumbnail,
                        "isAdminReel" to true,
                        "postEverywhere" to postEverywhere,
                        "isReel" to true,
                        "isPrivate" to false,
                        "timestamp" to System.currentTimeMillis(),
                        "viewsCount" to 0,
                        "reactions" to emptyMap<String, String>(),
                        "comments" to emptyList<Map<String, Any>>(),
                        "tags" to listOf("admin", "imported", "reel")
                    )
                    records += docId to data
                }.onFailure { error ->
                    val detail = "${sourceUrl.take(72)}: ${error.localizedMessage ?: "provider error"}"
                    if (failureDetails.size < 3) failureDetails += detail
                    if (error.message?.contains("No public", true) == true || error.message?.contains("no usable", true) == true) skipped++ else failed++
                }
                withContext(Dispatchers.Main) { _adminReelImportState.value = _adminReelImportState.value.copy(processed = index + 1, skipped = skipped, failed = failed, message = "Reading ${index + 1}/${urls.size}…") }
            }
            withContext(Dispatchers.Main) {
                commitImportedAdminReels(records, 0, skipped, failed, failureDetails.joinToString(" | "))
            }
        }
    }

    private fun sha256(value: String): String = java.security.MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }

    private fun commitImportedAdminReels(records: List<Pair<String, Map<String, Any?>>>, index: Int, skipped: Int, failed: Int, failureSummary: String = "") {
        if (index >= records.size) {
            val suffix = failureSummary.takeIf { it.isNotBlank() }?.let { " Issues: $it" }.orEmpty()
            _adminReelImportState.value = _adminReelImportState.value.copy(importing = false, imported = records.size, skipped = skipped, failed = failed, message = "Imported ${records.size} Reel link(s).$suffix" )
            loadPosts()
            return
        }
        val end = minOf(index + 450, records.size)
        val batch = FirebaseFirestore.getInstance().batch()
        records.subList(index, end).forEach { (id, data) ->
            batch.set(FirebaseFirestore.getInstance().collection("posts").document(id), data, SetOptions.merge())
        }
        batch.commit().addOnSuccessListener {
            _adminReelImportState.value = _adminReelImportState.value.copy(imported = end, message = "Saved $end/${records.size} Reel link(s)…")
            commitImportedAdminReels(records, end, skipped, failed, failureSummary)
        }.addOnFailureListener { error ->
            _adminReelImportState.value = _adminReelImportState.value.copy(importing = false, skipped = skipped, failed = failed + (end - index), message = "Import failed: ${error.localizedMessage ?: "database error"}")
        }
    }

    fun loadPosts() {
        // First paint comes from Room; Firestore then refreshes the live head page.
        viewModelScope.launch {
            try {
                cacheDao.getAllPosts().firstOrNull()?.let { cached ->
                    if (_postsState.value.isEmpty()) {
                        _postsState.value = cached.map { it.toPost() }.filterNot { it.isAdminReel }
                    }
                }
            } catch (e: Exception) {
                Log.e("FIRESTORE_POSTS", "Cache load failed: ${e.message}")
            }
        }

        val generation = ++postsPageGeneration
        postsHeadListener?.remove()
        postsHeadListener = null
        postsPageCursor = null
        loadedPagedPosts.clear()
        _loadingMorePosts.value = false
        _hasMorePosts.value = true

        postsHeadListener = FirebaseFirestore.getInstance().collection("posts")
            .orderBy("timestamp", Query.Direction.DESCENDING)
            .limit(postsPageSize.toLong())
            .addSnapshotListener { snapshot, error ->
                if (generation != postsPageGeneration) return@addSnapshotListener
                if (error != null) {
                    Log.e("FIRESTORE_POSTS", "Load failed: ${error.message}")
                    return@addSnapshotListener
                }
                if (snapshot != null) {
                    val docs = snapshot.documents
                    postsPageCursor = docs.lastOrNull()
                    _hasMorePosts.value = docs.size >= postsPageSize
                    val currentUid = currentFirebaseUser()?.uid ?: ""
                    val myBlocked = _currentUserState.value?.blockedUsers ?: emptyList()
                    docs.forEach { doc -> parsePostDocument(doc, currentUid, myBlocked)?.let { loadedPagedPosts[doc.id] = it } }
                    publishPagedPosts()
                }
            }
    }

    /** Fetch the next chronological Firestore page using the last server document as cursor. */
    fun loadMorePosts() {
        val cursor = postsPageCursor ?: return
        if (_loadingMorePosts.value || !_hasMorePosts.value) return
        _loadingMorePosts.value = true
        val generation = postsPageGeneration
        FirebaseFirestore.getInstance().collection("posts")
            .orderBy("timestamp", Query.Direction.DESCENDING)
            .startAfter(cursor)
            .limit(postsPageSize.toLong())
            .get()
            .addOnSuccessListener { snapshot ->
                if (generation != postsPageGeneration) return@addOnSuccessListener
                val docs = snapshot.documents
                if (docs.isNotEmpty()) postsPageCursor = docs.last()
                _hasMorePosts.value = docs.size >= postsPageSize
                val currentUid = currentFirebaseUser()?.uid ?: ""
                val myBlocked = _currentUserState.value?.blockedUsers ?: emptyList()
                docs.forEach { doc -> parsePostDocument(doc, currentUid, myBlocked)?.let { loadedPagedPosts[doc.id] = it } }
                publishPagedPosts()
                _loadingMorePosts.value = false
            }
            .addOnFailureListener { error ->
                if (generation == postsPageGeneration) {
                    _loadingMorePosts.value = false
                    Log.e("FIRESTORE_POSTS", "Next page failed: ${error.message}")
                }
            }
    }

    private fun publishPagedPosts() {
        val list = loadedPagedPosts.values.sortedByDescending { it.timestamp }
        _postsState.value = list
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { cacheDao.insertPosts(list.map { CachedPost.fromPost(it) }) }
                .onFailure { Log.e("FIRESTORE_POSTS", "Cache write failed: ${it.message}") }
        }
    }

    private fun parsePostDocument(doc: DocumentSnapshot, currentUid: String, myBlocked: List<String>): Post? {
        return try {
            val commentsList = (doc.get("comments") as? List<*>)?.mapNotNull { item ->
                val map = item as? Map<*, *> ?: return@mapNotNull null
                PostComment(
                    commentId = map["commentId"] as? String ?: "",
                    senderId = map["senderId"] as? String ?: "",
                    senderName = map["senderName"] as? String ?: "",
                    text = map["text"] as? String ?: "",
                    timestamp = (map["timestamp"] as? Long) ?: 0L,
                    reactions = (map["reactions"] as? Map<*, *>)?.map { it.key.toString() to it.value.toString() }?.toMap() ?: emptyMap(),
                    replyToId = map["replyToId"] as? String ?: "",
                    replyToName = map["replyToName"] as? String ?: ""
                )
            } ?: emptyList()
            val post = Post(
                id = doc.id,
                senderId = doc.getString("senderId") ?: "",
                senderName = doc.getString("senderName") ?: "",
                senderProfilePic = doc.getString("senderProfilePic") ?: "",
                text = doc.getString("text") ?: "",
                imageUrl = doc.getString("imageUrl") ?: "",
                audioUrl = doc.getString("audioUrl") ?: "",
                videoUrl = doc.getString("videoUrl") ?: "",
                timestamp = doc.getLong("timestamp") ?: 0L,
                reactions = (doc.get("reactions") as? Map<*, *>)?.map { it.key.toString() to it.value.toString() }?.toMap() ?: emptyMap(),
                comments = commentsList,
                viewsCount = doc.getLong("viewsCount")?.toInt() ?: 0,
                isPrivate = doc.getBoolean("isPrivate") ?: false,
                title = doc.getString("title") ?: "",
                tags = (doc.get("tags") as? List<*>)?.mapNotNull { it as? String } ?: emptyList(),
                taggedUserIds = (doc.get("taggedUserIds") as? List<*>)?.mapNotNull { it as? String } ?: emptyList(),
                feeling = doc.getString("feeling") ?: "",
                backgroundStyle = doc.getString("backgroundStyle") ?: "glass",
                textAnimation = doc.getString("textAnimation") ?: "none",
                r2ObjectKeys = (doc.get("r2ObjectKeys") as? List<*>)?.mapNotNull { it as? String } ?: emptyList(),
                isReel = doc.getBoolean("isReel") ?: false,
                expiresAt = doc.getLong("expiresAt") ?: 0L,
                imageUrls = (doc.get("imageUrls") as? List<*>)?.mapNotNull { it as? String } ?: emptyList(),
                mediaReactions = (doc.get("mediaReactions") as? Map<*, *>)?.entries?.associate { entry ->
                    entry.key.toString() to ((entry.value as? Map<*, *>)?.entries?.associate { it.key.toString() to it.value.toString() } ?: emptyMap())
                } ?: emptyMap(),
                sourceUrl = doc.getString("sourceUrl") ?: "",
                embedHtml = doc.getString("embedHtml") ?: "",
                providerName = doc.getString("providerName") ?: "",
                thumbnailUrl = doc.getString("thumbnailUrl") ?: "",
                isAdminReel = doc.getBoolean("isAdminReel") ?: false,
                postEverywhere = doc.getBoolean("postEverywhere") ?: true,
                autoGenerated = doc.getBoolean("autoGenerated") ?: false,
                autoPostType = doc.getString("autoPostType") ?: ""
            )
            if (post.expiresAt > 0L && System.currentTimeMillis() >= post.expiresAt) {
                post.r2ObjectKeys.forEach(::deleteR2Object)
                viewModelScope.launch(Dispatchers.IO) { cacheDao.deletePost(post.id) }
                doc.reference.delete()
                null
            } else if (post.isAdminReel || post.senderId in myBlocked || (post.isPrivate && post.senderId != currentUid)) {
                null
            } else post
        } catch (e: Exception) {
            Log.e("POST_PARSE", "Error parsing post ${doc.id}: ${e.message}")
            null
        }
    }

    fun createPost(
        text: String,
        imageUrl: String,
        audioUrl: String,
        videoUrl: String,
        isPrivate: Boolean,
        onComplete: (String) -> Unit,
        title: String = "",
        tags: List<String> = emptyList(),
        taggedUserIds: List<String> = emptyList(),
        feeling: String = "",
        backgroundStyle: String = "glass",
        textAnimation: String = "none",
        r2ObjectKeys: List<String> = emptyList(),
        isReel: Boolean = false,
        expiresAt: Long = 0L,
        imageUrls: List<String> = emptyList(),
        audio: com.ebchat.data.AudioTrack? = null
    ) {
        val user = getCurrentUserOrFallback() ?: return
        val postId = UUID.randomUUID().toString()
        val post = Post(
            id = postId,
            senderId = user.uid,
            senderName = user.name,
            senderProfilePic = user.profileImageUrl,
            text = text,
            imageUrl = imageUrl,
            // Only tracks picked from the admin-enabled audio library are attached.
            audioUrl = audio?.url.orEmpty(),
            audioTitle = audio?.title.orEmpty(), audioArtist = audio?.artist.orEmpty(), audioArtwork = audio?.artwork.orEmpty(), audioSource = audio?.source.orEmpty(),
            videoUrl = videoUrl,
            timestamp = System.currentTimeMillis(),
            isPrivate = isPrivate,
            title = title,
            tags = tags,
            taggedUserIds = taggedUserIds,
            feeling = feeling,
            backgroundStyle = backgroundStyle,
            textAnimation = textAnimation,
            r2ObjectKeys = r2ObjectKeys,
            isReel = isReel,
            expiresAt = expiresAt,
            imageUrls = imageUrls.ifEmpty { imageUrl.takeIf { it.isNotBlank() }?.let(::listOf).orEmpty() }
        )

        // Webhook shouldn't be called according to instruction ("কোন পোস্ট করলে রিকোয়েস্ট যাবে না")
        FirebaseFirestore.getInstance().collection("posts").document(postId)
            .set(post)
            .addOnSuccessListener {
                taggedUserIds.forEach { taggedUid ->
                    createActivityNotification(taggedUid, "post_tag", postId, "tagged you in a post${if (title.isNotBlank()) ": $title" else ""}")
                }
                if (isReel) user.friends.forEach { friendUid ->
                    createActivityNotification(friendUid, "new_reel", postId, "published a new reel")
                }
                onComplete(postId)
                loadPosts()
            }
    }

    fun editPost(postId: String, text: String, isPrivate: Boolean, title: String, tags: List<String>, onComplete: () -> Unit) {
        val postRef = FirebaseFirestore.getInstance().collection("posts").document(postId)
        postRef.update(mapOf("text" to text, "title" to title, "tags" to tags, "isPrivate" to isPrivate, "editedAt" to System.currentTimeMillis()))
            .addOnSuccessListener {
                onComplete()
                loadPosts()
            }
    }

    fun deletePost(postId: String) {
        val postRef = FirebaseFirestore.getInstance().collection("posts").document(postId)
        postRef.get().addOnSuccessListener { document ->
            val r2Keys = (document.get("r2ObjectKeys") as? List<*>)?.mapNotNull { it as? String }.orEmpty()
            val legacyMediaUrls = listOfNotNull(
                document.getString("imageUrl"), document.getString("videoUrl"), document.getString("audioUrl")
            ).filter { it.isNotBlank() }
            r2Keys.forEach(::deleteR2Object)
            viewModelScope.launch(Dispatchers.IO) {
                if (r2Keys.isEmpty()) legacyMediaUrls.forEach { url ->
                    deleteSupabaseObject(url)
                    localUploadFiles.remove(url)?.let { localUri ->
                        try { File(java.net.URI(localUri)).delete() } catch (_: Exception) {}
                    }
                }
                cacheDao.deletePost(postId)
                postRef.delete().addOnSuccessListener { loadPosts() }
                    .addOnFailureListener { Log.e("POST_DELETE", "Firestore delete failed: ${it.message}") }
            }
        }.addOnFailureListener { Log.e("POST_DELETE", "Could not load post metadata: ${it.message}") }
    }

    fun reactToPost(postId: String, reactionType: String) {
        val user = getCurrentUserOrFallback() ?: return
        val postRef = FirebaseFirestore.getInstance().collection("posts").document(postId)
        postRef.get().addOnSuccessListener { doc ->
            if (doc.exists()) {
                val currentReactions = (doc.get("reactions") as? Map<*, *>)?.entries?.associate { it.key.toString() to it.value.toString() }?.toMutableMap() ?: mutableMapOf()
                if (currentReactions[user.uid] == reactionType) {
                    currentReactions.remove(user.uid)
                } else {
                    currentReactions[user.uid] = reactionType
                }
                postRef.update("reactions", currentReactions).addOnSuccessListener {
                    if (currentReactions[user.uid] == reactionType) {
                        createActivityNotification(
                            doc.getString("senderId") ?: "", "post_reaction", postId,
                            "reacted $reactionType to your post"
                        )
                    }
                }
            }
        }
    }

    fun reactToPostMedia(postId: String, mediaKey: String, reactionType: String = "❤️") {
        val user = getCurrentUserOrFallback() ?: return
        val ref = FirebaseFirestore.getInstance().collection("posts").document(postId)
        ref.get().addOnSuccessListener { doc ->
            val root = (doc.get("mediaReactions") as? Map<*, *>)?.entries?.associate { entry ->
                entry.key.toString() to ((entry.value as? Map<*, *>)?.entries?.associate { it.key.toString() to it.value.toString() }?.toMutableMap() ?: mutableMapOf())
            }?.toMutableMap() ?: mutableMapOf()
            val reactions = root[mediaKey]?.toMutableMap() ?: mutableMapOf()
            if (reactions[user.uid] == reactionType) reactions.remove(user.uid) else reactions[user.uid] = reactionType
            root[mediaKey] = reactions
            ref.update("mediaReactions", root).addOnSuccessListener {
                if (reactions[user.uid] == reactionType) createActivityNotification(doc.getString("senderId") ?: "", "media_reaction", postId, "liked a photo in your post")
            }
        }
    }

    fun commentOnPost(postId: String, text: String, replyToId: String = "", replyToName: String = "") {
        val user = getCurrentUserOrFallback() ?: return
        val comment = PostComment(
            commentId = UUID.randomUUID().toString(), senderId = user.uid, senderName = user.name,
            text = text, timestamp = System.currentTimeMillis(), replyToId = replyToId, replyToName = replyToName
        )
        val postRef = FirebaseFirestore.getInstance().collection("posts").document(postId)
        postRef.get().addOnSuccessListener { doc ->
            if (doc.exists()) {
                val commentsList = (doc.get("comments") as? List<*>)?.mapNotNull { item ->
                    val map = item as? Map<*, *> ?: return@mapNotNull null
                    PostComment(
                        commentId = map["commentId"] as? String ?: "", senderId = map["senderId"] as? String ?: "",
                        senderName = map["senderName"] as? String ?: "", text = map["text"] as? String ?: "",
                        timestamp = (map["timestamp"] as? Long) ?: 0L,
                        reactions = (map["reactions"] as? Map<*, *>)?.map { it.key.toString() to it.value.toString() }?.toMap() ?: emptyMap(),
                        replyToId = map["replyToId"] as? String ?: "", replyToName = map["replyToName"] as? String ?: ""
                    )
                }?.toMutableList() ?: mutableListOf()

                commentsList.add(comment)
                postRef.update("comments", commentsList).addOnSuccessListener {
                    createActivityNotification(
                        doc.getString("senderId") ?: "", "post_comment", postId,
                        "commented on your post"
                    )
                }
            }
        }
    }

    fun reactToPostComment(postId: String, commentId: String, reaction: String = "❤️") {
        val uid = currentFirebaseUser()?.uid ?: return
        val ref = FirebaseFirestore.getInstance().collection("posts").document(postId)
        FirebaseFirestore.getInstance().runTransaction { tx ->
            val doc = tx.get(ref)
            val comments = (doc.get("comments") as? List<*>)?.mapNotNull { (it as? Map<*, *>)?.entries?.associate { entry -> entry.key.toString() to entry.value }?.toMutableMap() }?.toMutableList() ?: mutableListOf()
            val index = comments.indexOfFirst { it["commentId"] == commentId }; if (index < 0) return@runTransaction false
            val reactions = (comments[index]["reactions"] as? Map<*, *>)?.entries?.associate { it.key.toString() to it.value.toString() }?.toMutableMap() ?: mutableMapOf()
            if (reactions[uid] == reaction) reactions.remove(uid) else reactions[uid] = reaction
            comments[index]["reactions"] = reactions; tx.update(ref, "comments", comments); true
        }
    }

    fun incrementPostViews(postId: String) {
        val uid = currentFirebaseUser()?.uid ?: return
        try {
            val postRef = FirebaseFirestore.getInstance().collection("posts").document(postId)
            FirebaseFirestore.getInstance().runTransaction { transaction ->
                val snapshot = transaction.get(postRef)
                val viewers = (snapshot.get("viewerIds") as? List<*>)?.mapNotNull { it as? String }.orEmpty()
                if (uid in viewers) return@runTransaction false
                transaction.update(postRef, mapOf("viewsCount" to ((snapshot.getLong("viewsCount") ?: 0L) + 1L), "viewerIds" to (viewers + uid).distinct().takeLast(50_000)))
                true
            }.addOnFailureListener { e -> Log.e("POSTS_VIEWS", "Failed unique view: ${e.message}") }
        } catch (e: Exception) { Log.e("POSTS_VIEWS", "Error incrementing views: ${e.message}") }
    }

    // --- Group Chats Logic ---

    fun loadGroups() {
        // Quick initial load from local cache
        viewModelScope.launch {
            try {
                cacheDao.getAllGroups().firstOrNull()?.let { cached ->
                    if (_groupsState.value.isEmpty()) {
                        _groupsState.value = cached.map { it.toGroup() }
                    }
                }
            } catch (e: Exception) {
                Log.e("FIRESTORE_GROUPS", "Cache load failed: ${e.message}")
            }
        }

        FirebaseFirestore.getInstance().collection("groups")
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    Log.e("FIRESTORE_GROUPS", "Load groups failed: ${error.message}")
                    return@addSnapshotListener
                }
                if (snapshot != null) {
                    val list = mutableListOf<Group>()
                    val currentUid = currentFirebaseUser()?.uid ?: ""

                    for (doc in snapshot.documents) {
                        try {
                            val members = (doc.get("members") as? List<*>)?.mapNotNull { it as? String } ?: emptyList()
                            if (members.contains(currentUid)) {
                                // Full record first (live call, pinned note, admins, polls…); the
                                // hand-built copy is only a fallback for unusual documents.
                                val group = runCatching { doc.toObject(Group::class.java)?.copy(id = doc.id, members = members) }.getOrNull() ?: Group(
                                    id = doc.id,
                                    name = doc.getString("name") ?: "",
                                    profileUrl = doc.getString("profileUrl") ?: "",
                                    members = members,
                                    createdAt = doc.getLong("createdAt") ?: 0L,
                                    lastMessage = doc.getString("lastMessage") ?: "",
                                    createdBy = doc.getString("createdBy") ?: ""
                                )
                                list.add(group)
                            }
                        } catch (e: Exception) {}
                    }
                    // Sort locally
                    list.sortByDescending { it.createdAt }
                    _groupsState.value = list

                    // Cache to local db
                    viewModelScope.launch(Dispatchers.IO) {
                        cacheDao.insertGroups(list.map { CachedGroup.fromGroup(it) })
                    }
                }
            }
    }

    fun createGroup(name: String, profileUrl: String, members: List<String>, onComplete: (Group) -> Unit) {
        val user = getCurrentUserOrFallback() ?: return
        val groupId = UUID.randomUUID().toString()
        val allMembers = (members + user.uid).distinct()
        
        val group = Group(
            id = groupId,
            name = name,
            profileUrl = profileUrl,
            members = allMembers,
            createdAt = System.currentTimeMillis(),
            lastMessage = "Group created by ${user.name}",
            createdBy = user.uid
        )

        // Webhook shouldn't be called for groups according to instruction ("গ্রুপের ভিতর কোন ওয়েব যাবে না")
        FirebaseFirestore.getInstance().collection("groups").document(groupId)
            .set(group)
            .addOnSuccessListener {
                onComplete(group)
                loadGroups()

                // Add initial system action log message (fire-and-forget)
                val actionMessageId = UUID.randomUUID().toString()
                val systemMsg = GroupMessage(
                    messageId = actionMessageId,
                    groupId = groupId,
                    senderId = "system",
                    senderName = "SYSTEM",
                    text = "${user.name} created the group \"$name\"",
                    timestamp = System.currentTimeMillis()
                )
                FirebaseFirestore.getInstance().collection("groups").document(groupId)
                    .collection("messages").document(actionMessageId).set(systemMsg)
            }
    }

    fun addGroupMembers(group: Group, memberIds: List<String>, onComplete: (Boolean) -> Unit = {}) {
        val actor = getCurrentUserOrFallback() ?: return onComplete(false)
        val newMembers = (group.members + memberIds).distinct()
        val ref = FirebaseFirestore.getInstance().collection("groups").document(group.id)
        ref.update("members", newMembers).addOnSuccessListener {
            memberIds.forEach { uid ->
                createActivityNotification(uid, "group_added", group.id, "added you to ${group.name}")
            }
            val messageId = UUID.randomUUID().toString()
            ref.collection("messages").document(messageId).set(
                GroupMessage(
                    messageId = messageId,
                    groupId = group.id,
                    senderId = "system",
                    senderName = "SYSTEM",
                    text = "${actor.name} added ${memberIds.size} member(s)",
                    timestamp = System.currentTimeMillis()
                )
            )
            _activeGroup.value = group.copy(members = newMembers)
            onComplete(true)
        }.addOnFailureListener { onComplete(false) }
    }

    /**
     * Creates the signaling room and sends invitations without mounting the host's
     * WebRTC screen. The host joins later from the notification, matching invitees.
     */
    fun createNotificationOnlyGroupCall(group: Group, video: Boolean, onComplete: (Boolean) -> Unit = {}) {
        val caller = getCurrentUserOrFallback()
        if (caller == null || caller.uid !in group.members) {
            onComplete(false)
            return
        }
        val roomId = UUID.randomUUID().toString()
        val members = group.members.distinct().take(6)
        if (members.isEmpty()) {
            onComplete(false)
            return
        }
        val now = System.currentTimeMillis()
        val roomData = mapOf(
            "roomId" to roomId,
            "groupId" to group.id,
            "groupName" to group.name,
            "hostId" to caller.uid,
            "status" to "active",
            "video" to video,
            "memberIds" to members.associateWith { true },
            "createdAt" to now,
            "expiresAt" to now + 60 * 60 * 1000L
        )
        getDatabaseInstance().getReference("groupCalls").child(roomId).setValue(roomData)
            .addOnSuccessListener {
                inviteGroupMembersToCall(group, video, roomId, includeCaller = true)
                onComplete(true)
            }
            .addOnFailureListener {
                Log.e("GROUP_CALL", "Could not create notification-only room", it)
                onComplete(false)
            }
    }

    fun inviteGroupMembersToCall(
        group: Group,
        video: Boolean,
        roomId: String = "",
        includeCaller: Boolean = false
    ) {
        val caller = getCurrentUserOrFallback() ?: return
        if (caller.uid !in group.members || roomId.isBlank()) return
        val inviteKey = "${caller.uid}:${group.id}:$roomId"
        if (!dispatchedGroupCallRooms.add(inviteKey)) {
            Log.d("GROUP_CALL", "Skipping duplicate invite dispatch for $inviteKey")
            return
        }
        val callType = if (video) "video" else "audio"
        val roster = group.members.distinct().take(30).joinToString(",")
        val recipients = if (includeCaller) {
            group.members.distinct().take(30)
        } else {
            group.members.filterNot { it == caller.uid }.distinct().take(30)
        }
        recipients.forEach { memberUid ->
            withUserFcmToken(memberUid) { token ->
                triggerFcmGatewayNotification(
                    gatewayUrl = routed("calls"),
                    targetToken = token,
                    senderName = caller.name,
                    messageBody = "${caller.name} started a group $callType call in ${group.name}",
                    senderId = caller.uid,
                    senderProfileUrl = caller.profileImageUrl,
                    notificationType = "group_call",
                    targetId = group.id,
                    extraData = mapOf(
                        "roomId" to roomId,
                        "groupId" to group.id,
                        "groupName" to group.name,
                        "memberIds" to roster,
                        "videoCall" to video.toString()
                    )
                )
            }
        }
    }

    // ---- Live group call bar ---------------------------------------------------------------
    private val _activeGroupCall = MutableStateFlow<com.ebchat.data.ActiveGroupCallInfo?>(null)
    /** Non-null while a call is running in the open group: drives the Join bar for every member. */
    val activeGroupCall: StateFlow<com.ebchat.data.ActiveGroupCallInfo?> = _activeGroupCall.asStateFlow()
    private var groupDocListener: ListenerRegistration? = null
    private var groupDocListenerId: String = ""
    private var groupCallRoomRef: com.google.firebase.database.DatabaseReference? = null
    private var groupCallRoomListener: ValueEventListener? = null

    private fun stopWatchingGroupCallRoom() {
        groupCallRoomListener?.let { groupCallRoomRef?.removeEventListener(it) }
        groupCallRoomListener = null; groupCallRoomRef = null
    }

    private fun watchGroupLive(groupId: String) {
        if (groupId.isBlank()) return
        if (groupDocListenerId == groupId && groupDocListener != null) return
        groupDocListener?.remove(); stopWatchingGroupCallRoom(); _activeGroupCall.value = null
        groupDocListenerId = groupId
        groupDocListener = FirebaseFirestore.getInstance().collection("groups").document(groupId)
            .addSnapshotListener { doc, _ ->
                if (doc == null || !doc.exists() || groupDocListenerId != groupId) return@addSnapshotListener
                // Keep the open group fresh (members, pinned message, admin settings).
                runCatching { doc.toObject(Group::class.java) }.getOrNull()?.let { fresh ->
                    if (_activeGroup.value?.id == groupId) _activeGroup.value = fresh.copy(id = groupId)
                }
                val roomId = doc.getString("activeCallRoomId").orEmpty()
                val startedAt = doc.getLong("activeCallStartedAt") ?: 0L
                val fresh = roomId.isNotBlank() && System.currentTimeMillis() - startedAt < 3 * 60 * 60 * 1000L
                if (!fresh) { stopWatchingGroupCallRoom(); _activeGroupCall.value = null; return@addSnapshotListener }
                val base = com.ebchat.data.ActiveGroupCallInfo(
                    roomId = roomId,
                    hostId = doc.getString("activeCallHostId").orEmpty(),
                    hostName = doc.getString("activeCallHostName").orEmpty(),
                    video = doc.getBoolean("activeCallVideo") ?: false,
                    startedAt = startedAt
                )
                if (groupCallRoomRef?.key == roomId) return@addSnapshotListener
                stopWatchingGroupCallRoom()
                _activeGroupCall.value = base
                val ref = getDatabaseInstance().getReference("groupCalls").child(roomId)
                groupCallRoomRef = ref
                groupCallRoomListener = ref.addValueEventListener(object : ValueEventListener {
                    override fun onDataChange(snapshot: DataSnapshot) {
                        val status = snapshot.child("status").getValue(String::class.java)
                        val people = snapshot.child("participants").children.count { it.child("removed").getValue(Boolean::class.java) != true }
                        val abandoned = people == 0 && System.currentTimeMillis() - startedAt > 60_000L
                        if (!snapshot.exists() || status == "ended" || abandoned) {
                            _activeGroupCall.value = null
                            // Tidy a stale pointer so the bar disappears for everyone.
                            com.ebchat.call.GroupCallEngine.clearGroupPointer(groupId, roomId)
                            if (abandoned && status != "ended") runCatching { ref.child("status").setValue("ended") }
                        } else {
                            _activeGroupCall.value = base.copy(
                                participantCount = people,
                                video = snapshot.child("video").getValue(Boolean::class.java) ?: base.video,
                                hostId = snapshot.child("hostId").getValue(String::class.java) ?: base.hostId
                            )
                        }
                    }
                    override fun onCancelled(error: DatabaseError) {
                        // No read access to the room (older rules): trust the group record for one hour.
                        _activeGroupCall.value = base.takeIf { System.currentTimeMillis() - startedAt < 60 * 60 * 1000L }
                    }
                })
            }
    }

    private fun stopWatchingGroupLive() {
        groupDocListener?.remove(); groupDocListener = null; groupDocListenerId = ""
        stopWatchingGroupCallRoom(); _activeGroupCall.value = null
    }

    /** One vote per member per poll; voting again moves the vote. */
    fun voteGroupPoll(groupId: String, messageId: String, optionIndex: Int) {
        val uid = currentFirebaseUser()?.uid ?: return
        if (groupId.isBlank() || messageId.isBlank()) return
        FirebaseFirestore.getInstance().collection("groups").document(groupId)
            .update(com.google.firebase.firestore.FieldPath.of("pollVotes", messageId, uid), optionIndex.toLong())
            .addOnFailureListener { Log.w("GROUP_POLL", "Vote failed: ${it.message}") }
    }

    /** Smart group settings (pin, description, admin-only, slow mode, co-admins). */
    fun updateGroupSmart(groupId: String, fields: Map<String, Any>, announce: String? = null) {
        if (groupId.isBlank() || fields.isEmpty()) return
        val ref = FirebaseFirestore.getInstance().collection("groups").document(groupId)
        ref.update(fields).addOnSuccessListener {
            if (!announce.isNullOrBlank()) {
                val messageId = UUID.randomUUID().toString()
                ref.collection("messages").document(messageId).set(
                    GroupMessage(messageId = messageId, groupId = groupId, senderId = "system", senderName = "SYSTEM", text = announce, timestamp = System.currentTimeMillis())
                )
            }
        }.addOnFailureListener { Log.w("GROUP_SMART", "Group update failed: ${it.message}") }
    }

    /** Ring specific people into a running group call (also used for "Add people"). */
    fun inviteUsersToGroupCall(group: Group, userIds: List<String>, video: Boolean, roomId: String) {
        val caller = getCurrentUserOrFallback() ?: return
        if (roomId.isBlank()) return
        val callType = if (video) "video" else "audio"
        val roster = (group.members + userIds).distinct().take(30).joinToString(",")
        userIds.filter { it != caller.uid }.distinct().forEach { memberUid ->
            withUserFcmToken(memberUid) { token ->
                triggerFcmGatewayNotification(
                    gatewayUrl = routed("calls"), targetToken = token, senderName = caller.name,
                    messageBody = "${caller.name} invited you to a group $callType call in ${group.name}",
                    senderId = caller.uid, senderProfileUrl = caller.profileImageUrl,
                    notificationType = "group_call", targetId = group.id,
                    extraData = mapOf("roomId" to roomId, "groupId" to group.id, "groupName" to group.name, "memberIds" to roster, "videoCall" to video.toString())
                )
            }
        }
    }

    fun selectGroup(group: Group?) {
        stopListeningToGroupVoice()
        _activeGroup.value = group
        if (group != null) watchGroupLive(group.id) else stopWatchingGroupLive()
        if (group != null) {
            startListeningToGroupMessages(group.id)
            startListeningToGroupVoice(group.id)
        } else {
            _groupMessagesState.value = emptyList()
            _groupVoiceRecorders.value = emptySet()
        }
    }

    fun setGroupVoiceRecordingState(groupId: String, isRecording: Boolean) {
        val uid = currentFirebaseUser()?.uid ?: return
        val ref = getDatabaseInstance().getReference("groupVoiceRecording").child(groupId).child(uid)
        if (isRecording) ref.setValue(true) else ref.removeValue()
    }

    private fun startListeningToGroupVoice(groupId: String) {
        val ref = getDatabaseInstance().getReference("groupVoiceRecording").child(groupId)
        activeGroupVoiceId = groupId
        activeGroupVoiceListener = ref.addValueEventListener(object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                _groupVoiceRecorders.value = snapshot.children.filter { it.getValue(Boolean::class.java) == true }.map { it.key.orEmpty() }.toSet()
            }
            override fun onCancelled(error: DatabaseError) { _groupVoiceRecorders.value = emptySet() }
        })
    }

    private fun stopListeningToGroupVoice() {
        val groupId = activeGroupVoiceId
        activeGroupVoiceListener?.let { listener ->
            if (!groupId.isNullOrBlank()) getDatabaseInstance().getReference("groupVoiceRecording").child(groupId).removeEventListener(listener)
        }
        activeGroupVoiceListener = null
        activeGroupVoiceId = null
        _groupVoiceRecorders.value = emptySet()
    }

    private fun startListeningToGroupMessages(groupId: String) {
        // Quick initial load from local cache
        viewModelScope.launch {
            try {
                cacheDao.getGroupMessages(groupId).firstOrNull()?.let { cached ->
                    if (_groupMessagesState.value.isEmpty()) {
                                                    _groupMessagesState.value = cached.map { it.toGroupMessage() }
                                .filter { isVisibleMessage(it.expiresAt) }

                    }
                }
            } catch (e: Exception) {
                Log.e("FIRESTORE_GROUP_MSGS", "Cache load failed: ${e.message}")
            }
        }

        FirebaseFirestore.getInstance().collection("groups").document(groupId)
            .collection("messages")
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    Log.e("FIRESTORE_GROUP_MSGS", "Listen failed: ${error.message}")
                    return@addSnapshotListener
                }
                if (snapshot != null) {
                    val messages = mutableListOf<GroupMessage>()
                    for (doc in snapshot.documents) {
                        try {
                            val msg = GroupMessage(
                                messageId = doc.id,
                                groupId = groupId,
                                senderId = doc.getString("senderId") ?: "",
                                senderName = doc.getString("senderName") ?: "",
                                text = doc.getString("text") ?: "",
                                timestamp = doc.getLong("timestamp") ?: 0L,
                                imageUrl = doc.getString("imageUrl"),
                                voiceUrl = doc.getString("voiceUrl"),
                                voiceDurationSec = doc.getLong("voiceDurationSec")?.toInt(),
                                replyToId = doc.getString("replyToId"),
                                replyToText = doc.getString("replyToText"),
                                replyToSenderName = doc.getString("replyToSenderName"),
                                expiresAt = doc.getLong("expiresAt") ?: 0L
                            )
                            if (isVisibleMessage(msg.expiresAt)) messages.add(msg)
                        } catch (e: Exception) {}
                    }
                    // Sort locally
                    messages.sortBy { it.timestamp }
                    _groupMessagesState.value = messages

                    // Cache locally
                    viewModelScope.launch(Dispatchers.IO) {
                        cacheDao.insertGroupMessages(messages.map { CachedGroupMessage.fromGroupMessage(it) })
                    }
                }
            }
    }

    fun sendGroupMessage(
        groupId: String,
        text: String,
        imageUrl: String? = null,
        voiceUrl: String? = null,
        voiceDurationSec: Int? = null,
        replyTo: GroupMessage? = null
    ) {
        val user = getCurrentUserOrFallback() ?: return
        val messageId = UUID.randomUUID().toString()
        val sentAt = System.currentTimeMillis()
        notifyMentionedUsers(text, groupId, _activeGroup.value?.takeIf { it.id == groupId }?.let { g -> "in ${g.name}" } ?: "in a group", _activeGroup.value?.members)
        val msg = GroupMessage(
            messageId = messageId,
            groupId = groupId,
            senderId = user.uid,
            senderName = user.name,
            text = text,
            timestamp = sentAt,
            expiresAt = outgoingExpiryAt(sentAt),
            imageUrl = imageUrl,
            voiceUrl = voiceUrl,
            voiceDurationSec = voiceDurationSec,
            replyToId = replyTo?.messageId,
            replyToText = replyTo?.text?.take(240),
            replyToSenderName = replyTo?.senderName
        )

        // Webhooks strictly disabled for groups ("গ্রুপের ভিতর লগ এড করা যাবে এখানেও কোন ওয়েব যাবে না")
        val groupRef = FirebaseFirestore.getInstance().collection("groups").document(groupId)
        groupRef.collection("messages").document(messageId).set(msg)
            .addOnSuccessListener {
                val lastMsgText = if (voiceUrl != null) "Voice message" else if (imageUrl != null) "Photo" else text
                groupRef.update("lastMessage", "${user.name}: $lastMsgText")
                groupRef.get().addOnSuccessListener { groupDoc ->
                    val members = (groupDoc.get("members") as? List<*>)?.mapNotNull { it as? String }.orEmpty()
                    members.filter { it != user.uid }.forEach { uid ->
                        createActivityNotification(uid, "group_message", groupId, "sent a message in ${groupDoc.getString("name") ?: "your group"}")
                    }
                }
            }
    }

    fun deleteGroupMessage(groupId: String, messageId: String) {
        val groupRef = FirebaseFirestore.getInstance().collection("groups").document(groupId)
        groupRef.collection("messages").document(messageId).delete()
    }


    // ---------------------------------------------------------------------------------------
    // Admin chat background gallery (Firestore `chatBackgrounds`, images in storage)
    // ---------------------------------------------------------------------------------------
    private fun listenChatBackgrounds() {
        chatBackgroundsListener?.remove()
        chatBackgroundsListener = FirebaseFirestore.getInstance().collection("chatBackgrounds")
            .addSnapshotListener { snapshot, error ->
                if (error != null || snapshot == null) return@addSnapshotListener
                _chatBackgroundImages.value = snapshot.documents.mapNotNull { doc ->
                    val url = doc.getString("url").orEmpty()
                    if (!url.startsWith("https://")) null else ChatBackgroundImage(
                        id = doc.id,
                        name = doc.getString("name").orEmpty(),
                        url = url,
                        premium = doc.getBoolean("premium") == true,
                        createdAt = doc.getLong("createdAt") ?: 0L
                    )
                }.sortedByDescending { it.createdAt }
            }
    }

    private fun isAdminAccount(): Boolean = AdminAccess.isAdmin()

    fun addChatBackground(bytes: ByteArray, mimeType: String, name: String, premium: Boolean, onResult: (Boolean, String) -> Unit) {
        if (!isAdminAccount()) return onResult(false, "Only the admin can add backgrounds")
        val ext = when { mimeType.contains("png") -> "png"; mimeType.contains("webp") -> "webp"; else -> "jpg" }
        uploadFileToSupabase(
            bucket = "chat_images",
            fileName = "chat_background_${System.currentTimeMillis()}.$ext",
            fileBytes = bytes,
            contentType = mimeType.ifBlank { "image/jpeg" },
            onSuccess = { url ->
                FirebaseFirestore.getInstance().collection("chatBackgrounds").add(
                    mapOf(
                        "name" to name.trim().take(60).ifBlank { "Background" },
                        "url" to url,
                        "premium" to premium,
                        "createdAt" to System.currentTimeMillis(),
                        "createdBy" to currentFirebaseUser()?.uid.orEmpty()
                    )
                ).addOnSuccessListener { onResult(true, "Background added") }
                    .addOnFailureListener { onResult(false, it.localizedMessage ?: "Could not save background") }
            },
            onFailure = { onResult(false, it) }
        )
    }

    fun deleteChatBackground(image: ChatBackgroundImage, onResult: (Boolean, String) -> Unit) {
        if (!isAdminAccount()) return onResult(false, "Only the admin can delete backgrounds")
        FirebaseFirestore.getInstance().collection("chatBackgrounds").document(image.id).delete()
            .addOnSuccessListener {
                viewModelScope.launch(Dispatchers.IO) { runCatching { deleteSupabaseObject(image.url) } }
                onResult(true, "Background deleted")
            }
            .addOnFailureListener { onResult(false, it.localizedMessage ?: "Could not delete background") }
    }

    // ---------------------------------------------------------------------------------------
    // Custom sounds: admin default in `app_config/sounds`, downloaded quietly on each phone.
    // ---------------------------------------------------------------------------------------
    private fun listenGlobalSounds() {
        soundConfigListener?.remove()
        soundConfigListener = FirebaseFirestore.getInstance().collection("app_config").document("sounds")
            .addSnapshotListener { doc, error ->
                if (error != null) return@addSnapshotListener
                val notificationUrl = doc?.getString("notificationUrl").orEmpty()
                val typingUrl = doc?.getString("typingUrl").orEmpty()
                val likeUrl = doc?.getString("likeUrl").orEmpty()
                _globalSoundUrls.value = mapOf(AppSoundStore.NOTIFICATION to notificationUrl, AppSoundStore.TYPING to typingUrl, AppSoundStore.LIKE to likeUrl)
                viewModelScope.launch {
                    // Already-downloaded sounds are decoded first so playback is instant even offline.
                    withContext(Dispatchers.IO) { AppSoundStore.warmUp(getApplication()) }
                    AppSoundStore.syncGlobal(getApplication(), AppSoundStore.NOTIFICATION, notificationUrl)
                    AppSoundStore.syncGlobal(getApplication(), AppSoundStore.TYPING, typingUrl)
                    AppSoundStore.syncGlobal(getApplication(), AppSoundStore.LIKE, likeUrl)
                }
            }
    }

    fun publishGlobalSound(kind: String, bytes: ByteArray, mimeType: String, onResult: (Boolean, String) -> Unit) {
        if (!isAdminAccount()) return onResult(false, "Only the admin can change the default sound")
        if (bytes.size > 2 * 1024 * 1024) return onResult(false, "Please use a sound smaller than 2 MB")
        uploadFileToSupabase(
            bucket = "chat_images",
            fileName = "app_sound_${kind}_${System.currentTimeMillis()}.mp3",
            fileBytes = bytes,
            contentType = mimeType.ifBlank { "audio/mpeg" },
            onSuccess = { url ->
                val field = AppSoundStore.configField(kind)
                val previous = _globalSoundUrls.value[kind].orEmpty()
                FirebaseFirestore.getInstance().collection("app_config").document("sounds")
                    .set(mapOf(field to url, "updatedAt" to System.currentTimeMillis()), SetOptions.merge())
                    .addOnSuccessListener {
                        if (previous.isNotBlank() && previous != url) viewModelScope.launch(Dispatchers.IO) { runCatching { deleteSupabaseObject(previous) } }
                        onResult(true, "Default sound published. Phones update it in the background.")
                    }
                    .addOnFailureListener { onResult(false, it.localizedMessage ?: "Could not publish sound") }
            },
            onFailure = { onResult(false, it) }
        )
    }

    fun clearGlobalSound(kind: String, onResult: (Boolean, String) -> Unit) {
        if (!isAdminAccount()) return onResult(false, "Only the admin can change the default sound")
        val field = AppSoundStore.configField(kind)
        val previous = _globalSoundUrls.value[kind].orEmpty()
        FirebaseFirestore.getInstance().collection("app_config").document("sounds")
            .set(mapOf(field to "", "updatedAt" to System.currentTimeMillis()), SetOptions.merge())
            .addOnSuccessListener {
                if (previous.isNotBlank()) viewModelScope.launch(Dispatchers.IO) { runCatching { deleteSupabaseObject(previous) } }
                onResult(true, "Built-in sound restored for everyone")
            }
            .addOnFailureListener { onResult(false, it.localizedMessage ?: "Could not reset sound") }
    }

    // ---------------------------------------------------------------------------------------
    // Profile viewers: short-lived RTDB inbox, saved on the owner's phone, then deleted.
    // ---------------------------------------------------------------------------------------
    fun recordProfileView(target: User) {
        val me = currentFirebaseUser()?.uid ?: return
        if (target.uid.isBlank() || target.uid == me) return
        val app = getApplication<Application>()
        ProfileViewerStore.load(app, me)
        if (!ProfileViewerStore.shareVisits.value) return
        if (!ProfileViewerStore.shouldRecordVisit(app, target.uid)) return
        val profile = _currentUserState.value
        val payload = mutableMapOf<String, Any>(
            "viewerId" to me,
            "timestamp" to ServerValue.TIMESTAMP
        )
        profile?.name?.takeIf { it.isNotBlank() }?.let { payload["viewerName"] = it.take(80) }
        profile?.username?.takeIf { it.isNotBlank() }?.let { payload["viewerUsername"] = it.take(40) }
        profile?.profileImageUrl?.takeIf { it.isNotBlank() && it.length <= 600 }?.let { payload["viewerImage"] = it }
        runCatching {
            getDatabaseInstance().getReference("profileViews").child(target.uid).child(me).setValue(payload)
        }
    }

    private fun listenProfileViews(uid: String) {
        val app = getApplication<Application>()
        ProfileViewerStore.load(app, uid)
        profileViewsListener?.let { listener -> profileViewsRef?.removeEventListener(listener) }
        val ref = runCatching { getDatabaseInstance().getReference("profileViews").child(uid) }.getOrNull() ?: return
        profileViewsRef = ref
        profileViewsListener = ref.addChildEventListener(object : com.google.firebase.database.ChildEventListener {
            override fun onChildAdded(snapshot: DataSnapshot, previousChildName: String?) = consume(snapshot)
            override fun onChildChanged(snapshot: DataSnapshot, previousChildName: String?) = consume(snapshot)
            override fun onChildRemoved(snapshot: DataSnapshot) {}
            override fun onChildMoved(snapshot: DataSnapshot, previousChildName: String?) {}
            override fun onCancelled(error: DatabaseError) {}
            private fun consume(snapshot: DataSnapshot) {
                val viewerId = snapshot.child("viewerId").getValue(String::class.java) ?: snapshot.key.orEmpty()
                if (viewerId.isBlank() || viewerId == uid) { snapshot.ref.removeValue(); return }
                val known = _usersState.value.firstOrNull { it.uid == viewerId }
                ProfileViewerStore.merge(
                    app, uid, ProfileViewer(
                        viewerId = viewerId,
                        name = snapshot.child("viewerName").getValue(String::class.java).orEmpty().ifBlank { known?.name.orEmpty() },
                        username = snapshot.child("viewerUsername").getValue(String::class.java).orEmpty().ifBlank { known?.username.orEmpty() },
                        imageUrl = snapshot.child("viewerImage").getValue(String::class.java).orEmpty().ifBlank { known?.profileImageUrl.orEmpty() },
                        lastViewedAt = snapshot.child("timestamp").getValue(Long::class.java) ?: System.currentTimeMillis()
                    )
                )
                // Saved locally; remove the server copy so the database keeps no history.
                snapshot.ref.removeValue()
            }
        })
    }

    override fun onCleared() {
        postsHeadListener?.remove()
        postsHeadListener = null
        postsPageGeneration++
        noteListeners.values.forEach { it.remove() }
        noteListeners.clear()
        _friendNotesState.value = emptyMap()
        stopTypingLoop()
        val database = runCatching { getDatabaseInstance() }.getOrNull()
        // Same guard as above: clearing the ViewModel must never throw when Firebase
        // was never initialised (offline mode) — e.g. on activity destroy.
        val currentUid = currentFirebaseUser()?.uid
        val chatId = activeChatId

        stopListeningToTyping()
        stopListeningToVoiceRecording()
        stopListeningToUpload()
        stopListeningToGroupVoice()
        activeChatListener?.let { listener -> if (database != null && chatId != null) database.getReference("chats").child(chatId).child("messages").removeEventListener(listener) }
        activeReceiptListener?.let { listener -> if (database != null && chatId != null && currentUid != null) database.getReference("delivery_receipts").child(currentUid).child(chatId).removeEventListener(listener) }
        activeChatThemeListener?.let { listener -> if (database != null && chatId != null) database.getReference("chat_settings").child(chatId).child("theme").removeEventListener(listener) }
        activeQuickReactionListener?.let { (ref, l) -> ref.removeEventListener(l) }; activeQuickReactionListener = null
        activeReactionsListener?.let { (ref, l) -> ref.removeEventListener(l) }; activeReactionsListener = null
        globalNotificationListener?.let { listener -> if (database != null && currentUid != null) database.getReference("notifications").child(currentUid).removeEventListener(listener) }
        flagshipRtdbListener?.let { listener -> flagshipRtdbRef?.removeEventListener(listener) }

        activityNotificationListener?.remove()
        currentUserProfileListener?.remove()
        flagshipListener?.remove()
        chatBackgroundsListener?.remove()
        soundConfigListener?.remove()
        profileViewsListener?.let { listener -> profileViewsRef?.removeEventListener(listener) }
        featureRequestListener?.remove()
        premiumRequestListener?.remove()
        friendRequestListener?.remove()
        sentFriendRequestListener?.remove()
        messageRequestListener?.remove()
        sentMessageRequestListener?.remove()
        notificationCacheJob?.cancel()
        conversationIdsJob?.cancel()

        networkCallback?.let { callback ->
            val connectivity = getApplication<Application>().getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            if (connectivity != null) runCatching { connectivity.unregisterNetworkCallback(callback) }
        }
        networkCallback = null
        super.onCleared()
    }

    fun getLastMessageFlow(otherUserUid: String): Flow<Message?> {
        val currentUid = currentFirebaseUser()?.uid ?: return flowOf(null)
        val sorted = listOf(currentUid, otherUserUid).sorted()
        val chatId = "${sorted[0]}_${sorted[1]}"
        return cacheDao.getMessagesForChat(chatId).map { cachedList ->
            cachedList.lastOrNull()?.toMessage()
        }
    }
}

// Global network check helper function
private fun isNetworkAvailable(context: Context): Boolean {
    return try {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val activeNet = cm.activeNetwork ?: return true
        val capabilities = cm.getNetworkCapabilities(activeNet) ?: return true
        capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    } catch (e: Exception) {
        true
    }
}

/** App themes that require Convo Premium plus the advanced-themes flag. */
val PREMIUM_APP_THEMES = setOf(
    "Royal Gold", "Cyber Lime", "Rose Quartz", "Liquid Aurora", "Glass Ocean", "Glass Rose",
    "Obsidian Neon", "Neon Pulse", "Galaxy", "Diamond", "Sapphire"
)
