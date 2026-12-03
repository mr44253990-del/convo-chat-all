package com.ebchat.ui

import android.Manifest
import android.app.DownloadManager
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.OpenableColumns
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.ClickableText
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Forward
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import com.ebchat.ui.theme.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import com.ebchat.call.CallEngine
import com.ebchat.security.PrivacyPreferences
import com.ebchat.data.Message
import com.ebchat.data.MessageActions
import com.ebchat.data.UploadState
import com.ebchat.data.User
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ChatScreen(
    viewModel: ChatViewModel,
    recipient: User,
    onBack: () -> Unit,
    onProfile: () -> Unit = {},
    onCall: () -> Unit = {},
    onVideoCall: () -> Unit = {},
    onOpenUserProfile: (User) -> Unit = {}
) {
    val context = LocalContext.current
    val currentUserId = FirebaseAuthSafe.currentUserUid() ?: ""
    val messages by viewModel.chatMessagesState.collectAsState()
    val deliveryStates by viewModel.messageDeliveryStates.collectAsState()
    val isTyping by viewModel.isRecipientTyping.collectAsState()
    val isVoiceRecording by viewModel.isRecipientVoiceRecording.collectAsState()
    val recipientUploadState by viewModel.recipientUploadState.collectAsState()
    val chatTheme by viewModel.chatTheme.collectAsState()
    val currentUser by viewModel.currentUserState.collectAsState()
    val flagshipConfig by viewModel.flagshipConfig.collectAsState()
    val pendingRequestRecipients by viewModel.pendingMessageRequestRecipients.collectAsState()
    val typingSounds by viewModel.typingSoundsEnabled.collectAsState()
    val chatLifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    DisposableEffect(chatLifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) viewModel.stopTypingLoop()
        }
        chatLifecycleOwner.lifecycle.addObserver(observer)
        onDispose { chatLifecycleOwner.lifecycle.removeObserver(observer); viewModel.stopTypingLoop() }
    }
    val notificationSounds by viewModel.notificationSoundsEnabled.collectAsState()
    val privacySettings by PrivacyPreferences.settings.collectAsState()
    val callState by CallEngine.state.collectAsState()
    var showThemePicker by remember { mutableStateOf(false) }
    var showChatSettings by remember { mutableStateOf(false) }
    var showMessageSearch by remember { mutableStateOf(false) }
    var messageSearchQuery by remember { mutableStateOf("") }
    var showCatchUpDialog by remember { mutableStateOf(false) }
    var catchUpLoading by remember { mutableStateOf(false) }
    var catchUpText by remember { mutableStateOf("") }
    val chatLockUnlocked by ChatLockSession.unlocked.collectAsState()
    val convPrefsVersion by ConversationPrefs.version.collectAsState()
    val chatLocked = remember(convPrefsVersion, recipient.uid) { ConversationPrefs.isLocked(context, recipient.uid) }
    val needsChatUnlock = chatLocked && recipient.uid !in chatLockUnlocked
    var lockAuthMessage by remember(recipient.uid) { mutableStateOf("") }
    
    val users by viewModel.usersState.collectAsState()
    val updatedRecipient = users.find { it.uid == recipient.uid } ?: recipient
    // Phase B (§3): admin chats never show the "request pending" block and are
    // never composer/call-locked — the admin (claim) or the admin-marked
    // profile (role == "admin") skips the request flow entirely.
    val requestPending = recipient.uid in pendingRequestRecipients && !viewModel.isAdminBypass(updatedRecipient)

    val chatDraftPrefs = remember(context) { context.getSharedPreferences("chat_drafts", Context.MODE_PRIVATE) }
    var showExpandedComposer by remember { mutableStateOf(false) }
    var messageText by remember(recipient.uid) {
        mutableStateOf(chatDraftPrefs.getString("draft_${recipient.uid}", "") ?: "")
    }
    // v7.3 warm glass skin: the composer rim glows warm pink while focused.
    var composerFocused by remember { mutableStateOf(false) }
    val composerFocusBorder by animateColorAsState(
        warmComposerBorder(composerFocused), tween(250), label = "composer_focus"
    )
    if (showExpandedComposer) ExpandedComposerDialog(messageText, "Message to ${recipient.name.substringBefore(' ')}", onText = { messageText = it }, onDismiss = { showExpandedComposer = false })
    var showAttachmentMenu by remember { mutableStateOf(false) }
    var showAiWrite by remember { mutableStateOf(false) }
    var showScheduleDialog by remember { mutableStateOf(false) }
    var showWritingTools by remember { mutableStateOf(false) }
    var aiRewriteLoading by remember { mutableStateOf(false) }
    var fileUploading by remember { mutableStateOf(false) }
    var fileProgress by remember { mutableIntStateOf(0) }
    var fileEta by remember { mutableLongStateOf(0L) }
    val conversationAccepted = currentUser?.friends?.contains(recipient.uid) == true || messages.isNotEmpty() || viewModel.isAdminBypass(updatedRecipient)
    val listState = rememberLazyListState()

    // Message edit, reply, and block helper states
    var replyingToMessage by remember { mutableStateOf<Message?>(null) }
    var editingMessage by remember { mutableStateOf<Message?>(null) }
    var forwardingMessage by remember { mutableStateOf<Message?>(null) }
    var forwardingSelection by remember { mutableStateOf<List<Message>?>(null) }
    var selectedMessageIds by remember(recipient.uid) { mutableStateOf<Set<String>>(emptySet()) }
    var showBulkDeleteConfirmation by remember { mutableStateOf(false) }
    var translationMessage by remember { mutableStateOf<Message?>(null) }
    var translationText by remember { mutableStateOf("") }
    var translationLoading by remember { mutableStateOf(false) }

    // v7 smart features (docs/SMART-FEATURES-V7.md): dialogs, view-once, image editor.
    var showGifPicker by remember { mutableStateOf(false) }
    var editDialogMessage by remember { mutableStateOf<Message?>(null) }
    var deleteDialogMessage by remember { mutableStateOf<Message?>(null) }
    var translateDialogMessage by remember { mutableStateOf<Message?>(null) }
    var viewOnceArmed by remember { mutableStateOf(false) }
    var viewOnceViewing by remember { mutableStateOf<Pair<String, String>?>(null) }
    var pendingEditImage by remember { mutableStateOf<Bitmap?>(null) }
    var pendingEditImageUri by remember { mutableStateOf<Uri?>(null) }
    // v7 resumable uploads (docs/UPLOADS-V7.md): active jobs of this chat only.
    val resumableProgress by viewModel.resumableUploads.collectAsState()
    val resumableJobs = remember(resumableProgress, recipient.uid) {
        resumableProgress.values.filter {
            viewModel.resumableJobRecipient(it.jobId) == recipient.uid &&
                it.state != UploadState.DONE && it.state != UploadState.CANCELLED
        }
    }

    val visibleMessages = remember(messages, messageSearchQuery) {
        val query = messageSearchQuery.trim().lowercase()
        if (query.isBlank()) messages else messages.filter { message ->
            listOf(
                message.text,
                message.senderName,
                message.fileName.orEmpty(),
                message.replyToText.orEmpty()
            ).any { it.lowercase().contains(query) }
        }
    }
    LaunchedEffect(visibleMessages) {
        val currentIds = visibleMessages.mapTo(mutableSetOf()) { it.messageId }
        selectedMessageIds = selectedMessageIds.intersect(currentIds)
    }

    LaunchedEffect(recipient.uid, messageText, editingMessage) {
        if (editingMessage == null) {
            chatDraftPrefs.edit().putString("draft_${recipient.uid}", messageText).apply()
        }
    }

    // Voice recording states
    var isRecording by remember { mutableStateOf(false) }
    var mediaRecorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var voiceFile by remember { mutableStateOf<File?>(null) }
    var recordStartTime by remember { mutableStateOf(0L) }
    var voiceCancelArmed by remember { mutableStateOf(false) }
    val uiScope = rememberCoroutineScope()
    LaunchedEffect(Unit) { ChatPreferences.load(context) }
    val personalQuickReaction by ChatPreferences.quickReaction.collectAsState()
    val sharedQuickReaction by viewModel.chatQuickReaction.collectAsState()
    val chatReactions by viewModel.chatReactions.collectAsState()
    val allOutgoingUploads by viewModel.outgoingUploads.collectAsState()
    val uploadsChatId = remember(currentUserId, recipient.uid) { listOf(currentUserId, recipient.uid).sorted().joinToString("_") }
    val chatUploads = remember(allOutgoingUploads, uploadsChatId) { allOutgoingUploads.filter { it.chatId == uploadsChatId } }
    LaunchedEffect(chatUploads.size) { if (chatUploads.isNotEmpty()) runCatching { listState.animateScrollToItem(0) } }
    // The conversation emoji (set by either person) wins over the personal default.
    val quickReaction = sharedQuickReaction ?: personalQuickReaction
    val chatTextScale by ChatPreferences.textScale.collectAsState()
    val chatAppearance by ChatPreferences.appearance.collectAsState()
    // New messages animate in once; history and scroll-back stay still.
    val chatOpenedAt = remember { System.currentTimeMillis() }
    val enteredMessageIds = remember { HashSet<String>() }
    val mentionUsers by viewModel.usersState.collectAsState()
    val chatBackgroundImages by viewModel.chatBackgroundImages.collectAsState()
    val openMention: (String) -> Unit = { handle ->
        val target = Mentions.findUser(handle, mentionUsers + listOfNotNull(currentUser))
        if (target != null) onOpenUserProfile(target)
        else Toast.makeText(context, "@$handle was not found", Toast.LENGTH_SHORT).show()
    }

    // Audio permission is shared by voice notes, calls, and on-device dictation.
    var audioPermissionGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        )
    }

    // On-device voice dictation state; recognized text remains editable before sending.
    var isDictating by remember { mutableStateOf(false) }
    var speechRecognizer by remember { mutableStateOf<SpeechRecognizer?>(null) }
    DisposableEffect(Unit) {
        onDispose {
            speechRecognizer?.cancel()
            speechRecognizer?.destroy()
            speechRecognizer = null
        }
    }

    val stopDictation = {
        speechRecognizer?.stopListening()
        speechRecognizer?.cancel()
        isDictating = false
    }

    val startDictation = {
        if (!audioPermissionGranted) {
            Toast.makeText(context, "Use the voice-note button once to grant microphone access, then try dictation again", Toast.LENGTH_LONG).show()
        } else if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            Toast.makeText(context, "Voice dictation is not available on this device", Toast.LENGTH_LONG).show()
        } else {
            try {
                speechRecognizer?.destroy()
                val recognizer = SpeechRecognizer.createSpeechRecognizer(context)
                recognizer.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) { isDictating = true }
                    override fun onBeginningOfSpeech() { isDictating = true }
                    override fun onRmsChanged(rmsdB: Float) = Unit
                    override fun onBufferReceived(buffer: ByteArray?) = Unit
                    override fun onEndOfSpeech() { isDictating = false }
                    override fun onError(error: Int) {
                        isDictating = false
                        if (error != SpeechRecognizer.ERROR_CLIENT && error != SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                            Toast.makeText(context, "Dictation stopped", Toast.LENGTH_SHORT).show()
                        }
                    }
                    override fun onResults(results: Bundle?) {
                        val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                        if (spoken.isNotBlank()) {
                            messageText = listOf(messageText.trim(), spoken.trim()).filter { it.isNotBlank() }.joinToString(" ")
                        }
                        isDictating = false
                    }
                    override fun onPartialResults(partialResults: Bundle?) = Unit
                    override fun onEvent(eventType: Int, params: Bundle?) = Unit
                })
                speechRecognizer = recognizer
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                    putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak your message")
                }
                recognizer.startListening(intent)
                isDictating = true
            } catch (error: Exception) {
                isDictating = false
                Toast.makeText(context, "Dictation unavailable: ${error.message ?: "unknown error"}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // Request Audio & Storage Permissions Launcher
    var pendingCall by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        audioPermissionGranted = isGranted
        if (isGranted && pendingCall) {
            pendingCall = false
            onCall()
        } else if (!isGranted) {
            pendingCall = false
            Toast.makeText(context, "Microphone access is needed for voice messages and calls.", Toast.LENGTH_SHORT).show()
        }
    }

    val videoPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { permissions ->
        if (permissions[Manifest.permission.RECORD_AUDIO] == true && permissions[Manifest.permission.CAMERA] == true) onVideoCall()
        else Toast.makeText(context, "Camera and microphone permissions are required for video calls.", Toast.LENGTH_LONG).show()
    }

    LaunchedEffect(callState.error) {
        callState.error?.let {
            Toast.makeText(context, it, Toast.LENGTH_LONG).show()
            CallEngine.clearError()
        }
    }

    // Initialize/start listening. Attach/detach is reference counted in the ViewModel so an old
    // chat screen that is disposed after a new one was composed can no longer kill the live
    // listener (the cause of "new messages sometimes don't appear while I'm in the chat").
    val chatScreenLifecycle = androidx.compose.ui.platform.LocalLifecycleOwner.current
    var chatResumed by remember { mutableStateOf(true) }
    DisposableEffect(recipient.uid, chatScreenLifecycle) {
        viewModel.attachChatScreen(recipient.uid)
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                androidx.lifecycle.Lifecycle.Event.ON_RESUME -> { chatResumed = true; viewModel.ensureChatListening(recipient.uid) }
                androidx.lifecycle.Lifecycle.Event.ON_STOP -> chatResumed = false
                else -> Unit
            }
        }
        chatScreenLifecycle.lifecycle.addObserver(observer)
        onDispose {
            chatScreenLifecycle.lifecycle.removeObserver(observer)
            viewModel.setTypingState(false)
            viewModel.setVoiceRecordingState(false)
            viewModel.detachChatScreen(recipient.uid)
            mediaRecorder?.release()
        }
    }

    LaunchedEffect(recipient.uid, privacySettings.showTypingStatus) {
        viewModel.refreshTypingStatus(recipient.uid)
    }

    // Typing indicator: shown for as long as there is unsent text in the composer — even if the
    // user stops typing and just sits there — until the message is sent or the text is cleared.
    // The RTDB lease is refreshed every 8 s; leaving the screen/app clears it (onDisconnect too).
    val composerHasText = messageText.isNotBlank() && editingMessage == null
    LaunchedEffect(recipient.uid, composerHasText, chatResumed) {
        if (!composerHasText || !chatResumed) {
            viewModel.setTypingState(false)
        } else {
            try {
                while (true) {
                    viewModel.setTypingState(true)
                    delay(8_000L)
                }
            } finally {
                viewModel.setTypingState(false)
            }
        }
    }

    com.ebchat.service.TrackOpenChat(peerUid = recipient.uid)

    // Keep the newest message visible: keyed on the newest id (not the list size, which can stay
    // the same when one message arrives while another expires/merges).
    val newestMessageId = messages.maxByOrNull { it.timestamp }?.messageId
    LaunchedEffect(newestMessageId) {
        if (messages.isNotEmpty()) {
            val newest = messages.maxByOrNull { it.timestamp }
            val nearBottom = listState.firstVisibleItemIndex <= 3
            if (nearBottom || newest?.senderId == currentUserId) listState.animateScrollToItem(0)
        }
    }

    // Play a full-screen reaction effect when the partner sends a fresh quick reaction / emoji.
    var lastFxMessageId by remember { mutableStateOf("") }
    LaunchedEffect(messages.size) {
        val newest = messages.maxByOrNull { it.timestamp } ?: return@LaunchedEffect
        if (newest.messageId != lastFxMessageId) {
            val firstLoad = lastFxMessageId.isEmpty()
            lastFxMessageId = newest.messageId
            if (!firstLoad && newest.senderId != currentUserId && chatAppearance.animateReactions &&
                System.currentTimeMillis() - newest.timestamp < 15_000L && newest.imageUrl.isNullOrBlank() &&
                isEmojiOnlyMessage(newest.text) && newest.text.length <= 12) {
                ReactionFx.fire(newest.text.trim())
            }
        }
    }

    // Photo Gallery picker for attachment uploading to Supabase
    // Photos appear in the chat immediately as an uploading bubble (progress + time left).
    val uploadChatPhoto: (ByteArray, String?) -> Unit = { bytes, previewUri ->
        val reply = replyingToMessage
        replyingToMessage = null
        viewModel.sendTrackedUpload(
            kind = "photo",
            label = "Photo",
            bucket = "chat_images",
            fileName = "chat_img_${System.currentTimeMillis()}_${(1000..9999).random()}.jpg",
            bytes = bytes,
            contentType = "image/jpeg",
            preview = previewUri
        ) { publicUrl ->
            viewModel.sendMessage(
                recipientUser = recipient,
                text = "",
                imageUrl = publicUrl,
                viewOnce = viewOnceArmed,
                replyToId = reply?.messageId,
                replyToText = reply?.text,
                replyToSenderName = reply?.senderName
            )
            viewOnceArmed = false
        }
    }
    var cameraUri by remember { mutableStateOf<Uri?>(null) }
    // Album send: pick up to 10 photos, preview, caption, then upload in order.
    var pendingImages by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var highlightedMessageId by remember { mutableStateOf<String?>(null) }
    val pinnedMessageVersion by PinnedMessages.version.collectAsState()
    val pinnedMessage = remember(pinnedMessageVersion, recipient.uid) { PinnedMessages.get(context, recipient.uid) }
    LaunchedEffect(highlightedMessageId) { if (highlightedMessageId != null) { kotlinx.coroutines.delay(1600); highlightedMessageId = null } }
    var albumProgress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    val multiPhotoLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        if (uris.isNotEmpty()) {
            // No MB / batch limit: send every selected photo.
            pendingImages = uris
        }
    }
    val sendAlbum: (List<Uri>, String, Boolean) -> Unit = { images, caption, hd ->
        pendingImages = emptyList()
        val reply = replyingToMessage
        replyingToMessage = null
        uiScope.launch {
            var sent = 0
            images.forEachIndexed { index, uri ->
                albumProgress = (index + 1) to images.size
                // Animated pictures (GIF / animated WebP) are sent untouched so they keep moving;
                // everything else is resized and compressed as before.
                val pickedMime = context.contentResolver.getType(uri).orEmpty()
                val animated = pickedMime == "image/gif" || pickedMime == "image/webp"
                val bytes = if (animated) withContext(Dispatchers.IO) {
                    runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()?.takeIf { it.size <= 20 * 1024 * 1024 }
                } ?: compressChatImage(context, uri, hd) else compressChatImage(context, uri, hd)
                if (bytes == null) return@forEachIndexed
                val url = viewModel.awaitTrackedUpload(
                    kind = "photo",
                    label = (if (animated) "GIF " else "Photo ") + "${index + 1} of ${images.size}",
                    bucket = "chat_images",
                    fileName = "chat_img_${System.currentTimeMillis()}_${index}_${(1000..9999).random()}." + (if (pickedMime == "image/gif") "gif" else if (pickedMime == "image/webp") "webp" else "jpg"),
                    bytes = bytes,
                    contentType = if (animated) pickedMime else "image/jpeg",
                    preview = uri.toString()
                ) { lateUrl -> viewModel.sendMessage(recipientUser = recipient, text = "", imageUrl = lateUrl) }
                if (url != null) {
                    com.ebchat.data.LocalImageStore.save(context, url, bytes)
                    viewModel.sendMessage(
                        recipientUser = recipient,
                        text = "",
                        imageUrl = url,
                        viewOnce = if (index == 0) viewOnceArmed else false,
                        replyToId = if (index == 0) reply?.messageId else null,
                        replyToText = if (index == 0) reply?.text else null,
                        replyToSenderName = if (index == 0) reply?.senderName else null
                    )
                    sent++
                }
            }
            if (caption.isNotBlank() && sent > 0) viewModel.sendMessage(recipientUser = recipient, text = caption)
            viewOnceArmed = false
            albumProgress = null
            Toast.makeText(context, if (sent == images.size) "${if (sent == 1) "Photo" else "$sent photos"} sent" else "Sent $sent of ${images.size} photos", Toast.LENGTH_SHORT).show()
        }
    }
    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val uri = cameraUri
        if (ok && uri != null) {
            runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()?.let { uploadChatPhoto(it, uri.toString()) }
        }
    }
    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            // v7: single photos open the pre-send image editor (crop / rotate /
            // draw / text / blur). Cancel closes the editor without sending;
            // Send uploads the edited copy. Album bulk picks skip the editor.
            val bitmap = loadBitmapForEditing(context, uri)
            if (bitmap != null) {
                pendingEditImage = bitmap
                pendingEditImageUri = uri
            } else {
                try {
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    if (bytes != null) uploadChatPhoto(bytes, uri.toString())
                } catch (e: Exception) {
                    Toast.makeText(context, "Error loading file: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    val filePickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        if (!conversationAccepted) return@rememberLauncherForActivityResult
        runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        var fileName = "attachment_${System.currentTimeMillis()}"
        var fileSize = -1L
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                fileName = cursor.getString(0) ?: fileName
                if (!cursor.isNull(1)) fileSize = cursor.getLong(1)
            }
        }
        val mime = context.contentResolver.getType(uri)?.takeIf { it.isNotBlank() && it != "application/octet-stream" }
            ?: android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(fileName.substringAfterLast('.', "").lowercase())
            ?: "application/octet-stream"
        // v7: chunked resumable upload — no client size limit, pause/resume/
        // retry in the bubble (docs/UPLOADS-V7.md). Falls back to the
        // single-shot path with its own bubble when the Storage Worker is
        // not configured.
        viewModel.sendResumableFile(uri, fileName, mime, fileSize, recipient)
    }

    val sendScannedDocument: (Uri, String, String) -> Unit = { uri, fileName, mime ->
        if (!conversationAccepted) {
            Toast.makeText(context, "Accept the conversation before sending a document", Toast.LENGTH_SHORT).show()
        } else {
            val fileSize = runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else -1L } ?: -1L
            }.getOrDefault(-1L)
            // v7: same resumable path as the file picker (docs/UPLOADS-V7.md).
            viewModel.sendResumableFile(uri, fileName, mime, fileSize, recipient)
        }
    }
    val documentScanner = remember {
        GmsDocumentScanning.getClient(
            GmsDocumentScannerOptions.Builder()
                .setGalleryImportAllowed(true)
                .setPageLimit(20)
                .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_PDF, GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
                .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
                .build()
        )
    }
    val documentScannerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            val scan = GmsDocumentScanningResult.fromActivityResultIntent(result.data)
            val pdfUri = scan?.pdf?.uri
            val pageUri = scan?.pages?.firstOrNull()?.imageUri
            val uri = pdfUri ?: pageUri
            if (uri != null) {
                val isPdf = pdfUri != null
                val name = "scan_${System.currentTimeMillis()}" + if (isPdf) ".pdf" else ".jpg"
                sendScannedDocument(uri, name, if (isPdf) "application/pdf" else "image/jpeg")
            } else Toast.makeText(context, "No scanned pages were returned", Toast.LENGTH_SHORT).show()
        }
    }
    val launchDocumentScanner = {
        if (!conversationAccepted) Toast.makeText(context, "Accept the conversation before sending a document", Toast.LENGTH_SHORT).show()
        else {
            val activity = ChatLockAuth.findActivity(context)
            if (activity == null) Toast.makeText(context, "Document scanner could not open here", Toast.LENGTH_SHORT).show()
            else documentScanner.getStartScanIntent(activity)
                .addOnSuccessListener { sender -> documentScannerLauncher.launch(IntentSenderRequest.Builder(sender).build()) }
                .addOnFailureListener { error -> Toast.makeText(context, "Scanner unavailable: ${error.localizedMessage}", Toast.LENGTH_LONG).show() }
        }
    }

    // ---- Location sharing (current + live) ----
    val locationScope = rememberCoroutineScope()
    var showLocationSheet by remember { mutableStateOf(false) }
    var locationLoading by remember { mutableStateOf(false) }
    var showLocationOffDialog by remember { mutableStateOf(false) }
    var pendingLiveMinutes by remember { mutableStateOf<Pair<Int, String>?>(null) }
    var pendingCurrent by remember { mutableStateOf(false) }
    val shareLocationNow: (Int?, String) -> Unit = { minutes, label ->
        if (!com.ebchat.location.LocationShare.isLocationEnabled(context)) {
            showLocationOffDialog = true
        } else {
            locationLoading = true
            locationScope.launch {
                val fix = com.ebchat.location.LocationShare.currentLocation(context)
                locationLoading = false
                if (fix == null) {
                    Toast.makeText(context, "Couldn't get your location. Move near a window or turn on high accuracy.", Toast.LENGTH_LONG).show()
                } else if (minutes == null) {
                    viewModel.sendMessage(recipient, com.ebchat.location.LocationShare.currentMessage(fix))
                    showLocationSheet = false
                } else {
                    val me = currentUserId.orEmpty()
                    val shareId = java.util.UUID.randomUUID().toString().replace("-", "").take(20)
                    val until = System.currentTimeMillis() + minutes * 60_000L
                    val chatId = listOf(me, recipient.uid).sorted().joinToString("_")
                    com.ebchat.location.LiveLocationService.start(context, shareId, me, recipient.uid, recipient.name, chatId, until, fix)
                    viewModel.sendMessage(recipient, com.ebchat.location.LocationShare.liveMessage(fix, shareId, until, label))
                    showLocationSheet = false
                    Toast.makeText(context, "Live location shared for $label", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
    val locationPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val granted = result[Manifest.permission.ACCESS_FINE_LOCATION] == true || result[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (!granted) {
            Toast.makeText(context, "Location permission is needed to share your location", Toast.LENGTH_LONG).show()
        } else {
            pendingLiveMinutes?.let { (m, l) -> shareLocationNow(m, l) }
            if (pendingCurrent) shareLocationNow(null, "")
        }
        pendingLiveMinutes = null; pendingCurrent = false
    }
    val requestLocationThen: (Int?, String) -> Unit = { minutes, label ->
        if (com.ebchat.location.LocationShare.hasPermission(context)) shareLocationNow(minutes, label)
        else {
            if (minutes == null) pendingCurrent = true else pendingLiveMinutes = minutes to label
            val perms = buildList {
                add(Manifest.permission.ACCESS_FINE_LOCATION); add(Manifest.permission.ACCESS_COARSE_LOCATION)
                if (minutes != null && android.os.Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
            }
            locationPermissionLauncher.launch(perms.toTypedArray())
        }
    }
    var showContactPicker by remember { mutableStateOf(false) }
    var contactSearchQuery by remember { mutableStateOf("") }

    // Voice recording helpers
    val startRecording = {
        if (!isRecording && !isDictating) {
            if (!audioPermissionGranted) {
                permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            } else {
                try {
                    val tempFile = File.createTempFile("voice_temp", ".m4a", context.cacheDir)
                    voiceFile = tempFile
                    val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        MediaRecorder(context)
                    } else {
                        @Suppress("DEPRECATION")
                        MediaRecorder()
                    }
                    recorder.apply {
                        setAudioSource(MediaRecorder.AudioSource.MIC)
                        setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                        setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                        setOutputFile(tempFile.absolutePath)
                        prepare()
                        start()
                    }
                    mediaRecorder = recorder
                    isRecording = true
                    viewModel.setVoiceRecordingState(true)
                    recordStartTime = System.currentTimeMillis()
                } catch (e: Exception) {
                    runCatching { mediaRecorder?.release() }
                    mediaRecorder = null
                    isRecording = false
                    viewModel.setVoiceRecordingState(false)
                    voiceFile?.delete()
                    voiceFile = null
                    Log.e("VOICE_REC", "Failed to start media recorder", e)
                    Toast.makeText(context, "Could not start voice recording", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    val stopAndSendVoice = {
        if (isRecording) {
        val recorder = mediaRecorder
        val file = voiceFile
        mediaRecorder = null
        isRecording = false
        viewModel.setVoiceRecordingState(false)
        try {
            recorder?.stop()
            recorder?.release()
            val durationSec = ((System.currentTimeMillis() - recordStartTime) / 1000).toInt().coerceAtLeast(1)
            val bytes = file?.takeIf { it.exists() && it.length() > 0L }?.readBytes()
            voiceFile = null
            file?.delete()
            if (bytes != null) {
                val fileName = "voice_${System.currentTimeMillis()}.m4a"
                val reply = replyingToMessage
                replyingToMessage = null
                viewModel.sendTrackedUpload(
                    kind = "voice",
                    label = "Voice message",
                    bucket = "voice_notes",
                    fileName = fileName,
                    bytes = bytes,
                    contentType = "audio/m4a",
                    durationSec = durationSec
                ) { publicUrl ->
                    viewModel.sendMessage(
                        recipientUser = recipient,
                        text = "",
                        voiceUrl = publicUrl,
                        voiceDurationSec = durationSec,
                        replyToId = reply?.messageId,
                        replyToText = reply?.text,
                        replyToSenderName = reply?.senderName
                    )
                }
            }
        } catch (e: Exception) {
            runCatching { recorder?.release() }
            file?.delete()
            voiceFile = null
            Log.e("VOICE_REC", "Failed to stop recording safely", e)
            Toast.makeText(context, "Voice recording was cancelled", Toast.LENGTH_SHORT).show()
        }
        }
    }

    val cancelRecording = {
        val recorder = mediaRecorder
        val file = voiceFile
        mediaRecorder = null
        voiceFile = null
        isRecording = false
        viewModel.setVoiceRecordingState(false)
        runCatching { recorder?.stop() }
        runCatching { recorder?.release() }
        file?.delete()
    }

    // Keep gesture callbacks fresh without restarting pointer input when recording state changes.
    // Restarting the detector during onLongPress can cancel the active gesture and leave the
    // recorder in an inconsistent state.
    val latestConversationAccepted = rememberUpdatedState(conversationAccepted)
    val latestRequestPending = rememberUpdatedState(requestPending)
    val latestFileUploading = rememberUpdatedState(fileUploading)
    val latestIsDictating = rememberUpdatedState(isDictating)
    val latestIsRecording = rememberUpdatedState(isRecording)
    val latestStartRecording = rememberUpdatedState(startRecording)
    val latestStopAndSendVoice = rememberUpdatedState(stopAndSendVoice)
    val latestCancelRecording = rememberUpdatedState(cancelRecording)

    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    // Theme: built-in spec, admin photo background ("image:<url>"), or the adaptive default.
    val chatImageBackground = remember(chatTheme) { chatTheme.chatImageUrlOrNull() }
    val chatThemeSpec = remember(chatTheme) { ChatThemeCatalog.find(chatTheme)?.takeIf { !it.adaptive } }
    val barColors = chatBarColors(chatThemeSpec, chatImageBackground != null)
    val chatGradientBg = chatThemeSpec?.brush ?: warmBackgroundBrush(context)
    // v7.3 warm glass skin: with no theme chosen, the chat accent is warm pink.
    // A picked theme's accent — or the app primary over a photo background — still wins.
    val composerAccent = chatThemeSpec?.accent ?: if (chatImageBackground != null) MaterialTheme.colorScheme.primary else WarmGlassTokens.Pink
    val bubbleAccent: Color? = chatThemeSpec?.accent ?: if (chatImageBackground != null) MaterialTheme.colorScheme.primary else WarmGlassTokens.Pink

    if (showThemePicker) {
        val premiumActive = currentUser?.isPremium == true && (currentUser?.premiumPlan == "lifetime" || (currentUser?.premiumUntil ?: 0L) > System.currentTimeMillis())
        ModalBottomSheet(
            onDismissRequest = { showThemePicker = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ) {
            var pickerTab by remember { mutableIntStateOf(0) }
            Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp)) {
                Text(if (pickerTab == 0) "Chat theme" else "Bubbles & spacing", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold)
                Text(
                    if (pickerTab == 0) "Both of you will see the theme you choose for this conversation." else "Only you see these bubble settings. They apply to every chat.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                TabRow(selectedTabIndex = pickerTab, containerColor = Color.Transparent, modifier = Modifier.clip(RoundedCornerShape(14.dp))) {
                    Tab(selected = pickerTab == 0, onClick = { pickerTab = 0 }, text = { Text(tr("Themes")) }, icon = { Icon(Icons.Default.Palette, null) })
                    Tab(selected = pickerTab == 1, onClick = { pickerTab = 1 }, text = { Text(tr("Bubbles")) }, icon = { Icon(Icons.Default.ChatBubble, null) })
                }
                Spacer(Modifier.height(12.dp))
                if (pickerTab == 1) {
                    ChatAppearanceEditor(
                        spec = chatThemeSpec,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 560.dp).verticalScroll(rememberScrollState()).padding(bottom = 24.dp)
                    )
                } else
                ChatThemeGallery(
                    selected = chatTheme,
                    premiumActive = premiumActive,
                    images = chatBackgroundImages,
                    onSelect = { theme ->
                        viewModel.updateChatTheme(theme)
                        showThemePicker = false
                    },
                    onLocked = { Toast.makeText(context, "This theme is part of Convo Premium", Toast.LENGTH_SHORT).show() },
                    modifier = Modifier.fillMaxWidth().heightIn(max = 560.dp)
                )
            }
        }
    }

    if (translationMessage != null) {
        AlertDialog(
            onDismissRequest = { if (!translationLoading) translationMessage = null },
            title = { Text(tr("AI translation"), fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(translationMessage?.text.orEmpty(), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 5, overflow = TextOverflow.Ellipsis)
                    if (translationLoading) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                            Text(tr("Translating to Bengali…"))
                        }
                    } else Text(translationText.ifBlank { "No translation returned." })
                }
            },
            confirmButton = { TextButton(enabled = !translationLoading, onClick = { translationMessage = null }) { Text(tr("Close")) } }
        )
    }

    var settingsImageUrl by remember { mutableStateOf<String?>(null) }
    var showReportDialog by remember { mutableStateOf(false) }
    if (showChatSettings) {
        val isBlocked = currentUser?.blockedUsers?.contains(recipient.uid) == true
        ConversationSettingsPage(
            recipient = updatedRecipient,
            messages = messages,
            myUid = currentUserId,
            chatTheme = chatTheme,
            headerBrush = chatGradientBg,
            isBlocked = isBlocked,
            typingSounds = typingSounds,
            onTypingSounds = { viewModel.updateSoundPreferences(notificationSounds, it) },
            onClose = { showChatSettings = false },
            onProfile = { showChatSettings = false; onProfile() },
            onAudioCall = {
                showChatSettings = false
                if (audioPermissionGranted) onCall() else { pendingCall = true; permissionLauncher.launch(Manifest.permission.RECORD_AUDIO) }
            },
            onVideoCall = {
                showChatSettings = false
                val cameraGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                if (audioPermissionGranted && cameraGranted) onVideoCall()
                else videoPermissionLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA))
            },
            onSearch = { showChatSettings = false; showMessageSearch = true },
            onTheme = { showChatSettings = false; showThemePicker = true },
            onBlockToggle = {
                if (isBlocked) viewModel.unblockUser(recipient.uid) { Toast.makeText(context, "User unblocked", Toast.LENGTH_SHORT).show() }
                else viewModel.blockUser(recipient.uid) { Toast.makeText(context, "User blocked", Toast.LENGTH_SHORT).show(); onBack() }
                showChatSettings = false
            },
            onReport = { showReportDialog = true },
            onOpenImage = { settingsImageUrl = it },
            autoSaveGloballyEnabled = flagshipConfig.autoSaveReceivedFilesEnabled,
            onChatLockToggle = { enabled ->
                if (enabled && !ChatLockAuth.canLock(context)) {
                    Toast.makeText(context, "Set a screen lock or biometric in Android settings first", Toast.LENGTH_LONG).show()
                } else {
                    ConversationPrefs.setLocked(context, recipient.uid, enabled)
                    if (enabled) ChatLockSession.unlock(recipient.uid)
                }
            }
        )
    }
    if (needsChatUnlock) {
        androidx.compose.ui.window.Dialog(onDismissRequest = {}, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnBackPress = false, dismissOnClickOutside = false)) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                Column(Modifier.fillMaxSize().padding(28.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(82.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Lock, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(36.dp))
                    }
                    Spacer(Modifier.height(18.dp))
                    Text("${recipient.name} chat is locked", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text(lockAuthMessage.ifBlank { "Verify with your phone's screen lock to view this conversation." }, modifier = Modifier.padding(top = 8.dp, bottom = 20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                    Button(onClick = {
                        lockAuthMessage = ""
                        ChatLockAuth.prompt(context, "Unlock Convo chat", { ChatLockSession.unlock(recipient.uid) }) { lockAuthMessage = it }
                    }) { Icon(Icons.Default.Fingerprint, null); Spacer(Modifier.width(8.dp)); Text("Unlock chat") }
                    TextButton(onClick = onBack) { Text("Back to chats") }
                }
            }
        }
    }
    settingsImageUrl?.let { url -> FullScreenChatImage(url, onDismiss = { settingsImageUrl = null }) }
    if (showCatchUpDialog) {
        AlertDialog(
            onDismissRequest = { showCatchUpDialog = false },
            icon = { Icon(Icons.Default.AutoAwesome, null) },
            title = { Text("Catch me up") },
            text = {
                Box(Modifier.fillMaxWidth().heightIn(min = 60.dp, max = 380.dp), contentAlignment = Alignment.Center) {
                    if (catchUpLoading) CircularProgressIndicator() else Text(catchUpText.ifBlank { "No summary available." }, modifier = Modifier.verticalScroll(rememberScrollState()))
                }
            },
            confirmButton = { TextButton(onClick = { showCatchUpDialog = false }) { Text("Done") } }
        )
    }
    if (showReportDialog) {
        val categories = listOf("Spam", "Harassment", "Fake account", "Inappropriate content", "Other")
        var category by remember { mutableStateOf(categories.first()) }
        var details by remember { mutableStateOf("") }
        var sending by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { if (!sending) showReportDialog = false },
            icon = { Icon(Icons.Default.Flag, null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("Report ${updatedRecipient.name}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FlowRowCompat {
                        categories.forEach { c -> FilterChip(selected = category == c, onClick = { category = c }, label = { Text(c) }) }
                    }
                    OutlinedTextField(details, { details = it.take(500) }, label = { Text(tr("What happened? (optional)")) }, minLines = 3, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(enabled = !sending, onClick = {
                    sending = true
                    viewModel.submitUserReport(recipient.uid, category, details) { ok, msg ->
                        sending = false
                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                        if (ok) showReportDialog = false
                    }
                }) { Text(if (sending) "Sending…" else "Send report") }
            },
            dismissButton = { TextButton(onClick = { showReportDialog = false }) { Text(tr("Cancel")) } }
        )
    }

    // Chat screens size themselves to the keyboard instead of depending on window panning.
    KeyboardResizeMode()
    Box(Modifier.fillMaxSize()) {
    ChatBackdrop(chatThemeSpec, chatImageBackground, chatGradientBg, chatAppearance.backgroundDim)
    Scaffold(
        containerColor = Color.Transparent,
        contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0),
        topBar = {
            // Phase B (§6): Convo Glass continuity — the chat header is the shared
            // FrostedTopBar (name + online + calls + menu, nothing else), over the
            // chat backdrop. The back button lives at the start of the title row.
            FrostedTopBar(
                modifier = Modifier.windowInsetsPadding(WindowInsets.statusBars),
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onBack, modifier = Modifier.testTag("chat_back_button")) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = composerAccent)
                        }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.clip(RoundedCornerShape(18.dp)).clickable(onClick = onProfile).padding(horizontal = 4.dp, vertical = 2.dp)
                    ) {
                        Box(contentAlignment = Alignment.BottomEnd) {
                            if (updatedRecipient.profileImageUrl.isNotBlank()) {
                                AsyncImage(
                                    model = updatedRecipient.profileImageUrl,
                                    contentDescription = updatedRecipient.name,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .border(1.5.dp, composerAccent.copy(alpha = 0.55f), CircleShape)
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .background(composerAccent.copy(alpha = 0.16f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = updatedRecipient.name.take(1).uppercase(),
                                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
                                        color = composerAccent
                                    )
                                }
                            }
                            // Glowing indicator
                            Box(
                                modifier = Modifier
                                    .size(12.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.surface)
                                    .padding(2.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clip(CircleShape)
                                        .background(if (updatedRecipient.isOnline) Color(0xFF4CAF50) else Color(0xFF9E9E9E))
                                )
                            }
                        }

                        Spacer(modifier = Modifier.width(8.dp))

                        Column {
                            Text(
                                text = ConversationPrefs.version.collectAsState().value.let { ConversationPrefs.nickname(context, recipient.uid) }.ifBlank { updatedRecipient.name },
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = barColors?.content ?: MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (isTyping) "typing…" else if (updatedRecipient.isOnline) "Active now" else formatLastSeen(updatedRecipient.lastActive),
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = if (isTyping) FontWeight.Bold else FontWeight.Normal,
                                color = if (isTyping) composerAccent else if (updatedRecipient.isOnline) Color(0xFF4CDB6A) else (barColors?.content?.copy(alpha = .72f) ?: MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f))
                            )
                        }
                    }
                    }
                },
                actions = {
                    // Only the two call buttons and one menu live here now, so the person's
                    // name keeps most of the bar. Search and theme moved into the menu.
                    // Calls follow the same rule as messages: not before the other person has accepted.
                    val callBlocked = requestPending || !conversationAccepted
                    val explainBlocked = { Toast.makeText(context, "${updatedRecipient.name.ifBlank { "This person" }} has not accepted your message request yet. You can call after they accept.", Toast.LENGTH_LONG).show() }
                    ChatCallPill(
                        onVideo = {
                            if (callBlocked) { explainBlocked(); return@ChatCallPill }
                            val cameraGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                            if (audioPermissionGranted && cameraGranted) onVideoCall()
                            else videoPermissionLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA))
                        },
                        onAudio = {
                            if (callBlocked) { explainBlocked(); return@ChatCallPill }
                            if (audioPermissionGranted) onCall()
                            else { pendingCall = true; permissionLauncher.launch(Manifest.permission.RECORD_AUDIO) }
                        }
                    )
                    var showTopMenu by remember { mutableStateOf(false) }
                    Box {
                        IconButton(onClick = { showTopMenu = true }, modifier = Modifier.size(40.dp)) {
                            Icon(Icons.Default.MoreVert, contentDescription = "More")
                        }
                        OpaqueDropdownMenu(expanded = showTopMenu, onDismissRequest = { showTopMenu = false }) {
                            DropdownMenuItem(
                                text = { Text(tr("Search messages")) },
                                leadingIcon = { Icon(Icons.Default.Search, null) },
                                onClick = { showTopMenu = false; showMessageSearch = !showMessageSearch; if (!showMessageSearch) messageSearchQuery = "" }
                            )
                            DropdownMenuItem(
                                text = { Text(tr("Chat theme")) },
                                leadingIcon = { ChatThemeOrb(onClick = { showTopMenu = false; showThemePicker = true }, accent = MaterialTheme.colorScheme.primary) },
                                onClick = { showTopMenu = false; showThemePicker = true }
                            )
                            DropdownMenuItem(
                                text = { Text(tr("Chat settings")) },
                                leadingIcon = { Icon(Icons.Default.Tune, null) },
                                onClick = { showTopMenu = false; showChatSettings = true }
                            )
                        }
                    }
                }
            )
        },
        modifier = Modifier.fillMaxSize()
    ) { innerPadding ->
        Box(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            AnimatedVisibility(
                visible = showMessageSearch,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                    tonalElevation = 4.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = messageSearchQuery,
                            onValueChange = { messageSearchQuery = it },
                            singleLine = true,
                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            trailingIcon = {
                                if (messageSearchQuery.isNotBlank()) {
                                    IconButton(onClick = { messageSearchQuery = "" }) {
                                        Icon(Icons.Default.Clear, contentDescription = "Clear search")
                                    }
                                }
                            },
                            placeholder = { Text(tr("Search messages"), fontSize = 12.sp) },
                            modifier = Modifier.weight(1f).height(46.dp),
                            textStyle = LocalTextStyle.current.copy(fontSize = 13.sp),
                            shape = RoundedCornerShape(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (messageSearchQuery.isBlank()) "All" else visibleMessages.size.toString(),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            pinnedMessage?.let { pinned ->
                Surface(color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = .58f), modifier = Modifier.fillMaxWidth().clickable {
                    val index = visibleMessages.reversed().indexOfFirst { it.messageId == pinned.id }
                    if (index >= 0) uiScope.launch { listState.animateScrollToItem(index + chatUploads.size); highlightedMessageId = pinned.id }
                    else Toast.makeText(context, "Pinned message is not in the loaded history", Toast.LENGTH_SHORT).show()
                }) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.PushPin, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(9.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Pinned message · ${pinned.senderName.ifBlank { "Message" }}", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                            Text(pinned.text, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp)
                        }
                        IconButton(onClick = { PinnedMessages.unpin(context, recipient.uid) }, modifier = Modifier.size(32.dp)) { Icon(Icons.Default.Close, "Unpin", modifier = Modifier.size(17.dp)) }
                    }
                }
            }

            if (selectedMessageIds.isNotEmpty()) {
                val selectedMessages = visibleMessages.filter { it.messageId in selectedMessageIds }
                val canDeleteSelection = selectedMessages.isNotEmpty() && selectedMessages.all { it.senderId == currentUserId }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = .82f)).padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("${selectedMessages.size} selected", Modifier.padding(horizontal = 8.dp), fontWeight = FontWeight.Bold)
                    TextButton(onClick = {
                        val text = selectedMessages.filter { it.text.isNotBlank() }.joinToString("\n\n") { it.text }
                        if (text.isNotBlank()) {
                            (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Selected messages", text))
                            Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
                        }
                        selectedMessageIds = emptySet()
                    }) { Text("Copy") }
                    TextButton(onClick = {
                        selectedMessages.forEach { SavedMessages.saveIfMissing(context, it, recipient.uid, recipient.name) }
                        Toast.makeText(context, "Saved ${selectedMessages.size} messages on this device", Toast.LENGTH_SHORT).show()
                        selectedMessageIds = emptySet()
                    }) { Text("Save") }
                    TextButton(onClick = { forwardingSelection = selectedMessages }) { Text("Forward") }
                    TextButton(enabled = canDeleteSelection, onClick = { showBulkDeleteConfirmation = true }) { Text("Delete", color = if (canDeleteSelection) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface.copy(alpha = .38f)) }
                    IconButton(onClick = { selectedMessageIds = emptySet() }) { Icon(Icons.Default.Close, "Clear selection") }
                }
            }

            // Messages list area
            if (messages.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            Icons.Default.Forum,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.4f),
                            modifier = Modifier.size(64.dp)
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "No messages yet",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Say hello to start the conversation securely!",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp)
                        )
                    }
                }
            } else if (visibleMessages.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            Icons.Default.SearchOff,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.5f),
                            modifier = Modifier.size(48.dp)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(tr("No matching messages"), style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Try another keyword",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                Box(Modifier.fillMaxWidth().weight(1f)) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .fillMaxHeight()
                        .padding(horizontal = chatAppearance.sidePadding.dp),
                    contentPadding = PaddingValues(vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(chatAppearance.messageSpacing.dp, Alignment.Bottom),
                    reverseLayout = true
                ) {
                    val lastSeenOwnId = visibleMessages.lastOrNull { it.senderId == currentUserId && it.seenByRecipient }?.messageId
                    // Uploading photos / voice / files sit at the bottom (reverse layout → first items).
                    items(chatUploads.reversed(), key = { it.id }) { up ->
                        OutgoingUploadBubble(
                            upload = up,
                            accent = bubbleAccent ?: MaterialTheme.colorScheme.primary,
                            onRetry = { viewModel.retryOutgoingUpload(up.id) },
                            onCancel = { viewModel.dismissOutgoingUpload(up.id) }
                        )
                    }
                    // v7 resumable uploads of this chat, with pause / resume / retry.
                    items(resumableJobs, key = { it.jobId }) { progress ->
                        ResumableUploadBubble(
                            progress = progress,
                            fileName = progress.fileName,
                            accent = bubbleAccent ?: MaterialTheme.colorScheme.primary,
                            onPause = { viewModel.pauseResumableUpload(progress.jobId) },
                            onResume = { viewModel.resumeResumableUpload(progress.jobId) },
                            onRetry = { viewModel.retryResumableUpload(progress.jobId) },
                            onCancel = { viewModel.cancelResumableUpload(progress.jobId) }
                        )
                    }
                    items(visibleMessages.reversed(), key = { it.messageId }) { rawMsg ->
                        val msg = chatReactions[rawMsg.messageId]?.let { live -> rawMsg.copy(reactions = rawMsg.reactions + live) } ?: rawMsg
                        val entranceAnimate = remember(msg.messageId) { msg.timestamp > chatOpenedAt - 1500L && enteredMessageIds.add(msg.messageId) }
                        val flash by animateFloatAsState(if (highlightedMessageId == msg.messageId) .22f else 0f, tween(450), label = "jump_flash")
                        Box(Modifier.fillMaxWidth().animateItem(fadeInSpec = null, fadeOutSpec = null, placementSpec = spring(dampingRatio = .85f, stiffness = 320f)).messageEntrance(chatAppearance.messageAnimation, entranceAnimate, msg.senderId == currentUserId).background(MaterialTheme.colorScheme.primary.copy(alpha = flash), RoundedCornerShape(16.dp))) {
                        val isSentByMe = msg.senderId == currentUserId
                        // Reverse layout: "first in run" = the older message above came from someone else.
                        val position = visibleMessages.indexOfFirst { it.messageId == msg.messageId }
                        val older = visibleMessages.getOrNull(position - 1)
                        val newer = visibleMessages.getOrNull(position + 1)
                        val sameSenderAbove = older != null && older.senderId == msg.senderId && (msg.timestamp - older.timestamp) < 120_000L
                        val sameSenderBelow = newer != null && newer.senderId == msg.senderId && (newer.timestamp - msg.timestamp) < 120_000L
                        MessageBubbleItem(
                            message = msg,
                            isSentByMe = isSentByMe,
                            isFirstInGroup = !sameSenderAbove,
                            isLastInGroup = !sameSenderBelow,
                            // v7.2: the "seen" eye is drawn inside this bubble, next to
                            // the timestamp — nothing hangs below the bubble any more.
                            isLastSeen = msg.messageId == lastSeenOwnId,
                            onReplySelect = { replyingToMessage = msg },
                            onEditSelect = {
                                if (isSentByMe) {
                                    // v7: dialog edit, gated by the 5-minute / sender rule.
                                    val now = System.currentTimeMillis()
                                    if (MessageActions.canEdit(msg, currentUserId, now)) editDialogMessage = msg
                                    else Toast.makeText(
                                        context,
                                        MessageActions.editBlockedReason(msg, currentUserId, now) ?: "This message can no longer be edited",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            },
                            onDeleteSelect = { deleteDialogMessage = msg },
                            onTranslateDialog = { translateDialogMessage = it },
                            viewOnceViewingUrl = viewOnceViewing?.takeIf { it.first == msg.messageId }?.second,
                            onViewOnceTap = { tapped ->
                                if (tapped.senderId == currentUserId) {
                                    Toast.makeText(context, "View-once photo — the recipient opens it once", Toast.LENGTH_SHORT).show()
                                } else {
                                    val url = tapped.imageUrl
                                    if (url != null) {
                                        // Persist the opened copy first, then show the
                                        // in-memory URL (docs/SMART-FEATURES-V7.md).
                                        viewModel.markViewOnceOpened(recipient.uid, tapped)
                                        viewOnceViewing = tapped.messageId to url
                                    }
                                }
                            },
                            onViewOnceDismissed = { viewOnceViewing = null },
                            onReactSelect = { reaction ->
                                if (chatAppearance.animateReactions && !ConvoStickers.isSticker(reaction) && msg.reactions[currentUserId] != reaction) ReactionFx.fire(reaction)
                                viewModel.addReaction(recipient.uid, msg.messageId, reaction)
                            },
                            deliveryState = deliveryStates[msg.messageId] ?: if (msg.deliveredToRecipient) "delivered" else "sent",
                            onRetry = { viewModel.retryMessage(recipient, msg) },
                            onVoicePlayed = {
                                viewModel.acknowledgeVoicePlayed(msg.messageId, msg.remoteVoiceUrl)
                            },
                            onFileConsumed = { viewModel.acknowledgeFileConsumed(msg.messageId, msg.remoteFileUrl) },
                            onImageDelivered = { url -> viewModel.acknowledgeImageDelivered(url) },
                            onForward = { forwardingMessage = msg },
                            onSaveMessage = { val saved = SavedMessages.toggle(context, msg, recipient.uid, recipient.name); Toast.makeText(context, if (saved) "Saved on this device" else "Removed from Saved", Toast.LENGTH_SHORT).show() },
                            onPinMessage = { if (PinnedMessages.get(context, recipient.uid)?.id == msg.messageId) PinnedMessages.unpin(context, recipient.uid) else PinnedMessages.pin(context, recipient.uid, msg) },
                            onRemindMessage = { ProTools.askReminder(ProTools.ReminderTarget(recipient.uid, recipient.name, msg.messageId, ProTools.messagePreview(msg))) },
                            selectionMode = selectedMessageIds.isNotEmpty(),
                            isSelected = msg.messageId in selectedMessageIds,
                            onSelectMessage = {
                                if (msg.messageId in selectedMessageIds) selectedMessageIds = selectedMessageIds - msg.messageId
                                else if (selectedMessageIds.size < 100) selectedMessageIds = selectedMessageIds + msg.messageId
                                else Toast.makeText(context, "Select up to 100 messages at once", Toast.LENGTH_SHORT).show()
                            },
                            onJumpToReply = { targetId ->
                                val index = visibleMessages.reversed().indexOfFirst { it.messageId == targetId }
                                if (index >= 0) uiScope.launch { listState.animateScrollToItem(index + chatUploads.size); highlightedMessageId = targetId }
                                else Toast.makeText(context, "Original message is no longer loaded", Toast.LENGTH_SHORT).show()
                            },
                            bubbleAccent = bubbleAccent,
                            autoSaveAllowed = flagshipConfig.autoSaveReceivedFilesEnabled,
                            textScale = chatTextScale,
                            onMentionClick = openMention,
                            appearance = chatAppearance,
                            themeSpec = chatThemeSpec,
                            onTranslate = { target ->
                                translationMessage = target
                                translationText = ""
                                translationLoading = true
                                viewModel.askAssistant(
                                    "Translate the following chat message into natural Bengali. Return only the Bengali translation, preserving names, numbers, links, and formatting:\n\n${target.text}",
                                    emptyList()
                                ) { result ->
                                    translationText = result
                                    translationLoading = false
                                }
                            }
                        )
                        // v7.2 follow-up: the under-bubble line is back, but only for
                        // failed sends ("Not sent — tap ! to retry", inside
                        // MessageBubbleItem) — the delivery state otherwise lives in
                        // the bubble's ticks, and the "seen" eye sits next to the
                        // timestamp inside the bubble (isLastSeen above), so the bottom
                        // of the bubble stays clean for sent messages.
                        }
                    }
                }
                // Scrolled up reading history? Show a "new message" jump pill instead of yanking.
                val showJump by remember { derivedStateOf { listState.firstVisibleItemIndex > 3 } }
                if (showJump) {
                    Surface(
                        onClick = { uiScope.launch { listState.animateScrollToItem(0) } },
                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp),
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        shadowElevation = 8.dp
                    ) {
                        Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.KeyboardArrowDown, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(tr("Latest messages"), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                }
            }

            AnimatedVisibility(
                visible = isTyping || isVoiceRecording,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                if (isVoiceRecording) VoiceRecordingIndicator(updatedRecipient.name)
                else TypingGlassIndicator(updatedRecipient.name)
            }

            AnimatedVisibility(
                visible = recipientUploadState?.active == true,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                recipientUploadState?.let { state ->
                    RecipientUploadIndicator(updatedRecipient.name, state)
                }
            }

            albumProgress?.let { (done, total) ->
                Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                        Text("Sending photo $done of $total…", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        Spacer(Modifier.height(5.dp))
                        LinearProgressIndicator(progress = { done / total.toFloat() }, modifier = Modifier.fillMaxWidth())
                    }
                }
            }

            // Replying to preview banner
            AnimatedVisibility(
                visible = replyingToMessage != null,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                replyingToMessage?.let { rmsg ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.9f))
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Reply, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text("Replying to ${if (rmsg.senderId == currentUserId) "yourself" else rmsg.senderName}", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                Text(rmsg.text.ifEmpty { "Attachment file" }, color = MaterialTheme.colorScheme.onSurface, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        IconButton(onClick = { replyingToMessage = null }) {
                            Icon(Icons.Default.Close, contentDescription = "Cancel", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }

            // Editing message preview banner
            AnimatedVisibility(
                visible = editingMessage != null,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                editingMessage?.let { emsg ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.9f))
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Edit, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text(tr("Editing Message"), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                Text(emsg.text, color = MaterialTheme.colorScheme.onSurface, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        IconButton(onClick = {
                            editingMessage = null
                            messageText = ""
                        }) {
                            Icon(Icons.Default.Close, contentDescription = "Cancel", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }

            if (requestPending) {
                Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.HourglassTop, null)
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(tr("Message request pending"), fontWeight = FontWeight.Bold)
                            Text("${recipient.name} must confirm before you can continue chatting.", fontSize = 11.sp)
                        }
                    }
                }
            }

            if (fileUploading) {
                Surface(color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        LinearProgressIndicator(progress = { fileProgress / 100f }, modifier = Modifier.fillMaxWidth())
                        Text("Uploading file • $fileProgress% • about ${fileEta}s left", fontSize = 11.sp)
                    }
                }
            }

            if (messageText.isNotBlank() && editingMessage == null && AppFeatureFlags.aiEnabled.collectAsState().value) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    AssistChip(onClick = { showWritingTools = !showWritingTools }, label = { Text(if (aiRewriteLoading) "Working…" else "Writing tools") }, enabled = !aiRewriteLoading, leadingIcon = { Icon(Icons.Default.AutoFixHigh, null, modifier = Modifier.size(16.dp)) })
                    if (showWritingTools && !aiRewriteLoading) {
                        listOf("Polish" to "Improve clarity and grammar while preserving the meaning", "Shorten" to "Make this message shorter while preserving key details", "Friendly" to "Rewrite this message in a warm, natural, friendly tone", "বাংলা" to "Translate this message into natural Bengali").forEach { (label, instruction) ->
                            SuggestionChip(onClick = {
                                aiRewriteLoading = true
                                viewModel.askAssistant("$instruction. Return only the rewritten message. Do not add quotes or explanations. Draft:\n\n${messageText.take(3000)}", emptyList()) { result ->
                                    aiRewriteLoading = false
                                    if (result.startsWith("AI processing is disabled") || result.startsWith("Please sign in") || result.startsWith("Assistant unavailable")) Toast.makeText(context, result, Toast.LENGTH_LONG).show()
                                    else messageText = result
                                }
                            }, label = { Text(label, fontSize = 11.sp) })
                        }
                    }
                }
            }

            // Mention suggestions appear above the composer while typing "@name".
            val mentionQuery = remember(messageText) { Mentions.activeQuery(messageText) }
            val mentionSuggestions = remember(mentionQuery, mentionUsers) {
                mentionQuery?.let { Mentions.suggestions(it, mentionUsers, currentUserId) }.orEmpty()
            }
            MentionSuggestionBar(mentionSuggestions, onPick = { user -> messageText = Mentions.complete(messageText, user) })

            // Quick replies (saved on the server): type "/" and tap one to send it instantly.
            var showQuickManager by remember { mutableStateOf(false) }
            if (messageText.startsWith("/") && messageText.length <= 40 && editingMessage == null && conversationAccepted) {
                QuickReplyBar(
                    query = messageText,
                    accent = bubbleAccent ?: MaterialTheme.colorScheme.primary,
                    onSend = { reply ->
                        viewModel.sendMessage(recipientUser = recipient, text = reply)
                        messageText = ""
                    },
                    onManage = { showQuickManager = true }
                )
            }
            if (showQuickManager) QuickReplyManagerDialog(onDismiss = { showQuickManager = false })

            // Smart replies (on-device): one-tap answers to the latest incoming text.
            val newestIncoming = remember(newestMessageId) {
                messages.maxByOrNull { it.timestamp }?.takeIf { it.senderId != currentUserId && it.text.isNotBlank() && !ConvoStickers.isSticker(it.text) && it.text.length <= 300 }
            }
            var smartDismissedFor by remember(recipient.uid) { mutableStateOf<String?>(null) }
            val incoming = newestIncoming
            if (incoming != null && messageText.isBlank() && editingMessage == null && conversationAccepted && smartDismissedFor != incoming.messageId) {
                val smartChips = remember(incoming.messageId) { com.ebchat.service.SmartReplies.suggest(incoming.text) }
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.AutoAwesome, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                    smartChips.forEach { chip ->
                        SuggestionChip(
                            onClick = {
                                viewModel.sendMessage(recipientUser = recipient, text = chip)
                                smartDismissedFor = incoming.messageId
                            },
                            label = { Text(chip, fontSize = 12.sp) },
                            shape = RoundedCornerShape(50)
                        )
                    }
                    IconButton(onClick = { smartDismissedFor = incoming.messageId }, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Default.Close, "Hide suggestions", modifier = Modifier.size(16.dp))
                    }
                }
            }

            // Messenger-style composer: attachments + hold-to-record mic on the left, the
            // text field (or live recording status) in the middle, and a quick reaction that
            // turns into Send as soon as something is typed.
            Surface(
                tonalElevation = 8.dp,
                color = Color.Transparent,
                modifier = Modifier
                    .fillMaxWidth()
                    // The composer rides exactly on top of the keyboard (or the navigation bar when
                    // the keyboard is closed), so what you type is always visible. One shared
                    // insets system for every composer (Phase B, §9) — no per-screen insets.
                    .then(ChatWindowInsets.composerPadding())
                    .glassmorphic(
                        isDark = isDark,
                        // v7.3 warm glass skin: with no scene theme, the composer is a
                        // warm glass slab (warm white in light, warm plum in dark) with
                        // a warm pink rim that glows while the field is focused.
                        backgroundColor = barColors?.container ?: warmComposerBackground(isDark),
                        borderColor = barColors?.border ?: composerFocusBorder,
                        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
                    )
            ) {
                val composerLocked = !conversationAccepted || requestPending || fileUploading || isDictating
                val hasText = messageText.isNotBlank()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AnimatedVisibility(visible = !isRecording) {
                        Box {
                            IconButton(onClick = {
                                if (!conversationAccepted) Toast.makeText(context, "Send a text request and wait for confirmation first", Toast.LENGTH_LONG).show()
                                else showAttachmentMenu = true
                            }, enabled = !requestPending && !fileUploading) {
                                Icon(Icons.Default.AddCircle, contentDescription = "Attachments", tint = composerAccent, modifier = Modifier.size(27.dp))
                            }
                        }
                    }
                    // v7 view-once: the next photo is opened exactly once, then it
                    // expires for everyone (docs/SMART-FEATURES-V7.md).
                    IconButton(onClick = { viewOnceArmed = !viewOnceArmed }, modifier = Modifier.size(36.dp)) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                if (viewOnceArmed) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                                contentDescription = if (viewOnceArmed) "View once on" else "View once off",
                                tint = if (viewOnceArmed) composerAccent else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .6f),
                                modifier = Modifier.size(22.dp)
                            )
                            if (viewOnceArmed) {
                                Box(
                                    Modifier.align(Alignment.TopEnd).size(13.dp).clip(CircleShape).background(composerAccent),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text("1", color = Color.White, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }

                    // Hold to record; release or slide up to send, slide down to cancel.
                    AnimatedVisibility(visible = !hasText || isRecording) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            HoldToRecordButton(
                                isRecording = isRecording,
                                permissionGranted = audioPermissionGranted,
                                onRequestPermission = { permissionLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                                onStart = {
                                    if (latestConversationAccepted.value && !latestRequestPending.value && !latestFileUploading.value && !latestIsDictating.value && !latestIsRecording.value) {
                                        latestStartRecording.value()
                                    } else if (!latestConversationAccepted.value) {
                                        Toast.makeText(context, "Voice messages unlock after the request is accepted", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                onSend = { if (latestIsRecording.value) latestStopAndSendVoice.value() },
                                onCancel = { if (latestIsRecording.value) latestCancelRecording.value() },
                                onHint = { Toast.makeText(context, "Hold to record • slide up to send, down to cancel", Toast.LENGTH_SHORT).show() },
                                onDragChange = { _, armed -> voiceCancelArmed = armed },
                                accent = composerAccent
                            )
                            Spacer(Modifier.width(6.dp))
                        }
                    }

                    if (isRecording) {
                        VoiceRecordingPill(
                            startedAtMillis = recordStartTime,
                            cancelArmed = voiceCancelArmed,
                            modifier = Modifier.weight(1f)
                        )
                    } else {
                        OutlinedTextField(
                            value = messageText,
                            onValueChange = { messageText = it },
                            enabled = !requestPending && !fileUploading,
                            placeholder = { Text(if (requestPending) tr("Waiting for confirmation…") else tr("Type a message…"), color = (barColors?.content ?: MaterialTheme.colorScheme.onSurfaceVariant).copy(alpha = 0.6f)) },
                            modifier = Modifier
                                .weight(1f)
                                .onFocusChanged { composerFocused = it.isFocused }
                                .testTag("chat_input_text_field"),
                            maxLines = 5,
                            shape = RoundedCornerShape(26.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = barColors?.content ?: MaterialTheme.colorScheme.onSurface,
                                unfocusedTextColor = barColors?.content ?: MaterialTheme.colorScheme.onSurface,
                                focusedBorderColor = composerAccent.copy(alpha = .85f),
                                unfocusedBorderColor = barColors?.border ?: WarmGlassTokens.Pink.copy(alpha = .18f),
                                focusedContainerColor = barColors?.container ?: warmComposerFieldContainer(isDark, focused = true),
                                unfocusedContainerColor = barColors?.container ?: warmComposerFieldContainer(isDark, focused = false),
                                cursorColor = composerAccent
                            )
                        )
                    }

                    if (!isRecording) {
                        // Long message? Open the full-screen writing page.
                        if (messageText.length > 60 || messageText.count { it == '\n' } >= 2) {
                            IconButton(onClick = { showExpandedComposer = true }, modifier = Modifier.size(36.dp)) {
                                Icon(Icons.Default.OpenInFull, "Write in full screen", tint = composerAccent, modifier = Modifier.size(19.dp))
                            }
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        if (hasText || editingMessage != null) {
                            IconButton(
                                onClick = {
                                    if (messageText.isNotBlank()) {
                                        val emsg = editingMessage
                                        if (emsg != null) {
                                            viewModel.editMessage(recipient.uid, emsg.messageId, messageText)
                                            editingMessage = null
                                        } else {
                                            viewModel.sendMessage(
                                                recipientUser = recipient,
                                                text = messageText,
                                                replyToId = replyingToMessage?.messageId,
                                                replyToText = replyingToMessage?.text,
                                                replyToSenderName = replyingToMessage?.senderName
                                            )
                                            replyingToMessage = null
                                        }
                                        messageText = ""
                                        chatDraftPrefs.edit().remove("draft_${recipient.uid}").apply()
                                    }
                                },
                                enabled = !requestPending && !fileUploading,
                                modifier = Modifier
                                    .size(46.dp)
                                    .clip(CircleShape)
                                    // v7.3: warm coral -> pink -> violet gradient on the
                                    // default skin; a picked theme accent keeps its own.
                                    .background(warmSendBrush(chatThemeSpec != null || chatImageBackground != null, composerAccent))
                                    .testTag("chat_send_button")
                            ) {
                                Icon(
                                    imageVector = if (editingMessage != null) Icons.Default.Check else Icons.Default.Send,
                                    contentDescription = "Send",
                                    tint = if (composerAccent.luminance() > .6f) Color(0xFF1B1530) else Color.White
                                )
                            }
                        } else {
                            // Quick reaction: one tap sends it, long press changes it.
                            var showReactionPicker by remember { mutableStateOf(false) }
                            val reactionScale = remember { Animatable(1f) }
                            Box {
                                Box(
                                    modifier = Modifier
                                        .size(46.dp)
                                        .graphicsLayer { scaleX = reactionScale.value; scaleY = reactionScale.value }
                                        .quickReactionGlow(composerAccent)
                                        .clip(CircleShape)
                                        .combinedClickable(
                                            enabled = !composerLocked,
                                            onClick = {
                                                viewModel.playLikeSound()
                                                if (chatAppearance.animateReactions && !ConvoStickers.isSticker(quickReaction)) ReactionFx.fire(quickReaction)
                                                viewModel.sendMessage(
                                                    recipientUser = recipient,
                                                    text = quickReaction,
                                                    replyToId = replyingToMessage?.messageId,
                                                    replyToText = replyingToMessage?.text,
                                                    replyToSenderName = replyingToMessage?.senderName
                                                )
                                                replyingToMessage = null
                                                uiScope.launch {
                                                    reactionScale.animateTo(1.35f, tween(110))
                                                    reactionScale.animateTo(1f, spring(dampingRatio = .4f))
                                                }
                                            },
                                            onLongClick = { showReactionPicker = true }
                                        )
                                        .testTag("chat_quick_reaction_button"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (ConvoStickers.isSticker(quickReaction)) ConvoStickerView(quickReaction, 40.dp, animate = chatAppearance.animateReactions)
                                    else if (chatAppearance.animateReactions) WobbleEmoji(quickReaction) else Text(quickReaction, fontSize = 27.sp)
                                }
                                DropdownMenu(showReactionPicker, { showReactionPicker = false }) {
                                    // Send another reaction just this once (the chat's emoji stays the same).
                                    QuickSendOnceRow { once ->
                                        showReactionPicker = false
                                        viewModel.playLikeSound()
                                        if (chatAppearance.animateReactions) ReactionFx.fire(once)
                                        viewModel.sendMessage(recipientUser = recipient, text = once)
                                    }
                                    Text(tr("Chat emoji · changes for both of you"), style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp))
                                    ChatPreferences.reactionChoices.chunked(4).forEach { row ->
                                        Row(Modifier.padding(horizontal = 8.dp)) {
                                            row.forEach { emoji ->
                                                Box(
                                                    Modifier.size(46.dp).clip(CircleShape)
                                                        .background(if (emoji == quickReaction) composerAccent.copy(alpha = .18f) else Color.Transparent)
                                                        .clickable {
                                                            viewModel.updateChatQuickReaction(emoji)
                                                            showReactionPicker = false
                                                        },
                                                    contentAlignment = Alignment.Center
                                                ) { Text(emoji, fontSize = 24.sp) }
                                            }
                                        }
                                    }
                                    Text(tr("Convo animated stickers"), style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp))
                                    ConvoStickers.all.chunked(4).forEach { row ->
                                        Row(Modifier.padding(horizontal = 8.dp)) {
                                            row.forEach { sticker ->
                                                Box(
                                                    Modifier.size(46.dp).clip(CircleShape)
                                                        .background(if (sticker.token == quickReaction) composerAccent.copy(alpha = .18f) else Color.Transparent)
                                                        .clickable {
                                                            viewModel.updateChatQuickReaction(sticker.token)
                                                            showReactionPicker = false
                                                        },
                                                    contentAlignment = Alignment.Center
                                                ) { ConvoStickerView(sticker.token, 36.dp, animate = chatAppearance.animateReactions) }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        }
    }
    ReactionFxOverlay()
    }

    if (showScheduleDialog) {
        AlertDialog(
            onDismissRequest = { showScheduleDialog = false },
            title = { Text(tr("Schedule message")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(tr("Choose when to send this text message."), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("\"${messageText.trim().take(120)}${if (messageText.trim().length > 120) "…" else "\""}", fontWeight = FontWeight.SemiBold)
                }
            },
            confirmButton = {
                Column(horizontalAlignment = Alignment.End) {
                    TextButton(onClick = {
                        val at = System.currentTimeMillis() + 10 * 60 * 1000L
                        viewModel.scheduleMessage(updatedRecipient, messageText, at) {
                            Toast.makeText(context, "Scheduled for 10 minutes from now", Toast.LENGTH_SHORT).show()
                            messageText = ""
                            chatDraftPrefs.edit().remove("draft_${recipient.uid}").apply()
                        }
                        showScheduleDialog = false
                    }) { Text(tr("In 10 minutes")) }
                    TextButton(onClick = {
                        val at = System.currentTimeMillis() + 60 * 60 * 1000L
                        viewModel.scheduleMessage(updatedRecipient, messageText, at) {
                            Toast.makeText(context, "Scheduled for 1 hour from now", Toast.LENGTH_SHORT).show()
                            messageText = ""
                            chatDraftPrefs.edit().remove("draft_${recipient.uid}").apply()
                        }
                        showScheduleDialog = false
                    }) { Text(tr("In 1 hour")) }
                    TextButton(onClick = {
                        val calendar = Calendar.getInstance().apply {
                            add(Calendar.DAY_OF_YEAR, 1)
                            set(Calendar.HOUR_OF_DAY, 9)
                            set(Calendar.MINUTE, 0)
                            set(Calendar.SECOND, 0)
                            set(Calendar.MILLISECOND, 0)
                        }
                        viewModel.scheduleMessage(updatedRecipient, messageText, calendar.timeInMillis) {
                            Toast.makeText(context, "Scheduled for tomorrow at 9:00 AM", Toast.LENGTH_SHORT).show()
                            messageText = ""
                            chatDraftPrefs.edit().remove("draft_${recipient.uid}").apply()
                        }
                        showScheduleDialog = false
                    }) { Text(tr("Tomorrow at 9:00 AM")) }
                }
            },
            dismissButton = { TextButton(onClick = { showScheduleDialog = false }) { Text(tr("Cancel")) } }
        )
    }

    val locationAllowed by AppFeatureFlags.locationSharingEnabled.collectAsState()
    if (pendingImages.isNotEmpty()) {
        MultiImageSendSheet(pendingImages, updatedRecipient.name, onDismiss = { pendingImages = emptyList() }, onSend = sendAlbum)
    }
    if (showAiWrite) {
        var idea by remember { mutableStateOf("") }
        var writing by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { if (!writing) showAiWrite = false },
            icon = { Icon(Icons.Default.AutoAwesome, null, tint = MaterialTheme.colorScheme.primary) },
            title = { Text("AI write", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Tell Convo AI what you want to say — it writes the message for you to review before sending.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedTextField(idea, { idea = it.take(400) }, placeholder = { Text("e.g. say sorry for being late, politely") }, minLines = 2, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp))
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("Birthday wish", "Say thank you", "Apologise", "Invite to meet", "Good morning", "Congratulate").forEach { preset ->
                            SuggestionChip(onClick = { idea = preset }, label = { Text(preset, fontSize = 12.sp) })
                        }
                    }
                }
            },
            confirmButton = {
                Button(enabled = idea.isNotBlank() && !writing, onClick = {
                    writing = true
                    viewModel.askAssistant("Write a short, warm chat message for ${recipient.name.ifBlank { "my friend" }}: ${idea.trim()}. Use the language of my request. Return only the message, no quotes.", emptyList()) { reply ->
                        writing = false
                        val cleaned = reply.trim().trim('"')
                        if (cleaned.isNotBlank() && !cleaned.contains("disabled", true) && !cleaned.contains("not configured", true)) { messageText = cleaned; showAiWrite = false }
                        else Toast.makeText(context, cleaned.ifBlank { "AI is not available right now" }, Toast.LENGTH_LONG).show()
                    }
                }) { if (writing) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White) else Text("Write it") }
            },
            dismissButton = { TextButton(enabled = !writing, onClick = { showAiWrite = false }) { Text(tr("Cancel")) } }
        )
    }
    if (showAttachmentMenu) {
        val attachActions = buildList {
            add(AttachAction("photo", "Gallery", Icons.Default.Image, listOf(Color(0xFF7C4DFF), Color(0xFFB388FF))))
            // v7: GIFs (Tenor search needs an admin-configured key; without it
            // the picker says so) + built-in Convo stickers, no key needed.
            add(AttachAction("gif", "GIFs", Icons.Default.EmojiEmotions, listOf(Color(0xFFFFB03A), Color(0xFFFFD54F))))
            add(AttachAction("camera", "Camera", Icons.Default.PhotoCamera, listOf(Color(0xFFFF4081), Color(0xFFFF80AB))))
            add(AttachAction("file", "Document", Icons.Default.Description, listOf(Color(0xFF2979FF), Color(0xFF82B1FF))))
            add(AttachAction("scan", "Scan to PDF", Icons.Default.Description, listOf(Color(0xFF00897B), Color(0xFF4DB6AC))))
            add(AttachAction("audio", "Audio", Icons.Default.Headphones, listOf(Color(0xFFFF6D00), Color(0xFFFFAB40))))
            if (locationAllowed) add(AttachAction("location", "Location", Icons.Default.LocationOn, listOf(Color(0xFF00C853), Color(0xFF69F0AE))))
            add(AttachAction("contact", "Contact", Icons.Default.ContactPage, listOf(Color(0xFF00B8D4), Color(0xFF84FFFF))))
            add(AttachAction("schedule", "Schedule", Icons.Default.Schedule, listOf(Color(0xFF6200EA), Color(0xFF9575CD))))
            add(AttachAction("apk", "APK / app", Icons.Default.Android, listOf(Color(0xFF3DDC84), Color(0xFF1B8A4B))))
            // v5.2 smart tools
            add(AttachAction("video", "Video", Icons.Default.Videocam, listOf(Color(0xFFE53935), Color(0xFFFF8A65))))
            if (AppFeatureFlags.aiEnabled.value) {
                add(AttachAction("ai_write", "AI write", Icons.Default.AutoAwesome, listOf(Color(0xFF8B7BFF), Color(0xFF36D8E6))))
                add(AttachAction("ai_reply", "AI reply", Icons.Default.QuestionAnswer, listOf(Color(0xFFFF6FB5), Color(0xFF8B7BFF))))
            }
        }
        SmartAttachSheet(attachActions, onDismiss = { showAttachmentMenu = false }) { key ->
            showAttachmentMenu = false
            when (key) {
                "photo" -> multiPhotoLauncher.launch("image/*")
                "gif" -> showGifPicker = true
                "camera" -> runCatching {
                    val dir = File(context.cacheDir, "camera").apply { mkdirs() }
                    val file = File(dir, "cam_${System.currentTimeMillis()}.jpg")
                    val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.files", file)
                    cameraUri = uri
                    cameraLauncher.launch(uri)
                }.onFailure { Toast.makeText(context, "Camera unavailable: ${it.localizedMessage}", Toast.LENGTH_SHORT).show() }
                "file" -> filePickerLauncher.launch(arrayOf("*/*"))
                "scan" -> launchDocumentScanner()
                "audio" -> filePickerLauncher.launch(arrayOf("audio/*"))
                "apk" -> filePickerLauncher.launch(arrayOf("application/vnd.android.package-archive"))
                "video" -> filePickerLauncher.launch(arrayOf("video/*"))
                "ai_write" -> showAiWrite = true
                "ai_reply" -> {
                    val myUid = FirebaseAuthSafe.currentUserUid()
                    val last = messages.lastOrNull { it.senderId != myUid && it.text.isNotBlank() }
                    if (last == null) Toast.makeText(context, "There is no message to reply to yet", Toast.LENGTH_SHORT).show()
                    else {
                        Toast.makeText(context, "Convo AI is writing a reply…", Toast.LENGTH_SHORT).show()
                        viewModel.askAssistant(
                            "Write one short, natural chat reply to this message, in the same language. Return only the reply, no quotes.\n\nMessage: ${last.text.take(1500)}",
                            messages.takeLast(8).map { (if (it.senderId == myUid) "me: " else "them: ") + it.text.take(300) }
                        ) { reply ->
                            val cleaned = reply.trim().trim('"')
                            if (cleaned.isNotBlank() && !cleaned.contains("disabled", true) && !cleaned.contains("not configured", true)) messageText = cleaned
                            else Toast.makeText(context, cleaned.ifBlank { "AI is not available right now" }, Toast.LENGTH_LONG).show()
                        }
                    }
                }
                "location" -> showLocationSheet = true
                "contact" -> showContactPicker = true
                "schedule" -> {
                    if (messageText.isBlank()) Toast.makeText(context, "Write a message first, then schedule it", Toast.LENGTH_SHORT).show()
                    else showScheduleDialog = true
                }
            }
        }
    }
    // v7 smart features: edit / delete / translate / GIF / image-editor /
    // view-once viewer dialogs (docs/SMART-FEATURES-V7.md).
    editDialogMessage?.let { target ->
        EditMessageDialog(
            message = target,
            currentUserId = currentUserId,
            onSave = { newText ->
                editDialogMessage = null
                viewModel.editMessage(recipient.uid, target.messageId, newText)
            },
            onDismiss = { editDialogMessage = null }
        )
    }
    deleteDialogMessage?.let { target ->
        DeleteMessageDialog(
            message = target,
            currentUserId = currentUserId,
            onDelete = { choice ->
                deleteDialogMessage = null
                if (PinnedMessages.get(context, recipient.uid)?.id == target.messageId) PinnedMessages.unpin(context, recipient.uid)
                when (choice) {
                    DeleteChoice.FOR_EVERYONE -> viewModel.deleteMessageForEveryone(recipient.uid, target)
                    DeleteChoice.FOR_ME -> viewModel.hideMessageForMe(target.messageId)
                }
            },
            onDismiss = { deleteDialogMessage = null }
        )
    }
    translateDialogMessage?.let { target ->
        AlertDialog(
            onDismissRequest = { translateDialogMessage = null },
            title = { Text(tr("Translate message")) },
            text = {
                MessageTranslateSection(
                    message = target,
                    translate = { text, lang, cb ->
                        viewModel.askAssistant(
                            "Translate the following chat message into natural ${lang.label}. Return only the translation, preserving names, numbers, links, and formatting:\n\n$text",
                            emptyList()
                        ) { result ->
                            val cleaned = result.trim()
                            if (cleaned.isBlank() || cleaned.contains("not configured", ignoreCase = true)) {
                                cb(Result.failure(IllegalStateException("Translation is not available right now")))
                            } else cb(Result.success(cleaned))
                        }
                    },
                    onTranslated = { updated -> viewModel.updateMessage(updated, recipient.uid) }
                )
            },
            confirmButton = { TextButton(onClick = { translateDialogMessage = null }) { Text(tr("Close")) } }
        )
    }
    if (showGifPicker) {
        Dialog(onDismissRequest = { showGifPicker = false }) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth().heightIn(max = 580.dp)
            ) {
                Column(Modifier.padding(8.dp)) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("GIFs & stickers", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                        IconButton(onClick = { showGifPicker = false }) { Icon(Icons.Default.Close, "Close") }
                    }
                    GifStickerPicker(
                        modifier = Modifier.fillMaxWidth().height(500.dp),
                        onGifSelected = { gif ->
                            showGifPicker = false
                            viewModel.sendMessage(recipient, "", imageUrl = gif.gifUrl)
                        },
                        onStickerSelected = { token ->
                            showGifPicker = false
                            viewModel.sendMessage(recipient, text = token)
                        }
                    )
                }
            }
        }
    }
    pendingEditImage?.let { bitmap ->
        ImageEditorDialog(
            bitmap = bitmap,
            onSend = { edited ->
                val uri = pendingEditImageUri
                pendingEditImage = null
                pendingEditImageUri = null
                uiScope.launch(Dispatchers.IO) {
                    val stream = ByteArrayOutputStream()
                    edited.compress(Bitmap.CompressFormat.JPEG, 85, stream)
                    val bytes = stream.toByteArray()
                    withContext(Dispatchers.Main) { uploadChatPhoto(bytes, uri?.toString()) }
                }
            },
            onDismiss = { pendingEditImage = null; pendingEditImageUri = null }
        )
    }
    viewOnceViewing?.let { (_, url) ->
        // The opened copy is already persisted (markViewOnceOpened) before the
        // image is shown; the URL lives only in this in-memory state, and the
        // window is FLAG_SECURE while the viewer is open.
        val activity = context as? android.app.Activity
        DisposableEffect(url) {
            activity?.let { applyViewOnceSecure(it) }
            onDispose { activity?.let { clearViewOnceSecure(it) } }
        }
        AlertDialog(
            onDismissRequest = { viewOnceViewing = null },
            title = { Text("View once") },
            text = {
                AsyncImage(
                    model = url,
                    contentDescription = "View-once photo",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth().aspectRatio(4f / 3f).clip(RoundedCornerShape(12.dp))
                )
            },
            confirmButton = { TextButton(onClick = { viewOnceViewing = null }) { Text(tr("Close")) } }
        )
    }
    if (showLocationSheet) {
        LocationShareSheet(
            recipientName = recipient.name, loading = locationLoading,
            onDismiss = { if (!locationLoading) showLocationSheet = false },
            onShareCurrent = { requestLocationThen(null, "") },
            onShareLive = { minutes, label -> requestLocationThen(minutes, label) }
        )
    }
    if (showLocationOffDialog) {
        AlertDialog(
            onDismissRequest = { showLocationOffDialog = false },
            icon = { Icon(Icons.Default.LocationOff, null) },
            title = { Text(tr("Turn on location")) },
            text = { Text("Your phone's location is off. Turn it on in Settings, then come back and share again.") },
            confirmButton = {
                Button(onClick = {
                    showLocationOffDialog = false
                    runCatching { context.startActivity(Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
                }) { Text(tr("Open settings")) }
            },
            dismissButton = { TextButton(onClick = { showLocationOffDialog = false }) { Text(tr("Cancel")) } }
        )
    }
    if (showContactPicker) {
        val friendIds = remember(currentUser, users) {
            val me = currentUser
            if (me == null) emptySet() else (me.friends + users.filter { me.uid in it.friends }.map { it.uid }).toSet()
        }
        val shareableContacts = remember(users, friendIds, contactSearchQuery, recipient.uid) {
            val query = contactSearchQuery.trim().removePrefix("@").lowercase()
            users.asSequence().filter { it.uid in friendIds && it.uid != recipient.uid }
                .distinctBy { it.uid }
                .filter { query.isBlank() || it.name.lowercase().contains(query) || it.username.lowercase().contains(query) }
                .sortedBy { it.name.lowercase() }.toList()
        }
        AlertDialog(
            onDismissRequest = { showContactPicker = false; contactSearchQuery = "" },
            title = { Text("Share a friend's contact", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = contactSearchQuery,
                        onValueChange = { contactSearchQuery = it },
                        modifier = Modifier.fillMaxWidth(),
                        leadingIcon = { Icon(Icons.Default.Search, null) },
                        placeholder = { Text("Search friends") },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp)
                    )
                    if (shareableContacts.isEmpty()) Text(
                        if (friendIds.isEmpty()) "Only friends can be shared as a contact. Add friends first." else "No friends match this search.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    LazyColumn(Modifier.heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(shareableContacts, key = { it.uid }) { person ->
                            ListItem(
                                headlineContent = { Text(person.name, fontWeight = FontWeight.Bold) },
                                supportingContent = { Text("@${person.username}") },
                                leadingContent = { AsyncImage(person.profileImageUrl.ifBlank { null }, person.name, modifier = Modifier.size(40.dp).clip(CircleShape)) },
                                modifier = Modifier.clip(RoundedCornerShape(16.dp)).clickable {
                                    viewModel.sendMessage(recipient, "Contact: ${person.name} (@${person.username})\nconvochat://profile?uid=${person.uid}")
                                    showContactPicker = false
                                    contactSearchQuery = ""
                                }
                            )
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showContactPicker = false; contactSearchQuery = "" }) { Text(tr("Cancel")) } }
        )
    }

    if (showBulkDeleteConfirmation) {
        val deletable = visibleMessages.filter { it.messageId in selectedMessageIds }
        AlertDialog(
            onDismissRequest = { showBulkDeleteConfirmation = false },
            icon = { Icon(Icons.Default.Delete, null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("Delete ${deletable.size} messages?") },
            text = { Text("This removes the selected messages you sent from this conversation. This action cannot be undone.") },
            confirmButton = { TextButton(onClick = {
                deletable.filter { it.senderId == currentUserId }.forEach {
                    if (PinnedMessages.get(context, recipient.uid)?.id == it.messageId) PinnedMessages.unpin(context, recipient.uid)
                    viewModel.deleteMessage(recipient.uid, it.messageId)
                }
                selectedMessageIds = emptySet()
                showBulkDeleteConfirmation = false
            }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { showBulkDeleteConfirmation = false }) { Text("Cancel") } }
        )
    }
    forwardingSelection?.let { originals ->
        if (originals.isNotEmpty()) ForwardMessagesSheet(
            messages = originals,
            me = currentUser,
            users = users,
            onDismiss = { forwardingSelection = null },
            onSend = { targets ->
                targets.forEach { target -> originals.forEach { viewModel.forwardMessage(target, it) } }
                Toast.makeText(context, "Forwarded ${originals.size} messages to ${targets.size} friends", Toast.LENGTH_SHORT).show()
                forwardingSelection = null
                selectedMessageIds = emptySet()
            }
        )
    }
    forwardingMessage?.let { original ->
        ForwardMessageSheet(
            message = original,
            me = currentUser,
            users = users,
            onDismiss = { forwardingMessage = null },
            onSend = { targets ->
                targets.forEach { viewModel.forwardMessage(it, original) }
                Toast.makeText(context, if (targets.size == 1) "Forwarded to ${targets.first().name}" else "Forwarded to ${targets.size} friends", Toast.LENGTH_SHORT).show()
                forwardingMessage = null
            }
        )
    }

}

@Composable
private fun RecipientUploadIndicator(name: String, state: ActiveUploadState) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = .94f),
        tonalElevation = 3.dp
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.CloudUpload, contentDescription = null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(19.dp))
                Text("${name.ifBlank { "Someone" }} is uploading ${state.fileName.ifBlank { "a file" }}", fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.weight(1f))
                Text("${state.percent}%", fontWeight = FontWeight.Bold, fontSize = 12.sp)
            }
            LinearProgressIndicator(progress = { (state.percent / 100f).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            Text(
                if (state.etaSeconds > 0L) "About ${state.etaSeconds}s remaining" else "Preparing upload…",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = .78f)
            )
        }
    }
}

