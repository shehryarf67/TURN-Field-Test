package com.turn.fieldtest.core

/**
 * A stairs or lift link the estimate is near: [floorId] is the current floor, [targets] the floors its links from
 * here lead to (ordered by level, lowest first), [landing] the link centre on this floor.
 */
data class NearLink(val floorId: String, val kind: ConnectorKind, val landing: MetricPoint, val targets: List<String>)

/** "Did you change floors?" with only the floors the link connects, [targets] in the suggested order. */
data class FloorPrompt(val kind: ConnectorKind, val targets: List<String>, val atNanos: Long,
    /** Show "Up to …" first (true), "Down to …" first (false), or no preference (null: up first). */
    val preferUp: Boolean? = null)

/**
 * Without a working barometer: the "floor-change pending" hold and the "Did you change floors?" prompt.
 *
 * Hold: starts when a stairs/lift cue starts, or a Wi-Fi scan leans to another floor, while the estimate is near a
 * link (see [NearLink]). While held the cloud does not move with steps (steps and time still count), so a walk down
 * the stairs does not drift the dot away along the old floor's corridor. It ends when the floor switches, the user
 * answers the prompt, Wi-Fi returns strongly to the current floor twice with no cue, or the hold times out
 * ([AUTO_HOLD_SECONDS] for automatic holds, [SAFETY_SECONDS] for manual ones)
 * (then the prompt is shown once more).
 *
 * Prompt: immediately for an explicit stairs or lift choice, after [AUTO_PROMPT_SECONDS] for automatic holds,
 * or when the estimate leaves the link area after a cue; at most once per
 * stairs visit, never within [SWITCH_QUIET_SECONDS] of a floor switch, and "Same floor" suppresses it until the user
 * leaves the area and comes back.
 */
class FloorChangeHold {
    var held: Boolean = false; private set
    var link: NearLink? = null; private set
    var heldSinceNanos: Long = Long.MIN_VALUE; private set
    var heldSteps: Int = 0; private set
    var prompt: FloorPrompt? = null; private set

    private var inVisit = false
    private var cueSeen = false
    private var promptedThisVisit = false
    private var suppressed = false
    private var safetyReprompt = false
    private var timedOut = false
    private var preferUp: Boolean? = null
    private var lastSwitchNanos = Long.MIN_VALUE
    private var backToCurrent = 0
    var wifiHintTargets: List<String> = emptyList(); private set

    val automaticallyHeld: Boolean get() = held && preferUp == null

    /** Starts the hold at [near] (no-op while already held or when [near] is null). True when it started. */
    fun start(nowNanos: Long, near: NearLink?, preferUp: Boolean? = null): Boolean {
        if (held || near == null || (preferUp == null && !automaticHoldAllowed(nowNanos))) return false
        val sameVisit = inVisit && near.floorId == link?.floorId
        // "Same floor" or the safety release keep the dot free for the rest of this stairs visit.
        if (sameVisit && (suppressed || timedOut)) return false
        if (!sameVisit) enterVisit(near)
        held = true; link = near; heldSinceNanos = nowNanos; heldSteps = 0; backToCurrent = 0
        wifiHintTargets = near.targets
        this.preferUp = preferUp
        cueSeen = true
        if (preferUp != null && prompt == null) show(nowNanos, near)
        return true
    }

    fun onStep() { if (held) heldSteps++ }

    /** Seconds held so far (0 when not held). */
    fun heldSeconds(nowNanos: Long): Double = if (held) (nowNanos - heldSinceNanos) / 1e9 else 0.0

