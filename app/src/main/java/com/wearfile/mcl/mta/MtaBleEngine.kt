package com.wearfile.mcl.mta

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.ParcelUuid
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

@SuppressLint("MissingPermission")
class MtaBleEngine(private val context: Context) {

    private val btManager: BluetoothManager? =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val adapter: BluetoothAdapter? get() = btManager?.adapter

    @Volatile private var gattServer: BluetoothGattServer? = null
    @Volatile private var advertiser: BluetoothLeAdvertiser? = null
    @Volatile private var advertiseCallback: AdvertiseCallback? = null
    @Volatile private var cachedAdvSettings: AdvertiseSettings? = null
    @Volatile private var cachedAdvData: AdvertiseData? = null
    @Volatile private var cachedScanResp: AdvertiseData? = null
    @Volatile private var advertisingPaused: Boolean = false
    @Volatile private var scanner: BluetoothLeScanner? = null
    @Volatile private var scanCallback: ScanCallback? = null
    private val scanParser = MtaScanParser()

    fun isBluetoothEnabled(): Boolean = adapter?.isEnabled == true

    fun startReceiving(
        alias: String,
        randomId: ByteArray,
        supports5Ghz: Boolean,
        deviceInfoProvider: () -> MtaDeviceInfo,
        onP2pReceived: (MtaP2pInfo) -> Unit,
        onError: (String) -> Unit
    ): Boolean {
        stopReceiving()
        val mgr = btManager ?: run { onError("Bluetooth unavailable"); return false }
        val adp = adapter ?: run { onError("Bluetooth unavailable"); return false }
        if (!adp.isEnabled) { onError("Bluetooth is off"); return false }

        val preparedBuffers = ConcurrentHashMap<String, Pair<ByteArray, Int>>()

        val gattCallback = object : BluetoothGattServerCallback() {
            override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    preparedBuffers.remove(device.address)
                }
            }

