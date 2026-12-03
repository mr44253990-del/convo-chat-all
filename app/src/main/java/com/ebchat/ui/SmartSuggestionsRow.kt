package com.ebchat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.MarkChatUnread
import androidx.compose.material.icons.filled.PeopleAlt
import androidx.compose.material.icons.filled.SmartDisplay
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ebchat.data.Post
import com.ebchat.data.User

/**
 * v7.3 smart suggestions row on home.
 *
 * Real suggestions only — every card is built from data the home screen
 * already has, and the row renders nothing at all when there is nothing
 * real to suggest (never invented content):
 * - Top unread chat → "Reply to {name}" (highest unread count wins).
 * - Most recent conversation → "Continue with {name}".
 * - Newest reel post → "Watch reels" (the reel that actually exists).
 * - Only when the user has no conversations at all → "Find people to chat".
 */
private data class SmartSuggestion(
    val key: String,
    val icon: ImageVector,
    val tint: Color,
    val title: String,
    val subtitle: String,
    val onClick: () -> Unit
)

@Composable
fun SmartSuggestionsRow(
    users: List<User>,
    unreadCounts: Map<String, Int>,
    conversationOrder: List<String>,
    latestReel: Post?,
    hasConversations: Boolean,
    onUserSelected: (User) -> Unit,
    onOpenReel: (String?) -> Unit,
    onOpenChats: () -> Unit,
    modifier: Modifier = Modifier
) {
    val byUid = remember(users) { users.associateBy { it.uid } }
    val suggestions = remember(byUid, unreadCounts, conversationOrder, latestReel, hasConversations) {
        val list = mutableListOf<SmartSuggestion>()
        val topUnread = unreadCounts.entries
            .filter { it.value > 0 }
            .maxByOrNull { it.value }
            ?.let { entry -> byUid[entry.key]?.let { user -> user to entry.value } }
        topUnread?.let { (user, count) ->
            list += SmartSuggestion(
                key = "reply_${user.uid}",
                icon = Icons.Default.MarkChatUnread,
                tint = WarmGlassTokens.TilePink,
                title = "Reply to ${user.name.substringBefore(' ').ifBlank { "them" }}",
                subtitle = "$count unread message${if (count == 1) "" else "s"}",
                onClick = { onUserSelected(user) }
            )
        }
        conversationOrder.firstOrNull { it != topUnread?.first?.uid }
            ?.let { byUid[it] }
            ?.let { user ->
                list += SmartSuggestion(
                    key = "continue_${user.uid}",
                    icon = Icons.Default.Chat,
                    tint = WarmGlassTokens.TileViolet,
                    title = "Continue with ${user.name.substringBefore(' ').ifBlank { "them" }}",
                    subtitle = "Your most recent chat",
                    onClick = { onUserSelected(user) }
                )
            }
        latestReel?.let { reel ->
            list += SmartSuggestion(
                key = "reel_${reel.id}",
                icon = Icons.Default.SmartDisplay,
                tint = WarmGlassTokens.TilePeach,
                title = "Watch reels",
                subtitle = "Newest reel from ${reel.senderName.substringBefore(' ').ifBlank { "a friend" }}",
                onClick = { onOpenReel(reel.id) }
            )
        }
        if (!hasConversations) {
            list += SmartSuggestion(
                key = "find_people",
                icon = Icons.Default.PeopleAlt,
                tint = WarmGlassTokens.TileBlue,
                title = "Find people to chat",
                subtitle = "Discover friends on Convo Chat",
                onClick = onOpenChats
            )
        }
        list.take(3)
    }
    if (suggestions.isEmpty()) return

    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "For you",
            color = warmOnBackground(),
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = 20.dp)
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(suggestions, key = { it.key }) { suggestion ->
                WarmGlassCard(
                    onClick = suggestion.onClick,
                    modifier = Modifier.width(232.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(40.dp).clip(CircleShape)
                                .background(suggestion.tint),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(suggestion.icon, null, tint = WarmGlassTokens.Ink, modifier = Modifier.size(20.dp))
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(
                                suggestion.title,
                                color = WarmGlassTokens.Ink, fontSize = 13.sp,
                                fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                suggestion.subtitle,
                                color = WarmGlassTokens.InkSoft, fontSize = 11.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}
