package com.ivangl.c6tracker

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ivangl.c6tracker.ui.theme.C6TrackerTheme
import com.mapbox.mapboxsdk.Mapbox
import com.mapbox.mapboxsdk.annotations.MarkerOptions
import com.mapbox.mapboxsdk.annotations.PolylineOptions
import com.mapbox.mapboxsdk.camera.CameraPosition
import com.mapbox.mapboxsdk.geometry.LatLng
import com.mapbox.mapboxsdk.maps.MapView
import com.mapbox.mapboxsdk.maps.Style
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.util.UUID

class MainActivity : ComponentActivity() {
    private lateinit var trackerClient: TrackerBleClient
    private var uiState by mutableStateOf(TrackerUiState())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Mapbox.getInstance(this)
        trackerClient = TrackerBleClient(this) { uiState = it }

        setContent {
            C6TrackerTheme {
                TrackerApp(
                    state = uiState,
                    permissionsGranted = hasBlePermissions(),
                    requiredPermissions = requiredBlePermissions(),
                    onConnect = trackerClient::startScan,
                    onDisconnect = trackerClient::disconnect,
                    onRequestTracks = trackerClient::requestTracks,
                    onLoadTrack = trackerClient::loadTrack,
                )
            }
        }
    }

    override fun onDestroy() {
        trackerClient.disconnect()
        super.onDestroy()
    }

    private fun hasBlePermissions(): Boolean {
        return requiredBlePermissions().all { permission ->
            ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun requiredBlePermissions(): Array<String> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
    }
}

