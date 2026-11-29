package com.ebchat.call

import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.webrtc.PeerConnection
import org.webrtc.RTCStatsCollectorCallback

/** Call-quality level shown as the health dot on the call screen. */
enum class CallHealthLevel {
    GOOD,
    DEGRADED,
    POOR
}

/**
 * One snapshot of call health. [rttMs], [jitterMs] and [lossPercent] are null until the
 * first WebRTC stats sample arrives — the UI should show a neutral dot until then rather
 * than treating "no data yet" as good or bad.
 */
data class CallHealth(
    val level: CallHealthLevel = CallHealthLevel.GOOD,
    val rttMs: Int? = null,
    val jitterMs: Int? = null,
    val lossPercent: Double? = null,
    val updatedAt: Long = 0L
)

/**
 * Why a call ended without being answered. Every reason carries a user-readable
 * Bengali label first and an English label second, so the missed-call UI can show
 * either (or both) without inventing text at the call site.
 */
enum class MissedCallReason(val labelEn: String, val labelBn: String) {
    TIMEOUT_30S(
        "No answer in 30 seconds",
        "৩০ সেকেন্ডে উত্তর পাওয়া যায়নি"
    ),
    DOZE_OR_BACKGROUND_RESTRICTED(
        "The other phone may be asleep or restricting background calls",
        "অন্য ফোনটি ঘুমন্ত অবস্থায় থাকতে পারে বা ব্যাকগ্রাউন্ড কল বন্ধ থাকতে পারে"
    ),
    NETWORK(
        "Network problem — check the connection and try again",
        "নেটওয়ার্ক সমস্যা — সংযোগ যাচাই করে আবার চেষ্টা করুন"
    ),
    DECLINED(
        "Call declined",
        "কলটি প্রত্যাখ্যান করা হয়েছে"
    ),
    BUSY(
        "The other person is busy",
        "অন্য ব্যক্তি ব্যস্ত আছেন"
    ),
    UNKNOWN(
        "Call could not connect",
        "কলটি সংযোগ করা যায়নি"
    );

    /** Bengali first, English in parentheses — the form the missed-call UI shows. */
    fun displayText(): String = "$labelBn ($labelEn)"

    companion object {
        /** Parses a reason stored in RTDB (the enum name); anything unknown maps to UNKNOWN. */
        fun fromName(name: String?): MissedCallReason =
            runCatching { valueOf(name.orEmpty()) }.getOrDefault(UNKNOWN)
    }
}

/**
 * Tracks 1:1 call health from live [PeerConnection] stats (WebRTC 125.6422.06.1).
 *
 * Reads the same stats CallEngine.sampleQuality() already reads — the nominated
 * candidate-pair's `currentRoundTripTime` and the inbound-rtp `packetsLost` /
 * `packetsReceived` / `jitter` members via [PeerConnection.getStats] — and classifies
 * them into GOOD / DEGRADED / POOR every [SAMPLE_INTERVAL_MS].
 *
 * Thresholds (see docs/CALLS-V7.md):
 * - GOOD: RTT < 150 ms and loss < 2%
 * - DEGRADED: RTT < 400 ms and loss < 5%
 * - POOR: anything worse (RTT >= 400 ms or loss >= 5%)
 *
 * Unknown values never downgrade the level on their own: a sample that measures
 * only one of RTT/loss is classified on what it measured, and a sample measuring
 * neither leaves the previous level untouched.
 */
class CallHealthMonitor {

    companion object {
        const val SAMPLE_INTERVAL_MS = 2_000L
        const val GOOD_RTT_MS = 150
        const val GOOD_LOSS_PERCENT = 2.0
        const val DEGRADED_RTT_MS = 400
        const val DEGRADED_LOSS_PERCENT = 5.0
    }

    private val _health = MutableStateFlow(CallHealth())
    /** Latest health snapshot; [CallHealth.rttMs] is null until the first sample. */
    val health: StateFlow<CallHealth> = _health.asStateFlow()

    // Lazily created: constructing a monitor must not need the main looper, so
    // plain-JVM unit tests can exercise classify() without Robolectric (and a
    // monitor that never starts never touches the looper at all). start() is
    // the only path that needs the handler.
    private var mainHandler: Handler? = null
    private fun mainHandler(): Handler =
        mainHandler ?: Handler(Looper.getMainLooper()).also { mainHandler = it }
    private var peerProvider: (() -> PeerConnection?)? = null
    private var sampling = false
    private var lastPacketsLost = 0L
    private var lastPacketsReceived = 0L

