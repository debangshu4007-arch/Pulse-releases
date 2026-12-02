package com.deb.pulse.ble

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class HrmStatus { UNSUPPORTED, BT_OFF, NO_PERMISSION, IDLE, SCANNING, CONNECTING, CONNECTED, RECONNECTING }

data class FoundStrap(val address: String, val name: String, val rssi: Int)

data class HrmState(
    val status: HrmStatus = HrmStatus.IDLE,
    val saved: SavedStrap? = null,
    val found: List<FoundStrap> = emptyList(),
    val bpm: Int? = null,
    val contact: Boolean? = null,
    /** Live RMSSD over the last minute of RR intervals (ms), when the strap sends RR. */
    val rmssd: Double? = null,
    val rrSupported: Boolean = false,
    val lastAt: Long? = null,
    val message: String? = null,
) {
    val connected: Boolean get() = status == HrmStatus.CONNECTED
    /** A fresh reading (under 5 s old) to show on live screens. */
    fun liveBpm(now: Long = System.currentTimeMillis()): Int? = bpm?.takeIf { connected && lastAt != null && now - lastAt < 5_000 && contact != false }
}

data class SavedStrap(val address: String, val name: String)

/**
 * v1.1 direct Bluetooth LE chest strap (Heart Rate Profile 0x180D / 0x2A37). Process-wide: one strap at a time.
 * Scan is filtered on the HR service UUID; connect enables notifications; an unexpected drop reconnects (autoConnect)
 * until the user disconnects or forgets the strap. Every reading goes to [HrmRecorder] (session samples + Health Connect).
 * Bluetooth off, no permission and no BLE hardware are states, never crashes.
 */
@SuppressLint("MissingPermission") // every entry point checks [hasPermissions] first
object HrmManager {
    private const val TAG = "PulseHrm"
    private const val PREFS = "pulse_hrm"
    private const val SCAN_MS = 15_000L

    private val _state = MutableStateFlow(HrmState())
    val state: StateFlow<HrmState> = _state.asStateFlow()
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var app: Context? = null
    private var gatt: BluetoothGatt? = null
    private var userDisconnect = false
    private val rr = RrWindow()
    private var scanCb: ScanCallback? = null

    fun init(ctx: Context): HrmManager {
        if (app == null) {
            app = ctx.applicationContext
            val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val a = p.getString("address", null)
            _state.value = _state.value.copy(saved = a?.let { SavedStrap(it, p.getString("name", null) ?: "Chest strap") })
            if (a != null) HrmRecorder.init(ctx.applicationContext) // follows workouts only once a strap is paired
        }
        refreshAvailability()
        return this
    }

    /** Runtime permissions for scan + connect (Android 12+: BLUETOOTH_SCAN/CONNECT; 9–11: fine location for scans). */
    fun permissions(): Array<String> = if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

    fun hasPermissions(ctx: Context): Boolean = permissions().all { ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    private fun adapter(ctx: Context): BluetoothAdapter? = runCatching { ctx.getSystemService(BluetoothManager::class.java)?.adapter }.getOrNull()

    fun supported(ctx: Context): Boolean = ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE) && adapter(ctx) != null

    /** Re-derives UNSUPPORTED / NO_PERMISSION / BT_OFF / IDLE when not connected (call on screen resume). */
    fun refreshAvailability() {
        val ctx = app ?: return
        val s = _state.value
        if (s.status in setOf(HrmStatus.CONNECTED, HrmStatus.CONNECTING, HrmStatus.SCANNING, HrmStatus.RECONNECTING)) {
            if (adapter(ctx)?.isEnabled != true) onBtOff()
            return
        }
        _state.value = s.copy(status = when {
            !supported(ctx) -> HrmStatus.UNSUPPORTED
            !hasPermissions(ctx) -> HrmStatus.NO_PERMISSION
            adapter(ctx)?.isEnabled != true -> HrmStatus.BT_OFF
            else -> HrmStatus.IDLE
        })
    }

    private fun onBtOff() {
        stopScan()
        runCatching { gatt?.close() }; gatt = null
        HrmRecorder.flush()
        _state.value = _state.value.copy(status = HrmStatus.BT_OFF, bpm = null, message = "Bluetooth is off")
    }