@Composable
private fun VoiceRecordingIndicator(name: String) {
    val motion = rememberInfiniteTransition(label = "voice_recording_indicator")
    val pulse by motion.animateFloat(
        initialValue = .88f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(tween(680, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "voice_pulse"
    )
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = .92f),
        tonalElevation = 3.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Box(Modifier.size(30.dp).clip(CircleShape).background(MaterialTheme.colorScheme.error.copy(alpha = .16f)), contentAlignment = Alignment.Center) {
                MicGlyph(MaterialTheme.colorScheme.error, size = 18.dp * pulse)
            }
            Column {
                Text("${name.ifBlank { "Someone" }} is recording a voice note", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                Text(tr("You’ll hear it when it’s sent"), fontSize = 11.sp, color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = .78f))
            }
        }
    }
}

@Composable
private fun TypingGlassIndicator(name: String) {
    SmartTypingIndicator(name)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MessageBubbleItem(
    message: Message,
    isSentByMe: Boolean,
    onReplySelect: () -> Unit,
    onEditSelect: () -> Unit,
    onDeleteSelect: () -> Unit,
    onReactSelect: (String) -> Unit,
    deliveryState: String = "sent",
    onRetry: () -> Unit = {},
    onVoicePlayed: () -> Unit,
    onFileConsumed: () -> Unit,
    onImageDelivered: (String) -> Unit = {},
    onForward: () -> Unit,
    onTranslate: (Message) -> Unit = {},
    onTranslateDialog: (Message) -> Unit = {},
    viewOnceViewingUrl: String? = null,
    onViewOnceTap: (Message) -> Unit = {},
    onViewOnceDismissed: () -> Unit = {},
    onSaveMessage: () -> Unit = {},
    onPinMessage: () -> Unit = {},
    onRemindMessage: () -> Unit = {},
    selectionMode: Boolean = false,
    isSelected: Boolean = false,
    onSelectMessage: () -> Unit = {},
    onJumpToReply: (String) -> Unit = {},
    bubbleAccent: Color? = null,
    textScale: Float = 1f,
    onMentionClick: (String) -> Unit = {},
    appearance: ChatAppearance = ChatAppearance(),
    themeSpec: ChatThemeSpec? = null,
    autoSaveAllowed: Boolean = true,
    isFirstInGroup: Boolean = true,
    isLastInGroup: Boolean = true,
    /** True for the newest own message the peer has seen: the tiny "seen" eye
     *  is drawn next to the timestamp inside this bubble (v7.2). */
    isLastSeen: Boolean = false
) {
    var showMenu by remember { mutableStateOf(false) }
    var showImageViewer by remember { mutableStateOf(false) }
    var showSelectText by remember { mutableStateOf(false) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    val animatedDrag by animateFloatAsState(dragOffset, spring(stiffness = Spring.StiffnessMedium), label = "swipe_reply")
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val context = LocalContext.current
    val savedVersion by SavedMessages.version.collectAsState()
    val isMessageSaved = remember(savedVersion, message.messageId) { SavedMessages.isSaved(context, message.messageId) }

    val bubbleStyle = appearance.resolvedStyle(themeSpec)
    val palette = rememberBubblePalette(isSentByMe, themeSpec, bubbleAccent, bubbleStyle)
    val shape = chatBubbleShape(appearance, isSentByMe)
    val textColor = palette.text
    val maxBubbleWidth = (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp * appearance.maxWidthFraction).dp
    val isStickerOnly = ConvoStickers.isSticker(message.text) && message.imageUrl.isNullOrBlank() && message.voiceUrl.isNullOrBlank() && message.fileUrl.isNullOrBlank()

    val timeString = remember(message.timestamp, appearance.use24h) { appearance.formatTime(message.timestamp) }
    // "Delete photos from the server after delivery" (admin switch): once THIS phone — the
    // receiver — has its own copy, the server copy is removed. The sender kept its copy at upload.
    val deleteDelivered by com.ebchat.data.LocalImageStore.deleteAfterDelivery.collectAsState()
    LaunchedEffect(message.messageId, message.imageUrl, deleteDelivered) {
        val img = message.imageUrl
        if (deleteDelivered && img != null && img.startsWith("http")) {
            // Both sides first make sure they hold their own copy; only the receiver then asks
            // for the server copy to be removed.
            val saved = com.ebchat.data.LocalImageStore.download(context, img)
            if (saved && !isSentByMe) onImageDelivered(img)
        }
    }
    LaunchedEffect(message.messageId, message.imageUrl, autoSaveAllowed) {
        val img = message.imageUrl
        if (autoSaveAllowed && !isSentByMe && img != null && img.startsWith("http")) {
            ReceivedFiles.autoSave(context, message.messageId + "_img", img, "IMG_${java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date(message.timestamp.takeIf { it > 0 } ?: System.currentTimeMillis()))}_${message.messageId.takeLast(4)}.jpg", "image/jpeg")
        }
    }
    if (showImageViewer && !message.imageUrl.isNullOrBlank()) {
        FullScreenChatImage(com.ebchat.data.LocalImageStore.existing(context, message.imageUrl)?.let { android.net.Uri.fromFile(it).toString() } ?: message.imageUrl, onDismiss = { showImageViewer = false })
    }
    if (showSelectText && message.text.isNotBlank()) {
        SelectableMessageDialog(message.text, "", onDismiss = { showSelectText = false })
    }

    // v5 layout: incoming runs show one small avatar on their final bubble, outgoing runs sit
    // flush right, and bubbles in the middle of a run lose their tail so a burst of messages
    // reads as one group instead of a stack of separate cards.
    val corner = appearance.cornerRadius.dp
    val groupedShape = when {
        isSentByMe && !isLastInGroup -> RoundedCornerShape(corner, corner, (appearance.cornerRadius * .40f).dp, corner)
        isSentByMe -> shape
        !isLastInGroup -> RoundedCornerShape(corner, corner, corner, (appearance.cornerRadius * .40f).dp)
        else -> shape
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = if (isFirstInGroup) 5.dp else 0.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = if (isSentByMe) Arrangement.End else Arrangement.Start
    ) {
        if (!isSentByMe) {
            Box(Modifier.size(26.dp), contentAlignment = Alignment.Center) {
                if (isLastInGroup) {
                    Box(
                        modifier = Modifier.size(24.dp).clip(CircleShape)
                            .background(palette.accent.copy(alpha = .20f))
                            .border(1.dp, palette.accent.copy(alpha = .40f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = message.senderName.trim().take(1).uppercase().ifBlank { "?" },
                            color = palette.accent,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }
            }
            Spacer(Modifier.width(6.dp))
        }
        Column(
            modifier = Modifier
                .widthIn(max = maxBubbleWidth)
                .background(if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = .48f) else Color.Transparent, RoundedCornerShape(18.dp))
                .graphicsLayer { translationX = animatedDrag }
                .pointerInput(message.messageId) {
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            if (kotlin.math.abs(dragOffset) > 72f) onReplySelect()
                            dragOffset = 0f
                        },
                        onDragCancel = { dragOffset = 0f },
                        onHorizontalDrag = { change, amount ->
                            change.consume()
                            dragOffset = (dragOffset + amount).coerceIn(-120f, 120f)
                        }
                    )
                }
                .combinedClickable(
                    onClick = { if (selectionMode) onSelectMessage() else showMenu = !showMenu },
                    onLongClick = { if (selectionMode) onSelectMessage() else showMenu = true },
                    onDoubleClick = {
                        if (!selectionMode && message.text.isNotBlank()) {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            clipboard.setPrimaryClip(ClipData.newPlainText("Convo Chat message", message.text))
                            Toast.makeText(context, "Message copied", Toast.LENGTH_SHORT).show()
                        }
                    }
                ),
            horizontalAlignment = if (isSentByMe) Alignment.End else Alignment.Start
        ) {
            // Reply indicator inside bubble
            if (message.replyToId != null) {
                // Quoted message: slim accent rail + two lines, readable on any bubble colour.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 5.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.White.copy(alpha = if (isSentByMe) .16f else .06f))
                        .clickable { message.replyToId?.let(onJumpToReply) }
                        .padding(vertical = 6.dp, horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        Modifier.width(2.5.dp).height(26.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(if (isSentByMe) Color.White.copy(alpha = .8f) else palette.accent)
                    )
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = message.replyToSenderName ?: "Message",
                            color = if (isSentByMe) Color.White.copy(alpha = .92f) else palette.accent,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = message.replyToText ?: "Attachment",
                            color = palette.text.copy(alpha = .72f),
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            if (isStickerOnly) {
                ConvoStickerView(message.text, 92.dp, animate = appearance.animateReactions)
                val stickerMeta = if (themeSpec?.isScene == true && !themeSpec.light) Color.White.copy(alpha = .75f) else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .75f)
                // Stickers / quick likes show the same sent → delivered → seen ticks as text bubbles.
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 6.dp)) {
                    Text(timeString, fontSize = 9.sp, color = stickerMeta)
                    if (isSentByMe) {
                        Spacer(Modifier.width(4.dp))
                        val stickerState = if (message.deliveredToRecipient || message.seenByRecipient) "sent" else deliveryState
                        when (stickerState) {
                            "pending" -> CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 1.5.dp, color = stickerMeta)
                            "failed" -> IconButton(onClick = onRetry, modifier = Modifier.size(22.dp)) {
                                Icon(Icons.Default.ErrorOutline, contentDescription = "Retry sending", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(16.dp))
                            }
                            else -> MessageTicks(
                                level = when {
                                    message.seenByRecipient -> 2
                                    message.deliveredToRecipient || deliveryState == "delivered" -> 1
                                    else -> 0
                                },
                                tint = stickerMeta,
                                seenTint = ConvoPinkGlass.Rose,
                                size = 14.dp
                            )
                        }
                        // v7.2: same "seen" eye as text bubbles — next to the time, inside.
                        if (isLastSeen && message.seenByRecipient) {
                            Spacer(Modifier.width(2.dp))
                            Icon(
                                Icons.Default.Visibility,
                                contentDescription = "Seen",
                                tint = stickerMeta.copy(alpha = .85f),
                                modifier = Modifier.size(12.dp)
                            )
                        }
                    }
                }
            } else
            Box(
                modifier = Modifier.chatBubble(bubbleStyle, groupedShape, palette, appearance)
            ) {
                Column(modifier = Modifier.padding(horizontal = appearance.innerPadding.dp, vertical = (appearance.innerPadding * .62f).dp)) {
                    if (!isSentByMe && message.senderName.isNotBlank() && isFirstInGroup) {
                        Text(
                            text = message.senderName,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 11.sp,
                                letterSpacing = .2.sp
                            ),
                            color = if (isDark) palette.accent else palette.label,
                            modifier = Modifier.padding(bottom = 2.dp)
                        )
                    }

                    // Render Chat image if present — view-once photos show the
                    // tap-to-view tile instead, and never render from the stored
                    // URL once opened (docs/SMART-FEATURES-V7.md).
                    if (message.viewOnce) {
                        ViewOnceBubble(
                            message = message,
                            viewingUrl = viewOnceViewingUrl,
                            onTapToView = onViewOnceTap,
                            onViewingDismissed = onViewOnceDismissed
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                    } else if (!message.imageUrl.isNullOrBlank()) {
                        AdaptiveChatImage(url = message.imageUrl, onClick = { showImageViewer = true })
                        Spacer(modifier = Modifier.height(6.dp))
                    }

                    // Render Voice message if present
                    if (!message.voiceUrl.isNullOrBlank()) {
                        VoicePlayerBubble(voiceUrl = message.voiceUrl, durationSec = message.voiceDurationSec ?: 0, onPlaybackStarted = onVoicePlayed, accent = if (isSentByMe) palette.text else palette.accent, contentColor = palette.text)
                        Spacer(modifier = Modifier.height(4.dp))
                        // v7: voice-to-text. transcribe is null on purpose — no
                        // Groq key is configured in the app, so the section
                        // honestly says transcription needs an admin key.
                        VoiceTranscriptionSection(voiceUrl = message.voiceUrl, messageId = message.messageId, transcribe = null)
                        Spacer(modifier = Modifier.height(4.dp))
                    }

                    if (!message.fileUrl.isNullOrBlank()) {
                        GenericFileBubble(message, onFileConsumed, palette.accent, palette.text, autoSaveAllowed)
                        Spacer(Modifier.height(5.dp))
                    }

                    // Render text message if present
                    val sharedLocation = remember(message.text) { com.ebchat.location.LocationShare.parse(message.text) }
                    if (sharedLocation != null) {
                        LocationMessageCard(sharedLocation, isSentByMe, textColor, if (isSentByMe) textColor else palette.accent)
                    } else if (message.text.isNotBlank()) {
                        val onlyEmoji = remember(message.text) { isEmojiOnlyMessage(message.text) }
                        if (onlyEmoji) {
                            val freshEmoji = remember(message.messageId) { System.currentTimeMillis() - message.timestamp < 6_000L }
                            Text(message.text, fontSize = (34 * textScale).sp, lineHeight = (40 * textScale).sp, modifier = Modifier.jumboEmojiEntrance(message.messageId, freshEmoji && appearance.animateReactions))
                        } else {
                            RichMessageText(
                                text = message.text,
                                color = textColor,
                                onMentionClick = onMentionClick,
                                style = MaterialTheme.typography.bodyMedium.copy(fontSize = (14 * textScale).sp, lineHeight = (20 * textScale).sp),
                                mentionColor = if (isSentByMe) textColor else palette.accent,
                                onPlainClick = { showMenu = !showMenu },
                                onLongPress = { showMenu = true },
                                onDoubleTap = {
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    clipboard.setPrimaryClip(ClipData.newPlainText("Convo Chat message", message.text))
                                    Toast.makeText(context, "Message copied", Toast.LENGTH_SHORT).show()
                                }
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        modifier = Modifier.align(Alignment.End).padding(top = 3.dp)
                    ) {
                        if (message.edited) {
                            Text(
                                text = if (message.editHistory.isNotEmpty()) "Edited (${message.editHistory.size})  " else "Edited  ",
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp),
                                color = palette.meta
                            )
                        }
                        Text(
                            text = timeString,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                            color = palette.meta,
                            textAlign = TextAlign.End
                        )
                        if (isSentByMe) {
                            Spacer(Modifier.width(4.dp))
                            // Receipts only move forward: once the peer confirmed delivery/seen,
                            // a stale local "pending"/"failed" state can never hide those ticks.
                            val effectiveDeliveryState = if (message.deliveredToRecipient || message.seenByRecipient) "sent" else deliveryState
                            when (effectiveDeliveryState) {
                                "pending" -> CircularProgressIndicator(
                                    modifier = Modifier.size(13.dp),
                                    strokeWidth = 1.5.dp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                "failed" -> IconButton(
                                    onClick = onRetry,
                                    modifier = Modifier.size(22.dp)
                                ) {
                                    Icon(
                                        Icons.Default.ErrorOutline,
                                        contentDescription = "Retry sending",
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                                else -> MessageTicks(
                                    level = when {
                                        message.seenByRecipient -> 2
                                        message.deliveredToRecipient || deliveryState == "delivered" -> 1
                                        else -> 0
                                    },
                                    tint = palette.meta,
                                    // v7.2: seen ticks read pink on the black + pink skin.
                                    seenTint = if (palette.text.luminance() > .6f) Color(0xFFFF9CC9) else ConvoPinkGlass.Pink,
                                    size = 14.dp
                                )
                            }
                            // v7.2: the "seen" eye lives here now — small and subtle next
                            // to the timestamp + ticks, inside the bubble. The old
                            // under-bubble SeenAvatar is gone for good; the only
                            // under-bubble line left is the failed-send hint below
                            // the bubble.
                            if (isLastSeen && message.seenByRecipient) {
                                Spacer(Modifier.width(2.dp))
                                Icon(
                                    Icons.Default.Visibility,
                                    contentDescription = "Seen",
                                    tint = palette.meta.copy(alpha = .85f),
                                    modifier = Modifier.size(12.dp)
                                )
                            }
                        }
                    }
                }
            }

            // v7.2 follow-up: the under-bubble line is back, but only for genuinely
            // failed own messages — the "!" retry icon lives inside the bubble, and
            // this line explains it. It never shows once delivery/seen is confirmed,
            // so a stale local "failed" state can never cry wolf over a sent message.
            if (isSentByMe && deliveryState == "failed" && !message.deliveredToRecipient && !message.seenByRecipient) {
                Text(
                    text = "Not sent — tap ! to retry",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 2.dp, end = 2.dp).clickable { onRetry() }
                )
            }

            // Show Reactions
            if (message.reactions.isNotEmpty()) {
                Row(
                    modifier = Modifier.padding(top = 1.dp, start = 8.dp, end = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    message.reactions.values.groupingBy { it }.eachCount().forEach { (reaction, count) ->
                        Row(
                            modifier = Modifier
                                .offset(y = (-8).dp)
                                .clip(RoundedCornerShape(18.dp))
                                .glassmorphic(isDark = isDark, backgroundColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.82f), borderColor = palette.accent.copy(alpha = .35f), shape = RoundedCornerShape(18.dp))
                                .clickable { onReactSelect(reaction) }
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (ConvoStickers.isSticker(reaction)) ConvoStickerView(reaction, 22.dp, animate = appearance.animateReactions)
                            else Text(text = reaction, fontSize = 13.sp)
                            if (count > 1) Text(" $count", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
            }
        }

        // Action context dropdown menu on click/long press
        DropdownMenu(
            expanded = showMenu && !selectionMode,
            onDismissRequest = { showMenu = false },
            modifier = Modifier.background(MaterialTheme.colorScheme.surface).widthIn(min = 290.dp)
        ) {
            // v5.7 menu: what you pressed + one-tap Copy on top, reactions in one pill, stickers
            // behind "+", then colour-coded actions.
            var moreStickers by remember { mutableStateOf(false) }
            val copyNow = {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("Convo Chat message", message.text))
                Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
                showMenu = false
            }
            if (message.text.isNotBlank() && !isStickerOnly) {
                Row(
                    Modifier.widthIn(min = 280.dp).fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp).clip(RoundedCornerShape(18.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .6f)).clickable { copyNow() }.padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(message.text, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    Row(Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.primary).padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.ContentCopy, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(tr("Copy"), color = MaterialTheme.colorScheme.onPrimary, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp).clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .6f)).padding(horizontal = 6.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically
            ) {
                listOf("❤️", "😂", "😮", "😢", "👍", "🔥", "🥰", "😍", "🤣", "😭", "👏", "💯").forEach { emoji ->
                    Text(emoji, fontSize = 25.sp, modifier = Modifier.clip(CircleShape).clickable { onReactSelect(emoji); showMenu = false }.padding(5.dp))
                }
                Box(Modifier.size(34.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = .16f)).clickable { moreStickers = !moreStickers }, contentAlignment = Alignment.Center) {
                    Icon(if (moreStickers) Icons.Default.ExpandLess else Icons.Default.Add, "More stickers", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(19.dp))
                }
            }
            if (moreStickers) ConvoStickers.all.chunked(5).forEach { rowStickers ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                    rowStickers.forEach { sticker ->
                        Box(
                            Modifier.size(44.dp).clip(CircleShape).clickable {
                                onReactSelect(sticker.token)
                                showMenu = false
                            },
                            contentAlignment = Alignment.Center
                        ) { ConvoStickerView(sticker.token, 36.dp, animate = appearance.animateReactions) }
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                MenuQuickAction(Icons.Default.Reply, "Reply", Color(0xFF3AA0FF)) { onReplySelect(); showMenu = false }
                MenuQuickAction(Icons.AutoMirrored.Filled.Forward, "Forward", Color(0xFF19C37D)) { showMenu = false; onForward() }
                if (isSentByMe && message.text.isNotBlank() && !isStickerOnly) {
                    MenuQuickAction(Icons.Default.Edit, "Edit", Color(0xFFFFB03A)) { onEditSelect(); showMenu = false }
                }
                MenuQuickAction(if (isMessageSaved) Icons.Default.Bookmark else Icons.Default.BookmarkBorder, if (isMessageSaved) "Unsave" else "Save", Color(0xFFFF6FB5)) { onSaveMessage(); showMenu = false }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                MenuQuickAction(Icons.Default.PushPin, "Pin", Color(0xFF8B7BFF)) { onPinMessage(); showMenu = false }
                MenuQuickAction(Icons.Default.NotificationsActive, "Remind", Color(0xFFFF8A3D)) { onRemindMessage(); showMenu = false }
                MenuQuickAction(Icons.Default.Checklist, "Select", Color(0xFF2DD4BF)) { onSelectMessage(); showMenu = false }
            }
            HorizontalDivider(Modifier.padding(horizontal = 12.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .5f))
            if (message.text.isNotBlank()) {
                if (!isStickerOnly) MessageSmartTextActions(message.text, onSelectText = { showSelectText = true }, onDone = { showMenu = false })
            }
            if (message.text.isNotBlank() && AppFeatureFlags.aiEnabled.collectAsState().value) {
                DropdownMenuItem(
                    text = { Text(tr("Translate…")) },
                    leadingIcon = { Icon(Icons.Default.Translate, null, tint = MaterialTheme.colorScheme.primary) },
                    onClick = {
                        showMenu = false
                        onTranslateDialog(message)
                    }
                )
            }
            if (isSentByMe) {
                DropdownMenuItem(
                    text = { Text(tr("Delete Message"), color = MaterialTheme.colorScheme.error) },
                    leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                    onClick = {
                        onDeleteSelect()
                        showMenu = false
                    }
                )
            }
        }
    }
}

@Composable
private fun MenuQuickAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, accent: Color = Color(0xFF8B7BFF), onClick: () -> Unit) {
    Column(
        Modifier.clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            Modifier.size(42.dp).clip(RoundedCornerShape(15.dp)).background(accent.copy(alpha = .16f)).border(1.dp, accent.copy(alpha = .3f), RoundedCornerShape(15.dp)),
            contentAlignment = Alignment.Center
        ) { Icon(icon, label, tint = accent, modifier = Modifier.size(20.dp)) }
        Spacer(Modifier.height(3.dp))
        Text(label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun PdfFirstPage(uri: Uri) {
    val context = LocalContext.current
    var fullPreview by remember(uri) { mutableStateOf(false) }
    val preview by produceState<Bitmap?>(null, uri) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.openFileDescriptor(uri, "r")!!.use { descriptor ->
                    PdfRenderer(descriptor).use { renderer ->
                        renderer.openPage(0).use { page ->
                            val bitmap = Bitmap.createBitmap(480, (480f * page.height / page.width).toInt(), Bitmap.Config.ARGB_8888)
                            bitmap.eraseColor(android.graphics.Color.WHITE)
                            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            bitmap
                        }
                    }
                }
            }.getOrNull()
        }
    }
    preview?.let { bitmap -> androidx.compose.foundation.Image(bitmap.asImageBitmap(), "PDF first page preview", Modifier.fillMaxWidth().heightIn(max = 220.dp).clip(RoundedCornerShape(12.dp)).clickable { fullPreview = true }, contentScale = ContentScale.Fit) }
    if(fullPreview) Dialog(onDismissRequest={fullPreview=false},properties=DialogProperties(usePlatformDefaultWidth=false)) { Box(Modifier.fillMaxSize().background(Color.Black),contentAlignment=Alignment.Center){ preview?.let{androidx.compose.foundation.Image(it.asImageBitmap(),"PDF full preview",Modifier.fillMaxSize().padding(12.dp),contentScale=ContentScale.Fit)};IconButton(onClick={fullPreview=false},modifier=Modifier.align(Alignment.TopEnd).padding(14.dp).background(Color.Black.copy(.5f),CircleShape)){Icon(Icons.Default.Close,"Close",tint=Color.White)} } }
}

@Composable
private fun InlineChatVideo(url: String, name: String) {
    val context = LocalContext.current
    var playing by remember(url) { mutableStateOf(false) }
    var fullscreen by remember(url) { mutableStateOf(false) }
    fun saveVideo() {
        if (!url.startsWith("http")) return
        val safe = name.ifBlank { "convo_video_${System.currentTimeMillis()}.mp4" }.replace(Regex("[\\/:*?\"<>|]"), "_")
        val request = DownloadManager.Request(Uri.parse(url)).setTitle(safe).setMimeType("video/*").setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED).setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "Convo_$safe")
        (context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(request)
        Toast.makeText(context, "Video is saving to Downloads", Toast.LENGTH_LONG).show()
    }
    Box(Modifier.fillMaxWidth().height(230.dp).clip(RoundedCornerShape(18.dp)).background(Color.Black), contentAlignment = Alignment.Center) {
        AndroidView(factory = { ctx -> android.widget.VideoView(ctx).apply { val controls=android.widget.MediaController(ctx);controls.setAnchorView(this);setMediaController(controls);setVideoURI(Uri.parse(url));setOnPreparedListener { if(playing)start() };setOnCompletionListener{playing=false} } }, update = { if(playing&&!it.isPlaying)it.start() else if(!playing&&it.isPlaying)it.pause() }, modifier=Modifier.fillMaxSize())
        if (!playing) FilledIconButton(onClick={playing=true},modifier=Modifier.size(58.dp)){Icon(Icons.Default.PlayArrow,"Play video",Modifier.size(32.dp))}
        Row(Modifier.align(Alignment.TopEnd).padding(7.dp),horizontalArrangement=Arrangement.spacedBy(5.dp)) {
            IconButton(onClick={fullscreen=true},modifier=Modifier.background(Color.Black.copy(.55f),CircleShape)){Icon(Icons.Default.Fullscreen,"Full screen",tint=Color.White)}
            IconButton(onClick=::saveVideo,modifier=Modifier.background(Color.Black.copy(.55f),CircleShape)){Icon(Icons.Default.Download,"Save video",tint=Color.White)}
        }
        Text(name,color=Color.White,fontSize=10.sp,maxLines=1,overflow=TextOverflow.Ellipsis,modifier=Modifier.align(Alignment.BottomStart).background(Color.Black.copy(.55f)).padding(7.dp))
    }
    if(fullscreen) Dialog(onDismissRequest={fullscreen=false},properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            AndroidView(factory={ctx->android.widget.VideoView(ctx).apply{val controls=android.widget.MediaController(ctx);controls.setAnchorView(this);setMediaController(controls);setVideoURI(Uri.parse(url));setOnPreparedListener{start()}}},modifier=Modifier.fillMaxSize())
            IconButton(onClick={fullscreen=false},modifier=Modifier.align(Alignment.TopEnd).windowInsetsPadding(WindowInsets.statusBars).padding(14.dp).background(Color.Black.copy(.5f),CircleShape)){Icon(Icons.Default.Close,"Close",tint=Color.White)}
            IconButton(onClick=::saveVideo,modifier=Modifier.align(Alignment.BottomEnd).windowInsetsPadding(WindowInsets.navigationBars).padding(18.dp).background(MaterialTheme.colorScheme.primary,CircleShape)){Icon(Icons.Default.Download,"Save",tint=MaterialTheme.colorScheme.onPrimary)}
        }
    }
}

@Composable
private fun GenericFileBubble(message: Message, onConsumed: () -> Unit, accent: Color = MaterialTheme.colorScheme.primary, contentColor: Color = MaterialTheme.colorScheme.onSurface, autoSaveAllowed: Boolean = true) {
    val context = LocalContext.current
    val mime = message.fileMimeType ?: "application/octet-stream"
    val name = message.fileName ?: "Attachment"
    if (mime.startsWith("video/")) {
        InlineChatVideo(message.fileUrl.orEmpty(), name)
        return
    }
    if (mime.startsWith("audio/")) {
        VoicePlayerBubble(message.remoteFileUrl ?: message.fileUrl.orEmpty(), 0, onPlaybackStarted = onConsumed, accent = accent, contentColor = contentColor, title = name)
        return
    }
    var downloadId by remember(message.messageId) { mutableLongStateOf(ReceivedFiles.downloadIdFor(context, message.messageId)) }
    var progress by remember(message.messageId) { mutableIntStateOf(0) }
    var localUri by remember(message.messageId) { mutableStateOf<Uri?>(null) }
    var showPdf by remember(message.messageId) { mutableStateOf(false) }
    var showText by remember(message.messageId) { mutableStateOf(false) }
    var showUniversal by remember(message.messageId) { mutableStateOf(false) }
    val receivedByMe = remember(message.senderId) { message.senderId != FirebaseAuthSafe.currentUserUid() }
    // WhatsApp-style: received files save themselves into Downloads/Convo Chat/<type>.
    LaunchedEffect(message.messageId, autoSaveAllowed) {
        if (autoSaveAllowed && receivedByMe && downloadId <= 0L) {
            val source = message.remoteFileUrl ?: message.fileUrl
            val id = ReceivedFiles.autoSave(context, message.messageId, source, name, mime)
            if (id > 0) downloadId = id
        }
    }
    LaunchedEffect(downloadId) {
        if (downloadId <= 0) return@LaunchedEffect
        val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        while (localUri == null) {
            manager.query(DownloadManager.Query().setFilterById(downloadId)).use { cursor ->
                if (!cursor.moveToFirst()) { downloadId = 0L; return@LaunchedEffect }
                run {
                    val total = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                    val done = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                    if (total > 0) progress = (done * 100 / total).toInt()
                    when (cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))) {
                        DownloadManager.STATUS_SUCCESSFUL -> { localUri = manager.getUriForDownloadedFile(downloadId) ?: return@LaunchedEffect; onConsumed() }
                        DownloadManager.STATUS_FAILED -> return@LaunchedEffect
                    }
                }
            }
            delay(500)
        }
    }
    val isPdf = mime == "application/pdf"
    val isApk = name.endsWith(".apk", true)
    val extension = name.substringAfterLast('.', "").uppercase().take(4).ifBlank { mime.substringAfter('/').uppercase().take(4) }
    val tileColors = when {
        isPdf -> listOf(Color(0xFFFF6B6B), Color(0xFFD7263D))
        isApk -> listOf(Color(0xFF7BE495), Color(0xFF2EAD5B))
        mime.contains("zip") || mime.contains("rar") || mime.contains("7z") -> listOf(Color(0xFFFFC371), Color(0xFFFF8C42))
        mime.contains("sheet") || mime.contains("excel") || name.endsWith(".csv", true) -> listOf(Color(0xFF5EE7A0), Color(0xFF1E9E61))
        mime.contains("word") || mime.contains("document") -> listOf(Color(0xFF6CB4FF), Color(0xFF2B6BE0))
        else -> listOf(accent, accent.copy(alpha = .7f))
    }
    val sizeLabel = message.fileSize?.takeIf { it > 0 }?.let { bytes ->
        when {
            bytes >= 1_048_576L -> "%.1f MB".format(bytes / 1_048_576f)
            bytes >= 1024L -> "${bytes / 1024} KB"
            else -> "$bytes B"
        }
    }
    val onAccent = if (accent.luminance() > .6f) Color(0xFF1B1530) else Color.White
    Column(
        Modifier
            .widthIn(min = 220.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(contentColor.copy(alpha = .08f))
            .border(1.dp, accent.copy(alpha = .28f), RoundedCornerShape(18.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        if (isPdf && localUri != null) PdfFirstPage(localUri!!)
        if (showPdf && localUri != null) PdfViewerDialog(localUri!!, name) { showPdf = false }
        if (showText && localUri != null) TextFileViewerDialog(localUri!!, name, mime) { showText = false }
        if (showUniversal && localUri != null) UniversalFileViewerDialog(localUri!!, name, mime) { showUniversal = false }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(46.dp).clip(RoundedCornerShape(14.dp)).background(Brush.linearGradient(tileColors)),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(if (isPdf) Icons.Default.PictureAsPdf else if (isApk) Icons.Default.Android else Icons.Default.Description, null, tint = Color.White, modifier = Modifier.size(20.dp))
                    Text(extension, color = Color.White, fontSize = 8.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                }
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(name, color = contentColor, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    listOfNotNull(sizeLabel, if (isPdf) "PDF · preview after download" else extension.ifBlank { "File" }).joinToString(" · "),
                    color = contentColor.copy(alpha = .68f), fontSize = 10.sp
                )
            }
        }
        if (downloadId > 0 && localUri == null) {
            LinearProgressIndicator(progress = { progress / 100f }, color = accent, trackColor = contentColor.copy(alpha = .15f), modifier = Modifier.fillMaxWidth().clip(CircleShape))
            Text("Saving to Downloads/${ReceivedFiles.APP_FOLDER}/${ReceivedFiles.folderFor(mime, name)} · $progress%", color = contentColor.copy(alpha = .75f), fontSize = 10.sp)
        } else {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(40.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Brush.horizontalGradient(listOf(accent, androidx.compose.ui.graphics.lerp(accent, Color(0xFF3D7BFF), .45f))))
                    .clickable {
                        localUri?.let { uri ->
                            when {
                                isPdf -> showPdf = true
                                isTextLikeFile(mime, name) -> showText = true
                                isInAppPreviewable(mime, name) -> showUniversal = true
                                else -> ReceivedFiles.openExternally(context, uri, mime)
                            }
                        } ?: run {
                            val source = message.remoteFileUrl ?: message.fileUrl
                            if (source?.startsWith("http") == true) {
                                downloadId = ReceivedFiles.enqueue(context, message.messageId, source, name, mime)
                                if (downloadId <= 0L) Toast.makeText(context, "Download could not start", Toast.LENGTH_SHORT).show()
                            } else if (source != null && (source.startsWith("content://") || source.startsWith("file://"))) {
                                val uri = Uri.parse(source)
                                when {
                                    isPdf -> { localUri = uri; showPdf = true }
                                    isTextLikeFile(mime, name) -> { localUri = uri; showText = true }
                                    isInAppPreviewable(mime, name) -> { localUri = uri; showUniversal = true }
                                    else -> ReceivedFiles.openExternally(context, uri, mime)
                                }
                            } else {
                                Toast.makeText(context, "This file is already on your phone", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(if (localUri == null) Icons.Default.Download else Icons.Default.OpenInNew, null, tint = onAccent, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (localUri == null) "Download / Save" else if (isPdf) "Read PDF" else "Open file", color = onAccent, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
        }
    }
}

private fun formatLastSeen(lastActive: Long): String {
    if (lastActive <= 0L) return "Offline"
    return "Last seen " + SmartTime.ago(lastActive)
}

@Composable
internal fun FullScreenChatImage(imageUrl: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var scale by remember { mutableFloatStateOf(1f) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            AsyncImage(
                model = imageUrl, contentDescription = "Full screen image", contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().pointerInput(imageUrl) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        scale = (scale * zoom).coerceIn(1f, 5f)
                        offsetX += pan.x; offsetY += pan.y
                    }
                }.graphicsLayer(scaleX = scale, scaleY = scale, translationX = offsetX, translationY = offsetY)
            )
            Row(Modifier.align(Alignment.TopEnd).windowInsetsPadding(WindowInsets.statusBars).padding(14.dp)) {
                IconButton(
                    onClick = {
                        if (imageUrl.startsWith("http")) {
                            val request = DownloadManager.Request(Uri.parse(imageUrl))
                                .setTitle("Convo Chat image")
                                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "Convo Chat_${System.currentTimeMillis()}.jpg")
                            (context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(request)
                            Toast.makeText(context, "Download started", Toast.LENGTH_SHORT).show()
                        } else Toast.makeText(context, "Image is already saved on this device", Toast.LENGTH_SHORT).show()
                    }, modifier = Modifier.background(Color.Black.copy(alpha = .45f), CircleShape)
                ) { Icon(Icons.Default.Download, "Download", tint = Color.White) }
                Spacer(Modifier.width(8.dp))
                IconButton(onClick = onDismiss, modifier = Modifier.background(Color.Black.copy(alpha = .45f), CircleShape)) {
                    Icon(Icons.Default.Close, "Close", tint = Color.White)
                }
            }
            Text(tr("Pinch to zoom • drag to move"), color = Color.White.copy(alpha = .65f), modifier = Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.navigationBars).padding(18.dp))
        }
    }
}

@Composable
internal fun LinkPreviewCard(url: String, color: Color) {
    RichLinkPreviewCard(url = url, contentColor = color, compact = false)
}

/** True for short messages made only of emoji (shown large, without a bubble feel). */
internal fun isEmojiOnlyMessage(text: String): Boolean {
    val trimmed = text.trim()
    if (trimmed.isEmpty() || trimmed.length > 16) return false
    var i = 0
    var count = 0
    while (i < trimmed.length) {
        val cp = trimmed.codePointAt(i)
        val type = Character.getType(cp)
        val isEmojiLike = type == Character.OTHER_SYMBOL.toInt() || type == Character.SURROGATE.toInt() ||
            cp == 0x200D || cp == 0xFE0F || cp in 0x1F3FB..0x1F3FF || cp in 0x2600..0x27BF || cp == 0x2764
        if (!isEmojiLike && !Character.isWhitespace(cp)) return false
        if (type == Character.OTHER_SYMBOL.toInt()) count++
        i += Character.charCount(cp)
    }
    return count in 1..3
}
