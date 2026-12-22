package com.turn.fieldtest.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.abs
import kotlin.math.roundToInt

/** Coordinator tunables that [FloorDetectionConfig] does not hold (kept separate so that class stays as it is). */
@Serializable
data class FloorTrackingConfig(
    /** How long "Wi-Fi suggests another floor" keeps the floor UNCERTAIN after repeated vetoes, unless resolved sooner. */
    val wifiUncertainSeconds: Double = 120.0,
    /** How long an applied event's floor counts let the decision switch to a floor no portal joins directly. */
    val lastEventFloorsSeconds: Double = 120.0,
    /** onTick is honoured at most this often. */
    val tickSeconds: Double = 1.0,
) {
    init {
        require(wifiUncertainSeconds > 0.0)
        require(lastEventFloorsSeconds > 0.0)
        require(tickSeconds > 0.0)
    }
}

/** What the coordinator says about a Wi-Fi match that points at another floor. */
enum class CrossFloorWifi { ALLOW, DEFER, VETO }

/** Where an absolute fix came from (each one is allowed to change floor without a link, invariant I2). */
enum class FloorFixSource { MANUAL, QR, WIFI_INIT, USER_RELOCALIZE, WIFI_CROSS_FLOOR }

/** Event types persisted 1:1 in floor_transition_events (schema 7, plan Step 10). */
enum class FloorTrackingEventType {
    CONFIG, VERTICAL_EVENT, DWELL_CUE, APPLIED, REJECTED, PENDING_EXPIRED, CONFIRMED, UNCERTAIN, ABSOLUTE_FIX,
    WIFI_CROSS_FLOOR_RELOCALIZATION, WIFI_CROSS_FLOOR_DEFERRED, WIFI_CROSS_FLOOR_VETOED, BAROMETER_HEALTH,
    /** The building presence check decided you left the building (position paused) or came back. */
    PRESENCE_LOST, PRESENCE_RESTORED,
    /** Navigation reached its destination (ArrivalDetector); detail names the place. */
    ARRIVED_DESTINATION,
}

/** One coordinator event; the fields mirror the floor_transition_events columns (see FloorEventLog). */
data class FloorTrackingEvent(
    val type: FloorTrackingEventType,
    val atNanos: Long,
    val fromFloorId: String? = null,
    val toFloorId: String? = null,
    val movedShare: Double? = null,
    val floorVoteAfter: Double? = null,
    val heightDeltaMetres: Double? = null,
    val pressureHpa: Double? = null,
    val barometerHealth: BarometerHealth,
    val detail: String = "",
)

/**
 * Ties the barometer, the vertical-motion detector, the no-barometer dwell cues and the floor decision to a
 * multi-floor [ParticleFilter] (plan Step 5). Pure core: no clock, no Android. All times are elapsed-realtime nanos,
 * the base sensor timestamps share. The filter is passed into each call because the caller replaces it on
 * relocalisation; a null or lost filter makes evidence calls no-ops (they are logged, never thrown).
 *
 * Only for sessions with a usable topology: build it with [createOrNull], which returns null for
 * [FloorTopology.NONE] so single-floor sessions keep today's code path untouched (invariant I1).
 *
 * - Barometer events go to [ParticleFilter.applyVerticalEvidence]. APPLIED anchors the barometer and marks CHANGING.
 *   REJECTED keeps the unexplained height pending (no anchor, drift compensation held) and marks UNCERTAIN; Wi-Fi that
 *   agrees with that height can then relocalise; if nothing resolves it within the pending window it is anchored away.
 * - Without a healthy barometer, stairs and lift dwell cues seed a share of the hypotheses through captured portals.
 * - Wi-Fi pointing at another floor passes [crossFloorWifi] (ALLOW, DEFER or VETO), see [correctWithWifi].
 * - [decide] runs the hysteresis; the display must follow its floor only (invariant I3).
 */
