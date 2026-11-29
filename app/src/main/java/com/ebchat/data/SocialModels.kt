package com.ebchat.data

/**
 * Post-music fields (v7.0).
 *
 * NOTE: the [Post] model itself lives in Models.kt, not here, and it already carries
 * `audioUrl`, `audioTitle`, `audioArtist` (+ `audioArtwork`, `audioSource`) — so no
 * field was added or renamed there. The one requested name that did not exist was
 * `audioProvider`: it is the same value as `Post.audioSource` ("audius" | "itunes" |
 * "deezer" | "radio" | "openverse" | "fma" | "jamendo" | "freesound"), exposed here as
 * a read-only alias so post-music code can use the `audioProvider` name without
 * duplicating the stored field. If a separately stored `audioProvider` field is ever
 * wanted, add it to `Post` in Models.kt (and to the Firestore mapping in
 * ChatViewModel.createPost) — do not add a second copy here.
 */
val Post.audioProvider: String get() = audioSource

/** Build the playable track for a post's attached music, or null when it has none. */
fun Post.toAudioTrack(): AudioTrack? {
    if (!audioUrl.startsWith("https://")) return null
    return AudioTrack(
        id = audioUrl, title = audioTitle.ifBlank { "Audio" }, artist = audioArtist,
        url = audioUrl, artwork = audioArtwork, source = audioSource
    )
}

/** Firestore notification copied to Room and then removed remotely after acknowledgement. */
data class ActivityNotification(
    val id: String = "",
    val ownerId: String = "",
    val actorId: String = "",
    val actorName: String = "",
    val actorImageUrl: String = "",
    val type: String = "",
    val targetId: String = "",
    val text: String = "",
    val timestamp: Long = 0L,
    val isRead: Boolean = false
)

data class FriendRequest(
    val id: String = "",
    val senderId: String = "",
    val receiverId: String = "",
    val senderName: String = "",
    val senderImageUrl: String = "",
    val status: String = "pending",
    val timestamp: Long = 0L
)

data class MessageRequest(
    val id: String = "",
    val senderId: String = "",
    val receiverId: String = "",
    val senderName: String = "",
    val preview: String = "",
    val status: String = "pending",
    val timestamp: Long = 0L
)
