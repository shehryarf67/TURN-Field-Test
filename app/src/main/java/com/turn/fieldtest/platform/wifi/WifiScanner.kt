package com.turn.fieldtest.platform.wifi

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.wifi.ScanResult
import android.net.wifi.WifiManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.turn.fieldtest.platform.PlatformClock
import com.turn.fieldtest.platform.SystemPlatformClock
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.max

enum class WifiFreshness { FRESH, CACHED_OR_STALE }

enum class WifiScanIssue {
    WIFI_DISABLED,
    LOCATION_SERVICES_DISABLED,
    PERMISSION_DENIED,
    SCANNER_NOT_STARTED,
    REQUEST_REJECTED_OR_THROTTLED,
    CLIENT_RATE_LIMITED,
    SECURITY_EXCEPTION,
    HARDWARE_OR_API_FAILURE,
    NO_ACCESS_POINTS,
}

data class WifiAccessPoint(
    val bssid: String,
    val ssid: String?,
    val rssiDbm: Int,
    val frequencyMhz: Int,
    val channel: Int?,
    /** Android scan-result timestamp, microseconds since boot. */
    val scanTimestampMicros: Long,
    val ageMillisAtReceipt: Long,
)

data class WifiScanBatch(
    val receivedAtEpochMillis: Long,
    val receivedAtElapsedMillis: Long,
    val requestAccepted: Boolean?,
    val resultsUpdated: Boolean,
    val freshness: WifiFreshness,
    val accessPoints: List<WifiAccessPoint>,
    val newestResultAgeMillis: Long?,
    val scanThrottlingEnabled: Boolean?,
    val nextPermittedRequestAtEpochMillis: Long? = null,
    val simulated: Boolean = false,
    val issue: WifiScanIssue? = null,
) {
    val isIndependentFreshScan: Boolean
        get() = freshness == WifiFreshness.FRESH && resultsUpdated
}

data class WifiScannerState(
    val monitoring: Boolean = false,
    val requestInFlight: Boolean = false,
    val lastRequestAtEpochMillis: Long? = null,
    val lastRequestAccepted: Boolean? = null,
    val lastBatchAtEpochMillis: Long? = null,
    val lastResultsUpdated: Boolean? = null,
    val lastFreshness: WifiFreshness? = null,
    val lastIssue: WifiScanIssue? = null,
    val scanThrottlingEnabled: Boolean? = null,
    /** Display only (it follows the wall clock); the scan loops wait on [nextPermittedRequestAtElapsedMillis]. */
    val nextPermittedRequestAtEpochMillis: Long? = null,
    /** The same deadline on the monotonic clock (SystemClock.elapsedRealtime), immune to wall-clock changes. */
    val nextPermittedRequestAtElapsedMillis: Long? = null,
    /** Batches overwritten before the collector read them (the buffer holds the newest 8). */
    val droppedBatches: Long = 0,
)

sealed interface WifiScanRequestResult {
    data class Accepted(val requestedAtEpochMillis: Long) : WifiScanRequestResult
    data class Rejected(val issue: WifiScanIssue, val requestedAtEpochMillis: Long) : WifiScanRequestResult
}

interface WifiScanner {
    val batches: SharedFlow<WifiScanBatch>
    val state: StateFlow<WifiScannerState>

    /** Register the foreground receiver. Call from a visible lifecycle owner. */
    fun start()

    /** Unregister immediately when the field-testing screen/activity stops. */
    fun stop()

    /** Wi-Fi survey: use the whole foreground scan budget (a scan every few seconds) instead of even 30 s pacing. */
    fun setFastPacing(enabled: Boolean) {}

    /** Navigation: a floor-change hold, or near a stairs/lift link: the fastest pacing Android allows. */
    fun setUrgentPacing(enabled: Boolean) {}

    /**
     * After a floor change, let the next scan go early (at survey pacing, inside Android's budget). True when the next
     * permitted time moved earlier.
     */
    fun allowBurst(): Boolean = false

    suspend fun requestScan(): WifiScanRequestResult
}

/**
 * Foreground-only WifiManager adapter. A broadcast with EXTRA_RESULTS_UPDATED=false, old scan
 * timestamps, or the same newest scan timestamp as the previous delivery is never labelled fresh.
 */
