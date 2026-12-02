package com.turn.fieldtest.platform.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** One coarse location fix for the "not in this building" check. Never blocks long: indoors it can be poor or absent. */
object CoarseLocation {
    fun permitted(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** A current fix (fused, then network, then GPS provider), else a recent last-known one, else null. */
    @SuppressLint("MissingPermission")
    suspend fun current(context: Context, timeoutMillis: Long = 8_000L, maxAgeMillis: Long = 10 * 60_000L): Location? {
        if (!permitted(context)) return null
        val manager = context.applicationContext.getSystemService(LocationManager::class.java) ?: return null
        val providers = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(LocationManager.FUSED_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER); add(LocationManager.GPS_PROVIDER)
        }.filter { runCatching { manager.isProviderEnabled(it) }.getOrDefault(false) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            providers.firstOrNull()?.let { provider ->
                withTimeoutOrNull(timeoutMillis) {
                    suspendCancellableCoroutine<Location?> { cont ->
                        val signal = CancellationSignal()
                        cont.invokeOnCancellation { signal.cancel() }
                        runCatching { manager.getCurrentLocation(provider, signal, context.mainExecutor) { cont.resume(it) } }
                            .onFailure { if (cont.isActive) cont.resume(null) }
                    }
                }?.let { return it }
            }
        }
        val now = System.currentTimeMillis()
        return providers.mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }
            .filter { now - it.time <= maxAgeMillis }.maxByOrNull { it.time }
    }
}
