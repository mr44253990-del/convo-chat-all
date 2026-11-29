package com.ebchat.reels

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ebchat.ui.tr
import com.ebchat.video.SharedCachedVideo
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * v7.1 Phase C — TikTok-style endless vertical feed of free-provider videos.
 * Admin-gated: only rendered when FlagshipConfig.onlineReelsEnabled is true.
 *
 * - Like: heart only, NO count is ever shown (likes are local Room rows).
 * - Share: the provider's page URL (attribution terms), never the raw MP4.
 * - Every video carries its attribution line at the bottom.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun OnlineReelsScreen(
    config: OnlineReelsConfig,
    workerUrl: String,
    onClose: () -> Unit,
    onCreateReel: () -> Unit = {}
) {
    val context = LocalContext.current
    val vm: OnlineReelsViewModel = viewModel()
    val state by vm.state.collectAsState()

    LaunchedEffect(config, workerUrl) { vm.start(config, workerUrl) }

    val pager = rememberPagerState(initialPage = 0, pageCount = { state.items.size.coerceAtLeast(1) })
    var previousKey by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(pager, state.items.size) {
        snapshotFlow { pager.currentPage }
            .map { it.coerceIn(0, (state.items.size - 1).coerceAtLeast(0)) }
            .distinctUntilChanged()
            .collectLatest { page ->
                val key = state.items.getOrNull(page)?.key
                if (key != null) {
                    vm.onPageChanged(page, previousKey)
                    previousKey = key
                }
            }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        when {
            state.loading && state.items.isEmpty() -> {
                Column(
                    Modifier.fillMaxSize().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    CircularProgressIndicator(color = Color.White)
                    Spacer(Modifier.height(16.dp))
                    Text(tr("Loading Reels…"), color = Color.White.copy(.8f))
                }
            }
            state.items.isEmpty() -> {
                OnlineReelsEmptyState(
                    error = state.error,
                    attempted = state.attempted,
                    onRetry = { vm.retry() },
                    onClose = onClose
                )
            }
            else -> {
                VerticalPager(
                    state = pager,
                    modifier = Modifier.fillMaxSize(),
                    beyondViewportPageCount = 1
                ) { page ->
                    val reel = state.items.getOrNull(page) ?: return@VerticalPager
                    val liked = reel.key in state.likedKeys
                    Box(Modifier.fillMaxSize().background(Color.Black)) {
                        SharedCachedVideo(
                            ownerId = "online_reel_${reel.key}",
                            videoUrl = reel.videoUrl,
                            thumbnailUrl = reel.posterUrl,
                            active = pager.currentPage == page,
                            playWhenReady = pager.currentPage == page,
                            sound = true,
                            cacheKey = reel.key,
                            modifier = Modifier.fillMaxSize()
                        )
                        // Right rail: like (no count, ever) + share.
                        Column(
                            Modifier.align(Alignment.CenterEnd).padding(end = 10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            IconButton(onClick = { vm.toggleLike(reel) }) {
                                Icon(
                                    if (liked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                                    contentDescription = if (liked) "Liked" else "Like",
                                    tint = if (liked) Color(0xFFFF4D6D) else Color.White,
                                    modifier = Modifier.size(32.dp)
                                )
                            }
                            IconButton(onClick = {
                                val send = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, vm.shareText(reel))
                                }
                                context.startActivity(Intent.createChooser(send, "Share reel"))
                            }) {
                                Icon(Icons.Filled.Share, "Share", tint = Color.White, modifier = Modifier.size(30.dp))
                            }
                        }
                        // Bottom: title / author / attribution (always visible).
                        Column(
                            Modifier.align(Alignment.BottomStart)
                                .fillMaxWidth()
                                .padding(start = 14.dp, end = 64.dp, bottom = 18.dp)
                        ) {
                            Text(
                                reel.title.ifBlank { reel.authorName },
                                color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp,
                                maxLines = 2, overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                "@${reel.authorName} · ${reel.provider.replaceFirstChar { it.uppercase() }}",
                                color = Color.White.copy(.75f), fontSize = 13.sp
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                reel.attributionText.ifBlank { "Video" },
                                color = Color.White.copy(.6f), fontSize = 11.sp,
                                modifier = Modifier.clickable {
                                    val target = reel.attributionUrl.ifBlank { reel.pageUrl }
                                    runCatching {
                                        context.startActivity(
                                            Intent(Intent.ACTION_VIEW, Uri.parse(target))
                                        )
                                    }
                                }
                            )
                        }
                        if (state.loadingMore && page == state.items.size - 1) {
                            CircularProgressIndicator(
                                color = Color.White,
                                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 64.dp).size(28.dp)
                            )
                        }
                    }
                }
            }
        }
        // Top bar.
        Row(
            Modifier.align(Alignment.TopStart).fillMaxWidth()
                .windowInsetsPadding(WindowInsets.statusBars).padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onClose,
                modifier = Modifier.background(Color.Black.copy(.28f), CircleShape)
            ) { Icon(Icons.Filled.Close, "Close", tint = Color.White) }
            Text(
                tr("Reels"), color = Color.White, fontWeight = FontWeight.Black,
                fontSize = 20.sp, modifier = Modifier.padding(start = 8.dp)
            )
            Spacer(Modifier.weight(1f))
            Surface(color = Color.Black.copy(.32f), shape = RoundedCornerShape(20.dp)) {
                Text(
                    tr("Online"), color = Color.White.copy(.85f), fontSize = 11.sp,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                )
            }
        }
    }
}

@Composable
private fun OnlineReelsEmptyState(
    error: String?,
    attempted: List<ReelsRepository.ProviderAttempt>,
    onRetry: () -> Unit,
    onClose: () -> Unit
) {
    Column(
        Modifier.fillMaxSize().background(Color.Black)
            .windowInsetsPadding(WindowInsets.statusBars).padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Back", tint = Color.White) }
            Text(tr("Reels"), color = Color.White, fontWeight = FontWeight.Black, fontSize = 22.sp, modifier = Modifier.weight(1f))
        }
        Column(
            Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(tr("No reels right now"), color = Color.White, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text(
                error ?: "Check back later.",
                color = Color.White.copy(.65f), textAlign = TextAlign.Center
            )
            if (attempted.isNotEmpty()) {
                Spacer(Modifier.height(16.dp))
                attempted.forEach { attempt ->
                    Text(
                        "${attempt.provider}: " + when {
                            !attempt.keySet && attempt.provider != "archive" -> "API key not set (Worker secret)"
                            attempt.error != null -> attempt.error
                            attempt.status == 429 -> "Rate limited — cooling down"
                            else -> "HTTP ${attempt.status}"
                        },
                        color = Color.White.copy(.5f), fontSize = 12.sp, textAlign = TextAlign.Center
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            Button(onClick = onRetry) {
                Icon(Icons.Filled.Refresh, null)
                Spacer(Modifier.width(6.dp))
                Text(tr("Retry"))
            }
        }
    }
}