    fun scan(ctx: Context) {
        init(ctx)
        if (!hasPermissions(ctx)) { refreshAvailability(); return }
        val ad = adapter(ctx)
        if (ad?.isEnabled != true) { refreshAvailability(); return }
        val scanner = ad.bluetoothLeScanner ?: run { refreshAvailability(); return }
        stopScan()
        val found = linkedMapOf<String, FoundStrap>()
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val d = result.device
                val name = runCatching { result.scanRecord?.deviceName ?: d.name }.getOrNull() ?: "Heart-rate strap"
                found[d.address] = FoundStrap(d.address, name, result.rssi)
                _state.value = _state.value.copy(found = found.values.sortedByDescending { it.rssi })
            }
            override fun onScanFailed(errorCode: Int) {
                _state.value = _state.value.copy(status = HrmStatus.IDLE, message = "Scan failed (code $errorCode)")
            }
        }
        scanCb = cb
        _state.value = _state.value.copy(status = HrmStatus.SCANNING, found = emptyList(), message = null)
        runCatching {
            scanner.startScan(listOf(ScanFilter.Builder().setServiceUuid(ParcelUuid(HrmProtocol.HR_SERVICE)).build()),
                ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb)
        }.onFailure { _state.value = _state.value.copy(status = HrmStatus.IDLE, message = "Couldn't scan: ${it.message}") }
        main.postDelayed({ if (scanCb === cb) { stopScan(); if (_state.value.status == HrmStatus.SCANNING) _state.value = _state.value.copy(status = HrmStatus.IDLE) } }, SCAN_MS)
    }

    fun stopScan() {
        val ctx = app ?: return
        val cb = scanCb ?: return
        scanCb = null
        runCatching { if (hasPermissions(ctx)) adapter(ctx)?.bluetoothLeScanner?.stopScan(cb) }
        if (_state.value.status == HrmStatus.SCANNING) _state.value = _state.value.copy(status = HrmStatus.IDLE)
    }

    /** Pairs (remembers) and connects [strap]. */
    fun pair(ctx: Context, strap: FoundStrap) {
        init(ctx)
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("address", strap.address).putString("name", strap.name).apply()
        _state.value = _state.value.copy(saved = SavedStrap(strap.address, strap.name))
        HrmRecorder.init(ctx.applicationContext)
        connect(ctx)
    }

    /** Connects the saved strap (no-op when already connected / connecting). */
    fun connect(ctx: Context, auto: Boolean = false) {
        init(ctx)
        val saved = _state.value.saved ?: return
        if (_state.value.status in setOf(HrmStatus.CONNECTED, HrmStatus.CONNECTING)) return
        if (!hasPermissions(ctx)) { refreshAvailability(); return }
        val ad = adapter(ctx)
        if (ad?.isEnabled != true) { refreshAvailability(); return }
        stopScan()
        userDisconnect = false
        val dev: BluetoothDevice = runCatching { ad.getRemoteDevice(saved.address) }.getOrNull() ?: run {
            _state.value = _state.value.copy(message = "That strap's address isn't valid. Forget it and scan again."); return
        }
        runCatching { gatt?.close() }
        _state.value = _state.value.copy(status = if (auto) HrmStatus.RECONNECTING else HrmStatus.CONNECTING, message = null)
        gatt = runCatching {
            if (Build.VERSION.SDK_INT >= 26) dev.connectGatt(ctx.applicationContext, auto, callback, BluetoothDevice.TRANSPORT_LE)
            else dev.connectGatt(ctx.applicationContext, auto, callback)
        }.getOrElse { _state.value = _state.value.copy(status = HrmStatus.IDLE, message = "Couldn't connect: ${it.message}"); null }
    }

    fun disconnect() {
        userDisconnect = true
        runCatching { gatt?.disconnect(); gatt?.close() }
        gatt = null
        HrmRecorder.flush()
        rr.clear()
        _state.value = _state.value.copy(status = HrmStatus.IDLE, bpm = null, rmssd = null, contact = null)
        refreshAvailability()
    }

    fun forget(ctx: Context) {
        disconnect()
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
        _state.value = _state.value.copy(saved = null)
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                main.post { runCatching { g.discoverServices() } }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                HrmRecorder.flush()
                rr.clear()
                val ctx = app
                if (!userDisconnect && ctx != null && adapter(ctx)?.isEnabled == true) {
                    _state.value = _state.value.copy(status = HrmStatus.RECONNECTING, bpm = null, message = "Signal lost, reconnecting…")
                    runCatching { g.close() }
                    gatt = null
                    main.postDelayed({ if (!userDisconnect && _state.value.status == HrmStatus.RECONNECTING) connect(ctx, auto = true) }, 2_000)
                } else {
                    runCatching { g.close() }
                    if (gatt === g) gatt = null
                    _state.value = _state.value.copy(status = HrmStatus.IDLE, bpm = null)
                    refreshAvailability()
                }
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            val ch = g.getService(HrmProtocol.HR_SERVICE)?.getCharacteristic(HrmProtocol.HR_MEASUREMENT)
            if (ch == null) {
                _state.value = _state.value.copy(status = HrmStatus.IDLE, message = "This device has no heart-rate service")
                runCatching { g.disconnect() }
                return
            }
            g.setCharacteristicNotification(ch, true)
            val d = ch.getDescriptor(HrmProtocol.CCCD)
            if (d != null) {
                if (Build.VERSION.SDK_INT >= 33) g.writeDescriptor(d, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                else @Suppress("DEPRECATION") run { d.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE; g.writeDescriptor(d) }
            }
            _state.value = _state.value.copy(status = HrmStatus.CONNECTED, message = null)
        }

        // Android 13+
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) = onValue(c, value)

        @Deprecated("API < 33")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < 33) onValue(c, c.value)
        }
    }

    private fun onValue(c: BluetoothGattCharacteristic, v: ByteArray?) {
        if (c.uuid != HrmProtocol.HR_MEASUREMENT) return
        val r = HrmProtocol.parse(v) ?: return
        val now = System.currentTimeMillis()
        if (r.rrMs.isNotEmpty()) rr.add(now, r.rrMs)
        val s = _state.value
        _state.value = s.copy(status = HrmStatus.CONNECTED, bpm = r.bpm, contact = r.contact, lastAt = now,
            rrSupported = s.rrSupported || r.rrMs.isNotEmpty(), rmssd = rr.rmssd() ?: s.rmssd.takeIf { r.rrMs.isNotEmpty() })
        if (r.contact != false && r.bpm in 25..250) scope.launch { HrmRecorder.add(now, r.bpm, r.rrMs) }
        Log.v(TAG, "hr ${r.bpm} rr=${r.rrMs.size}")
    }
}