class AndroidWifiScanner(
    context: Context,
    private val wifiManager: WifiManager = context.applicationContext.getSystemService(WifiManager::class.java),
    private val locationManager: LocationManager = context.applicationContext.getSystemService(LocationManager::class.java),
    private val clock: PlatformClock = SystemPlatformClock,
    private val freshnessWindowMillis: Long = DEFAULT_FRESHNESS_WINDOW_MILLIS,
    private val throttlePolicy: WifiScanThrottlePolicy = WifiScanThrottlePolicy(),
) : WifiScanner {
    private val appContext = context.applicationContext
    private val mutableBatches = MutableSharedFlow<WifiScanBatch>(
        extraBufferCapacity = BATCH_BUFFER, onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST,
    )
    private val mutableState = MutableStateFlow(WifiScannerState())
    private var receiverRegistered = false
    private var lastNewestTimestampMicros: Long? = null
    /** Accepted request times on the monotonic clock (elapsed millis): a wall-clock change must not stretch or skip the throttle. */
    private val acceptedRequests = ArrayDeque<Long>()
    /** The pacing deadline on the same monotonic clock; the state exposes it as epoch time for display and waiting. */
    @Volatile private var nextPermittedElapsed: Long? = null

    private fun elapsedToEpoch(elapsedMillis: Long): Long = clock.epochMillis() + (elapsedMillis - clock.elapsedRealtimeMillis())
    @Volatile private var fastPacing = false

    override fun setFastPacing(enabled: Boolean) { fastPacing = enabled }

    @Volatile private var urgentPacing = false

    override fun setUrgentPacing(enabled: Boolean) {
        if (urgentPacing == enabled) return
        urgentPacing = enabled
        // Becoming urgent may bring the next permitted scan earlier, exactly like a burst after a floor change.
        if (enabled) allowBurst()
    }

    override fun allowBurst(): Boolean {
        val history = synchronized(acceptedRequests) { acceptedRequests.toList() }
        val current = nextPermittedElapsed ?: return true
        val burst = throttlePolicy.burstPermittedEpochMillis(history, readThrottleSetting()) ?: return true
        if (burst >= current) return false
        nextPermittedElapsed = burst
        mutableState.value = mutableState.value.copy(nextPermittedRequestAtEpochMillis = elapsedToEpoch(burst), nextPermittedRequestAtElapsedMillis = burst)
        return true
    }

    private val emittedBatches = java.util.concurrent.atomic.AtomicLong()
    private val deliveredBatches = java.util.concurrent.atomic.AtomicLong()

    /** Counts a drop when the buffer is already full of batches the collector has not read yet. */
    private fun emitBatch(batch: WifiScanBatch) {
        if (mutableBatches.subscriptionCount.value > 0) {
            val unread = emittedBatches.getAndIncrement() - deliveredBatches.get()
            if (unread >= BATCH_BUFFER) mutableState.update { it.copy(droppedBatches = it.droppedBatches + 1) }
        }
        mutableBatches.tryEmit(batch)
    }

    override val batches: SharedFlow<WifiScanBatch> = object : SharedFlow<WifiScanBatch> by mutableBatches {
        override suspend fun collect(collector: kotlinx.coroutines.flow.FlowCollector<WifiScanBatch>): Nothing {
            deliveredBatches.set(emittedBatches.get())
            mutableBatches.collect { batch -> deliveredBatches.incrementAndGet(); collector.emit(batch) }
        }
    }
    override val state: StateFlow<WifiScannerState> = mutableState.asStateFlow()

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != WifiManager.SCAN_RESULTS_AVAILABLE_ACTION) return
            val resultsUpdated = intent.getBooleanExtra(WifiManager.EXTRA_RESULTS_UPDATED, false)
            emitCurrentResults(resultsUpdated)
        }
    }

    override fun start() {
        if (receiverRegistered) return
        val filter = IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            appContext.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            appContext.registerReceiver(receiver, filter)
        }
        receiverRegistered = true
        mutableState.value = mutableState.value.copy(
            monitoring = true,
            scanThrottlingEnabled = readThrottleSetting(),
            lastIssue = null,
        )
    }

    override fun stop() {
        if (!receiverRegistered) return
        runCatching { appContext.unregisterReceiver(receiver) }
        receiverRegistered = false
        mutableState.value = mutableState.value.copy(monitoring = false, requestInFlight = false)
    }

    @SuppressLint("MissingPermission")
    override suspend fun requestScan(): WifiScanRequestResult {
        val now = clock.epochMillis()
        val preflightIssue = preflightIssue()
        if (preflightIssue != null) return reject(preflightIssue, now)
        val nowElapsed = clock.elapsedRealtimeMillis()
        val nextPermitted = nextPermittedElapsed
        if (nextPermitted != null && nowElapsed < nextPermitted) {
            return reject(WifiScanIssue.CLIENT_RATE_LIMITED, now)
        }

        mutableState.value = mutableState.value.copy(
            requestInFlight = true,
            lastRequestAtEpochMillis = now,
            lastIssue = null,
        )
        val accepted = try {
            @Suppress("DEPRECATION")
            wifiManager.startScan()
        } catch (_: SecurityException) {
            return reject(WifiScanIssue.SECURITY_EXCEPTION, now)
        } catch (_: RuntimeException) {
            return reject(WifiScanIssue.HARDWARE_OR_API_FAILURE, now)
        }

        val nextElapsed = throttlePolicy.nextPermittedEpochMillis(nowElapsed,
            synchronized(acceptedRequests) { acceptedRequests.toList() }, readThrottleSetting(), fastPacing, urgentPacing)
        nextPermittedElapsed = nextElapsed
        mutableState.value = mutableState.value.copy(
            requestInFlight = accepted,
            lastRequestAccepted = accepted,
            lastIssue = if (accepted) null else WifiScanIssue.REQUEST_REJECTED_OR_THROTTLED,
            scanThrottlingEnabled = readThrottleSetting(),
            nextPermittedRequestAtEpochMillis = now + (nextElapsed - nowElapsed),
            nextPermittedRequestAtElapsedMillis = nextElapsed,
        )
        if (accepted) synchronized(acceptedRequests) { acceptedRequests.addLast(nowElapsed); while (acceptedRequests.size > 8) acceptedRequests.removeFirst() }
        return if (accepted) {
            WifiScanRequestResult.Accepted(now)
        } else {
            WifiScanRequestResult.Rejected(WifiScanIssue.REQUEST_REJECTED_OR_THROTTLED, now)
        }
    }

    private fun reject(issue: WifiScanIssue, now: Long): WifiScanRequestResult.Rejected {
        mutableState.value = mutableState.value.copy(
            requestInFlight = false,
            lastRequestAtEpochMillis = now,
            lastRequestAccepted = false,
            lastIssue = issue,
            scanThrottlingEnabled = readThrottleSetting(),
        )
        return WifiScanRequestResult.Rejected(issue, now)
    }

    private fun preflightIssue(): WifiScanIssue? {
        if (!receiverRegistered) return WifiScanIssue.SCANNER_NOT_STARTED
        if (!wifiManager.isWifiEnabled) return WifiScanIssue.WIFI_DISABLED
        if (!hasRuntimePermissions()) return WifiScanIssue.PERMISSION_DENIED
        if (!isLocationServiceEnabled()) return WifiScanIssue.LOCATION_SERVICES_DISABLED
        return null
    }

    private fun hasRuntimePermissions(): Boolean {
        val fineLocationGranted = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        val nearbyGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.NEARBY_WIFI_DEVICES,
            ) == PackageManager.PERMISSION_GRANTED

        // TURN derives physical position, so it intentionally requires location permission and does
        // not use the manifest neverForLocation assertion.
        return fineLocationGranted && nearbyGranted
    }

    private fun isLocationServiceEnabled(): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        locationManager.isLocationEnabled
    } else {
        @Suppress("DEPRECATION")
        locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
            locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
    }

    @SuppressLint("MissingPermission")
    private fun emitCurrentResults(resultsUpdated: Boolean) {
        val epochNow = clock.epochMillis()
        val elapsedMicros = clock.elapsedRealtimeNanos() / 1_000L
        val scanResults = try {
            wifiManager.scanResults.orEmpty()
        } catch (_: SecurityException) {
            emitFailureBatch(epochNow, WifiScanIssue.SECURITY_EXCEPTION, resultsUpdated)
            return
        } catch (_: RuntimeException) {
            emitFailureBatch(epochNow, WifiScanIssue.HARDWARE_OR_API_FAILURE, resultsUpdated)
            return
        }

        val points = scanResults
            .asSequence()
            .filter { it.BSSID.isNotBlank() }
            .map { it.toAccessPoint(elapsedMicros) }
            .groupBy { it.bssid.lowercase() }
            .values
            .map { duplicateRows ->
                duplicateRows.maxWith(
                    compareBy<WifiAccessPoint> { it.scanTimestampMicros }
                        .thenBy { it.rssiDbm },
                )
            }
            .sortedByDescending(WifiAccessPoint::rssiDbm)
            .toList()
        val newestTimestamp = points.maxOfOrNull(WifiAccessPoint::scanTimestampMicros)
        val newestAge = points.minOfOrNull(WifiAccessPoint::ageMillisAtReceipt)
        val freshnessDecision = WifiFreshnessEvaluator.evaluate(
            resultsUpdated = resultsUpdated,
            newestTimestampMicros = newestTimestamp,
            newestResultAgeMillis = newestAge,
            previousNewestTimestampMicros = lastNewestTimestampMicros,
            freshnessWindowMillis = freshnessWindowMillis,
        )
        val isFresh = freshnessDecision == WifiFreshness.FRESH
        if (isFresh) lastNewestTimestampMicros = newestTimestamp

        // Empty results with location turned off (or Wi-Fi off) are that problem, not "no access points".
        val issue = if (points.isEmpty()) preflightIssue() ?: WifiScanIssue.NO_ACCESS_POINTS else null
        val batch = WifiScanBatch(
            receivedAtEpochMillis = epochNow,
            receivedAtElapsedMillis = clock.elapsedRealtimeMillis(),
            requestAccepted = mutableState.value.lastRequestAccepted.takeIf { mutableState.value.requestInFlight },
            resultsUpdated = resultsUpdated,
            freshness = if (isFresh) WifiFreshness.FRESH else WifiFreshness.CACHED_OR_STALE,
            accessPoints = points,
            newestResultAgeMillis = newestAge,
            scanThrottlingEnabled = readThrottleSetting(),
            nextPermittedRequestAtEpochMillis = mutableState.value.nextPermittedRequestAtEpochMillis,
            issue = issue,
        )
        emitBatch(batch)
        mutableState.value = mutableState.value.copy(
            requestInFlight = false,
            lastBatchAtEpochMillis = epochNow,
            lastResultsUpdated = resultsUpdated,
            lastFreshness = batch.freshness,
            lastIssue = issue,
            scanThrottlingEnabled = batch.scanThrottlingEnabled,
        )
    }

    private fun emitFailureBatch(now: Long, issue: WifiScanIssue, resultsUpdated: Boolean) {
        emitBatch(
            WifiScanBatch(
                receivedAtEpochMillis = now,
                receivedAtElapsedMillis = clock.elapsedRealtimeMillis(),
                requestAccepted = mutableState.value.lastRequestAccepted,
                resultsUpdated = resultsUpdated,
                freshness = WifiFreshness.CACHED_OR_STALE,
                accessPoints = emptyList(),
                newestResultAgeMillis = null,
                scanThrottlingEnabled = readThrottleSetting(),
                nextPermittedRequestAtEpochMillis = mutableState.value.nextPermittedRequestAtEpochMillis,
                issue = issue,
            ),
        )
        mutableState.value = mutableState.value.copy(
            requestInFlight = false,
            lastBatchAtEpochMillis = now,
            lastResultsUpdated = resultsUpdated,
            lastFreshness = WifiFreshness.CACHED_OR_STALE,
            lastIssue = issue,
        )
    }

    @Suppress("DEPRECATION")
    private fun ScanResult.toAccessPoint(elapsedMicros: Long): WifiAccessPoint {
        val timestamp = timestamp
        return WifiAccessPoint(
            bssid = BSSID,
            ssid = SSID.takeIf(String::isNotBlank),
            rssiDbm = level,
            frequencyMhz = frequency,
            channel = WifiChannels.fromFrequencyMhz(frequency),
            scanTimestampMicros = timestamp,
            ageMillisAtReceipt = max(0L, (elapsedMicros - timestamp) / 1_000L),
        )
    }

    private fun readThrottleSetting(): Boolean? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        runCatching { wifiManager.isScanThrottleEnabled }.getOrNull()
    } else {
        null
    }

    companion object {
        const val BATCH_BUFFER = 8
        const val DEFAULT_FRESHNESS_WINDOW_MILLIS = 15_000L
    }
}

