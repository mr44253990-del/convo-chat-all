package com.ebchat

import android.os.Bundle
import android.os.Build
import android.app.PictureInPictureParams
import android.util.Rational
import android.provider.Settings
import android.os.Handler
import android.os.Looper
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.core.tween
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.compose.ui.platform.LocalContext
import com.ebchat.ui.AuthScreen
import com.ebchat.ui.AssistantScreen
import com.ebchat.ui.ChatScreen
import com.ebchat.call.CallEngine
import com.ebchat.call.CallMiniOverlay
import com.ebchat.call.GroupCallScreenV7Host
import com.ebchat.call.GroupCallEngine
import com.ebchat.ui.ChatViewModel
import com.ebchat.ui.CallHistory
import com.ebchat.ui.HomeScreen
import com.ebchat.ui.IncomingShareHub
import com.ebchat.ui.GroupChatScreen
import com.ebchat.ui.OnboardingScreen
import com.ebchat.ui.PostComposerScreen
import com.ebchat.ui.PostDetailScreen
import com.ebchat.ui.PremiumScreen
import com.ebchat.ui.SplashScreen
import com.ebchat.ui.UserProfileScreen
import com.ebchat.ui.QrContactScreen
import com.ebchat.ui.isOnboardingCompleted
import com.ebchat.ui.theme.MyApplicationTheme
import com.ebchat.ui.theme.PremiumBackground
import com.ebchat.video.VideoPlayerManager
import com.ebchat.security.AppLockManager
import com.ebchat.security.AppLockScreen
import com.ebchat.security.PrivacyPreferences
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.firestore.FirebaseFirestore
import com.ebchat.data.User
import com.ebchat.data.IncomingSharePayload
import coil.Coil
import coil.ImageLoader
import coil.disk.DiskCache
import coil.memory.MemoryCache
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import androidx.lifecycle.lifecycleScope

@androidx.media3.common.util.UnstableApi
class MainActivity : FragmentActivity() {

    private fun callIsActive(): Boolean =
        CallEngine.state.value.status !in listOf("idle", "ended", "declined", "missed", "failed")