            override fun onCharacteristicReadRequest(
                device: BluetoothDevice,
                requestId: Int,
                offset: Int,
                characteristic: BluetoothGattCharacteristic
            ) {
                val srv = gattServer ?: return
                if (characteristic.uuid == MtaProtocol.CHAR_STATUS_UUID) {
                    val full = deviceInfoProvider().toJson().toString().toByteArray(Charsets.UTF_8)
                    when {
                        offset < 0 || offset > full.size ->
                            srv.sendResponse(device, requestId, BluetoothGatt.GATT_INVALID_OFFSET, offset, null)
                        offset == full.size ->
                            srv.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, ByteArray(0))
                        else ->
                            srv.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, full.copyOfRange(offset, full.size))
                    }
                } else {
                    srv.sendResponse(device, requestId, BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED, 0, null)
                }
            }

            override fun onCharacteristicWriteRequest(
                device: BluetoothDevice,
                requestId: Int,
                characteristic: BluetoothGattCharacteristic,
                preparedWrite: Boolean,
                responseNeeded: Boolean,
                offset: Int,
                value: ByteArray?
            ) {
                val srv = gattServer ?: return
                if (characteristic.uuid != MtaProtocol.CHAR_P2P_UUID) {
                    if (responseNeeded) srv.sendResponse(device, requestId, BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED, 0, null)
                    return
                }
                val chunk = value ?: ByteArray(0)
                if (preparedWrite) {
                    val cur = preparedBuffers.getOrPut(device.address) { ByteArray(2048) to 0 }
                    val dest = cur.first
                    if (offset >= 0 && offset + chunk.size <= dest.size) {
                        System.arraycopy(chunk, 0, dest, offset, chunk.size)
                        preparedBuffers[device.address] = dest to maxOf(cur.second, offset + chunk.size)
                    }
                    if (responseNeeded) srv.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, chunk)
                } else {
                    val existing = preparedBuffers.remove(device.address)
                    val full = if (existing != null && offset > 0) {
                        val dest = existing.first
                        if (offset + chunk.size <= dest.size) {
                            System.arraycopy(chunk, 0, dest, offset, chunk.size)
                            dest.copyOfRange(0, maxOf(existing.second, offset + chunk.size))
                        } else chunk
                    } else chunk
                    if (responseNeeded) srv.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
                    parseAndDispatchP2p(full, onP2pReceived)
                }
            }

            override fun onExecuteWrite(device: BluetoothDevice, requestId: Int, execute: Boolean) {
                val srv = gattServer ?: return
                val entry = preparedBuffers.remove(device.address)
                srv.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
                if (execute && entry != null && entry.second > 0) {
                    parseAndDispatchP2p(entry.first.copyOfRange(0, entry.second), onP2pReceived)
                }
            }
        }

        val server = try {
            mgr.openGattServer(context, gattCallback)
        } catch (e: Exception) {
            onError(e.message ?: "openGattServer failed")
            return false
        } ?: run {
            onError("openGattServer returned null")
            return false
        }

        val service = BluetoothGattService(MtaProtocol.MAIN_SERVICE_UUID, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        val statusChar = BluetoothGattCharacteristic(
            MtaProtocol.CHAR_STATUS_UUID,
            BluetoothGattCharacteristic.PROPERTY_READ,
            BluetoothGattCharacteristic.PERMISSION_READ
        )
        val p2pChar = BluetoothGattCharacteristic(
            MtaProtocol.CHAR_P2P_UUID,
            BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
            BluetoothGattCharacteristic.PERMISSION_WRITE
        )
        service.addCharacteristic(statusChar)
        service.addCharacteristic(p2pChar)
        server.addService(service)
        gattServer = server

        val adv = adp.bluetoothLeAdvertiser
        if (adv == null) {
            stopReceiving()
            onError("BLE advertising unsupported on this device")
            return false
        }

        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
            .setConnectable(true)
            .setTimeout(0)
            .build()

        val capUuid = MtaProtocol.buildCapabilityUuid(supports5Ghz)
        val advData = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .setIncludeTxPowerLevel(false)
            .addServiceUuid(ParcelUuid(MtaProtocol.ADV_SERVICE_UUID))
            .addServiceData(ParcelUuid(capUuid), MtaProtocol.buildIdentityPayload(randomId))
            .build()

        val scanResp = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .addServiceData(ParcelUuid(MtaProtocol.SCAN_RESP_UUID), MtaProtocol.buildNameScanResponse(randomId, alias))
            .build()

        val cb = object : AdvertiseCallback() {
            override fun onStartFailure(errorCode: Int) {
                onError("BLE advertise failed (code $errorCode)")
            }
        }
        advertiser = adv
        advertiseCallback = cb
        cachedAdvSettings = settings
        cachedAdvData = advData
        cachedScanResp = scanResp
        advertisingPaused = false
        return try {
            adv.startAdvertising(settings, advData, scanResp, cb)
            true
        } catch (e: Exception) {
            stopReceiving()
            onError(e.message ?: "startAdvertising failed")
            false
        }
    }

    fun pauseAdvertising() {
        if (advertisingPaused) return
        advertisingPaused = true
        runCatching {
            val cb = advertiseCallback
            if (cb != null) advertiser?.stopAdvertising(cb)
        }
    }

    fun resumeAdvertising() {
        if (!advertisingPaused) return
        advertisingPaused = false
        val adv = advertiser ?: return
        val settings = cachedAdvSettings ?: return
        val advData = cachedAdvData ?: return
        val scanResp = cachedScanResp ?: return
        val cb = advertiseCallback ?: return
        runCatching { adv.startAdvertising(settings, advData, scanResp, cb) }
    }

    fun stopReceiving() {
        advertisingPaused = false
        runCatching {
            val cb = advertiseCallback
            if (cb != null) advertiser?.stopAdvertising(cb)
        }
        advertiseCallback = null
        advertiser = null
        cachedAdvSettings = null
        cachedAdvData = null
        cachedScanResp = null
        runCatching { gattServer?.close() }
        gattServer = null
    }

    private fun parseAndDispatchP2p(raw: ByteArray, onP2pReceived: (MtaP2pInfo) -> Unit) {
        val text = runCatching { String(raw, Charsets.UTF_8).trim() }.getOrNull() ?: return
        val info = MtaP2pInfo.fromJson(text) ?: return
        onP2pReceived(info)
    }

    fun startScanning(
        selfSenderId: String,
        onPeerFound: (MtaPeer) -> Unit,
        onError: (String) -> Unit
    ): Boolean {
        stopScanning()
        scanParser.clear()
        val adp = adapter ?: run { onError("Bluetooth unavailable"); return false }
        if (!adp.isEnabled) { onError("Bluetooth is off"); return false }
        val sc = adp.bluetoothLeScanner ?: run { onError("BLE scanner unavailable"); return false }

        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                parseScanResult(result, selfSenderId)?.let(onPeerFound)
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                results.forEach { r ->
                    parseScanResult(r, selfSenderId)?.let(onPeerFound)
                }
            }

            override fun onScanFailed(errorCode: Int) {
                onError("BLE 扫描启动失败 (code $errorCode)")
            }
        }
        val settingsBuilder = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
        if (Build.VERSION.SDK_INT >= 26) {
            settingsBuilder.setLegacy(false)
            runCatching { settingsBuilder.setPhy(ScanSettings.PHY_LE_ALL_SUPPORTED) }
        }
        val extendedSettings = settingsBuilder.build()
        val legacySettings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        val allianceFilters = listOf(
            ScanFilter.Builder().setServiceUuid(ParcelUuid(MtaProtocol.ADV_SERVICE_UUID)).build(),
            ScanFilter.Builder().setServiceUuid(ParcelUuid(MtaProtocol.SCAN_SERVICE_UUID)).build(),
            ScanFilter.Builder().setServiceData(ParcelUuid(MtaProtocol.SCAN_RESP_UUID), ByteArray(0)).build()
        )
        scanner = sc
        scanCallback = cb

        val attempts: List<() -> Unit> = listOf(
            { sc.startScan(null, extendedSettings, cb) },
            { sc.startScan(allianceFilters, extendedSettings, cb) },
            { sc.startScan(null, legacySettings, cb) }
        )
        var lastErr: Exception? = null
        for (attempt in attempts) {
            try {
                attempt()
                return true
            } catch (e: Exception) {
                lastErr = e
            }
        }
        stopScanning()
        onError(lastErr?.message ?: "startScan failed")
        return false
    }

    fun stopScanning() {
        runCatching {
            val cb = scanCallback
            if (cb != null) scanner?.stopScan(cb)
        }
        scanCallback = null
        scanner = null
        scanParser.clear()
    }

    fun exchangeP2pCredentials(
        bleAddress: String,
        buildP2pPayload: (MtaDeviceInfo) -> MtaP2pInfo
    ): Result<MtaDeviceInfo> {
        val first = exchangeP2pCredentialsOnce(bleAddress, buildP2pPayload)
        if (first.isSuccess) return first
        val err = first.exceptionOrNull()?.message.orEmpty()
        if ("133" in err || "disconnected" in err.lowercase() || "connect error" in err.lowercase()) {
            runCatching { Thread.sleep(350) }
            return exchangeP2pCredentialsOnce(bleAddress, buildP2pPayload)
        }
        return first
    }

    private fun exchangeP2pCredentialsOnce(
        bleAddress: String,
        buildP2pPayload: (MtaDeviceInfo) -> MtaP2pInfo
    ): Result<MtaDeviceInfo> {
        val adp = adapter ?: return Result.failure(IllegalStateException("Bluetooth unavailable"))
        val device = runCatching { adp.getRemoteDevice(bleAddress) }.getOrElse { return Result.failure(it) }

        val latch = CountDownLatch(1)
        val outcome = AtomicReference<Result<MtaDeviceInfo>?>(null)
        val written = AtomicBoolean(false)
        val statusRef = AtomicReference<MtaDeviceInfo?>(null)
        val gattRef = AtomicReference<BluetoothGatt?>(null)

        fun done(res: Result<MtaDeviceInfo>) {
            if (outcome.compareAndSet(null, res)) latch.countDown()
        }

        val discoveryStarted = AtomicBoolean(false)
        val cb = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    done(Result.failure(IllegalStateException("GATT connect error $status")))
                    return
                }
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    if (!gatt.requestMtu(512) && discoveryStarted.compareAndSet(false, true)) {
                        gatt.discoverServices()
                    }
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED && !written.get()) {
                    done(Result.failure(IllegalStateException("GATT disconnected")))
                }
            }

            override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
                if (discoveryStarted.compareAndSet(false, true)) {
                    gatt.discoverServices()
                }
            }

            override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    done(Result.failure(IllegalStateException("Service discovery failed ($status)")))
                    return
                }
                val svc = gatt.getService(MtaProtocol.MAIN_SERVICE_UUID)
                val statusChar = svc?.getCharacteristic(MtaProtocol.CHAR_STATUS_UUID)
                if (statusChar == null) {
                    done(Result.failure(IllegalStateException("Peer missing MTA GATT service")))
                    return
                }
                if (!gatt.readCharacteristic(statusChar)) {
                    done(Result.failure(IllegalStateException("readCharacteristic failed")))
                }
            }

            @Deprecated("Deprecated in API 33")
            override fun onCharacteristicRead(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int
            ) {
                @Suppress("DEPRECATION")
                handleStatusRead(gatt, characteristic.value ?: ByteArray(0), status)
            }

            override fun onCharacteristicRead(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray,
                status: Int
            ) {
                handleStatusRead(gatt, value, status)
            }

            private fun handleStatusRead(gatt: BluetoothGatt, value: ByteArray, status: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    done(Result.failure(IllegalStateException("Read STATUS failed ($status)")))
                    return
                }
                val info = MtaDeviceInfo.fromJson(String(value, Charsets.UTF_8)) ?: MtaDeviceInfo()
                statusRef.set(info)
                val p2pChar = gatt.getService(MtaProtocol.MAIN_SERVICE_UUID)
                    ?.getCharacteristic(MtaProtocol.CHAR_P2P_UUID)
                if (p2pChar == null) {
                    done(Result.failure(IllegalStateException("Peer missing P2P characteristic")))
                    return
                }
                val payload = try {
                    buildP2pPayload(info).toJson().toString().toByteArray(Charsets.UTF_8)
                } catch (e: Exception) {
                    done(Result.failure(e))
                    return
                }
                val ok = writeCharCompat(gatt, p2pChar, payload)
                if (!ok) done(Result.failure(IllegalStateException("Write P2P failed")))
            }

            override fun onCharacteristicWrite(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int
            ) {
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    written.set(true)
                    done(Result.success(statusRef.get() ?: MtaDeviceInfo()))
                } else {
                    done(Result.failure(IllegalStateException("Write P2P status $status")))
                }
            }
        }

        val gatt = if (Build.VERSION.SDK_INT >= 23) {
            device.connectGatt(context, false, cb, BluetoothDevice.TRANSPORT_LE)
        } else {
            @Suppress("DEPRECATION")
            device.connectGatt(context, false, cb)
        } ?: return Result.failure(IllegalStateException("connectGatt returned null"))
        gattRef.set(gatt)

        return try {
            if (!latch.await(20, TimeUnit.SECONDS)) {
                Result.failure(IllegalStateException("BLE GATT timeout"))
            } else {
                outcome.get() ?: Result.failure(IllegalStateException("Unknown GATT error"))
            }
        } finally {
            runCatching { gattRef.get()?.disconnect() }
            runCatching { gattRef.get()?.close() }
        }
    }

    private fun writeCharCompat(
        gatt: BluetoothGatt,
        ch: BluetoothGattCharacteristic,
        payload: ByteArray
    ): Boolean {
        return if (Build.VERSION.SDK_INT >= 33) {
            gatt.writeCharacteristic(ch, payload, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) == 0
        } else {
            @Suppress("DEPRECATION")
            ch.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            @Suppress("DEPRECATION")
            ch.value = payload
            @Suppress("DEPRECATION")
            gatt.writeCharacteristic(ch)
        }
    }

    private fun parseScanResult(result: ScanResult, selfSenderId: String): MtaPeer? {
        val record = result.scanRecord ?: return null
        val serviceUuids = record.serviceUuids.orEmpty().map { it.uuid }
        val serviceData = LinkedHashMap<java.util.UUID, ByteArray>()
        record.serviceData.orEmpty().forEach { (pUuid, bytes) ->
            serviceData[pUuid.uuid] = bytes
        }
        val manufMap = LinkedHashMap<Int, ByteArray>()
        val sparse = record.manufacturerSpecificData
        if (sparse != null) {
            for (i in 0 until sparse.size()) {
                val id = sparse.keyAt(i)
                val bytes = sparse.valueAt(i)
                if (bytes != null) manufMap[id] = bytes
            }
        }
        return scanParser.parse(
            MtaScanParser.RawScanFrame(
                bleAddress = result.device.address,
                rssi = result.rssi,
                recordDeviceName = record.deviceName,
                serviceUuids = serviceUuids,
                serviceData = serviceData,
                manufacturerData = manufMap
            ),
            selfSenderId = selfSenderId
        )
    }
}