object WifiChannels {
    fun fromFrequencyMhz(frequencyMhz: Int): Int? = when {
        frequencyMhz == 2_484 -> 14
        frequencyMhz in 2_412..2_472 && (frequencyMhz - 2_407) % 5 == 0 ->
            (frequencyMhz - 2_407) / 5
        frequencyMhz in 5_000..5_895 && (frequencyMhz - 5_000) % 5 == 0 ->
            (frequencyMhz - 5_000) / 5
        frequencyMhz == 5_935 -> 2
        frequencyMhz in 5_955..7_115 && (frequencyMhz - 5_950) % 5 == 0 ->
            (frequencyMhz - 5_950) / 5
        else -> null
    }
}

data class WifiScanThrottlePolicy(
    /** Conservative foreground pacing aligned with Android's documented 4 requests / 2 minutes. */
    val minimumIntervalMillis: Long = 30_000L,
    /** Android's foreground budget: [budgetRequests] scans per [budgetWindowMillis] while scan throttling is on. */
    val budgetRequests: Int = 4,
    val budgetWindowMillis: Long = 120_000L,
    /** Fast (survey) pacing: the gap between scans while budget remains, so the radio can finish and the user can turn. */
    val burstIntervalMillis: Long = 6_500L,
    /** Gap between survey scans when Developer options turned scan throttling off. */
    val unthrottledIntervalMillis: Long = 5_000L,
    /**
     * Minimum gap between navigation scans when Developer options turned scan throttling off: the live loop requests
     * the next scan as soon as results arrive, so scans run back to back (a scan takes about 2–4 s).
     */
    val navigationUnthrottledIntervalMillis: Long = 3_500L,
    /** Slack after the window frees up, so Android's own clock never sees a fifth scan inside two minutes. */
    val windowMarginMillis: Long = 1_000L,
) {
    init {
        require(minimumIntervalMillis >= 0L)
        require(budgetRequests > 0 && budgetWindowMillis > 0L && burstIntervalMillis >= 0L && unthrottledIntervalMillis >= 0L)
    }

    /** Today's even pacing: one scan every [minimumIntervalMillis]. */
    fun nextPermittedEpochMillis(requestedAtEpochMillis: Long): Long =
        requestedAtEpochMillis + minimumIntervalMillis

    /**
     * When the next scan may be requested after one at [requestedAtEpochMillis], given the earlier accepted requests
     * ([history], any order). [fast] (Wi-Fi survey) uses the whole budget: a scan every [burstIntervalMillis] until
     * [budgetRequests] fall inside the window, then waits until the oldest leaves it; with throttling off ([throttlingEnabled]
     * false) every [unthrottledIntervalMillis]. Navigation (not [fast]) scans every [minimumIntervalMillis], never past
     * the budget (a burst may have used some of it), or every [navigationUnthrottledIntervalMillis] with throttling off.
     * [urgent] navigation (a floor-change hold, or near a stairs/lift link) uses the fastest pacing: survey pacing
     * inside the budget with throttling on, back to back without.
     */
    fun nextPermittedEpochMillis(requestedAtEpochMillis: Long, history: List<Long>, throttlingEnabled: Boolean?, fast: Boolean,
                                 urgent: Boolean = false): Long {
        if (!fast) {
            if (throttlingEnabled == false) return requestedAtEpochMillis + navigationUnthrottledIntervalMillis
            if (urgent) return maxOf(requestedAtEpochMillis + burstIntervalMillis, budgetFreeAt(requestedAtEpochMillis, history) ?: Long.MIN_VALUE)
            return maxOf(nextPermittedEpochMillis(requestedAtEpochMillis), budgetFreeAt(requestedAtEpochMillis, history) ?: Long.MIN_VALUE)
        }
        if (throttlingEnabled == false) return requestedAtEpochMillis + unthrottledIntervalMillis
        return maxOf(requestedAtEpochMillis + burstIntervalMillis, budgetFreeAt(requestedAtEpochMillis, history) ?: Long.MIN_VALUE)
    }

    /** When the budget allows another scan after one at [requestedAt] (the oldest of the last few leaves the window); null while it is not used up. */
    private fun budgetFreeAt(requestedAt: Long, history: List<Long>): Long? {
        val recent = (history + requestedAt).filter { it > requestedAt - budgetWindowMillis }.sorted()
        if (recent.size < budgetRequests) return null
        return recent[recent.size - budgetRequests] + budgetWindowMillis + windowMarginMillis
    }

    /**
     * After a floor change: the earliest the next navigation scan may go, at survey pacing and inside the budget, given
     * the accepted requests so far ([history]). Null with no scan yet (any time).
     */
    fun burstPermittedEpochMillis(history: List<Long>, throttlingEnabled: Boolean?): Long? {
        val last = history.maxOrNull() ?: return null
        return nextPermittedEpochMillis(last, history - last, throttlingEnabled, fast = true)
    }
}

