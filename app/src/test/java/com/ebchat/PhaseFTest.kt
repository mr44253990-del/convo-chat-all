package com.ebchat

import com.ebchat.call.CallHealthLevel
import com.ebchat.call.CallHealthMonitor
import com.ebchat.data.User
import com.ebchat.ui.PremiumGate
import com.ebchat.ui.ScreenshotGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phase F (v7.1) — pure-logic tests for the Premium gate, the ref-counted
 * screenshot guard and group-call health classification (plan §8.4, §9).
 *
 * JVM-only: no Firebase, no emulator, no phone. They run in CI
 * (`:app:testDebugUnitTest`, added to the validate job by this phase).
 */
class PhaseFTest {

    private val now = System.currentTimeMillis()
    private val premiumLifetime = User(isPremium = true, premiumPlan = "lifetime")
    private val premiumMonthly = User(isPremium = true, premiumPlan = "monthly", premiumUntil = now + 86_400_000L)
    private val expiredMonthly = User(isPremium = true, premiumPlan = "monthly", premiumUntil = now - 1_000L)
    private val freeUser = User(isPremium = false)

    // -- Premium gate (§8.4) -------------------------------------------------

    @Test
    fun lifetimePremiumIsActive() {
        assertTrue(PremiumGate.isPremiumActive(premiumLifetime))
    }

    @Test
    fun monthlyPremiumIsActiveUntilExpiry() {
        assertTrue(PremiumGate.isPremiumActive(premiumMonthly))
    }

    @Test
    fun expiredPremiumIsNotActive() {
        assertFalse(PremiumGate.isPremiumActive(expiredMonthly))
    }

    @Test
    fun freeUserIsNotPremium() {
        assertFalse(PremiumGate.isPremiumActive(freeUser))
        assertFalse(PremiumGate.isPremiumActive(null))
    }

    @Test
    fun premiumFeaturesAreLockedForFreeUsers() {
        for (feature in PremiumGate.Feature.entries) {
            assertFalse(feature.name, PremiumGate.canUse(freeUser, feature))
        }
    }

    @Test
    fun premiumFeaturesAreOpenForMembers() {
        for (feature in PremiumGate.Feature.entries) {
            assertTrue(feature.name, PremiumGate.canUse(premiumMonthly, feature))
        }
    }

    // -- Screenshot guard (§9): the flag stays on while any owner holds it ----

    @Test
    fun flagStaysOnUntilLastOwnerReleases() {
        val owners = ScreenshotGuard.OwnerSet()
        assertFalse(owners.needsSecure())
        owners.acquire(ScreenshotGuard.Owner.ROUTE)
        owners.acquire(ScreenshotGuard.Owner.VIEW_ONCE)
        assertTrue(owners.needsSecure())
        owners.release(ScreenshotGuard.Owner.ROUTE)
        assertTrue("view-once still holds the flag", owners.needsSecure())
        owners.release(ScreenshotGuard.Owner.VIEW_ONCE)
        assertFalse(owners.needsSecure())
    }

    @Test
    fun acquiringTwiceDoesNotDoubleCount() {
        val owners = ScreenshotGuard.OwnerSet()
        owners.acquire(ScreenshotGuard.Owner.CALL)
        owners.acquire(ScreenshotGuard.Owner.CALL)
        owners.release(ScreenshotGuard.Owner.CALL)
        assertFalse(owners.needsSecure())
    }

    // -- Group-call health classification (§9, docs/CALLS-V7.md) -------------

    @Test
    fun goodCallHealth() {
        val monitor = CallHealthMonitor()
        assertEquals(CallHealthLevel.GOOD, monitor.classify(rttMs = 100, lossPercent = 1.0))
    }

    @Test
    fun degradedCallHealth() {
        val monitor = CallHealthMonitor()
        assertEquals(CallHealthLevel.DEGRADED, monitor.classify(rttMs = 200, lossPercent = 3.0))
    }

    @Test
    fun poorCallHealthOnHighRtt() {
        val monitor = CallHealthMonitor()
        assertEquals(CallHealthLevel.POOR, monitor.classify(rttMs = 500, lossPercent = null))
    }

    @Test
    fun poorCallHealthOnHighLoss() {
        val monitor = CallHealthMonitor()
        assertEquals(CallHealthLevel.POOR, monitor.classify(rttMs = null, lossPercent = 6.0))
    }

    @Test
    fun noMeasurementKeepsPreviousLevel() {
        val monitor = CallHealthMonitor()
        assertEquals(null, monitor.classify(rttMs = null, lossPercent = null))
    }
}
