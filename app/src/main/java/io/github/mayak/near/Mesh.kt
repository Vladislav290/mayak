package io.github.mayak.near

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.ParcelUuid
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

/** The name a phone without internet calls itself. It changes every quarter of an hour; only paired phones can tell whose it is. */
internal fun meshName(tag: String) = ParcelUuid(UUID(0x6d6179616b4d8001L, java.lang.Long.parseUnsignedLong(tag, 16)))

/**
 * The own Bluetooth network. A phone that cannot reach any server calls quietly, once a second, done by the radio itself
 * while the rest of the phone sleeps. Other phones of the owner listen only when they are asked to.
 */
class Mesh(private val c: Context) {
    private val adapter get() = c.getSystemService(BluetoothManager::class.java)?.adapter?.takeIf { it.isEnabled }
    private fun has(p: String) = c.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    private var calling: String? = null
    private val call = object : AdvertiseCallback() { override fun onStartFailure(code: Int) { calling = null } }
    val on get() = calling != null

    /** Calls under [tag]; the same one again costs nothing. False when Bluetooth is off or not allowed. */
    @SuppressLint("MissingPermission")
    @Synchronized
    fun call(tag: String): Boolean {
        val ad = adapter?.takeIf { has(Manifest.permission.BLUETOOTH_ADVERTISE) }?.bluetoothLeAdvertiser ?: run { calling = null; return false }
        if (calling == tag) return true
        runCatching { ad.stopAdvertising(call) }
        return runCatching {
            ad.startAdvertising(
                AdvertiseSettings.Builder().setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_POWER).setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH).setConnectable(false).setTimeout(0).build(),
                AdvertiseData.Builder().addServiceUuid(meshName(tag)).build(), call,
            )
        }.isSuccess.also { calling = if (it) tag else null }
    }

    @SuppressLint("MissingPermission")
    @Synchronized
    fun hush() { if (calling == null) return; calling = null; runCatching { adapter?.bluetoothLeAdvertiser?.stopAdvertising(call) } }

    /** Listens for one of [tags]. The strength of the best signal, or null when nothing was heard. */
    @SuppressLint("MissingPermission")
    suspend fun hear(tags: List<String>, ms: Long): Int? {
        val ear = adapter?.takeIf { has(Manifest.permission.BLUETOOTH_SCAN) }?.bluetoothLeScanner ?: return null
        var best: Int? = null; val met = CompletableDeferred<Unit>()
        val hits = object : ScanCallback() { override fun onScanResult(type: Int, r: ScanResult) { best = maxOf(best ?: -127, r.rssi); met.complete(Unit) } }
        return try {
            ear.startScan(tags.map { ScanFilter.Builder().setServiceUuid(meshName(it)).build() }, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).setReportDelay(0).build(), hits)
            // Three more seconds after the first call: the strongest of several says more about the distance
            if (withTimeoutOrNull(ms) { met.await() } != null) kotlinx.coroutines.delay(3000)
            best
        } catch (e: SecurityException) { null } finally { runCatching { ear.stopScan(hits) } }
    }
}
