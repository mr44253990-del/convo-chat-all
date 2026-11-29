package com.ebchat.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ebchat.data.ChatFolder

/**
 * WhatsApp-style chat folders (tabs), v7.0.0.
 *
 * [ChatListItem] is deliberately UI-neutral: the coordinator maps whatever the
 * home screen already has (a [com.ebchat.data.User] + unread count from
 * ChatViewModel, or a [com.ebchat.data.Group]) into it, so [filterChats] stays
 * a pure function that can be unit-tested without Compose or Firebase.
 * Archived chats never appear in ALL / UNREAD / GROUPS / PERSONAL — only in
 * ARCHIVED. (HomeScreen already tracks archived ids in ConversationPrefs.)
 */
data class ChatListItem(
    val id: String,
    val title: String,
    val isGroup: Boolean = false,
    val unreadCount: Int = 0,
    val isArchived: Boolean = false,
    val lastMessageAt: Long = 0L
)

/** Pure filtering logic for the folder tabs. Order is preserved (callers sort first). */
fun filterChats(chats: List<ChatListItem>, folder: ChatFolder): List<ChatListItem> = when (folder) {
    ChatFolder.ALL -> chats.filter { !it.isArchived }
    ChatFolder.UNREAD -> chats.filter { !it.isArchived && it.unreadCount > 0 }
    ChatFolder.GROUPS -> chats.filter { !it.isArchived && it.isGroup }
    ChatFolder.PERSONAL -> chats.filter { !it.isArchived && !it.isGroup }
    ChatFolder.ARCHIVED -> chats.filter { it.isArchived }
}

/** Per-folder counts, for the tab badges. Counts follow the same rules as [filterChats]. */
fun folderCounts(chats: List<ChatListItem>): Map<ChatFolder, Int> =
    ChatFolder.entries.associateWith { folder -> filterChats(chats, folder).size }

/** Display label for a folder tab. */
fun ChatFolder.label(): String = when (this) {
    ChatFolder.ALL -> "All"
    ChatFolder.UNREAD -> "Unread"
    ChatFolder.GROUPS -> "Groups"
    ChatFolder.PERSONAL -> "Personal"
    ChatFolder.ARCHIVED -> "Archived"
}

/**
 * Horizontally scrolling folder tabs. Shows the ARCHIVED tab only when there
 * is at least one archived chat, so the bar stays short for most users.
 */
@Composable
fun ChatFolderTabs(
    chats: List<ChatListItem>,
    selected: ChatFolder,
    onSelect: (ChatFolder) -> Unit,
    modifier: Modifier = Modifier
) {
    val counts = folderCounts(chats)
    val visibleFolders = ChatFolder.entries.filter {
        it != ChatFolder.ARCHIVED || (counts[ChatFolder.ARCHIVED] ?: 0) > 0
    }
    LazyRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
    ) {
        items(visibleFolders, key = { it.name }) { folder ->
            val count = counts[folder] ?: 0
            FilterChip(
                selected = selected == folder,
                onClick = { onSelect(folder) },
                label = {
                    Text(
                        if (folder == ChatFolder.UNREAD && count > 0) "${folder.label()} ($count)"
                        else folder.label()
                    )
                }
            )
        }
    }
}