@Composable
private fun TrackerApp(
    state: TrackerUiState,
    permissionsGranted: Boolean,
    requiredPermissions: Array<String>,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onRequestTracks: () -> Unit,
    onLoadTrack: (Int) -> Unit,
) {
    var hasPermissions by remember { mutableStateOf(permissionsGranted) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        hasPermissions = result.values.all { it }
    }

    LaunchedEffect(Unit) {
        if (!hasPermissions) permissionLauncher.launch(requiredPermissions)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        HeaderCard(
            state = state,
            hasPermissions = hasPermissions,
            onRequestPermissions = { permissionLauncher.launch(requiredPermissions) },
            onConnect = onConnect,
            onDisconnect = onDisconnect,
        )

        TelemetryCard(state)
        TrackerMap(
            points = state.trackPoints,
            marks = state.userMarks,
            navigation = state.navigation,
            modifier = Modifier
                .fillMaxWidth()
                .height(360.dp)
        )
        TrackListCard(
            state = state,
            onRequestTracks = onRequestTracks,
            onLoadTrack = onLoadTrack,
        )
        Text(
            text = state.message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun HeaderCard(
    state: TrackerUiState,
    hasPermissions: Boolean,
    onRequestPermissions: () -> Unit,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("C6 Tracker", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(state.connectionText, style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!hasPermissions) {
                    Button(onClick = onRequestPermissions) {
                        Text("Разрешить BLE")
                    }
                } else if (state.connected) {
                    OutlinedButton(onClick = onDisconnect) {
                        Text("Отключить")
                    }
                } else {
                    Button(onClick = onConnect, enabled = !state.scanning) {
                        Text(if (state.scanning) "Поиск..." else "Найти трекер")
                    }
                }
            }
        }
    }
}

@Composable
private fun TelemetryCard(state: TrackerUiState) {
    val telemetry = state.telemetry
    val navigation = state.navigation
    val cycle = state.cycle

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Телеметрия", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Metric("GPS", if (telemetry.gpsFix) "fix" else "нет")
                Metric("REC", if (telemetry.recording) "пишет" else "стоп")
                Metric("SD", if (telemetry.sdOk) "ok" else "нет")
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Metric("Дистанция", "%.2f км".format(telemetry.distanceKm))
                Metric("Батарея", "${telemetry.batteryPercent}%")
                Metric("Скорость", "%.1f км/ч".format(telemetry.speedKmh))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Metric("Высота", if (telemetry.altitudeValid) "${telemetry.altitudeM} м" else "---")
                Metric("Спутники", "${telemetry.satellites}")
                Metric("HDOP", if (telemetry.hdop > 0.0) "%.2f".format(telemetry.hdop) else "--")
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Metric("Трек", "%03d".format(telemetry.route))
                Metric("Точки", telemetry.pointCount.toString())
                Metric("Время", formatDuration(navigation.recordingSeconds))
            }
            Text(
                text = "Цикл: ${cycle.stateText}; GPS ${cycle.gpsWaitSec}/${cycle.gpsTimeoutSec} c; сон ${cycle.sleepSec} c",
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                text = "Координаты: ${if (navigation.hasCoordinates) "%.6f, %.6f".format(navigation.latitude, navigation.longitude) else "нет"}",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun Metric(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun TrackListCard(
    state: TrackerUiState,
    onRequestTracks: () -> Unit,
    onLoadTrack: (Int) -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Треки на SD", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                Button(onClick = onRequestTracks, enabled = state.connected && !state.loadingTrack) {
                    Text("Обновить")
                }
            }
            if (state.tracks.isEmpty()) {
                Text("Список пока не загружен", style = MaterialTheme.typography.bodySmall)
            } else {
                state.tracks.sortedByDescending { it.route }.forEach { track ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "${track.displayName} ${if (track.current) "(текущий)" else ""}",
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "${track.points} точек, ${track.marks} меток, ${track.sizeBytes / 1024} КБ",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        OutlinedButton(
                            onClick = { onLoadTrack(track.route) },
                            enabled = state.connected && !state.loadingTrack,
                        ) {
                            Text("Карта")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TrackerMap(
    points: List<TrackPoint>,
    marks: List<TrackPoint>,
    navigation: TrackerNavigation,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val mapView = remember {
        MapView(context).apply {
            onCreate(null)
            getMapAsync { map ->
                map.setStyle(Style.Builder().fromUri("https://basemaps.cartocdn.com/gl/positron-gl-style/style.json"))
                map.cameraPosition = CameraPosition.Builder()
                    .target(LatLng(55.7558, 37.6173))
                    .zoom(8.0)
                    .build()
            }
        }
    }

    DisposableEffect(lifecycleOwner, mapView) {
        var destroyed = false
        fun destroy() {
            if (!destroyed) {
                mapView.onDestroy()
                destroyed = true
            }
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                Lifecycle.Event.ON_DESTROY -> destroy()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            destroy()
        }
    }

    Box(modifier) {
        AndroidView(
            factory = { mapView },
            update = { view ->
                view.getMapAsync { map ->
                    map.clear()
                    val line = points.map { LatLng(it.latitude, it.longitude) }
                    if (line.size >= 2) {
                        map.addPolyline(
                            PolylineOptions()
                                .addAll(line)
                                .color(0xFFE53935.toInt())
                                .width(4f)
                        )
                    }
                    marks.forEachIndexed { index, mark ->
                        map.addMarker(
                            MarkerOptions()
                                .position(LatLng(mark.latitude, mark.longitude))
                                .title(mark.name.ifBlank { "Метка ${index + 1}" })
                                .snippet(mark.comment)
                        )
                    }
                    val target = line.lastOrNull()
                        ?: if (navigation.hasCoordinates) LatLng(navigation.latitude, navigation.longitude) else null
                    if (target != null) {
                        map.cameraPosition = CameraPosition.Builder()
                            .target(target)
                            .zoom(if (line.size >= 2) 13.0 else 15.0)
                            .build()
                    }
                }
            },
            modifier = Modifier.fillMaxSize()
        )
        Text(
            text = if (points.isEmpty() && marks.isEmpty()) "Загрузите трек с SD" else "${points.size} точек, ${marks.size} меток",
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(10.dp),
            color = MaterialTheme.colorScheme.onPrimary,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

private class TrackerBleClient(
    private val context: Context,
    private val onState: (TrackerUiState) -> Unit,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val bluetoothManager = context.getSystemService(BluetoothManager::class.java)
    private val adapter: BluetoothAdapter? = bluetoothManager?.adapter
    private val descriptorQueue = ArrayDeque<BluetoothGattDescriptor>()
    private val tracks = mutableListOf<TrackSummary>()
    private val points = mutableListOf<TrackPoint>()
    private val marks = mutableListOf<TrackPoint>()
    private var state = TrackerUiState()
    private var gatt: BluetoothGatt? = null
    private var commandCharacteristic: BluetoothGattCharacteristic? = null
    private var scanning = false
    private var loadedRoute = 0
    private var lastPointEmitCount = 0
    private var notificationsReady = false

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val name = result.device.name.orEmpty()
            if (name == TrackerBleProtocol.DEVICE_NAME || result.scanRecord?.serviceUuids?.contains(ParcelUuid(TrackerBleProtocol.SERVICE_UUID)) == true) {
                stopScan()
                connect(result.device)
            }
        }

        override fun onScanFailed(errorCode: Int) {
            scanning = false
            update { it.copy(scanning = false, connectionText = "Ошибка BLE-сканирования: $errorCode") }
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                update { it.copy(connected = true, connectionText = "Подключено, поиск сервиса...") }
                safeGattCall { gatt.discoverServices() }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                commandCharacteristic = null
                descriptorQueue.clear()
                update { it.copy(connected = false, loadingTrack = false, connectionText = "Отключено") }
                safeGattCall { gatt.close() }
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            val service = gatt.getService(TrackerBleProtocol.SERVICE_UUID)
            if (status != BluetoothGatt.GATT_SUCCESS || service == null) {
                update { it.copy(connectionText = "Сервис C6 Tracker не найден") }
                disconnect()
                return
            }
            commandCharacteristic = service.getCharacteristic(TrackerBleProtocol.COMMAND_UUID)
            notificationsReady = false
            enableNotifications(service)
            update { it.copy(connectionText = "Подключено к C6 Tracker") }
        }

        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            if (status == BluetoothGatt.GATT_SUCCESS) handleCharacteristic(characteristic.uuid, characteristic.value)
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
        ) {
            handleCharacteristic(characteristic.uuid, characteristic.value)
        }

        override fun onDescriptorWrite(
            gatt: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int,
        ) {
            writeNextDescriptor()
        }
    }

    @SuppressLint("MissingPermission")
    fun startScan() {
        if (!hasBlePermissions()) {
            update { it.copy(connectionText = "Нет разрешений Bluetooth") }
            return
        }
        val scanner = adapter?.bluetoothLeScanner
        if (adapter?.isEnabled != true || scanner == null) {
            update { it.copy(connectionText = "Bluetooth выключен") }
            return
        }
        if (scanning) return
        scanning = true
        update { it.copy(scanning = true, connectionText = "Поиск C6 Tracker...") }
        val filters = listOf(
            ScanFilter.Builder()
                .setServiceUuid(ParcelUuid(TrackerBleProtocol.SERVICE_UUID))
                .build()
        )
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        scanner.startScan(filters, settings, scanCallback)
        mainHandler.postDelayed({
            if (scanning) {
                stopScan()
                update { it.copy(scanning = false, connectionText = "Трекер не найден") }
            }
        }, 12_000)
    }

    @SuppressLint("MissingPermission")
    fun disconnect() {
        stopScan()
        safeGattCall {
            gatt?.disconnect()
            gatt?.close()
        }
        gatt = null
        commandCharacteristic = null
        descriptorQueue.clear()
        update { it.copy(connected = false, scanning = false, loadingTrack = false, connectionText = "Отключено") }
    }

    fun requestTracks() {
        tracks.clear()
        update { it.copy(tracks = emptyList(), message = "Запрос списка треков...") }
        writeCommand("tracks")
    }

    fun loadTrack(route: Int) {
        loadedRoute = route
        points.clear()
        marks.clear()
        lastPointEmitCount = 0
        update {
            it.copy(
                selectedRoute = route,
                loadingTrack = true,
                trackPoints = emptyList(),
                userMarks = emptyList(),
                message = "Загрузка track_%03d.geojsonl...".format(route),
            )
        }
        writeCommand("load=$route")
    }

    @SuppressLint("MissingPermission")
    private fun connect(device: BluetoothDevice) {
        update { it.copy(scanning = false, connectionText = "Подключение к ${device.name ?: device.address}...") }
        gatt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
        } else {
            device.connectGatt(context, false, gattCallback)
        }
    }

    @SuppressLint("MissingPermission")
    private fun stopScan() {
        if (!scanning) return
        adapter?.bluetoothLeScanner?.stopScan(scanCallback)
        scanning = false
        update { it.copy(scanning = false) }
    }

    @SuppressLint("MissingPermission")
    private fun enableNotifications(service: BluetoothGattService) {
        val currentGatt = gatt ?: return
        descriptorQueue.clear()
        listOf(
            TrackerBleProtocol.TELEMETRY_UUID,
            TrackerBleProtocol.NAV_UUID,
            TrackerBleProtocol.RESPONSE_UUID,
            TrackerBleProtocol.TRACK_TRANSFER_UUID,
            TrackerBleProtocol.CYCLE_STATUS_UUID,
        ).forEach { uuid ->
            service.getCharacteristic(uuid)?.let { characteristic ->
                currentGatt.setCharacteristicNotification(characteristic, true)
                characteristic.getDescriptor(TrackerBleProtocol.CLIENT_CONFIG_UUID)?.let { descriptor ->
                    descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    descriptorQueue.add(descriptor)
                }
            }
        }
        writeNextDescriptor()
    }

    @SuppressLint("MissingPermission")
    private fun writeNextDescriptor() {
        val descriptor = descriptorQueue.removeFirstOrNull()
        if (descriptor == null) {
            if (!notificationsReady) {
                notificationsReady = true
                update { it.copy(message = "BLE notifications включены") }
                requestTracks()
            }
            return
        }
        if (gatt?.writeDescriptor(descriptor) != true) {
            writeNextDescriptor()
        }
    }

    @SuppressLint("MissingPermission")
    private fun writeCommand(command: String) {
        val characteristic = commandCharacteristic
        val currentGatt = gatt
        if (characteristic == null || currentGatt == null) {
            update { it.copy(message = "Команда не отправлена: нет подключения") }
            return
        }
        characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        characteristic.value = command.toByteArray(StandardCharsets.UTF_8)
        if (!currentGatt.writeCharacteristic(characteristic)) {
            update { it.copy(message = "Не удалось отправить команду: $command") }
        }
    }

    private fun handleCharacteristic(uuid: UUID, value: ByteArray?) {
        if (value == null) return
        when (uuid) {
            TrackerBleProtocol.TELEMETRY_UUID -> decodeTelemetry(value)
            TrackerBleProtocol.NAV_UUID -> decodeNavigation(value)
            TrackerBleProtocol.CYCLE_STATUS_UUID -> decodeCycleStatus(value)
            TrackerBleProtocol.TRACK_TRANSFER_UUID -> decodeTrackTransfer(value)
            TrackerBleProtocol.RESPONSE_UUID -> update { it.copy(message = value.toString(StandardCharsets.UTF_8)) }
        }
    }

    private fun decodeTelemetry(bytes: ByteArray) {
        if (bytes.size < 20 || bytes[0].toInt() != 1) return
        val buffer = bytes.leBuffer()
        val flags = bytes[1].toInt()
        val telemetry = TrackerTelemetry(
            gpsFix = flags and 0x01 != 0,
            recording = flags and 0x02 != 0,
            sdOk = flags and 0x04 != 0,
            altitudeValid = flags and 0x08 != 0,
            sdWriteError = flags and 0x10 != 0,
            sdLowSpace = flags and 0x20 != 0,
            sdTailRepaired = flags and 0x40 != 0,
            usbConnected = flags and 0x80 != 0,
            distanceKm = buffer.u32(2) / 1000.0,
            altitudeM = buffer.getShort(6).toInt(),
            batteryMv = buffer.u16(8),
            batteryPercent = bytes[10].u8(),
            satellites = bytes[11].u8(),
            speedKmh = buffer.u16(12) / 10.0,
            hdop = buffer.u16(14) / 100.0,
            route = buffer.u16(16),
            pointCount = buffer.u16(18),
        )
        update { it.copy(telemetry = telemetry) }
    }

    private fun decodeNavigation(bytes: ByteArray) {
        if (bytes.size < 20) return
        val buffer = bytes.leBuffer()
        val latitude = buffer.getInt(0) / 10_000_000.0
        val longitude = buffer.getInt(4) / 10_000_000.0
        val nav = TrackerNavigation(
            latitude = latitude,
            longitude = longitude,
            hasCoordinates = latitude != 0.0 || longitude != 0.0,
            deltaAltitudeM = buffer.getShort(8).toInt(),
            courseDeg = buffer.u16(10) / 10.0,
            recordingSeconds = buffer.u32(12),
            uptimeSeconds = buffer.u32(16),
        )
        update { it.copy(navigation = nav) }
    }

    private fun decodeCycleStatus(bytes: ByteArray) {
        if (bytes.size < 16 || bytes[0].toInt() != 1) return
        val buffer = bytes.leBuffer()
        val stateCode = bytes[1].u8()
        val wakeCode = bytes[2].u8()
        val flags = bytes[3].toInt()
        val cycle = TrackerCycleStatus(
            stateCode = stateCode,
            stateText = when (stateCode) {
                1 -> "Ожидание GPS"
                2 -> "Передача трека"
                3 -> "Телефон подключен"
                4 -> "Окно BLE"
                5 -> "Подготовка ко сну"
                6 -> "Засыпает"
                7 -> "USB удерживает"
                else -> "---"
            },
            wakeReason = when (wakeCode) {
                1 -> "Таймер"
                2 -> "Кнопка"
                3 -> "Питание/сброс"
                else -> "---"
            },
            gpsFix = flags and 0x01 != 0,
            bleConnected = flags and 0x02 != 0,
            filterEnabled = flags and 0x04 != 0,
            complete = flags and 0x08 != 0,
            acknowledged = flags and 0x10 != 0,
            usbConnected = flags and 0x20 != 0,
            cyclePoints = bytes[4].u8(),
            minPoints = bytes[5].u8(),
            gpsWaitSec = buffer.u16(6),
            gpsTimeoutSec = buffer.u16(8),
            sleepSec = buffer.u32(10),
            cycleId = buffer.u16(14),
            batterySequence = if (bytes.size >= 20) buffer.u32(16) else 0,
        )
        update { it.copy(cycle = cycle) }
    }

    private fun decodeTrackTransfer(bytes: ByteArray) {
        if (bytes.size < 2 || bytes[0].toInt() != 1) return
        val buffer = bytes.leBuffer()
        when (bytes[1].u8()) {
            1 -> {
                tracks.clear()
                update { it.copy(tracks = emptyList(), message = "Получение списка треков...") }
            }

            2 -> if (bytes.size >= 9) {
                val route = buffer.u16(2)
                upsertTrack(
                    TrackSummary(
                        route = route,
                        sizeBytes = buffer.u32(4),
                        current = bytes[8].toInt() and 0x01 != 0,
                    )
                )
            }

            3 -> update { it.copy(tracks = tracks.toList(), message = "Список треков: ${tracks.size}") }

            4 -> if (bytes.size >= 10) {
                points.clear()
                marks.clear()
                loadedRoute = buffer.u16(2)
                lastPointEmitCount = 0
                update {
                    it.copy(
                        selectedRoute = loadedRoute,
                        loadingTrack = true,
                        trackPoints = emptyList(),
                        userMarks = emptyList(),
                        message = "Загрузка трека %03d...".format(loadedRoute),
                    )
                }
            }

            5 -> if (bytes.size >= 18) {
                val point = TrackPoint(
                    latitude = buffer.getInt(4) / 10_000_000.0,
                    longitude = buffer.getInt(8) / 10_000_000.0,
                    altitudeM = buffer.getShort(12).toInt(),
                    speedKmh = if (bytes.size >= 20) buffer.u16(14) / 10.0 else 0.0,
                    epoch = if (bytes.size >= 20) buffer.u32(16) else 0,
                )
                if (bytes[2].u8() == 1) marks.add(point) else points.add(point)
                emitTrackProgress(force = false)
            }

            7 -> {
                emitTrackProgress(force = true)
                update {
                    it.copy(
                        loadingTrack = false,
                        message = "Трек %03d загружен: ${points.size} точек, ${marks.size} меток".format(loadedRoute),
                    )
                }
            }

            8, 9 -> if (bytes.size >= 5) {
                val type = bytes[1].u8()
                val index = buffer.u16(2)
                val length = minOf(bytes[4].u8(), bytes.size - 5)
                val text = bytes.copyOfRange(5, 5 + length).toString(StandardCharsets.UTF_8)
                if (index in marks.indices) {
                    marks[index] = if (type == 8) marks[index].copy(name = text) else marks[index].copy(comment = text)
                    emitTrackProgress(force = true)
                }
            }

            10 -> if (bytes.size >= 5) {
                val route = buffer.u16(2)
                val length = minOf(bytes[4].u8(), bytes.size - 5)
                val name = bytes.copyOfRange(5, 5 + length).toString(StandardCharsets.UTF_8)
                val index = tracks.indexOfFirst { it.route == route }
                if (index >= 0) {
                    tracks[index] = tracks[index].copy(name = name)
                    update { it.copy(tracks = tracks.toList()) }
                }
            }

            11 -> if (bytes.size >= 20) {
                val route = buffer.u16(2)
                val index = tracks.indexOfFirst { it.route == route }
                if (index >= 0) {
                    tracks[index] = tracks[index].copy(
                        points = buffer.u32(4),
                        marks = buffer.u32(8),
                        createdEpoch = buffer.u32(12),
                        updatedEpoch = buffer.u32(16),
                    )
                    update { it.copy(tracks = tracks.toList()) }
                }
            }

            12 -> if (bytes.size >= 12) {
                val isMark = bytes[2].u8() == 1
                val index = buffer.u16(3)
                val list = if (isMark) marks else points
                if (index in list.indices) {
                    list[index] = list[index].copy(
                        hdop = buffer.u16(5) / 100.0,
                        satellites = bytes[7].u8(),
                        recordId = buffer.u16(8),
                        cycleId = buffer.u16(10),
                    )
                    emitTrackProgress(force = false)
                }
            }

            13 -> if (bytes.size >= 6) {
                val isMark = bytes[2].u8() == 1
                val index = buffer.u16(3)
                val length = minOf(bytes[5].u8(), bytes.size - 6)
                val status = bytes.copyOfRange(6, 6 + length).toString(StandardCharsets.UTF_8)
                val list = if (isMark) marks else points
                if (index in list.indices) {
                    list[index] = list[index].copy(status = status)
                    emitTrackProgress(force = false)
                }
            }
        }
    }

    private fun emitTrackProgress(force: Boolean) {
        val count = points.size + marks.size
        if (!force && count - lastPointEmitCount < 25) return
        lastPointEmitCount = count
        update {
            it.copy(
                trackPoints = points.toList(),
                userMarks = marks.toList(),
                message = "Загружено: ${points.size} точек, ${marks.size} меток",
            )
        }
    }

    private fun upsertTrack(track: TrackSummary) {
        val index = tracks.indexOfFirst { it.route == track.route }
        if (index >= 0) tracks[index] = tracks[index].merge(track) else tracks.add(track)
        update { it.copy(tracks = tracks.toList()) }
    }

    private fun update(transform: (TrackerUiState) -> TrackerUiState) {
        mainHandler.post {
            state = transform(state)
            onState(state)
        }
    }

    private fun hasBlePermissions(): Boolean {
        val permissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        return permissions.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
    }

    private inline fun safeGattCall(block: () -> Unit) {
        try {
            block()
        } catch (_: SecurityException) {
            update { it.copy(connectionText = "Нет Bluetooth-разрешения") }
        }
    }
}

private object TrackerBleProtocol {
    const val DEVICE_NAME = "C6 Tracker"
    val SERVICE_UUID: UUID = UUID.fromString("9f6d1000-2b9e-4a5f-8c7d-6f3e4b2a1000")
    val TELEMETRY_UUID: UUID = UUID.fromString("9f6d1001-2b9e-4a5f-8c7d-6f3e4b2a1000")
    val NAV_UUID: UUID = UUID.fromString("9f6d1002-2b9e-4a5f-8c7d-6f3e4b2a1000")
    val COMMAND_UUID: UUID = UUID.fromString("9f6d1004-2b9e-4a5f-8c7d-6f3e4b2a1000")
    val RESPONSE_UUID: UUID = UUID.fromString("9f6d1005-2b9e-4a5f-8c7d-6f3e4b2a1000")
    val TRACK_TRANSFER_UUID: UUID = UUID.fromString("9f6d1007-2b9e-4a5f-8c7d-6f3e4b2a1000")
    val CYCLE_STATUS_UUID: UUID = UUID.fromString("9f6d1008-2b9e-4a5f-8c7d-6f3e4b2a1000")
    val CLIENT_CONFIG_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
}

private data class TrackerUiState(
    val scanning: Boolean = false,
    val connected: Boolean = false,
    val loadingTrack: Boolean = false,
    val connectionText: String = "Bluetooth не подключен",
    val message: String = "Готово",
    val telemetry: TrackerTelemetry = TrackerTelemetry(),
    val navigation: TrackerNavigation = TrackerNavigation(),
    val cycle: TrackerCycleStatus = TrackerCycleStatus(),
    val tracks: List<TrackSummary> = emptyList(),
    val selectedRoute: Int = 0,
    val trackPoints: List<TrackPoint> = emptyList(),
    val userMarks: List<TrackPoint> = emptyList(),
)

private data class TrackerTelemetry(
    val gpsFix: Boolean = false,
    val recording: Boolean = false,
    val sdOk: Boolean = false,
    val altitudeValid: Boolean = false,
    val sdWriteError: Boolean = false,
    val sdLowSpace: Boolean = false,
    val sdTailRepaired: Boolean = false,
    val usbConnected: Boolean = false,
    val distanceKm: Double = 0.0,
    val altitudeM: Int = 0,
    val batteryMv: Int = 0,
    val batteryPercent: Int = 0,
    val satellites: Int = 0,
    val speedKmh: Double = 0.0,
    val hdop: Double = 0.0,
    val route: Int = 0,
    val pointCount: Int = 0,
)

private data class TrackerNavigation(
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val hasCoordinates: Boolean = false,
    val deltaAltitudeM: Int = 0,
    val courseDeg: Double = 0.0,
    val recordingSeconds: Long = 0,
    val uptimeSeconds: Long = 0,
)

private data class TrackerCycleStatus(
    val stateCode: Int = 0,
    val stateText: String = "---",
    val wakeReason: String = "---",
    val gpsFix: Boolean = false,
    val bleConnected: Boolean = false,
    val filterEnabled: Boolean = false,
    val complete: Boolean = false,
    val acknowledged: Boolean = false,
    val usbConnected: Boolean = false,
    val cyclePoints: Int = 0,
    val minPoints: Int = 0,
    val gpsWaitSec: Int = 0,
    val gpsTimeoutSec: Int = 0,
    val sleepSec: Long = 0,
    val cycleId: Int = 0,
    val batterySequence: Long = 0,
)

private data class TrackSummary(
    val route: Int,
    val sizeBytes: Long = 0,
    val current: Boolean = false,
    val name: String = "",
    val points: Long = 0,
    val marks: Long = 0,
    val createdEpoch: Long = 0,
    val updatedEpoch: Long = 0,
) {
    val displayName: String
        get() = name.ifBlank { "TRACK %03d".format(route) }

    fun merge(other: TrackSummary): TrackSummary {
        return copy(
            sizeBytes = if (other.sizeBytes != 0L) other.sizeBytes else sizeBytes,
            current = current || other.current,
            name = other.name.ifBlank { name },
            points = if (other.points != 0L) other.points else points,
            marks = if (other.marks != 0L) other.marks else marks,
            createdEpoch = if (other.createdEpoch != 0L) other.createdEpoch else createdEpoch,
            updatedEpoch = if (other.updatedEpoch != 0L) other.updatedEpoch else updatedEpoch,
        )
    }
}

private data class TrackPoint(
    val latitude: Double,
    val longitude: Double,
    val altitudeM: Int,
    val speedKmh: Double = 0.0,
    val epoch: Long = 0,
    val hdop: Double = 0.0,
    val satellites: Int = 0,
    val recordId: Int = 0,
    val cycleId: Int = 0,
    val status: String = "",
    val name: String = "",
    val comment: String = "",
)

private fun ByteArray.leBuffer(): ByteBuffer = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN)

private fun ByteBuffer.u16(offset: Int): Int = getShort(offset).toInt() and 0xFFFF

private fun ByteBuffer.u32(offset: Int): Long = getInt(offset).toLong() and 0xFFFF_FFFFL

private fun Byte.u8(): Int = toInt() and 0xFF

private fun formatDuration(totalSeconds: Long): String {
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return "%02d:%02d:%02d".format(hours, minutes, seconds)
}
