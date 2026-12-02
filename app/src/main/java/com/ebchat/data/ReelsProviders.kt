package com.ebchat.data

/**
 * Online reels providers (v7.2) — admin switches for the Worker feed.
 *
 * The feed lives in the Worker: `GET /reels/feed?q=&limit=&page=&provider=`
 * (cloudflare-worker.js, API 56). Providers run in the priority order in [allIds];
 * the first provider that returns at least one video wins. The Worker already
 * filters its chain on the `provider` query parameter (a comma list such as
 * `provider=pixabay,archive`), so turning a provider off needs **no Worker change**
 * — the app only has to pass the enabled list.
 *
 * Wired end to end: HomeScreen passes [enabledIds] into
 * [com.ebchat.ui.ReelsFeedScreen], and [ReelsFeedClient.fetchPage] sends it as the
 * `provider` query parameter. The feed client must:
 *  1. read [enabledIds] from the current [FlagshipConfig], and
 *  2. pass it as `provider=` (comma-joined), and
 *  3. NOT call `/reels/feed` at all when [enabledIds] is empty — an empty or
 *     missing `provider` parameter means "no restriction" to the Worker, so
 *     passing it would silently re-enable every provider.
 *
 * Persisted like every other admin switch: [FlagshipConfig] fields, written by the
 * admin panel through `ChatViewModel.updateFlagshipFields` to Firestore
 * `app_config/flagship` (mirrored to RTDB `config/flagship`). All default ON: an
 * older config document without these fields reads as enabled.
 */
object ReelsProviders {
    /** Worker provider ids, in the Worker's priority order. */
    val allIds: List<String> = listOf("pexels", "pixabay", "coverr", "archive", "wikimedia")

    fun label(id: String): String = when (id) {
        "pexels" -> "Pexels"
        "pixabay" -> "Pixabay"
        "coverr" -> "Coverr"
        "archive" -> "Internet Archive"
        "wikimedia" -> "Wikimedia Commons"
        else -> id.replaceFirstChar { it.uppercase() }
    }

    /** True when the admin left [id] switched on in [config]. Unknown ids are off. */
    fun isEnabled(config: FlagshipConfig, id: String): Boolean = when (id) {
        "pexels" -> config.reelsPexelsEnabled
        "pixabay" -> config.reelsPixabayEnabled
        "coverr" -> config.reelsCoverrEnabled
        "archive" -> config.reelsArchiveEnabled
        "wikimedia" -> config.reelsWikimediaEnabled
        else -> false
    }

    /**
     * Provider ids the reels feed may use, in Worker priority order. Empty when
     * Reels are off for everyone ([FlagshipConfig.reelsEnabled]) or every provider
     * is switched off — see the class doc for how the feed client must use this.
     */
    fun enabledIds(config: FlagshipConfig): List<String> =
        if (!config.reelsEnabled) emptyList() else allIds.filter { isEnabled(config, it) }
}
