package com.ebchat.data

/**
 * Music attached to a post draft (v7.0).
 *
 * A post never uploads audio: it only stores the stream address and the track details
 * ([Post.audioUrl], [Post.audioTitle], [Post.audioArtist], [Post.audioSource] — see
 * Models.kt). This file is the single place that decides whether a picked track may be
 * attached to a draft, so the composer, the picker and the feed all agree.
 */
object PostMusic {
    /** Longest stream address a post may store (matches the 600-char cap in ChatViewModel). */
    const val MAX_AUDIO_URL_LENGTH = 600

    /** True when [url] is a usable stream address for a post: https and within the length cap. */
    fun isValidAudioUrl(url: String): Boolean =
        url.startsWith("https://") && url.length <= MAX_AUDIO_URL_LENGTH

    /** Human-readable reason [isValidAudioUrl] fails, or null when the URL is fine. */
    fun audioUrlError(url: String): String? = when {
        url.isBlank() -> "No track selected"
        !url.startsWith("https://") -> "Music must use a secure (https) stream address"
        url.length > MAX_AUDIO_URL_LENGTH -> "Music address is too long (max $MAX_AUDIO_URL_LENGTH characters)"
        else -> null
    }

    /** The stored post fields for [track], or null when the track cannot be attached. */
    fun toPostFields(track: AudioTrack): PostAudioFields? {
        if (audioUrlError(track.url) != null) return null
        return PostAudioFields(
            audioUrl = track.url,
            audioTitle = track.title.take(80),
            audioArtist = track.artist.take(80),
            audioProvider = track.source
        )
    }
}

/** The four audio values stored on a [Post] when music is attached. */
data class PostAudioFields(
    val audioUrl: String,
    val audioTitle: String,
    val audioArtist: String,
    /** Provider id — stored on the post as `audioSource` (see [Post.audioProvider]). */
    val audioProvider: String
)

/**
 * Mutable draft state for the post composer's music picker.
 * Holds at most one track; [attach] refuses tracks whose URL fails validation.
 */
class PostMusicPickerState(initial: AudioTrack? = null) {
    var track: AudioTrack? = initial
        private set

    val hasTrack: Boolean get() = track != null

    /** Attach [candidate]; returns an error message when it cannot be attached, null on success. */
    fun attach(candidate: AudioTrack): String? {
        val error = PostMusic.audioUrlError(candidate.url)
        if (error != null) return error
        track = candidate
        return null
    }

    /** Remove the attached track from the draft. */
    fun detach() {
        track = null
    }

    /** Stored post fields for the attached track, or null when nothing is attached. */
    fun toPostFields(): PostAudioFields? = track?.let { PostMusic.toPostFields(it) }
}