    /** Locking the phone during a 1:1 call brings the full call screen above the lock screen. */
    private val screenOffReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF && callIsActive() && !com.ebchat.call.IncomingCallActivity.alive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                setShowWhenLocked(true)
                setTurnScreenOn(true)
                pendingOpenCall.value = true
            }
        }
    }

    /** Leaving the call screen while the keyguard is up must not expose the app over the lock screen. */
    private fun leaveCallScreen(navigateBack: () -> Unit) {
        val keyguard = getSystemService(KEYGUARD_SERVICE) as? android.app.KeyguardManager
        if (keyguard?.isKeyguardLocked == true && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            keyguard.requestDismissKeyguard(this, object : android.app.KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() { navigateBack() }
            })
        } else navigateBack()
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(screenOffReceiver) }
        super.onDestroy()
    }

    /** True only while a 1:1 or group VIDEO call is live: the only case that may use Picture-in-Picture. */
    private fun liveVideoCall(): Boolean {
        val p = CallEngine.state.value
        val privateActive = p.status !in listOf("idle", "ended", "declined", "missed", "failed")
        if (privateActive) return p.video
        val g = GroupCallEngine.state.value
        return g.status !in listOf("idle", "ended", "failed") && g.video
    }

    private fun minimizeActiveCall() {
        val privateActive = CallEngine.state.value.status !in listOf("idle", "ended", "declined", "missed", "failed")
        // Audio calls never use PiP: they keep running with the in-app bubble / ongoing notification.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && liveVideoCall()) {
            if (privateActive) pendingOpenCall.value = true
            runCatching {
                enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational(9, 16)).build())
                watchCallEndWhileInPip()
            }.onFailure { onBackPressedDispatcher.onBackPressed() }
        } else {
            onBackPressedDispatcher.onBackPressed()
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        com.ebchat.call.CallPipState.set(isInPictureInPictureMode)
        // Closed / expanded while the call already ended: never leave a frozen frame behind.
        if (!isInPictureInPictureMode) pipCallWatcher?.cancel()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Only a CONNECTED video call auto-enters PiP. Ringing calls, audio calls and in-app
        // activity switches (pickers, the incoming-call screen) never do.
        val connected = CallEngine.state.value.status in listOf("connected", "reconnecting") || GroupCallEngine.state.value.status in listOf("connected", "active", "reconnecting")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !isInPictureInPictureMode && connected && liveVideoCall()) {
            minimizeActiveCall()
        }
    }

    private var pipCallWatcher: kotlinx.coroutines.Job? = null

    /** When the call ends (either side hangs up) while in PiP, close the PiP window instead of freezing it. */
    private fun watchCallEndWhileInPip() {
        pipCallWatcher?.cancel()
        pipCallWatcher = lifecycleScope.launch {
            kotlinx.coroutines.flow.combine(CallEngine.state, GroupCallEngine.state) { p, g ->
                p.status in listOf("idle", "ended", "declined", "missed", "failed") && g.status in listOf("idle", "ended", "failed")
            }.collect { over ->
                if (over && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && isInPictureInPictureMode) {
                    kotlinx.coroutines.delay(600)
                    com.ebchat.call.CallPipState.set(false)
                    moveTaskToBack(true)
                }
            }
        }
    }

    private val viewModel: ChatViewModel by viewModels()
    private val pendingChatSenderId = MutableStateFlow<String?>(null)
    private val pendingPostId = MutableStateFlow<String?>(null)
    private val incomingShare = MutableStateFlow<IncomingSharePayload?>(null)
    private val pendingProfileUid = MutableStateFlow<String?>(null)
    private val pendingGroupRoomId = MutableStateFlow<String?>(null)
    private val pendingOpenCall = MutableStateFlow(false)
    private val pendingGroupId = MutableStateFlow<String?>(null)
    private val pendingGroupName = MutableStateFlow<String?>(null)
    private val pendingGroupMembers = MutableStateFlow<List<String>>(emptyList())
    private val pendingGroupVideo = MutableStateFlow(false)
    private val presenceHandler = Handler(Looper.getMainLooper())
    private val presenceHeartbeat = object : Runnable {
        override fun run() {
            writePresence(active = true, foreground = true)
            viewModel.syncPresenceToWorker(active = true, foreground = true)
            presenceHandler.postDelayed(this, 5 * 60 * 1000L)
        }
    }

    private fun writePresence(active: Boolean, foreground: Boolean) {
        val uid = com.ebchat.ui.FirebaseAuthSafe.currentUserUid() ?: return
        val now = System.currentTimeMillis()
        FirebaseDatabase.getInstance().getReference("status").child(uid).updateChildren(
            mapOf(
                "isOnline" to active,
                "lastActive" to now,
                "onlineUntil" to if (active) now + com.ebchat.service.PRESENCE_LEASE_MS else 0L,
                "offlineSince" to if (active) 0L else now,
                "foreground" to foreground,
                "onlineSource" to if (active) "heartbeat" else "background"
            )
        )
    }

    private fun startPresenceHeartbeat() {
        presenceHandler.removeCallbacks(presenceHeartbeat)
        writePresence(active = true, foreground = true)
        viewModel.syncPresenceToWorker(active = true, foreground = true)
        presenceHandler.postDelayed(presenceHeartbeat, 5 * 60 * 1000L)
    }

    private fun stopPresenceHeartbeat() {
        // Mark the activity as background but keep a short lease. The Worker/FCM
        // probe can renew this lease every five minutes; if the device is not
        // reachable, RTDB lease expiry and onDisconnect transition it offline.
        presenceHandler.removeCallbacks(presenceHeartbeat)
        writePresence(active = true, foreground = false)
        viewModel.syncPresenceToWorker(active = true, foreground = false)
    }

    private val pendingGroupChatId = MutableStateFlow<String?>(null)
    private val pendingActivityCenter = MutableStateFlow(false)

    /** A push for another saved account on this device: switch first, then open the chat / call. */
    data class SwitchAccountRequest(val accountUid: String, val openChatWith: String? = null, val callIntent: Intent? = null)
    private val pendingSwitchAccount = MutableStateFlow<SwitchAccountRequest?>(null)

    /** Reads a notification tap (or launcher start) and queues the screen that should open. */
    private fun captureNotificationTap(intent: Intent?) {
        intent ?: return
        val senderId = intent.getStringExtra("senderId")?.takeIf { it.isNotBlank() }
        val type = intent.getStringExtra("notificationType")
        val targetId = intent.getStringExtra("targetId")?.takeIf { it.isNotBlank() }
        val switchUid = intent.getStringExtra("switchAccountUid")?.takeIf { it.isNotBlank() }
        if (switchUid != null) {
            val callIntent = if (intent.getBooleanExtra("switchForCall", false)) {
                val group = intent.getBooleanExtra("switchGroupCall", false)
                Intent(this, if (group) com.ebchat.call.IncomingGroupCallActivity::class.java else com.ebchat.call.IncomingCallActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    intent.extras?.let { putExtras(it) }
                    removeExtra("switchAccountUid")
                }
            } else null
            pendingSwitchAccount.value = SwitchAccountRequest(switchUid, senderId.takeIf { callIntent == null && (type == null || type == "message") }, callIntent)
            runCatching { (getSystemService(NOTIFICATION_SERVICE) as android.app.NotificationManager).cancel(intent.getIntExtra("switchNotificationId", -1)) }
            // Consume it: a rotation / activity re-creation must not switch accounts again.
            intent.removeExtra("switchAccountUid")
            return
        }
        when {
            type == null && senderId != null -> pendingChatSenderId.value = senderId
            type == "message" || type == "online_alert" -> if (senderId != null) pendingChatSenderId.value = senderId
            type == "group_message" && targetId != null -> pendingGroupChatId.value = targetId
            type != null -> pendingActivityCenter.value = true
        }
    }

    private fun captureDeepLink(intent: Intent?) {
        val data = intent?.data
        pendingPostId.value = data?.takeIf { it.host == "post" || it.path?.startsWith("/post/") == true }?.pathSegments?.lastOrNull()
        pendingProfileUid.value = data?.takeIf { uri ->
            (uri.scheme.equals("convochat", true) && uri.host.equals("profile", true)) ||
                (uri.pathSegments.any { it.equals("profile", true) } && uri.getQueryParameter("uid") != null)
        }?.getQueryParameter("uid")?.takeIf { it.isNotBlank() }
    }

    private fun captureActiveGroupCall(intent: Intent?) {
        if (intent?.action == "com.ebchat.OPEN_ACTIVE_CALL") { pendingOpenCall.value = true; return }
        if (intent?.action != "com.ebchat.OPEN_ACTIVE_GROUP_CALL") return
        pendingGroupRoomId.value = intent.getStringExtra("roomId")?.takeIf { it.isNotBlank() }
        pendingGroupId.value = intent.getStringExtra("groupId").orEmpty()
        pendingGroupName.value = intent.getStringExtra("groupName").orEmpty()
        pendingGroupMembers.value = intent.getStringArrayListExtra("memberIds").orEmpty()
        pendingGroupVideo.value = intent.getBooleanExtra("videoCall", false)
    }
    @Suppress("DEPRECATION") private fun captureSharedContent(intent:Intent?){
        if(intent?.action!=Intent.ACTION_SEND&&intent?.action!=Intent.ACTION_SEND_MULTIPLE)return
        val uris:List<android.net.Uri> = if(intent.action==Intent.ACTION_SEND_MULTIPLE)intent.getParcelableArrayListExtra<android.net.Uri>(Intent.EXTRA_STREAM).orEmpty() else listOfNotNull(intent.getParcelableExtra(Intent.EXTRA_STREAM) as? android.net.Uri)
        val text=intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty();if(text.isNotBlank()||uris.isNotEmpty())incomingShare.value=IncomingSharePayload(text,uris,intent.type?:"application/octet-stream")
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        captureNotificationTap(intent)
        com.ebchat.ui.ProTools.handleAction(intent.getStringExtra("convoAction"))
        captureDeepLink(intent); captureActiveGroupCall(intent); captureSharedContent(intent)
    }

    override fun onStart() {
        super.onStart()
        com.ebchat.service.ActiveChatState.appVisible = true
        startPresenceHeartbeat()
    }

    override fun onStop() {
        com.ebchat.service.ActiveChatState.appVisible = false
        stopPresenceHeartbeat()
        // Keep the uninstall-surviving encrypted text mirror current whenever the
        // activity leaves the foreground. Media payloads are excluded by the manager.
        viewModel.exportTextBackup()
        VideoPlayerManager.pause()
        AppLockManager.lock(this)
        com.ebchat.ui.ChatLockSession.relockAll()
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        com.ebchat.ui.CrashGuard.install(this)
        installSplashScreen()
        super.onCreate(savedInstanceState)
        captureNotificationTap(intent)
        com.ebchat.ui.ProTools.handleAction(intent?.getStringExtra("convoAction"))
        com.ebchat.ui.CallHistory.ensureStarted(this)
        com.ebchat.ui.ProShortcuts.publish(this)
        // v7: warm the WebRTC stack at app start so 1:1 and group calls connect
        // faster when the user taps call (CallEngine/GroupCallEngine.warmUp are
        // cheap no-ops when the stack is already initialised).
        runCatching { com.ebchat.call.CallEngine.warmUp(applicationContext) }
        runCatching { com.ebchat.call.GroupCallEngine.warmUp(applicationContext) }
        captureDeepLink(intent); captureActiveGroupCall(intent); captureSharedContent(intent)
        AppLockManager.initialize(this)
        PrivacyPreferences.initialize(this)
        androidx.core.content.ContextCompat.registerReceiver(this, screenOffReceiver, android.content.IntentFilter(Intent.ACTION_SCREEN_OFF), androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
        enableEdgeToEdge()

        // Configure standard Coil cache so images (like profile pics) are cached aggressively offline.
        // v7.1 Phase F (§8.3, plan §1.5): guarded — if the custom loader ever fails
        // to build, the app keeps the default loader instead of crashing on launch.
        runCatching {
            val imageLoader = ImageLoader.Builder(this)
                // v5.5: animated GIF and animated WebP play everywhere (chats, posts, stories).
                .components {
                    if (Build.VERSION.SDK_INT >= 28) add(coil.decode.ImageDecoderDecoder.Factory()) else add(coil.decode.GifDecoder.Factory())
                }
                .memoryCache {
                    MemoryCache.Builder(this)
                        // Avoid letting image cache consume a quarter of RAM on
                        // entry-level devices while keeping recent avatars warm.
                        .maxSizePercent(0.15)
                        .build()
                }
                .diskCache {
                    DiskCache.Builder()
                        .directory(this.cacheDir.resolve("image_cache"))
                        .maxSizePercent(0.10) // Use up to 10% of disk space for images
                        .build()
                }
                .respectCacheHeaders(false) // Force caching regardless of server headers so offline mode works perfectly
                .crossfade(true)
                .build()
            Coil.setImageLoader(imageLoader)
        }.onFailure { android.util.Log.w("MainActivity", "Custom Coil loader failed, using default: ${it.javaClass.simpleName}") }

        // Phase F (§8.3): cold-start timing is logged, never claimed.
        com.ebchat.StartupTimer.log("onCreate before setContent")
        setContent {
            LaunchedEffect(Unit) { com.ebchat.StartupTimer.log("first composition") }
            val currentTheme by viewModel.themeState.collectAsState()
            // Design switch: "new" = dark liquid glass on every screen, "classic" = the user's own theme.
            val designChoice by com.ebchat.ui.DesignStyle.choice.collectAsState()
            val designDefault by com.ebchat.ui.DesignStyle.adminDefault.collectAsState()
            val designConfig by viewModel.flagshipConfig.collectAsState()
            LaunchedEffect(Unit) { com.ebchat.ui.DesignStyle.load(this@MainActivity) }
            LaunchedEffect(designConfig.defaultDesignStyle) { com.ebchat.ui.DesignStyle.setAdminDefault(designConfig.defaultDesignStyle) }
            LaunchedEffect(designConfig.deleteDeliveredMedia) { com.ebchat.data.LocalImageStore.deleteAfterDelivery.value = designConfig.deleteDeliveredMedia }
            val newDesign = com.ebchat.ui.DesignStyle.isNew(designChoice, designDefault)

            MyApplicationTheme(themeType = if (newDesign) "dark liquid glass" else currentTheme) {
                val appLocked by AppLockManager.locked.collectAsState()
                if (appLocked) {
                    AppLockScreen(this@MainActivity)
                } else {
                val navController = rememberNavController()
                val openCallRequest by pendingOpenCall.collectAsState()
                val pendingSenderId by pendingChatSenderId.collectAsState()
                val linkedPostId by pendingPostId.collectAsState()
                val sharedContent by incomingShare.collectAsState()
                val linkedProfileUid by pendingProfileUid.collectAsState()
                val activeGroupRoomId by pendingGroupRoomId.collectAsState()
                val activeGroupId by pendingGroupId.collectAsState()
                val activeGroupName by pendingGroupName.collectAsState()
                val activeGroupMembers by pendingGroupMembers.collectAsState()
                val activeGroupVideo by pendingGroupVideo.collectAsState()
                val knownUsers by viewModel.usersState.collectAsState()
                val currentUser by viewModel.currentUserState.collectAsState()
                val knownPosts by viewModel.postsState.collectAsState()
                var linkedPost by remember { mutableStateOf<com.ebchat.data.Post?>(null) }
                val activeRecipient by viewModel.activeRecipientUser.collectAsState()
                val liveActiveGroup by viewModel.activeGroup.collectAsState()
                // The group chat clears the view-model's active group when it leaves the screen
                // (opening the call screen, a profile, …). Screens that still need the group — the
                // call screen above all — used to get "no group" and showed an empty black/white
                // page. Remember the last opened group here so it is always available.
                var lastOpenedGroup by remember { mutableStateOf<com.ebchat.data.Group?>(null) }
                LaunchedEffect(liveActiveGroup) { liveActiveGroup?.let { lastOpenedGroup = it } }
                val activeGroup = liveActiveGroup ?: lastOpenedGroup
                val selectedProfile by viewModel.selectedProfile.collectAsState()
                var requestedGroupCallVideo by remember { mutableStateOf(false) }
                /** Room to join when the group-call screen opens; null starts a brand-new call. */
                var groupCallJoinRoomId by remember { mutableStateOf<String?>(null) }
                var showCallParticipantPicker by remember { mutableStateOf(false) }
                val callState by CallEngine.state.collectAsState()
                val groupCallState by GroupCallEngine.state.collectAsState()
                val context = LocalContext.current
                LaunchedEffect(currentUser?.uid) {
                    if (!currentUser?.uid.isNullOrBlank()) CallHistory.ensureStarted(context)
                }
                LaunchedEffect(currentUser?.name, currentUser?.profileImageUrl) {
                    GroupCallEngine.localName = currentUser?.name.orEmpty()
                    GroupCallEngine.localImage = currentUser?.profileImageUrl.orEmpty()
                }
                var splashFinished by remember { mutableStateOf(false) }
                var pendingMfaStatus by remember { mutableStateOf<com.ebchat.ui.MfaStatus?>(null) }
                var showOverlayPermissionPrompt by remember { mutableStateOf(false) }
                var overlayPromptShownThisSession by remember { mutableStateOf(false) }
                LaunchedEffect(splashFinished, currentUser?.uid, callState.status, groupCallState.status) {
                    val activeCall = callState.status !in listOf("idle", "ended", "declined", "missed", "failed") ||
                        groupCallState.status !in listOf("idle", "ended", "failed")
                    if (!overlayPromptShownThisSession && splashFinished && currentUser != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(context) && activeCall) {
                        overlayPromptShownThisSession = true
                        showOverlayPermissionPrompt = true
                    }
                }

                // Check starting destination depending on whether onboarding has been completed and if a user is already signed in
                val destinationAfterSplash = remember {
                    try {
                        com.ebchat.ui.AppLanguage.load(context)
                        if (!com.ebchat.ui.AppLanguage.hasChosen(context)) {
                            "language"
                        } else if (!isOnboardingCompleted(context)) {
                            "onboarding"
                        } else if (com.ebchat.ui.FirebaseAuthSafe.isSignedIn()) {
                            "session_gate"
                        } else {
                            "auth"
                        }
                    } catch (e: Exception) {
                        "auth"
                    }
                }

                // Deep links and notification taps are only executed once the user is really inside
                // the app (past splash / sign-in / 2FA). Navigating earlier used to be undone by the
                // splash "popUpTo", which dropped the user on Home instead of the chat or profile.
                val navEntryForLinks by navController.currentBackStackEntryAsState()
                val routeForLinks = navEntryForLinks?.destination?.route
                val appReady = splashFinished && (currentUser != null || com.ebchat.ui.FirebaseAuthSafe.isSignedIn()) &&
                    routeForLinks != null && routeForLinks !in setOf("splash", "language", "onboarding", "auth", "session_gate", "mfa", "permissions")
                val knownGroups by viewModel.groupsState.collectAsState()
                val pendingGroupChat by pendingGroupChatId.collectAsState()
                val pendingActivity by pendingActivityCenter.collectAsState()
                val pendingSwitch by pendingSwitchAccount.collectAsState()

                LaunchedEffect(pendingSenderId, appReady) {
                    val senderId = pendingSenderId ?: return@LaunchedEffect
                    if (!appReady) return@LaunchedEffect
                    val open: (User) -> Unit = { sender ->
                        viewModel.selectRecipient(sender)
                        if (navController.currentBackStackEntry?.destination?.route == "chat") navController.popBackStack()
                        navController.navigate("chat") { launchSingleTop = true }
                    }
                    pendingChatSenderId.value = null
                    val cached = knownUsers.find { it.uid == senderId }
                    if (cached != null) open(cached)
                    else viewModel.loadUserById(senderId) { loaded -> if (loaded != null) open(loaded) }
                }
                LaunchedEffect(pendingGroupChat, appReady, knownGroups) {
                    val groupId = pendingGroupChat ?: return@LaunchedEffect
                    if (!appReady) return@LaunchedEffect
                    val group = knownGroups.find { it.id == groupId }
                    if (group != null) {
                        pendingGroupChatId.value = null
                        viewModel.selectGroup(group)
                        navController.navigate("group_chat") { launchSingleTop = true }
                    } else {
                        // Group list not loaded yet: wait briefly, then fall back to the activity centre.
                        kotlinx.coroutines.delay(6000)
                        if (pendingGroupChatId.value == groupId) { pendingGroupChatId.value = null; viewModel.requestOpenActivityCenter() }
                    }
                }
                LaunchedEffect(pendingActivity, appReady) {
                    if (!pendingActivity || !appReady) return@LaunchedEffect
                    pendingActivityCenter.value = false
                    viewModel.requestOpenActivityCenter()
                    navController.navigate("home") { launchSingleTop = true; popUpTo("home") { inclusive = false } }
                }
                // "Switch account" notification: another saved account on this phone got a message/call.
                LaunchedEffect(pendingSwitch, splashFinished) {
                    val request = pendingSwitch ?: return@LaunchedEffect
                    if (!splashFinished) return@LaunchedEffect
                    pendingSwitchAccount.value = null
                    if (com.ebchat.ui.FirebaseAuthSafe.currentUserUid() == request.accountUid) {
                        request.openChatWith?.let { pendingChatSenderId.value = it }
                        return@LaunchedEffect
                    }
                    viewModel.switchToRememberedAccount(request.accountUid) { ok ->
                        if (ok) {
                            Toast.makeText(this@MainActivity, "Switched account", Toast.LENGTH_SHORT).show()
                            // Through the session gate, so an account with two-step verification is still checked.
                            navController.navigate("session_gate") { popUpTo(0) { inclusive = true }; launchSingleTop = true }
                            request.callIntent?.let { call -> runCatching { startActivity(call) } }
                            request.openChatWith?.let { pendingChatSenderId.value = it }
                        } else {
                            Toast.makeText(this@MainActivity, "Sign in to that account once to enable one-tap switching", Toast.LENGTH_LONG).show()
                            viewModel.logout { navController.navigate("auth") { popUpTo(0) { inclusive = true } } }
                        }
                    }
                }
                LaunchedEffect(linkedPostId, knownPosts, appReady) {
                    val id = linkedPostId ?: return@LaunchedEffect
                    if (!appReady) return@LaunchedEffect
                    knownPosts.find { it.id == id }?.let { post -> linkedPost = post; navController.navigate("post_detail") { launchSingleTop = true }; pendingPostId.value = null }
                }
                LaunchedEffect(linkedProfileUid, appReady) {
                    if (!appReady) return@LaunchedEffect
                    val uid = linkedProfileUid ?: return@LaunchedEffect
                    pendingProfileUid.value = null
                    val showProfile: (User) -> Unit = { profile ->
                        viewModel.selectProfile(profile)
                        if (navController.currentBackStackEntry?.destination?.route == "profile") navController.popBackStack()
                        navController.navigate("profile") { launchSingleTop = true }
                    }
                    val self = currentUser?.takeIf { it.uid == uid }
                    val cached = self ?: knownUsers.find { it.uid == uid }
                    if (cached != null) showProfile(cached)
                    else viewModel.loadUserById(uid) { profile ->
                        if (profile != null) showProfile(profile)
                        else Toast.makeText(this@MainActivity, "Profile not found", Toast.LENGTH_SHORT).show()
                    }
                }
                LaunchedEffect(activeGroupRoomId, appReady) {
                    // Phase F (plan §1.5 F3): guarded — without Firebase config
                    // getInstance() throws and would kill the composition.
                    if (appReady && !activeGroupRoomId.isNullOrBlank() && runCatching { FirebaseAuth.getInstance().currentUser }.getOrNull() != null) {
                        viewModel.selectGroup(com.ebchat.data.Group(
                            id = activeGroupId.orEmpty(),
                            name = activeGroupName?.ifBlank { "Convo Chat group" } ?: "Convo Chat group",
                            members = activeGroupMembers
                        ))
                        requestedGroupCallVideo = activeGroupVideo
                        // Incoming calls stay visible as a Join Call banner in the group chat.
                        // They must never auto-start the WebRTC engine or force navigation.
                        if (navController.currentBackStackEntry?.destination?.route != "group_chat") {
                            navController.navigate("group_chat") { launchSingleTop = true }
                        }
                    }
                }

                PremiumBackground(liquid = newDesign) {
                    val privacySettings by com.ebchat.security.PrivacyPreferences.settings.collectAsState()
                    val currentRoute = navController.currentBackStackEntryAsState().value?.destination?.route
                    // Screenshots/recording are blocked only while a chat or call is on screen.
                    // Screenshot blocking is user-controlled: Privacy → Screenshot protection.
                    // OFF (default) = screenshots and screen recording always work, exactly like
                    // every other messenger. ON = sensitive screens are protected. Either way the
                    // phone never gets stuck in a blocked state when leaving a chat or call.
                    val sensitiveRoutes = setOf("chat", "group_chat", "call", "group_call")
                    // While you share your screen in a call the protection is lifted, otherwise the
                    // other person would only see a black picture for chats and calls.
                    val sharingScreen = callState.screenSharing || groupCallState.screenSharing
                    LaunchedEffect(currentRoute, privacySettings.preventScreenshotOnSensitiveScreens, sharingScreen) {
                        // Phase F (§9): one ref-counted FLAG_SECURE owner — the
                        // view-once viewer and the call screen hold their own
                        // owners, so this effect can no longer clear their flag.
                        val needsProtection = !sharingScreen && privacySettings.preventScreenshotOnSensitiveScreens &&
                            currentRoute?.substringBefore('/')?.substringBefore('?') in sensitiveRoutes
                        if (needsProtection) com.ebchat.ui.ScreenshotGuard.acquire(this@MainActivity, com.ebchat.ui.ScreenshotGuard.Owner.ROUTE)
                        else com.ebchat.ui.ScreenshotGuard.release(this@MainActivity, com.ebchat.ui.ScreenshotGuard.Owner.ROUTE)
                    }
                    Box(Modifier.fillMaxSize()) {
                    NavHost(
                        navController = navController,
                        startDestination = "splash",
                        modifier = Modifier.fillMaxSize(),
                        // One motion language for every page: the new page glides in and settles,
                        // the old one eases back; going back mirrors it.
                        enterTransition = { slideInHorizontally(tween(340)) { it / 5 } + fadeIn(tween(280)) + androidx.compose.animation.scaleIn(tween(340), initialScale = .96f) },
                        exitTransition = { fadeOut(tween(200)) + androidx.compose.animation.scaleOut(tween(300), targetScale = .97f) },
                        popEnterTransition = { fadeIn(tween(260)) + androidx.compose.animation.scaleIn(tween(320), initialScale = .97f) },
                        popExitTransition = { slideOutHorizontally(tween(300)) { it / 5 } + fadeOut(tween(220)) }
                    ) {
                        composable("splash") {
                            // The session/2FA check runs inside the splash animation, so a signed-in
                            // user goes splash → Home directly (no second "securing" screen).
                            var gateStatus by remember { mutableStateOf<com.ebchat.ui.MfaStatus?>(null) }
                            val gated = destinationAfterSplash == "session_gate"
                            SplashScreen(
                                work = if (gated) ({ gateStatus = kotlinx.coroutines.withTimeoutOrNull(9000) { com.ebchat.ui.MfaClient.precheck(context) } }) else null
                            ) {
                                splashFinished = true
                                val destination = when {
                                    !gated -> destinationAfterSplash
                                    gateStatus != null -> { pendingMfaStatus = gateStatus; "mfa" }
                                    // Existing users see the Permission Center once after this update.
                                    com.ebchat.ui.PermissionCenter.shouldShow(context) -> "permissions"
                                    else -> "home"
                                }
                                navController.navigate(destination) { popUpTo("splash") { inclusive = true } }
                            }
                        }

                        composable("language") {
                            com.ebchat.ui.LanguagePickerScreen(onDone = {
                                val dest = try {
                                    if (!isOnboardingCompleted(context)) "onboarding"
                                    else if (com.ebchat.ui.FirebaseAuthSafe.isSignedIn()) "session_gate" else "auth"
                                } catch (e: Exception) { "auth" }
                                navController.navigate(dest) { popUpTo("language") { inclusive = true } }
                            })
                        }

                        composable("onboarding") {
                            OnboardingScreen(
                                onFinished = {
                                    val dest = try {
                                        if (com.ebchat.ui.FirebaseAuthSafe.isSignedIn()) "session_gate" else "auth"
                                    } catch (e: Exception) {
                                        "auth"
                                    }
                                    navController.navigate(dest) {
                                        popUpTo("onboarding") { inclusive = true }
                                    }
                                }
                            )
                        }

                        composable("auth") {
                            AuthScreen(
                                viewModel = viewModel,
                                onAuthSuccess = {
                                    navController.navigate("session_gate") {
                                        popUpTo("auth") { inclusive = true }
                                    }
                                }
                            )
                        }

                        // Decides before Home is shown whether two-step verification is needed,
                        // so Home never flashes and is then covered by the 2FA screen.
                        composable("session_gate") {
                            com.ebchat.ui.SessionGateScreen(
                                // Fresh sign-in: the Permission Center comes first (once), then Home.
                                onHome = { navController.navigate(if (com.ebchat.ui.PermissionCenter.shouldShow(context)) "permissions" else "home") { popUpTo("session_gate") { inclusive = true } } },
                                onMfa = { status ->
                                    pendingMfaStatus = status
                                    navController.navigate("mfa") { popUpTo("session_gate") { inclusive = true } }
                                }
                            )
                        }

                        composable("mfa") {
                            val st = pendingMfaStatus
                            com.ebchat.ui.MfaGateScreen(
                                method = st?.method.orEmpty().ifBlank { "email" },
                                maskedEmail = st?.email.orEmpty().ifBlank { "your e-mail" },
                                onVerified = {
                                    viewModel.mfaVerified()
                                    navController.navigate(if (com.ebchat.ui.PermissionCenter.shouldShow(context)) "permissions" else "home") { popUpTo("mfa") { inclusive = true } }
                                },
                                onSignOut = {
                                    viewModel.logout { navController.navigate("auth") { popUpTo("mfa") { inclusive = true } } }
                                }
                            )
                        }

                        // Permission Center: once after sign-in, and any time from Settings.
                        composable("permissions") {
                            // Opened from inside the app (Settings, menu, tour) → just go back when done.
                            val cameFromSettings = navController.previousBackStackEntry != null
                            com.ebchat.ui.PermissionCenterScreen(firstRun = !cameFromSettings) {
                                if (cameFromSettings) navController.popBackStack()
                                else navController.navigate("home") { popUpTo("permissions") { inclusive = true } }
                            }
                        }

                        composable("home") {
                            HomeScreen(
                                viewModel = viewModel,
                                onUserSelected = { recipient ->
                                    viewModel.selectRecipient(recipient)
                                    navController.navigate("chat")
                                },
                                onProfileSelected = { user ->
                                    viewModel.selectProfile(user)
                                    navController.navigate("profile")
                                },
                                onPostSelected = { post ->
                                    linkedPost = post
                                    pendingPostId.value = post.id
                                },
                                onCreatePost = { navController.navigate("compose_post") },
                                onGroupSelected = { group ->
                                    viewModel.selectGroup(group)
                                    navController.navigate("group_chat")
                                },
                                onAssistant = { navController.navigate("assistant") },
                                onQrContacts = { navController.navigate("qr_contacts") },
                                onPremium = { navController.navigate("premium") },
                                onSignOut = {
                                    navController.navigate("auth") {
                                        popUpTo("home") { inclusive = true }
                                    }
                                }
                            )
                        }

                        composable("qr_contacts") {
                            QrContactScreen(
                                user = knownUsers.find { it.uid == com.ebchat.ui.FirebaseAuthSafe.currentUserUid() } ?: currentUser,
                                onBack = { navController.popBackStack() },
                                onProfileIdScanned = { uid ->
                                    val cached = knownUsers.find { it.uid == uid }
                                    if (cached != null) {
                                        viewModel.selectProfile(cached)
                                        navController.navigate("profile")
                                    } else {
                                        viewModel.loadUserById(uid) { profile ->
                                            if (profile != null) {
                                                viewModel.selectProfile(profile)
                                                navController.navigate("profile")
                                            } else {
                                                Toast.makeText(this@MainActivity, "Profile not found", Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    }
                                }
                            )
                        }


                        composable("premium") {
                            PremiumScreen(
                                viewModel = viewModel,
                                onBack = { navController.popBackStack() },
                                onChatAdmin = { admin ->
                                    viewModel.selectRecipient(admin)
                                    navController.navigate("chat")
                                }
                            )
                        }

                        composable("assistant") {
                            AssistantScreen(
                                viewModel = viewModel,
                                onBack = { navController.popBackStack() },
                                onOpenAiSettings = {
                                    viewModel.requestSettingsPage("privacy-ai")
                                    viewModel.setCurrentTab(4)
                                    navController.popBackStack("home", false)
                                },
                                onOpenUser = { user ->
                                    viewModel.selectRecipient(user)
                                    navController.navigate("chat")
                                }
                            )
                        }

                        composable("smart_hub") {
                            com.ebchat.ui.SmartHubScreen(
                                viewModel = viewModel,
                                onBack = { navController.popBackStack() },
                                onOpenUser = { user -> viewModel.selectRecipient(user); navController.navigate("chat") },
                                onOpenProfile = { user -> viewModel.selectProfile(user); navController.navigate("profile") },
                                onOpenGroup = { group -> viewModel.selectGroup(group); navController.navigate("group_chat") },
                                onOpenPost = { post -> linkedPost = post; navController.navigate("post_detail") },
                                onRoute = { route -> navController.navigate(route) { launchSingleTop = true } }
                            )
                        }

                        composable("ai_studio") {
                            com.ebchat.ui.AiStudioScreen(
                                viewModel = viewModel,
                                onBack = { navController.popBackStack() },
                                onOpenAssistant = { navController.navigate("assistant") { launchSingleTop = true } }
                            )
                        }

                        composable("whats_new") {
                            com.ebchat.ui.WhatsNewScreen(
                                onBack = { navController.popBackStack() },
                                onOpenStudio = { navController.navigate("ai_studio") { launchSingleTop = true } }
                            )
                        }

                        composable("compose_post") {
                            PostComposerScreen(
                                viewModel = viewModel,
                                onBack = { navController.popBackStack() },
                                onPublished = { navController.popBackStack() }
                            )
                        }

                        composable("post_detail") {
                            linkedPost?.let { post -> PostDetailScreen(post, viewModel, onBack = { navController.popBackStack() }, onProfile = { user -> viewModel.selectProfile(user); navController.navigate("profile") }) }
                        }

                        composable(
                            route = "profile",
                            enterTransition = { slideInHorizontally(tween(360)) { it } + fadeIn(tween(300)) },
                            exitTransition = { slideOutHorizontally(tween(300)) { -it / 4 } + fadeOut(tween(240)) },
                            popEnterTransition = { slideInHorizontally(tween(320)) { -it / 4 } + fadeIn(tween(260)) },
                            popExitTransition = { slideOutHorizontally(tween(340)) { it } + fadeOut(tween(260)) }
                        ) {
                            selectedProfile?.let { profile ->
                                UserProfileScreen(
                                    viewModel = viewModel,
                                    user = profile,
                                    onBack = { navController.popBackStack() },
                                    onMessage = {
                                        viewModel.selectRecipient(profile)
                                        navController.navigate("chat")
                                    }
                                )
                            }
                        }

                        composable("call") {
                            // v7 call screen (CallScreenV7): big video/avatar, timer + health dot,
                            // exactly 6 controls at the bottom. System Back still leaves the call
                            // running — the mini call card (CallMiniOverlay) offers the way back.
                            val callHealth by CallEngine.callHealth.collectAsState()
                            var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
                            LaunchedEffect(callState.status) {
                                while (CallEngine.state.value.status == "connected") {
                                    kotlinx.coroutines.delay(1000L)
                                    nowMs = System.currentTimeMillis()
                                }
                            }
                            val elapsedSeconds = if (callState.connectedAt > 0L && callState.status == "connected") {
                                ((nowMs - callState.connectedAt) / 1000L).coerceAtLeast(0L)
                            } else 0L
                            val callContext = LocalContext.current
                            val screenShareLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
                                androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
                            ) { result ->
                                if (result.resultCode == android.app.Activity.RESULT_OK && result.data != null) {
                                    if (!CallEngine.startScreenShare(result.data!!)) {
                                        android.widget.Toast.makeText(callContext, "Could not start screen sharing", android.widget.Toast.LENGTH_LONG).show()
                                    }
                                }
                            }
                            val videoUpgradeLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
                                androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
                            ) { granted -> if (granted) CallEngine.upgradeToVideo() }
                            com.ebchat.call.CallScreenV7(
                                state = com.ebchat.call.CallScreenV7State(
                                    callerName = callState.remoteName,
                                    callerImage = callState.remoteImage,
                                    isVideo = callState.video,
                                    isIncoming = false,
                                    status = callState.status,
                                    elapsedSeconds = elapsedSeconds,
                                    muted = callState.muted,
                                    cameraOff = callState.cameraOff,
                                    speakerOn = callState.speaker,
                                    screenSharing = callState.screenSharing,
                                    remoteCameraOff = callState.remoteCameraOff
                                ),
                                health = callHealth,
                                callbacks = com.ebchat.call.CallScreenV7Callbacks(
                                    onMute = { CallEngine.toggleMute() },
                                    onToggleCamera = { CallEngine.toggleCamera() },
                                    onToggleSpeaker = { CallEngine.toggleSpeaker() },
                                    onToggleScreenShare = {
                                        if (callState.screenSharing) CallEngine.stopScreenShare()
                                        else {
                                            val manager = callContext.getSystemService(android.content.Context.MEDIA_PROJECTION_SERVICE) as android.media.projection.MediaProjectionManager
                                            screenShareLauncher.launch(manager.createScreenCaptureIntent())
                                        }
                                    },
                                    // Audio -> video upgrades (camera permission first). Video -> audio
                                    // turns the camera off and keeps the audio going (no engine
                                    // downgrade API exists yet — see docs/CALLS-V7.md).
                                    onSwitchAudioVideo = {
                                        if (callState.video) CallEngine.toggleCamera()
                                        else if (androidx.core.content.ContextCompat.checkSelfPermission(callContext, android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED) CallEngine.upgradeToVideo()
                                        else videoUpgradeLauncher.launch(android.Manifest.permission.CAMERA)
                                    },
                                    onEnd = {
                                        activeRecipient?.let { viewModel.endCall(it, callState.callId) } ?: CallEngine.end()
                                    }
                                ),
                                remoteVideo = {
                                    androidx.compose.ui.viewinterop.AndroidView(
                                        factory = { ctx -> org.webrtc.SurfaceViewRenderer(ctx).also {
                                            it.setEnableHardwareScaler(true)
                                            it.setScalingType(org.webrtc.RendererCommon.ScalingType.SCALE_ASPECT_FIT)
                                            CallEngine.attachRemoteRenderer(it)
                                        } },
                                        modifier = androidx.compose.ui.Modifier.fillMaxSize(),
                                        onRelease = CallEngine::detachRenderer
                                    )
                                },
                                localVideo = {
                                    androidx.compose.ui.viewinterop.AndroidView(
                                        factory = { ctx -> org.webrtc.SurfaceViewRenderer(ctx).also {
                                            it.setEnableHardwareScaler(true)
                                            it.setZOrderMediaOverlay(true)
                                            it.setScalingType(org.webrtc.RendererCommon.ScalingType.SCALE_ASPECT_FILL)
                                            CallEngine.attachLocalRenderer(it)
                                        } },
                                        modifier = androidx.compose.ui.Modifier.fillMaxSize(),
                                        onRelease = CallEngine::detachRenderer
                                    )
                                }
                            )
                        }

                        composable(
                            "chat",
                            enterTransition = { slideInHorizontally(tween(300)) { it / 8 } + fadeIn(tween(260)) },
                            exitTransition = { fadeOut(tween(180)) },
                            popEnterTransition = { fadeIn(tween(220)) },
                            popExitTransition = { slideOutHorizontally(tween(260)) { it / 8 } + fadeOut(tween(200)) }
                        ) {
                            activeRecipient?.let { recipient ->
                                ChatScreen(
                                    viewModel = viewModel,
                                    recipient = recipient,
                                    onBack = {
                                        navController.popBackStack()
                                    },
                                    onProfile = {
                                        viewModel.selectProfile(recipient)
                                        navController.navigate("profile")
                                    },
                                    onCall = {
                                        viewModel.startAudioCall(recipient) { navController.navigate("call") }
                                    },
                                    onVideoCall = {
                                        viewModel.startVideoCall(recipient) { navController.navigate("call") }
                                    },
                                    onOpenUserProfile = { user ->
                                        viewModel.selectProfile(user)
                                        navController.navigate("profile")
                                    }
                                )
                            }
                        }
                        composable(
                            "group_chat",
                            enterTransition = { slideInHorizontally(tween(300)) { it / 8 } + fadeIn(tween(260)) },
                            exitTransition = { fadeOut(tween(180)) },
                            popEnterTransition = { fadeIn(tween(220)) },
                            popExitTransition = { slideOutHorizontally(tween(260)) { it / 8 } + fadeOut(tween(200)) }
                        ) {
                            activeGroup?.let { group ->
                                GroupChatScreen(
                                    viewModel = viewModel,
                                    group = group,
                                    onOpenUserProfile = { user ->
                                        viewModel.selectProfile(user)
                                        navController.navigate("profile")
                                    },
                                    pendingCallRoomId = activeGroupRoomId,
                                    pendingCallVideo = activeGroupVideo,
                                    onBack = { navController.popBackStack() },
                                    onGroupCall = { video ->
                                        // Starting a call now opens the call screen straight away. If a
                                        // call is already running in this group, the button joins it
                                        // instead of creating a second room.
                                        val liveCall = viewModel.activeGroupCall.value
                                        val engine = GroupCallEngine.state.value
                                        val alreadyInside = engine.groupId == group.id && engine.status !in listOf("idle", "ended", "failed")
                                        if (!alreadyInside) {
                                            requestedGroupCallVideo = video
                                            groupCallJoinRoomId = liveCall?.roomId
                                        }
                                        navController.navigate("group_call") { launchSingleTop = true }
                                    },
                                    onJoinPendingCall = { roomId, video ->
                                        val engine = GroupCallEngine.state.value
                                        val alreadyInside = engine.roomId == roomId && engine.status !in listOf("idle", "ended", "failed")
                                        if (!alreadyInside) {
                                            requestedGroupCallVideo = video
                                            groupCallJoinRoomId = roomId
                                        }
                                        navController.navigate("group_call") { launchSingleTop = true }
                                    },
                                    onDismissPendingCall = {
                                        pendingGroupRoomId.value = null
                                        pendingGroupId.value = null
                                        pendingGroupName.value = null
                                        pendingGroupMembers.value = emptyList()
                                        pendingGroupVideo.value = false
                                    }
                                )
                            }
                        }
                        composable("group_call") {
                            activeGroup?.let { group ->
                                GroupCallScreenV7Host(
                                    group = group,
                                    video = requestedGroupCallVideo,
                                    onClose = {
                                        GroupCallEngine.end()
                                        groupCallJoinRoomId = null
                                        pendingGroupRoomId.value = null
                                        if (navController.currentBackStackEntry?.destination?.route == "group_call") navController.popBackStack()
                                    },
                                    onMinimize = { if (liveVideoCall()) minimizeActiveCall() else navController.popBackStack() },
                                    joinRoomId = groupCallJoinRoomId,
                                    autoStart = true,
                                    onRoomReady = { roomId ->
                                        // New room: ring every member. Everyone also sees the Join bar in the group.
                                        viewModel.inviteGroupMembersToCall(group, requestedGroupCallVideo, roomId)
                                    },
                                    candidates = knownUsers,
                                    onInvite = { ids, roomId, video -> viewModel.inviteUsersToGroupCall(group, ids, video, roomId) }
                                )
                            }
                        }
                    }
                    // Any screen can ask for a top-level page (AI Studio, What's new, …).
                    val navRequest by com.ebchat.ui.AppNav.request.collectAsState()
                    LaunchedEffect(navRequest) {
                        val route = navRequest ?: return@LaunchedEffect
                        com.ebchat.ui.AppNav.consume()
                        if (com.ebchat.ui.FirebaseAuthSafe.isSignedIn() && route in setOf("ai_studio", "whats_new", "assistant", "smart_hub", "permissions")) {
                            navController.navigate(route) { launchSingleTop = true }
                        }
                    }
                    val pendingProRoute by com.ebchat.ui.ProTools.pendingRoute.collectAsState()
                    LaunchedEffect(pendingProRoute) {
                        if (pendingProRoute == "assistant") {
                            if (com.ebchat.ui.FirebaseAuthSafe.isSignedIn()) navController.navigate("assistant") { launchSingleTop = true }
                            com.ebchat.ui.ProTools.consumeRoute()
                        }
                    }
                    com.ebchat.ui.ProToolsOverlay(
                        users = knownUsers,
                        onOpenChat = { peerUid ->
                            val cachedPeer = knownUsers.firstOrNull { it.uid == peerUid }
                            if (cachedPeer != null) {
                                viewModel.selectRecipient(cachedPeer)
                                navController.navigate("chat") { launchSingleTop = true }
                            } else {
                                FirebaseFirestore.getInstance().collection("users").document(peerUid).get()
                                    .addOnSuccessListener { doc -> doc.toObject(User::class.java)?.let { viewModel.selectRecipient(it); navController.navigate("chat") { launchSingleTop = true } } }
                            }
                        },
                        onStartCall = { peerUid, video ->
                            val beginCall: (User) -> Unit = { peer ->
                                viewModel.selectRecipient(peer)
                                if (video) viewModel.startVideoCall(peer) { navController.navigate("call") { launchSingleTop = true } }
                                else viewModel.startAudioCall(peer) { navController.navigate("call") { launchSingleTop = true } }
                            }
                            knownUsers.firstOrNull { it.uid == peerUid }?.let(beginCall)
                                ?: FirebaseFirestore.getInstance().collection("users").document(peerUid).get()
                                    .addOnSuccessListener { doc -> doc.toObject(User::class.java)?.let(beginCall) }
                        }
                    )
                    if (splashFinished) com.ebchat.ui.CrashReportDialog()
                    // Connection status pill (offline / back online), above every page.
                    if (splashFinished && currentRoute !in listOf("call", "group_call", "splash")) {
                        com.ebchat.ui.ConnectivityBanner(Modifier.align(Alignment.TopCenter).statusBarsPadding())
                    }
                    // Two-step verification also guards screens opened from notifications/deep links.
                    val globalMfaGate by viewModel.mfaGate.collectAsState()
                    globalMfaGate?.let { gate ->
                        if (currentRoute !in listOf("home", "mfa", "session_gate", "auth", "splash", "language", "onboarding", "permissions")) {
                            com.ebchat.ui.MfaGateDialog(
                                method = gate.method.ifBlank { "email" },
                                maskedEmail = gate.email.ifBlank { "your e-mail" },
                                onVerified = { viewModel.mfaVerified() },
                                onSignOut = { viewModel.logout { navController.navigate("auth") { popUpTo(0) } } }
                            )
                        }
                    }
                    if (showCallParticipantPicker && currentRoute == "call") {
                        CallParticipantPickerDialog(
                            users = knownUsers,
                            excludedIds = setOfNotNull(com.ebchat.ui.FirebaseAuthSafe.currentUserUid(), activeRecipient?.uid),
                            onDismiss = { showCallParticipantPicker = false },
                            onSelect = { participant ->
                                showCallParticipantPicker = false
                                val firstParticipant = activeRecipient
                                if (firstParticipant != null) {
                                    CallEngine.end()
                                    viewModel.createGroup(
                                        name = "Call with ${firstParticipant.name.ifBlank { "contact" }} & ${participant.name.ifBlank { "contact" }}",
                                        profileUrl = participant.profileImageUrl,
                                        members = listOf(firstParticipant.uid, participant.uid)
                                    ) { createdGroup ->
                                        viewModel.selectGroup(createdGroup)
                                        requestedGroupCallVideo = callState.video
                                        navController.navigate("group_call") {
                                            popUpTo("call") { inclusive = true }
                                            launchSingleTop = true
                                        }
                                    }
                                }
                            }
                        )
                    }
                    if(com.ebchat.ui.FirebaseAuthSafe.isSignedIn()) sharedContent?.let { payload -> IncomingShareHub(payload,viewModel,onCreatePost={navController.navigate("compose_post")},onDismiss={incomingShare.value=null},onOpenChat={ person ->
                        viewModel.selectRecipient(person)
                        if (navController.currentBackStackEntry?.destination?.route == "chat") navController.popBackStack()
                        navController.navigate("chat") { launchSingleTop = true }
                    }) }
                    LaunchedEffect(openCallRequest, callState.status) {
                        if (openCallRequest && callState.status !in listOf("idle", "ended", "declined", "missed", "failed")) {
                            pendingOpenCall.value = false
                            navController.navigate("call") { launchSingleTop = true }
                        } else if (openCallRequest && callState.status in listOf("ended", "declined", "missed", "failed")) pendingOpenCall.value = false
                    }
                    val inCallPip by com.ebchat.call.CallPipState.inPip.collectAsState()
                    if (inCallPip) {
                        // PiP while not on a call screen: cover the app with a compact call card.
                        val privateLive = callState.status !in listOf("idle", "ended", "declined", "missed", "failed")
                        val groupLive = groupCallState.status !in listOf("idle", "ended", "failed")
                        if (privateLive && currentRoute != "call") Box(Modifier.fillMaxSize().clickable(enabled = false) {}) { com.ebchat.call.PrivateCallPipContent(callState.copy(video = false)) }
                        else if (!privateLive && groupLive && currentRoute != "group_call") Box(Modifier.fillMaxSize().clickable(enabled = false) {}) { com.ebchat.call.GroupCallPipContent(groupCallState) }
                    }
                    if (!inCallPip && currentRoute != "group_call" && groupCallState.status !in listOf("idle", "ended", "failed") && activeGroup?.id == groupCallState.groupId && callState.status in listOf("idle", "ended", "declined", "missed", "failed")) {
                        Box(Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(12.dp)) {
                            com.ebchat.call.GroupCallReturnPill(groupCallState, onExpand = { navController.navigate("group_call") { launchSingleTop = true } })
                        }
                    }
                    // X on the mini call card hides it for this call (the call itself keeps running).
                    var hiddenMiniCallId by remember { mutableStateOf("") }
                    if (!inCallPip && currentRoute != "call" && callState.callId != hiddenMiniCallId && callState.status !in listOf("idle", "ended", "declined", "missed", "failed")) {
                        Box(Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(12.dp)) {
                            CallMiniOverlay(
                                state = callState,
                                onExpand = { navController.navigate("call") { launchSingleTop = true } },
                                onEnd = { activeRecipient?.let { viewModel.endCall(it, callState.callId) } ?: CallEngine.end() },
                                onHide = {
                                    hiddenMiniCallId = callState.callId
                                    Toast.makeText(this@MainActivity, "Call card hidden — tap the call notification to return", Toast.LENGTH_SHORT).show()
                                }
                            )
                        }
                    }
                    // The start-up "call readiness" pop-up was replaced by the Permission Center page
                    // (after sign-in, and Settings → Permission manager).
                    if (showOverlayPermissionPrompt) {
                        AlertDialog(
                            onDismissRequest = { showOverlayPermissionPrompt = false },
                            title = { Text("Keep calls visible over other apps?") },
                            text = { Text("Allow Display over other apps so an active call can stay available while you use another app. Android Picture-in-Picture will still be used when supported." ) },
                            confirmButton = {
                                Button(onClick = {
                                    showOverlayPermissionPrompt = false
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                                        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                                    }
                                }) { Text("Open permission") }
                            },
                            dismissButton = { TextButton(onClick = { showOverlayPermissionPrompt = false }) { Text("Later") } }
                        )
                    }
                    }
                }

                }
            }
        }
    }
}


@Composable
private fun CallParticipantPickerDialog(
    users: List<User>,
    excludedIds: Set<String>,
    onDismiss: () -> Unit,
    onSelect: (User) -> Unit
) {
    var query by remember { mutableStateOf("") }
    val candidates = remember(users, excludedIds, query) {
        users.filter { user ->
            user.uid !in excludedIds &&
                (query.isBlank() || user.name.contains(query, ignoreCase = true) || user.username.contains(query, ignoreCase = true))
        }.take(30)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add participant", fontWeight = androidx.compose.ui.text.font.FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Choose someone to move this call into a group call.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    label = { Text("Search people") },
                    modifier = Modifier.fillMaxWidth()
                )
                if (candidates.isEmpty()) {
                    Text("No matching users found.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    LazyColumn(Modifier.heightIn(max = 280.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(candidates, key = { it.uid }) { user ->
                            TextButton(onClick = { onSelect(user) }, modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.Start) {
                                    Text(user.name.ifBlank { "Convo Chat user" }, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                                    if (user.username.isNotBlank()) Text("@${user.username}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
