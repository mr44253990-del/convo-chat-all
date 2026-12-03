@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.ebchat.ui

import android.Manifest
import android.app.DatePickerDialog
import android.content.Context
import android.content.Intent
import android.content.ClipboardManager
import android.content.ClipData
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.text.format.DateUtils
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.ClickableText
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import com.ebchat.ui.theme.*
import com.ebchat.call.CallSkinPreferences
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.compose.ui.res.painterResource
import coil.compose.AsyncImage
import androidx.compose.ui.viewinterop.AndroidView
import android.widget.VideoView
import android.webkit.WebView
import android.webkit.WebViewClient
import com.ebchat.R
import androidx.compose.ui.graphics.lerp
import com.ebchat.data.ActivityNotification
import com.ebchat.data.ChatFolder
import com.ebchat.ui.SmartMutedChatMenu
import com.ebchat.ui.AccountSwitchBanner
import com.ebchat.security.AppLockManager
import com.ebchat.security.PrivacyPreferences
import com.ebchat.data.FriendRequest
import com.ebchat.data.Group
import com.ebchat.data.MessageRequest
import com.ebchat.data.Post
import com.ebchat.data.PostComment
import com.ebchat.data.ReelsFeedClient
import com.ebchat.data.ReelsProviders
import com.ebchat.video.SharedCachedVideo
import com.ebchat.video.VideoPlayerManager
import com.ebchat.data.Story
import com.ebchat.data.CachedStickerResponse
import com.ebchat.data.StorySticker
import com.ebchat.data.User
import com.ebchat.data.DeviceSession
import com.google.firebase.auth.FirebaseAuth
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class VerifiedUpdateApk(val bytes: ByteArray, val versionCode: Long, val versionName: String)

@Suppress("DEPRECATION")
internal fun signerDigests(info: PackageInfo): Set<String> {
    val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        info.signingInfo?.apkContentsSigners.orEmpty()
    } else {
        info.signatures.orEmpty()
    }
    return signatures.map { signature ->
        MessageDigest.getInstance("SHA-256").digest(signature.toByteArray())
            .joinToString("") { "%02x".format(it) }
    }.toSet()
}

@Suppress("DEPRECATION")
internal fun verifyUpdateApk(context: Context, uri: Uri): Result<VerifiedUpdateApk> = runCatching {
    val temp = File(context.cacheDir, "flagship-update-check.apk")
    try {
        context.contentResolver.openInputStream(uri)?.use { input ->
            temp.outputStream().use { output -> input.copyTo(output) }
        } ?: error("Could not read the selected APK")
        require(temp.length() in 1..95L * 1024L * 1024L) { "APK must be smaller than 95 MB" }

        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val archive = context.packageManager.getPackageArchiveInfo(temp.absolutePath, flags)
            ?: error("The selected file is not a valid Android APK")
        require(archive.packageName == context.packageName) { "APK package must be ${context.packageName}" }

        val installed = context.packageManager.getPackageInfo(context.packageName, flags)
        require(signerDigests(archive).isNotEmpty() && signerDigests(archive) == signerDigests(installed)) {
            "APK signing certificate does not match Convo Chat"
        }
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) archive.longVersionCode else archive.versionCode.toLong()
        require(code >= com.ebchat.BuildConfig.VERSION_CODE) {
            "Old APK rejected: selected code $code, admin app code ${com.ebchat.BuildConfig.VERSION_CODE}. Choose the newest signed Release APK."
        }
        VerifiedUpdateApk(temp.readBytes(), code, archive.versionName.orEmpty())
    } finally {
        temp.delete()
    }
}

private fun formatOfflineAge(lastSeenAt: Long, now: Long = System.currentTimeMillis()): String {
    if (lastSeenAt <= 0L) return "Offline"
    return "Offline " + SmartTime.ago(lastSeenAt, now)
}