object WifiFreshnessEvaluator {
    fun evaluate(
        resultsUpdated: Boolean,
        newestTimestampMicros: Long?,
        newestResultAgeMillis: Long?,
        previousNewestTimestampMicros: Long?,
        freshnessWindowMillis: Long = AndroidWifiScanner.DEFAULT_FRESHNESS_WINDOW_MILLIS,
    ): WifiFreshness {
        if (!resultsUpdated || newestTimestampMicros == null || newestResultAgeMillis == null) {
            return WifiFreshness.CACHED_OR_STALE
        }
        if (newestResultAgeMillis !in 0L..freshnessWindowMillis) {
            return WifiFreshness.CACHED_OR_STALE
        }
        if (previousNewestTimestampMicros != null && newestTimestampMicros <= previousNewestTimestampMicros) {
            return WifiFreshness.CACHED_OR_STALE
        }
        return WifiFreshness.FRESH
    }
}

/** Deterministic scanner used only when the application explicitly selects DEMO mode. */
class ReplayWifiScanner(
    private val scope: CoroutineScope,
    trace: List<WifiScanBatch>,
    private val clock: PlatformClock = SystemPlatformClock,
) : WifiScanner {
    private val replay = trace.toList()
    private var index = 0
    private val mutableBatches = MutableSharedFlow<WifiScanBatch>(extraBufferCapacity = 8)
    private val mutableState = MutableStateFlow(WifiScannerState())

    override val batches: SharedFlow<WifiScanBatch> = mutableBatches.asSharedFlow()
    override val state: StateFlow<WifiScannerState> = mutableState.asStateFlow()

    override fun start() {
        mutableState.value = mutableState.value.copy(monitoring = true, lastIssue = null)
    }

    override fun stop() {
        mutableState.value = mutableState.value.copy(monitoring = false, requestInFlight = false)
    }

    override suspend fun requestScan(): WifiScanRequestResult {
        val now = clock.epochMillis()
        if (!mutableState.value.monitoring) {
            val issue = WifiScanIssue.SCANNER_NOT_STARTED
            mutableState.value = mutableState.value.copy(lastIssue = issue, lastRequestAtEpochMillis = now)
            return WifiScanRequestResult.Rejected(issue, now)
        }
        if (replay.isEmpty()) {
            val issue = WifiScanIssue.NO_ACCESS_POINTS
            mutableState.value = mutableState.value.copy(lastIssue = issue, lastRequestAtEpochMillis = now)
            return WifiScanRequestResult.Rejected(issue, now)
        }
        val batch = replay[index % replay.size].copy(
            receivedAtEpochMillis = now,
            receivedAtElapsedMillis = clock.elapsedRealtimeMillis(),
            requestAccepted = true,
            simulated = true,
        )
        index++
        mutableState.value = mutableState.value.copy(
            requestInFlight = true,
            lastRequestAtEpochMillis = now,
            lastRequestAccepted = true,
            lastIssue = null,
        )
        scope.launch {
            mutableBatches.emit(batch)
            mutableState.value = mutableState.value.copy(
                requestInFlight = false,
                lastBatchAtEpochMillis = now,
                lastResultsUpdated = batch.resultsUpdated,
                lastFreshness = batch.freshness,
                lastIssue = batch.issue,
            )
        }
        return WifiScanRequestResult.Accepted(now)
    }
}