    /**
     * Housekeeping, also after each step: the prompt after [PROMPT_AFTER_SECONDS] held, the safety release, and
     * (not held) the link-area visit for the leave-the-area trigger. [near] is the link the estimate is near now,
     * [cueActive] whether a stairs/lift cue is active. True when the prompt or hold changed.
     */
    fun onTick(nowNanos: Long, near: NearLink?, cueActive: Boolean): Boolean {
        var changed = false
        if (held) {
            val seconds = heldSeconds(nowNanos)
            val limit = if (automaticallyHeld) AUTO_HOLD_SECONDS else SAFETY_SECONDS
            if (seconds >= limit) {
                val l = link
                releaseHold(); timedOut = true
                if (l != null && !safetyReprompt && quiet(nowNanos)) { safetyReprompt = true; show(nowNanos, l) }
                return true
            }
            if (automaticallyHeld && seconds >= AUTO_PROMPT_SECONDS) link?.let { if (mayPrompt(nowNanos)) { show(nowNanos, it); changed = true } }
            return changed
        }
        if (near != null) {
            if (!inVisit || near.floorId != link?.floorId) enterVisit(near)
            link = near
            if (cueActive) cueSeen = true
        } else if (inVisit) {
            val l = link
            if (cueSeen && l != null && mayPrompt(nowNanos)) { show(nowNanos, l); changed = true }
            inVisit = false; cueSeen = false; suppressed = false; timedOut = false
        }
        return changed
    }

    /**
     * A fresh scan: [currentShare] is its share for the current floor. Two strong ones in a row (≥ [BACK_SHARE]) with no
     * cue active end the hold. True when the hold ended.
     */
    fun onWifi(currentShare: Double?, cueActive: Boolean): Boolean {
        if (wifiHintTargets.isEmpty()) return false
        backToCurrent = if (currentShare != null && currentShare >= BACK_SHARE) backToCurrent + 1 else 0
        if (backToCurrent >= 2 && (!held || !cueActive)) { answerSameFloor(); return true }
        return false
    }

    /** The floor switched (Wi-Fi, prompt or manual): the hold ends and an open prompt goes away. */
    fun onFloorSwitched(nowNanos: Long) {
        lastSwitchNanos = nowNanos
        wifiHintTargets = emptyList()
        releaseHold(); prompt = null
        inVisit = false; cueSeen = false; suppressed = false; promptedThisVisit = false; safetyReprompt = false; timedOut = false
    }

    /** "Same floor": resume, and no prompt again until the user leaves the area and comes back. */
    fun answerSameFloor() {
        wifiHintTargets = emptyList()
        releaseHold(); prompt = null
        suppressed = true; inVisit = true; cueSeen = false
    }

    /** Forgets everything (absolute fix, relocalise). */
    fun reset() {
        wifiHintTargets = emptyList()
        releaseHold(); prompt = null; link = null
        inVisit = false; cueSeen = false; suppressed = false; promptedThisVisit = false; safetyReprompt = false; timedOut = false
    }

    private fun enterVisit(near: NearLink) {
        wifiHintTargets = emptyList()
        inVisit = true; link = near; cueSeen = false; promptedThisVisit = false; suppressed = false; safetyReprompt = false; timedOut = false
    }

    internal fun automaticHoldAllowed(nowNanos: Long) = quiet(nowNanos) && !suppressed && !timedOut

    private fun quiet(nowNanos: Long) = lastSwitchNanos == Long.MIN_VALUE || nowNanos - lastSwitchNanos >= (SWITCH_QUIET_SECONDS * 1e9).toLong()
    private fun mayPrompt(nowNanos: Long) = !promptedThisVisit && !suppressed && prompt == null && quiet(nowNanos)

    private fun show(nowNanos: Long, l: NearLink) {
        promptedThisVisit = true
        prompt = FloorPrompt(l.kind, l.targets, nowNanos, preferUp)
    }

    private fun releaseHold() {
        held = false; heldSinceNanos = Long.MIN_VALUE; heldSteps = 0; backToCurrent = 0
    }

    companion object {
        /** The hold applies within a link's radius plus this many metres. */
        const val HOLD_EXTRA_METRES = 5.0
        const val AUTO_PROMPT_SECONDS = 3.0
        const val AUTO_HOLD_SECONDS = 8.0
        const val SAFETY_SECONDS = 15.0
        const val SWITCH_QUIET_SECONDS = 15.0
        const val BACK_SHARE = 0.8
    }
}