@Composable
private fun DeviceSessionRow(session: DeviceSession, onDelete: (DeviceSession) -> Unit) {
    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .55f)) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(
                if (session.active) Icons.Default.PhoneAndroid else Icons.Default.PhoneLocked,
                null,
                tint = if (session.active) Color(0xFF36C878) else MaterialTheme.colorScheme.outline
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(session.deviceName, fontWeight = FontWeight.Bold)
                Text("${session.androidVersion} • Convo ${session.appVersion}", fontSize = 10.sp)
                Text("${session.city}, ${session.region} ${session.country} • ${session.maskedIp}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
                Text(if (session.active) "Active now" else formatOfflineAge(session.lastSeenAt), fontSize = 9.sp, color = if (session.active) Color(0xFF23864D) else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = { onDelete(session) }) {
                Icon(Icons.Default.DeleteOutline, "Delete device history", tint = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    viewModel: ChatViewModel,
    onUserSelected: (User) -> Unit,
    onProfileSelected: (User) -> Unit,
    onPostSelected: (Post) -> Unit = {},
    onCreatePost: () -> Unit,
    onGroupSelected: (Group) -> Unit,
    onAssistant: () -> Unit,
    onQrContacts: () -> Unit,
    onPremium: () -> Unit,
    onSignOut: () -> Unit
) {
    val context = LocalContext.current
    val uiScope = rememberCoroutineScope()
    val isOnlineState by viewModel.isNetworkAvailable.collectAsState()
    val currentUser by viewModel.currentUserState.collectAsState()
    val appLanguage by AppLanguage.code.collectAsState()

    // 14-day trial welcome dialog — shown once on first login with vibration.
    var showTrialWelcome by remember(currentUser?.uid) {
        val isTrial = currentUser?.isPremium == true &&
            currentUser?.premiumPlan == "trial" &&
            currentUser?.premiumTrialClaimed == true
        val key = "trial_welcome_shown_${currentUser?.uid}"
        val alreadyShown = context.getSharedPreferences("convo_trial_welcome", Context.MODE_PRIVATE).getBoolean(key, false)
        mutableStateOf(isTrial && !alreadyShown)
    }
    val users by viewModel.filteredUsersState.collectAsState()
    val groups by viewModel.groupsState.collectAsState()
    val stories by viewModel.storiesState.collectAsState()
    val storyPlaybackQueue = remember(stories) {
        val now = System.currentTimeMillis()
        stories.groupBy { it.senderId }.values.sortedWith(
            compareByDescending<List<Story>> { group -> group.any { it.spotlightUntil > now } }
                .thenByDescending { group -> group.maxOfOrNull { it.timestamp } ?: 0L }
        ).flatMap { group -> group.sortedBy { it.timestamp } }
    }
    val posts by viewModel.postsState.collectAsState()
    val hasMorePosts by viewModel.hasMorePosts.collectAsState()
    val loadingMorePosts by viewModel.loadingMorePosts.collectAsState()
    val webhookUrl by viewModel.webhookUrl.collectAsState()
    val gatewayHealth by viewModel.gatewayHealth.collectAsState()
    val presenceWorkerUrl by viewModel.presenceWorkerUrl.collectAsState()
    val presenceWorkerHealth by viewModel.presenceWorkerHealth.collectAsState()
    val presenceDashboard by viewModel.presenceDashboard.collectAsState()
    val storageRoutingConfig by viewModel.storageRoutingConfig.collectAsState()
    val storageSetupHealth by viewModel.storageSetupHealth.collectAsState()
    val flagshipConfig by viewModel.flagshipConfig.collectAsState()
    val featureRequests by viewModel.featureRequests.collectAsState()
    val premiumRequests by viewModel.premiumRequests.collectAsState()
    val deviceSessions by viewModel.deviceSessions.collectAsState()
    val adminReports by viewModel.adminReports.collectAsState()
    val accountBanned by viewModel.accountBanned.collectAsState()
    val forcedLogout by viewModel.forcedLogout.collectAsState()
    val mfaGate by viewModel.mfaGate.collectAsState()
    val inAppNotification by viewModel.inAppNotification.collectAsState()
    val activityNotifications by viewModel.activityNotifications.collectAsState()
    val rememberedAccounts by viewModel.rememberedAccounts.collectAsState()
    val openActivitySignal by viewModel.openActivityCenterSignal.collectAsState()
    val friendRequests by viewModel.friendRequests.collectAsState()
    val sentFriendRequests by viewModel.sentFriendRequestIds.collectAsState()
    val messageRequests by viewModel.messageRequests.collectAsState()
    val currentTheme by viewModel.themeState.collectAsState()
    val notificationSounds by viewModel.notificationSoundsEnabled.collectAsState()
    val typingSounds by viewModel.typingSoundsEnabled.collectAsState()
    val mutedUsers by viewModel.mutedUserIds.collectAsState()
    val savedPostIds by viewModel.savedPostIds.collectAsState()
    val allUsers by viewModel.usersState.collectAsState()
    val friendNotes by viewModel.friendNotesState.collectAsState()
    LaunchedEffect(currentUser?.uid, currentUser?.friends) {
        viewModel.observeFriendNotes(currentUser?.friends.orEmpty() + listOfNotNull(currentUser?.uid))
    }
    val conversationUserIds by viewModel.conversationUserIds.collectAsState()
    val unreadCounts by viewModel.unreadCountsState.collectAsState()

    var searchQuery by remember { mutableStateOf("") }
    var chatFilter by rememberSaveable { mutableStateOf("all") }
    // v7 chat folders (docs/SMART-FEATURES-V7.md): the visible tabs above the
    // list; they drive the existing chatFilter, and GROUPS jumps to tab 2.
    var chatFolder by rememberSaveable { mutableStateOf(ChatFolder.ALL) }
    var showChatTools by rememberSaveable { mutableStateOf(false) }
    var showFilterMenu by remember { mutableStateOf(false) }
    var feedFilter by rememberSaveable { mutableStateOf("All Posts") }
    var showAnalytics by remember { mutableStateOf(false) }
    // v7.3 Home dashboard: full-screen "Today's activity" detail overlay.
    var showTodayActivity by rememberSaveable { mutableStateOf(false) }
    var showAccountMenu by remember { mutableStateOf(false) }
    var showActivityCenter by remember { mutableStateOf(false) }
    var showGlobalSearch by remember { mutableStateOf(false) }
    var showLockSetup by remember { mutableStateOf(false) }
    var showLockDisableConfirm by remember { mutableStateOf(false) }
    var showReportDialog by remember { mutableStateOf(false) }
    var showAppGuide by remember { mutableStateOf(false) }
    var showVersionWelcome by remember { mutableStateOf(false) }
    var showAllDeviceSessions by rememberSaveable { mutableStateOf(false) }
    var deviceSessionPendingDelete by remember { mutableStateOf<DeviceSession?>(null) }
    var showClearDeviceHistoryDialog by rememberSaveable { mutableStateOf(false) }
    val funPrefs = remember { context.getSharedPreferences("convo_fun_campaign", Context.MODE_PRIVATE) }
    val funKey = "${currentUser?.uid}_${flagshipConfig.funCampaignId}"
    var showFunCampaign by remember(funKey, flagshipConfig.funCampaignEnabled) { mutableStateOf(flagshipConfig.funCampaignEnabled && flagshipConfig.funCampaignId.isNotBlank() && currentUser != null && !funPrefs.getBoolean(funKey, false)) }
    var lockEnabled by remember { mutableStateOf(AppLockManager.isEnabled(context)) }
    val privacySettings by PrivacyPreferences.settings.collectAsState()
    val currentTab by viewModel.currentTabState.collectAsState()
    val settingsPageRequest by viewModel.settingsPageRequest.collectAsState()
    var chatChromeCollapsed by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(currentTab) { if (currentTab != 1) chatChromeCollapsed = false }
    val selectedReelPostId by viewModel.selectedReelPostId.collectAsState()
    BackHandler(enabled = currentTab == 6 && !flagshipConfig.tiktokModeEnabled) { viewModel.setCurrentTab(0) }
    BackHandler(enabled = currentTab == 7) { viewModel.setCurrentTab(3) }
    var isAdmin by remember { mutableStateOf(AdminAccess.isAdmin()) }
    LaunchedEffect(Unit) { isAdmin = AdminAccess.isAdminFresh() }
    val staffPermissions: Set<String>? = currentUser?.takeIf { !isAdmin && it.staffRole == "sub_admin" && it.staffPermissions.isNotEmpty() }?.staffPermissions?.toSet()
    val isStaff = staffPermissions != null
    var dismissNotice by remember(flagshipConfig.updatedAt) { mutableStateOf(false) }
    val validUpdate = flagshipConfig.updateEnabled && flagshipConfig.apkUrl.startsWith("https://")
    // Version code is the single source of truth. A republished campaign must
    // never force users who already run the configured (or newer) version.
    val updateRequired = !isAdmin && validUpdate && flagshipConfig.latestVersionCode > com.ebchat.BuildConfig.VERSION_CODE

    // Dialog & Creation controllers
    var showCreateGroupDialog by remember { mutableStateOf(false) }
    var showCreateHub by remember { mutableStateOf(false) }
    var selectedStoryIndex by remember { mutableStateOf<Int?>(null) }
    // v7.2: local sticker responses for the story on screen. The flow is
    // remembered per story id ("" while no story is open → no rows), so the
    // viewer re-counts live whenever a vote/answer lands.
    val currentStoryId = selectedStoryIndex?.let { storyPlaybackQueue.getOrNull(it)?.id }.orEmpty()
    val stickerResponsesFlow = remember(currentStoryId) { viewModel.stickerResponses(currentStoryId) }
    val stickerResponses by stickerResponsesFlow.collectAsState(initial = emptyList())
    val premiumWelcomeKey = currentUser?.takeIf { it.isPremium && (it.premiumPlan == "lifetime" || it.premiumUntil > System.currentTimeMillis()) && it.premiumApprovedAt > 0 }?.let { "premium_${it.premiumApprovedAt}" }
    var showPremiumWelcome by remember(premiumWelcomeKey) { mutableStateOf(premiumWelcomeKey != null && !context.getSharedPreferences("convo_premium_welcome", Context.MODE_PRIVATE).getBoolean(premiumWelcomeKey, false)) }
    // v7.1 Phase F (§8.4): promo at most once per 3 days — dismissing or opening
    // it both count as "shown" (see PremiumUpsell).
    var showPremiumUpsell by remember(currentUser?.uid, flagshipConfig.premiumUpsellEnabled) { mutableStateOf(PremiumUpsell.shouldShow(context, currentUser?.uid.orEmpty(), flagshipConfig.premiumUpsellEnabled, currentUser?.isPremium == true)) }

    LaunchedEffect(openActivitySignal) {
        if (openActivitySignal > 0L) {
            showActivityCenter = true
            viewModel.markAllActivityRead()
        }
    }

    // Run Android 13+ Notification Permission Checks
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            Toast.makeText(context, "Notification permission granted!", Toast.LENGTH_SHORT).show()
        }
    }
    val backupStoragePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) Toast.makeText(context, "Android 9 and earlier need storage permission for the single-file backup.", Toast.LENGTH_LONG).show()
    }

    // v5.2: Home no longer opens permission pop-ups on entry. Everything is offered once on the
    // Permission Center page right after sign-in, and again only when a feature needs it.

    val promoConfig by AppPromotions.config.collectAsState()
    LaunchedEffect(currentUser?.uid) { if (currentUser != null) AppPromotions.start() }
    val scaffoldBgColor = Color.Transparent
    var showChatActionMenu by remember { mutableStateOf(false) }
    var selectedChatForMenu by remember { mutableStateOf<User?>(null) }
    var incomingAccountBanner by remember { mutableStateOf<Pair<String,String>?>(null) }

    // First-launch guided tour (spotlight + blurred surroundings). Replayable from Settings.
    var coachTourActive by remember { mutableStateOf(false) }
    val coachReplay by CoachTour.replay.collectAsState()
    LaunchedEffect(currentUser?.uid) {
        if (currentUser != null) {
            AppLanguage.load(context)
            val previouslySeen = context.getSharedPreferences("convo_update_welcome", Context.MODE_PRIVATE)
                .getInt("seen_version_code", 51)
            if (com.ebchat.BuildConfig.VERSION_CODE > previouslySeen) showVersionWelcome = true
        }
    }
    LaunchedEffect(currentUser?.uid, showVersionWelcome) {
        kotlinx.coroutines.delay(1400)
        if (currentUser != null && !showVersionWelcome && !CoachTour.isDone(context)) coachTourActive = true
    }
    LaunchedEffect(coachReplay) { if (coachReplay && CoachTour.consumeReplay()) { kotlinx.coroutines.delay(350); coachTourActive = true } }

    Scaffold(
        modifier = Modifier.fillMaxSize().coachBlurHost(coachTourActive && currentTab != 6, CoachTour.activeKey.value?.let { CoachTour.targets[it] }),
        containerColor = Color.Transparent,
        contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0),
        topBar = {
            if (currentTab != 6) {
                // v5.8: the top bar (search box) always stays in place while scrolling; only the
                // notes / quick tools header below it collapses.
                Column(Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                // WiFi Offline Mode indicator banner
                if (!isOnlineState) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFFE53935))
                            .padding(vertical = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.WifiOff, contentDescription = "WiFi No Signal", tint = Color.White, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "You are offline — saved chats are still available",
                                color = Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }

                // Phase F (§8.2): the chats tab uses the shared Convo Glass
                // FrostedTopBar (search stays pinned; the header below collapses
                // on scroll). Every other tab keeps the branded TopAppBar.
                if (currentTab == 1) {
                    FrostedTopBar(
                        title = {
                            CompactTopSearch(
                                query = searchQuery,
                                onQuery = { searchQuery = it; viewModel.searchUsers(it) },
                                placeholder = tr("Search users by name...")
                            )
                        },
                        modifier = Modifier.windowInsetsPadding(WindowInsets.statusBars),
                        actions = {
                            Box {
                                IconButton(onClick = { showFilterMenu = true }) {
                                    Icon(if (chatFilter != "all") Icons.Default.FilterAlt else Icons.Default.Tune, contentDescription = "Chat filters & tools", tint = if (chatFilter != "all") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                                }
                                DropdownMenu(
                                    expanded = showFilterMenu,
                                    onDismissRequest = { showFilterMenu = false },
                                    modifier = Modifier.shadow(16.dp, RoundedCornerShape(18.dp)).clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surface)
                                ) {
                                    ChatFilterMenu(
                                        filter = chatFilter, onFilter = {
                                            chatFilter = it
                                            chatFolder = when (it) {
                                                "unread" -> ChatFolder.UNREAD
                                                "archived" -> ChatFolder.ARCHIVED
                                                else -> ChatFolder.ALL
                                            }
                                        },
                                        discoveryOpen = showChatTools, onToggleDiscovery = { showChatTools = !showChatTools },
                                        onSaved = { ProTools.open("saved") }, onCalls = { ProTools.open("calls") }, onSearchChats = { ProTools.open("search") },
                                        onDone = { showFilterMenu = false }
                                    )
                                }
                            }
                            IconButton(onClick = { if (lockEnabled) showLockDisableConfirm = true else showLockSetup = true }) {
                                Icon(if (lockEnabled) Icons.Default.Lock else Icons.Default.LockOpen, contentDescription = if (lockEnabled) "App lock enabled" else "Set app lock", tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                    )
                } else {
                val glassPrimary = MaterialTheme.colorScheme.primary
                val glassTertiary = MaterialTheme.colorScheme.tertiary
                val glassSurface = MaterialTheme.colorScheme.surface
                // App branding top bar
                TopAppBar(
                    title = {
                        // Role-aware brand block: admin, staff and Premium members get their own look.
                        val premiumNow = currentUser?.isPremium == true && (currentUser?.premiumPlan.equals("lifetime", true) || (currentUser?.premiumUntil ?: 0L) > System.currentTimeMillis())
                        // Chats tab: the bar itself is a compact search box (the big search field that
                        // used to sit under it is gone). Every other tab shows the brand block.
                        if (currentTab == 1) CompactTopSearch(
                            query = searchQuery,
                            onQuery = { searchQuery = it; viewModel.searchUsers(it) },
                            placeholder = tr("Search users by name...")
                        ) else NovaBrandTitle(
                            logo = { Image(painterResource(R.drawable.img_app_logo), contentDescription = "Convo Chat", modifier = Modifier.fillMaxSize().clip(CircleShape)) },
                            role = when { isAdmin -> "admin"; isStaff -> "staff"; premiumNow -> "premium"; else -> "user" },
                            online = isOnlineState,
                            firstName = currentUser?.name?.substringBefore(' ').orEmpty()
                        )
                    },
                    actions = {
                        if (currentTab == 1) Box {
                            IconButton(onClick = { showFilterMenu = true }) {
                                Icon(if (chatFilter != "all") Icons.Default.FilterAlt else Icons.Default.Tune, contentDescription = "Chat filters & tools", tint = if (chatFilter != "all") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                            }
                            DropdownMenu(
                                expanded = showFilterMenu,
                                onDismissRequest = { showFilterMenu = false },
                                modifier = Modifier.shadow(16.dp, RoundedCornerShape(18.dp)).clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surface)
                            ) {
                                ChatFilterMenu(
                                    filter = chatFilter, onFilter = {
                                        chatFilter = it
                                        chatFolder = when (it) {
                                            "unread" -> ChatFolder.UNREAD
                                            "archived" -> ChatFolder.ARCHIVED
                                            else -> ChatFolder.ALL
                                        }
                                    },
                                    discoveryOpen = showChatTools, onToggleDiscovery = { showChatTools = !showChatTools },
                                    onSaved = { ProTools.open("saved") }, onCalls = { ProTools.open("calls") }, onSearchChats = { ProTools.open("search") },
                                    onDone = { showFilterMenu = false }
                                )
                            }
                        }
                        if (currentTab != 1) IconButton(onClick = onPremium) {
                            Icon(Icons.Default.WorkspacePremium, contentDescription = "Convo Chat Premium", tint = Color(0xFFFFB300))
                        }
                        if (currentTab != 1) IconButton(onClick = { showGlobalSearch = true }) {
                            Icon(Icons.Outlined.Search, contentDescription = "Search people and media")
                        }
                        if (currentTab == 1) IconButton(onClick = { if (lockEnabled) showLockDisableConfirm = true else showLockSetup = true }) {
                            Icon(if (lockEnabled) Icons.Default.Lock else Icons.Default.LockOpen, contentDescription = if (lockEnabled) "App lock enabled" else "Set app lock", tint = MaterialTheme.colorScheme.primary)
                        }
                        if (isAdmin || isStaff) IconButton(onClick = { viewModel.setCurrentTab(3) }) {
                            Icon(if (isStaff) Icons.Outlined.Shield else Icons.Outlined.AdminPanelSettings, contentDescription = if (isStaff) "Staff panel" else "Admin tools", tint = MaterialTheme.colorScheme.primary)
                        }
                        BadgedBox(
                            badge = {
                                val unread = activityNotifications.count { !it.isRead } + friendRequests.size + messageRequests.size
                                if (unread > 0) Badge { Text(unread.coerceAtMost(99).toString()) }
                            }
                        ) {
                            IconButton(onClick = {
                                showActivityCenter = true
                                viewModel.dismissInAppNotification()
                                viewModel.markAllActivityRead()
                            }) {
                                Icon(Icons.Outlined.Notifications, contentDescription = "Notifications")
                            }
                        }
                        Box {
                            IconButton(onClick = { showAccountMenu = true }, modifier = Modifier.coachTarget("account_menu")) {
                                AsyncImage(
                                    model = currentUser?.profileImageUrl?.ifBlank { null },
                                    contentDescription = "Account",
                                    error = painterResource(R.drawable.img_app_logo),
                                    modifier = Modifier.size(36.dp).clip(CircleShape)
                                        .border(2.dp, MaterialTheme.colorScheme.primary.copy(alpha = .65f), CircleShape)
                                )
                            }
                            // v4.8.0 Profile Menu — Android only, not Web: opaque + isolated scroll + safe area
                            DropdownMenu(
                                expanded = showAccountMenu,
                                onDismissRequest = { showAccountMenu = false },
                                modifier = Modifier
                                    .width(260.dp)
                                    .shadow(16.dp, RoundedCornerShape(18.dp))
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(MaterialTheme.colorScheme.surface),
                                containerColor = MaterialTheme.colorScheme.surface,
                                shadowElevation = 16.dp,
                                tonalElevation = 8.dp
                            ) {
                                Column(
                                    Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 680.dp)
                                        .fillMaxHeight(0.85f)
                                        .verticalScroll(rememberScrollState())
                                        .padding(horizontal = 12.dp, vertical = 8.dp)
                                        .windowInsetsPadding(WindowInsets.navigationBars)
                                        .padding(bottom = 24.dp),
                                    verticalArrangement = Arrangement.spacedBy(7.dp)
                                ) {
                                    // ── Premium banner ──
                                    Box(
                                        Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(18.dp))
                                            .background(Brush.linearGradient(listOf(Color(0xFF241B2E), Color(0xFF3A2B14))))
                                            .border(1.4.dp, Brush.linearGradient(listOf(Color(0xFFFFD766), Color(0xFFFFB300))), RoundedCornerShape(18.dp))
                                    ) {
                                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Box(
                                                Modifier.size(52.dp).clip(CircleShape)
                                                    .background(Brush.linearGradient(listOf(Color(0xFFFFD766), Color(0xFFF59E0B)))),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(Icons.Default.WorkspacePremium, null, tint = Color(0xFF3A2B00), modifier = Modifier.size(30.dp))
                                            }
                                            Spacer(Modifier.width(12.dp))
                                            Column(Modifier.weight(1f)) {
                                                Text("Convo Chat Premium", color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
                                                Text(
                                                    if (appLanguage == "bn") "আরও ফিচার আনলক করুন" else "Unlock more features",
                                                    color = Color(0xFFB7A6E8), fontSize = 11.5.sp, fontWeight = FontWeight.Medium
                                                )
                                                Spacer(Modifier.height(9.dp))
                                                Row(
                                                    Modifier
                                                        .clip(RoundedCornerShape(50))
                                                        .background(Brush.linearGradient(listOf(Color(0xFFFFD766), Color(0xFFFFB300))))
                                                        .clickable { showAccountMenu = false; onPremium() }
                                                        .padding(horizontal = 16.dp, vertical = 6.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Text(
                                                        if (appLanguage == "bn") "প্রিমিয়াম নিন" else "Go Premium",
                                                        color = Color(0xFF3A2B00), fontWeight = FontWeight.ExtraBold, fontSize = 12.5.sp
                                                    )
                                                    Icon(Icons.Default.KeyboardArrowRight, null, tint = Color(0xFF3A2B00), modifier = Modifier.size(15.dp))
                                                }
                                            }
                                        }
                                    }

                                    // ── Menu rows ──
                                    AccountMenuRow(Icons.Outlined.Search, listOf(Color(0xFF2E7DFF), Color(0xFF1E5FE0)), tr("Search people and media"), chevron = false) {
                                        showAccountMenu = false; showGlobalSearch = true
                                    }
                                    AccountMenuRow(Icons.Outlined.ChatBubbleOutline, listOf(Color(0xFF5B5BE8), Color(0xFF3D3DD1)), tr("Messages")) {
                                        showAccountMenu = false; viewModel.setCurrentTab(1)
                                    }
                                    AccountMenuRow(Icons.Outlined.Groups, listOf(Color(0xFF7C4DFF), Color(0xFF5E35B1)), tr("Groups")) {
                                        showAccountMenu = false; viewModel.setCurrentTab(2)
                                    }
                                    if (currentUser != null) {
                                        AccountMenuRow(Icons.Outlined.AccountCircle, listOf(Color(0xFF6A5AE0), Color(0xFF4C3BCF)), tr("My profile")) {
                                            showAccountMenu = false; currentUser?.let { onProfileSelected(it) }
                                        }
                                    }
                                    AccountMenuRow(Icons.Outlined.Settings, listOf(Color(0xFF4F46E5), Color(0xFF3730A3)), tr("Profile & settings")) {
                                        showAccountMenu = false; viewModel.setCurrentTab(4)
                                    }
                                    AccountMenuRow(Icons.Outlined.Explore, listOf(Color(0xFF1E88E5), Color(0xFF1565C0)), tr("Discover people")) {
                                        showAccountMenu = false; viewModel.setCurrentTab(5)
                                    }
                                    AccountMenuRow(Icons.Outlined.Shield, listOf(Color(0xFF6C5CE7), Color(0xFF14A3B8)), "Permission manager") {
                                        showAccountMenu = false; AppNav.open("permissions")
                                    }
                                    AccountMenuRow(Icons.Outlined.TravelExplore, listOf(Color(0xFF19C37D), Color(0xFF14A3B8)), "Smart Hub  •  search everything") {
                                        showAccountMenu = false; AppNav.open("smart_hub")
                                    }
                                    AccountMenuRow(Icons.Outlined.AutoAwesome, listOf(Color(0xFF8B7BFF), Color(0xFF36D8E6)), "AI Studio  •  rewrite, translate, captions…") {
                                        showAccountMenu = false; AppNav.open("ai_studio")
                                    }
                                    AccountMenuRow(Icons.Outlined.NewReleases, listOf(Color(0xFFFF6FB5), Color(0xFF8B7BFF)), "What's new in this update") {
                                        showAccountMenu = false; AppNav.open("whats_new")
                                    }
                                    if (isAdmin) {
                                        AccountMenuRow(Icons.Outlined.Analytics, listOf(Color(0xFF14B8A6), Color(0xFF0E9384)), "Admin analytics dashboard", chevron = false) {
                                            showAccountMenu = false; viewModel.setCurrentTab(7)
                                        }
                                        AccountMenuRow(Icons.Outlined.AdminPanelSettings, listOf(Color(0xFF0EA5A4), Color(0xFF0B8078)), "Admin control center") {
                                            showAccountMenu = false; viewModel.setCurrentTab(3)
                                        }
                                    }
                                    AccountMenuRow(Icons.Outlined.Logout, listOf(Color(0xFFE11D48), Color(0xFF9F1239)), tr("Sign out"), danger = true) {
                                        showAccountMenu = false; viewModel.logout { onSignOut() }
                                    }

                                    // ── Footer ──
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 2.dp)) {
                                        HorizontalDivider(Modifier.weight(1f), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .5f))
                                        Text("💙", fontSize = 12.sp, modifier = Modifier.padding(horizontal = 8.dp))
                                        HorizontalDivider(Modifier.weight(1f), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .5f))
                                    }
                                    Column(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text(
                                            "Convo Chat v" + com.ebchat.BuildConfig.VERSION_NAME,
                                            fontWeight = FontWeight.SemiBold, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text("Made with ❤️ by Rakib", fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.Transparent,
                        scrolledContainerColor = Color.Transparent
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(glassSurface.copy(alpha = 0.55f))
                        .drawBehind {
                            // Modern glass top bar: a soft colour glow and a fine accent hairline
                            // along the bottom edge instead of a flat solid bar.
                            drawRect(
                                Brush.verticalGradient(
                                    listOf(glassPrimary.copy(alpha = 0.10f), Color.Transparent),
                                    endY = size.height
                                )
                            )
                            val h = 1.6f.dp.toPx()
                            drawRect(
                                Brush.horizontalGradient(
                                    listOf(Color.Transparent, glassPrimary.copy(alpha = .8f), glassTertiary.copy(alpha = .65f), Color.Transparent)
                                ),
                                topLeft = androidx.compose.ui.geometry.Offset(0f, size.height - h),
                                size = androidx.compose.ui.geometry.Size(size.width, h)
                            )
                        }
                )
                } // Phase F: close the `else` (branded TopAppBar) branch
                    }
                }
            }
        },
        bottomBar = {
            if (currentTab != 6) Box(
                Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(androidx.compose.foundation.layout.WindowInsets.navigationBars)
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            ) {
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
                    tonalElevation = 0.dp,
                    windowInsets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(30.dp))
                        .shadow(18.dp, RoundedCornerShape(30.dp), ambientColor = MaterialTheme.colorScheme.primary.copy(alpha = .35f), spotColor = MaterialTheme.colorScheme.primary.copy(alpha = .35f))
                        .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = .18f), RoundedCornerShape(30.dp))
                        .novaGlowEdge()
                ) {
                NavigationBarItem(
                    selected = currentTab == 0,
                    onClick = { viewModel.setCurrentTab(0) },
                    modifier = Modifier.coachTarget("nav_home"),
                    icon = { NovaNavIcon(Icons.Default.Home, "Home", selected = currentTab == 0) },
                    label = { Text(tr("Home"), fontSize = 10.sp) }
                )
                NavigationBarItem(
                    selected = currentTab == 1,
                    onClick = { viewModel.setCurrentTab(1) },
                    modifier = Modifier.coachTarget("nav_chats"),
                    icon = { NovaNavIcon(Icons.Default.Chat, "Chats", selected = currentTab == 1) },
                    label = { Text(tr("Chats"), fontSize = 10.sp) }
                )
                NavigationBarItem(
                    selected = false,
                    onClick = { showCreateHub = true },
                    modifier = Modifier.coachTarget("nav_create"),
                    icon = {
                        NovaCreateButton()
                    },
                    label = null
                )
                // Always five slots so the create (+) button stays centred. When the admin
                // turns Reels off (for everyone, admin included) the slot becomes Groups.
                if (flagshipConfig.reelsEnabled) NavigationBarItem(
                    selected = currentTab == 6,
                    onClick = { viewModel.openReel() },
                    modifier = Modifier.coachTarget("nav_slot4"),
                    icon = { NovaNavIcon(Icons.Default.SmartDisplay, "Reels", selected = false) },
                    label = { Text(tr("Reels"), fontSize = 10.sp) }
                ) else NavigationBarItem(
                    selected = currentTab == 2,
                    onClick = { viewModel.setCurrentTab(2) },
                    modifier = Modifier.coachTarget("nav_slot4"),
                    icon = { NovaNavIcon(Icons.Default.Groups, "Groups", selected = currentTab == 2) },
                    label = { Text(tr("Groups"), fontSize = 10.sp) }
                )
                NavigationBarItem(
                    selected = currentTab == 5,
                    onClick = { viewModel.setCurrentTab(5) },
                    modifier = Modifier.coachTarget("nav_friends"),
                    icon = { NovaNavIcon(Icons.Default.PeopleAlt, "Friends", selected = currentTab == 5) },
                    label = { Text(tr("Friends"), fontSize = 10.sp) }
                )
            }
            }
        },
        floatingActionButton = {
            if (currentTab == 0 && flagshipConfig.assistantEnabled) {
                // Draggable: long-press-free drag moves the AI button anywhere; position is remembered.
                val fabPrefs = remember { context.getSharedPreferences("convo_ai_fab", android.content.Context.MODE_PRIVATE) }
                var fabX by remember { mutableFloatStateOf(fabPrefs.getFloat("x", 0f)) }
                var fabY by remember { mutableFloatStateOf(fabPrefs.getFloat("y", 0f)) }
                val fabConfig = androidx.compose.ui.platform.LocalConfiguration.current
                val fabDensity = androidx.compose.ui.platform.LocalDensity.current
                val maxLeft = with(fabDensity) { (fabConfig.screenWidthDp.dp - 88.dp).toPx() }.coerceAtLeast(0f)
                val maxUp = with(fabDensity) { (fabConfig.screenHeightDp.dp - 220.dp).toPx() }.coerceAtLeast(0f)
                FloatingActionButton(
                    onClick = onAssistant,
                    shape = CircleShape,
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier
                        .offset { androidx.compose.ui.unit.IntOffset(fabX.toInt(), fabY.toInt()) }
                        .pointerInput(Unit) {
                            detectDragGestures(
                                onDragEnd = { fabPrefs.edit().putFloat("x", fabX).putFloat("y", fabY).apply() }
                            ) { change, drag ->
                                change.consume()
                                fabX = (fabX + drag.x).coerceIn(-maxLeft, 0f)
                                fabY = (fabY + drag.y).coerceIn(-maxUp, 0f)
                            }
                        }
                        .size(52.dp)
                ) {
                    Icon(Icons.Default.AutoAwesome, contentDescription = "Open AI assistant", modifier = Modifier.size(26.dp))
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(scaffoldBgColor)
                .padding(innerPadding)
                .novaTabEntrance(currentTab)
        ) {
            // Occasional, non-blocking Premium reminder (max once every three days, never for members).
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().zIndex(5f), contentAlignment = Alignment.Center) {
                PremiumPromoToast(
                    eligible = currentUser != null && currentUser?.isPremium != true && !isAdmin && flagshipConfig.premiumEnabled && flagshipConfig.premiumUpsellEnabled && currentTab in listOf(0, 1),
                    userKey = currentUser?.uid.orEmpty(),
                    onOpen = onPremium
                )
            }
            if (incomingAccountBanner != null) {
                Box(Modifier.align(Alignment.TopCenter).fillMaxWidth()) {
                    AccountSwitchBanner(incomingAccountId = incomingAccountBanner!!.first, incomingMessage = incomingAccountBanner!!.second, rememberedAccounts = rememberedAccounts, onSwitch = { uid -> viewModel.loginRememberedAccount(rememberedAccounts.first { it.uid == uid }) { incomingAccountBanner = null } }, onDismiss = { incomingAccountBanner = null })
                }
            }
            when (currentTab) {
                0 -> {
                    val feedState = rememberLazyListState()
                    val regularFeedPosts = remember(posts, flagshipConfig.reelsEnabled) { posts.filter { (!it.isAdminReel || it.postEverywhere) && (flagshipConfig.reelsEnabled || isAdmin || !it.isReel) } }
                    val visibleFeedPosts = remember(regularFeedPosts, feedFilter, currentUser?.friends, currentUser?.following, savedPostIds) {
                        when (feedFilter) {
                            "Friends" -> regularFeedPosts.filter { it.senderId in currentUser?.friends.orEmpty() }
                            "Following" -> regularFeedPosts.filter { it.senderId in currentUser?.following.orEmpty() }
                            "Saved" -> regularFeedPosts.filter { it.id in savedPostIds }
                            else -> regularFeedPosts
                        }
                    }
                    val suggestions = remember(allUsers, currentUser) {
                        val me = currentUser
                        allUsers.filter { person -> person.uid != me?.uid && person.uid !in me?.friends.orEmpty() && person.uid !in me?.following.orEmpty() }
                            .sortedWith(compareByDescending<User> { it.role == "moderator" }
                                .thenByDescending { it.isPremium && (it.premiumPlan == "lifetime" || it.premiumUntil > System.currentTimeMillis()) }
                                .thenByDescending { person -> person.friends.count { it in me?.friends.orEmpty() } })
                            .take(10)
                    }
                    val postIds = remember(visibleFeedPosts) { visibleFeedPosts.map { it.id }.toSet() }
                    // v7.3 Home dashboard (Nuvie style): every number comes from
                    // real on-device data — see ActivityStats.rememberTodayStats.
                    val todayStats = ActivityStats.rememberTodayStats(
                        myUid = currentUser?.uid.orEmpty(),
                        groupIds = groups.map { it.id }
                    )
                    val conversationOrderHome by viewModel.conversationOrder.collectAsState()
                    val latestReelPost = remember(posts) { posts.filter { it.isReel }.maxByOrNull { it.timestamp } }
                    val activeFeedPostId by remember(feedState, postIds) {
                        derivedStateOf {
                            val center = (feedState.layoutInfo.viewportStartOffset + feedState.layoutInfo.viewportEndOffset) / 2
                            val layout = feedState.layoutInfo
                            layout.visibleItemsInfo
                                .filter { item ->
                                    item.key in postIds && run {
                                        val visibleTop = maxOf(item.offset, layout.viewportStartOffset)
                                        val visibleBottom = minOf(item.offset + item.size, layout.viewportEndOffset)
                                        (visibleBottom - visibleTop).coerceAtLeast(0) >= item.size * 0.82f
                                    }
                                }
                                .minByOrNull { kotlin.math.abs((it.offset + it.size / 2) - center) }
                                ?.key as? String
                        }
                    }
                    // One continuous list: stories/composer/filters naturally collapse while scrolling
                    // and return when the user reaches the top, leaving maximum room for media.
                    // v7.3: the warm Nuvie gradient sits behind the whole home feed so the
                    // glass dashboard cards read as glass.
                    Box(Modifier.fillMaxSize().background(warmBackgroundBrush(context))) {
                    LazyColumn(
                        state = feedState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        // v7.3 Home dashboard (Nuvie style) — greeting, activity ring,
                        // Today card, 2x2 tiles and breakdown; then real-only suggestions.
                        item(key = "home_dashboard") {
                            HomeDashboardSection(
                                stats = todayStats,
                                displayName = currentUser?.name.orEmpty(),
                                unreadCount = unreadCounts.values.sum(),
                                onOpenToday = { showTodayActivity = true },
                                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, top = 6.dp, end = 16.dp)
                            )
                        }
                        item(key = "smart_suggestions") {
                            SmartSuggestionsRow(
                                users = allUsers,
                                unreadCounts = unreadCounts,
                                conversationOrder = conversationOrderHome,
                                latestReel = latestReelPost,
                                hasConversations = conversationUserIds.isNotEmpty(),
                                onUserSelected = onUserSelected,
                                onOpenReel = { postId -> viewModel.openReel(postId) },
                                onOpenChats = { viewModel.setCurrentTab(1) },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        if (storyPlaybackQueue.isNotEmpty()) item(key = "stories") {
                            StoriesHorizontalSection(
                                viewModel = viewModel,
                                stories = storyPlaybackQueue,
                                onStorySelected = { story ->
                                    viewModel.recordStoryView(story)
                                    selectedStoryIndex = storyPlaybackQueue.indexOfFirst { it.id == story.id }.takeIf { it >= 0 }
                                },
                                // Seen stories route to the profile / message screen (§5).
                                onProfileSelected = { user -> onProfileSelected(user) }
                            )
                        }
                        item(key = "polls") {
                            ActivePollsSection(
                                userName = currentUser?.name.orEmpty(),
                                userPhoto = currentUser?.profileImageUrl.orEmpty(),
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                            )
                        }
                        item(key = "composer") {
                            Card(
                                onClick = onCreatePost,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                                shape = RoundedCornerShape(28.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = .70f)),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = .65f))
                            ) {
                                Column {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        AsyncImage(
                                            model = currentUser?.profileImageUrl?.ifBlank { null },
                                            contentDescription = "Your profile",
                                            error = painterResource(id = R.drawable.img_app_logo),
                                            modifier = Modifier.size(46.dp).clip(CircleShape).border(2.dp, MaterialTheme.colorScheme.primary, CircleShape)
                                        )
                                        Spacer(Modifier.width(11.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text("What's on your mind, ${currentUser?.name?.substringBefore(' ') ?: "friend"}?", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
                                            Text(tr("Share a moment with your community"), color = MaterialTheme.colorScheme.primary, fontSize = 10.sp)
                                        }
                                        Box(Modifier.size(50.dp).clip(CircleShape).background(Brush.linearGradient(listOf(Color(0xFF5C53FF), Color(0xFFFF35BE)))), contentAlignment = Alignment.Center) { Icon(Icons.Default.Send, "Create post", tint = Color.White) }
                                    }
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(.5f))
                                    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 9.dp), horizontalArrangement = Arrangement.SpaceAround) {
                                        listOf(
                                            Triple(Icons.Outlined.Photo, "Photo", Color(0xFF3EE07A)),
                                            Triple(Icons.Outlined.Videocam, "Video", Color(0xFFFF3F6C)),
                                            Triple(Icons.Outlined.SmartDisplay, "Reel", Color(0xFFD85CFF)),
                                            Triple(Icons.Outlined.EmojiEmotions, "Feeling", Color(0xFFFFC145)),
                                            Triple(Icons.Outlined.Analytics, "Analytics", Color(0xFF37D8E7))
                                        ).forEach { (icon, label, tint) ->
                                            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable {
                                                if (label == "Analytics") showAnalytics = true else {
                                                    when (label) {
                                                        "Photo" -> viewModel.prepareComposer("photo")
                                                        "Video" -> viewModel.prepareComposer("video")
                                                        "Reel" -> viewModel.prepareComposer("reel")
                                                        else -> viewModel.prepareComposer("post")
                                                    }
                                                    onCreatePost()
                                                }
                                            }.padding(4.dp)) { Icon(icon, label, tint = tint, modifier = Modifier.size(20.dp)); Text(label, fontSize = 9.sp, fontWeight = FontWeight.SemiBold) }
                                        }
                                    }
                                }
                            }
                        }
                        item(key = "filters") {
                            LazyRow(
                                modifier = Modifier.fillMaxWidth(),
                                contentPadding = PaddingValues(horizontal = 16.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                items(listOf("All Posts", "Friends", "Groups", "Following", "Saved")) { label ->
                                    FilterChip(
                                        selected = feedFilter == label,
                                        onClick = { if (label == "Groups") viewModel.setCurrentTab(2) else feedFilter = label },
                                        label = { Text(label) },
                                        leadingIcon = if (label == "All Posts") { { Icon(Icons.Outlined.DynamicFeed, null, Modifier.size(17.dp)) } } else null,
                                        shape = CircleShape
                                    )
                                }
                            }
                        }
                        if (suggestions.isNotEmpty() && feedFilter == "All Posts") {
                            item(key = "suggestions") {
                                SuggestedPeopleStrip(
                                    suggestions = suggestions,
                                    myFriendIds = currentUser?.friends.orEmpty(),
                                    onFollow = viewModel::toggleFollow,
                                    onOpen = onProfileSelected
                                )
                            }
                        }
                        if (visibleFeedPosts.isEmpty()) {
                            item(key = "empty") {
                                Column(
                                    modifier = Modifier.fillParentMaxHeight(.62f).fillMaxWidth(),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center
                                ) {
                                    Icon(Icons.Outlined.DynamicFeed, null, tint = MaterialTheme.colorScheme.primary.copy(alpha = .45f), modifier = Modifier.size(60.dp))
                                    Spacer(Modifier.height(10.dp))
                                    Text(tr("No posts yet"), fontWeight = FontWeight.Bold)
                                    Text(tr("Share the first update with your community."), color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        } else {
                            items(visibleFeedPosts, key = { it.id }) { post ->
                                // Admin app promotions: a store-style shelf after the 3rd post and then
                                // after every 8th, so it shows up while scrolling without crowding the top.
                                if (promoConfig.enabled && promoConfig.apps.isNotEmpty()) {
                                    val position = visibleFeedPosts.indexOf(post)
                                    if (position == 3 || (position > 3 && (position - 3) % 8 == 0)) PromoCarousel(promoConfig)
                                }
                                Box(Modifier.padding(horizontal = 14.dp)) {
                                    SocialPostItem(post = post, viewModel = viewModel, onProfileSelected = onProfileSelected, autoPlayVideo = post.id == activeFeedPostId && selectedStoryIndex == null)
                                }
                            }
                        }
                        if (hasMorePosts || loadingMorePosts) item(key = "feed_page_footer") {
                            Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), horizontalArrangement = Arrangement.Center) {
                                Button(onClick = viewModel::loadMorePosts, enabled = !loadingMorePosts) {
                                    if (loadingMorePosts) {
                                        CircularProgressIndicator(Modifier.size(17.dp), strokeWidth = 2.dp)
                                        Spacer(Modifier.width(8.dp))
                                        Text(tr("Loading more posts…"))
                                    } else Text(tr("Load more posts"))
                                }
                            }
                        }
                    }
                    // v7.3: full-screen "Today's activity" detail over the home feed.
                    if (showTodayActivity) {
                        TodayActivityScreen(
                            stats = todayStats,
                            displayName = currentUser?.name.orEmpty(),
                            onBack = { showTodayActivity = false }
                        )
                    }
                    }
                }
                1 -> {
                    val myUid = currentUser?.uid.orEmpty()
                    val sentRequestTargets = sentFriendRequests.mapNotNull { id -> id.removePrefix("${myUid}_").takeIf { it != id } }.toSet()
                    val conversationOrder by viewModel.conversationOrder.collectAsState()
                    val recencyRank = remember(conversationOrder) { conversationOrder.withIndex().associate { it.value to it.index } }
                    val contactMatchIds by ContactMatches.uids.collectAsState()
                    val filteredChatUsers = if (searchQuery.isNotBlank()) users else users.filter { user ->
                        currentUser?.friends?.contains(user.uid) == true ||
                            (flagshipConfig.contactsDiscoveryEnabled && contactMatchIds.contains(user.uid)) ||
                            conversationUserIds.contains(user.uid) ||
                            unreadCounts.containsKey(user.uid) ||
                            sentRequestTargets.contains(user.uid)
                    }
                    // People you actually chat with stay on top: unread first, then the most
                    // recent conversations, then friends you have not messaged yet.
                    val conversationPrefsVersion by ConversationPrefs.version.collectAsState()
                    val chatUsers = remember(filteredChatUsers, recencyRank, unreadCounts) {
                        filteredChatUsers.distinctBy { it.uid }.sortedWith(
                            compareByDescending<User> { (unreadCounts[it.uid] ?: 0) > 0 }
                                .thenBy { recencyRank[it.uid] ?: Int.MAX_VALUE }
                                .thenBy { it.name.lowercase() }
                        )
                    }
                    // v7: folder items for ChatFolderTabs — 1:1 chats plus
                    // groups, so the tab badges count both (docs/SMART-FEATURES-V7.md).
                    val folderItems = remember(chatUsers, groups, unreadCounts, conversationPrefsVersion) {
                        val userItems = chatUsers.map {
                            ChatListItem(
                                id = it.uid, title = it.name, isGroup = false,
                                unreadCount = unreadCounts[it.uid] ?: 0,
                                isArchived = ConversationPrefs.isArchived(context, it.uid)
                            )
                        }
                        val groupItems = groups.map {
                            ChatListItem(id = it.id, title = it.name, isGroup = true)
                        }
                        userItems + groupItems
                    }
                    val displayedChatUsers = remember(chatUsers, chatFilter, unreadCounts, conversationPrefsVersion) {
                        when (chatFilter) {
                            "unread" -> chatUsers.filter { (unreadCounts[it.uid] ?: 0) > 0 && !ConversationPrefs.isArchived(context, it.uid) }
                            "archived" -> chatUsers.filter { ConversationPrefs.isArchived(context, it.uid) }
                            "locked" -> chatUsers.filter { ConversationPrefs.isLocked(context, it.uid) }
                            else -> chatUsers.filter { !ConversationPrefs.isArchived(context, it.uid) && !ConversationPrefs.isLocked(context, it.uid) }
                        }
                    }
                    val chatListState = rememberLazyListState()
                    val chatCollapseThresholdPx = with(androidx.compose.ui.platform.LocalDensity.current) { 20.dp.toPx().toInt() }
                    val chatHeaderCollapsed by remember(chatListState, displayedChatUsers, chatCollapseThresholdPx) {
                        derivedStateOf {
                            displayedChatUsers.isNotEmpty() &&
                                (chatListState.firstVisibleItemIndex > 0 || chatListState.firstVisibleItemScrollOffset > chatCollapseThresholdPx)
                        }
                    }
                    LaunchedEffect(chatHeaderCollapsed) {
                        chatChromeCollapsed = chatHeaderCollapsed
                        if (chatHeaderCollapsed) showChatTools = false
                    }
                    // Only friends, requests and real conversations appear until the user searches.
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 16.dp)
                    ) {
                        Spacer(modifier = Modifier.height(4.dp))
                        // v7 chat folders (docs/SMART-FEATURES-V7.md). PERSONAL
                        // and ALL show the same 1:1 list here — groups live in
                        // tab 2, which the GROUPS tab opens.
                        ChatFolderTabs(
                            chats = folderItems,
                            selected = chatFolder,
                            onSelect = { folder ->
                                when (folder) {
                                    ChatFolder.GROUPS -> viewModel.setCurrentTab(2)
                                    ChatFolder.ALL -> { chatFolder = ChatFolder.ALL; chatFilter = "all" }
                                    ChatFolder.UNREAD -> { chatFolder = ChatFolder.UNREAD; chatFilter = "unread" }
                                    ChatFolder.PERSONAL -> { chatFolder = ChatFolder.PERSONAL; chatFilter = "all" }
                                    ChatFolder.ARCHIVED -> { chatFolder = ChatFolder.ARCHIVED; chatFilter = "archived" }
                                }
                            }
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        // v5.7 layout: search lives in the top bar. Here: one slim row of filters and
                        // tools, then a single strip with your note, friends' notes and who is online.
                        if (searchQuery.isBlank()) {
                            AnimatedVisibility(
                                visible = !chatHeaderCollapsed,
                                enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
                                exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut()
                            ) {
                                Column(Modifier.fillMaxWidth()) {
                                    AnnouncementBanner(Modifier.fillMaxWidth())
                                    AnimatedVisibility(visible = showChatTools, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                                        Box(Modifier.padding(top = 6.dp)) { ContactsDiscoveryCard(viewModel, users, onUserSelected) }
                                    }
                                    // Phase F (§8.2): story ring strip above the chat list,
                                    // reusing the Phase B ring logic (§5). It collapses with
                                    // the header on scroll, like the notes strip below.
                                    if (storyPlaybackQueue.isNotEmpty()) {
                                        StoriesHorizontalSection(
                                            viewModel = viewModel,
                                            stories = storyPlaybackQueue,
                                            onStorySelected = { story ->
                                                viewModel.recordStoryView(story)
                                                selectedStoryIndex = storyPlaybackQueue.indexOfFirst { it.id == story.id }.takeIf { it >= 0 }
                                            },
                                            // Seen stories route to the profile / message screen (§5).
                                            onProfileSelected = { user -> onProfileSelected(user) }
                                        )
                                        Spacer(Modifier.height(10.dp))
                                    }
                                    Spacer(Modifier.height(10.dp))
                                    val friendIds = currentUser?.friends.orEmpty().toSet()
                                    val noteMe = currentUser?.uid?.let { friendNotes[it] }
                                    val noteFriends = chatUsers.filter { it.uid in friendIds }.map { user -> user to (friendNotes[user.uid] ?: UserNote()) }
                                    NotesStrip(
                                        me = currentUser, myNote = noteMe, friends = noteFriends,
                                        online = chatUsers.filter { it.isOnline }.distinctBy { it.uid },
                                        audioConfig = flagshipConfig,
                                        onOpenChat = onUserSelected,
                                        onReply = { user, text -> viewModel.sendMessage(recipientUser = user, text = text); Toast.makeText(context, "Sent to ${user.name.substringBefore(' ')}", Toast.LENGTH_SHORT).show() },
                                        onPublishWithSound = { note, track ->
                                            viewModel.publishNote(note, track) { ok -> Toast.makeText(context, if (ok) "Note updated" else "Could not update note", Toast.LENGTH_SHORT).show() }
                                        }
                                    ) { note ->
                                        viewModel.publishNote(note) { ok -> Toast.makeText(context, if (ok) "Note updated" else "Could not update note", Toast.LENGTH_SHORT).show() }
                                    }
                                    Spacer(Modifier.height(10.dp))
                                }
                            }
                        }

                        if (displayedChatUsers.isEmpty()) {
                            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                // v7 Convo Glass shared empty state (docs/DESIGN-V7.md).
                                EmptyState(
                                    icon = Icons.Default.Chat,
                                    title = if (chatUsers.isEmpty()) tr("No conversations yet") else tr("Nothing here yet"),
                                    message = if (chatUsers.isEmpty()) tr("Search to find people and start chatting") else tr("Try a different folder or filter")
                                )
                            }
                        } else {
                            LazyColumn(
                                state = chatListState,
                                modifier = Modifier
                                    .weight(1f),
                                // v7.1 Phase F: the list-level horizontal drag that switched
                                // filters is gone — horizontal swipes now belong to each chat
                                // row (right = Pin, left = Archive). Folder tabs switch filters.
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                contentPadding = PaddingValues(bottom = 16.dp)
                            ) {
                                items(displayedChatUsers.sortedByDescending { ConversationPrefs.isPinned(context, it.uid) }, key = { it.uid }) { user ->
                                    val hasActiveStory = stories.any { it.senderId == user.uid }
                                    val isArchivedRow = ConversationPrefs.isArchived(context, user.uid)
                                    // v7.1 Phase F (§8.2): swipe right = Pin/Unpin, swipe left =
                                    // Archive/Unarchive. The action runs and the row snaps back;
                                    // Mute stays in the long-press menu.
                                    val dismissState = rememberSwipeToDismissBoxState(
                                        confirmValueChange = { value ->
                                            when (value) {
                                                SwipeToDismissBoxValue.StartToEnd -> {
                                                    val pinned = !ConversationPrefs.isPinned(context, user.uid)
                                                    ConversationPrefs.setPinned(context, user.uid, pinned)
                                                    Toast.makeText(context, if (pinned) "Pinned" else "Unpinned", Toast.LENGTH_SHORT).show()
                                                    false
                                                }
                                                SwipeToDismissBoxValue.EndToStart -> {
                                                    ConversationPrefs.setArchived(context, user.uid, !isArchivedRow)
                                                    Toast.makeText(context, if (isArchivedRow) "Chat restored" else "Chat archived", Toast.LENGTH_SHORT).show()
                                                    false
                                                }
                                                else -> false
                                            }
                                        }
                                    )
                                    SwipeToDismissBox(
                                        state = dismissState,
                                        backgroundContent = {
                                            val direction = dismissState.targetValue
                                            if (direction != SwipeToDismissBoxValue.Settled) {
                                                val isPin = direction == SwipeToDismissBoxValue.StartToEnd
                                                Box(
                                                    Modifier.fillMaxSize().clip(RoundedCornerShape(24.dp))
                                                        .background(if (isPin) Color(0xFF2F80ED) else Color(0xFF5E35B1))
                                                        .padding(horizontal = 20.dp),
                                                    contentAlignment = if (isPin) Alignment.CenterStart else Alignment.CenterEnd
                                                ) {
                                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                                        Icon(if (isPin) Icons.Default.PushPin else Icons.Default.Archive, null, tint = Color.White)
                                                        Spacer(Modifier.width(8.dp))
                                                        Text(
                                                            if (isPin) {
                                                                if (ConversationPrefs.isPinned(context, user.uid)) "Unpin" else "Pin"
                                                            } else {
                                                                if (isArchivedRow) "Unarchive" else "Archive"
                                                            },
                                                            color = Color.White, fontWeight = FontWeight.Bold
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    ) {
                                        ChatConversationUserItem(
                                            user = user,
                                            viewModel = viewModel,
                                            hasActiveStory = hasActiveStory,
                                            isMuted = user.uid in mutedUsers,
                                            onSelect = { onUserSelected(user) },
                                            onLongPress = {
                                                selectedChatForMenu = user
                                                showChatActionMenu = true
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (showChatActionMenu && selectedChatForMenu != null) {
                        SmartMutedChatMenu(
                            chatName = selectedChatForMenu!!.name,
                            isMuted = selectedChatForMenu!!.uid in mutedUsers,
                            onMuteToggle = {
                                viewModel.toggleMuteUser(selectedChatForMenu!!.uid)
                                Toast.makeText(context, if (selectedChatForMenu!!.uid in mutedUsers) "Unmuted" else "Muted", Toast.LENGTH_SHORT).show()
                            },
                            onPin = { ConversationPrefs.setPinned(context, selectedChatForMenu!!.uid, !ConversationPrefs.isPinned(context, selectedChatForMenu!!.uid)) },
                            onMarkRead = { showChatActionMenu = false },
                            onClearChat = { showChatActionMenu = false },
                            onBlock = {
                                viewModel.blockUser(selectedChatForMenu!!.uid) {}
                                showChatActionMenu = false
                            },
                            onDismiss = { showChatActionMenu = false }
                        )
                    }
                }
                2 -> {
                    // GROUPS TAB (v5.2 redesign)
                    GroupsHubTab(groups = groups, users = allUsers, me = currentUser, onCreate = { showCreateGroupDialog = true }, onOpen = { onGroupSelected(it) })
                }
                3 -> {
                    if (isAdmin || isStaff) {
                        AdminControlCenterScreen(
                            viewModel = viewModel,
                            onOpenAnalytics = { viewModel.setCurrentTab(7) },
                            staffPermissions = staffPermissions
                        )
                    } else {
                        AdminAccessDeniedScreen()
                    }
                }
                4 -> {
                    val themeSectionRequester = remember { BringIntoViewRequester() }
                    val callSkinSectionRequester = remember { BringIntoViewRequester() }
                    val profileSectionRequester = remember { BringIntoViewRequester() }
                    val privacySectionRequester = remember { BringIntoViewRequester() }
                    val notificationsSectionRequester = remember { BringIntoViewRequester() }
                    val devicesSectionRequester = remember { BringIntoViewRequester() }
                    val blockedSectionRequester = remember { BringIntoViewRequester() }
                    var showSettingsNavigationMenu by remember { mutableStateOf(false) }
                    var showSettingsMoreMenu by remember { mutableStateOf(false) }
                    // Each hub row opens its own page; "" is the hub itself.
                    var settingsPage by rememberSaveable { mutableStateOf("") }
                    var highlightAiSetting by remember { mutableStateOf(false) }
                    var returnToAssistantAfterAiSetup by remember { mutableStateOf(false) }
                    val settingsScroll = rememberScrollState()
                    LaunchedEffect(settingsPageRequest) {
                        if (settingsPageRequest.isNotBlank()) {
                            settingsPage = if (settingsPageRequest.startsWith("privacy")) "privacy" else settingsPageRequest
                            highlightAiSetting = settingsPageRequest == "privacy-ai"
                            returnToAssistantAfterAiSetup = settingsPageRequest == "privacy-ai"
                            viewModel.consumeSettingsPageRequest()
                        }
                    }
                    LaunchedEffect(settingsPage, highlightAiSetting) {
                        if (settingsPage == "privacy" && highlightAiSetting) {
                            withFrameNanos { }
                            privacySectionRequester.bringIntoView()
                            kotlinx.coroutines.delay(6500)
                            highlightAiSetting = false
                        }
                    }
                    BackHandler(enabled = settingsPage.isNotEmpty()) { settingsPage = "" }
                    // Remember where the hub list was, so Back from a page returns to the same spot
                    // instead of jumping to the top. Pages themselves always open at the top.
                    var hubScrollPosition by rememberSaveable { mutableIntStateOf(0) }
                    LaunchedEffect(settingsPage) {
                        if (settingsPage.isEmpty()) {
                            val target = hubScrollPosition
                            var tries = 0
                            withFrameNanos { }
                            while (tries < 8 && settingsScroll.maxValue < target) { withFrameNanos { }; tries++ }
                            settingsScroll.scrollTo(target.coerceAtMost(settingsScroll.maxValue))
                            snapshotFlow { settingsScroll.value }.collect { hubScrollPosition = it }
                        } else settingsScroll.scrollTo(0)
                    }
                    LaunchedEffect(Unit) { ChatPreferences.load(context); currentUser?.uid?.let { ProfileViewerStore.load(context, it) } }
                    val callSkinId by CallSkinPreferences.selectedId.collectAsState()
                    LaunchedEffect(Unit) { CallSkinPreferences.load(context); viewModel.refreshDeviceSessions() }
                    // Settings hub: account first, grouped controls, and clear shortcuts.
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 18.dp, vertical = 10.dp)
                            .verticalScroll(settingsScroll),
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        if (settingsPage.isEmpty()) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Box {
                                IconButton(onClick = { showSettingsNavigationMenu = true }) {
                                    Icon(Icons.Default.Menu, contentDescription = "Open app menu")
                                }
                                OpaqueDropdownMenu(
                                    expanded = showSettingsNavigationMenu,
                                    onDismissRequest = { showSettingsNavigationMenu = false }
                                ) {
                                    DropdownMenuItem(text = { Text(tr("Home")) }, leadingIcon = { Icon(Icons.Outlined.Home, null) }, onClick = { showSettingsNavigationMenu = false; viewModel.setCurrentTab(0) })
                                    DropdownMenuItem(text = { Text(tr("Messages")) }, leadingIcon = { Icon(Icons.Outlined.ChatBubbleOutline, null) }, onClick = { showSettingsNavigationMenu = false; viewModel.setCurrentTab(1) })
                                    DropdownMenuItem(text = { Text(tr("Groups")) }, leadingIcon = { Icon(Icons.Outlined.Groups, null) }, onClick = { showSettingsNavigationMenu = false; viewModel.setCurrentTab(2) })
                                    DropdownMenuItem(text = { Text(tr("Discover people")) }, leadingIcon = { Icon(Icons.Outlined.Search, null) }, onClick = { showSettingsNavigationMenu = false; viewModel.setCurrentTab(5) })
                                    if (isAdmin || isStaff) DropdownMenuItem(text = { Text(if (isStaff) "Staff panel" else "Admin tools") }, leadingIcon = { Icon(Icons.Outlined.AdminPanelSettings, null) }, onClick = { showSettingsNavigationMenu = false; viewModel.setCurrentTab(3) })
                                }
                            }
                            Column(Modifier.weight(1f)) {
                                Text(tr("Profile & settings"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold)
                                Text(tr("Your account, messages and preferences"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Box {
                                IconButton(onClick = { showSettingsMoreMenu = true }) {
                                    Icon(Icons.Default.MoreHoriz, contentDescription = "More account options")
                                }
                                OpaqueDropdownMenu(
                                    expanded = showSettingsMoreMenu,
                                    onDismissRequest = { showSettingsMoreMenu = false }
                                ) {
                                    DropdownMenuItem(
                                        text = { Text(tr("My profile")) },
                                        leadingIcon = { Icon(Icons.Outlined.AccountCircle, null) },
                                        enabled = currentUser != null,
                                        onClick = { showSettingsMoreMenu = false; currentUser?.let { onProfileSelected(it) } }
                                    )
                                    DropdownMenuItem(text = { Text(tr("QR & contacts")) }, leadingIcon = { Icon(Icons.Outlined.QrCode2, null) }, onClick = { showSettingsMoreMenu = false; onQrContacts() })
                                    DropdownMenuItem(text = { Text(tr("Convo Chat Premium")) }, leadingIcon = { Icon(Icons.Outlined.WorkspacePremium, null, tint = Color(0xFFFFA000)) }, onClick = { showSettingsMoreMenu = false; onPremium() })
                                    DropdownMenuItem(text = { Text(tr("Report a problem")) }, leadingIcon = { Icon(Icons.Outlined.ReportProblem, null) }, onClick = { showSettingsMoreMenu = false; showReportDialog = true })
                                    DropdownMenuItem(
                                        text = { Text(tr("Sign out"), color = MaterialTheme.colorScheme.error) },
                                        leadingIcon = { Icon(Icons.Outlined.Logout, null, tint = MaterialTheme.colorScheme.error) },
                                        onClick = { showSettingsMoreMenu = false; viewModel.logout { onSignOut() } }
                                    )
                                }
                            }
                        }

                        val activePremium = currentUser?.isPremium == true &&
                            (currentUser?.premiumPlan == "lifetime" || (currentUser?.premiumUntil ?: 0L) > System.currentTimeMillis())
                        Surface(
                            modifier = Modifier.fillMaxWidth()
                                .liquidCard(shape = RoundedCornerShape(30.dp))
                                .background(Brush.verticalGradient(listOf(MaterialTheme.colorScheme.primary.copy(alpha = .28f), MaterialTheme.colorScheme.tertiary.copy(alpha = .10f), Color.Transparent))),
                            shape = RoundedCornerShape(30.dp),
                            color = Color.Transparent
                        ) {
                            Column(
                                Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(7.dp)
                            ) {
                                Box(Modifier.size(98.dp).clip(CircleShape).background(ProfileRingBrush).padding(4.dp)) {
                                    if (!currentUser?.profileImageUrl.isNullOrBlank()) {
                                        AsyncImage(
                                            model = currentUser?.profileImageUrl,
                                            contentDescription = currentUser?.name ?: "Your profile",
                                            error = painterResource(R.drawable.img_app_logo),
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize().clip(CircleShape)
                                        )
                                    } else {
                                        Box(Modifier.fillMaxSize().clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
                                            Icon(Icons.Default.Person, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(40.dp))
                                        }
                                    }
                                }
                                Text(currentUser?.name?.ifBlank { "Your Convo account" } ?: "Your Convo account", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    currentUser?.username?.takeIf { it.isNotBlank() }?.let { "@$it" } ?: "Your profile, privacy and chats in one place",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (currentUser?.staffRole == "sub_admin") StaffBadge(currentUser?.staffTitle.orEmpty().ifBlank { "Sub-admin" } + " • Convo staff")
                                Surface(
                                    color = if (activePremium) Color(0xFFFFE6A8) else MaterialTheme.colorScheme.primaryContainer,
                                    shape = CircleShape
                                ) {
                                    Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Icon(if (activePremium) Icons.Outlined.WorkspacePremium else Icons.Outlined.VerifiedUser, null, tint = if (activePremium) Color(0xFF8A5A00) else MaterialTheme.colorScheme.primary, modifier = Modifier.size(15.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(if (activePremium) "Convo Premium" else "Convo account", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = if (activePremium) Color(0xFF8A5A00) else MaterialTheme.colorScheme.primary)
                                    }
                                }
                                OutlinedButton(
                                    onClick = { currentUser?.let { onProfileSelected(it) } },
                                    enabled = currentUser != null,
                                    shape = RoundedCornerShape(16.dp),
                                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp)
                                ) {
                                    Text(tr("Manage account"), fontWeight = FontWeight.Bold)
                                    Spacer(Modifier.width(6.dp))
                                    Icon(Icons.Default.ChevronRight, null, modifier = Modifier.size(18.dp))
                                }
                            }
                        }

                        SettingsHubGroup("Account & messages") {
                            SettingsHubRow(
                                icon = Icons.Outlined.Person,
                                title = "Profile details",
                                subtitle = "Edit your photo, bio and account information",
                                accent = Color(0xFF5B6FE8),
                                onClick = { settingsPage = "profile" }
                            )
                            SettingsHubDivider()
                            SettingsHubRow(
                                icon = Icons.Outlined.ChatBubbleOutline,
                                title = "Messages",
                                subtitle = "Open conversations and message requests",
                                trailingValue = "Chats",
                                accent = Color(0xFF2789E8),
                                onClick = { viewModel.setCurrentTab(1) }
                            )
                            SettingsHubDivider()
                            SettingsHubRow(
                                icon = Icons.Outlined.Forum,
                                title = "Chat settings",
                                subtitle = "Quick reaction, text size, Enter to send, link previews",
                                accent = Color(0xFF0E9F75),
                                onClick = { settingsPage = "chat" }
                            )
                            SettingsHubDivider()
                            SettingsHubRow(
                                icon = Icons.Outlined.QrCode2,
                                title = "QR & contacts",
                                subtitle = "Share your profile or connect with friends",
                                accent = Color(0xFF32A68B),
                                onClick = onQrContacts
                            )
                        }

                        SettingsHubGroup("Personalization") {
                            SettingsHubRow(
                                icon = Icons.Outlined.Palette,
                                title = "App theme",
                                subtitle = "Choose the look of Convo Chat",
                                trailingValue = currentTheme,
                                accent = Color(0xFF765BFF),
                                onClick = { settingsPage = "theme" }
                            )
                            SettingsHubDivider()
                            SettingsHubRow(
                                icon = Icons.Outlined.Call,
                                title = "Call appearance",
                                subtitle = "Pick a style for audio and video calls",
                                trailingValue = CallSkinPreferences.palette(callSkinId).label,
                                accent = Color(0xFF13A6B7),
                                onClick = { settingsPage = "call" }
                            )
                            SettingsHubDivider()
                            SettingsHubRow(
                                icon = Icons.Outlined.Chat,
                                title = "Chat backgrounds",
                                subtitle = "Default background, photo backgrounds and themes",
                                accent = Color(0xFF8B62D9),
                                onClick = { settingsPage = "backgrounds" }
                            )
                            SettingsHubDivider()
                            SettingsHubRow(
                                icon = Icons.Outlined.ChatBubbleOutline,
                                title = "Bubbles & spacing",
                                subtitle = "Liquid, neon, outline or no border · side space · 24h time",
                                trailingValue = ChatAppearance.label(ChatPreferences.appearance.collectAsState().value.bubbleStyle),
                                accent = Color(0xFFA66BFF),
                                onClick = { settingsPage = "bubbles" }
                            )
                            SettingsHubDivider()
                            SettingsHubRow(
                                icon = Icons.Outlined.MusicNote,
                                title = "Sounds",
                                subtitle = "Your own notification and typing sounds",
                                accent = Color(0xFFE5674B),
                                onClick = { settingsPage = "sounds" }
                            )
                        }

                        SettingsHubGroup("Privacy & permissions") {
                            SettingsHubRow(
                                icon = Icons.Outlined.Security,
                                title = "Privacy controls",
                                subtitle = "Presence, receipts, AI and screen protection",
                                accent = Color(0xFF3287D5),
                                onClick = { settingsPage = "privacy" }
                            )
                            SettingsHubDivider()
                            SettingsHubRow(
                                icon = Icons.Outlined.NotificationsActive,
                                title = "Notifications & calls",
                                subtitle = "Sounds, alerts and incoming-call access",
                                accent = Color(0xFFE79024),
                                onClick = { settingsPage = "notifications" }
                            )
                            SettingsHubDivider()
                            SettingsHubRow(
                                icon = Icons.Outlined.Visibility,
                                title = "Profile viewers",
                                subtitle = "See who visited your profile",
                                trailingValue = ProfileViewerStore.viewers.collectAsState().value.count { it.lastViewedAt >= System.currentTimeMillis() - 7L * 24 * 60 * 60 * 1000 }.let { if (it > 0) "$it this week" else null },
                                accent = Color(0xFFD18B12),
                                onClick = { settingsPage = "viewers" }
                            )
                        }

                        SettingsHubGroup("Smart tools") {
                            SettingsHubRow(
                                icon = Icons.Default.Bookmark,
                                title = "Saved, calls & global search",
                                subtitle = "Your new message library and communication tools",
                                accent = Color(0xFF6750A4),
                                onClick = { ProTools.open("hub") }
                            )
                            SettingsHubDivider()
                            SettingsHubRow(
                                icon = Icons.Default.AutoAwesome,
                                title = "Smart tools",
                                subtitle = "Quiet hours, motion, live location and storage",
                                accent = Color(0xFF00A3A3),
                                onClick = { settingsPage = "smart" }
                            )
                        }

                        var showChatBackup by remember { mutableStateOf(false) }
                        if (showChatBackup) ChatBackupDialog(viewModel) { showChatBackup = false }
                        SettingsHubGroup("Design") {
                            val designChoice by DesignStyle.choice.collectAsState()
                            val designDefault by DesignStyle.adminDefault.collectAsState()
                            val usingNew = DesignStyle.isNew(designChoice, designDefault)
                            SettingsHubRow(
                                icon = Icons.Default.AutoAwesome,
                                title = "App design",
                                subtitle = if (usingNew) "New — dark liquid glass on every screen" else "Old — classic look with your own theme",
                                trailingValue = if (usingNew) "New" else "Old",
                                accent = Color(0xFF9B4DFF),
                                onClick = {
                                    DesignStyle.set(context, if (usingNew) "classic" else "new")
                                    Toast.makeText(context, if (usingNew) "Old design selected" else "New design selected", Toast.LENGTH_SHORT).show()
                                }
                            )
                            if (designChoice.isNotBlank()) {
                                SettingsHubDivider()
                                SettingsHubRow(
                                    icon = Icons.Default.Restore, title = "Use the app's default design", subtitle = "Follow what the admin chose for everyone",
                                    accent = Color(0xFF6FA8FF), onClick = { DesignStyle.set(context, "") }
                                )
                            }
                        }

                        SettingsHubGroup("Backup & permissions") {
                            SettingsHubRow(
                                icon = Icons.Default.Backup,
                                title = "Chat backup",
                                subtitle = "One file, chats only, survives uninstall",
                                trailingValue = if (com.ebchat.security.TextBackupManager.folderUri(context) != null) "Protected" else "Set up",
                                accent = Color(0xFF6C5CE7),
                                onClick = { showChatBackup = true }
                            )
                            SettingsHubDivider()
                            SettingsHubRow(
                                icon = Icons.Default.Shield,
                                title = "Permission manager",
                                subtitle = "Notifications, microphone, camera, calls, contacts",
                                accent = Color(0xFF14A3B8),
                                onClick = { AppNav.open("permissions") }
                            )
                            SettingsHubDivider()
                            SettingsHubRow(
                                icon = Icons.Default.TravelExplore,
                                title = "Smart Hub",
                                subtitle = "Search people, groups, posts and features",
                                accent = Color(0xFF19C37D),
                                onClick = { AppNav.open("smart_hub") }
                            )
                            SettingsHubDivider()
                            SettingsHubRow(
                                icon = Icons.Default.NewReleases,
                                title = "What's new",
                                subtitle = "Everything added in this update",
                                accent = Color(0xFFFF6FB5),
                                onClick = { AppNav.open("whats_new") }
                            )
                        }

                        SettingsHubGroup("More") {
                            SettingsHubRow(
                                icon = Icons.Default.Translate,
                                title = "Language",
                                subtitle = "English or বাংলা",
                                trailingValue = AppLanguage.options.firstOrNull { it.code == appLanguage }?.nativeName,
                                accent = Color(0xFF6C4DF5),
                                onClick = { settingsPage = "language" }
                            )
                            SettingsHubDivider()
                            SettingsHubRow(
                                icon = Icons.Default.Explore,
                                title = "Replay app tour",
                                subtitle = "Show the guided tour of the main buttons again",
                                accent = Color(0xFFFF6FB5),
                                onClick = { viewModel.setCurrentTab(0); CoachTour.requestReplay() }
                            )
                            SettingsHubDivider()
                            SettingsHubRow(
                                icon = Icons.Outlined.MenuBook,
                                title = "Offline app guide",
                                subtitle = "Read the bundled English or Bengali feature guide",
                                accent = Color(0xFF168A79),
                                onClick = { showAppGuide = true }
                            )
                            SettingsHubDivider()
                            SettingsHubRow(
                                icon = Icons.Outlined.Security,
                                title = "Account security",
                                subtitle = "Two-step verification, backup codes, devices & alerts",
                                accent = Color(0xFF397BCC),
                                onClick = { settingsPage = "devices" }
                            )
                            SettingsHubDivider()
                            SettingsHubRow(
                                icon = Icons.Outlined.Block,
                                title = "Blocked accounts",
                                subtitle = "Manage who can contact you",
                                accent = Color(0xFF718096),
                                onClick = { settingsPage = "blocked" }
                            )
                            SettingsHubDivider()
                            SettingsHubRow(
                                icon = Icons.Default.Download,
                                title = "Download my data",
                                subtitle = "Export your profile and posts as JSON",
                                accent = Color(0xFF0097A7),
                                onClick = { exportMyData(context, currentUser, posts) }
                            )
                            SettingsHubDivider()
                            SettingsHubRow(
                                icon = Icons.Outlined.WorkspacePremium,
                                title = "Convo Chat Premium",
                                subtitle = "Plans and exclusive features",
                                accent = Color(0xFFD18B12),
                                onClick = onPremium
                            )
                        }
                        } else {
                            SettingsPageHero(settingsPage, tr(settingsPageTitle(settingsPage)), tr(settingsPageSubtitle(settingsPage))) { settingsPage = "" }
                        }

                        if (settingsPage == "theme") {
                        val themeUnlocked = flagshipConfig.advancedThemesEnabled && viewModel.hasActivePremiumEntitlement()
                        // v7 curated themes only (docs/DESIGN-V7.md): exactly the 6
                        // CURATED_THEMES, with tile colours taken from the matching
                        // MyApplicationTheme scheme. Legacy themes keep working for
                        // users who already selected one, but are hidden here.
                        val themeGroups = listOf(
                            Triple("Convo Glass", "Six hand-tuned themes — pick one, the whole app follows", com.ebchat.ui.theme.CURATED_THEMES.map { curated ->
                                val preview = com.ebchat.ui.theme.themePreview(curated.key)
                                AppThemePreview(
                                    preview.displayName,
                                    background = when (curated.key) {
                                        "aurora" -> Color(0xFFF7F5FF)
                                        "midnight" -> Color(0xFF07030D)
                                        "amoled black" -> Color.Black
                                        "sakura" -> Color(0xFF120A16)
                                        "ocean" -> Color(0xFF001017)
                                        else -> Color(0xFF050D08)
                                    },
                                    surface = when (curated.key) {
                                        "aurora" -> Color.White
                                        "midnight" -> Color(0xFF190D28)
                                        "amoled black" -> Color(0xFF090A0F)
                                        "sakura" -> Color(0xFF261729)
                                        "ocean" -> Color(0xFF062532)
                                        else -> Color(0xFF102319)
                                    },
                                    accent = when (curated.key) {
                                        "aurora" -> Color(0xFF6A45F5)
                                        "midnight" -> Color(0xFFE3B9FF)
                                        "amoled black" -> Color(0xFFBEADFF)
                                        "sakura" -> Color(0xFFFF9EC4)
                                        "ocean" -> Color(0xFF83E6F2)
                                        else -> Color(0xFFA7E3AE)
                                    }
                                )
                            })
                        )
                        themeGroups.forEach { (groupTitle, groupSubtitle, groupThemes) ->
                            SettingsHubGroup(groupTitle) {
                                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text(groupSubtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    groupThemes.chunked(3).forEach { rowThemes ->
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                            rowThemes.forEach { preview ->
                                                val locked = preview.name in PREMIUM_APP_THEMES && !themeUnlocked
                                                AppThemeTile(
                                                    preview = preview,
                                                    selected = currentTheme.equals(preview.name, ignoreCase = true),
                                                    locked = locked,
                                                    modifier = Modifier.weight(1f),
                                                    onClick = {
                                                        if (viewModel.updateTheme(preview.name)) {
                                                            Toast.makeText(context, "${preview.name} theme applied", Toast.LENGTH_SHORT).show()
                                                        } else {
                                                            Toast.makeText(context, "${preview.name} is a Convo Premium theme", Toast.LENGTH_LONG).show()
                                                            onPremium()
                                                        }
                                                    }
                                                )
                                            }
                                            repeat(3 - rowThemes.size) { Spacer(Modifier.weight(1f)) }
                                        }
                                    }
                                }
                            }
                        }
                        }

                        if (settingsPage == "call") {
                        Text(
                            "Your call skin is saved on this phone and used for audio, video and group calls.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth()
                        )
                        CallSkinPreferences.options.map { it.category }.distinct().forEach { category ->
                            SettingsHubGroup(category) {
                                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    CallSkinPreferences.options.filter { it.category == category }.chunked(3).forEach { rowSkins ->
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                            rowSkins.forEach { option ->
                                                val selected = callSkinId == option.id
                                                Column(
                                                    Modifier.weight(1f).clip(RoundedCornerShape(18.dp)).clickable {
                                                        CallSkinPreferences.select(context, option.id)
                                                        Toast.makeText(context, "${option.label} call skin applied", Toast.LENGTH_SHORT).show()
                                                    },
                                                    horizontalAlignment = Alignment.CenterHorizontally
                                                ) {
                                                    Box(
                                                        Modifier.fillMaxWidth().height(118.dp).clip(RoundedCornerShape(18.dp))
                                                            .background(Brush.verticalGradient(option.background))
                                                            .border(if (selected) 3.dp else 1.dp, if (selected) option.accent else Color.White.copy(alpha = .16f), RoundedCornerShape(18.dp))
                                                    ) {
                                                        ThemeTextureLayer(option.texture, option.accent, .85f)
                                                        Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                                                            Box(Modifier.size(34.dp).clip(CircleShape).background(option.accent.copy(alpha = .35f)).border(1.5.dp, option.accent, CircleShape), contentAlignment = Alignment.Center) {
                                                                Icon(Icons.Default.Person, null, tint = Color.White, modifier = Modifier.size(20.dp))
                                                            }
                                                            Spacer(Modifier.height(8.dp))
                                                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                                Box(Modifier.size(18.dp).clip(CircleShape).background(Color(0xFFE53935)), contentAlignment = Alignment.Center) { Icon(Icons.Default.CallEnd, null, tint = Color.White, modifier = Modifier.size(11.dp)) }
                                                                Box(Modifier.size(18.dp).clip(CircleShape).background(option.surface), contentAlignment = Alignment.Center) { Icon(Icons.Default.Call, null, tint = option.accent, modifier = Modifier.size(11.dp)) }
                                                            }
                                                        }
                                                        if (selected) Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(20.dp).clip(CircleShape).background(option.accent), contentAlignment = Alignment.Center) {
                                                            Icon(Icons.Default.Check, "Active", tint = Color.Black, modifier = Modifier.size(13.dp))
                                                        }
                                                    }
                                                    Spacer(Modifier.height(5.dp))
                                                    Text(option.label, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 11.sp, fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Medium)
                                                }
                                            }
                                            repeat(3 - rowSkins.size) { Spacer(Modifier.weight(1f)) }
                                        }
                                    }
                                }
                            }
                        }
                        }

                        if (settingsPage == "chat") {
                        val quickReaction by ChatPreferences.quickReaction.collectAsState()
                        val chatTextScale by ChatPreferences.textScale.collectAsState()
                        val enterToSend by ChatPreferences.enterToSend.collectAsState()
                        var customReaction by remember { mutableStateOf("") }
                        SettingsHubGroup("Quick reaction") {
                            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text("Shown in place of Send while the message box is empty. Tap it to send instantly.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                ChatPreferences.reactionChoices.chunked(6).forEach { rowEmojis ->
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        rowEmojis.forEach { emoji ->
                                            val selected = quickReaction == emoji
                                            Box(
                                                Modifier.weight(1f).height(48.dp).clip(RoundedCornerShape(14.dp))
                                                    .background(if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .5f))
                                                    .border(if (selected) 2.dp else 0.dp, if (selected) MaterialTheme.colorScheme.primary else Color.Transparent, RoundedCornerShape(14.dp))
                                                    .clickable { ChatPreferences.setQuickReaction(context, emoji) },
                                                contentAlignment = Alignment.Center
                                            ) { Text(emoji, fontSize = 22.sp) }
                                        }
                                    }
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    OutlinedTextField(
                                        value = customReaction,
                                        onValueChange = { customReaction = it.take(8) },
                                        modifier = Modifier.weight(1f),
                                        singleLine = true,
                                        label = { Text(tr("Any other emoji")) }
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    FilledTonalButton(onClick = {
                                        if (customReaction.isNotBlank()) { ChatPreferences.setQuickReaction(context, customReaction); customReaction = "" }
                                    }, enabled = customReaction.isNotBlank()) { Text(tr("Use")) }
                                }
                                Text(tr("Convo animated stickers"), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                ConvoStickers.all.chunked(5).forEach { rowStickers ->
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        rowStickers.forEach { sticker ->
                                            val selected = quickReaction == sticker.token
                                            Box(
                                                Modifier.weight(1f).height(56.dp).clip(RoundedCornerShape(16.dp))
                                                    .background(if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .5f))
                                                    .border(if (selected) 2.dp else 0.dp, if (selected) MaterialTheme.colorScheme.primary else Color.Transparent, RoundedCornerShape(16.dp))
                                                    .clickable { ChatPreferences.setQuickReaction(context, sticker.token) },
                                                contentAlignment = Alignment.Center
                                            ) { ConvoStickerView(sticker.token, 44.dp) }
                                        }
                                    }
                                }
                                Text("Current: ${convoStickerPreview(quickReaction)}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                        SettingsHubGroup("Reading & typing") {
                            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(tr("Message text size"), fontWeight = FontWeight.Bold)
                                Slider(
                                    value = chatTextScale,
                                    onValueChange = { ChatPreferences.setTextScale(context, it) },
                                    valueRange = 0.85f..1.3f,
                                    steps = 8
                                )
                                Surface(shape = RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp), color = MaterialTheme.colorScheme.primary, modifier = Modifier.align(Alignment.End)) {
                                    Text(tr("This is how your messages look"), color = MaterialTheme.colorScheme.onPrimary, fontSize = (14 * chatTextScale).sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp))
                                }
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(tr("Enter key sends"), fontWeight = FontWeight.Bold)
                                        Text(tr("Press Enter on the keyboard to send instead of adding a new line"), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Switch(checked = enterToSend, onCheckedChange = { ChatPreferences.setEnterToSend(context, it) })
                                }
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(tr("Link previews"), fontWeight = FontWeight.Bold)
                                        Text(tr("Show a title, image and site icon for links in chats and posts"), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Switch(checked = privacySettings.allowLinkPreviewFetch, onCheckedChange = { enabled -> PrivacyPreferences.update(context) { it.copy(allowLinkPreviewFetch = enabled) } })
                                }
                            }
                        }
                        SettingsHubGroup("More for chats") {
                            SettingsHubRow(icon = Icons.Outlined.Wallpaper, title = "Default chat background", subtitle = "Used in chats that do not have their own theme", trailingValue = ChatPreferences.defaultChatTheme.collectAsState().value.removePrefix(CHAT_IMAGE_THEME_PREFIX).let { if (it.startsWith("https://")) "Photo" else it }, accent = Color(0xFF8B62D9), onClick = { settingsPage = "backgrounds" })
                            SettingsHubDivider()
                            SettingsHubRow(icon = Icons.Outlined.MusicNote, title = "Notification & typing sounds", subtitle = "Use your own MP3 sounds", accent = Color(0xFFE5674B), onClick = { settingsPage = "sounds" })
                        }
                        }

                        if (settingsPage == "bubbles") {
                            SettingsHubGroup("Live preview & style") {
                                ChatAppearanceEditor(
                                    spec = ChatThemeCatalog.find(ChatPreferences.defaultChatTheme.collectAsState().value)?.takeIf { !it.adaptive },
                                    modifier = Modifier.fillMaxWidth().padding(14.dp)
                                )
                            }
                        }

                        if (settingsPage == "sounds") {
                        val soundsVersion by ChatPreferences.soundsVersion.collectAsState()
                        val globalSoundUrls by viewModel.globalSoundUrls.collectAsState()
                        var pendingSoundKind by remember { mutableStateOf<String?>(null) }
                        var soundBusy by remember { mutableStateOf(false) }
                        val soundPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
                            val kind = pendingSoundKind
                            pendingSoundKind = null
                            if (uri != null && kind != null) {
                                val displayName = runCatching {
                                    context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                                        if (c.moveToFirst()) c.getString(0) else null
                                    }
                                }.getOrNull() ?: "Custom sound"
                                soundBusy = true
                                uiScope.launch {
                                    val error = AppSoundStore.importLocal(context, uri, kind, displayName)
                                    soundBusy = false
                                    if (error == null) {
                                        AppSoundStore.playCustom(context, kind)
                                        Toast.makeText(context, "Sound saved on this phone", Toast.LENGTH_SHORT).show()
                                    } else Toast.makeText(context, error, Toast.LENGTH_LONG).show()
                                }
                            }
                        }
                        Text("Pick an MP3 (or any audio up to 15 seconds and 2 MB). It is saved on this phone and replaces the built-in sound. If Convo publishes a default sound, it downloads quietly in the background.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.fillMaxWidth())
                        var likeSoundOn by remember { mutableStateOf(LikeSound.isEnabled(context)) }
                        Row(
                            Modifier.fillMaxWidth().liquidCard(shape = RoundedCornerShape(22.dp)).clickable { likeSoundOn = !likeSoundOn; LikeSound.setEnabled(context, likeSoundOn) }.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Outlined.FavoriteBorder, null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(tr("Like sound"), fontWeight = FontWeight.Bold)
                                Text(tr("Play a soft pop when you like or react to a message"), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Switch(likeSoundOn, { likeSoundOn = it; LikeSound.setEnabled(context, it) })
                        }
                        var autoSaveOn by remember { mutableStateOf(ReceivedFiles.autoDownloadEnabled(context)) }
                        val autoSaveAllowed = flagshipConfig.autoSaveReceivedFilesEnabled
                        Row(
                            Modifier.fillMaxWidth().liquidCard(shape = RoundedCornerShape(22.dp)).clickable(enabled = autoSaveAllowed) { autoSaveOn = !autoSaveOn; ReceivedFiles.setAutoDownload(context, autoSaveOn) }.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.Download, null, tint = if (autoSaveAllowed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(tr("Auto-save received media"), fontWeight = FontWeight.Bold)
                                Text(
                                    if (autoSaveAllowed) tr("Photos, PDFs and files you receive are saved to Downloads/Convo Chat, sorted by type") else tr("Automatic saving is currently disabled by the administrator; manual downloads still work"),
                                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(checked = autoSaveOn && autoSaveAllowed, onCheckedChange = { autoSaveOn = it; ReceivedFiles.setAutoDownload(context, it) }, enabled = autoSaveAllowed)
                        }
                        listOf(
                            Triple(AppSoundStore.NOTIFICATION, "Message notification", Icons.Outlined.NotificationsActive),
                            Triple(AppSoundStore.TYPING, "Typing indicator", Icons.Outlined.Keyboard),
                            Triple(AppSoundStore.LIKE, "Like / reaction", Icons.Outlined.FavoriteBorder)
                        ).forEach { (kind, label, icon) ->
                            val description = remember(soundsVersion, globalSoundUrls) { AppSoundStore.describe(context, kind) }
                            val hasLocal = remember(soundsVersion) { AppSoundStore.hasLocal(context, kind) }
                            SettingsHubGroup(label) {
                                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Box(Modifier.size(42.dp).clip(RoundedCornerShape(13.dp)).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
                                            Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
                                        }
                                        Spacer(Modifier.width(12.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(description, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(if (hasLocal) "Your sound" else "Default", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        IconButton(onClick = {
                                            if (kind == AppSoundStore.LIKE) LikeSound.play(context, force = true)
                                            else if (!AppSoundStore.playCustom(context, kind)) Toast.makeText(context, "Using the built-in sound", Toast.LENGTH_SHORT).show()
                                        }) { Icon(Icons.Default.PlayArrow, "Preview sound") }
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Button(onClick = { pendingSoundKind = kind; soundPicker.launch("audio/*") }, enabled = !soundBusy, modifier = Modifier.weight(1f)) {
                                            Icon(Icons.Outlined.UploadFile, null); Spacer(Modifier.width(6.dp)); Text(if (hasLocal) "Change" else "Choose MP3")
                                        }
                                        if (hasLocal) OutlinedButton(onClick = { AppSoundStore.clearLocal(context, kind); Toast.makeText(context, "Back to the default sound", Toast.LENGTH_SHORT).show() }, modifier = Modifier.weight(1f)) { Text(tr("Reset")) }
                                    }
                                }
                            }
                        }
                        if (soundBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text("Turn sounds on or off in Notifications & calls.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }

                        if (settingsPage == "backgrounds") {
                        val defaultChatTheme by ChatPreferences.defaultChatTheme.collectAsState()
                        val backgroundImages by viewModel.chatBackgroundImages.collectAsState()
                        WallpaperPickerCard(modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(16.dp))
                        Text("Pick the default background for your chats. Any chat can still use its own theme from the chat menu, Chat theme.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.fillMaxWidth())
                        ChatThemeGallery(
                            selected = defaultChatTheme,
                            premiumActive = viewModel.hasActivePremiumEntitlement(),
                            images = backgroundImages,
                            onSelect = { value ->
                                ChatPreferences.setDefaultChatTheme(context, value)
                                Toast.makeText(context, "Default chat background updated", Toast.LENGTH_SHORT).show()
                            },
                            onLocked = {
                                Toast.makeText(context, "This background is part of Convo Premium", Toast.LENGTH_LONG).show()
                                onPremium()
                            },
                            modifier = Modifier.fillMaxWidth().height(640.dp)
                        )
                        }

                        if (settingsPage == "viewers") {
                        val profileViewers by ProfileViewerStore.viewers.collectAsState()
                        val shareVisits by ProfileViewerStore.shareVisits.collectAsState()
                        val viewersUnlocked = viewModel.hasActivePremiumEntitlement()
                        var confirmClearViewers by remember { mutableStateOf(false) }
                        val nowMs = rememberTickingNow(60_000L)
                        val dayAgo = nowMs - 24L * 60 * 60 * 1000
                        val weekAgo = nowMs - 7L * 24 * 60 * 60 * 1000
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            listOf(
                                "Today" to profileViewers.count { it.lastViewedAt >= dayAgo },
                                "7 days" to profileViewers.count { it.lastViewedAt >= weekAgo },
                                "All" to profileViewers.size
                            ).forEach { (label, count) ->
                                Surface(Modifier.weight(1f), shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = .6f)) {
                                    Column(Modifier.padding(vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text(count.toString(), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.primary)
                                        Text(label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                        SettingsHubGroup(if (viewersUnlocked) "Recent visitors" else "Recent visitors (Premium)") {
                            if (!viewersUnlocked) {
                                Column(Modifier.fillMaxWidth().padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Icon(Icons.Outlined.Lock, null, tint = Color(0xFFD18B12), modifier = Modifier.size(34.dp))
                                    Text("See exactly who viewed your profile", fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center)
                                    Text("Everyone sees the count. Names and times are part of Convo Premium.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                                    Button(onClick = onPremium) { Icon(Icons.Outlined.WorkspacePremium, null); Spacer(Modifier.width(6.dp)); Text(tr("Get Premium")) }
                                }
                            } else if (profileViewers.isEmpty()) {
                                Text("No visits yet. New visits appear here as they happen.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(18.dp))
                            } else {
                                profileViewers.sortedByDescending { it.lastViewedAt }.take(100).forEachIndexed { index, viewer ->
                                    if (index > 0) SettingsHubDivider()
                                    val viewerUser = allUsers.firstOrNull { it.uid == viewer.viewerId }
                                    Row(
                                        Modifier.fillMaxWidth().clickable(enabled = viewerUser != null) { viewerUser?.let { onProfileSelected(it) } }.padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        val avatar = viewerUser?.profileImageUrl?.takeIf { it.isNotBlank() } ?: viewer.imageUrl
                                        if (avatar.isNotBlank()) {
                                            AsyncImage(model = avatar, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(42.dp).clip(CircleShape))
                                        } else {
                                            Box(Modifier.size(42.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
                                                Text(viewer.name.take(1).uppercase().ifBlank { "?" }, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                                            }
                                        }
                                        Spacer(Modifier.width(12.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(viewerUser?.name?.takeIf { it.isNotBlank() } ?: viewer.name.ifBlank { "Convo user" }, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(
                                                buildString {
                                                    append(relativeTimeLabel(viewer.lastViewedAt, nowMs))
                                                    if (viewer.visits > 1) append(" · ${viewer.visits} visits")
                                                },
                                                fontSize = 11.sp,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Icon(Icons.Default.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                        SettingsHubGroup("Privacy") {
                            Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("Share my visits", fontWeight = FontWeight.Bold)
                                    Text("When off, people are not told that you viewed their profile", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Switch(checked = shareVisits, onCheckedChange = { ProfileViewerStore.setShareVisits(context, it) })
                            }
                            SettingsHubDivider()
                            SettingsHubRow(icon = Icons.Outlined.DeleteOutline, title = "Clear visitor history", subtitle = "History is stored only on this phone", accent = Color(0xFFE53935), onClick = { confirmClearViewers = true }, enabled = profileViewers.isNotEmpty())
                        }
                        if (confirmClearViewers) {
                            AlertDialog(
                                onDismissRequest = { confirmClearViewers = false },
                                title = { Text("Clear visitor history?") },
                                text = { Text("This removes the saved list from this phone. It cannot be undone.") },
                                confirmButton = {
                                    TextButton(onClick = {
                                        confirmClearViewers = false
                                        currentUser?.uid?.let { ProfileViewerStore.clear(context, it) }
                                    }) { Text(tr("Clear"), color = MaterialTheme.colorScheme.error) }
                                },
                                dismissButton = { TextButton(onClick = { confirmClearViewers = false }) { Text(tr("Cancel")) } }
                            )
                        }
                        }

                        if (settingsPage == "profile") {
                        // 2. Profile Details Modification
                        currentUser?.let { user ->
                            var inputName by remember { mutableStateOf(user.name) }
                            var inputDob by remember { mutableStateOf(user.dob) }
                            var inputBio by remember { mutableStateOf(user.bio) }
                            var inputProfessionalTitle by remember { mutableStateOf(user.professionalTitle) }
                            var inputPronouns by remember { mutableStateOf(user.pronouns) }
                            var inputPublicContactEmail by remember { mutableStateOf(user.publicContactEmail) }
                            var inputCoverUrl by remember { mutableStateOf(user.coverImageUrl) }
                            var coverScale by remember { mutableFloatStateOf(user.coverScale.coerceIn(1f, 2f)) }
                            var coverOffsetY by remember { mutableFloatStateOf(user.coverOffsetY.coerceIn(-1f, 1f)) }
                            var inputProfileUrl by remember { mutableStateOf(user.profileImageUrl) }
                            var isUploadingAvatar by remember { mutableStateOf(false) }
                            var isUploadingCover by remember { mutableStateOf(false) }
                            var profileHidden by remember { mutableStateOf(user.profileHidden) }
                            var activeProfileType by remember { mutableStateOf(user.activeProfileType.ifBlank { "Personal" }) }
                            var awayReplyEnabled by remember { mutableStateOf(user.awayReplyEnabled) }
                            var awayReplyText by remember { mutableStateOf(user.awayReplyText) }
                            var awayReplyUntilText by remember { mutableStateOf(if (user.awayReplyUntil > 0L) SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(user.awayReplyUntil)) else "") }
                            var socialInstagram by remember { mutableStateOf(user.socialLinks["instagram"].orEmpty()) }
                            var socialLinkedIn by remember { mutableStateOf(user.socialLinks["linkedin"].orEmpty()) }
                            var socialTwitter by remember { mutableStateOf(user.socialLinks["twitter"].orEmpty()) }

                            val calendar = Calendar.getInstance()
                            val datePickerDialog = DatePickerDialog(
                                context,
                                { _, year, month, dayOfMonth ->
                                    inputDob = String.format("%04d-%02d-%02d", year, month + 1, dayOfMonth)
                                },
                                calendar.get(Calendar.YEAR),
                                calendar.get(Calendar.MONTH),
                                calendar.get(Calendar.DAY_OF_MONTH)
                            )

                            val galleryLauncher = rememberLauncherForActivityResult(
                                contract = ActivityResultContracts.GetContent()
                            ) { uri: Uri? ->
                                if (uri != null) {
                                    isUploadingAvatar = true
                                    try {
                                        val inputStream: InputStream? = context.contentResolver.openInputStream(uri)
                                        val bytes = inputStream?.readBytes()
                                        if (bytes != null) {
                                            viewModel.uploadFileToSupabase(
                                                bucket = "avatars",
                                                fileName = "avatar_${user.uid}_${System.currentTimeMillis()}.jpg",
                                                fileBytes = bytes,
                                                contentType = "image/jpeg",
                                                onSuccess = { publicUrl ->
                                                    isUploadingAvatar = false
                                                    inputProfileUrl = publicUrl
                                                    Toast.makeText(context, "Uploaded profile picture!", Toast.LENGTH_SHORT).show()
                                                },
                                                onFailure = { err ->
                                                    isUploadingAvatar = false
                                                    Toast.makeText(context, "Upload failed: $err", Toast.LENGTH_SHORT).show()
                                                }
                                            )
                                        }
                                    } catch (e: Exception) {
                                        isUploadingAvatar = false
                                    }
                                }
                            }

                            val coverLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
                                uri ?: return@rememberLauncherForActivityResult
                                isUploadingCover = true
                                val bytes = runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
                                if (bytes == null) isUploadingCover = false else viewModel.uploadFileToSupabase(
                                    bucket = "avatars", fileName = "cover_${user.uid}_${System.currentTimeMillis()}.jpg", fileBytes = bytes, contentType = context.contentResolver.getType(uri) ?: "image/jpeg",
                                    onSuccess = { inputCoverUrl = it; isUploadingCover = false; coverScale = 1f; coverOffsetY = 0f },
                                    onFailure = { isUploadingCover = false; Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
                                )
                            }

                            // Web face: the same profile exists as a real browser page, so it gets
                            // a first-class card instead of being buried in a menu.
                            ProfileWebCard(user = user)

                            Card(
                                shape = RoundedCornerShape(28.dp),
                                colors = CardDefaults.cardColors(containerColor = Color.Transparent),
                                modifier = Modifier.fillMaxWidth().bringIntoViewRequester(profileSectionRequester)
                                    .liquidCard(shape = RoundedCornerShape(28.dp))
                                    .background(Brush.verticalGradient(listOf(Color(0xFF637BFF).copy(alpha = .22f), Color(0xFFE755B6).copy(alpha = .10f), Color.Transparent), endY = 700f))
                            ) {
                                Column(
                                    modifier = Modifier.padding(16.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Text(
                                        text = "Edit your profile",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.align(Alignment.Start)
                                    )
                                    Text(
                                        text = "Tap the photo to change it. Changes show on your profile after you save.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.align(Alignment.Start)
                                    )
                                    Spacer(modifier = Modifier.height(12.dp))

                                    Box(
                                        modifier = Modifier
                                            .size(96.dp)
                                            .clip(CircleShape)
                                            .clickable { galleryLauncher.launch("image/*") }
                                            .border(3.dp, ProfileRingBrush, CircleShape),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (inputProfileUrl.isNotBlank()) {
                                            AsyncImage(
                                                model = inputProfileUrl,
                                                contentDescription = "Profile picture",
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier
                                                    .size(86.dp)
                                                    .clip(CircleShape)
                                            )
                                        } else {
                                            Box(
                                                modifier = Modifier
                                                    .size(86.dp)
                                                    .clip(CircleShape)
                                                    .background(MaterialTheme.colorScheme.primaryContainer),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(Icons.Default.Person, contentDescription = null)
                                            }
                                        }

                                        if (isUploadingAvatar) {
                                            Box(
                                                modifier = Modifier
                                                    .size(86.dp)
                                                    .clip(CircleShape)
                                                    .background(Color.Black.copy(alpha = 0.5f)),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                CircularProgressIndicator(modifier = Modifier.size(24.dp))
                                            }
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(14.dp))

                                    OutlinedTextField(
                                        value = inputName,
                                        onValueChange = { inputName = it },
                                        label = { Text("Your Name") },
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(18.dp)
                                    )

                                    Spacer(modifier = Modifier.height(10.dp))

                                    OutlinedTextField(
                                        value = inputDob,
                                        onValueChange = {},
                                        readOnly = true,
                                        label = { Text("Birth Date (YYYY-MM-DD)") },
                                        trailingIcon = {
                                            IconButton(onClick = { datePickerDialog.show() }) {
                                                Icon(Icons.Default.CalendarToday, contentDescription = "Pick Date")
                                            }
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(18.dp)
                                    )

                                    Spacer(modifier = Modifier.height(10.dp))
                                    OutlinedTextField(
                                        value = inputBio,
                                        onValueChange = { inputBio = it },
                                        label = { Text(tr("Bio")) },
                                        placeholder = { Text(tr("Tell people about yourself")) },
                                        modifier = Modifier.fillMaxWidth(),
                                        maxLines = 3,
                                        shape = RoundedCornerShape(18.dp)
                                    )
                                    Spacer(modifier = Modifier.height(10.dp))
                                    OutlinedTextField(
                                        value = inputProfessionalTitle,
                                        onValueChange = { inputProfessionalTitle = it.take(80) },
                                        label = { Text("Professional title (optional)") },
                                        placeholder = { Text("Designer, Founder, Student...") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(18.dp)
                                    )
                                    OutlinedTextField(
                                        value = inputPronouns,
                                        onValueChange = { inputPronouns = it.take(40) },
                                        label = { Text("Pronouns (optional)") },
                                        placeholder = { Text("They/Them, She/Her, He/Him") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(18.dp)
                                    )
                                    OutlinedTextField(
                                        value = inputPublicContactEmail,
                                        onValueChange = { inputPublicContactEmail = it.take(160) },
                                        label = { Text("Public contact email (optional)") },
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(18.dp)
                                    )
                                    Spacer(modifier = Modifier.height(10.dp))
                                    Text("Active profile", fontWeight = FontWeight.Bold)
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                        listOf("Personal", "Creator", "Work", "Student").forEach { type ->
                                            FilterChip(
                                                selected = activeProfileType.equals(type, ignoreCase = true),
                                                onClick = { activeProfileType = type },
                                                label = { Text(type, fontSize = 11.sp) }
                                            )
                                        }
                                    }
                                    OutlinedTextField(
                                        value = activeProfileType,
                                        onValueChange = { activeProfileType = it.take(24) },
                                        label = { Text("Custom profile label (optional)") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(18.dp)
                                    )
                                    Text("Digital contact card", fontWeight = FontWeight.Bold)
                                    Text("Add public social links to your profile card.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    OutlinedTextField(socialInstagram, { socialInstagram = it.take(240) }, label = { Text("Instagram URL") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp))
                                    OutlinedTextField(socialLinkedIn, { socialLinkedIn = it.take(240) }, label = { Text("LinkedIn URL") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp))
                                    OutlinedTextField(socialTwitter, { socialTwitter = it.take(240) }, label = { Text("X / Twitter URL") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp))
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Column(Modifier.weight(1f)) {
                                            Text("Hide profile from new discovery", fontWeight = FontWeight.Bold)
                                            Text("Friends and existing chat contacts can still see you.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        Switch(checked = profileHidden, onCheckedChange = { profileHidden = it })
                                    }
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Column(Modifier.weight(1f)) {
                                            Text(tr("Automatic away reply"), fontWeight = FontWeight.Bold)
                                            Text(tr("Reply when you are unavailable."), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        Switch(checked = awayReplyEnabled, onCheckedChange = { awayReplyEnabled = it })
                                    }
                                    if (awayReplyEnabled) {
                                        OutlinedTextField(
                                            value = awayReplyText,
                                            onValueChange = { awayReplyText = it.take(240) },
                                            label = { Text(tr("Away reply message")) },
                                            placeholder = { Text("I am offline right now. I will reply later.") },
                                            modifier = Modifier.fillMaxWidth(),
                                            maxLines = 3,
                                            shape = RoundedCornerShape(18.dp)
                                        )
                                        OutlinedTextField(
                                            value = awayReplyUntilText,
                                            onValueChange = { awayReplyUntilText = it.take(16) },
                                            label = { Text("Active until (yyyy-MM-dd HH:mm, optional)") },
                                            singleLine = true,
                                            modifier = Modifier.fillMaxWidth(),
                                            shape = RoundedCornerShape(18.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(10.dp))
                                    Text(tr("Cover photo"), fontWeight = FontWeight.Bold, modifier = Modifier.align(Alignment.Start))
                                    Box(Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(20.dp)).background(Brush.linearGradient(listOf(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.secondaryContainer))), contentAlignment = Alignment.Center) {
                                        ProfileCoverArt(inputCoverUrl, user.uid, Modifier.fillMaxSize(), coverScale, coverOffsetY)
                                        if (isUploadingCover) CircularProgressIndicator()
                                    }
                                    OutlinedButton(onClick = { coverLauncher.launch("image/*") }, enabled = !isUploadingCover, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Outlined.UploadFile, null); Spacer(Modifier.width(6.dp)); Text(if (inputCoverUrl.isBlank()) "Upload cover photo" else "Replace cover photo") }
                                    CoverPresetPicker(selectedUrl = inputCoverUrl, onSelect = { inputCoverUrl = it; coverScale = 1f; coverOffsetY = 0f })
                                    if (inputCoverUrl.isNotBlank() && !inputCoverUrl.startsWith("preset:")) {
                                        Text(tr("Zoom"), fontSize = 11.sp); Slider(coverScale, { coverScale = it }, valueRange = 1f..2f)
                                        Text(tr("Vertical position"), fontSize = 11.sp); Slider(coverOffsetY, { coverOffsetY = it }, valueRange = -1f..1f)
                                    }
                                    Spacer(modifier = Modifier.height(14.dp))

                                    Button(
                                        onClick = {
                                            if (inputName.isBlank()) {
                                                Toast.makeText(context, "Name cannot be empty", Toast.LENGTH_SHORT).show()
                                                return@Button
                                            }
                                            viewModel.updateUserProfile(
                                                name = inputName,
                                                dob = inputDob,
                                                profileImageUrl = inputProfileUrl,
                                                bio = inputBio,
                                                coverImageUrl = inputCoverUrl,
                                                coverScale = coverScale,
                                                coverOffsetY = coverOffsetY,
                                                profileHidden = profileHidden,
                                                activeProfileType = activeProfileType,
                                                pronouns = inputPronouns.trim(),
                                                professionalTitle = inputProfessionalTitle.trim(),
                                                publicContactEmail = inputPublicContactEmail.trim(),
                                                awayReplyEnabled = awayReplyEnabled,
                                                awayReplyText = awayReplyText,
                                                awayReplyUntil = awayReplyUntilText.trim().takeIf { it.isNotBlank() }?.let { value -> runCatching { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).parse(value)?.time ?: 0L }.getOrDefault(0L) } ?: 0L,
                                                socialLinks = mapOf("instagram" to socialInstagram.trim(), "linkedin" to socialLinkedIn.trim(), "twitter" to socialTwitter.trim()),
                                                onSuccess = {
                                                    Toast.makeText(context, "Profile details updated!", Toast.LENGTH_SHORT).show()
                                                },
                                                onFailure = { err ->
                                                    Toast.makeText(context, "Update failed: $err", Toast.LENGTH_SHORT).show()
                                                }
                                            )
                                        },
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(tr("Save Changes"), fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                        }

                        if (settingsPage == "privacy") {
                        Card(shape = RoundedCornerShape(28.dp), modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Outlined.Lock, null, tint = MaterialTheme.colorScheme.primary)
                                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                        Text(tr("App lock"), fontWeight = FontWeight.Bold)
                                        Text(if (lockEnabled) "PIN and notification privacy enabled" else "Protect Convo Chat with PIN or biometrics", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Switch(checked = lockEnabled, onCheckedChange = {
                                        if (it) showLockSetup = true else { AppLockManager.disable(context); lockEnabled = false }
                                    })
                                }
                                if (lockEnabled && AppLockManager.canUseBiometric(context)) {
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Text(tr("Biometric unlock"), Modifier.weight(1f))
                                        Switch(AppLockManager.isBiometricEnabled(context), { AppLockManager.setBiometric(context, it) })
                                    }
                                }
                            }
                        }

                        Card(shape = RoundedCornerShape(28.dp), modifier = Modifier.fillMaxWidth().bringIntoViewRequester(privacySectionRequester)) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Outlined.Security, null, tint = MaterialTheme.colorScheme.primary)
                                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                        Text(tr("Privacy & Security"), fontWeight = FontWeight.Bold)
                                        Text("Control presence, receipts, AI consent and sensitive-screen protection.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                                PrivacyToggleRow("Show online status", privacySettings.showOnlineStatus) {
                                    PrivacyPreferences.update(context) { it.copy(showOnlineStatus = !it.showOnlineStatus) }
                                }
                                PrivacyToggleRow("Show last seen", privacySettings.showLastSeen) {
                                    PrivacyPreferences.update(context) { it.copy(showLastSeen = !it.showLastSeen) }
                                }
                                PrivacyToggleRow("Show typing and read receipts", privacySettings.showTypingStatus && privacySettings.sendReadReceipts) {
                                    PrivacyPreferences.update(context) { it.copy(showTypingStatus = !it.showTypingStatus, sendReadReceipts = !it.sendReadReceipts) }
                                }
                                if (highlightAiSetting) {
                                    Row(
                                        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                                            .background(MaterialTheme.colorScheme.primary.copy(alpha = .12f))
                                            .border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(16.dp))
                                            .padding(horizontal = 10.dp, vertical = 7.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text("Allow AI processing", fontWeight = FontWeight.Bold)
                                            Text("Turn on to let the assistant process the prompts you choose to send. It cannot override the admin's global AI switch.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        Switch(privacySettings.allowAiProcessing, {
                                            PrivacyPreferences.update(context) { it.copy(allowAiProcessing = it.allowAiProcessing.not()) }
                                        })
                                    }
                                } else {
                                    PrivacyToggleRow("Allow AI processing", privacySettings.allowAiProcessing) {
                                        PrivacyPreferences.update(context) { it.copy(allowAiProcessing = !it.allowAiProcessing) }
                                    }
                                }
                                if (returnToAssistantAfterAiSetup) {
                                    OutlinedButton(
                                        onClick = { returnToAssistantAfterAiSetup = false; onAssistant() },
                                        modifier = Modifier.fillMaxWidth()
                                    ) { Icon(Icons.Default.AutoAwesome, null); Spacer(Modifier.width(7.dp)); Text("Return to AI assistant") }
                                }
                                PrivacyToggleRow("Hide notification content", privacySettings.hideNotificationContent) {
                                    PrivacyPreferences.update(context) { it.copy(hideNotificationContent = !it.hideNotificationContent) }
                                }
                                PrivacyToggleRow(
                                    "Screenshot protection",
                                    privacySettings.preventScreenshotOnSensitiveScreens,
                                    note = if (privacySettings.preventScreenshotOnSensitiveScreens)
                                        "On — screenshots and recording are blocked inside chats and calls."
                                    else
                                        "Off — screenshots and screen recording always work. Turn on to protect chats and calls."
                                ) {
                                    PrivacyPreferences.update(context) { it.copy(preventScreenshotOnSensitiveScreens = !it.preventScreenshotOnSensitiveScreens) }
                                }
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Outlined.Timer, null, tint = MaterialTheme.colorScheme.primary)
                                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                        Text(tr("Disappearing messages"), fontWeight = FontWeight.SemiBold)
                                        Text(tr("Outgoing messages hide after the selected time"), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    val expiryLabel = when (privacySettings.disappearingMessageSeconds) {
                                        10 -> "10 sec"
                                        60 -> "1 min"
                                        300 -> "5 min"
                                        3600 -> "1 hour"
                                        else -> "Off"
                                    }
                                    TextButton(onClick = {
                                        val next = when (privacySettings.disappearingMessageSeconds) {
                                            0 -> 10
                                            10 -> 60
                                            60 -> 300
                                            300 -> 3600
                                            else -> 0
                                        }
                                        PrivacyPreferences.update(context) { it.copy(disappearingMessageSeconds = next) }
                                    }) { Text(expiryLabel) }
                                }
                            }
                        }
                        }

                        if (settingsPage == "notifications") {
                        Card(shape = RoundedCornerShape(28.dp), modifier = Modifier.fillMaxWidth().bringIntoViewRequester(notificationsSectionRequester)) {
                            Column(Modifier.padding(16.dp)) {
                                Text(tr("Sounds & activity"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                Text(tr("Control notification and live typing feedback."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Outlined.NotificationsActive, null, tint = MaterialTheme.colorScheme.primary)
                                    Text(tr("Notification sounds"), Modifier.padding(start = 12.dp).weight(1f))
                                    Switch(
                                        checked = notificationSounds,
                                        onCheckedChange = { viewModel.updateSoundPreferences(it, typingSounds) }
                                    )
                                }
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Outlined.Keyboard, null, tint = MaterialTheme.colorScheme.primary)
                                    Text(tr("Typing indicator sound"), Modifier.padding(start = 12.dp).weight(1f))
                                    Switch(
                                        checked = typingSounds,
                                        onCheckedChange = { viewModel.updateSoundPreferences(notificationSounds, it) }
                                    )
                                }
                                val notificationManager = androidx.core.app.NotificationManagerCompat.from(context)
                                val systemNotificationManager = context.getSystemService(android.app.NotificationManager::class.java)
                                val appNotificationsEnabled = notificationManager.areNotificationsEnabled()
                                val callChannelImportance = if (Build.VERSION.SDK_INT >= 26) {
                                    systemNotificationManager.getNotificationChannel("convo_calls_v4")?.importance
                                        ?: android.app.NotificationManager.IMPORTANCE_HIGH
                                } else android.app.NotificationManager.IMPORTANCE_HIGH
                                val callChannelEnabled = callChannelImportance >= android.app.NotificationManager.IMPORTANCE_HIGH
                                val fullScreenAllowed = Build.VERSION.SDK_INT < 34 || systemNotificationManager.canUseFullScreenIntent()
                                val callAlertsReady = appNotificationsEnabled && callChannelEnabled && fullScreenAllowed
                                Surface(
                                    color = if (callAlertsReady) Color(0xFF1F7A4D).copy(alpha = .14f) else MaterialTheme.colorScheme.errorContainer.copy(alpha = .6f),
                                    shape = RoundedCornerShape(16.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Icon(if (callAlertsReady) Icons.Default.CheckCircle else Icons.Default.Warning, null, tint = if (callAlertsReady) Color(0xFF2CBF79) else MaterialTheme.colorScheme.error)
                                        Spacer(Modifier.width(9.dp))
                                        Column {
                                            Text(if (callAlertsReady) "Lock-screen call alerts are enabled" else "Incoming-call access needs attention", fontWeight = FontWeight.Bold)
                                            Text("Android can still choose a heads-up banner while the phone is unlocked.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                                if (!appNotificationsEnabled) {
                                    OutlinedButton(
                                        onClick = {
                                            val settingsIntent = if (Build.VERSION.SDK_INT >= 26) {
                                                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                            } else Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                                            context.startActivity(settingsIntent)
                                        }, modifier = Modifier.fillMaxWidth()
                                    ) { Icon(Icons.Default.NotificationsActive, null); Spacer(Modifier.width(8.dp)); Text(tr("Enable app notifications")) }
                                }
                                if (Build.VERSION.SDK_INT >= 26 && !callChannelEnabled) {
                                    OutlinedButton(
                                        onClick = {
                                            context.startActivity(Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                                                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                                .putExtra(Settings.EXTRA_CHANNEL_ID, "convo_calls_v4"))
                                        }, modifier = Modifier.fillMaxWidth()
                                    ) { Icon(Icons.Default.Notifications, null); Spacer(Modifier.width(8.dp)); Text(tr("Enable incoming-call channel")) }
                                }
                                if (Build.VERSION.SDK_INT >= 34 && !fullScreenAllowed) {
                                    OutlinedButton(
                                        onClick = {
                                            context.startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT).apply {
                                                data = Uri.parse("package:${context.packageName}")
                                            })
                                        }, modifier = Modifier.fillMaxWidth()
                                    ) { Icon(Icons.Default.Call, null); Spacer(Modifier.width(8.dp)); Text(tr("Allow full-screen incoming calls")) }
                                }
                            }
                        }
                        }


                        if (settingsPage == "devices") {
                        TwoFactorCard()
                        Card(shape = RoundedCornerShape(28.dp), modifier = Modifier.fillMaxWidth().bringIntoViewRequester(devicesSectionRequester)) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Default.Devices, null, tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(9.dp)); Text(tr("Devices & sessions"), fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f)); IconButton(onClick = viewModel::refreshDeviceSessions) { Icon(Icons.Default.Refresh, "Refresh") } }
                                Text("Approximate city/region comes from the connection edge. Exact home location and full IP are not stored.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                if (deviceSessions.isEmpty()) TextButton(onClick = viewModel::refreshDeviceSessions) { Text(tr("Load signed-in devices")) }
                                deviceSessions.take(3).forEach { session ->
                                    DeviceSessionRow(session = session, onDelete = { deviceSessionPendingDelete = it })
                                }
                                if (deviceSessions.size > 3) {
                                    OutlinedButton(onClick = { showAllDeviceSessions = true }, modifier = Modifier.fillMaxWidth()) {
                                        Icon(Icons.Default.MoreHoriz, null); Spacer(Modifier.width(7.dp)); Text("More devices (${deviceSessions.size - 3})")
                                    }
                                }
                                if (deviceSessions.isNotEmpty()) {
                                    TextButton(onClick = { showClearDeviceHistoryDialog = true }, modifier = Modifier.fillMaxWidth()) {
                                        Icon(Icons.Default.ClearAll, null)
                                        Spacer(Modifier.width(7.dp))
                                        Text(tr("Delete all device history"))
                                    }
                                }
                                Button(onClick = { viewModel.logout { onSignOut() } }, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.SwitchAccount, null); Spacer(Modifier.width(7.dp)); Text(tr("Switch account")) }
                                OutlinedButton(onClick = { viewModel.logoutAllDevices { ok, message -> Toast.makeText(context, message, Toast.LENGTH_LONG).show(); if (ok) onSignOut() } }, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.Logout, null); Spacer(Modifier.width(7.dp)); Text(tr("Log out all devices")) }
                                TextButton(onClick = { showReportDialog = true }, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.ReportProblem, null); Spacer(Modifier.width(7.dp)); Text("Report a problem to AI/Admin") }
                            }
                        }
                        }

                        if (showAllDeviceSessions) {
                            AlertDialog(
                                onDismissRequest = { showAllDeviceSessions = false },
                                title = { Text(tr("All signed-in devices")) },
                                text = {
                                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.heightIn(max = 520.dp)) {
                                        items(deviceSessions, key = { it.sessionId }) { session -> DeviceSessionRow(session = session, onDelete = { deviceSessionPendingDelete = it }) }
                                    }
                                },
                                confirmButton = { TextButton(onClick = { showAllDeviceSessions = false }) { Text(tr("Done")) } }
                            )
                        }
                        if (showClearDeviceHistoryDialog) {
                            AlertDialog(
                                onDismissRequest = { showClearDeviceHistoryDialog = false },
                                title = { Text("Delete all device history?") },
                                text = { Text("Every saved device-session record will be deleted from the database. This does not sign you out of the current device.") },
                                confirmButton = {
                                    TextButton(onClick = {
                                        showClearDeviceHistoryDialog = false
                                        viewModel.clearDeviceSessions { _, message -> Toast.makeText(context, message, Toast.LENGTH_LONG).show() }
                                    }) { Text(tr("Delete all"), color = MaterialTheme.colorScheme.error) }
                                },
                                dismissButton = { TextButton(onClick = { showClearDeviceHistoryDialog = false }) { Text(tr("Cancel")) } }
                            )
                        }
                        deviceSessionPendingDelete?.let { session ->
                            AlertDialog(
                                onDismissRequest = { deviceSessionPendingDelete = null },
                                title = { Text("Delete device history?") },
                                text = { Text("${session.deviceName} will be removed from the database and this device list.") },
                                confirmButton = {
                                    TextButton(onClick = {
                                        deviceSessionPendingDelete = null
                                        viewModel.deleteDeviceSession(session.sessionId) { ok, message -> Toast.makeText(context, message, Toast.LENGTH_LONG).show() }
                                    }) { Text(tr("Delete"), color = MaterialTheme.colorScheme.error) }
                                },
                                dismissButton = { TextButton(onClick = { deviceSessionPendingDelete = null }) { Text(tr("Cancel")) } }
                            )
                        }

                        if (settingsPage == "smart") {
                            SmartSettingsPage()
                        }

                        if (settingsPage == "language") {
                            LanguageSettingsPage()
                        }

                        if (settingsPage == "blocked") {
                        // 3. Blocked Users Management
                        val allUsers by viewModel.usersState.collectAsState()
                        currentUser?.let { user ->
                            val blockedUsersList = allUsers.filter { user.blockedUsers.contains(it.uid) }
                            Spacer(modifier = Modifier.height(16.dp))
                            Card(
                                shape = RoundedCornerShape(28.dp),
                                modifier = Modifier.fillMaxWidth().bringIntoViewRequester(blockedSectionRequester),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
                            ) {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    Text(
                                        text = "Blocked Contacts (${blockedUsersList.size})",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = "Manage your blocked contacts. Tap unblock to resume chatting.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )

                                    Spacer(modifier = Modifier.height(12.dp))

                                    if (blockedUsersList.isEmpty()) {
                                        Text(
                                            text = "No blocked contacts.",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(vertical = 8.dp)
                                        )
                                    } else {
                                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            blockedUsersList.forEach { blockedUser ->
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(18.dp))
                                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.SpaceBetween
                                                ) {
                                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                                        AsyncImage(
                                                            model = blockedUser.profileImageUrl.ifBlank { null },
                                                            contentDescription = null,
                                                            error = painterResource(id = R.drawable.img_app_logo),
                                                            modifier = Modifier
                                                                .size(36.dp)
                                                                .clip(CircleShape)
                                                        )
                                                        Spacer(modifier = Modifier.width(10.dp))
                                                        Text(blockedUser.name, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                                    }

                                                    TextButton(
                                                        onClick = {
                                                            viewModel.unblockUser(blockedUser.uid) {
                                                                Toast.makeText(context, "${blockedUser.name} Unblocked", Toast.LENGTH_SHORT).show()
                                                            }
                                                        }
                                                    ) {
                                                        Text(tr("Unblock"), color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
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
                6 -> {
                    if (!flagshipConfig.reelsEnabled && !isAdmin) {
                        LaunchedEffect(Unit) { viewModel.setCurrentTab(0) }
                    } else if (flagshipConfig.tiktokModeEnabled) {
                        TikTokBrowserScreen(onClose = { viewModel.setCurrentTab(0) })
                    } else {
                        ReelsFeedScreen(
                            posts = posts,
                            users = allUsers,
                            viewModel = viewModel,
                            initialPostId = selectedReelPostId,
                            onProfileSelected = onProfileSelected,
                            onCreateReel = { viewModel.prepareComposer("reel"); onCreatePost() },
                            onClose = { viewModel.setCurrentTab(0) },
                            onPremium = onPremium,
                            enabledProviders = ReelsProviders.enabledIds(flagshipConfig)
                        )
                    }
                }
                7 -> AdminAnalyticsDashboard(
                    users = allUsers,
                    posts = posts,
                    stories = stories,
                    reports = adminReports,
                    onRefreshReports = { viewModel.loadAdminReports() },
                    onOpenControlCenter = { viewModel.setCurrentTab(3) }
                )
                5 -> {
                    var peopleQuery by remember { mutableStateOf("") }
                    val visiblePeople = allUsers.filter {
                        peopleQuery.isBlank() || it.name.contains(peopleQuery, true) || it.username.contains(peopleQuery, true)
                    }.sortedWith(
                        compareByDescending<User> { it.role == "moderator" }
                            .thenByDescending { it.isPremium && (it.premiumPlan == "lifetime" || it.premiumUntil > System.currentTimeMillis()) }
                            .thenByDescending { it.createdAt }
                    )
                    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                        Spacer(Modifier.height(12.dp))
                        Text(tr("Discover people"), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        Text(tr("Find new accounts and build your circle."), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(12.dp))
                        OutlinedTextField(
                            value = peopleQuery,
                            onValueChange = { peopleQuery = it },
                            modifier = Modifier.fillMaxWidth(),
                            leadingIcon = { Icon(Icons.Default.Search, null) },
                            placeholder = { Text(tr("Search people")) },
                            singleLine = true,
                            shape = CircleShape
                        )
                        Spacer(Modifier.height(12.dp))
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(visiblePeople, key = { it.uid }) { person ->
                                val isFriend = currentUser?.friends?.contains(person.uid) == true
                                val isFollowing = currentUser?.following?.contains(person.uid) == true
                                val isRequested = sentFriendRequests.contains("${currentUser?.uid}_${person.uid}")
                                Card(shape = RoundedCornerShape(24.dp)) {
                                    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                        AsyncImage(
                                            model = person.profileImageUrl.ifBlank { null },
                                            contentDescription = person.name,
                                            error = painterResource(R.drawable.img_app_logo),
                                            modifier = Modifier.size(54.dp).clip(CircleShape).clickable { onProfileSelected(person) }
                                        )
                                        Spacer(Modifier.width(12.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(person.name, fontWeight = FontWeight.Bold)
                                            Text("@${person.username}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                                            MutualFriendsLine(person, currentUser?.friends?.toSet().orEmpty(), allUsers, fallback = "${person.friends.size} friends")
                                        }
                                        IconButton(onClick = { viewModel.toggleFollow(person) }) {
                                            Icon(if (isFollowing) Icons.Default.PersonRemove else Icons.Default.PersonAdd, if (isFollowing) "Unfollow" else "Follow", tint = MaterialTheme.colorScheme.primary)
                                        }
                                        when {
                                            isFriend -> AssistChip(onClick = { onUserSelected(person) }, label = { Text(tr("Message")) })
                                            isRequested -> OutlinedButton(onClick = {
                                                viewModel.cancelFriendRequest(person.uid) { ok ->
                                                    Toast.makeText(context, if (ok) "Request cancelled" else "Could not cancel", Toast.LENGTH_SHORT).show()
                                                }
                                            }) { Text(tr("Cancel")) }
                                            else -> Button(onClick = {
                                                viewModel.sendFriendRequest(person) { _, message ->
                                                    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                                                }
                                            }) { Text(tr("Add")) }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // In-app floating overlay notifications alert
            AnimatedVisibility(
                visible = inAppNotification != null,
                enter = slideInVertically(initialOffsetY = { -it }) + fadeIn(),
                exit = slideOutVertically(targetOffsetY = { -it }) + fadeOut(),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(16.dp)
            ) {
                inAppNotification?.let { notif ->
                    val sender = users.find { it.uid == notif.senderId }
                    InAppMessageBanner(
                        data = notif,
                        sender = sender,
                        onOpen = {
                            if (sender != null) onUserSelected(sender)
                            viewModel.dismissInAppNotification()
                        },
                        onDismiss = { viewModel.dismissInAppNotification() }
                    )
                }
            }
        }
    }

    // A valid published update has the highest priority. The dialog is truly
    // blocking for every non-admin user until PackageManager confirms install.
    // A maintenance timer ends maintenance automatically for users when it reaches zero.
    var maintenanceExpired by remember(flagshipConfig.maintenanceEndsAt) { mutableStateOf(false) }
    LaunchedEffect(flagshipConfig.maintenanceEndsAt) {
        val end = flagshipConfig.maintenanceEndsAt
        if (end > 0L) {
            val wait = end - System.currentTimeMillis()
            if (wait > 0L) kotlinx.coroutines.delay(wait)
            maintenanceExpired = true
        }
    }

    if (coachTourActive && currentTab != 6) {
        CoachMarkOverlay(CoachTour.homeSteps, onFinish = { coachTourActive = false })
    }
    if (showAppGuide) OfflineAppGuideDialog(onDismiss = { showAppGuide = false })
    if (showVersionWelcome && !updateRequired && (!flagshipConfig.maintenanceMode || maintenanceExpired)) {
        val welcomePrefs = remember(context) { context.getSharedPreferences("convo_update_welcome", Context.MODE_PRIVATE) }
        val markWelcomeSeen = {
            welcomePrefs.edit().putInt("seen_version_code", com.ebchat.BuildConfig.VERSION_CODE).apply()
            showVersionWelcome = false
        }
        AppVersionWelcomeDialog(
            versionName = com.ebchat.BuildConfig.VERSION_NAME,
            onStartTour = {
                markWelcomeSeen()
                viewModel.setCurrentTab(0)
                CoachTour.requestReplay()
            },
            onReadGuide = {
                markWelcomeSeen()
                CoachTour.markDone(context)
                showAppGuide = true
            },
            onDismiss = {
                markWelcomeSeen()
                CoachTour.markDone(context)
            }
        )
    }

    if (updateRequired) {
        FlagshipUpdateDialog(flagshipConfig, mandatory = true, onLater = {})
    } else if (!isAdmin && flagshipConfig.maintenanceMode && !maintenanceExpired) {
        Dialog(onDismissRequest = {}, properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false, usePlatformDefaultWidth = false)) {
            MaintenanceCountdownCard(
                title = flagshipConfig.maintenanceTitle.ifBlank { "Convo Chat maintenance" },
                message = flagshipConfig.noticeBody.ifBlank { "We are preparing a better Convo Chat experience. Please try again later." },
                endsAt = flagshipConfig.maintenanceEndsAt,
                startedAt = flagshipConfig.updatedAt
            )
        }
    } else if (flagshipConfig.noticeEnabled && !dismissNotice && flagshipConfig.noticeTitle.isNotBlank()) {
        AnimatedGlobalNotice(
            title = flagshipConfig.noticeTitle,
            body = flagshipConfig.noticeBody,
            onDismiss = { dismissNotice = true }
        )
    }

    if (showLockDisableConfirm) {
        AlertDialog(
            onDismissRequest = { showLockDisableConfirm = false },
            title = { Text("Turn off app lock?") },
            text = { Text("Your app PIN and biometric lock will be disabled on this device.") },
            confirmButton = { TextButton(onClick = { AppLockManager.disable(context); lockEnabled = false; showLockDisableConfirm = false }) { Text("Turn off") } },
            dismissButton = { TextButton(onClick = { showLockDisableConfirm = false }) { Text(tr("Cancel")) } }
        )
    }

    if (showLockSetup) {
        var pin by remember { mutableStateOf("") }
        var confirmPin by remember { mutableStateOf("") }
        var biometric by remember { mutableStateOf(AppLockManager.canUseBiometric(context)) }
        AlertDialog(
            onDismissRequest = { showLockSetup = false },
            title = { Text("Set Convo Chat lock", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Choose a 4–8 digit PIN. Notification content will be hidden while lock is enabled.")
                    OutlinedTextField(pin, { pin = it.filter(Char::isDigit).take(8) }, label = { Text(tr("PIN")) }, singleLine = true)
                    OutlinedTextField(confirmPin, { confirmPin = it.filter(Char::isDigit).take(8) }, label = { Text(tr("Confirm PIN")) }, singleLine = true)
                    if (AppLockManager.canUseBiometric(context)) {
                        Row(verticalAlignment = Alignment.CenterVertically) { Text("Enable biometric unlock", Modifier.weight(1f)); Switch(biometric, { biometric = it }) }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (pin == confirmPin && AppLockManager.setLock(context, pin, biometric)) {
                        lockEnabled = true; showLockSetup = false
                    } else Toast.makeText(context, "PINs must match and contain 4–8 digits", Toast.LENGTH_LONG).show()
                }) { Text(tr("Enable lock")) }
            },
            dismissButton = { TextButton(onClick = { showLockSetup = false }) { Text(tr("Cancel")) } }
        )
    }

    if (showGlobalSearch) {
        SmartSearchDialog(
            users = allUsers,
            posts = posts,
            onProfileSelected = {
                showGlobalSearch = false
                onProfileSelected(it)
            },
            onPostSelected = {
                showGlobalSearch = false
                onPostSelected(it)
            },
            onDismiss = { showGlobalSearch = false }
        )
    }

    if (showActivityCenter) {
        ActivityCenterDialog(
            notifications = activityNotifications,
            requests = friendRequests,
            messageRequests = messageRequests,
            onDismiss = { showActivityCenter = false },
            onAccept = { viewModel.respondToFriendRequest(it, true) },
            onReject = { viewModel.respondToFriendRequest(it, false) },
            onAcceptMessage = { viewModel.respondToMessageRequest(it, true) },
            onReplyMessage = { request, reply -> viewModel.replyToMessageRequest(request, reply) },
            onRejectMessage = { viewModel.respondToMessageRequest(it, false) }
        )
    }

    // CREATE GROUP DIALOG (Renders users multi selection nicely)

    if (showCreateGroupDialog) {
        var groupName by remember { mutableStateOf("") }
        var groupPicUrl by remember { mutableStateOf("") }
        val selectedMembers = remember { mutableStateListOf<String>() }
        var memberQuery by remember { mutableStateOf("") }
        var isUploadingGroupPic by remember { mutableStateOf(false) }
        val memberFriendIds = remember(currentUser, allUsers) {
            val me = currentUser
            if (me == null) emptySet() else (me.friends + allUsers.filter { me.uid in it.friends }.map { it.uid }).toSet()
        }
        val selectableMembers = remember(allUsers, memberFriendIds, memberQuery) {
            val query = memberQuery.trim().removePrefix("@").lowercase()
            allUsers.asSequence().filter { it.uid in memberFriendIds }
                .distinctBy { it.uid }
                .filter { query.isBlank() || it.name.lowercase().contains(query) || it.username.lowercase().contains(query) }
                .sortedBy { it.name.lowercase() }.toList()
        }

        val imagePicker = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.GetContent()
        ) { uri: Uri? ->
            if (uri != null) {
                isUploadingGroupPic = true
                try {
                    val inputStream: InputStream? = context.contentResolver.openInputStream(uri)
                    val bytes = inputStream?.readBytes()
                    if (bytes != null) {
                        viewModel.uploadFileToSupabase(
                            bucket = "avatars",
                            fileName = "group_${System.currentTimeMillis()}.jpg",
                            fileBytes = bytes,
                            contentType = "image/jpeg",
                            onSuccess = { publicUrl ->
                                isUploadingGroupPic = false
                                groupPicUrl = publicUrl
                                Toast.makeText(context, "Group profile photo selected!", Toast.LENGTH_SHORT).show()
                            },
                            onFailure = { err ->
                                isUploadingGroupPic = false
                                Toast.makeText(context, "Upload failed: $err", Toast.LENGTH_SHORT).show()
                            }
                        )
                    }
                } catch (e: Exception) {
                    isUploadingGroupPic = false
                }
            }
        }

        AlertDialog(
            onDismissRequest = { showCreateGroupDialog = false },
            title = { Text(tr("Create a group"), fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 400.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        value = groupName,
                        onValueChange = { groupName = it },
                        placeholder = { Text(tr("Group Name")) },
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(onClick = { imagePicker.launch("image/*") }) {
                            Icon(Icons.Default.AddAPhoto, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Pick Group Icon")
                        }

                        if (groupPicUrl.isNotBlank()) {
                            Text("Icon selected!", color = Color(0xFF4CAF50), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    if (isUploadingGroupPic) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp))
                    }

                    Text("Select friends", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                    OutlinedTextField(
                        value = memberQuery,
                        onValueChange = { memberQuery = it },
                        modifier = Modifier.fillMaxWidth(),
                        leadingIcon = { Icon(Icons.Default.Search, null) },
                        placeholder = { Text("Search friends") },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp)
                    )
                    if (selectableMembers.isEmpty()) {
                        Text(if (memberFriendIds.isEmpty()) "Add friends before inviting people to a group." else "No friends match this search.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    }

                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(selectableMembers, key = { it.uid }) { user ->
                            val isSelected = selectedMembers.contains(user.uid)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(if (isSelected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                                    .clickable {
                                        if (isSelected) {
                                            selectedMembers.remove(user.uid)
                                        } else {
                                            selectedMembers.add(user.uid)
                                        }
                                    }
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(checked = isSelected, onCheckedChange = null)
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(user.name, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (groupName.isNotBlank()) {
                            viewModel.createGroup(groupName, groupPicUrl, selectedMembers.toList()) { newGroup ->
                                onGroupSelected(newGroup)
                            }
                            showCreateGroupDialog = false
                        }
                    },
                    enabled = !isUploadingGroupPic
                ) {
                    Text(tr("Create"), fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreateGroupDialog = false }) {
                    Text(tr("Cancel"))
                }
            }
        )
    }

    if (showFunCampaign) FridayFunDialog(flagshipConfig.funCampaignTitle, flagshipConfig.funCampaignBody) { funPrefs.edit().putBoolean(funKey, true).apply(); showFunCampaign=false }

    if (!showFunCampaign && showPremiumUpsell) AlertDialog(
        onDismissRequest = {},
        icon = { Icon(Icons.Default.WorkspacePremium, null, tint = Color(0xFFFFB300), modifier = Modifier.size(50.dp)) },
        title = { Text(tr("Unlock Convo Premium"), fontWeight = FontWeight.Black) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
            listOf(
                Icons.Default.Verified to "Verified Premium badge", Icons.Default.SmartToy to "Advanced AI and smart tools",
                Icons.Default.Palette to "Exclusive Liquid Glass themes", Icons.Default.Insights to "Story and creator insights",
                Icons.Default.MusicNote to "Custom call ringtone", Icons.Default.SupportAgent to "Priority Admin support"
            ).forEach { (icon, label) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(28.dp).clip(RoundedCornerShape(9.dp)).background(Brush.linearGradient(listOf(Color(0xFFFFC233), Color(0xFFFF7A59)))), contentAlignment = Alignment.Center) { Icon(icon, null, tint = Color.White, modifier = Modifier.size(16.dp)) }
                    Spacer(Modifier.width(10.dp)); Text(label)
                }
            }
        } },
        // v7.1 Phase F: "Not now" snoozes for 3 days (PremiumUpsell); opening the
        // page counts as shown too.
        confirmButton = { Button(onClick = { currentUser?.uid?.let { PremiumUpsell.markShown(context, it) }; showPremiumUpsell = false; onPremium() }) { Text(tr("View Premium")) } },
        dismissButton = { TextButton(onClick = { currentUser?.uid?.let { PremiumUpsell.markShown(context, it) }; showPremiumUpsell = false }) { Text(tr("Not now")) } }
    )

    if (showPremiumWelcome) currentUser?.let { premiumUser ->
        AlertDialog(
            onDismissRequest = {},
            icon = { Icon(Icons.Default.WorkspacePremium, null, tint = Color(0xFFFFB300), modifier = Modifier.size(54.dp)) },
            title = { Text("Congratulations!", fontWeight = FontWeight.Black, textAlign = TextAlign.Center) },
            text = { Column(horizontalAlignment = Alignment.CenterHorizontally) { Text("${premiumUser.name}, Convo Chat Premium is active!", textAlign = TextAlign.Center); Spacer(Modifier.height(10.dp)); val days = if (premiumUser.premiumPlan == "lifetime") "Lifetime" else "${((premiumUser.premiumUntil - System.currentTimeMillis()).coerceAtLeast(0) / 86_400_000L) + 1} days remaining"; Text(days, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.ExtraBold); if (premiumUser.premiumPlan == "trial") { Spacer(Modifier.height(8.dp)); Text("Your one-time 14-day free trial has started.", textAlign = TextAlign.Center) } } },
            confirmButton = { Button(onClick = { premiumWelcomeKey?.let { context.getSharedPreferences("convo_premium_welcome", Context.MODE_PRIVATE).edit().putBoolean(it, true).apply() }; showPremiumWelcome = false }) { Text(tr("Explore Premium")) } }
        )
    }

    // 14-day trial welcome — beautiful + vibration, shown once on first login.
    if (showTrialWelcome) currentUser?.let { trialUser ->
        TrialWelcomeDialog(
            userName = trialUser.name.ifBlank { "Convo user" },
            onStartTrial = {
                showTrialWelcome = false
                context.getSharedPreferences("convo_trial_welcome", Context.MODE_PRIVATE).edit().putBoolean("trial_welcome_shown_${trialUser.uid}", true).apply()
                onPremium()
            },
            onMaybeLater = {
                showTrialWelcome = false
                context.getSharedPreferences("convo_trial_welcome", Context.MODE_PRIVATE).edit().putBoolean("trial_welcome_shown_${trialUser.uid}", true).apply()
            },
            onDismiss = {
                showTrialWelcome = false
                context.getSharedPreferences("convo_trial_welcome", Context.MODE_PRIVATE).edit().putBoolean("trial_welcome_shown_${trialUser.uid}", true).apply()
            }
        )
    }

    if (showReportDialog) {
        var category by remember { mutableStateOf("app_problem") }
        var details by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showReportDialog = false },
            title = { Text("Report to Convo AI & Admin", fontWeight = FontWeight.ExtraBold) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(9.dp)) { Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf("app_problem", "user", "post", "safety").forEach { FilterChip(category == it, { category = it }, { Text(it.replace('_',' ')) }) } }; OutlinedTextField(details, { details = it.take(3000) }, label = { Text(tr("What happened?")) }, minLines = 5, modifier = Modifier.fillMaxWidth()); Text("AI can help diagnose the issue; submitting sends it to ADMIN RAKIB.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp) } },
            confirmButton = { Button(onClick = { viewModel.submitUserReport("", category, details) { ok, message -> Toast.makeText(context, message, Toast.LENGTH_LONG).show(); if (ok) showReportDialog = false } }, enabled = details.length >= 10) { Text(tr("Submit report")) } },
            dismissButton = { TextButton(onClick = { showReportDialog = false }) { Text(tr("Cancel")) } }
        )
    }

    mfaGate?.let { gate ->
        if (!forcedLogout && !accountBanned) MfaGateDialog(
            method = gate.method.ifBlank { "email" },
            maskedEmail = gate.email.ifBlank { "your e-mail" },
            onVerified = { viewModel.mfaVerified() },
            onSignOut = { viewModel.logout { onSignOut() } }
        )
    }
    if (forcedLogout && !accountBanned) AlertDialog(onDismissRequest = {}, icon = { Icon(Icons.Default.Logout, null) }, title = { Text("Signed out by admin") }, text = { Text("For security, this session was ended by the administrator. Please sign in again.") }, confirmButton = { Button(onClick = { viewModel.logout { onSignOut() } }) { Text(tr("Sign in again")) } })
    if (accountBanned) AlertDialog(onDismissRequest = {}, title = { Text(tr("Account suspended")) }, text = { Text("This account was disabled by ADMIN RAKIB after review. Contact support from another account if you believe this is a mistake.") }, confirmButton = { Button(onClick = { viewModel.logout { onSignOut() } }) { Text(tr("Sign out")) } })

    if (showAnalytics) {
        AccountAnalyticsSheet(currentUser = currentUser, posts = posts.filter { it.senderId == currentUser?.uid }, onDismiss = { showAnalytics = false })
    }

    if (showCreateHub) {
        CreateHubSheet(viewModel = viewModel, onDismiss = { showCreateHub = false }, onCreatePost = onCreatePost)
    }

    selectedStoryIndex?.let { index ->
        FullScreenStoryViewer(
            stories = storyPlaybackQueue,
            storyIndex = index,
            onPrevious = { selectedStoryIndex = (index - 1).coerceAtLeast(0) },
            onNext = {
                val next = (index + 1).coerceAtMost(storyPlaybackQueue.size)
                storyPlaybackQueue.getOrNull(next)?.let(viewModel::recordStoryView)
                selectedStoryIndex = next
            },
            onDismiss = { selectedStoryIndex = null },
            onReact = { story, emoji -> viewModel.reactToStory(story.id, emoji) },
            onComment = { story, text -> viewModel.commentOnStory(story.id, text) },
            onDelete = { story ->
                viewModel.deleteStory(story.id)
                selectedStoryIndex = null
            },
            onJumpToIndex = { idx ->
                storyPlaybackQueue.getOrNull(idx)?.let(viewModel::recordStoryView)
                selectedStoryIndex = idx
            },
            onSpotlight = { story -> viewModel.spotlightStory(story) { _, message -> Toast.makeText(context, message, Toast.LENGTH_LONG).show() } },
            onHighlight = { story -> viewModel.toggleStoryHighlight(story) { _, message -> Toast.makeText(context, message, Toast.LENGTH_LONG).show() } },
            stickerResponses = stickerResponses,
            onVotePoll = { story, sticker, option -> viewModel.voteOnPoll(story.id, sticker, option) { _, message -> Toast.makeText(context, message, Toast.LENGTH_SHORT).show() } },
            onAnswerQuestion = { story, sticker, answer -> viewModel.answerQuestion(story.id, sticker, answer) { _, message -> Toast.makeText(context, message, Toast.LENGTH_SHORT).show() } }
        )
    }

}

@Composable
fun SmartSearchDialog(
    users: List<User>,
    posts: List<Post>,
    onProfileSelected: (User) -> Unit,
    onPostSelected: (Post) -> Unit,
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    var searchFilter by remember { mutableStateOf("All") }
    val normalized = query.trim()
    val searchContext = LocalContext.current
    var recentSearches by remember { mutableStateOf(SmartSearch.recent(searchContext)) }
    val trendingTags = remember(posts) { SmartSearch.trendingTags(posts) }
    val parsedQuery = remember(normalized) { SmartSearch.parse(normalized) }
    fun rememberQuery() { SmartSearch.remember(searchContext, normalized); recentSearches = SmartSearch.recent(searchContext) }
    val matchedUsers = remember(parsedQuery, users, searchFilter) {
        if (normalized.isBlank() || (searchFilter != "All" && searchFilter != "People")) emptyList() else SmartSearch.rankUsers(parsedQuery, users).take(30)
    }
    val matchedPosts = remember(parsedQuery, posts, searchFilter) {
        if (normalized.isBlank() || searchFilter == "People") emptyList() else SmartSearch.rankPosts(parsedQuery, posts.filter { post ->
            if (post.isAdminReel && !post.postEverywhere) return@filter false
            when (searchFilter) {
                "Photos" -> post.imageUrl.isNotBlank() || post.imageUrls.isNotEmpty()
                "Videos" -> post.videoUrl.isNotBlank() || post.isReel
                "Audio" -> post.audioUrl.isNotBlank()
                else -> true
            }
        }).take(60)
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing), color = MaterialTheme.colorScheme.background) {
            Column {
                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("Search • @people • #tags") },
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                        keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { rememberQuery() }),
                        leadingIcon = { Icon(Icons.Default.Search, null) },
                        trailingIcon = {
                            if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Default.Close, "Clear") }
                        },
                        singleLine = true,
                        shape = CircleShape
                    )
                    IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, "Close search") }
                }
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf("All", "People", "Posts", "Photos", "Videos", "Audio").forEach { filter ->
                        FilterChip(
                            selected = searchFilter == filter,
                            onClick = { searchFilter = filter },
                            label = { Text(filter) }
                        )
                    }
                }
                if (normalized.isBlank()) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        if (recentSearches.isNotEmpty()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(tr("Recent"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                TextButton(onClick = { SmartSearch.clear(searchContext); recentSearches = emptyList() }) { Text(tr("Clear all")) }
                            }
                            recentSearches.forEach { recent ->
                                Row(
                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { query = recent }.padding(horizontal = 6.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Default.History, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Spacer(Modifier.width(10.dp))
                                    Text(recent, Modifier.weight(1f))
                                    IconButton(onClick = { SmartSearch.forget(searchContext, recent); recentSearches = SmartSearch.recent(searchContext) }, modifier = Modifier.size(28.dp)) {
                                        Icon(Icons.Default.Close, "Remove", modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }
                        if (trendingTags.isNotEmpty()) {
                            Text(tr("Trending this week"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                trendingTags.forEach { tag ->
                                    AssistChip(onClick = { query = "#$tag" }, label = { Text("#$tag") }, leadingIcon = { Icon(Icons.Default.TrendingUp, null, Modifier.size(16.dp)) })
                                }
                            }
                        }
                        val onlinePeople = remember(users) { users.filter { it.isOnline && (it.onlineUntil <= 0L || it.onlineUntil > System.currentTimeMillis()) }.take(12) }
                        if (onlinePeople.isNotEmpty()) {
                            Text(tr("Active now"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                onlinePeople.forEach { person ->
                                    Column(Modifier.width(64.dp).clickable { onProfileSelected(person) }, horizontalAlignment = Alignment.CenterHorizontally) {
                                        Box {
                                            AsyncImage(person.profileImageUrl.ifBlank { null }, person.name, error = painterResource(R.drawable.img_app_logo), contentScale = ContentScale.Crop, modifier = Modifier.size(54.dp).clip(CircleShape))
                                            Box(Modifier.align(Alignment.BottomEnd).size(14.dp).clip(CircleShape).background(MaterialTheme.colorScheme.background).padding(2.dp).clip(CircleShape).background(Color(0xFF22C55E)))
                                        }
                                        Text(person.name.substringBefore(' '), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                        Column(Modifier.fillMaxWidth().padding(top = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Outlined.ManageSearch, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(56.dp))
                            Text(tr("Search everything"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text("Type @name for people, #tag for hashtags. Small typos are OK.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, textAlign = TextAlign.Center)
                        }
                    }
                } else if (matchedUsers.isEmpty() && matchedPosts.isEmpty()) {
                    Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        Icon(Icons.Default.SearchOff, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(56.dp))
                        Text("No results for “$normalized”", fontWeight = FontWeight.Bold)
                        Text("Try fewer words, another spelling, or a different filter.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, textAlign = TextAlign.Center)
                    }
                } else {
                    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (matchedUsers.isNotEmpty()) {
                            item { Text(tr("People"), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary) }
                            items(matchedUsers, key = { "search_user_${it.uid}" }) { user ->
                                Row(
                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).clickable { rememberQuery(); onProfileSelected(user) }
                                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .45f)).padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    AsyncImage(user.profileImageUrl.ifBlank { null }, user.name, error = painterResource(R.drawable.img_app_logo), modifier = Modifier.size(46.dp).clip(CircleShape))
                                    Spacer(Modifier.width(10.dp))
                                    Column { Text(user.name, fontWeight = FontWeight.Bold); Text("@${user.username}", color = MaterialTheme.colorScheme.onSurfaceVariant); MutualFriendsLine(user, Mentions.friendIds, users) }
                                }
                            }
                        }
                        if (matchedPosts.isNotEmpty()) {
                            item { Text(tr("Posts & media"), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary) }
                            items(matchedPosts, key = { "search_post_${it.id}" }) { post ->
                                Card(
                                    onClick = { rememberQuery(); onPostSelected(post) },
                                    shape = RoundedCornerShape(22.dp)
                                ) {
                                    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                        when {
                                            post.imageUrl.isNotBlank() -> AsyncImage(
                                                post.imageUrl, "Photo result", contentScale = ContentScale.Crop,
                                                modifier = Modifier.size(76.dp).clip(RoundedCornerShape(16.dp))
                                            )
                                            post.videoUrl.isNotBlank() -> Box(
                                                Modifier.size(76.dp).clip(RoundedCornerShape(16.dp)).background(Color.Black),
                                                contentAlignment = Alignment.Center
                                            ) { Icon(Icons.Default.PlayArrow, null, tint = Color.White, modifier = Modifier.size(36.dp)) }
                                            else -> Box(Modifier.size(76.dp).clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
                                                Icon(Icons.Outlined.Article, null)
                                            }
                                        }
                                        Spacer(Modifier.width(12.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(post.title.ifBlank { post.senderName }, fontWeight = FontWeight.Bold)
                                            Text(post.text, maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            when {
                                                post.videoUrl.isNotBlank() || post.isReel -> Text("Video • tap to play", color = MaterialTheme.colorScheme.primary, fontSize = 11.sp)
                                                post.imageUrl.isNotBlank() || post.imageUrls.isNotEmpty() -> Text(tr("Photo"), color = MaterialTheme.colorScheme.primary, fontSize = 11.sp)
                                                post.audioUrl.isNotBlank() -> Text("Audio post", color = MaterialTheme.colorScheme.primary, fontSize = 11.sp)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        if (matchedUsers.isEmpty() && matchedPosts.isEmpty()) {
                            item {
                                Box(Modifier.fillParentMaxHeight(.7f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                    Text("No results for “$normalized”", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ActivityCenterDialog(
    notifications: List<ActivityNotification>,
    requests: List<FriendRequest>,
    messageRequests: List<MessageRequest>,
    onDismiss: () -> Unit,
    onAccept: (FriendRequest) -> Unit,
    onReject: (FriendRequest) -> Unit,
    onAcceptMessage: (MessageRequest) -> Unit,
    onReplyMessage: (MessageRequest, String) -> Unit,
    onRejectMessage: (MessageRequest) -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing),
            color = MaterialTheme.colorScheme.background,
            shape = RoundedCornerShape(0.dp)
        ) {
            Column {
                var activityFilter by remember { mutableStateOf("all") }
                ActivityNovaHeader(notifications, requests.size + messageRequests.size, onDismiss)
                if (notifications.isEmpty() && requests.isEmpty() && messageRequests.isEmpty()) {
                    Column(
                        Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(Icons.Outlined.NotificationsNone, null, Modifier.size(64.dp), tint = MaterialTheme.colorScheme.primary.copy(alpha = .5f))
                        Spacer(Modifier.height(12.dp))
                        Text(tr("No activity yet"), fontWeight = FontWeight.Bold)
                        Text("Likes, comments, views and requests appear here.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (requests.isNotEmpty()) {
                            item { Text(tr("Friend requests"), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary) }
                            items(requests, key = { "request_${it.id}" }) { request ->
                                Card(shape = RoundedCornerShape(24.dp)) {
                                    Column(Modifier.padding(14.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            AsyncImage(
                                                model = request.senderImageUrl.ifBlank { null },
                                                contentDescription = request.senderName,
                                                error = painterResource(R.drawable.img_app_logo),
                                                modifier = Modifier.size(48.dp).clip(CircleShape)
                                            )
                                            Spacer(Modifier.width(12.dp))
                                            Column(Modifier.weight(1f)) {
                                                Text(request.senderName, fontWeight = FontWeight.Bold)
                                                Text(tr("sent you a friend request"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                        }
                                        Spacer(Modifier.height(10.dp))
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Button(onClick = { onAccept(request) }, modifier = Modifier.weight(1f)) { Text(tr("Accept")) }
                                            OutlinedButton(onClick = { onReject(request) }, modifier = Modifier.weight(1f)) { Text(tr("Delete")) }
                                        }
                                    }
                                }
                            }
                        }
                        if (messageRequests.isNotEmpty()) {
                            item { Text(tr("Message requests"), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary) }
                            items(messageRequests, key = { "message_request_${it.id}" }) { request ->
                                var quickReply by remember(request.id) { mutableStateOf("") }
                                Card(shape = RoundedCornerShape(24.dp)) {
                                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                                        Text(request.senderName, fontWeight = FontWeight.Bold)
                                        Text(request.preview, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3)
                                        OutlinedTextField(quickReply, { quickReply = it.take(600) }, placeholder = { Text("Reply to auto-accept…") }, modifier = Modifier.fillMaxWidth(), maxLines = 3, shape = RoundedCornerShape(18.dp))
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Button(onClick = { if (quickReply.isNotBlank()) onReplyMessage(request, quickReply) else onAcceptMessage(request) }, modifier = Modifier.weight(1f)) { Text(if (quickReply.isBlank()) "Accept" else "Reply & Accept") }
                                            OutlinedButton(onClick = { onRejectMessage(request) }, modifier = Modifier.weight(1f)) { Text(tr("Delete")) }
                                        }
                                    }
                                }
                            }
                        }
                        if (notifications.isNotEmpty()) {
                            item(key = "activity_filters") { ActivityFilterBar(notifications, activityFilter) { activityFilter = it } }
                            activitySmartItems(filterActivity(notifications, activityFilter))
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun FullScreenStoryViewer(
    stories: List<Story>,
    storyIndex: Int,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onDismiss: () -> Unit,
    onReact: (Story, String) -> Unit,
    onComment: (Story, String) -> Unit,
    onDelete: (Story) -> Unit,
    onSpotlight: (Story) -> Unit,
    onHighlight: (Story) -> Unit = {},
    onJumpToIndex: (Int) -> Unit = {},
    // v7.2 — story stickers. The caller collects the local responses for the
    // story on screen and passes them in; votes/answers are local-only (see
    // ChatViewModel.voteOnPoll) and the counts shown are real local counts.
    stickerResponses: List<CachedStickerResponse> = emptyList(),
    onVotePoll: (Story, StorySticker, Int) -> Unit = { _, _, _ -> },
    onAnswerQuestion: (Story, StorySticker, String) -> Unit = { _, _, _ -> }
) {
    var replyText by remember(storyIndex) { mutableStateOf("") }
    // Phase B (§5): hold-to-pause, swipe-down-to-dismiss and an animated progress bar.
    var paused by remember { mutableStateOf(false) }
    var progress by remember(storyIndex) { mutableFloatStateOf(0f) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    var showMusicDetails by remember(storyIndex) { mutableStateOf(false) }
    val density = LocalDensity.current
    val dismissThresholdPx = with(density) { 120.dp.toPx() }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .graphicsLayer { translationY = dragOffsetY }
                // Swipe down to close (§5): only downward drags move the viewer, and
                // it snaps back unless the swipe passes the threshold.
                .pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onVerticalDrag = { _, dragAmount -> if (dragAmount > 0f) dragOffsetY = (dragOffsetY + dragAmount).coerceAtLeast(0f) },
                        onDragEnd = { if (dragOffsetY > dismissThresholdPx) onDismiss() else dragOffsetY = 0f }
                    )
                }
        ) {
            if (stories.isEmpty() || storyIndex >= stories.size) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable(onClick = onPrevious),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Icon(Icons.Outlined.CheckCircle, null, tint = Color.White, modifier = Modifier.size(64.dp))
                    Spacer(Modifier.height(16.dp))
                    Text(tr("No more stories"), color = Color.White, style = MaterialTheme.typography.headlineSmall)
                    Spacer(Modifier.height(8.dp))
                    Text("Tap to view the previous story", color = Color.White.copy(alpha = .65f))
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.align(Alignment.TopEnd).windowInsetsPadding(WindowInsets.statusBars).padding(12.dp)
                ) {
                    Icon(Icons.Default.Close, "Close", tint = Color.White)
                }
            } else {
                val story = stories[storyIndex]
                // Animated progress (§5): image/text stories auto-advance after 5s;
                // video stories advance on completion and the timer is only a 30s cap
                // so a stuck video never freezes the viewer. Holding pauses it.
                // v7.2: a story with stickers gets 15s so there is time to vote/answer.
                val storyDurationMs = if (story.videoUrl.isNotBlank()) 30_000L else if (story.stickers.isNotEmpty()) 15_000L else 5_000L
                LaunchedEffect(story.id, paused) {
                    if (paused) return@LaunchedEffect
                    val startedAt = System.currentTimeMillis() - (progress * storyDurationMs).toLong()
                    while (progress < 1f) {
                        delay(50)
                        progress = ((System.currentTimeMillis() - startedAt).toFloat() / storyDurationMs).coerceIn(0f, 1f)
                    }
                    onNext()
                }
                // Story music: starts with the story and stops when it closes or changes.
                if (story.audioUrl.startsWith("http") && story.videoUrl.isBlank()) {
                    DisposableEffect(story.id) {
                        com.ebchat.data.AudioStreamPlayer.play(story.audioUrl)
                        onDispose { com.ebchat.data.AudioStreamPlayer.stop() }
                    }
                }
                key(story.id) {
                    when {
                        story.videoUrl.isNotBlank() -> AndroidView(
                            factory = { context ->
                                VideoView(context).apply {
                                    setVideoPath(story.videoUrl)
                                    setOnPreparedListener { player ->
                                        player.isLooping = false
                                        start()
                                    }
                                    setOnCompletionListener { onNext() }
                                }
                            },
                            update = { video -> if (!video.isPlaying) video.start() },
                            modifier = Modifier.fillMaxSize()
                        )
                        story.imageUrl.isNotBlank() -> AsyncImage(
                            model = story.imageUrl,
                            contentDescription = "${story.senderName}'s story",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                        else -> Box(
                            Modifier.fillMaxSize().background(
                                // v7.3 warm glass: text stories sit on the warm
                                // peach -> coral -> pink gradient, matching the composer preview.
                                Brush.verticalGradient(listOf(WarmGlassTokens.Coral, WarmGlassTokens.Pink, WarmGlassTokens.VioletDeep))
                            ),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                story.text,
                                color = Color.White,
                                style = MaterialTheme.typography.headlineMedium,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(32.dp)
                            )
                        }
                    }
                }

                Box(
                    Modifier.fillMaxSize().background(
                        Brush.verticalGradient(
                            0f to Color.Black.copy(alpha = .62f),
                            .28f to Color.Transparent,
                            .68f to Color.Transparent,
                            1f to Color.Black.copy(alpha = .78f)
                        )
                    )
                )

                // Tap left/right to move, hold to pause (§5): the press pauses the
                // progress timer until the finger lifts; a quick tap still navigates.
                Row(Modifier.fillMaxSize().pointerInput(storyIndex) {
                    detectTapGestures(
                        onTap = { offset -> if (offset.x < size.width / 2) onPrevious() else onNext() },
                        onPress = { paused = true; tryAwaitRelease(); paused = false }
                    )
                }) {}

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .windowInsetsPadding(WindowInsets.statusBars)
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        stories.forEachIndexed { index, _ ->
                            LinearProgressIndicator(
                                progress = {
                                    when {
                                        index < storyIndex -> 1f
                                        index == storyIndex -> progress
                                        else -> 0f
                                    }
                                },
                                modifier = Modifier.weight(1f).height(3.dp).clip(CircleShape),
                                color = Color.White,
                                trackColor = Color.White.copy(alpha = .25f)
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AsyncImage(
                            model = story.senderProfilePic.ifBlank { null },
                            contentDescription = story.senderName,
                            error = painterResource(R.drawable.img_app_logo),
                            modifier = Modifier.size(42.dp).clip(CircleShape).border(2.dp, Color.White, CircleShape)
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(story.senderName, color = Color.White, fontWeight = FontWeight.Bold)
                            Text(
                                SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date(story.timestamp)),
                                color = Color.White.copy(alpha = .68f),
                                fontSize = 11.sp
                            )
                        }
                        if (story.senderId == FirebaseAuthSafe.currentUserUid()) {
                            val totalViews = story.viewCounts.values.sum()
                            val rewatches = (totalViews - story.viewers.size).coerceAtLeast(0)
                            Column(horizontalAlignment = Alignment.End) { Text("${story.viewers.size} viewers", color = Color.White, fontSize = 10.sp); Text("$rewatches rewatches", color = Color(0xFFFFD166), fontSize = 9.sp) }
                            IconButton(onClick = { onSpotlight(story) }) { Icon(Icons.Default.AutoAwesome, "Weekly story spotlight", tint = Color(0xFFFFD166)) }
                            // Phase F (§8.4): Premium highlight — pin this story so it never expires.
                            IconButton(onClick = { onHighlight(story) }) { Icon(if (story.highlighted) Icons.Default.Star else Icons.Default.StarOutline, if (story.highlighted) "Remove story highlight" else "Highlight story (Premium)", tint = Color(0xFFFFD166)) }
                            IconButton(onClick = { onDelete(story) }) {
                                Icon(Icons.Outlined.Delete, "Delete story", tint = Color.White)
                            }
                        }
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Default.Close, "Close", tint = Color.White)
                        }
                    }
                }

                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.navigationBars)
                        .padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    if (story.text.isNotBlank() && (story.imageUrl.isNotBlank() || story.videoUrl.isNotBlank())) {
                        Text(
                            story.text,
                            color = Color.White,
                            textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.titleMedium
                        )
                        Spacer(Modifier.height(14.dp))
                    }
                    // v7.2 — interactive stickers (Poll / Question / Countdown).
                    // Rendered above the reactions so they stay tappable: this
                    // bottom column sits on top of the tap-to-navigate layer,
                    // like the reply field below it. Counts are real local
                    // counts only — the card itself says so.
                    if (story.stickers.isNotEmpty()) {
                        val myUid = FirebaseAuthSafe.currentUserUid()
                        story.stickers.forEach { sticker ->
                            StoryStickerCard(
                                sticker = sticker,
                                myUid = myUid,
                                responses = stickerResponses,
                                isOwnStory = story.senderId == myUid,
                                onVote = { option -> onVotePoll(story, sticker, option) },
                                onAnswer = { answer -> onAnswerQuestion(story, sticker, answer) }
                            )
                            Spacer(Modifier.height(10.dp))
                        }
                    }
                    // Story music (§5): shown only when the story has a song — never an
                    // empty section. Tap opens the song details.
                    if (story.audioUrl.isNotBlank() || story.audioTitle.isNotBlank()) {
                        Surface(
                            onClick = { showMusicDetails = true },
                            color = WarmGlassTokens.Coral.copy(alpha = .32f),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = .35f)),
                            shape = CircleShape
                        ) {
                            Row(Modifier.padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.MusicNote, null, tint = Color.White, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = story.audioTitle.ifBlank { "Music" } + if (story.audioArtist.isNotBlank()) " · ${story.audioArtist}" else "",
                                    color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        listOf("👍", "❤️", "😂", "😮", "😢", "💖✨").forEach { emoji ->
                            Surface(
                                onClick = { onReact(story, emoji) },
                                color = WarmGlassTokens.Coral.copy(alpha = .28f),
                                border = BorderStroke(1.dp, Color.White.copy(alpha = .30f)),
                                shape = CircleShape
                            ) {
                                Text(emoji, fontSize = 18.sp, modifier = Modifier.padding(9.dp))
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = replyText,
                            onValueChange = { replyText = it },
                            placeholder = { Text(tr("Reply to story…"), color = Color.White.copy(alpha = .7f)) },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            shape = CircleShape,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White,
                                focusedBorderColor = Color.White.copy(alpha = .75f),
                                unfocusedBorderColor = Color.White.copy(alpha = .35f),
                                focusedContainerColor = Color.Black.copy(alpha = .25f),
                                unfocusedContainerColor = Color.Black.copy(alpha = .25f)
                            )
                        )
                        IconButton(
                            onClick = {
                                if (replyText.isNotBlank()) {
                                    onComment(story, replyText.trim())
                                    replyText = ""
                                }
                            },
                            modifier = Modifier.padding(start = 8.dp).background(Color.White, CircleShape)
                        ) {
                            Icon(Icons.Default.Send, "Send reply", tint = Color.Black)
                        }
                    }
                }
                // Song details (§5): title / artist / provider, plus other stories
                // with the same song — tapping one jumps straight to it.
                if (showMusicDetails) {
                    val sameSong = stories.withIndex().filter { (i, s) -> i != storyIndex && s.audioUrl.isNotBlank() && s.audioUrl == story.audioUrl }
                    AlertDialog(
                        onDismissRequest = { showMusicDetails = false },
                        title = { Text(story.audioTitle.ifBlank { "Music" }, fontWeight = FontWeight.Bold) },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Artist: ${story.audioArtist.ifBlank { "Unknown artist" }}")
                                if (story.audioProvider.isNotBlank()) Text("Provider: ${story.audioProvider}")
                                if (sameSong.isNotEmpty()) {
                                    Text("More stories with this song:", fontWeight = FontWeight.Bold)
                                    sameSong.take(5).forEach { (i, s) ->
                                        TextButton(onClick = { showMusicDetails = false; onJumpToIndex(i) }) { Text(s.senderName) }
                                    }
                                }
                            }
                        },
                        confirmButton = { TextButton(onClick = { showMusicDetails = false }) { Text("Close") } }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ReelsFeedScreen(
    posts: List<Post>,
    users: List<User>,
    viewModel: ChatViewModel,
    initialPostId: String? = null,
    onProfileSelected: (User) -> Unit,
    onCreateReel: () -> Unit,
    onClose: () -> Unit,
    onPremium: () -> Unit = {},
    /** Worker provider ids the online feed may use ([ReelsProviders.enabledIds]). Empty = never call the feed. */
    enabledProviders: List<String> = ReelsProviders.allIds
) {
    val context = LocalContext.current
    // Phase F (§8.4): saved offline reels (Premium) live in this dialog.
    var showSavedReels by remember { mutableStateOf(false) }
    var savedVersion by remember { mutableIntStateOf(0) }
    var playSavedIndex by remember { mutableStateOf<Int?>(null) }
    // v7.2: online stock-video reels from the Worker (GET /reels/feed, API 56).
    // They are appended after the user's own reels and play through the same
    // Media3 cache. When the Worker is down, errors, or no provider is enabled,
    // onlineReels stays empty and the screen falls back to exactly what it
    // showed before — the user's own reels. There is no app-side direct-provider
    // feed to fall back to: the old path fetched provider pages directly only
    // for admin link imports, and provider API keys must never live in app code
    // (docs/reels-providers-v72.md).
    var onlineReels by remember { mutableStateOf<List<Post>>(emptyList()) }
    var onlineHasMore by remember { mutableStateOf(true) }
    var onlineLoading by remember { mutableStateOf(false) }
    var onlineNextPage by remember { mutableIntStateOf(1) }
    var onlineRetryAt by remember { mutableLongStateOf(0L) }
    val onlineScope = rememberCoroutineScope()
    fun loadOnlineReels() {
        if (onlineLoading || !onlineHasMore || enabledProviders.isEmpty()) return
        if (System.currentTimeMillis() < onlineRetryAt) return
        val page = onlineNextPage
        onlineLoading = true
        onlineScope.launch {
            try {
                val result = ReelsFeedClient.fetchPage(page = page, providers = enabledProviders)
                val knownIds = posts.map { it.id }.toSet() + onlineReels.map { it.id }.toSet()
                val knownUrls = posts.map { it.videoUrl }.toSet() + onlineReels.map { it.videoUrl }.toSet()
                onlineReels = onlineReels + result.posts.filter { it.id !in knownIds && it.videoUrl !in knownUrls }
                onlineHasMore = result.hasMore
                onlineNextPage = page + 1
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                // Worker down / feed error: keep the user reels; retry at most
                // once a minute when the user scrolls near the end again.
                onlineRetryAt = System.currentTimeMillis() + 60_000L
            } finally {
                onlineLoading = false
            }
        }
    }
    // Reload from page 1 whenever the enabled-provider list changes (admin switch).
    LaunchedEffect(enabledProviders) {
        onlineReels = emptyList()
        onlineHasMore = true
        onlineNextPage = 1
        onlineRetryAt = 0L
        loadOnlineReels()
    }
    val savedReels = remember(showSavedReels, savedVersion) {
        OfflineReels.list(context).map { saved ->
            Post(id = saved.postId, videoUrl = saved.file.absolutePath, senderName = "Saved reel", timestamp = saved.savedAt)
        }
    }
    val reels = remember(posts, onlineReels) {
        posts.filter { (it.videoUrl.isNotBlank() || it.thumbnailUrl.isNotBlank()) && (it.isReel || it.r2ObjectKeys.isNotEmpty()) && !it.isAdminReel }
            .sortedWith(compareByDescending<Post> { it.timestamp }.thenBy { it.id }) + onlineReels
    }
    if (reels.isEmpty()) {
        // v7.3 warm glass: the empty reels state sits on the warm gradient
        // (the wallpaper the user picked) instead of plain black.
        Column(Modifier.fillMaxSize().background(warmBackgroundBrush(context)).windowInsetsPadding(WindowInsets.statusBars).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(Icons.Default.ArrowBack, "Back", tint = WarmGlassTokens.Ink) }
                Text(tr("Reels"), color = WarmGlassTokens.Ink, fontWeight = FontWeight.Black, fontSize = 27.sp, modifier = Modifier.weight(1f))
                IconButton(onClick = onCreateReel) { Icon(Icons.Default.Add, "Create reel", tint = WarmGlassTokens.Ink) }
            }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Icon(Icons.Outlined.VideoLibrary, null, Modifier.size(72.dp), tint = WarmGlassTokens.CoralDeep)
                Spacer(Modifier.height(12.dp)); Text(tr("No reels yet"), color = WarmGlassTokens.Ink, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("Create a reel or switch feed.", color = WarmGlassTokens.InkSoft, textAlign = TextAlign.Center)
                Spacer(Modifier.height(12.dp)); Button(onClick = onCreateReel, shape = RoundedCornerShape(WarmGlassTokens.CornerPill), colors = ButtonDefaults.buttonColors(containerColor = WarmGlassTokens.CoralDeep)) { Icon(Icons.Default.Add, null); Spacer(Modifier.width(6.dp)); Text(tr("Create Reel")) }
            }
        }
        return
    }
    val startPage = remember(reels.map { it.id }, initialPostId) {
        val base = (Int.MAX_VALUE / 2).let { it - (it % reels.size) }
        base + reels.indexOfFirst { it.id == initialPostId }.coerceAtLeast(0)
    }
    val pager = rememberPagerState(initialPage = startPage, pageCount = { Int.MAX_VALUE })
    LaunchedEffect(reels, pager) {
        snapshotFlow { pager.currentPage }.collect { page ->
            VideoPlayerManager.preload(context, (1..3).map { offset -> reels[(page + offset) % reels.size].videoUrl })
            // Endless scroll: pull the next Worker page before the user runs out.
            if (page % reels.size >= reels.size - 4) loadOnlineReels()
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        VerticalPager(state = pager, modifier = Modifier.fillMaxSize(), beyondViewportPageCount = 2) { page ->
            val source = reels[page % reels.size]
            ImmersiveVideoPage(
                post = source, owner = users.find { it.uid == source.senderId },
                isActive = pager.currentPage == page, viewModel = viewModel, pageKey = page,
                onProfileSelected = { user -> VideoPlayerManager.pause(); onProfileSelected(user) },
                onPremium = onPremium
            )
        }
        IconButton(
            onClick = onClose,
            modifier = Modifier.align(Alignment.TopStart).windowInsetsPadding(WindowInsets.statusBars).padding(10.dp).background(Color(0xFF2B1A1E).copy(.45f), CircleShape).border(1.dp, Color.White.copy(.30f), CircleShape)
        ) { Icon(Icons.Default.ArrowBack, "Back", tint = Color.White) }
        if (savedReels.isNotEmpty()) {
            Surface(
                onClick = { showSavedReels = true },
                color = Color(0xFF2B1A1E).copy(.55f), shape = CircleShape,
                border = BorderStroke(1.dp, Color.White.copy(.30f)),
                modifier = Modifier.align(Alignment.TopEnd).windowInsetsPadding(WindowInsets.statusBars).padding(10.dp)
            ) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.DownloadDone, null, tint = Color(0xFFFFD166), modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Saved offline (${savedReels.size})", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
    if (showSavedReels) {
        SavedReelsDialog(
            saved = savedReels,
            onPlay = { index -> playSavedIndex = index; showSavedReels = false },
            onDelete = { post -> OfflineReels.delete(context, post.id); savedVersion++ },
            onDismiss = { showSavedReels = false }
        )
    }
    playSavedIndex?.let { index ->
        VerticalVideoFeedDialog(
            videos = savedReels,
            startIndex = index.coerceIn(savedReels.indices),
            users = users,
            viewModel = viewModel,
            onProfileSelected = onProfileSelected,
            onDismiss = { playSavedIndex = null }
        )
    }
}

/** Phase F (§8.4): the Premium member's offline shelf — play or delete saved reels. */
@Composable
private fun SavedReelsDialog(
    saved: List<Post>,
    onPlay: (Int) -> Unit,
    onDelete: (Post) -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing),
            // v7.3 warm glass: the offline shelf sits on the warm cream surface.
            color = WarmGlassTokens.Cream, shape = RoundedCornerShape(0.dp)
        ) {
            Column(Modifier.fillMaxSize().padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Saved offline", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, "Close") }
                }
                Text("Premium • plays without a connection • up to ${OfflineReels.MAX_SAVED} reels", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(12.dp))
                if (saved.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("No reels saved yet", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(saved, key = { it.id }) { post ->
                            Card(
                                shape = RoundedCornerShape(WarmGlassTokens.CornerTile),
                                colors = CardDefaults.cardColors(containerColor = WarmGlassTokens.GlassSurfaceStrong),
                                border = BorderStroke(1.dp, WarmGlassTokens.GlassBorder),
                                modifier = Modifier.fillMaxWidth().clickable { onPlay(saved.indexOf(post)) }
                            ) {
                                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(WarmGlassTokens.TilePeach), contentAlignment = Alignment.Center) {
                                        Icon(Icons.Default.PlayArrow, null, tint = WarmGlassTokens.CoralDeep)
                                    }
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(if (post.title.isNotBlank()) post.title else "Saved reel", fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault()).format(Date(post.timestamp)), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    IconButton(onClick = { onDelete(post) }) { Icon(Icons.Default.DeleteOutline, "Delete saved reel", tint = MaterialTheme.colorScheme.error) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VerticalVideoFeedDialog(
    videos: List<Post>,
    startIndex: Int,
    users: List<User>,
    viewModel: ChatViewModel,
    onProfileSelected: (User) -> Unit,
    onDismiss: () -> Unit
) {
    if (videos.isEmpty()) return
    val pagerState = rememberPagerState(initialPage = startIndex.coerceIn(videos.indices), pageCount = { videos.size })
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            VerticalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
                beyondViewportPageCount = 1
            ) { page ->
                ImmersiveVideoPage(
                    post = videos[page],
                    owner = users.find { it.uid == videos[page].senderId },
                    isActive = pagerState.currentPage == page,
                    viewModel = viewModel,
                    onProfileSelected = onProfileSelected
                )
            }
            Row(
                Modifier.align(Alignment.TopCenter).fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars).padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(color = Color.Black.copy(alpha = .36f), shape = CircleShape) {
                    Text(tr("Videos"), color = Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp))
                }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onDismiss, modifier = Modifier.background(Color.Black.copy(alpha = .42f), CircleShape)) {
                    Icon(Icons.Default.Close, "Close video feed", tint = Color.White)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ImmersiveVideoPage(
    post: Post,
    owner: User?,
    isActive: Boolean,
    viewModel: ChatViewModel,
    onProfileSelected: (User) -> Unit,
    pageKey: Int = 0,
    onPremium: () -> Unit = {}
) {
    val context = LocalContext.current
    var isPaused by remember(post.id) { mutableStateOf(false) }
    var comment by remember(post.id) { mutableStateOf("") }
    var replyingToComment by remember(post.id) { mutableStateOf<PostComment?>(null) }
    var showComments by remember(post.id) { mutableStateOf(false) }
    var showDescription by remember(post.id) { mutableStateOf(false) }
    var horizontalDrag by remember(post.id) { mutableFloatStateOf(0f) }
    var optimisticReaction by remember(post.id) { mutableStateOf<Boolean?>(null) }
    val currentUser by viewModel.currentUserState.collectAsState()
    val commentUsers by viewModel.usersState.collectAsState()
    val sentRequests by viewModel.sentFriendRequestIds.collectAsState()
    val isFriend = owner?.let { currentUser?.friends?.contains(it.uid) == true } ?: false
    val requested = owner?.let { sentRequests.contains("${currentUser?.uid}_${it.uid}") } ?: false
    val serverReacted = post.reactions.containsKey(currentUser?.uid.orEmpty())
    val reacted = optimisticReaction ?: serverReacted
    val displayedReactionCount = (post.reactions.size + when {
        optimisticReaction == true && !serverReacted -> 1
        optimisticReaction == false && serverReacted -> -1
        else -> 0
    }).coerceAtLeast(0)

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        when {
            post.videoUrl.isNotBlank() -> SharedCachedVideo(
                ownerId = "reel_${post.id}_$pageKey", videoUrl = post.videoUrl,
                thumbnailUrl = post.thumbnailUrl.ifBlank { post.imageUrl }, active = isActive,
                playWhenReady = isActive && !isPaused, sound = true, modifier = Modifier.fillMaxSize()
            )
            else -> AsyncImage(
                model = post.thumbnailUrl.ifBlank { post.imageUrl },
                contentDescription = post.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Transparent, Color.Black.copy(alpha = .78f)))))
        Box(Modifier.fillMaxSize().pointerInput(post.id) {
            detectTapGestures(onDoubleTap = {
                if (!reacted) {
                    optimisticReaction = true
                    viewModel.reactToPost(post.id, "❤️")
                }
            })
        }.pointerInput(post.id, owner?.uid) {
            detectHorizontalDragGestures(
                onHorizontalDrag = { _, amount -> horizontalDrag += amount },
                onDragCancel = { horizontalDrag = 0f },
                onDragEnd = {
                    if (horizontalDrag < -90f) owner?.let(onProfileSelected)
                    horizontalDrag = 0f
                }
            )
        })
        AnimatedVisibility(
            visible = isPaused,
            modifier = Modifier.align(Alignment.Center)
        ) {
            IconButton(
                onClick = { isPaused = false },
                modifier = Modifier.size(68.dp).background(Color(0xFF2B1A1E).copy(alpha = .55f), CircleShape).border(1.dp, Color.White.copy(.30f), CircleShape)
            ) { Icon(Icons.Default.PlayArrow, "Resume video", tint = Color.White, modifier = Modifier.size(38.dp)) }
        }
        Box(
            Modifier.fillMaxWidth().height(52.dp).align(Alignment.Center).clickable { isPaused = !isPaused }
        )

        Column(
            Modifier.align(Alignment.BottomEnd).windowInsetsPadding(WindowInsets.navigationBars).padding(end = 10.dp, bottom = 82.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            owner?.let { person ->
                Box(contentAlignment = Alignment.BottomCenter) {
                    AsyncImage(
                        person.profileImageUrl.ifBlank { null }, person.name,
                        error = painterResource(R.drawable.img_app_logo),
                        modifier = Modifier.size(44.dp).clip(CircleShape).border(2.dp, Color.White, CircleShape).clickable { onProfileSelected(person) }
                    )
                    if (person.uid != currentUser?.uid && !isFriend) {
                        Box(Modifier.offset(y = 7.dp).size(18.dp).clip(CircleShape).background(WarmGlassTokens.CoralDeep).clickable { if (requested) viewModel.cancelFriendRequest(person.uid) else viewModel.sendFriendRequest(person) }, contentAlignment = Alignment.Center) {
                            Icon(if (requested) Icons.Default.Check else Icons.Default.Add, "Follow", tint = Color.White, modifier = Modifier.size(13.dp))
                        }
                    }
                }
            }
            ReelSideAction(if (reacted) Icons.Default.Favorite else Icons.Outlined.FavoriteBorder, displayedReactionCount.toString(), if (reacted) Color(0xFFFF3F69) else Color.White) {
                optimisticReaction = !reacted; viewModel.reactToPost(post.id, "❤️")
            }
            ReelSideAction(Icons.Outlined.ChatBubbleOutline, post.comments.size.toString()) { showComments = true }
            ReelSideAction(Icons.Default.Share, "Share") {
                // v7.2: online reels share the provider page (sourceUrl) for attribution.
                val shareText = listOf(post.title, post.text, post.videoUrl, post.sourceUrl).filter { it.isNotBlank() }.joinToString("\n")
                context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, shareText) }, "Share reel"))
            }
            // Phase F (§8.4): offline save is Premium-gated for real — a free user
            // sees the lock + the Premium page, never a fake download.
            val reelScope = rememberCoroutineScope()
            var savedOffline by remember(post.id) { mutableStateOf(OfflineReels.isSaved(context, post.id)) }
            ReelSideAction(if (savedOffline) Icons.Default.DownloadDone else Icons.Default.Download, if (savedOffline) "Saved" else "Save") {
                if (savedOffline) { Toast.makeText(context, "Already saved for offline", Toast.LENGTH_SHORT).show(); return@ReelSideAction }
                if (!PremiumGate.canUse(currentUser, PremiumGate.Feature.OFFLINE_REELS_SAVE)) {
                    Toast.makeText(context, "Offline reels save is part of Convo Premium", Toast.LENGTH_LONG).show()
                    onPremium()
                    return@ReelSideAction
                }
                OfflineReels.save(context, reelScope, post) { ok, message ->
                    if (ok) savedOffline = true
                    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                }
            }
        }

        Column(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars).padding(start = 16.dp, end = 68.dp, bottom = 16.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(post.senderName, color = Color.White, fontWeight = FontWeight.ExtraBold, style = MaterialTheme.typography.titleMedium)
                if (post.feeling.isNotBlank()) Text("  • ${post.feeling}", color = Color.White.copy(alpha = .72f))
                // v7.2: online reels show their stock provider (blank for user reels).
                if (post.providerName.isNotBlank()) Text("  • ${post.providerName}", color = Color.White.copy(alpha = .72f))
            }
            if (post.title.isNotBlank()) Text(post.title, color = Color.White, fontWeight = FontWeight.Bold)
            if (post.text.isNotBlank()) Text(
                post.text, color = Color.White.copy(alpha = .88f), maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clickable { showDescription = true }
            )
            if (post.tags.isNotEmpty()) Text(post.tags.joinToString(" ") { "#$it" }, color = WarmGlassTokens.PinkPale, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }

    var reelStickersOpen by remember(post.id) { mutableStateOf(false) }
    if (showComments) {
        val commentsSheet = rememberModalBottomSheetState(skipPartiallyExpanded = false)
        ModalBottomSheet(
            onDismissRequest = { showComments = false },
            sheetState = commentsSheet,
            dragHandle = { BottomSheetDefaults.DragHandle() },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp)
        ) {
            Column(Modifier.fillMaxWidth().heightIn(min = 360.dp, max = 560.dp).padding(horizontal = 16.dp).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("Comments"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
                    Text(post.comments.size.toString(), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                }
                HorizontalDivider()
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (post.comments.isEmpty()) item { Box(Modifier.fillParentMaxWidth().padding(36.dp), contentAlignment = Alignment.Center) { Text(tr("No comments yet — start the conversation"), color = MaterialTheme.colorScheme.onSurfaceVariant) } }
                    items(post.comments, key = { it.commentId }) { item ->
                        val person = if (item.senderId == currentUser?.uid) currentUser else commentUsers.find { it.uid == item.senderId }
                        Row(verticalAlignment = Alignment.Top) {
                            AsyncImage(person?.profileImageUrl?.ifBlank { null }, item.senderName, error = painterResource(R.drawable.img_app_logo), contentScale = ContentScale.Crop, modifier = Modifier.size(38.dp).clip(CircleShape).clickable { person?.let(onProfileSelected) })
                            Spacer(Modifier.width(8.dp))
                            Surface(color = MaterialTheme.colorScheme.surfaceVariant.copy(.58f), shape = RoundedCornerShape(18.dp), modifier = Modifier.weight(1f)) {
                                Column(Modifier.padding(11.dp)) {
                                    Text(item.senderName, fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.primary, modifier = Modifier.clickable { person?.let(onProfileSelected) })
                                    if (item.replyToName.isNotBlank()) Text("Replying to ${item.replyToName}", color = MaterialTheme.colorScheme.secondary, fontSize = 9.sp)
                                    Spacer(Modifier.height(2.dp)); CommentBody(item.text)
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        CommentReactionControl(item.reactions, currentUser?.uid.orEmpty()) { emoji -> viewModel.reactToPostComment(post.id, item.commentId, emoji) }
                                        TextButton(onClick = { replyingToComment = item }, contentPadding = PaddingValues(horizontal=6.dp)) { Text(tr("Reply")) }
                                    }
                                }
                            }
                        }
                    }
                }
                replyingToComment?.let { target -> AssistChip(onClick = { replyingToComment = null }, label = { Text("Replying to ${target.senderName} • tap to cancel") }, leadingIcon = { Icon(Icons.Default.Reply,null) }) }
                CommentStickerTray(reelStickersOpen) { token ->
                    val target = replyingToComment
                    viewModel.commentOnPost(post.id, token, target?.commentId.orEmpty(), target?.senderName.orEmpty())
                    replyingToComment = null; reelStickersOpen = false
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AsyncImage(currentUser?.profileImageUrl?.ifBlank { null }, "Me", error = painterResource(R.drawable.img_app_logo), contentScale = ContentScale.Crop, modifier = Modifier.size(34.dp).clip(CircleShape))
                    Spacer(Modifier.width(6.dp))
                    OutlinedTextField(comment, { comment = it.take(600) }, modifier = Modifier.weight(1f), placeholder = { Text(if(replyingToComment==null)"Add a comment…" else "Write a reply…") }, maxLines = 3, shape = RoundedCornerShape(24.dp))
                    CommentStickerToggle(reelStickersOpen) { reelStickersOpen = !reelStickersOpen }
                    FilledIconButton(onClick = { if (comment.isNotBlank()) { val target=replyingToComment; viewModel.commentOnPost(post.id, comment.trim(), target?.commentId.orEmpty(), target?.senderName.orEmpty()); comment = ""; replyingToComment=null } }) { Icon(Icons.Default.Send, "Send") }
                }
            }
        }
    }
    if (showDescription) {
        val descriptionSheet = rememberModalBottomSheetState(skipPartiallyExpanded = false)
        ModalBottomSheet(
            onDismissRequest = { showDescription = false },
            sheetState = descriptionSheet,
            dragHandle = { BottomSheetDefaults.DragHandle() },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp)
        ) {
            Column(Modifier.fillMaxWidth().heightIn(min = 260.dp, max = 460.dp).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
                Text(post.title.ifBlank { post.senderName }, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.ExtraBold)
                Spacer(Modifier.height(8.dp)); Text(post.text, style = MaterialTheme.typography.bodyLarge)
                if (post.tags.isNotEmpty()) { Spacer(Modifier.height(14.dp)); Text(post.tags.joinToString(" ") { "#$it" }, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold) }
                Spacer(Modifier.height(14.dp)); Text("${post.reactions.size} reactions • ${post.comments.size} comments • ${post.viewsCount} views", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun AdminOEmbedWebView(html: String, active: Boolean, modifier: Modifier = Modifier) {
    AndroidView(
        modifier = modifier.background(Color.Black),
        factory = { context ->
            WebView(context).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.mediaPlaybackRequiresUserGesture = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.setSupportZoom(false)
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: android.webkit.WebResourceRequest): Boolean {
                        val scheme = request.url.scheme?.lowercase()
                        return scheme != "https"
                    }
                }
                setBackgroundColor(android.graphics.Color.BLACK)
            }
        },
        update = { webView ->
            if (active) webView.onResume() else webView.onPause()
            if (webView.tag != html) {
                webView.tag = html
                webView.loadDataWithBaseURL("https://oembed.local/", html, "text/html", "UTF-8", null)
            }
        }
    )
}

@Composable
private fun AnimatedGlobalNotice(title: String, body: String, onDismiss: () -> Unit) {
    val transition = rememberInfiniteTransition(label = "global_notice_motion")
    val pulse by transition.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.04f,
        animationSpec = infiniteRepeatable(tween(2200, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "global_notice_pulse"
    )
    val sweep by transition.animateFloat(
        initialValue = -80f,
        targetValue = 420f,
        animationSpec = infiniteRepeatable(tween(3200, easing = LinearEasing), RepeatMode.Restart),
        label = "global_notice_sweep"
    )
    Dialog(onDismissRequest = onDismiss) {
        Box(
            Modifier
                .fillMaxWidth()
                .graphicsLayer { scaleX = pulse; scaleY = pulse }
                .background(
                    Brush.linearGradient(
                        listOf(Color(0xFF00D4FF), Color(0xFF6C4DFF), Color(0xFFFF2C83), Color(0xFFFFA62B))
                    ),
                    RoundedCornerShape(30.dp)
                )
                .padding(2.dp)
        ) {
            Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surface, tonalElevation = 12.dp) {
                Column(Modifier.fillMaxWidth().padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(99.dp))
                            .background(Brush.horizontalGradient(listOf(Color.Transparent, Color(0xFF00D4FF), Color(0xFFFF2C83), Color.Transparent)))
                            .graphicsLayer { translationX = sweep }
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer) {
                            Icon(Icons.Outlined.Campaign, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(11.dp).size(24.dp))
                        }
                        Spacer(Modifier.width(12.dp))
                        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black, modifier = Modifier.weight(1f))
                    }
                    Text(body, color = MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 21.sp)
                    Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) { Text(tr("Got it")) }
                }
            }
        }
    }
}

@Composable
private fun ReelSideAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, tint: Color = Color.White, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(1.dp)) {
        // v7.3 warm glass: warm dark glass pill with a bright rim over the video.
        IconButton(onClick = onClick, modifier = Modifier.size(42.dp).background(Color(0xFF2B1A1E).copy(.42f), CircleShape).border(1.dp, Color.White.copy(.28f), CircleShape)) {
            Icon(icon, label, tint = tint, modifier = Modifier.size(23.dp))
        }
        Text(label, color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun FullScreenVideoPlayer(videoUrl: String, onDismiss: () -> Unit) {
    val playerView = remember(videoUrl) { mutableStateOf<VideoView?>(null) }
    var paused by remember(videoUrl) { mutableStateOf(false) }
    DisposableEffect(videoUrl) {
        onDispose { playerView.value?.stopPlayback(); playerView.value = null }
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
            AndroidView(
                factory = { context ->
                    VideoView(context).apply {
                        playerView.value = this
                        setVideoPath(videoUrl)
                        setOnPreparedListener { player ->
                            player.isLooping = true
                            if (!paused) start()
                        }
                    }
                },
                update = { video -> if (paused) video.pause() else if (!video.isPlaying) video.start() },
                modifier = Modifier.fillMaxSize()
            )
            IconButton(
                onClick = { paused = !paused },
                modifier = Modifier.align(Alignment.Center).size(62.dp).background(Color.Black.copy(alpha = .42f), CircleShape)
            ) {
                Icon(if (paused) Icons.Default.PlayArrow else Icons.Default.Pause, if (paused) "Play" else "Pause", tint = Color.White)
            }
            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .padding(16.dp)
                    .background(Color.Black.copy(alpha = .45f), CircleShape)
            ) {
                Icon(Icons.Default.Close, "Close full screen video", tint = Color.White)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AccountAnalyticsSheet(currentUser: User?, posts: List<Post>, onDismiss: () -> Unit) {
    var range by remember { mutableStateOf("7 days") }
    val now = System.currentTimeMillis()
    val cutoff = when (range) { "7 days" -> now - 7L * 86_400_000L; "30 days" -> now - 30L * 86_400_000L; else -> 0L }
    val filtered = posts.filter { it.timestamp >= cutoff }
    val reactions = filtered.sumOf { it.reactions.size + it.mediaReactions.values.sumOf { map -> map.size } }
    val views = filtered.sumOf { it.viewsCount }
    val comments = filtered.sumOf { it.comments.size }
    val best = filtered.maxByOrNull { it.viewsCount + it.reactions.size * 3 + it.comments.size * 2 }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(48.dp).clip(CircleShape).background(Brush.linearGradient(listOf(Color(0xFF6757FF), Color(0xFF27D8FF)))), contentAlignment = Alignment.Center) { Icon(Icons.Outlined.Analytics, null, tint = Color.White) }
                Spacer(Modifier.width(11.dp)); Column { Text("Creator Analytics", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Black); Text("Understand your Convo growth", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf("7 days", "30 days", "All time").forEach { item -> FilterChip(range == item, { range = item }, { Text(item) }) } }
            Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                AnalyticsMetric("Posts", filtered.size.toString(), Icons.Outlined.DynamicFeed, Modifier.weight(1f))
                AnalyticsMetric("Views", views.toString(), Icons.Outlined.Visibility, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                AnalyticsMetric("Reactions", reactions.toString(), Icons.Outlined.FavoriteBorder, Modifier.weight(1f))
                AnalyticsMetric("Comments", comments.toString(), Icons.Outlined.ChatBubbleOutline, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                AnalyticsMetric("Reach", views.toString(), Icons.Outlined.Campaign, Modifier.weight(1f))
                AnalyticsMetric("Follower growth", "+${currentUser?.followerGrowth ?: 0L}", Icons.Outlined.TrendingUp, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                AnalyticsMetric("Followers", (currentUser?.followers?.size ?: 0).toString(), Icons.Outlined.People, Modifier.weight(1f))
                AnalyticsMetric("Following", (currentUser?.following?.size ?: 0).toString(), Icons.Outlined.PersonAdd, Modifier.weight(1f))
            }
            Text("Views and reach are calculated from unique server-side post views; follower growth is updated when follow relationships change.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Card(shape = RoundedCornerShape(22.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(.65f))) {
                Column(Modifier.padding(16.dp)) {
                    Text("Top content", fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(5.dp)); Text(best?.title?.takeIf { it.isNotBlank() } ?: best?.text?.take(90) ?: "Publish more content to unlock insights", maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (best != null) { Spacer(Modifier.height(8.dp)); Text("${best.viewsCount} views • ${best.reactions.size} reactions • ${best.comments.size} comments", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp) }
                }
            }
        }
    }
}

@Composable
private fun AnalyticsMetric(label: String, value: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier = Modifier) {
    Surface(modifier, shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(.62f), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.padding(15.dp)) { Icon(icon, null, tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.height(8.dp)); Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.onSurface); Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp) }
    }
}

@Composable
private fun SuggestedPeopleStrip(
    suggestions: List<User>,
    myFriendIds: List<String>,
    onFollow: (User) -> Unit,
    onOpen: (User) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = .92f), contentColor = MaterialTheme.colorScheme.onSurface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(.65f))
    ) {
        Column(Modifier.padding(vertical = 12.dp)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.PersonSearch, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp)); Text(tr("Suggested for you"), color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
                Text("Smart matches", color = MaterialTheme.colorScheme.primary, fontSize = 10.sp)
            }
            Spacer(Modifier.height(9.dp))
            LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(suggestions, key = { it.uid }) { person ->
                    val mutual = person.friends.count { it in myFriendIds }
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(.48f),
                        modifier = Modifier.width(145.dp)
                    ) {
                        Column(Modifier.padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(contentAlignment = Alignment.BottomEnd) {
                                AsyncImage(person.profileImageUrl.ifBlank { null }, person.name, error = painterResource(R.drawable.img_app_logo), contentScale = ContentScale.Crop, modifier = Modifier.size(56.dp).clip(CircleShape).clickable { onOpen(person) }.border(2.dp, MaterialTheme.colorScheme.primary, CircleShape))
                                if (person.isOnline) Box(Modifier.size(14.dp).clip(CircleShape).background(Color(0xFF35E86F)).border(2.dp, MaterialTheme.colorScheme.surface, CircleShape))
                            }
                            Spacer(Modifier.height(7.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(person.name, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.ExtraBold, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (person.role == "moderator" || (person.isPremium && (person.premiumPlan == "lifetime" || person.premiumUntil > System.currentTimeMillis()))) {
                                    Spacer(Modifier.width(3.dp)); Icon(Icons.Default.Verified, null, tint = if (person.role == "moderator") MaterialTheme.colorScheme.primary else Color(0xFFFFB300), modifier = Modifier.size(13.dp))
                                }
                            }
                            Text(if (mutual > 0) "$mutual mutual friends" else "@${person.username}", fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                            Spacer(Modifier.height(7.dp))
                            Button(onClick = { onFollow(person) }, modifier = Modifier.fillMaxWidth().height(34.dp), contentPadding = PaddingValues(0.dp), shape = CircleShape) { Text(tr("Follow"), fontSize = 11.sp) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun StoriesHorizontalSection(
    viewModel: ChatViewModel,
    stories: List<Story>,
    onStorySelected: (Story) -> Unit,
    onProfileSelected: (User) -> Unit = {}
) {
    val context = LocalContext.current
    val users by viewModel.usersState.collectAsState()
    val groupedStories = remember(stories) { stories.groupBy { it.senderId }.values.map { it.sortedBy { story -> story.timestamp } } }
    var isUploadingStoryMedia by remember { mutableStateOf(false) }
    var showAddStoryDialog by remember { mutableStateOf(false) }

    // v7.2 — story mute / archive / text story. All three are device-local UI
    // on top of the existing story list: mute only hides rings on this phone
    // (StoryMutePrefs), the archive only lists stories that still exist, and
    // the text composer publishes through the existing uploadStory(). None of
    // them touches the Phase B ring logic below.
    val muteVersion by StoryMutePrefs.version.collectAsState()
    val mutedIds = remember(stories, muteVersion) { StoryMutePrefs.mutedIds(context) }
    val visibleGroups = remember(groupedStories, mutedIds) { groupedStories.filter { it.first().senderId !in mutedIds } }
    val mutedGroups = remember(groupedStories, mutedIds) { groupedStories.filter { it.first().senderId in mutedIds } }
    val myUidForStories = FirebaseAuthSafe.currentUserUid()
    val ownStories = remember(stories, myUidForStories) {
        stories.filter { it.senderId == myUidForStories }.sortedByDescending { it.timestamp }
    }
    var storyToMute by remember { mutableStateOf<Story?>(null) }
    var showArchive by remember { mutableStateOf(false) }
    var showTextStory by remember { mutableStateOf(false) }
    val storyFlagshipConfig by viewModel.flagshipConfig.collectAsState()

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            isUploadingStoryMedia = true
            try {
                val inputStream: InputStream? = context.contentResolver.openInputStream(uri)
                val bytes = inputStream?.readBytes()
                if (bytes != null) {
                    viewModel.uploadFileToSupabase(
                        bucket = "chat_images",
                        fileName = "story_${System.currentTimeMillis()}.jpg",
                        fileBytes = bytes,
                        contentType = "image/jpeg",
                        onSuccess = { publicUrl ->
                            isUploadingStoryMedia = false
                            // Add standard text story
                            viewModel.uploadStory(text = "My Story", imageUrl = publicUrl, videoUrl = "") {}
                            Toast.makeText(context, "Story uploaded successfully!", Toast.LENGTH_SHORT).show()
                        },
                        onFailure = { err ->
                            isUploadingStoryMedia = false
                            Toast.makeText(context, "Upload failed: $err", Toast.LENGTH_SHORT).show()
                        }
                    )
                }
            } catch (e: Exception) {
                isUploadingStoryMedia = false
            }
        }
    }

    val videoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            isUploadingStoryMedia = true
            try {
                val inputStream: InputStream? = context.contentResolver.openInputStream(uri)
                val bytes = inputStream?.readBytes()
                if (bytes != null) {
                    viewModel.uploadFileToSupabase(
                        bucket = "chat_images",
                        fileName = "story_${System.currentTimeMillis()}.mp4",
                        fileBytes = bytes,
                        contentType = "video/mp4",
                        onSuccess = { publicUrl ->
                            isUploadingStoryMedia = false
                            viewModel.uploadStory(text = "My Story", imageUrl = "", videoUrl = publicUrl) {}
                            Toast.makeText(context, "Video Story uploaded successfully!", Toast.LENGTH_SHORT).show()
                        },
                        onFailure = { err ->
                            isUploadingStoryMedia = false
                            Toast.makeText(context, "Upload failed: $err", Toast.LENGTH_SHORT).show()
                        }
                    )
                }
            } catch (e: Exception) {
                isUploadingStoryMedia = false
            }
        }
    }

    if (showAddStoryDialog) {
        AlertDialog(
            onDismissRequest = { showAddStoryDialog = false },
            title = { Text(tr("Add Story"), fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Choose what type of story you want to share:")
                    // v7.2: text stories — write your own words instead of the
                    // fixed "My Story" caption, with an optional song attached.
                    OutlinedButton(
                        onClick = { showAddStoryDialog = false; showTextStory = true },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp)
                    ) {
                        Icon(Icons.Default.TextFields, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(tr("Text Story"))
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    showAddStoryDialog = false
                    imagePicker.launch("image/*")
                }) {
                    Icon(Icons.Default.Photo, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(tr("Photo Story"))
                }
            },
            dismissButton = {
                Button(
                    onClick = {
                        showAddStoryDialog = false
                        videoPicker.launch("video/*")
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary)
                ) {
                    Icon(Icons.Default.Videocam, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(tr("Video Story"))
                }
            }
        )
    }

    // v7.2: long-press mute confirmation — hides this sender's stories from the
    // strip on this device only. The sender is never told.
    storyToMute?.let { target ->
        AlertDialog(
            onDismissRequest = { storyToMute = null },
            title = { Text(tr("Hide stories?"), fontWeight = FontWeight.Bold) },
            text = { Text("Stories from ${target.senderName} won't appear in your story strip. They won't be told, and you can show them again anytime from the Muted stories row below. This only hides them on this device.") },
            confirmButton = {
                Button(onClick = {
                    StoryMutePrefs.setMuted(context, target.senderId, true)
                    storyToMute = null
                    Toast.makeText(context, "Stories hidden", Toast.LENGTH_SHORT).show()
                }) { Text(tr("Hide")) }
            },
            dismissButton = {
                TextButton(onClick = { storyToMute = null }) { Text(tr("Cancel")) }
            }
        )
    }

    // v7.2: your story archive — own stories that still exist, with real viewer
    // counts and real time left; highlighted stories stay saved after 12 hours.
    if (showArchive) {
        StoryArchiveDialog(
            myStories = ownStories,
            onStorySelected = { story -> showArchive = false; onStorySelected(story) },
            onDismiss = { showArchive = false }
        )
    }

    // v7.2: text story composer — publishes through the existing uploadStory(),
    // now also carrying any stickers the user added in the composer.
    if (showTextStory) {
        TextStoryDialog(
            config = storyFlagshipConfig,
            onPublish = { text, audio, stickers ->
                showTextStory = false
                viewModel.uploadStory(text = text, imageUrl = "", videoUrl = "", audio = audio, stickers = stickers) {
                    Toast.makeText(context, "Text story published", Toast.LENGTH_SHORT).show()
                }
            },
            onDismiss = { showTextStory = false }
        )
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            // v7.2: always-visible entry point to add a story. The Add Story
            // dialog above was previously unreachable — nothing ever set
            // showAddStoryDialog to true.
            item(key = "add_story") {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.width(82.dp).clickable { showAddStoryDialog = true }
                ) {
                    Box(
                        modifier = Modifier.size(68.dp).clip(CircleShape)
                            .background(WarmGlassTokens.Peach.copy(alpha = .55f), CircleShape)
                            .border(3.dp, warmAccentBrush, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.Add, "Add story", tint = WarmGlassTokens.CoralDeep, modifier = Modifier.size(28.dp))
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(tr("Add story"), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            items(visibleGroups, key = { it.first().senderId }) { group ->
            val story = group.first()
            val preview = group.firstOrNull { it.imageUrl.isNotBlank() }?.imageUrl ?: story.senderProfilePic
            // Phase B (§5): per-viewer ring state. Unseen = coloured gradient ring and
            // tap opens the viewer; seen = thin grey ring and tap opens the profile /
            // message screen; my own story always shows "+" / "Your story", no ring.
            // Expired (12h) stories never reach this list — the loader deletes them.
            val myUid = FirebaseAuthSafe.currentUserUid()
            val ringState = when {
                story.senderId == myUid -> StoryRingState.MINE
                group.any { myUid == null || myUid !in it.viewers } -> StoryRingState.UNSEEN
                else -> StoryRingState.SEEN
            }
            val owner = users.find { it.uid == story.senderId }
            // v7.3 warm glass: the strip rings pop in with a short scale-in so the
            // strip feels alive; the ring colours below are the warm language.
            var ringEntered by remember { mutableStateOf(false) }
            val ringScale by animateFloatAsState(
                if (ringEntered) 1f else 0.82f,
                tween(450, easing = FastOutSlowInEasing),
                label = "story_ring_entry"
            )
            LaunchedEffect(Unit) { ringEntered = true }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.width(82.dp).combinedClickable(
                    // Tap routing is the Phase B logic, unchanged: seen opens the
                    // profile / message screen, everything else opens the viewer.
                    onClick = {
                        when (ringState) {
                            StoryRingState.SEEN -> owner?.let(onProfileSelected) ?: onStorySelected(story)
                            else -> onStorySelected(story)
                        }
                    },
                    // v7.2: long-press someone else's story to hide it (device-local
                    // mute). Own stories can never be muted.
                    onLongClick = {
                        if (ringState != StoryRingState.MINE) storyToMute = story
                    }
                )
            ) {
                Box(
                    modifier = Modifier.size(68.dp).clip(CircleShape)
                        .graphicsLayer { scaleX = ringScale; scaleY = ringScale }
                        .border(
                            width = if (ringState == StoryRingState.SEEN) 2.dp else 3.dp,
                            brush = when (ringState) {
                                // v7.3 warm glass: unseen = warm coral -> pink -> violet sweep.
                                StoryRingState.UNSEEN -> Brush.sweepGradient(listOf(WarmGlassTokens.Coral, WarmGlassTokens.Pink, WarmGlassTokens.Violet, WarmGlassTokens.Coral))
                                StoryRingState.SEEN -> Brush.linearGradient(listOf(Color.Gray.copy(alpha = .55f), Color.Gray.copy(alpha = .35f)))
                                else -> Brush.linearGradient(listOf(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.surfaceVariant))
                            },
                            shape = CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    AsyncImage(
                        model = preview.ifBlank { null }, contentDescription = story.senderName,
                        error = painterResource(id = R.drawable.img_app_logo), contentScale = ContentScale.Crop,
                        modifier = Modifier.size(60.dp).clip(CircleShape)
                    )
                    if (group.size > 1) {
                        Surface(color = WarmGlassTokens.CoralDeep, shape = CircleShape, modifier = Modifier.align(Alignment.TopEnd)) {
                            Text(group.size.toString(), color = MaterialTheme.colorScheme.onPrimary, fontSize = 9.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp))
                        }
                    }
                    // Phase F (§8.4): a highlighted story shows a gold star.
                    if (group.any { it.highlighted }) {
                        Box(Modifier.align(Alignment.TopStart).size(20.dp).clip(CircleShape).background(Color(0xFFFFD166)).border(2.dp, MaterialTheme.colorScheme.surface, CircleShape), contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.Star, "Highlighted story", tint = Color(0xFF3A2B00), modifier = Modifier.size(12.dp))
                        }
                    }
                    if (users.find { it.uid == story.senderId }?.isOnline == true) {
                        Box(Modifier.align(Alignment.BottomEnd).size(16.dp).clip(CircleShape).background(Color(0xFF2BE56C)).border(2.dp, MaterialTheme.colorScheme.surface, CircleShape))
                    }
                    if (ringState == StoryRingState.MINE) {
                        Box(
                            Modifier.align(Alignment.BottomEnd).size(20.dp).clip(CircleShape)
                                .background(WarmGlassTokens.CoralDeep)
                                .border(2.dp, MaterialTheme.colorScheme.surface, CircleShape),
                            contentAlignment = Alignment.Center
                        ) { Icon(Icons.Default.Add, "Add to your story", tint = Color.White, modifier = Modifier.size(13.dp)) }
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(if (ringState == StoryRingState.MINE) "Your story" else story.senderName.split(" ").firstOrNull() ?: story.senderName, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
            // v7.2: archive of your own stories. Only shown when you have at
            // least one — highlighted stories stay listed there after 12 hours.
            if (ownStories.isNotEmpty()) {
                item(key = "story_archive") {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.width(82.dp).clickable { showArchive = true }
                    ) {
                        Box(
                            modifier = Modifier.size(68.dp).clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceVariant),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.History, "Your story archive", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(28.dp))
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(tr("Archive"), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        } // v7.2 fix: close the main LazyRow's content lambda — the muted row
        // below lives in the Column, not inside the LazyRow.
        // v7.2: muted stories — a collapsed greyed row under the strip.
        // Tap a muted story to show it again; nothing is deleted or uploaded.
        if (mutedGroups.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.VisibilityOff, "Muted stories", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(tr("Muted stories"), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(6.dp))
                Text(
                    tr("Only hidden on this device — tap a story to show it again"),
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .75f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                items(mutedGroups, key = { it.first().senderId }) { group ->
                    val mutedStory = group.first()
                    val mutedPreview = group.firstOrNull { it.imageUrl.isNotBlank() }?.imageUrl ?: mutedStory.senderProfilePic
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.width(64.dp).clickable {
                            StoryMutePrefs.setMuted(context, mutedStory.senderId, false)
                            Toast.makeText(context, "Stories from ${mutedStory.senderName} will show again", Toast.LENGTH_SHORT).show()
                        }
                    ) {
                        AsyncImage(
                            model = mutedPreview.ifBlank { null },
                            contentDescription = mutedStory.senderName,
                            error = painterResource(id = R.drawable.img_app_logo),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(52.dp).clip(CircleShape)
                                .border(2.dp, Color.Gray.copy(alpha = .5f), CircleShape)
                                .graphicsLayer { alpha = .55f }
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            mutedStory.senderName.split(" ").firstOrNull() ?: mutedStory.senderName,
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ReactionOrb(emoji:String,index:Int,onClick:()->Unit){
    val colors=listOf(listOf(Color(0xFFFF5C8A),Color(0xFFFFB347)),listOf(Color(0xFFFF3D71),Color(0xFF9B5CFF)),listOf(Color(0xFFFFD54F),Color(0xFFFF7A45)),listOf(Color(0xFF44D7FF),Color(0xFF6D68FF)),listOf(Color(0xFF5CA8FF),Color(0xFF8E6BFF)),listOf(Color(0xFFFF664D),Color(0xFF8D2738)))[index%6]
    Surface(onClick=onClick,shape=CircleShape,color=Color.Transparent,modifier=Modifier.size(44.dp).background(Brush.linearGradient(colors),CircleShape).border(1.dp,Color.White.copy(.45f),CircleShape)){Box(contentAlignment=Alignment.Center){Text(emoji,fontSize=23.sp)}}
}

@Composable
private fun animatedPostScale(postId: String, animation: String): Float {
    if (animation != "pulse" && animation != "breathe") return 1f
    val motion = rememberInfiniteTransition(label = "post_$postId")
    val scale by motion.animateFloat(
        initialValue = if (animation == "pulse") .985f else 1f,
        targetValue = if (animation == "pulse") 1.015f else 1.008f,
        animationSpec = infiniteRepeatable(tween(1400, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "post_motion"
    )
    return scale
}

@Composable
fun SocialPostItem(post: Post, viewModel: ChatViewModel, onProfileSelected: (User) -> Unit = {}, autoPlayVideo: Boolean = false, allowInlineVideo: Boolean = false, startWithComments: Boolean = false) {
    val context = LocalContext.current
    var isCommentsExpanded by remember { mutableStateOf(startWithComments) }
    var commentInputText by remember { mutableStateOf("") }
    var replyingFeedComment by remember(post.id) { mutableStateOf<PostComment?>(null) }
    var commentLimit by remember(post.id) { mutableIntStateOf(12) }
    var showPostMenu by remember { mutableStateOf(false) }
    var showEditPost by remember { mutableStateOf(false) }
    var showReportPost by remember { mutableStateOf(false) }
    var showSendPost by remember { mutableStateOf(false) }
    var sendPostQuery by remember { mutableStateOf("") }
    var showLikers by remember { mutableStateOf(false) }
    var playInlineVideo by remember(post.id) { mutableStateOf(false) }
    val currentUserId = runCatching { FirebaseAuth.getInstance().currentUser?.uid }.getOrNull() ?: ""
    val savedPostIds by viewModel.savedPostIds.collectAsState()
    val postSaved = post.id in savedPostIds
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val allUsers by viewModel.usersState.collectAsState()

    // Register simple visual view count increment on render
    LaunchedEffect(post.id) {
        viewModel.incrementPostViews(post.id)
    }

    // Get commenters' profiles
    // The users list may not contain the signed-in account, so read "me" from the live profile.
    val liveMe by viewModel.currentUserState.collectAsState()
    var feedStickersOpen by remember(post.id) { mutableStateOf(false) }
    val currentUserProfile = liveMe?.takeIf { it.uid == currentUserId } ?: allUsers.find { it.uid == currentUserId }
    val currentUserPic = currentUserProfile?.profileImageUrl ?: ""
    val postOwner = allUsers.find { it.uid == post.senderId }
    val mediaImages = post.imageUrls.ifEmpty { post.imageUrl.takeIf { it.isNotBlank() }?.let(::listOf).orEmpty() }
    val styledPost = post.backgroundStyle != "glass"
    // Static posts should not own an infinite animation clock. This removes a
    // large amount of per-frame work in long feeds on low/mid-range phones.
    val postScale = animatedPostScale(post.id, post.textAnimation)
    val postShape = RoundedCornerShape(26.dp)
    val postContainerModifier = (if (styledPost) {
        Modifier.fillMaxWidth()
            .background(Brush.linearGradient(postBackgroundColors(post.backgroundStyle)), postShape)
            .then(postCanvasTexture(post.backgroundStyle).let { tex -> if (tex == "none") Modifier else Modifier.clip(postShape).drawBehind { drawThemeTexture(tex, Color.White, 1.2f) } })
            .border(1.dp, Color.White.copy(alpha = .24f), postShape)
    } else {
        Modifier.fillMaxWidth().glassmorphic(isDark = isDark, shape = postShape)
    }).graphicsLayer { scaleX = postScale; scaleY = postScale }
    val primaryPostText = if (styledPost) Color.White else MaterialTheme.colorScheme.onSurface

    Box(modifier = postContainerModifier) {
        Column(modifier = Modifier.padding(16.dp)) {
            // Sender top row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(46.dp).clip(CircleShape)
                            .background(Brush.sweepGradient(if (post.autoGenerated) listOf(Color(0xFF00C6FF), Color(0xFF7C4DFF), Color(0xFFFF4FD8), Color(0xFF00C6FF)) else listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.tertiary, MaterialTheme.colorScheme.secondary, MaterialTheme.colorScheme.primary))),
                        contentAlignment = Alignment.Center
                    ) {
                        AsyncImage(
                            model = post.senderProfilePic.ifBlank { null },
                            contentDescription = post.senderName,
                            error = painterResource(id = R.drawable.img_app_logo),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(41.dp)
                                .clip(CircleShape)
                                .border(2.dp, MaterialTheme.colorScheme.surface, CircleShape)
                                .clickable { postOwner?.let(onProfileSelected) }
                        )
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(post.senderName, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = primaryPostText, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 170.dp))
                            if (post.autoGenerated) {
                                Spacer(Modifier.width(6.dp))
                                Row(
                                    Modifier.clip(RoundedCornerShape(50)).background(Brush.horizontalGradient(listOf(Color(0xFF00C6FF), Color(0xFF7C4DFF), Color(0xFFFF4FD8)))).padding(horizontal = 7.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Default.AutoAwesome, null, tint = Color.White, modifier = Modifier.size(10.dp))
                                    Text(" AI", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Black)
                                }
                            }
                            if (postOwner?.activeProfileType.equals("Creator", ignoreCase = true)) {
                                Spacer(Modifier.width(5.dp)); Icon(Icons.Outlined.AutoAwesome, "Creator", tint = Color(0xFF6C4BFF), modifier = Modifier.size(15.dp))
                                Text(" CREATOR", color = Color(0xFF6C4BFF), fontSize = 9.sp, fontWeight = FontWeight.ExtraBold)
                            }
                            if (postOwner?.role == "moderator") {
                                Spacer(Modifier.width(5.dp)); Icon(Icons.Outlined.Verified, "Moderator", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(15.dp))
                                Text(" MOD", color = MaterialTheme.colorScheme.primary, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                            }
                            if (postOwner?.staffRole == "sub_admin") {
                                Spacer(Modifier.width(5.dp)); Icon(Icons.Default.Shield, "Staff", tint = Color(0xFF3949AB), modifier = Modifier.size(14.dp))
                                Text(" STAFF", color = Color(0xFF3949AB), fontSize = 9.sp, fontWeight = FontWeight.ExtraBold)
                            }
                        }
                        val metaColor = if (styledPost) Color.White.copy(alpha = .82f) else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = relativeTimeLabel(post.timestamp),
                                fontSize = 11.sp,
                                color = metaColor
                            )
                            Text("  ·  ", fontSize = 11.sp, color = metaColor.copy(alpha = .5f))
                            Icon(if (post.isPrivate) Icons.Outlined.Lock else Icons.Outlined.Public, if (post.isPrivate) "Private" else "Public", tint = metaColor, modifier = Modifier.size(12.dp))
                            if (post.autoGenerated && post.autoPostType.isNotBlank()) {
                                Text("  ·  ", fontSize = 11.sp, color = metaColor.copy(alpha = .5f))
                                Text(post.autoPostType.replaceFirstChar { it.uppercase() }, fontSize = 11.sp, color = metaColor)
                            }
                            if (post.viewsCount > 0) {
                                Text("  ·  ", fontSize = 11.sp, color = metaColor.copy(alpha = .5f))
                                Icon(Icons.Outlined.Visibility, null, tint = metaColor, modifier = Modifier.size(12.dp))
                                Text(" ${post.viewsCount}", fontSize = 11.sp, color = metaColor)
                            }
                        }
                    }
                }

                Box {
                    IconButton(onClick = { showPostMenu = true }) { Icon(Icons.Default.MoreVert, "Post options", tint = primaryPostText) }
                    DropdownMenu(expanded = showPostMenu, onDismissRequest = { showPostMenu = false }) {
                        DropdownMenuItem(text = { Text(tr("Send to a chat")) }, leadingIcon = { Icon(Icons.Default.Send, null) }, onClick = { showPostMenu = false; showSendPost = true })
                        if (post.senderId != currentUserId) DropdownMenuItem(text = { Text(tr("Report post")) }, leadingIcon = { Icon(Icons.Default.ReportProblem, null) }, onClick = { showPostMenu = false; showReportPost = true })
                        if (post.senderId == currentUserId) {
                            DropdownMenuItem(text = { Text(tr("Edit post")) }, leadingIcon = { Icon(Icons.Default.Edit, null) }, onClick = { showPostMenu = false; showEditPost = true })
                            DropdownMenuItem(text = { Text(tr("Delete post"), color = MaterialTheme.colorScheme.error) }, leadingIcon = { Icon(Icons.Default.DeleteOutline, null, tint = MaterialTheme.colorScheme.error) }, onClick = { showPostMenu = false; viewModel.deletePost(post.id) })
                        }
                        if (post.senderId != currentUserId && viewModel.staffCan("posts")) DropdownMenuItem(
                            text = { Text("Remove post (staff)", color = MaterialTheme.colorScheme.error) },
                            leadingIcon = { Icon(Icons.Default.Shield, null, tint = MaterialTheme.colorScheme.error) },
                            onClick = { showPostMenu = false; viewModel.deletePost(post.id); AdminAudit.log("post_removed", "${post.id} by ${post.senderId}") }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (post.title.isNotBlank()) {
                Text(post.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = primaryPostText)
                Spacer(Modifier.height(6.dp))
            }
            if (post.feeling.isNotBlank()) {
                AssistChip(onClick = {}, label = { Text("Feeling ${post.feeling}") }, leadingIcon = { Icon(Icons.Default.Mood, null, Modifier.size(16.dp)) })
                Spacer(Modifier.height(6.dp))
            }

            // Post Content Text
            if (post.text.isNotBlank()) {
                LinkifiedPostText(
                    text = post.text,
                    color = primaryPostText,
                    styled = styledPost,
                    onMentionClick = { handle -> Mentions.findUser(handle, allUsers)?.let(onProfileSelected) },
                    showLinkPreview = mediaImages.isEmpty() && post.videoUrl.isBlank(),
                    modifier = if (styledPost) Modifier.fillMaxWidth().padding(vertical = 18.dp) else Modifier
                )
                Spacer(modifier = Modifier.height(10.dp))
            }
            if (post.tags.isNotEmpty()) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    post.tags.forEach { tag ->
                        Text(
                            "#$tag", fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                            color = if (styledPost) Color.White else MaterialTheme.colorScheme.primary,
                            modifier = Modifier.clip(RoundedCornerShape(50)).background(if (styledPost) Color.White.copy(alpha = .18f) else MaterialTheme.colorScheme.primary.copy(alpha = .10f)).padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
            }

            // Facebook-style multi-image carousel with per-image reactions.
            if (mediaImages.isNotEmpty() && post.videoUrl.isBlank()) {
                val imagePager = rememberPagerState(pageCount = { mediaImages.size })
                val mediaKey = imagePager.currentPage.toString()
                val imageLikes = post.mediaReactions[mediaKey].orEmpty()
                val imageLiked = imageLikes.containsKey(currentUserId)
                var heartBurst by remember(post.id) { mutableIntStateOf(0) }
                // v5.7: photos turn by themselves while the post is in view, dots show how many
                // there are, and one tap opens the full-screen viewer.
                var galleryStart by remember(post.id) { mutableStateOf<Int?>(null) }
                galleryStart?.let { start -> PostGalleryViewer(post, mediaImages, start) { galleryStart = null } }
                AutoPeekPager(imagePager, mediaImages.size, active = autoPlayVideo && galleryStart == null)
                Box(
                    Modifier.fillMaxWidth().then(if (mediaImages.size == 1) Modifier.heightIn(min = 180.dp, max = 540.dp) else Modifier.height(340.dp)).clip(RoundedCornerShape(24.dp))
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(24.dp))
                ) {
                    if (mediaImages.size == 1) {
                        AsyncImage(
                            model = mediaImages.first(), contentDescription = "Post image", contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxWidth().wrapContentHeight().align(Alignment.Center).pointerInput(post.id) { detectTapGestures(onTap = { galleryStart = 0 }, onDoubleTap = { if (!imageLiked) viewModel.reactToPostMedia(post.id, "0", "❤️"); heartBurst++ }) }
                        )
                    } else HorizontalPager(state = imagePager, modifier = Modifier.fillMaxSize()) { page ->
                        AsyncImage(
                            model = mediaImages[page], contentDescription = "Post image ${page + 1}", contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize().pointerInput(post.id, page) {
                                detectTapGestures(onTap = { galleryStart = page }, onDoubleTap = { if (!imageLiked) viewModel.reactToPostMedia(post.id, page.toString(), "❤️"); heartBurst++ })
                            }
                        )
                    }
                    HeartBurstOverlay(heartBurst, Modifier.align(Alignment.Center))
                    if (mediaImages.size > 1) {
                        Surface(
                            color = Color.Black.copy(.58f), shape = CircleShape,
                            modifier = Modifier.align(Alignment.TopEnd).padding(10.dp)
                        ) {
                            Row(Modifier.padding(horizontal = 9.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.PhotoLibrary, null, tint = Color.White, modifier = Modifier.size(13.dp))
                                Spacer(Modifier.width(5.dp))
                                Text("${imagePager.currentPage + 1}/${mediaImages.size}", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        GalleryDots(mediaImages.size, imagePager.currentPage, Modifier.align(Alignment.BottomCenter).padding(bottom = 46.dp))
                    }
                    Surface(
                        onClick = { viewModel.reactToPostMedia(post.id, mediaKey, "❤️") },
                        color = Color.Black.copy(.55f), shape = CircleShape,
                        modifier = Modifier.align(Alignment.BottomStart).padding(10.dp)
                    ) {
                        Row(Modifier.padding(horizontal = 10.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(if (imageLiked) Icons.Default.Favorite else Icons.Outlined.FavoriteBorder, null, tint = if (imageLiked) Color(0xFFFF5577) else Color.White, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(5.dp)); Text(imageLikes.size.toString(), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                        }
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
            }

            // Post videos autoplay silently in-feed; tapping opens immersive portrait playback.
            if (post.videoUrl.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(240.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(24.dp))
                        .background(Color.Black)
                        .clickable { if (allowInlineVideo) playInlineVideo = true else viewModel.openReel(post.id) },
                    contentAlignment = Alignment.Center
                ) {
                    val videoActive = autoPlayVideo || playInlineVideo
                    SharedCachedVideo(
                        ownerId = "feed_${post.id}", videoUrl = post.videoUrl,
                        thumbnailUrl = post.imageUrl, active = videoActive,
                        playWhenReady = videoActive, sound = videoActive,
                        modifier = Modifier.fillMaxSize()
                    )
                    Box(Modifier.fillMaxSize().clickable { if (allowInlineVideo) playInlineVideo = true else viewModel.openReel(post.id) })
                    if (!videoActive) Surface(color = Color.Black.copy(.58f), shape = CircleShape, modifier = Modifier.align(Alignment.Center)) {
                        Icon(Icons.Default.PlayArrow, "Play video", tint = Color.White, modifier = Modifier.padding(13.dp).size(30.dp))
                    }
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(12.dp)
                            .background(Color.Black.copy(alpha = .55f), CircleShape)
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.VolumeUp, null, tint = Color.White, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Icon(Icons.Default.Fullscreen, "Open full screen", tint = Color.White, modifier = Modifier.size(20.dp))
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
            }

            // Music attached from the audio library. It starts by itself while this post is the one
            // in view, and stops when you scroll away.
            if (post.audioUrl.startsWith("http") && post.videoUrl.isBlank()) {
                DisposableEffect(autoPlayVideo, post.audioUrl) {
                    if (autoPlayVideo && com.ebchat.data.AudioStreamPlayer.playingUrl.value != post.audioUrl && !com.ebchat.data.AudioStreamPlayer.userStopped(post.audioUrl)) {
                        com.ebchat.data.AudioStreamPlayer.play(post.audioUrl)
                    }
                    onDispose { if (com.ebchat.data.AudioStreamPlayer.playingUrl.value == post.audioUrl) com.ebchat.data.AudioStreamPlayer.stop(byUser = false) }
                }
            }
            if (post.audioUrl.startsWith("http")) {
                AudioTrackChip(post.audioTitle, post.audioArtist, post.audioArtwork, post.audioUrl, post.audioSource, modifier = Modifier.padding(vertical = 6.dp))
            }

            // 1. Reactions & Comments Summary Row (Facebook style)
            val reactionCount = post.reactions.size + post.mediaReactions.values.sumOf { it.size }
            val uniqueReactions = post.reactions.values.distinct().take(3)

            Row(
                                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),

                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Left side: Overlapping emojis & count
                if (reactionCount > 0) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy((-4).dp),
                        modifier = Modifier.clickable { showLikers = true }
                    ) {
                        RealReactionStack(uniqueReactions)
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = if (reactionCount == 1) "1 person" else "$reactionCount people",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                } else {
                    Text(
                        text = "Be the first to react",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                    )
                }

                // Right side: Comment & Views count
                Text(
                    text = "${post.comments.size} comments • ${post.viewsCount} views",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                )
            }

            Divider(
                modifier = Modifier.padding(vertical = 8.dp), 
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
            )

            // 2. Interactive Action Buttons (Like / Comment / Share)
            var showReactionPicker by remember { mutableStateOf(false) }
            val myReaction = post.reactions[currentUserId]

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Like / React Button
                Box {
                    val scaleBtn = animateFloatAsState(targetValue = if (myReaction != null) 1.15f else 1.0f)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .graphicsLayer(scaleX = scaleBtn.value, scaleY = scaleBtn.value)
                            .clip(RoundedCornerShape(18.dp))
                            .background(
                                if (myReaction != null) MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)
                                else Color.Transparent
                            )
                            .pointerInput(Unit) {
                                detectTapGestures(
                                    onTap = {
                                        if (myReaction != null) {
                                            viewModel.reactToPost(post.id, myReaction)
                                        } else {
                                            viewModel.reactToPost(post.id, "👍")
                                        }
                                    },
                                    onLongPress = {
                                        showReactionPicker = true
                                    }
                                )
                            }
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        if (myReaction != null) {
                            RealReaction(myReaction, 22.dp)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = reactionLabel(myReaction),
                                color = reactionTint(myReaction),
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Outlined.ThumbUp,
                                contentDescription = "Like",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Like",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 12.sp
                            )
                        }
                    }

                    // Floating Reaction Picker Card (Glassmorphic Popup)
                    if (showReactionPicker) {
                        Popup(
                            alignment = Alignment.TopCenter,
                            onDismissRequest = { showReactionPicker = false },
                            properties = PopupProperties(focusable = true)
                        ) {
                            Box(
                                modifier = Modifier
                                    .padding(bottom = 12.dp)
                                    .glassmorphic(isDark = isDark, shape = RoundedCornerShape(32.dp))
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(9.dp),
                                    verticalAlignment = Alignment.Bottom
                                ) {
                                    val emojis = listOf("👍", "❤️", "😂", "😮", "😢", "😡")
                                    emojis.forEachIndexed { index, emoji ->
                                        RealReactionChoice(emoji, index) { viewModel.playLikeSound(); viewModel.reactToPost(post.id,emoji);showReactionPicker=false }
                                    }
                                }
                            }
                        }
                    }
                }

                // Comment Trigger Button
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(18.dp))
                        .clickable { isCommentsExpanded = !isCommentsExpanded }
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ChatBubbleOutline,
                        contentDescription = "Comment",
                        tint = if (isCommentsExpanded) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Comment",
                        color = if (isCommentsExpanded) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp,
                        fontWeight = if (isCommentsExpanded) FontWeight.Bold else FontWeight.Normal
                    )
                }

                // Share sheet (Facebook, Messenger, WhatsApp, …) and smart AI tools for the post.
                val context = LocalContext.current
                var showPostShare by remember(post.id) { mutableStateOf(false) }
                var showPostAi by remember(post.id) { mutableStateOf(false) }
                if (showPostShare) PostShareDialog(post) { showPostShare = false }
                if (showPostAi) PostAiDialog(post, viewModel, onUseComment = { suggestion ->
                    if (suggestion.isNotBlank()) { (context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("Comment", suggestion)); Toast.makeText(context, "Comment copied — paste it below", Toast.LENGTH_SHORT).show() }
                }) { showPostAi = false }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(18.dp))
                        .clickable { showPostShare = true }
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Share,
                        contentDescription = "Share",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Share",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp
                    )
                }
                IconButton(onClick = { showPostAi = true }) {
                    Icon(Icons.Outlined.AutoAwesome, "Smart post tools", tint = MaterialTheme.colorScheme.primary)
                }
                IconButton(onClick = { viewModel.toggleSavedPost(post.id) }) {
                    Icon(if (postSaved) Icons.Default.Bookmark else Icons.Outlined.BookmarkBorder, if (postSaved) "Remove saved post" else "Save post", tint = if (postSaved) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            // Expanded comments block (Facebook dense bubble style)
            AnimatedVisibility(visible = isCommentsExpanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Divider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))

                    // Facebook dense style comment items
                    post.comments.takeLast(commentLimit).forEach { c ->
                        val commenter = if (c.senderId == currentUserId) currentUserProfile else allUsers.find { it.uid == c.senderId }
                        val avatarUrl = commenter?.profileImageUrl ?: ""

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Top
                        ) {
                            AsyncImage(
                                model = avatarUrl.ifBlank { null },
                                contentDescription = c.senderName,
                                error = painterResource(id = R.drawable.img_app_logo),
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.15f), CircleShape)
                                    .clickable { commenter?.let(onProfileSelected) }
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                // Rounded bubble container
                                Box(
                                    modifier = Modifier
                                        .glassmorphic(
                                            isDark = isDark,
                                            backgroundColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                                            borderColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.04f),
                                            shape = RoundedCornerShape(24.dp)
                                        )
                                        .padding(horizontal = 12.dp, vertical = 8.dp)
                                ) {
                                    Column {
                                        Text(
                                            text = c.senderName,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 11.sp,
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.clickable { commenter?.let(onProfileSelected) }
                                        )
                                        if(c.replyToName.isNotBlank()) Text("Replying to ${c.replyToName}",fontSize=9.sp,color=MaterialTheme.colorScheme.secondary)
                                        Spacer(modifier = Modifier.height(2.dp))
                                        CommentBody(c.text)
                                    }
                                }
                                
                                // Comment action buttons and time below the bubble
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(start = 6.dp, top = 2.dp)
                                ) {
                                    val cTime = try {
                                        SimpleDateFormat("hh:mm a", Locale.getDefault()).apply {
                                            timeZone = TimeZone.getTimeZone("Asia/Dhaka")
                                        }.format(Date(c.timestamp))
                                    } catch (e: Exception) {
                                        ""
                                    }
                                    Text(
                                        text = cTime,
                                        fontSize = 10.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                                    )
                                    Spacer(modifier = Modifier.width(12.dp))
                                    CommentReactionControl(c.reactions, currentUserId) { emoji -> viewModel.reactToPostComment(post.id, c.commentId, emoji) }
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Text(
                                        text = "Reply",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                        modifier = Modifier.clickable { replyingFeedComment = c }
                                    )
                                }
                            }
                        }
                    }

                    if(post.comments.size>commentLimit) TextButton(onClick={commentLimit=(commentLimit+12).coerceAtMost(post.comments.size)},modifier=Modifier.fillMaxWidth()){Text("Load older comments (${post.comments.size-commentLimit})")}
                    replyingFeedComment?.let { target ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.primary.copy(alpha = .1f)).padding(start = 10.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(Modifier.width(3.dp).height(26.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text("Replying to ${target.senderName}", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                                Text(convoStickerPreview(target.text), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            IconButton(onClick = { replyingFeedComment = null }, modifier = Modifier.size(32.dp)) { Icon(Icons.Default.Close, "Cancel reply", Modifier.size(16.dp)) }
                        }
                    }
                    CommentStickerTray(feedStickersOpen) { token ->
                        val target = replyingFeedComment
                        viewModel.commentOnPost(post.id, token, target?.commentId.orEmpty(), target?.senderName.orEmpty())
                        replyingFeedComment = null; feedStickersOpen = false
                    }
                    // v5.7 comment box: quick emoji row + one glass pill holding your picture, the
                    // text, stickers and an animated send button.
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("❤️", "😂", "😍", "🔥", "👏", "😮", "😢", "🙏", "💯", "🎉").forEach { emoji ->
                            Text(emoji, fontSize = 19.sp, modifier = Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .5f)).clickable { commentInputText += emoji }.padding(horizontal = 9.dp, vertical = 5.dp))
                        }
                    }
                    val canSendComment = commentInputText.isNotBlank()
                    val sendScale by animateFloatAsState(if (canSendComment) 1f else .82f, spring(dampingRatio = .5f, stiffness = 400f), label = "comment_send")
                    Row(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .45f))
                            .border(1.dp, Brush.horizontalGradient(listOf(MaterialTheme.colorScheme.primary.copy(alpha = if (canSendComment) .8f else .3f), MaterialTheme.colorScheme.tertiary.copy(alpha = if (canSendComment) .6f else .15f))), RoundedCornerShape(26.dp))
                            .padding(start = 6.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AsyncImage(
                            model = currentUserPic.ifBlank { null },
                            contentDescription = "Me",
                            error = painterResource(id = R.drawable.img_app_logo),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(34.dp).clip(CircleShape)
                        )
                        Spacer(modifier = Modifier.width(9.dp))
                        androidx.compose.foundation.text.BasicTextField(
                            value = commentInputText,
                            onValueChange = { commentInputText = it.take(1000) },
                            maxLines = 4,
                            textStyle = androidx.compose.ui.text.TextStyle(color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp, lineHeight = 19.sp),
                            cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary),
                            modifier = Modifier.weight(1f).padding(vertical = 8.dp),
                            decorationBox = { inner ->
                                Box(contentAlignment = Alignment.CenterStart) {
                                    if (commentInputText.isEmpty()) Text(if (replyingFeedComment != null) tr("Write a reply...") else tr("Write comment..."), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f))
                                    inner()
                                }
                            }
                        )
                        CommentStickerToggle(feedStickersOpen) { feedStickersOpen = !feedStickersOpen }
                        Box(
                            Modifier.size(38.dp).graphicsLayer { scaleX = sendScale; scaleY = sendScale }.clip(CircleShape)
                                .background(if (canSendComment) Brush.linearGradient(listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.tertiary)) else Brush.linearGradient(listOf(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.surfaceVariant)))
                                .clickable(enabled = canSendComment) {
                                    val target = replyingFeedComment
                                    viewModel.commentOnPost(post.id, commentInputText.trim(), target?.commentId.orEmpty(), target?.senderName.orEmpty())
                                    commentInputText = ""; replyingFeedComment = null
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.Send, contentDescription = "Send Comment", tint = if (canSendComment) Color.White else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }

    if (showSendPost) {
        val friendIds = remember(liveMe, allUsers) {
            val me = liveMe
            if (me == null) emptySet() else (me.friends + allUsers.filter { me.uid in it.friends }.map { it.uid }).toSet()
        }
        val recipients = remember(allUsers, friendIds, sendPostQuery) {
            val query = sendPostQuery.trim().removePrefix("@").lowercase()
            allUsers.asSequence().filter { it.uid in friendIds && it.uid != currentUserId }
                .distinctBy { it.uid }
                .filter { query.isBlank() || it.name.lowercase().contains(query) || it.username.lowercase().contains(query) }
                .sortedBy { it.name.lowercase() }.toList()
        }
        AlertDialog(
            onDismissRequest = { showSendPost = false; sendPostQuery = "" },
            title = { Text("Send post to a friend", fontWeight = FontWeight.ExtraBold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(sendPostQuery, { sendPostQuery = it }, modifier = Modifier.fillMaxWidth(), leadingIcon = { Icon(Icons.Default.Search, null) }, placeholder = { Text("Search friends") }, singleLine = true, shape = RoundedCornerShape(16.dp))
                    if (recipients.isEmpty()) Text(if (friendIds.isEmpty()) "Only friends can receive a shared post. Add friends first." else "No friends match this search.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    LazyColumn(Modifier.heightIn(max = 360.dp)) {
                        items(recipients, key = { it.uid }) { person ->
                            ListItem(
                                headlineContent = { Text(person.name, fontWeight = FontWeight.Bold) },
                                supportingContent = { Text("@${person.username}") },
                                leadingContent = { AsyncImage(person.profileImageUrl.ifBlank { null }, person.name, Modifier.size(42.dp).clip(CircleShape)) },
                                modifier = Modifier.clickable {
                                    viewModel.sendPostToUser(person, post) { ok -> Toast.makeText(context, if (ok) "Sent to ${person.name}" else "Send failed", Toast.LENGTH_SHORT).show() }
                                    showSendPost = false
                                    sendPostQuery = ""
                                }
                            )
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showSendPost = false; sendPostQuery = "" }) { Text(tr("Cancel")) } }
        )
    }
    if (showReportPost) {
        var reason by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest={showReportPost=false},title={Text(tr("Report this post"))},text={OutlinedTextField(reason,{reason=it.take(1200)},label={Text("What is wrong with this post?")},minLines=4)},confirmButton={Button(onClick={viewModel.submitUserReport(post.senderId,"post",reason){ok,message->Toast.makeText(context,message,Toast.LENGTH_LONG).show();if(ok)showReportPost=false}},enabled=reason.length>=10){Text(tr("Submit"))}},dismissButton={TextButton(onClick={showReportPost=false}){Text(tr("Cancel"))}})
    }
    if (showLikers) {
        val likerIds = remember(post.id, post.reactions, post.mediaReactions) {
            (post.reactions.keys + post.mediaReactions.values.flatMap { it.keys }).distinct()
        }
        val likerProfiles = likerIds.mapNotNull { id -> allUsers.find { it.uid == id } }
        AlertDialog(
            onDismissRequest = { showLikers = false },
            title = { Text(tr("People who reacted"), fontWeight = FontWeight.ExtraBold) },
            text = {
                if (likerIds.isEmpty()) {
                    Text(tr("No reactions yet."))
                } else {
                    LazyColumn(Modifier.heightIn(max = 360.dp)) {
                        items(likerIds, key = { it }) { uid ->
                            val person = allUsers.find { it.uid == uid }
                            ListItem(
                                headlineContent = { Text(person?.name?.ifBlank { "Convo user" } ?: "Convo user", fontWeight = FontWeight.Bold) },
                                supportingContent = { Text(person?.username?.takeIf { it.isNotBlank() }?.let { "@$it" } ?: "User ID: ${uid.take(12)}") },
                                leadingContent = {
                                    AsyncImage(
                                        model = person?.profileImageUrl?.ifBlank { null },
                                        contentDescription = person?.name ?: "User",
                                        error = painterResource(R.drawable.img_app_logo),
                                        modifier = Modifier.size(42.dp).clip(CircleShape)
                                    )
                                },
                                trailingContent = { Text(post.reactions[uid] ?: "♥", fontSize = 18.sp) },
                                modifier = Modifier.clickable { person?.let { onProfileSelected(it) }; showLikers = false }
                            )
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showLikers = false }) { Text(tr("Close")) } }
        )
    }
    if (showEditPost) {
        var editTitle by remember { mutableStateOf(post.title) }
        var editText by remember { mutableStateOf(post.text) }
        var editTags by remember { mutableStateOf(post.tags.joinToString(", ")) }
        var editPrivate by remember { mutableStateOf(post.isPrivate) }
        AlertDialog(
            onDismissRequest = { showEditPost = false },
            title = { Text(tr("Edit post"), fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(editTitle, { editTitle = it.take(80) }, label = { Text(tr("Title")) }, singleLine = true)
                    OutlinedTextField(editText, { editText = it.take(1200) }, label = { Text(tr("Description")) }, minLines = 4)
                    OutlinedTextField(editTags, { editTags = it }, label = { Text(tr("Hashtags")) }, singleLine = true)
                    Row(verticalAlignment = Alignment.CenterVertically) { Text(tr("Private post"), Modifier.weight(1f)); Switch(editPrivate, { editPrivate = it }) }
                }
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.editPost(post.id, editText.trim(), editPrivate, editTitle.trim(), editTags.split(",", " ").map { it.trim().removePrefix("#") }.filter { it.isNotBlank() }.distinct()) { showEditPost = false }
                }) { Text(tr("Save")) }
            },
            dismissButton = { TextButton(onClick = { showEditPost = false }) { Text(tr("Cancel")) } }
        )
    }

}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatConversationUserItem(
    user: User,
    viewModel: ChatViewModel,
    hasActiveStory: Boolean,
    isMuted: Boolean,
    onSelect: () -> Unit,
    onLongPress: () -> Unit
) {
    // Collect the dynamic last message between currentUser and otherUser
    val lastMessageState by viewModel.getLastMessageFlow(user.uid).collectAsState(initial = null)
    
    val currentUserId = FirebaseAuthSafe.currentUserUid() ?: ""
    val unreadCounts by viewModel.unreadCountsState.collectAsState()
    val unreadCount = unreadCounts[user.uid] ?: 0
    val hasUnread = unreadCount > 0

    // Premium conversation row: one clean surface, an unread accent rail instead of a heavy
    // border, a larger avatar with a real presence ring, and a two-line message preview.
    val accent = MaterialTheme.colorScheme.primary
    // Phase F (§8.4): Premium members get an animated gold ring on their avatar.
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onSelect, onLongClick = onLongPress),
        shape = RoundedCornerShape(24.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = if (hasUnread) 3.dp else 0.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (hasUnread) accent.copy(alpha = .085f)
                             else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .32f)
        ),
        border = BorderStroke(
            width = 1.dp,
            color = if (hasUnread) accent.copy(alpha = .35f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = .55f)
        )
    ) {
        Box(Modifier.fillMaxWidth()) {
        if (hasUnread) {
            // Left accent rail: instant "unread" recognition without shouting.
            Box(
                Modifier
                    .align(Alignment.CenterStart)
                    .padding(vertical = 14.dp)
                    .width(3.dp)
                    .fillMaxHeight(.55f)
                    .clip(RoundedCornerShape(3.dp))
                    .background(accent)
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // User Avatar bubble with online indicator badge
            Box(contentAlignment = Alignment.BottomEnd) {
                // v7.1 Phase F: Premium users get an animated gold ring; a story ring
                // still wins when the user has an unseen story.
                val premiumRing = premiumRingBorder(user.isPremiumActive(), rememberReducedMotion())
                val storyModifier = if (hasActiveStory) {
                    Modifier
                        .size(56.dp)
                        .border(2.5.dp, Brush.linearGradient(listOf(Color(0xFFFF6FB5), Color(0xFFFFB25A), Color(0xFF8B7BFF))), CircleShape)
                        .padding(3.dp)
                } else if (user.isPremiumActive()) {
                    Modifier
                        .size(56.dp)
                        .then(premiumRing)
                        .padding(3.dp)
                } else {
                    Modifier
                        .size(52.dp)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = .7f), CircleShape)
                }

                if (user.profileImageUrl.isNotBlank()) {
                    AsyncImage(
                        model = user.profileImageUrl,
                        contentDescription = "Profile picture",
                        contentScale = ContentScale.Crop,
                        modifier = storyModifier.clip(CircleShape)
                    )
                } else {
                    Box(
                        modifier = storyModifier
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = user.name.take(1).uppercase(),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                // Green/Grey dynamic online status dot
                Box(
                    modifier = Modifier
                        .size(13.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .padding(2.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(CircleShape)
                            .background(if (user.isOnline) Color(0xFF4CAF50) else Color(0xFF9E9E9E))
                    )
                }
            }

            Spacer(modifier = Modifier.width(11.dp))

            // Display name + LAST MESSAGE (bold highlighted if unread!)
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f, fill = false)) {
                        val convCtx = androidx.compose.ui.platform.LocalContext.current
                        val convVersion by ConversationPrefs.version.collectAsState()
                        val convPinned = remember(convVersion, user.uid) { ConversationPrefs.isPinned(convCtx, user.uid) }
                        val convMuted = remember(convVersion, user.uid) { ConversationPrefs.isMuted(convCtx, user.uid) }
                        val convNick = remember(convVersion, user.uid) { ConversationPrefs.nickname(convCtx, user.uid) }
                        if (convPinned) { Icon(Icons.Default.PushPin, "Pinned", tint = Color(0xFFD81B60), modifier = Modifier.size(14.dp)); Spacer(Modifier.width(3.dp)) }
                        Text(
                            text = convNick.ifBlank { user.name },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = if (hasUnread) FontWeight.ExtraBold else FontWeight.Bold,
                            color = if (hasUnread) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground
                        )
                        if (user.role == "moderator") {
                            Spacer(Modifier.width(4.dp)); Icon(Icons.Outlined.Verified, "Moderator", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(15.dp))
                        } else if (user.isPremium && (user.premiumPlan == "lifetime" || user.premiumUntil > System.currentTimeMillis())) {
                            Spacer(Modifier.width(4.dp)); Icon(Icons.Outlined.Verified, "Premium", tint = Color(0xFFFFA000), modifier = Modifier.size(15.dp))
                        }
                        if (convMuted && !isMuted) { Spacer(Modifier.width(4.dp)); Icon(Icons.Default.NotificationsOff, "Muted", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(13.dp)) }
                    }
                    
                    if ((lastMessageState?.timestamp ?: 0L) > 0L) {
                        Text(
                            DateUtils.formatDateTime(LocalContext.current, lastMessageState!!.timestamp, DateUtils.FORMAT_SHOW_TIME),
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .75f),
                            modifier = Modifier.padding(end = 6.dp)
                        )
                    }
                    if (hasUnread) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(Brush.horizontalGradient(listOf(accent, accent.copy(alpha = .82f))))
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (unreadCount > 99) "99+" else unreadCount.toString(),
                                color = MaterialTheme.colorScheme.onPrimary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                    }
                }
                
                // Show last message text instead of username
                val lastKind = lastMessageState?.let { m ->
                    when {
                        !m.imageUrl.isNullOrBlank() -> "photo"
                        !m.voiceUrl.isNullOrBlank() -> "voice"
                        com.ebchat.location.LocationShare.parse(m.text)?.isLive == true -> "live_location"
                        com.ebchat.location.LocationShare.parse(m.text) != null -> "location"
                        else -> "text"
                    }
                } ?: "none"
                val lastMsgText = when (lastKind) {
                    "photo" -> "Photo"
                    "voice" -> "Voice message"
                    "live_location" -> "Live location"
                    "location" -> "Location"
                    "text" -> convoStickerPreview(lastMessageState!!.text)
                    else -> "No messages yet. Say Hello!"
                }
                val previewColor = if (hasUnread) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.onSurfaceVariant
                // Unsent text typed in this chat: show it as "Draft: …" instead of the last message.
                val draftContext = LocalContext.current
                val draftPrefs = remember { draftContext.getSharedPreferences("chat_drafts", Context.MODE_PRIVATE) }
                var draftText by remember(user.uid) { mutableStateOf(draftPrefs.getString("draft_${user.uid}", "").orEmpty().trim()) }
                DisposableEffect(user.uid) {
                    val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
                        if (key == "draft_${user.uid}") draftText = prefs.getString(key, "").orEmpty().trim()
                    }
                    draftPrefs.registerOnSharedPreferenceChangeListener(listener)
                    onDispose { draftPrefs.unregisterOnSharedPreferenceChangeListener(listener) }
                }
                if (draftText.isNotBlank() && !hasUnread) Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Edit, null, tint = Color(0xFFFF6B5E), modifier = Modifier.size(13.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Draft: ", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color(0xFFFF6B5E))
                    Text(draftText.replace('\n', ' '), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else Row(verticalAlignment = Alignment.CenterVertically) {
                    when (lastKind) {
                        "voice" -> { MicGlyph(MaterialTheme.colorScheme.primary, size = 15.dp); Spacer(Modifier.width(4.dp)) }
                        "photo" -> { PhotoGlyph(MaterialTheme.colorScheme.primary, size = 15.dp); Spacer(Modifier.width(4.dp)) }
                        "location", "live_location" -> { MapPinGlyph(Color(0xFFE53935), size = 14.dp); Spacer(Modifier.width(4.dp)) }
                    }
                    Text(
                        text = lastMsgText,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontWeight = if (hasUnread) FontWeight.Bold else FontWeight.Normal,
                        color = previewColor
                    )
                }
                val presenceText = if (user.isOnline) tr("Active now") else {
                    val since = user.offlineSince.takeIf { it > 0L } ?: user.lastActive
                    if (since <= 0L) "Offline" else formatOfflineAge(since)
                }
                Text(
                    text = presenceText,
                    fontSize = 10.sp,
                    color = if (user.isOnline) Color(0xFF35B96A) else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .72f),
                    maxLines = 1
                )
            }

            // Message Status indicators & unread markers!
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (isMuted) {
                    Icon(Icons.Default.NotificationsOff, "Muted", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                }
                if (hasUnread) {
                    // Cute glowing notification indicator badge
                    Box(
                        modifier = Modifier
                            .size(12.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary)
                    )
                } else if (lastMessageState != null && lastMessageState!!.senderId == currentUserId) {
                    // Check message receipt ticks
                    val seen = lastMessageState!!.seenByRecipient
                    Icon(
                        imageVector = if (seen) Icons.Default.DoneAll else Icons.Default.Check,
                        contentDescription = if (seen) "Seen" else "Sent",
                        tint = if (seen) Color(0xFF0288D1) else Color(0xFF9E9E9E),
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
        }
    }
}

@Composable
fun GroupItemCard(group: Group, onClick: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (group.profileUrl.isNotBlank()) {
                AsyncImage(
                    model = group.profileUrl,
                    contentDescription = group.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .border(1.5.dp, MaterialTheme.colorScheme.secondary, CircleShape)
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.secondaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Group, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
                }
            }

            Spacer(modifier = Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = group.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = if (group.lastMessage.isNotBlank()) convoStickerPreview(group.lastMessage) else "No messages in group yet",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            IconButton(onClick = onClick) {
                Icon(Icons.Default.ArrowForwardIos, contentDescription = "Enter", modifier = Modifier.size(16.dp))
            }
        }
    }
}

@Composable
private fun LinkifiedPostText(
    text: String,
    color: Color,
    styled: Boolean,
    modifier: Modifier = Modifier,
    onMentionClick: (String) -> Unit = {},
    showLinkPreview: Boolean = true
) {
    val uriHandler = LocalUriHandler.current
    val annotated = remember(text, styled) {
        Mentions.annotate(
            text,
            if (styled) Color(0xFFBDEBFF) else Color(0xFF3D8BFF),
            if (styled) Color(0xFFFFE08A) else Color(0xFF7C5CFC)
        )
    }
    val firstUrl = remember(text) { LinkPreviewRepository.firstUrl(text) }
    Column(modifier) {
        ClickableText(
            text = annotated,
            modifier = if (styled) Modifier.fillMaxWidth() else Modifier,
            style = MaterialTheme.typography.bodyMedium.copy(
                color = color,
                lineHeight = if (styled) 26.sp else 20.sp,
                fontSize = if (styled) 18.sp else 14.sp,
                textAlign = if (styled) TextAlign.Center else TextAlign.Start
            ),
            onClick = { offset ->
                annotated.getStringAnnotations("URL", offset, offset).firstOrNull()?.let {
                    runCatching { uriHandler.openUri(it.item) }
                    return@ClickableText
                }
                annotated.getStringAnnotations("MENTION", offset, offset).firstOrNull()?.let { onMentionClick(it.item) }
            }
        )
        if (showLinkPreview && !styled && !firstUrl.isNullOrBlank()) {
            Spacer(Modifier.height(8.dp))
            RichLinkPreviewCard(
                url = firstUrl,
                contentColor = MaterialTheme.colorScheme.onSurface,
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .55f)
            )
        }
    }
}

private fun postBackgroundColors(style: String): List<Color> = postCanvasColors(style)

@Composable
private fun PrivacyToggleRow(label: String, checked: Boolean, note: String? = null, onCheckedChange: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, fontSize = 13.sp)
            if (note != null) {
                Text(note, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Switch(checked = checked, onCheckedChange = { onCheckedChange() })
    }
}

@Composable
private fun ActiveContactsStrip(users: List<User>, onSelect: (User) -> Unit) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(tr("Active now"), fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.primary)
            Text("${users.size} online", fontSize = 11.sp, color = Color(0xFF35B96A))
        }
        Spacer(Modifier.height(8.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(horizontal = 2.dp)) {
            items(users, key = { it.uid }) { user ->
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.width(64.dp).clickable { onSelect(user) }
                ) {
                    Box(contentAlignment = Alignment.BottomEnd) {
                        if (user.profileImageUrl.isNotBlank()) {
                            AsyncImage(
                                model = user.profileImageUrl,
                                contentDescription = user.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.size(54.dp).clip(CircleShape).border(2.dp, Color(0xFF35B96A), CircleShape)
                            )
                        } else {
                            Box(
                                modifier = Modifier.size(54.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer).border(2.dp, Color(0xFF35B96A), CircleShape),
                                contentAlignment = Alignment.Center
                            ) { Text(user.name.take(1).uppercase(), fontWeight = FontWeight.Bold) }
                        }
                        Box(Modifier.size(15.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surface).padding(3.dp)) {
                            Box(Modifier.fillMaxSize().clip(CircleShape).background(Color(0xFF35B96A)))
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(user.name.ifBlank { "User" }, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}


@Composable
private fun SettingsHubGroup(
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 6.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(width = 14.dp, height = 4.dp).clip(CircleShape).background(Brush.horizontalGradient(listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.tertiary))))
            Spacer(Modifier.width(7.dp))
            Text(
                text = tr(title),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = FontWeight.Bold
            )
        }
        Column(Modifier.fillMaxWidth().liquidCard(shape = RoundedCornerShape(25.dp)), content = content)
    }
}

/** Profile → "Your Convo profile": copy or share the in-app profile link (v7.0: no web version). */
@Composable
private fun ProfileWebCard(user: com.ebchat.data.User) {
    val context = LocalContext.current
    val link = remember(user.uid) { "convochat://profile?uid=${android.net.Uri.encode(user.uid)}" }
    Card(
        shape = RoundedCornerShape(26.dp),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent),
        modifier = Modifier.fillMaxWidth()
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(26.dp))
                .background(Brush.linearGradient(listOf(Color(0xFF0B1B3A), Color(0xFF13284F), Color(0xFF0A3550))))
                .border(1.dp, Color(0xFF4FA8FF).copy(alpha = .35f), RoundedCornerShape(26.dp))
        ) {
            Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(36.dp).clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF2F8DFF).copy(alpha = .22f)),
                        contentAlignment = Alignment.Center
                    ) { Icon(Icons.Outlined.Language, null, Modifier.size(19.dp), tint = Color(0xFF8CCBFF)) }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Your Convo profile", color = Color.White, fontWeight = FontWeight.ExtraBold)
                        Text("convochat://profile", fontSize = 10.sp, color = Color(0xFFB7C6E4), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Text(
                    "Your photo, bio and stats. Share this link — it opens your profile in the Convo Chat app.",
                    fontSize = 11.sp, color = Color(0xFFC9D6EE), lineHeight = 16.sp
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            (context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                                .setPrimaryClip(android.content.ClipData.newPlainText("Convo profile link", link))
                            Toast.makeText(context, "Profile link copied", Toast.LENGTH_SHORT).show()
                        },
                        shape = RoundedCornerShape(15.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2F8DFF)),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Outlined.Link, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Copy link", fontSize = 13.sp)
                    }
                    OutlinedButton(
                        onClick = {
                            context.startActivity(
                                android.content.Intent.createChooser(
                                    android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(android.content.Intent.EXTRA_TEXT, "${user.name} — Convo profile\n$link")
                                    }, "Share profile"
                                )
                            )
                        },
                        shape = RoundedCornerShape(15.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF8CCBFF).copy(alpha = .5f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFF8CCBFF)),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Outlined.Share, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Share", fontSize = 13.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsHubRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    accent: Color,
    onClick: () -> Unit,
    trailingValue: String? = null,
    enabled: Boolean = true
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(Brush.horizontalGradient(listOf(accent.copy(alpha = .10f), accent.copy(alpha = .03f), Color.Transparent)))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Brush.linearGradient(listOf(lerp(accent, Color.White, .22f), accent, lerp(accent, Color.Black, .12f))))
                .border(1.dp, Color.White.copy(alpha = .35f), RoundedCornerShape(14.dp)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(21.dp))
        }
        Column(
            modifier = Modifier.weight(1f).padding(start = 12.dp, end = 7.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(tr(title), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(tr(subtitle), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (!trailingValue.isNullOrBlank()) {
            Text(
                trailingValue,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 82.dp).padding(end = 3.dp)
            )
        }
        Box(Modifier.size(26.dp).clip(CircleShape).background(accent.copy(alpha = .16f)), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.ChevronRight, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun SettingsHubDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 68.dp)
            .height(1.dp)
            .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = .42f))
    )
}

private fun settingsPageTitle(page: String): String = when (page) {
    "profile" -> "Profile details"
    "theme" -> "App theme"
    "call" -> "Call appearance"
    "chat" -> "Chat settings"
    "bubbles" -> "Bubbles & spacing"
    "sounds" -> "Sounds"
    "backgrounds" -> "Chat backgrounds"
    "privacy" -> "Privacy controls"
    "notifications" -> "Notifications & calls"
    "viewers" -> "Profile viewers"
    "devices" -> "Account security"
    "web" -> "Web version"
    "blocked" -> "Blocked accounts"
    "smart" -> "Smart tools"
    "language" -> "Language"
    else -> "Settings"
}

private fun settingsPageSubtitle(page: String): String = when (page) {
    "profile" -> "Photo, bio, links and account details"
    "theme" -> "Light, dark and premium looks for the whole app"
    "call" -> "Skins and textures for audio and video calls"
    "chat" -> "How messages look and send"
    "bubbles" -> "Make chat bubbles yours: style, border, padding and time"
    "sounds" -> "Custom MP3 sounds saved on this phone"
    "backgrounds" -> "Themes and photo backgrounds for chats"
    "privacy" -> "App lock, presence, receipts and AI"
    "notifications" -> "Alerts, sounds and incoming-call access"
    "viewers" -> "Stored only on this phone"
    "devices" -> "2-step verification, devices & alerts"
    "web" -> "Browsers currently signed in to your account"
    "blocked" -> "People who cannot contact you"
    "smart" -> "Quiet hours, motion, live location and storage"
    "language" -> "Choose your app language"
    else -> ""
}

private data class AppThemePreview(val name: String, val background: Color, val surface: Color, val accent: Color)

/** Miniature phone preview of an app theme: background, a card and two chat bubbles. */
@Composable
private fun AppThemeTile(preview: AppThemePreview, selected: Boolean, locked: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val isLight = preview.background.luminance() > .5f
    val textColor = if (isLight) Color(0xFF1B1B24) else Color.White
    Column(modifier.clip(RoundedCornerShape(18.dp)).clickable(onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.fillMaxWidth().height(126.dp).clip(RoundedCornerShape(18.dp))
                .background(Brush.verticalGradient(listOf(preview.background, lerp(preview.background, preview.accent, .16f))))
                .border(if (selected) 3.dp else 1.dp, if (selected) preview.accent else textColor.copy(alpha = .12f), RoundedCornerShape(18.dp))
                .padding(8.dp)
        ) {
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(14.dp).clip(CircleShape).background(preview.accent))
                    Spacer(Modifier.width(4.dp))
                    Box(Modifier.height(5.dp).fillMaxWidth(.6f).clip(CircleShape).background(textColor.copy(alpha = .55f)))
                }
                Box(Modifier.fillMaxWidth().height(26.dp).clip(RoundedCornerShape(8.dp)).background(preview.surface.copy(alpha = if (isLight) 1f else .9f)).border(1.dp, textColor.copy(alpha = .06f), RoundedCornerShape(8.dp)))
                Box(Modifier.fillMaxWidth(.7f).height(14.dp).clip(RoundedCornerShape(7.dp)).background(preview.surface))
                Box(Modifier.align(Alignment.End).fillMaxWidth(.62f).height(14.dp).clip(RoundedCornerShape(7.dp)).background(preview.accent))
                Spacer(Modifier.weight(1f))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    repeat(4) { i -> Box(Modifier.size(6.dp).clip(CircleShape).background(if (i == 0) preview.accent else textColor.copy(alpha = .3f))) }
                }
            }
            if (selected) Box(Modifier.align(Alignment.TopEnd).size(20.dp).clip(CircleShape).background(preview.accent), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.Check, "Active", tint = if (preview.accent.luminance() > .5f) Color.Black else Color.White, modifier = Modifier.size(13.dp))
            }
            if (locked) Box(Modifier.align(Alignment.TopEnd).size(22.dp).clip(CircleShape).background(Color.Black.copy(alpha = .55f)), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.Lock, "Premium", tint = Color(0xFFFFD166), modifier = Modifier.size(13.dp))
            }
        }
        Spacer(Modifier.height(5.dp))
        Text(preview.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 11.sp, fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Medium)
    }
}


/** Full-screen maintenance card with a live countdown when the admin set a timer. */
@Composable
fun MaintenanceCountdownCard(title: String, message: String, endsAt: Long, startedAt: Long) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(endsAt) {
        while (true) { now = System.currentTimeMillis(); kotlinx.coroutines.delay(1000) }
    }
    val remaining = (endsAt - now).coerceAtLeast(0L)
    val total = (endsAt - startedAt).coerceAtLeast(1L)
    val motion = rememberInfiniteTransition(label = "maintenance")
    val spin by motion.animateFloat(0f, 360f, infiniteRepeatable(tween(6000, easing = LinearEasing)), label = "gear")
    val glow by motion.animateFloat(.6f, 1f, infiniteRepeatable(tween(1400), RepeatMode.Reverse), label = "glow")
    Box(
        Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF0E0B2A), Color(0xFF2A1458), Color(0xFF0B1E3A)))),
        contentAlignment = Alignment.Center
    ) {
        Column(
            Modifier.padding(26.dp).clip(RoundedCornerShape(34.dp))
                .background(Color.White.copy(alpha = .08f))
                .border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(.35f), Color.White.copy(.05f))), RoundedCornerShape(34.dp))
                .padding(26.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(contentAlignment = Alignment.Center) {
                Box(Modifier.size(110.dp).graphicsLayer { alpha = glow }.clip(CircleShape).background(Brush.radialGradient(listOf(Color(0xFF8B7CFF).copy(.55f), Color.Transparent))))
                Icon(Icons.Outlined.Settings, null, tint = Color.White, modifier = Modifier.size(58.dp).graphicsLayer { rotationZ = spin })
            }
            Spacer(Modifier.height(14.dp))
            Text(title, color = Color.White, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            Text(message, color = Color.White.copy(.78f), textAlign = TextAlign.Center)
            if (endsAt > 0L) {
                Spacer(Modifier.height(22.dp))
                if (remaining > 0L) {
                    val hours = remaining / 3_600_000L
                    val minutes = (remaining / 60_000L) % 60
                    val seconds = (remaining / 1000L) % 60
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        listOf(hours to "HRS", minutes to "MIN", seconds to "SEC").forEach { (value, unit) ->
                            Column(
                                Modifier.width(72.dp).clip(RoundedCornerShape(18.dp)).background(Color.White.copy(.12f)).padding(vertical = 10.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text("%02d".format(value), color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Black)
                                Text(unit, color = Color.White.copy(.6f), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    LinearProgressIndicator(
                        progress = { (1f - remaining.toFloat() / total).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
                        color = Color(0xFF8B7CFF), trackColor = Color.White.copy(.15f)
                    )
                    Spacer(Modifier.height(8.dp))
                    Text("Back at ${java.text.SimpleDateFormat("h:mm a", java.util.Locale.getDefault()).format(java.util.Date(endsAt))}", color = Color.White.copy(.6f), fontSize = 12.sp)
                } else {
                    CircularProgressIndicator(color = Color.White)
                    Spacer(Modifier.height(10.dp))
                    Text("Almost done — finishing up…", color = Color.White, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}


/** Instagram-style heart that pops on double-tap. [trigger] increments for every double-tap. */
@Composable
fun HeartBurstOverlay(trigger: Int, modifier: Modifier = Modifier) {
    if (trigger == 0) return
    val scale = remember { Animatable(0f) }
    val alpha = remember { Animatable(0f) }
    LaunchedEffect(trigger) {
        alpha.snapTo(1f); scale.snapTo(.2f)
        scale.animateTo(1.15f, spring(dampingRatio = .45f, stiffness = 420f))
        scale.animateTo(1f, tween(120))
        kotlinx.coroutines.delay(380)
        alpha.animateTo(0f, tween(260))
    }
    Icon(
        Icons.Default.Favorite, null,
        tint = Color.White,
        modifier = modifier.size(96.dp).graphicsLayer {
            scaleX = scale.value; scaleY = scale.value; this.alpha = alpha.value
            shadowElevation = 18f
        }
    )
}

/** One row of the redesigned account menu: colored icon chip, bold label, optional chevron. */
@Composable
private fun AccountMenuRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    gradient: List<Color>,
    label: String,
    chevron: Boolean = true,
    danger: Boolean = false,
    onClick: () -> Unit
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(15.dp))
            .background(
                if (danger) Brush.linearGradient(listOf(Color(0xFFE11D48).copy(alpha = .16f), Color(0xFF9F1239).copy(alpha = .16f)))
                else Brush.linearGradient(listOf(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .50f), MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .32f)))
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(36.dp).clip(RoundedCornerShape(11.dp)).background(Brush.linearGradient(gradient)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, null, tint = Color.White, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(12.dp))
        Text(
            label,
            modifier = Modifier.weight(1f),
            fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp,
            color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
        )
        if (chevron) {
            Icon(Icons.Default.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
        }
    }
}