class FloorTrackingCoordinator(
    val topology: FloorTopology,
    private val config: FloorDetectionConfig = FloorDetectionConfig(),
    barometerPresent: Boolean,
    startFloorId: String,
    private val tracking: FloorTrackingConfig = FloorTrackingConfig(),
    /**
     * Real floor elevations of the session floors. Null (the default) judges vertical events against the nominal
     * storey ([VerticalMotionConfig.floorHeightMetres]) exactly as before; with elevations, the floor count of an event
     * and the pending-height checks use the actual height between the floors involved.
     */
    val elevations: FloorElevations? = null,
    /** User threshold overrides already applied to [config] (Diagnostics); listed in the CONFIG event when present. */
    configOverrides: Map<String, Double> = emptyMap(),
    /** Which floor-detection sources may act (Diagnostics switches); all on is the default. Listed in CONFIG when not. */
    val sources: FloorSources = FloorSources(),
    /** The presence check as the session started ("on, 42 known networks", "off"); listed in CONFIG when given. */
    presence: String? = null,
    /** The app build ("0.1.0 (42) · a1b2c3d · built …"); listed in CONFIG when given. */
    build: String? = null,
) {
    init {
        require(!topology.isEmpty) { "A floor tracking coordinator needs a multi-floor topology (single-floor sessions have none)" }
        require(startFloorId in topology.levels) { "Start floor $startFloorId is not in the session topology" }
        require(elevations == null || topology.levels.keys.all { it in elevations.elevationMetres }) {
            "Floor elevations must cover every session floor"
        }
    }

    private class Pending(val heightMetres: Double, val untilNanos: Long)

    /** Barometer switched off behaves exactly like a phone without one: dwell cues and lift motion take over. */
    private val barometer = BarometerTracker(config.barometer, barometerPresent && sources.barometer)
    private val lift = LiftMotionDetector(config.lift)
    /** The filter of the [onPressure] call in progress: an elevation judge reads its floor votes at settle time. */
    private var judgeFilter: ParticleFilter? = null
    private val detector = VerticalMotionDetector(config.vertical, elevations?.let { e ->
        FloorCountJudge { delta -> e.candidates(judgeFloors(), delta, config.vertical) }
    })
    private val cues = MotionContextTracker(
        config.cues, topology.portals.associate { it.index to CuePortal(it.kind, it.travelTimeSeconds) },
    )
    private val decision = FloorDecision(topology, config.decision, startFloorId)
    private val stepTimes = ArrayDeque<Long>()
    /** Consecutive accepted steps with most of the weight inside a staircase link (no healthy barometer only). */
    private var stairsSteps = 0
    private val events = mutableListOf<FloorTrackingEvent>()

    private var lastNanos = Long.MIN_VALUE
    private var lastTickNanos = Long.MIN_VALUE
    private var lastHealth: BarometerHealth = if (barometerPresent && sources.barometer) BarometerHealth.STALE else BarometerHealth.UNAVAILABLE
    private var hasFix = false
    private var pending: Pending? = null
    private var lastEventFloors: Set<Int>? = null
    private var lastEventFloorsUntil = Long.MIN_VALUE
    private var probationUntil = Long.MIN_VALUE
    private var strongFloor: String? = null
    private var strongCount = 0
    private var vetoFloor: String? = null
    private var vetoCount = 0
    private var lastState: FloorState? = null
    /** Height of the last applied barometric event, for the per-storey measurement on the next CONFIRMED row. */
    private var lastAppliedHeight: Double? = null
    /** What applied the evidence behind the next floor change. */
    private var pendingSource: FloorChangeSource? = null
    /** What caused the last confirmed floor change (for the "detected by" banner), or null before any change. */
    var lastChangeSource: FloorChangeSource? = null
        private set

    init {
        val json = Json.encodeToString(FloorDetectionConfig.serializer(), config)
        // Both suffixes are absent unless used, so a default session's CONFIG row reads exactly as before.
        val elevationText = elevations?.let { "; elevations=${it.describe()}" }.orEmpty()
        val overrideText = if (configOverrides.isEmpty()) "" else "; overrides=${FloorDetectionOverrides.describe(configOverrides)}"
        val sourceText = if (sources == FloorSources.DEFAULT) "" else "; sources=${sources.describe()}"
        val presenceText = presence?.let { "; presence=$it" }.orEmpty()
        val buildText = build?.let { "; build=$it" }.orEmpty()
        emit(FloorTrackingEventType.CONFIG, 0L, detail = "barometerPresent=$barometerPresent; config=$json$elevationText$overrideText$sourceText$presenceText$buildText")
    }

    /** Barometer health at the newest input time. */
    val barometerHealth: BarometerHealth get() = barometer.health(lastNanos.coerceAtLeast(0L))

    /** Newest accepted raw pressure (for PdrEventEntity.pressureHpa in multi-floor sessions). */
    val latestPressureHpa: Double? get() = barometer.latestHpa

    /**
     * Pass to [ParticleFilter.predictStep]: true while a vertical segment is open (moving or settling), whatever its kind.
     * Deviation from the plan, which excluded lifts: a lift event settles about 10 s after the ride, while the user is
     * already walking out of the car, so the damping is what keeps lift particles within portal memory until then.
     */
    val stairsActive: Boolean get() = detector.moving

    /**
     * [stairsActive] for a phone without a healthy barometer, where the detector never opens a vertical segment: stairs
     * also count as active once most of [filter]'s weight has stayed inside a staircase link's radius for
     * [STAIRS_MIN_CONSECUTIVE_STEPS] steps in a row, is still there, and steps continue (at least [STAIRS_MIN_STEPS] in
     * the rate window before [nowNanos]). Short stair strides then keep the cloud near the link until a dwell cue seeds
     * the other floor; walking past a landing never shortens the stride.
     */
    fun stairsActive(filter: ParticleFilter?, nowNanos: Long): Boolean {
        if (detector.moving) return true
        if (filter == null || filter.isLost || barometer.health(nowNanos) == BarometerHealth.OK ||
            !hold.automaticHoldAllowed(nowNanos)) return false
        return stairsSteps >= STAIRS_MIN_CONSECUTIVE_STEPS && stepsInWindow(nowNanos) >= STAIRS_MIN_STEPS &&
            filter.stairsWeight() > STAIRS_WEIGHT
    }

    /** Logs a building-presence change (the floor itself is untouched; a return re-fixes by Wi-Fi or Relocalise). */
    fun onPresence(change: PresenceChange, nowNanos: Long) {
        see(nowNanos)
        if (change.state == PresenceState.CHECKING) return
        emit(if (change.state == PresenceState.OUT_OF_BUILDING) FloorTrackingEventType.PRESENCE_LOST else FloorTrackingEventType.PRESENCE_RESTORED,
            nowNanos, detail = change.reason)
    }

    /** Logs that navigation reached [destination] on [floorId] (the floor itself is untouched). */
    fun onArrival(destination: String, floorId: String?, nowNanos: Long) {
        see(nowNanos)
        emit(FloorTrackingEventType.ARRIVED_DESTINATION, nowNanos, toFloorId = floorId, detail = destination)
    }

    /** The confirmed floor (what the display shows). */
    val confirmedFloorId: String get() = decision.floorId

    /** True while a REJECTED barometric height is still unexplained. */
    val heightPending: Boolean get() = pending != null

    /** One barometer sample. Returns the filter's transition result when a settled vertical event was applied or rejected. */
    fun onPressure(tsNanos: Long, hpa: Double, filter: ParticleFilter?): FloorTransitionResult? {
        see(tsNanos)
        if (!sources.barometer) return null
        val state = barometer.add(tsNanos, hpa) ?: return null
        judgeFilter = filter
        val event = try { detector.onBarometer(state, stepsInWindow(tsNanos)) } finally { judgeFilter = null } ?: return null
        emit(
            FloorTrackingEventType.VERTICAL_EVENT, tsNanos, heightDeltaMetres = event.heightDeltaMetres,
            detail = "${event.direction} ${event.floorCandidates.sorted().joinToString("/")} floor(s) ${event.kind}",
        )
        if (filter == null || filter.isLost) {
            reject(tsNanos, "no particles to move")
            return null
        }
        val t = config.transition
        val result = filter.applyVerticalEvidence(
            VerticalEvidence(event.direction, event.floorCandidates, event.kind, t.barometricShare, t.outOfPortalLikelihood, t.unverifiedFactor),
        )
        if (result.accepted) {
            applied(tsNanos, filter, event.floorCandidates, event.heightDeltaMetres, FloorChangeSource.BAROMETER)
            return result
        }
        // A confident storey change (one floor count) with no particle in a link usually means the lateral position
        // drifted off the stairs or lift: go through the nearest link of the right kind instead of losing the change.
        val near = filter.summary()
        if (event.floorCandidates.size == 1 && near != null) {
            val kind = when (event.kind) {
                VerticalKindHint.ANY -> if (stepsBetween(event.startNanos, event.endNanos -
                        nanos(config.vertical.settleSeconds + config.vertical.rateWindowSeconds)) > config.vertical.liftMaximumSteps)
                    VerticalKindHint.STAIRS else VerticalKindHint.LIFT
                else -> event.kind
            }
            val nearest = filter.moveThroughNearestLink(
                VerticalEvidence(event.direction, event.floorCandidates, kind, t.barometricShare, t.outOfPortalLikelihood, t.unverifiedFactor),
                near.floorId, near.position)
            if (nearest.accepted) {
                applied(tsNanos, filter, event.floorCandidates, event.heightDeltaMetres, FloorChangeSource.BAROMETER_NEAREST_LINK)
                return nearest
            }
        }
        reject(tsNanos, "height changed away from a floor link")
        return result
    }

    /**
     * One accepted step, after [ParticleFilter.predictStep]. Without a healthy barometer a dwell cue may seed floor
     * hypotheses; returns that seeding's result.
     */
    fun onStep(tsNanos: Long, filter: ParticleFilter?): FloorTransitionResult? {
        see(tsNanos)
        stepTimes.addLast(tsNanos)
        pruneSteps(tsNanos)
        lift.onStep(tsNanos)
        stairsSteps = if (filter != null && !filter.isLost && barometer.health(tsNanos) != BarometerHealth.OK &&
            filter.stairsWeight() > STAIRS_WEIGHT) stairsSteps + 1 else 0
        // The cue (not the stride) counts stepping in a wider area: the dot often sits a few metres off the stairs.
        stairsAreaSteps = if (filter != null && !filter.isLost && barometer.health(tsNanos) != BarometerHealth.OK &&
            filter.stairsWeight(STAIRS_CUE_EXTRA_METRES) > STAIRS_WEIGHT) stairsAreaSteps + 1 else 0
        if (filter == null || filter.isLost) return null
        if (barometer.health(tsNanos) == BarometerHealth.OK || !sources.stepCues) {
            cues.reset() // the barometer is authoritative; dwell cues start afresh if it goes away
            hold.reset()
            return null
        }
        hold.onStep()
        val near = nearLink(filter)
        val landing = nearLink(filter, extraMetres = 0.0)?.takeIf { it.floorId == decision.floorId }
        if (stairsAreaCue(tsNanos) && hold.automaticHoldAllowed(tsNanos)) {
            val targets = near?.targets?.toSet().orEmpty()
            if (targets.isNotEmpty() && (nowCueTargets(tsNanos).isEmpty())) noteCue(tsNanos, targets)
            hold.start(tsNanos, landing)
        }
        hold.onTick(tsNanos, near, cueActive(tsNanos))
        if (!hold.automaticHoldAllowed(tsNanos)) return null
        val cue = cues.onStep(tsNanos, filter.portalWeights(STAIRS_CUE_EXTRA_METRES)) ?: return null
        hold.start(tsNanos, landing)
        val share = if (cue.kind == VerticalKindHint.LIFT) config.cues.liftSeedShare else config.cues.stairsSeedShare
        emit(FloorTrackingEventType.DWELL_CUE, tsNanos, detail = "${cue.kind} portals ${cue.portalIndices.sorted()}")
        noteCue(tsNanos, cue.portalIndices.mapNotNull { topology.portals.getOrNull(it)?.toFloorId }.toSet())
        val result = filter.seedFloorHypotheses(cue.kind, cue.portalIndices, share, config.transition.unverifiedFactor)
        if (result.accepted) {
            val floors = cue.portalIndices.mapNotNull { topology.portals.getOrNull(it) }.map { abs(it.levelDelta) }.toSet()
            applied(tsNanos, filter, floors, null, FloorChangeSource.STEP_CUES)
        } else {
            emit(FloorTrackingEventType.REJECTED, tsNanos, detail = "dwell cue found no particle in its links")
        }
        return result
    }

    /**
     * Housekeeping at up to about 1 Hz (extra calls are ignored): barometer health changes, pending-height expiry and
     * lift stillness for the dwell cue. Never moves particles; a lift cue is reported on the next step.
     */
    fun onTick(nowNanos: Long, filter: ParticleFilter?) {
        see(nowNanos)
        if (lastTickNanos != Long.MIN_VALUE && nowNanos - lastTickNanos < nanos(tracking.tickSeconds)) return
        lastTickNanos = nowNanos
        val health = barometer.health(nowNanos)
        if (health != lastHealth) {
            emit(FloorTrackingEventType.BAROMETER_HEALTH, nowNanos, detail = "$lastHealth -> $health")
            lastHealth = health
        }
        pending?.let {
            if (nowNanos >= it.untilNanos) {
                clearPending(nowNanos)
                decision.clearUncertain()
                emit(FloorTrackingEventType.PENDING_EXPIRED, nowNanos, heightDeltaMetres = it.heightMetres,
                    detail = "unexplained height anchored away")
            }
        }
        if (nowNanos >= lastEventFloorsUntil) { lastEventFloors = null; pendingSource = null }
        if (health != BarometerHealth.OK && sources.stepCues && filter != null && !filter.isLost) {
            cues.onTick(nowNanos, filter.portalWeights())
            hold.onTick(nowNanos, nearLink(filter), cueActive(nowNanos))
        } else if (health == BarometerHealth.OK) hold.reset()
    }

    /**
     * One sample of acceleration along gravity (m/s², up positive; gravity and bias are removed by the detector) for the Lift motion source. A detected
     * ride is logged as a DWELL_CUE row. With a healthy barometer it is a check only (the barometer judges the floors);
     * without one it moves a low-confidence share of the particles in lift links, like a lift dwell cue.
     */
    fun onVerticalAcceleration(tsNanos: Long, verticalMps2: Double, filter: ParticleFilter?): FloorTransitionResult? {
        if (!sources.liftMotion) return null
        see(tsNanos)
        val raw = lift.onVerticalAcceleration(tsNanos, verticalMps2) ?: return null
        val ride = lift.floorsFor(raw, elevations?.smallestStoreyMetres ?: config.vertical.floorHeightMetres)
        val text = String.format(java.util.Locale.ROOT, "lift motion %s %.1f s ≈ %d floor(s)", ride.direction, ride.rideSeconds, ride.floorsHint)
        if (barometer.health(tsNanos) == BarometerHealth.OK) {
            emit(FloorTrackingEventType.DWELL_CUE, tsNanos, detail = "$text; barometer judges the floors")
            return null
        }
        emit(FloorTrackingEventType.DWELL_CUE, tsNanos, detail = text)
        val fromLevel = topology.levels[decision.floorId]
        if (fromLevel != null) noteCue(tsNanos, ride.floorCandidates().flatMap { n ->
            val target = fromLevel + if (ride.direction == VerticalDirection.DOWN) -n else n
            topology.levels.filterValues { it == target }.keys }.toSet())
        if (filter == null || filter.isLost) return null
        val result = filter.applyVerticalEvidence(VerticalEvidence(ride.direction, ride.floorCandidates(), VerticalKindHint.LIFT,
            config.cues.liftSeedShare, 1.0, config.transition.unverifiedFactor))
        if (result.accepted) applied(tsNanos, filter, ride.floorCandidates(), null, FloorChangeSource.LIFT_MOTION)
        else emit(FloorTrackingEventType.REJECTED, tsNanos, detail = "lift motion found no particle in a lift link")
        return result
    }

    /**
     * Policy for a Wi-Fi match whose floor differs from the confirmed (displayed) floor. It counts consecutive fresh
     * strong matches on the same other floor; any other result resets the count.
     * - A match on the filter's leading floor ([current], else the confirmed floor), or a stale or floorless match, is
     *   ALLOW: the filter needs no cross-floor permission for it.
     * - A match on the confirmed floor while the filter still leads on another one (a moment around a floor change) is a
     *   quiet DEFER: no veto, no count and no UNCERTAIN, and the filter only reweights towards it.
     * Phase 4 fix: the vetoes compared against the leading floor alone, so Wi-Fi agreeing with the displayed floor right
     * after a change could be vetoed and mark the floor uncertain.
     */
    fun crossFloorWifi(match: WifiMatchResult, current: ParticleSummary?, nowNanos: Long): CrossFloorWifi {
        see(nowNanos)
        val target = match.estimatedFloorId
        val from = decision.floorId
        val leading = current?.floorId ?: from
        if (match.freshness != WifiScanFreshness.FRESH || target == null || target == leading) {
            resetWifiCounts()
            return CrossFloorWifi.ALLOW
        }
        // Wi-Fi floor detection switched off: it never moves you to another floor, and never marks the floor uncertain.
        if (!sources.wifi) {
            resetWifiCounts()
            return CrossFloorWifi.DEFER
        }
        if (target == from) {
            resetWifiCounts()
            return CrossFloorWifi.DEFER
        }
        val w = config.wifi
        val strong = !match.unlikeDatabase && match.confidence >= w.strongConfidence && match.floorAgreement >= w.strongFloorAgreement
        if (!strong) {
            resetWifiCounts()
            return CrossFloorWifi.DEFER
        }
        if (strongFloor == target) strongCount++ else { strongFloor = target; strongCount = 1 }
        val p = pending
        val needed: Int? = when {
            barometer.health(nowNanos) != BarometerHealth.OK -> w.matchesWithoutBarometer
            p != null -> if (heightConsistent(p, from, target)) w.matchesWithConsistentHeight else null
            nowNanos < probationUntil -> w.matchesInProbation
            else -> null
        }
        if (needed == null) {
            if (vetoFloor == target) vetoCount++ else { vetoFloor = target; vetoCount = 1 }
            emit(FloorTrackingEventType.WIFI_CROSS_FLOOR_VETOED, nowNanos, fromFloorId = from, toFloorId = target,
                detail = "strong match $strongCount on $target vetoed (${if (p != null) "pending height disagrees" else "barometer flat"}); veto $vetoCount")
            if (vetoCount >= w.vetoesBeforeUncertain) {
                decision.markUncertain("Wi-Fi suggests another floor", nowNanos + nanos(tracking.wifiUncertainSeconds))
            }
            return CrossFloorWifi.VETO
        }
        vetoFloor = null
        vetoCount = 0
        if (strongCount >= needed) return CrossFloorWifi.ALLOW
        emit(FloorTrackingEventType.WIFI_CROSS_FLOOR_DEFERRED, nowNanos, fromFloorId = from, toFloorId = target,
            detail = "strong match $strongCount of $needed on $target")
        return CrossFloorWifi.DEFER
    }

    /**
     * Whether a Wi-Fi match may (re)initialise the filter, e.g. after FILTER_LOST: before any fix (session start), when
     * the user asked to relocalise, on the confirmed floor, or when [crossFloorWifi] allows it. Otherwise the caller
     * shows "Wi-Fi suggests Floor X · waiting for confirmation".
     */
    fun allowWifiInit(match: WifiMatchResult, nowNanos: Long, userRequested: Boolean): Boolean {
        see(nowNanos)
        if (userRequested || match.estimatedFloorId == decision.floorId) return true
        if (!sources.wifi) return false // only on the current floor, or when you ask to relocalise
        if (!hasFix) return true
        return crossFloorWifi(match, null, nowNanos) == CrossFloorWifi.ALLOW
    }

    /**
     * Applies [match] to [filter] under the cross-floor policy: a lost filter is rebuilt only if [allowWifiInit] allows
     * it (then with crossFloorRelocalizationAllowed = true, as Step 4 requires), otherwise the flag is
     * `crossFloorWifi(...) == ALLOW`. A cross-floor GLOBAL_RELOCALIZATION is recorded as an absolute fix.
     */
    fun correctWithWifi(
        filter: ParticleFilter, match: WifiMatchResult, nowNanos: Long,
        userRequested: Boolean = false, allowGlobalRelocalization: Boolean = true,
    ): WifiCorrectionResult {
        val prior = filter.summary()
        if (!sources.wifi && !userRequested) {
            // Within-floor only: a match on another floor is ignored, and the correction keeps each floor's weight.
            // Only while the filter agrees with the confirmed floor: around a floor change, Wi-Fi waits.
            val floor = decision.floorId
            val sameFloor = match.neighbours.filter { it.floorId == floor }
            val usable = if (match.estimatedFloorId == floor && (prior == null || prior.floorId == floor) && sameFloor.isNotEmpty())
                match.copy(neighbours = sameFloor)
                else WifiMatchResult.noEstimate(match.freshness)
            val result = filter.correctWithWifi(usable, allowGlobalRelocalization, crossFloorRelocalizationAllowed = false, preserveFloorWeights = true)
            onWifiCorrection(prior, result, nowNanos)
            return result
        }
        val verdict = if (filter.isLost) null else crossFloorWifi(match, prior, nowNanos)
        val allowed = if (filter.isLost) allowWifiInit(match, nowNanos, userRequested) else verdict == CrossFloorWifi.ALLOW
        // A vetoed match (the barometer says the floor did not change) must not move belief between floors either:
        // otherwise scans heard through the floor slowly pull the weight back to the floor just left and the display
        // flips back, with a flat barometer that never returns it. It still corrects the position within each floor.
        val result = filter.correctWithWifi(match, allowGlobalRelocalization, crossFloorRelocalizationAllowed = allowed,
            preserveFloorWeights = verdict == CrossFloorWifi.VETO)
        onWifiCorrection(prior, result, nowNanos)
        return result
    }

    /**
     * For callers that run [ParticleFilter.correctWithWifi] themselves: a GLOBAL_RELOCALIZATION onto a floor other than
     * the confirmed one is an absolute fix (anchor, decision reset, WIFI_CROSS_FLOOR_RELOCALIZATION).
     */
    fun onWifiCorrection(prior: ParticleSummary?, result: WifiCorrectionResult, nowNanos: Long) {
        see(nowNanos)
        val floor = result.summary?.floorId ?: return
        if (result.kind != WifiCorrectionKind.GLOBAL_RELOCALIZATION || floor == decision.floorId) return
        val from = decision.floorId
        absoluteFix(floor, nowNanos)
        hold.onFloorSwitched(nowNanos)
        lastChangeSource = FloorChangeSource.WIFI
        emit(FloorTrackingEventType.WIFI_CROSS_FLOOR_RELOCALIZATION, nowNanos, fromFloorId = from, toFloorId = floor,
            detail = "from ${prior?.floorId ?: "no estimate"}")
    }

    /** Manual start, QR, Wi-Fi init (start or user Relocalize): the floor is confirmed at once (invariant I2). */
    fun onAbsoluteFix(floorId: String, source: FloorFixSource, nowNanos: Long, changeSource: FloorChangeSource? = null) {
        require(floorId in topology.levels) { "Floor $floorId is not in the session topology" }
        see(nowNanos)
        val from = decision.floorId
        absoluteFix(floorId, nowNanos)
        if (floorId != from) hold.onFloorSwitched(nowNanos)
        if (floorId != from) lastChangeSource = changeSource ?: when (source) {
            FloorFixSource.WIFI_INIT, FloorFixSource.WIFI_CROSS_FLOOR -> FloorChangeSource.WIFI
            FloorFixSource.MANUAL, FloorFixSource.QR, FloorFixSource.USER_RELOCALIZE -> FloorChangeSource.RELOCALIZE
        }
        probationUntil = when (source) {
            FloorFixSource.WIFI_INIT, FloorFixSource.USER_RELOCALIZE -> nowNanos + nanos(config.wifi.probationSeconds)
            FloorFixSource.MANUAL, FloorFixSource.QR -> Long.MIN_VALUE
            FloorFixSource.WIFI_CROSS_FLOOR -> probationUntil
        }
        emit(FloorTrackingEventType.ABSOLUTE_FIX, nowNanos, fromFloorId = from, toFloorId = floorId, detail = source.name)
    }

    /** Clear Wi-Fi floor votes of the latest fresh scans (null = no clear floor), newest last. */
    private val wifiFloorVotes = ArrayDeque<String?>()
    /** The winning floor's share in each vote above (0 for no clear floor), kept in step with [wifiFloorVotes]. */
    private val wifiVoteShares = ArrayDeque<Double>()
    private fun clearWifiVotes() { wifiFloorVotes.clear(); wifiVoteShares.clear() }
    private fun addWifiVote(floorId: String?, share: Double) {
        wifiFloorVotes.addLast(floorId); wifiVoteShares.addLast(share)
        while (wifiFloorVotes.size > WIFI_SWITCH_SCANS_UNCUED) { wifiFloorVotes.removeFirst(); wifiVoteShares.removeFirst() }
    }

    /** A fresh scan that could not be judged (no usable match or tracking): it breaks any run of agreeing scans. */
    fun onWifiScanSkipped() { if (sources.wifi) addWifiVote(null, 0.0) }

    /** Floors a recent stairs dwell cue or lift ride may have led to, until [cueUntilNanos]. */
    private var cueTargets: Set<String> = emptySet()
    private var cueUntilNanos = Long.MIN_VALUE
    private var lastWifiSwitchNanos = Long.MIN_VALUE
    /** Consecutive steps with most weight within a staircase radius + [STAIRS_CUE_EXTRA_METRES] (no barometer). */
    private var stairsAreaSteps = 0
    /** The latest fresh scan's floor evidence, for the live card's "Wi-Fi floor vote" line. */
    var lastWifiEvidence: WifiFloorEvidence? = null
        private set
    private var lastWifiEvidenceNanos: Long? = null
    /** No barometer: the floor-change hold and the "Did you change floors?" prompt (see [FloorChangeHold]). */
    val hold = FloorChangeHold()

    /** True while the floor-change hold freezes the cloud: skip [ParticleFilter.predictStep] (steps still count). */
    val holding: Boolean get() = hold.held

    /** Recent same-floor evidence lets a verified room end an automatic hold. */
    fun roomArrivalCanEndHold(floorId: String, nowNanos: Long): Boolean {
        val observedAt = lastWifiEvidenceNanos ?: return false
        val evidence = lastWifiEvidence ?: return false
        return hold.automaticallyHeld && lastState == FloorState.CONFIRMED && decision.floorId == floorId &&
            evidence.floorId == floorId && evidence.share >= SAME_FLOOR_ROOM_SHARE &&
            nowNanos - observedAt in 0..nanos(SAME_FLOOR_ROOM_WIFI_SECONDS)
    }

    fun stayOnCurrentFloor() {
        hold.answerSameFloor()
        resetStairCues()
        clearWifiVotes()
    }

    private fun resetStairCues() {
        cueTargets = emptySet()
        stairsSteps = 0
        stairsAreaSteps = 0
        cues.reset()
    }

    private fun noteCue(nowNanos: Long, targets: Set<String>) {
        cueTargets = targets - decision.floorId
        cueUntilNanos = nowNanos + nanos(WIFI_CUE_WINDOW_SECONDS)
    }

    private fun nowCueTargets(nowNanos: Long): Set<String> = if (nowNanos <= cueUntilNanos) cueTargets else emptySet()
    private fun cueActive(nowNanos: Long) = nowCueTargets(nowNanos).isNotEmpty()

    /** The stairs area cue: [STAIRS_MIN_CONSECUTIVE_STEPS] steps in a row in the wide stairs area, steps continuing. */
    private fun stairsAreaCue(nowNanos: Long) =
        stairsAreaSteps >= STAIRS_MIN_CONSECUTIVE_STEPS && stepsInWindow(nowNanos) >= STAIRS_MIN_STEPS

    /** The stairs or lift link nearest the estimate, within its radius + [extraMetres]; null when none is that close. */
    fun nearLink(filter: ParticleFilter?, extraMetres: Double = FloorChangeHold.HOLD_EXTRA_METRES, kind: ConnectorKind? = null): NearLink? {
        val s = filter?.takeUnless { it.isLost }?.summary() ?: return null
        val near = topology.portalsFrom(s.floorId)
            .filter { (kind == null || it.kind == kind) && (it.kind == ConnectorKind.LIFT || it.kind == ConnectorKind.STAIRS) }
            .filter { it.fromCentre.distanceTo(s.position) <= it.radiusMetres + extraMetres }
        val closest = near.minByOrNull { it.fromCentre.distanceTo(s.position) } ?: return null
        val targets = near.filter { it.kind == closest.kind && it.fromCentre.distanceTo(closest.fromCentre) <= closest.radiusMetres + extraMetres }
            .map { it.toFloorId }.distinct().sortedBy { topology.levels[it] ?: 0 }
        return NearLink(s.floorId, closest.kind, closest.fromCentre, targets)
    }

    /** No working barometer (or its source is off): the hold, prompt and Wi-Fi floor switch apply. */
    private fun noBarometer(nowNanos: Long) = barometer.health(nowNanos) != BarometerHealth.OK

    /**
     * A Stairs ↑/↓ or Lift ↑/↓ marker tap starts the hold at the nearest link of that [kind] within
     * [MANUAL_HOLD_METRES], with the prompt ordered [up] first. True when the hold started.
     */
    fun startManualHold(nowNanos: Long, filter: ParticleFilter?, kind: ConnectorKind, up: Boolean): Boolean {
        see(nowNanos)
        if (!noBarometer(nowNanos)) return false
        val near = nearLink(filter, MANUAL_HOLD_METRES, kind) ?: return false
        noteCue(nowNanos, near.targets.toSet())
        return hold.start(nowNanos, near, preferUp = up)
    }

    /** A manual floor switch (prompt answer, "I'm on", tap on another floor): the hold and prompt end. */
    fun onManualFloorSwitch(nowNanos: Long) {
        hold.onFloorSwitched(nowNanos); lastWifiSwitchNanos = nowNanos; clearWifiVotes(); resetStairCues()
    }

    /**
     * Without a healthy barometer, Wi-Fi floor identity ([WifiFloorEvidence], one per fresh scan) is the main floor
     * switch: the cloud goes to another floor through the nearest suitable link (as a confident barometer event would)
     * when the last [WIFI_SWITCH_SCANS] scans all clearly name that floor (never while the confirmed floor won either
     * of them), or when one scan with at least [WIFI_HINT_SHARE] names an adjacent floor that an active stairs/lift
     * cue, the landing hold's retained evidence or the route ([routeTargetFloorId]: the next route step is a link there and the
     * estimate is near it) points to. Never within [WIFI_SWITCH_MIN_SECONDS] of the previous switch, never with the
     * Wi-Fi floor source off. A scan leaning to another floor (≥ [WIFI_LEAN_SHARE]) near a link starts the hold.
     * Null = nothing moved.
     */
    fun onWifiFloorEvidence(
        evidence: WifiFloorEvidence?, filter: ParticleFilter?, nowNanos: Long, routeTargetFloorId: String? = null,
    ): FloorTransitionResult? {
        see(nowNanos)
        lastWifiEvidence = evidence
        lastWifiEvidenceNanos = nowNanos
        if (!sources.wifi || !noBarometer(nowNanos)) return null
        val clearEvidence = evidence?.takeIf { it.clear && it.floorId in topology.levels }
        addWifiVote(clearEvidence?.floorId, clearEvidence?.share ?: 0.0)
        if (filter == null || filter.isLost) return null
        val current = decision.floorId
        val shares = evidence?.shares().orEmpty()
        if (hold.onWifi(shares[current], cueActive(nowNanos))) emit(FloorTrackingEventType.DWELL_CUE, nowNanos, detail = "hold ended: Wi-Fi back on $current")
        val recentHoldTargets = hold.wifiHintTargets
        val lean = shares.filterKeys { it != current && it in topology.levels }.maxByOrNull { it.value }
        if (lean != null && lean.value >= WIFI_LEAN_SHARE && !hold.held && sources.stepCues) {
            nearLink(filter, extraMetres = 0.0)?.takeIf { it.floorId == current }?.let { if (hold.start(nowNanos, it)) emit(FloorTrackingEventType.DWELL_CUE, nowNanos, detail = "hold: Wi-Fi leans to ${lean.key}") }
        }
        if (lastWifiSwitchNanos != Long.MIN_VALUE && nowNanos - lastWifiSwitchNanos < nanos(WIFI_SWITCH_MIN_SECONDS)) return null
        val near = filter.summary() ?: return null
        val fromLevel = topology.levels.getValue(near.floorId)
        val hinted = nowCueTargets(nowNanos) + listOfNotNull(routeTargetFloorId)
        val voted = wifiFloorVotes.lastOrNull()
        val lastVotes = wifiFloorVotes.toList().takeLast(WIFI_SWITCH_SCANS)
        val twoAgree = voted != null && voted != current && lastVotes.size == WIFI_SWITCH_SCANS && lastVotes.all { it == voted }
        val threeAgree = voted != null && voted != current && wifiFloorVotes.size == WIFI_SWITCH_SCANS_UNCUED && wifiFloorVotes.all { it == voted }
        // Two scans switch the floor only with a reason to expect it: a cue or hold names that floor, or the cloud is
        // near a link that leads there. Otherwise a stray pair of scans (a reflection, a stairwell AP) needs a third.
        val corroborated = twoAgree && (
            voted in hinted || voted in recentHoldTargets || near.floorId == voted ||
                topology.portalsFrom(near.floorId).any { it.toFloorId == voted && it.fromCentre.distanceTo(near.position) <= WIFI_SWITCH_LINK_METRES })
        // Two scans that both name the floor with a very high share switch it even with no cue (a clear, repeated answer).
        val strongTwo = twoAgree && wifiVoteShares.toList().takeLast(WIFI_SWITCH_SCANS).all { it >= WIFI_STRONG_SHARE - 1e-9 }
        val agreed = corroborated || threeAgree || strongTwo
        val currentLevel = topology.levels.getValue(current)
        // Use a hold started before this scan, even if PDR has already resumed after its timeout.
        // An intervening clear vote for a different floor still blocks this shortcut.
        val previousVote = wifiFloorVotes.elementAtOrNull(wifiFloorVotes.size - 2)
        val holdTargets = recentHoldTargets.filter { previousVote == null || previousVote == it }.toSet()
        val single = evidence?.floorId?.takeIf { f -> f != current && topology.levels[f]?.let { abs(it - currentLevel) } == 1 &&
            ((f in hinted && (shares[f] ?: 0.0) >= WIFI_HINT_SHARE - 1e-9) || (f in holdTargets && (shares[f] ?: 0.0) >= WIFI_HOLD_SHARE - 1e-9)) }
        val target = (if (agreed) voted else single) ?: return null
        val toLevel = topology.levels.getValue(target)
        val result = if (near.floorId == target) {
            // Field bug: the cloud had already reached the floor (a cue seeded it) but the display waited on the old
            // floor ("Finding your position…"); Wi-Fi now confirms it instead of looking for a link from there.
            FloorTransitionResult(true, 0, near)
        } else {
            val evidenceFor = VerticalEvidence(if (toLevel > fromLevel) VerticalDirection.UP else VerticalDirection.DOWN,
                setOf(abs(toLevel - fromLevel)), VerticalKindHint.ANY, 1.0, 1.0, 1.0)
            filter.moveThroughNearestLink(evidenceFor, near.floorId, near.position)
        }
        if (!result.accepted || result.summary?.floorId != target) {
            emit(FloorTrackingEventType.REJECTED, nowNanos, toFloorId = target, detail = "Wi-Fi floor $target: no link from ${near.floorId} reaches it")
            return result
        }
        lastWifiSwitchNanos = nowNanos
        clearWifiVotes()
        val source = when {
            agreed -> FloorChangeSource.WIFI_NEAREST_LINK
            target in nowCueTargets(nowNanos) -> FloorChangeSource.WIFI_CUE_NEAREST_LINK
            target == routeTargetFloorId -> FloorChangeSource.WIFI_ROUTE_NEAREST_LINK
            target in holdTargets -> FloorChangeSource.WIFI_CUE_NEAREST_LINK
            else -> FloorChangeSource.WIFI_ROUTE_NEAREST_LINK
        }
        resetStairCues()
        hold.onFloorSwitched(nowNanos)
        applied(nowNanos, filter, setOf(abs(toLevel - currentLevel).coerceAtLeast(1)), null, source)
        // This branch has already corroborated the floor and completed its linked transfer.
        decision.reset(target, nowNanos)
        lastChangeSource = source
        lastEventFloors = null
        pendingSource = null
        emit(FloorTrackingEventType.CONFIRMED, nowNanos, fromFloorId = current, toFloorId = target,
            floorVoteAfter = filter.floorVotes()[target], detail = "source=${source.label}")
        return result
    }

    /**
     * "Wi-Fi floor vote: F4 62% · F3 38% (2 of 2 scans)" for the latest fresh scan, plus the hold while it runs;
     * null before the first scan. [name] turns a floor id into its name.
     */
    fun wifiVoteText(name: (String) -> String, nowNanos: Long): String? {
        val e = lastWifiEvidence ?: return null
        val parts = e.shares().entries.sortedByDescending { it.value }.take(3)
            .joinToString(" · ") { "${name(it.key)} ${(it.value * 100).roundToInt()}%" }
        val agreeing = wifiFloorVotes.count { it == e.floorId }
        val holdText = if (hold.held) " · holding at the ${if (hold.link?.kind == ConnectorKind.LIFT) "lift" else "stairs"} " +
            "${hold.heldSeconds(nowNanos).roundToInt()} s" else ""
        return "Wi-Fi floor vote: $parts ($agreeing of ${wifiFloorVotes.size} scans)$holdText"
    }

    /** "stairs cue: up", "stairs cue: up or down", "lift cue: down" or "stairs cue: none". */
    fun cueText(nowNanos: Long): String {
        val targets = nowCueTargets(nowNanos)
        if (targets.isEmpty()) return "stairs cue: none"
        val here = topology.levels[decision.floorId] ?: 0
        val dirs = targets.mapNotNull { topology.levels[it] }.map { if (it > here) "up" else "down" }.distinct().sortedDescending()
        val kind = if (hold.link?.kind == ConnectorKind.LIFT) "lift" else "stairs"
        return "$kind cue: ${dirs.joinToString(" or ")}"
    }

    /** A stairs/lift cue or the hold is active (no barometer): "Climbing stairs… confirming floor by Wi-Fi". */
    fun floorChangePending(nowNanos: Long): Boolean = noBarometer(nowNanos) && (cueActive(nowNanos) || hold.held)

    /** The confirmed floor for display (invariant I3). Call after each update of the filter. */
    fun decide(filter: ParticleFilter?, nowNanos: Long): FloorDecisionResult {
        see(nowNanos)
        val votes = filter?.floorVotes().orEmpty()
        val result = decision.update(votes, nowNanos, lastEventFloors, detector.moving)
        if (result.changedFrom != null) {
            hold.onFloorSwitched(nowNanos)
            resetStairCues()
            lastEventFloors = null
            val source = pendingSource
            lastChangeSource = source
            emit(FloorTrackingEventType.CONFIRMED, nowNanos, fromFloorId = result.changedFrom, toFloorId = result.floorId,
                floorVoteAfter = result.vote,
                detail = listOf(storeyMeasurement(result.changedFrom, result.floorId, lastAppliedHeight),
                    source?.let { "source=${it.label}" }.orEmpty()).filter { it.isNotEmpty() }.joinToString("; "))
            lastAppliedHeight = null
            pendingSource = null
        }
        if (result.state == FloorState.UNCERTAIN && lastState != FloorState.UNCERTAIN) {
            emit(FloorTrackingEventType.UNCERTAIN, nowNanos, toFloorId = result.floorId, floorVoteAfter = result.vote,
                detail = result.uncertainReason.orEmpty())
        }
        lastState = result.state
        return result
    }

    /** Events since the last drain, in order (persisted in phase 4). */
    fun drainEvents(): List<FloorTrackingEvent> = events.toList().also { events.clear() }

    // ----- internals ---------------------------------------------------------------------------------------

    /**
     * Barometer self-calibration data: the measured height per storey of a confirmed barometric floor change, e.g.
     * "measured 7.58 m over 2 storeys = 3.79 m per storey", so replays can refine the storey height and its ±. Empty
     * without a barometric height (dwell cues, Wi-Fi), so those rows read as before.
     */
    private fun storeyMeasurement(from: String, to: String, height: Double?): String {
        val storeys = abs((topology.levels[to] ?: return "") - (topology.levels[from] ?: return ""))
        if (height == null || storeys == 0) return ""
        return String.format(java.util.Locale.ROOT, "measured %.2f m over %d storey%s = %.2f m per storey",
            height, storeys, if (storeys == 1) "" else "s", abs(height) / storeys)
    }

    private fun applied(tsNanos: Long, filter: ParticleFilter, floors: Set<Int>, heightDelta: Double?, source: FloorChangeSource) {
        lastAppliedHeight = heightDelta
        pendingSource = source
        pending = null
        barometer.driftCompensationHeld = false
        if (barometer.latestHpa != null) barometer.anchor(tsNanos.coerceAtLeast(0L))
        decision.markChanging(tsNanos + nanos(config.decision.changingHoldSeconds))
        lastEventFloors = floors
        lastEventFloorsUntil = tsNanos + nanos(tracking.lastEventFloorsSeconds)
        val detail = filter.lastEvent?.detail.orEmpty()
        val moved = Regex("Moved ([0-9.]+)").find(detail)?.groupValues?.get(1)?.toDoubleOrNull()
        emit(FloorTrackingEventType.APPLIED, tsNanos, fromFloorId = decision.floorId, movedShare = moved,
            heightDeltaMetres = heightDelta, detail = detail)
    }

    private fun reject(tsNanos: Long, reason: String) {
        val height = barometer.heightSinceAnchorMetres
        val h = elevations?.smallestStoreyMetres ?: config.vertical.floorHeightMetres
        if (pending != null && abs(height) < config.vertical.minimumFloorFraction * h) {
            // Back at the anchored height (e.g. up and down again away from links): nothing is unexplained any more.
            clearPending(tsNanos)
            decision.clearUncertain()
            emit(FloorTrackingEventType.REJECTED, tsNanos, heightDeltaMetres = height, detail = "$reason; back at the anchored height")
            return
        }
        val until = tsNanos + nanos(config.wifi.pendingWindowSeconds)
        pending = Pending(height, until)
        barometer.driftCompensationHeld = true
        decision.markUncertain(reason, until)
        emit(FloorTrackingEventType.REJECTED, tsNanos, heightDeltaMetres = height, detail = reason)
    }

    private fun absoluteFix(floorId: String, nowNanos: Long) {
        hasFix = true
        if (barometer.latestHpa != null) barometer.anchor(nowNanos.coerceAtLeast(0L))
        clearPending(nowNanos)
        detector.reset()
        cues.reset()
        decision.reset(floorId, nowNanos)
        lastEventFloors = null
        lastAppliedHeight = null
        pendingSource = null
        lift.reset()
        resetWifiCounts()
        clearWifiVotes()
        cueTargets = emptySet()
        stairsSteps = 0
        stairsAreaSteps = 0
        lastWifiEvidenceNanos = null
        hold.reset()
    }

    private fun clearPending(nowNanos: Long) {
        if (pending != null && barometer.latestHpa != null) barometer.anchor(nowNanos.coerceAtLeast(0L))
        pending = null
        barometer.driftCompensationHeld = false
    }

    private fun heightConsistent(p: Pending, from: String, target: String): Boolean {
        val levels = topology.levels
        val fromLevel = levels[from] ?: return false
        val toLevel = levels[target] ?: return false
        val e = elevations
        if (e != null && from in e.elevationMetres && target in e.elevationMetres) {
            return abs(p.heightMetres - e.expectedHeight(from, target)) <= config.wifi.pendingHeightToleranceFloors * e.storeyMetres(from, target)
        }
        val h = config.vertical.floorHeightMetres
        return abs(p.heightMetres - (toLevel - fromLevel) * h) <= config.wifi.pendingHeightToleranceFloors * h
    }

    /**
     * Floors an elevation-judged event may have started on: every floor holding at least [JUDGE_MIN_VOTE] of the
     * filter's weight, plus the confirmed floor.
     */
    private fun judgeFloors(): Set<String> {
        val votes = judgeFilter?.takeUnless { it.isLost }?.floorVotes().orEmpty()
        return votes.filterValues { it >= JUDGE_MIN_VOTE }.keys + decision.floorId
    }

    private fun resetWifiCounts() {
        strongFloor = null
        strongCount = 0
        vetoFloor = null
        vetoCount = 0
    }

    private fun stepsInWindow(tsNanos: Long): Int {
        val from = tsNanos - nanos(config.vertical.rateWindowSeconds)
        return stepTimes.count { it > from && it <= tsNanos }
    }

    /** Accepted steps in (fromNanos, toNanos]: steps during a vertical segment (kept as long as a segment can last). */
    private fun stepsBetween(fromNanos: Long, toNanos: Long): Int = stepTimes.count { it > fromNanos && it <= toNanos }

    private fun pruneSteps(tsNanos: Long) {
        val v = config.vertical
        val keepFrom = tsNanos - nanos(maxOf(v.rateWindowSeconds + 1.0, v.maximumSegmentSeconds + v.rateWindowSeconds + v.settleSeconds))
        while (stepTimes.isNotEmpty() && stepTimes.first() < keepFrom) stepTimes.removeFirst()
    }

    private fun see(nanos: Long) {
        if (nanos > lastNanos) lastNanos = nanos
    }

    private fun emit(
        type: FloorTrackingEventType, atNanos: Long, fromFloorId: String? = null, toFloorId: String? = null,
        movedShare: Double? = null, floorVoteAfter: Double? = null, heightDeltaMetres: Double? = null, detail: String = "",
    ) {
        events += FloorTrackingEvent(
            type, atNanos, fromFloorId, toFloorId, movedShare, floorVoteAfter, heightDeltaMetres, barometer.latestHpa,
            if (lastNanos == Long.MIN_VALUE) lastHealth else barometer.health(lastNanos.coerceAtLeast(0L)), detail,
        )
    }

    private fun nanos(seconds: Double) = (seconds * 1e9).toLong()

    companion object {
        /** A floor with at least this share of the weight may be where an elevation-judged event started. */
        const val JUDGE_MIN_VOTE = 0.1
        /** Without a barometer: steps in the rate window, and staircase weight, that make stairs count as active. */
        const val STAIRS_MIN_STEPS = 2
        const val STAIRS_WEIGHT = 0.5
        /** Consecutive steps in a staircase before stairs count as active, so walking past a landing does not. */
        const val STAIRS_MIN_CONSECUTIVE_STEPS = 4
        /** No barometer: consecutive fresh scans that must clearly name another floor before Wi-Fi switches it. */
        const val WIFI_SWITCH_SCANS = 2
        /** Scans that must agree when no cue, hold or nearby link supports the new floor. */
        const val WIFI_SWITCH_SCANS_UNCUED = 3
        /** Two agreeing scans switch the floor when the cloud is within this distance of a link to it. */
        const val WIFI_SWITCH_LINK_METRES = 15.0
        /** No barometer: at most one Wi-Fi floor switch in this long. */
        const val WIFI_SWITCH_MIN_SECONDS = 15.0
        /** A stairs dwell cue or lift ride lets one agreeing scan switch the floor for this long. */
        const val WIFI_CUE_WINDOW_SECONDS = 60.0
        /** No barometer: the stairs cue counts stepping within a staircase link radius plus this many metres. */
        const val STAIRS_CUE_EXTRA_METRES = 3.0
        /** One fresh scan with at least this share for the cue or route floor switches it (no barometer). */
        const val WIFI_HINT_SHARE = 0.6
        /** Two agreeing scans each with at least this share switch the floor without any cue. */
        const val WIFI_STRONG_SHARE = 0.9
        /** During a floor-change hold, one scan with at least this share for one of the held link's floors confirms it. */
        const val WIFI_HOLD_SHARE = 0.7
        private const val SAME_FLOOR_ROOM_SHARE = 0.75
        private const val SAME_FLOOR_ROOM_WIFI_SECONDS = 15.0
        /** A scan leaning at least this much to another floor near a link starts the floor-change hold. */
        const val WIFI_LEAN_SHARE = 0.5
        /** A Stairs/Lift marker tap holds at the nearest matching link within this distance. */
        const val MANUAL_HOLD_METRES = 15.0

        /** Null for [FloorTopology.NONE]: the session is single-floor and runs today's code (invariant I1). */
        fun createOrNull(
            topology: FloorTopology, config: FloorDetectionConfig, barometerPresent: Boolean, startFloorId: String,
            tracking: FloorTrackingConfig = FloorTrackingConfig(), elevations: FloorElevations? = null,
            configOverrides: Map<String, Double> = emptyMap(), sources: FloorSources = FloorSources(), presence: String? = null, build: String? = null,
        ): FloorTrackingCoordinator? =
            if (topology.isEmpty || startFloorId !in topology.levels) null
            else FloorTrackingCoordinator(topology, config, barometerPresent, startFloorId, tracking,
                elevations?.takeIf { e -> topology.levels.keys.all { it in e.elevationMetres } }, configOverrides, sources, presence, build)
    }
}
