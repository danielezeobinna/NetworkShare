package com.danieleze.networkshare

import android.annotation.SuppressLint
import android.app.*
import android.content.*
import android.net.wifi.WifiManager
import android.os.*
import android.util.Log
import android.widget.Toast
import androidx.compose.runtime.mutableStateOf
import androidx.core.app.NotificationCompat
import androidx.core.content.edit
import androidx.core.graphics.toColorInt
import io.github.webdanlib.webdav.server.*
import java.io.File
import java.util.Collections

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED ||
            intent.action == "android.intent.action.QUICKBOOT_POWERON"
        ) {
            val prefs = context.getSharedPreferences("network_share_prefs", Context.MODE_PRIVATE)
            Log.d("BootReceiver", "sharing_on=${prefs.getBoolean("sharing_on", false)}")
            if (!prefs.getBoolean("sharing_on", false)) return

            WebDAVService.loadPaths(context)
            context.startForegroundService(Intent(context, WebDAVService::class.java))
        }
    }
}

class TransferCancelReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val fileName = intent.getStringExtra("file_name") ?: return
        WebDAVService.requestCancel(fileName)
    }
}

enum class NetworkState { NO_NETWORK, UNTRUSTED, TRUSTED }

class WebDAVService : Service(),
    NetworkManager.NetworkEventListener, Config {

    // ── State ─────────────────────────────────────────────────

    private val mainHandler = Handler(Looper.getMainLooper())
    private val notificationManager: NotificationManager?
        get() = getSystemService(NotificationManager::class.java)

    private var currentSsid = ""
    private var wifiJustEnabled = false
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var server: Server? = null
    private var isStartingServer = false

    private val wsDiscoveryService = WSDiscoveryService(
        context = this,
        friendlyName = username.value
    )

    // ── Service lifecycle ─────────────────────────────────────

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        isRunning = true
        when (intent?.action) {
            ACTION_STOP -> {
                setSharingOn(this, false)
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_REFRESH -> {
                if (server == null && FileManager.selectedPaths.isNotEmpty()) startWebDAVServer()
                broadcastCurrentAddresses()
            }

            ACTION_RESTORE -> {
                pendingTrustSsid.value = null
                showSharingOn()
            }

            ACTION_RESTART -> {
                isStartingServer = false
                startWebDAVServer()
            }

            else -> startFullService()
        }
        return START_STICKY
    }

    private fun startFullService() {
        loadPaths(this)
        wsDiscoveryService.friendlyName = username.value
        createChannels()

        NetworkManager.registerHardwareReceiver(this)
        FileManager.registerMediaReceiver(this)

        startForeground(SERVICE_NOTIFICATION_ID, noNetworkNotification(continuing = false))

        NetworkManager.setEventListener(this)
        startWebDAVServer()

        NetworkManager.registerNetworkCallback(
            context = this,
            onSsidChanged = { ssid -> refreshTrust(ssid) },
            onNetworkLost = { refreshTrust("") }
        )

        broadcastCurrentAddresses()
    }

    override fun onDestroy() {
        isRunning = false
        Log.d(TAG, "Service stopping, cleaning up servers...")
        NetworkManager.unregisterHardwareReceiver(this)
        FileManager.unregisterMediaReceiver(this)
        stopActiveServer()
        sendBroadcast(Intent(ACTION_SERVER_STOPPED).setPackage(packageName))
        NetworkManager.unregisterNetworkCallback(this)
        NetworkManager.setEventListener(null)
        NetworkManager.allowOnceNetworks.clear()
        releaseLocks()
        super.onDestroy()
    }

    @SuppressLint("WakelockTimeout")
    @Suppress("DEPRECATION")
    private fun acquireLocks() {
        if (wakeLock == null) {
            val pm = getSystemService(POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "NetworkShare::WebDAVWakeLock")
                .also {
                    it.setReferenceCounted(false)
                    it.acquire()
                }
        }
        if (wifiLock == null) {
            val wm = applicationContext.getSystemService(WIFI_SERVICE) as WifiManager
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            else
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            wifiLock = wm.createWifiLock(mode, "NetworkShare::WebDAVWifiLock").also { it.acquire() }
        }
    }

    private fun releaseLocks() {
        wakeLock?.takeIf { it.isHeld }?.release()
        wifiLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
        wifiLock = null
    }

    // ── NetworkEventListener ──────────────────────────────────

    override fun onNetworkTrustChanged(state: NetworkState, ssid: String) {
        if (state == NetworkState.TRUSTED) acquireLocks() else releaseLocks()
        val wasTrusted = networkState.value == NetworkState.TRUSTED
        isNetworkTrusted.value = state == NetworkState.TRUSTED
        networkState.value = state

        when (state) {
            NetworkState.TRUSTED -> {
                if (isRunning) {
                    showSharingOn()
                    if (server == null) startWebDAVServer() else wsDiscoveryService.start()
                }
            }

            NetworkState.NO_NETWORK -> {
                stopActiveServer()
                broadcastCurrentAddresses()
                if (isRunning) notifyService(noNetworkNotification(continuing = wasTrusted))
            }

            NetworkState.UNTRUSTED -> {
                if (NetworkManager.getTrust(ssid) == NetworkManager.Trust.BLOCKED) {
                    stopActiveServer()
                    broadcastCurrentAddresses()
                    notifyService(
                        sharingOffNotification("This network is blocked. Open the app to manage trusted networks.")
                    )
                } else {
                    wsDiscoveryService.stop()
                    if (isRunning) notifyService(noNetworkNotification(continuing = wasTrusted))
                }
            }
        }
    }

    override fun onRefreshServersIfNeeded() {
        val newIp = NetworkManager.getLocalIpAddress()
        if (newIp != null && newIp != activeServerInfo?.ip) startWebDAVServer()
    }

    override fun onUnknownNetworkDetected(ssid: String, silent: Boolean) {
        pendingTrustSsid.value = ssid
        notifyService(
            sharingOffNotification(
                "\"$ssid\" is unknown. Open the app to decide whether to allow it.",
                silent = silent
            )
        )
    }

    override fun onHotspotEnabled() {
        restartServerSoon()
        if (isWaitingForHotspot) {
            isWaitingForHotspot = false
            startActivity(
                Intent(this, MainActivity::class.java).addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                )
            )
        }
    }

    override fun onWifiEnabled() {
        wifiJustEnabled = true
        restartServerSoon()
    }

    private fun refreshTrust(ssid: String) {
        currentSsid = ssid
        NetworkManager.updateNetworkTrust(
            context = this,
            currentSsid = currentSsid,
            wifiJustEnabled = wifiJustEnabled,
            onWifiJustEnabledConsumed = { wifiJustEnabled = false }
        )
    }

    private fun restartServerSoon() {
        mainHandler.postDelayed({ startWebDAVServer() }, 1500)
    }

    // ── WebDAN server config ──────────────────────────────────

    override fun authUsername(): String = username.value
    override fun authPassword() = password.value
    override fun authSwitch() = isAuthEnabled.value
    override fun authToken() = generateToken()
    override fun getIpAddress(): String? = NetworkManager.getLocalIpAddress()
    override fun getPort(): Int? = port.value

    override fun getObjects(uri: String): Any? {
        if (!isNetworkTrusted.value) {
            return DavResponse(403, "Forbidden", "text/plain; charset=utf-8", "Network not trusted")
        }
        return FileManager.getObjects(uri)
    }

    override fun getDirectoryGETResponse(uncPath: String): DavResponse? {
        val templateFile = FileManager.browserInstructionsFile()?.takeIf { it.exists() } ?: return null
        val html = templateFile.readText().replace("{{UNC_PATH}}", uncPath)
        return DavResponse(200, "OK", "text/html; charset=utf-8", html)
    }

    override fun onTransferProgress(
        fileName: String,
        currentBytes: Long,
        totalBytes: Long,
        isReceiving: Boolean
    ) = showProgressNotification(fileName, currentBytes, totalBytes, isReceiving)

    override fun onTransferComplete(fileName: String) {
        clearCancel(fileName)
        dismissProgress(fileName)
    }

    override fun onTransferError(fileName: String, message: String) {
        clearCancel(fileName)
        dismissProgress(fileName)
        toast("Transfer failed: $fileName ($message)")
    }

    override fun onTransferCancel(fileName: String, state: CancelState): Boolean =
        when (state) {
            CancelState.CHECK -> isCancelRequested(fileName)
            CancelState.CANCELLED -> {
                dismissProgress(fileName)
                false
            }
        }

    override fun onTransferBlocked(fileName: String) = showSafetyAlert(fileName)

    // ── Server management ─────────────────────────────────────

    private fun startWebDAVServer() {
        if (isStartingServer) return
        isStartingServer = true
        try {
            stopActiveServer()

            ensureTrustChannel()
            NetworkManager.refreshAll(this, currentSsid, wifiJustEnabled) { wifiJustEnabled = false }
            FileManager.refreshStorageRoots(this)

            if (NetworkManager.getAllLocalIpAddresses().size > 1) {
                toast("You're connected to multiple networks. For a secure, reliable share, connect to only one at a time.")
            }

            val isBlocked = networkState.value != NetworkState.TRUSTED &&
                    NetworkManager.getTrust(currentSsid) == NetworkManager.Trust.BLOCKED

            if (NetworkManager.getLocalIpAddress() == null || isBlocked) {
                Log.w(TAG, "No network or blocked network, server not started")
                broadcastCurrentAddresses()
                return
            }

            val started = startServer(this, this)
            if (started != null) {
                server = started
                activeServerInfo = ServerInfo(
                    ip = started.ip,
                    port = started.port,
                    scheme = started.scheme,
                    serverAddress = started.serverAddress
                )
                wsDiscoveryService.webdavAddress = friendlyServerAddress
                Log.d(TAG, "Server started on port ${started.port}")
            } else {
                Log.e(TAG, "Failed to start server after multiple attempts")
            }

            if (server != null && isNetworkTrusted.value) wsDiscoveryService.start()
            broadcastCurrentAddresses()
        } finally {
            isStartingServer = false
        }
    }

    private fun stopActiveServer() {
        server?.stopServer()
        server = null
        activeServerInfo = null
        wsDiscoveryService.stop()
    }

    private data class AddressItem(
        val displayName: String,
        val sortName: String,
        val suffix: String,
        val isStorage: Boolean,
        val isTempVip: Boolean
    )

    private fun broadcastCurrentAddresses() {
        val info = activeServerInfo
        val ipBase = info?.serverAddress ?: DEFAULT_ADDRESS
        val friendlyBase = friendlyServerAddress

        val items = FileManager.storageRoots.flatMap { (label, root) ->
            FileManager.selectedPaths.filter { it.startsWith(root) }.map { path ->
                val relative = path.removePrefix(root).trimStart('/')
                val isRoot = path == root
                val folderName = File(path).name
                AddressItem(
                    displayName = if (isRoot) label else folderName,
                    sortName = folderName,
                    suffix = buildString {
                        append('/').append(FileManager.urlSafeSegment(label))
                        if (relative.isNotEmpty()) {
                            append('/')
                            append(relative.split("/").joinToString("/") { FileManager.urlSafeSegment(it) })
                        }
                    },
                    isStorage = isRoot,
                    isTempVip = path == FileManager.tempPriorityPath
                )
            }
        }.sortedWith(
            compareByDescending<AddressItem> { it.isTempVip }
                .thenByDescending { it.isStorage }
                .thenBy { it.sortName.lowercase() }
        )

        fun summary(base: String) =
            items.joinToString("\n\n") { "${it.displayName}:\n$base${it.suffix}" }
                .ifEmpty { "No folders selected." }

        sendBroadcast(
            Intent(ACTION_ADDRESSES_UPDATED).apply {
                putExtra("address_list", summary(friendlyBase))
                putExtra("address_list_fallback", summary(ipBase))
                putExtra("is_valid_network", (info?.ip ?: "0.0.0.0") != "0.0.0.0")
                setPackage(packageName)
            }
        )
    }

    // ── Notifications ─────────────────────────────────────────

    private fun buildServiceNotification(
        title: String,
        text: String,
        silent: Boolean,
        trusted: Boolean
    ): Notification {
        val contentPendingIntent = PendingIntent.getActivity(
            this, 1,
            Intent(this, MainActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_SINGLE_TOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopPendingIntent = PendingIntent.getService(
            this, 0,
            Intent(this, WebDAVService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_name)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setShowWhen(false)
            .setColor(if (trusted) ACCENT_COLOR.toColorInt() else android.graphics.Color.GRAY)
            .setContentIntent(contentPendingIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "TURN OFF", stopPendingIntent)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setSilent(silent)
            .build()
    }

    private fun sharingOffNotification(text: String, silent: Boolean = true) =
        buildServiceNotification("Network sharing is off", text, silent, trusted = false)

    private fun noNetworkNotification(continuing: Boolean) = sharingOffNotification(
        if (continuing) "No network available. Connect or create a network to continue sharing."
        else "No network available. Connect or create a network to start sharing."
    )

    private fun showSharingOn() = notifyService(
        buildServiceNotification(
            title = "Network sharing is on",
            text = "Your phone can be accessed by other devices on this network",
            silent = true,
            trusted = true
        )
    )

    private fun notifyService(notification: Notification) {
        notificationManager?.notify(SERVICE_NOTIFICATION_ID, notification)
    }

    private fun showProgressNotification(
        fileName: String,
        currentBytes: Long,
        totalBytes: Long,
        isReceiving: Boolean
    ) {
        val notificationId = fileName.hashCode()
        val pendingCancel = PendingIntent.getBroadcast(
            this, notificationId,
            Intent(this, TransferCancelReceiver::class.java).putExtra("file_name", fileName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val percent = if (totalBytes > 0L) ((currentBytes * 100L) / totalBytes).toInt() else 0

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(if (isReceiving) android.R.drawable.stat_sys_download else android.R.drawable.stat_sys_upload)
            .setContentTitle(if (isReceiving) "Downloading $fileName" else "Uploading $fileName")
            .setColor(ACCENT_COLOR.toColorInt())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setProgress(100, percent, false)
            .setContentText("${formatSize(currentBytes)} / ${formatSize(totalBytes)}")
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "CANCEL", pendingCancel)

        notificationManager?.notify(notificationId, builder.build())
    }

    private fun dismissProgress(fileName: String) {
        notificationManager?.cancel(fileName.hashCode())
    }

    private fun showSafetyAlert(fileName: String) {
        toast("Safety Lock Active: $fileName. Please wait for 25 seconds")

        val pendingIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_SINGLE_TOP },
            PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, SAFETY_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle("File Safety Lock Active")
            .setContentText("A recent transfer of '$fileName' failed. Please wait for up to 25 seconds before trying to delete.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setColor(ACCENT_COLOR.toColorInt())
            .setOngoing(true)
            .setAutoCancel(false)
            .setTimeoutAfter(25000)
            .setContentIntent(pendingIntent)
            .build()

        notificationManager?.notify("safety_$fileName".hashCode(), notification)
    }

    private fun createChannels() {
        notificationManager?.apply {
            createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Network Sharing", NotificationManager.IMPORTANCE_LOW)
            )
            createNotificationChannel(
                NotificationChannel(
                    SAFETY_CHANNEL_ID,
                    "File Safety Alerts",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Alerts you when a file is locked for safety"
                    enableLights(true)
                    vibrationPattern = longArrayOf(0, 250, 250, 250)
                }
            )
        }
        ensureTrustChannel()
    }

    private fun ensureTrustChannel() {
        notificationManager?.createNotificationChannel(
            NotificationChannel(
                TRUST_CHANNEL_ID,
                "Network Trust Alerts",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Alerts when connecting to an unknown WiFi network"
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 250, 250, 250)
                enableLights(true)
            }
        )
    }

    // ── Utilities ─────────────────────────────────────────────

    private fun toast(message: String) {
        mainHandler.post { Toast.makeText(this, message, Toast.LENGTH_LONG).show() }
    }

    @SuppressLint("DefaultLocale")
    private fun formatSize(bytes: Long): String {
        if (bytes <= 0) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        var size = bytes.toDouble()
        var unitIndex = 0
        while (size >= 1024 && unitIndex < units.lastIndex) {
            size /= 1024
            unitIndex++
        }
        return String.format("%.2f %s", size, units[unitIndex])
    }

    // ── Companion ─────────────────────────────────────────────

    companion object {
        private const val TAG = "WebDAVService"
        private const val SERVICE_NOTIFICATION_ID = 1
        private const val ACCENT_COLOR = "#2BAED5"
        private const val DEFAULT_ADDRESS = "http://0.0.0.0:8080"

        private const val CHANNEL_ID = "WebDAV_Service_Channel"
        private const val SAFETY_CHANNEL_ID = "WebDAV_Safety_Alerts"
        private const val TRUST_CHANNEL_ID = "network_trust_channel"

        const val ACTION_STOP = "STOP_SERVICE"
        const val ACTION_REFRESH = "REFRESH_INFO"
        const val ACTION_RESTORE = "RESTORE_NOTIFICATION"
        const val ACTION_RESTART = "RESTART_SERVER"
        const val ACTION_ADDRESSES_UPDATED = "com.danieleze.networkshare.ADDRESSES_UPDATED"
        const val ACTION_SERVER_STOPPED = "com.danieleze.networkshare.SERVER_STOPPED"

        data class ServerInfo(
            val ip: String,
            val port: Int,
            val scheme: String,
            val serverAddress: String
        )

        var isRunning = false
        var isWaitingForHotspot = false
        var networkState = mutableStateOf(NetworkState.NO_NETWORK)
        var isAuthEnabled = mutableStateOf(false)
        var isNetworkTrusted = mutableStateOf(false)
        var pendingTrustSsid = mutableStateOf<String?>(null)
        var port = mutableStateOf<Int?>(null)
        var username = mutableStateOf(sanitizeHostnameSegment(Build.MODEL))
        var password = mutableStateOf("pass")
        var useFallbackAddress = mutableStateOf(false)
        @Volatile
        var activeServerInfo: ServerInfo? = null
        val friendlyServerAddress: String
            get() {
                val info = activeServerInfo ?: return DEFAULT_ADDRESS
                return "${info.scheme}://${username.value.lowercase()}:${info.port}"
            }

        fun baseAddress(): String {
            if (!useFallbackAddress.value) return friendlyServerAddress
            val info = activeServerInfo
            return "${info?.scheme ?: "http"}://${info?.ip ?: "0.0.0.0"}:${info?.port ?: 8080}"
        }

        fun setSharingOn(context: Context, on: Boolean) {
            context.getSharedPreferences("network_share_prefs", MODE_PRIVATE).edit {
                putBoolean("sharing_on", on)
            }
        }

        // Transfer cancellation
        private val cancelledFiles = Collections.synchronizedSet(mutableSetOf<String>())

        fun requestCancel(fileName: String) {
            cancelledFiles.add(fileName)
        }

        fun isCancelRequested(fileName: String): Boolean = cancelledFiles.remove(fileName)

        fun clearCancel(fileName: String) {
            cancelledFiles.remove(fileName)
        }

        // Auth

        fun generateToken(): String {
            val input = "${username.value}:${password.value}:NetworkShare"
            return java.security.MessageDigest.getInstance("MD5")
                .digest(input.toByteArray())
                .joinToString("") { "%02x".format(it) }
        }

        // Persistence

        fun savePaths(context: Context) {
            context.getSharedPreferences("network_share_prefs", MODE_PRIVATE).edit {
                port.value?.let { putInt("port", it) } ?: remove("port")
                putBoolean("auth_enabled", isAuthEnabled.value)
                putString("username", username.value)
                putString("password", password.value)
                putBoolean("use_fallback_address", useFallbackAddress.value)
                putStringSet("shared_paths", FileManager.selectedPaths.toSet())
            }
        }

        fun loadPaths(context: Context) {
            val prefs = context.getSharedPreferences("network_share_prefs", MODE_PRIVATE)
            isAuthEnabled.value = prefs.getBoolean("auth_enabled", true)
            username.value =
                sanitizeHostnameSegment(prefs.getString("username", Build.MODEL) ?: Build.MODEL)
            password.value = prefs.getString("password", "pass") ?: "pass"
            useFallbackAddress.value = prefs.getBoolean("use_fallback_address", false)
            port.value = prefs.getInt("port", 0).takeIf { it > 0 }
            val usedDefaults = FileManager.applySelectedPaths(prefs.getStringSet("shared_paths", null))
            if (usedDefaults) savePaths(context)
        }

        private fun sanitizeHostnameSegment(raw: String): String =
            raw.trim()
                .replace(Regex("\\s+"), "-")
                .filter { it.isLetterOrDigit() || it == '-' }
                .trim('-')
                .ifEmpty { "device" }
    }
}
