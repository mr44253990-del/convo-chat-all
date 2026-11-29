package com.ebchat.ui

import com.ebchat.data.User

/**
 * Phase F (§8.4) — the single place that decides what Premium unlocks.
 *
 * Every gate here is real: it reads the signed-in user's stored Premium state
 * (`isPremium` + `premiumPlan`/`premiumUntil`, the same fields the server
 * approves after bKash/Nagad manual verification). Nothing is "unlocked" for
 * show — a locked feature shows a lock and opens the Premium page.
 *
 * Features the client cannot enforce are NOT in this gate, and are not sold
 * as Premium benefits: large-file upload priority needs Worker routing
 * (server-side, not done), profile music needs a profile-song field + player
 * (not built), and voice-to-text / AI Studio have no free-tier limit in the
 * app today, so there is nothing to "unlimit". See docs/PHASE-F-v7.1.md.
 */
object PremiumGate {
    /** True only while the stored Premium membership is actually active. */
    fun isPremiumActive(user: User?): Boolean =
        user?.isPremium == true &&
            (user.premiumPlan == "lifetime" || user.premiumUntil > System.currentTimeMillis())

    /** Premium features the client really enforces. */
    enum class Feature {
        /** Premium chat themes + backgrounds (ChatThemeGallery lock). */
        CUSTOM_THEME,
        /** Animated gold ring on the member's avatar in the chat list. */
        ANIMATED_RING,
        /** Story highlights: a story that never expires after 12 hours. */
        STORY_HIGHLIGHT,
        /** Save a reel's video file on-device and watch it offline. */
        OFFLINE_REELS_SAVE
    }

    fun canUse(user: User?, feature: Feature): Boolean = when (feature) {
        Feature.CUSTOM_THEME,
        Feature.ANIMATED_RING,
        Feature.STORY_HIGHLIGHT,
        Feature.OFFLINE_REELS_SAVE -> isPremiumActive(user)
    }
}
