package com.ebchat.ui

import android.app.Activity
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.ebchat.data.Message
import com.ebchat.data.MessageActions

/**
 * View-once (WhatsApp-style) messages, v7.0.0.
 *
 * Rules enforced here and in [MessageActions]:
 * - A view-once photo/video may be opened exactly once. The caller must call
 *   [MessageActions.markViewOnceOpened] and persist the returned copy BEFORE
 *   showing the media, keeping the media URL only in memory for that one
 *   viewing. After that the bubble permanently shows "Opened — photo expired".
 * - The media URL is stripped from the stored message on open, so it cannot be
 *   re-downloaded or re-opened after the app restarts.
 * - Screenshots: Compose cannot block screenshots by itself. The caller MUST
 *   apply [applyViewOnceSecure] to the hosting Activity while a view-once
 *   viewer is open (and [clearViewOnceSecure] when it closes). This sets
 *   [WindowManager.LayoutParams.FLAG_SECURE], which blocks screenshots and
 *   screen recording for the whole window while it is set.
 */

/** Sets FLAG_SECURE on the Activity window while view-once media is on screen. */
fun applyViewOnceSecure(activity: Activity) {
    // Phase F (§9): ref-counted via ScreenshotGuard — closing the viewer must
    // never clear a flag the chat/call route still needs.
    ScreenshotGuard.acquire(activity, ScreenshotGuard.Owner.VIEW_ONCE)
}

/** Removes the FLAG_SECURE set by [applyViewOnceSecure]. */
fun clearViewOnceSecure(activity: Activity) {
    ScreenshotGuard.release(activity, ScreenshotGuard.Owner.VIEW_ONCE)
}

/** Send-box toggle: "1" badge means the next photo/video is sent as view-once. */
@Composable
fun ViewOnceSendToggle(
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(contentAlignment = Alignment.Center) {
            IconButton(onClick = { onToggle(!enabled) }) {
                Icon(
                    imageVector = if (enabled) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                    contentDescription = if (enabled) "View once on — tap to turn off" else "View once off — tap to turn on",
                    tint = if (enabled) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (enabled) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center
                ) {
                    Text("1", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        Text(
            text = if (enabled) "View once" else "View once off",
            style = MaterialTheme.typography.labelMedium,
            color = if (enabled) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.width(4.dp))
        Switch(checked = enabled, onCheckedChange = onToggle)
    }
}

/**
 * View-once bubble for an image message.
 *
 * States: unopened (tap to view) -> viewing (the [mediaUrl] passed in memory,
 * shown once) -> opened (permanent "Opened — photo expired" state).
 * The caller owns the open flow: on tap it reads the media URL out of
 * [message], calls [MessageActions.markViewOnceOpened], persists the result,
 * then passes the in-memory URL back as [viewingUrl] for this one viewing.
 * [viewingUrl] must never be written back into the stored message.
 */
@Composable
fun ViewOnceBubble(
    message: Message,
    viewingUrl: String?,
    onTapToView: (Message) -> Unit,
    onViewingDismissed: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val activity = context as? Activity
    var showViewer by remember(message.messageId) { mutableStateOf(false) }

    // FLAG_SECURE only while the full-screen viewer is actually open.
    DisposableEffect(showViewer) {
        if (showViewer) activity?.let { applyViewOnceSecure(it) }
        onDispose { if (showViewer) activity?.let { clearViewOnceSecure(it) } }
    }

    if (MessageActions.isViewOnceExpired(message)) {
        Row(
            modifier = modifier
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .6f))
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Default.VisibilityOff, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(8.dp))
            Text("Opened — photo expired", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
        }
        return
    }

    val expired = MessageActions.isExpired(message, System.currentTimeMillis())
    Column(modifier = modifier) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(4f / 3f)
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .clickable(enabled = !expired) { onTapToView(message) },
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    Icons.Default.Visibility,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(36.dp)
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = if (expired) "View-once photo expired" else "Photo · Tap to view once",
                    fontWeight = FontWeight.Medium,
                    fontSize = 14.sp
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Disappears after you open it",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = "Screenshots are blocked while viewing (FLAG_SECURE).",
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }

    if (showViewer && viewingUrl != null) {
        AlertDialog(
            onDismissRequest = { showViewer = false; onViewingDismissed() },
            title = { Text("View once") },
            text = {
                AsyncImage(
                    model = viewingUrl,
                    contentDescription = "View-once photo",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth().aspectRatio(4f / 3f).clip(RoundedCornerShape(12.dp))
                )
            },
            confirmButton = {
                TextButton(onClick = { showViewer = false; onViewingDismissed() }) { Text("Close") }
            }
        )
    }

    // The tap handler above hands the message to the caller; the caller sets
    // viewingUrl once it has persisted the opened state, which opens the viewer.
    androidx.compose.runtime.LaunchedEffect(viewingUrl) {
        if (viewingUrl != null) showViewer = true
    }
}