    private val sampler = object : Runnable {
        override fun run() {
            if (!sampling) return
            sampleNow()
            mainHandler().postDelayed(this, SAMPLE_INTERVAL_MS)
        }
    }

    /**
     * Starts periodic sampling. [peerProvider] is read on every sample so the
     * monitor follows peer re-creation; calling start() twice is a no-op.
     */
    @Synchronized
    fun start(peerProvider: () -> PeerConnection?) {
        if (sampling) return
        this.peerProvider = peerProvider
        sampling = true
        lastPacketsLost = 0L
        lastPacketsReceived = 0L
        mainHandler().post(sampler)
    }

    /** Stops sampling. Safe to call when not sampling. */
    @Synchronized
    fun stop() {
        sampling = false
        peerProvider = null
        mainHandler?.removeCallbacks(sampler)
    }

    /** Takes one stats sample right now (also used by the periodic sampler). */
    fun sampleNow() {
        val pc = peerProvider?.invoke() ?: return
        runCatching {
            pc.getStats(RTCStatsCollectorCallback { report ->
                var rttSeconds: Double? = null
                var jitterSeconds: Double? = null
                var lost = 0L
                var received = 0L
                report.statsMap.values.forEach { stat ->
                    val members = stat.members
                    when (stat.type) {
                        "candidate-pair" -> if (members["state"] == "succeeded" && members["nominated"] != false) {
                            (members["currentRoundTripTime"] as? Number)?.toDouble()?.let { rttSeconds = it }
                        }
                        "inbound-rtp" -> {
                            (members["packetsLost"] as? Number)?.toLong()?.let { lost += it }
                            (members["packetsReceived"] as? Number)?.toLong()?.let { received += it }
                            (members["jitter"] as? Number)?.toDouble()?.let { jitterSeconds = it }
                        }
                    }
                }
                val deltaLost = (lost - lastPacketsLost).coerceAtLeast(0L)
                val deltaReceived = (received - lastPacketsReceived).coerceAtLeast(0L)
                lastPacketsLost = lost
                lastPacketsReceived = received
                val loss = if (deltaLost + deltaReceived > 0L) {
                    deltaLost * 100.0 / (deltaLost + deltaReceived)
                } else {
                    null
                }
                update(
                    rttMs = rttSeconds?.let { (it * 1000).toInt() },
                    jitterMs = jitterSeconds?.let { (it * 1000).toInt() },
                    lossPercent = loss
                )
            })
        }.onFailure { Log.w("CALL_HEALTH", "Stats sample failed", it) }
    }

    /**
     * Feeds one measurement into the monitor (used by [sampleNow] and by tests or
     * other engines that already collect RTT/jitter/loss themselves).
     */
    fun update(rttMs: Int?, jitterMs: Int? = null, lossPercent: Double? = null) {
        val previous = _health.value
        val level = classify(rttMs, lossPercent) ?: previous.level
        _health.value = CallHealth(
            level = level,
            rttMs = rttMs ?: previous.rttMs,
            jitterMs = jitterMs ?: previous.jitterMs,
            lossPercent = lossPercent ?: previous.lossPercent,
            updatedAt = System.currentTimeMillis()
        )
    }

    /**
     * Classifies one measurement. Returns null when neither RTT nor loss was
     * measured, so the caller keeps the previous level.
     */
    fun classify(rttMs: Int?, lossPercent: Double?): CallHealthLevel? {
        if (rttMs == null && lossPercent == null) return null
        val rttBad = rttMs != null && rttMs >= DEGRADED_RTT_MS
        val rttGood = rttMs == null || rttMs < GOOD_RTT_MS
        val lossBad = lossPercent != null && lossPercent >= DEGRADED_LOSS_PERCENT
        val lossGood = lossPercent == null || lossPercent < GOOD_LOSS_PERCENT
        return when {
            rttBad || lossBad -> CallHealthLevel.POOR
            rttGood && lossGood -> CallHealthLevel.GOOD
            else -> CallHealthLevel.DEGRADED
        }
    }
}
