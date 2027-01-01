package com.example.adguardtvtoggle

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.Process
import android.system.OsConstants
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Standalone local DNS sinkhole running as a persistent foreground VpnService.
 *
 * Routes only the virtual DNS server IP ([VIRTUAL_DNS_ADDRESS]) through the TUN interface so all
 * normal HTTP/HTTPS/QUIC/streaming traffic bypasses the VPN completely with zero latency overhead
 * and without needing any HTTPS MITM certificates.
 */
enum class DomainCategory {
    AD_SERVER,
    TRACKER,
    MEDIA_STREAM,
    GENERAL
}

data class DnsQueryLogEntry(
    val domain: String,
    val timestamp: Long = System.currentTimeMillis(),
    val isBlocked: Boolean,
    val appName: String = "",
    val packageName: String = "",
    val category: DomainCategory = classifyDomain(domain)
)

fun classifyDomain(domain: String): DomainCategory {
    val d = domain.lowercase(Locale.US)
    return when {
        d.startsWith("ad.") || d.startsWith("ads.") || d.contains(".ad.") || d.contains(".ads.") ||
        d.contains("adtech") || d.contains("adservice") || d.contains("adserver") ||
        d.contains("pubads") || d.contains("doubleclick") || d.contains("pagead") ||
        d.contains("inmobi") || d.contains("rubicon") || d.contains("criteo") ||
        d.contains("taboola") || d.contains("outbrain") || d.contains("applovin") ||
        d.contains("vungle") || d.contains("chartboost") || d.contains("mopub") ||
        d.contains("amazon-adsystem") -> DomainCategory.AD_SERVER

        d.contains("telemetry") || d.contains("analytics") || d.contains("tracker") ||
        d.contains("metric") || d.contains("clevertap") || d.contains("moengage") ||
        d.contains("wzrk") || d.contains("branch.io") || d.contains("app-measurement") ||
        d.contains("scorecardresearch") || d.contains("quantserve") -> DomainCategory.TRACKER

        d.contains("akamaized") || d.contains("cdn") || d.contains("stream") ||
        d.contains("video") || d.contains("playback") || d.contains("vod") -> DomainCategory.MEDIA_STREAM

        else -> DomainCategory.GENERAL
    }
}

class AdZeroVpnService : VpnService() {

    private val running = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val writeLock = Any()
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var tunInterface: ParcelFileDescriptor? = null
    private var vpnThread: Thread? = null
    private var dnsExecutor: ExecutorService? = null

    private val screenOnReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_ON) {
                if (AdZeroPreferences.isVpnEnabled(applicationContext) && !running.get()) {
                    AppLogger.log(TAG, "Screen turned on and VPN enabled preference is true; restarting VPN...")
                    startVpn(false)
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        AppLogger.init(applicationContext)
        createNotificationChannel()
        try {
            val filter = IntentFilter(Intent.ACTION_SCREEN_ON)
            ContextCompat.registerReceiver(this, screenOnReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        } catch (e: Exception) {
            AppLogger.warn(TAG, "Could not register screen-on receiver: ${e.message}")
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopVpn(showToast = true)
                return START_NOT_STICKY
            }
            ACTION_TOGGLE -> {
                if (running.get()) {
                    stopVpn(showToast = true)
                    return START_NOT_STICKY
                } else {
                    startVpn(showToast = true)
                    return START_STICKY
                }
            }
            ACTION_START, null -> {
                if (!running.get()) {
                    startVpn(showToast = true)
                }
                return START_STICKY
            }
            else -> return START_STICKY
        }
    }

    private fun startVpn(showToast: Boolean) {
        try {
            startForegroundWithType(buildNotification("AdZero is protecting your device"))

            val builder = Builder()
                .setSession("AdZero Local DNS")
                .addAddress(VIRTUAL_TUN_ADDRESS, 32)
                .addDnsServer(VIRTUAL_DNS_ADDRESS)
                .addRoute(VIRTUAL_DNS_ADDRESS, 32)
                .setMtu(MTU)
                .setBlocking(true)

            try {
                builder.addDisallowedApplication(packageName)
            } catch (e: Exception) {
                AppLogger.warn(TAG, "Could not disallow own package: ${e.message}")
            }

            val pfd = builder.establish()
            if (pfd == null) {
                AppLogger.error(TAG, "VpnService.Builder.establish() returned null (permission missing or revoked).")
                showToastMessage("AdZero: VPN permission required.")
                stopForegroundCompat()
                stopSelf()
                return
            }

            tunInterface = pfd
            running.set(true)
            isRunningState.set(true)
            AdZeroPreferences.setVpnEnabled(this, true)
            broadcastState(true)

            hydrateBlocklistFromDatabase()
            BlocklistUpdateWorker.schedulePeriodicSync(applicationContext)

            dnsExecutor = Executors.newFixedThreadPool(DNS_WORKER_THREADS)
            vpnThread = Thread({ runPacketLoop(pfd) }, "AdZero-DNS-Loop").apply {
                isDaemon = true
                start()
            }

            AppLogger.log(TAG, "AdZero VPN started (virtual DNS: $VIRTUAL_DNS_ADDRESS, rules: ${blocklistRef.get().size})")
            if (showToast) {
                showToastMessage("AdZero: Protection ON")
            }
        } catch (e: Exception) {
            AppLogger.error(TAG, "Failed to start AdZero VPN", e)
            showToastMessage("AdZero failed to start: ${e.localizedMessage}")
            stopVpn(showToast = false)
        }
    }

    private fun hydrateBlocklistFromDatabase() {
        serviceScope.launch {
            try {
                BlocklistDatabase.seedDefaultsIfEmpty(applicationContext, BlocklistDatabase.defaultBlocklistSeeds)
                val storedDomains = BlocklistDatabase.getEffectiveBlocklist(applicationContext)
                if (storedDomains.isNotEmpty()) {
                    updateBlocklist(storedDomains)
                    AdZeroPreferences.setBlocklistRuleCount(applicationContext, storedDomains.size)
                    AppLogger.log(TAG, "Hydrated ${storedDomains.size} blocklist rules from Room DB")
                } else {
                    BlocklistUpdateWorker.triggerImmediateSync(applicationContext)
                }

                BlocklistDatabase.seedWhitelistDefaultsIfEmpty(
                    applicationContext,
                    setOf("service.hotstar.com", "apix.hotstar.com", "hf-apix.hotstar.com", "hotstar.com")
                )
                val storedWhitelist = BlocklistDatabase.getEffectiveWhitelist(applicationContext)
                if (storedWhitelist.isNotEmpty()) {
                    updateWhitelist(storedWhitelist)
                    AppLogger.log(TAG, "Hydrated ${storedWhitelist.size} whitelist rules from Room DB")
                }
            } catch (e: Exception) {
                AppLogger.error(TAG, "Failed to hydrate blocklist/whitelist from Room DB", e)
            }
        }
    }

    private fun stopVpn(showToast: Boolean) {
        val wasRunning = running.getAndSet(false)
        isRunningState.set(false)
        AdZeroPreferences.setVpnEnabled(this, false)

        try {
            tunInterface?.close()
        } catch (_: Exception) {}
        tunInterface = null

        vpnThread?.interrupt()
        vpnThread = null

        dnsExecutor?.shutdownNow()
        dnsExecutor = null

        broadcastState(false)
        stopForegroundCompat()
        stopSelf()

        if (wasRunning) {
            AppLogger.log(TAG, "AdZero VPN stopped")
            if (showToast) {
                showToastMessage("AdZero: Protection OFF")
            }
        }
    }

    private fun runPacketLoop(pfd: ParcelFileDescriptor) {
        val input = FileInputStream(pfd.fileDescriptor)
        val output = FileOutputStream(pfd.fileDescriptor)
        val buffer = ByteArray(MTU)

        AppLogger.log(TAG, "DNS packet interception loop active")
        try {
            while (running.get() && !Thread.currentThread().isInterrupted) {
                val length = input.read(buffer)
                if (length <= 0) {
                    if (length < 0) break
                    continue
                }

                // Only handle IPv4 UDP packets destined for port 53
                if (length < IPV4_MIN_HEADER_LEN + UDP_HEADER_LEN) continue
                val version = (buffer[0].toInt() ushr 4) and 0x0F
                if (version != 4) continue

                val ipHeaderLen = (buffer[0].toInt() and 0x0F) * 4
                if (ipHeaderLen < IPV4_MIN_HEADER_LEN || length < ipHeaderLen + UDP_HEADER_LEN) continue

                val protocol = buffer[9].toInt() and 0xFF
                if (protocol != PROTOCOL_UDP) continue

                val dstPort = readUInt16(buffer, ipHeaderLen + 2)
                if (dstPort != DNS_PORT) continue

                val packetCopy = buffer.copyOf(length)
                dnsExecutor?.execute {
                    handleDnsPacket(packetCopy, ipHeaderLen, output)
                }
            }
        } catch (e: Exception) {
            if (running.get()) {
                AppLogger.error(TAG, "Error in DNS packet loop", e)
            }
        } finally {
            AppLogger.log(TAG, "DNS packet interception loop exited")
        }
    }

    private fun resolvePackageForPacket(srcIpBytes: ByteArray, srcPort: Int, dstIpBytes: ByteArray, dstPort: Int): Pair<String, String> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return Pair("", "")
                val srcAddress = InetAddress.getByAddress(srcIpBytes)
                val dstAddress = InetAddress.getByAddress(dstIpBytes)
                val localSocket = InetSocketAddress(srcAddress, srcPort)
                val remoteSocket = InetSocketAddress(dstAddress, dstPort)

                val uid = cm.getConnectionOwnerUid(OsConstants.IPPROTO_UDP, localSocket, remoteSocket)
                if (uid != Process.INVALID_UID) {
                    val packages = packageManager.getPackagesForUid(uid)
                    if (!packages.isNullOrEmpty()) {
                        val pkg = packages[0]
                        val appLabel = try {
                            val appInfo = packageManager.getApplicationInfo(pkg, 0)
                            packageManager.getApplicationLabel(appInfo).toString()
                        } catch (_: Exception) {
                            pkg
                        }
                        return Pair(appLabel, pkg)
                    }
                }
            } catch (_: Exception) { }
        }
        return Pair("", "")
    }

    private fun handleDnsPacket(packet: ByteArray, ipHeaderLen: Int, output: FileOutputStream) {
        try {
            val udpOffset = ipHeaderLen
            val udpLen = readUInt16(packet, udpOffset + 4)
            val dnsOffset = udpOffset + UDP_HEADER_LEN
            val dnsLen = minOf(udpLen - UDP_HEADER_LEN, packet.size - dnsOffset)
            if (dnsLen < DNS_HEADER_LEN) return

            val query = parseDnsQuery(packet, dnsOffset, dnsLen) ?: return
            val srcIp = packet.copyOfRange(12, 16)
            val dstIp = packet.copyOfRange(16, 20)
            val srcPort = readUInt16(packet, udpOffset)
            val dstPort = readUInt16(packet, udpOffset + 2)

            val (appName, pkgName) = resolvePackageForPacket(srcIp, srcPort, dstIp, dstPort)
            val isBlocked = isDomainBlocked(query.domain)
            recordQuery(query.domain, isBlocked, appName, pkgName)
            val appInfoStr = if (appName.isNotBlank()) " [$appName]" else ""
            val responseDns: ByteArray = if (isBlocked) {
                val blockedTotal = AdZeroPreferences.incrementBlockedCount(this)
                AppLogger.log(TAG, "BLOCKED #${blockedTotal}: ${query.domain}$appInfoStr")
                buildBlockedDnsResponse(packet, dnsOffset, dnsLen, query)
            } else {
                AdZeroPreferences.incrementAllowedCount(this)
                AppLogger.log(TAG, "ALLOWED: ${query.domain}$appInfoStr")
                forwardDnsQuery(packet, dnsOffset, dnsLen) ?: return
            }

            val responsePacket = buildIpv4UdpPacket(
                srcIp = dstIp,
                dstIp = srcIp,
                srcPort = dstPort,
                dstPort = srcPort,
                payload = responseDns
            )

            synchronized(writeLock) {
                if (running.get()) {
                    output.write(responsePacket)
                    output.flush()
                }
            }
        } catch (e: Exception) {
            if (running.get()) {
                AppLogger.warn(TAG, "Failed handling DNS packet: ${e.message}")
            }
        }
    }

    private fun forwardDnsQuery(packet: ByteArray, dnsOffset: Int, dnsLen: Int): ByteArray? {
        val queryPayload = packet.copyOfRange(dnsOffset, dnsOffset + dnsLen)
        val primaryDns = AdZeroPreferences.getUpstreamDns(this)
        val servers = listOf(primaryDns, "8.8.8.8", "1.1.1.1", "9.9.9.9", "8.8.4.4").distinct()

        for (server in servers) {
            var socket: DatagramSocket? = null
            try {
                socket = DatagramSocket()
                if (!protect(socket)) {
                    AppLogger.warn(TAG, "Failed to protect upstream DNS socket for $server")
                }
                socket.soTimeout = UPSTREAM_TIMEOUT_MS
                val address = InetAddress.getByName(server)
                socket.send(DatagramPacket(queryPayload, queryPayload.size, address, DNS_PORT))

                val recvBuf = ByteArray(MTU)
                val recvPacket = DatagramPacket(recvBuf, recvBuf.size)
                socket.receive(recvPacket)
                return recvBuf.copyOf(recvPacket.length)
            } catch (e: Exception) {
                AppLogger.warn(TAG, "Upstream DNS $server failed: ${e.message}")
            } finally {
                socket?.close()
            }
        }
        return null
    }

    private fun buildBlockedDnsResponse(
        packet: ByteArray,
        dnsOffset: Int,
        dnsLen: Int,
        query: DnsQuery
    ): ByteArray {
        val questionEnd = query.questionEndOffset
        val questionLen = questionEnd - dnsOffset
        if (questionLen <= DNS_HEADER_LEN || questionLen > dnsLen) {
            return ByteArray(DNS_HEADER_LEN)
        }

        // For A queries, return 0.0.0.0 sinkhole answer; for other record types (e.g. AAAA), return NXDOMAIN
        return if (query.qType == DNS_TYPE_A) {
            val answerLen = 16 // compressed name ptr (2) + type (2) + class (2) + ttl (4) + rdlength (2) + IPv4 (4)
            val resp = ByteArray(questionLen + answerLen)
            System.arraycopy(packet, dnsOffset, resp, 0, questionLen)

            // Flags: QR=1, RD=1, RA=1, RCODE=0 (NOERROR)
            resp[2] = 0x81.toByte()
            resp[3] = 0x80.toByte()
            // QDCOUNT = 1, ANCOUNT = 1, NSCOUNT = 0, ARCOUNT = 0
            writeUInt16(resp, 4, 1)
            writeUInt16(resp, 6, 1)
            writeUInt16(resp, 8, 0)
            writeUInt16(resp, 10, 0)

            var pos = questionLen
            // Pointer to question name at offset 12 (0xC00C)
            resp[pos++] = 0xC0.toByte()
            resp[pos++] = 0x0C.toByte()
            writeUInt16(resp, pos, DNS_TYPE_A); pos += 2
            writeUInt16(resp, pos, DNS_CLASS_IN); pos += 2
            writeUInt32(resp, pos, BLOCKED_TTL_SECONDS); pos += 4
            writeUInt16(resp, pos, 4); pos += 2
            // 0.0.0.0
            resp[pos++] = 0
            resp[pos++] = 0
            resp[pos++] = 0
            resp[pos] = 0
            resp
        } else {
            val resp = ByteArray(questionLen)
            System.arraycopy(packet, dnsOffset, resp, 0, questionLen)
            // Flags: QR=1, RD=1, RA=1, RCODE=3 (NXDOMAIN)
            resp[2] = 0x81.toByte()
            resp[3] = 0x83.toByte()
            writeUInt16(resp, 4, 1)
            writeUInt16(resp, 6, 0)
            writeUInt16(resp, 8, 0)
            writeUInt16(resp, 10, 0)
            resp
        }
    }

    private fun parseDnsQuery(packet: ByteArray, dnsOffset: Int, dnsLen: Int): DnsQuery? {
        val end = dnsOffset + dnsLen
        val qdCount = readUInt16(packet, dnsOffset + 4)
        if (qdCount < 1) return null

        val labels = ArrayList<String>()
        var pos = dnsOffset + DNS_HEADER_LEN
        var safety = 0
        while (pos < end && safety++ < 64) {
            val labelLen = packet[pos].toInt() and 0xFF
            if (labelLen == 0) {
                pos++
                break
            }
            // Reject unexpected compression pointers in standard query section
            if ((labelLen and 0xC0) == 0xC0) return null
            if (pos + 1 + labelLen > end) return null
            labels.add(String(packet, pos + 1, labelLen, Charsets.US_ASCII))
            pos += 1 + labelLen
        }

        if (labels.isEmpty() || pos + 4 > end) return null
        val qType = readUInt16(packet, pos)
        val domain = labels.joinToString(".").lowercase(Locale.US)
        return DnsQuery(domain = domain, qType = qType, questionEndOffset = pos + 4)
    }

    private fun buildIpv4UdpPacket(
        srcIp: ByteArray,
        dstIp: ByteArray,
        srcPort: Int,
        dstPort: Int,
        payload: ByteArray
    ): ByteArray {
        val ipHeaderLen = IPV4_MIN_HEADER_LEN
        val udpLen = UDP_HEADER_LEN + payload.size
        val totalLen = ipHeaderLen + udpLen
        val packet = ByteArray(totalLen)

        // IPv4 header
        packet[0] = 0x45.toByte() // Version 4, IHL 5 (20 bytes)
        packet[1] = 0x00 // DSCP/ECN
        writeUInt16(packet, 2, totalLen)
        writeUInt16(packet, 4, 0) // Identification
        writeUInt16(packet, 6, 0) // Flags/Fragment offset
        packet[8] = 64.toByte() // TTL
        packet[9] = PROTOCOL_UDP.toByte()
        // Header checksum at [10..11], filled below
        System.arraycopy(srcIp, 0, packet, 12, 4)
        System.arraycopy(dstIp, 0, packet, 16, 4)
        writeUInt16(packet, 10, computeIpv4Checksum(packet, ipHeaderLen))

        // UDP header
        writeUInt16(packet, ipHeaderLen, srcPort)
        writeUInt16(packet, ipHeaderLen + 2, dstPort)
        writeUInt16(packet, ipHeaderLen + 4, udpLen)
        writeUInt16(packet, ipHeaderLen + 6, 0) // Checksum optional (0) for IPv4 UDP

        // Payload
        System.arraycopy(payload, 0, packet, ipHeaderLen + UDP_HEADER_LEN, payload.size)
        return packet
    }

    private fun computeIpv4Checksum(header: ByteArray, length: Int): Int {
        var sum = 0
        var i = 0
        while (i < length) {
            if (i == 10) {
                i += 2
                continue
            }
            sum += readUInt16(header, i)
            i += 2
        }
        while ((sum ushr 16) != 0) {
            sum = (sum and 0xFFFF) + (sum ushr 16)
        }
        return sum.inv() and 0xFFFF
    }

    private fun readUInt16(data: ByteArray, offset: Int): Int =
        ((data[offset].toInt() and 0xFF) shl 8) or (data[offset + 1].toInt() and 0xFF)

    private fun writeUInt16(data: ByteArray, offset: Int, value: Int) {
        data[offset] = ((value ushr 8) and 0xFF).toByte()
        data[offset + 1] = (value and 0xFF).toByte()
    }

    private fun writeUInt32(data: ByteArray, offset: Int, value: Int) {
        data[offset] = ((value ushr 24) and 0xFF).toByte()
        data[offset + 1] = ((value ushr 16) and 0xFF).toByte()
        data[offset + 2] = ((value ushr 8) and 0xFF).toByte()
        data[offset + 3] = (value and 0xFF).toByte()
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "AdZero Protection Status",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Persistent status notification while AdZero DNS blocking is active."
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(statusText: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, AdZeroVpnService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("AdZero")
            .setContentText(statusText)
            .setContentIntent(openPending)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(0, "Stop", stopPending)
            .build()
    }

    private fun startForegroundWithType(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun stopForegroundCompat() {
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    private fun broadcastState(isRunning: Boolean) {
        val intent = Intent(ACTION_STATE_CHANGED).apply {
            setPackage(packageName)
            putExtra(EXTRA_IS_RUNNING, isRunning)
        }
        sendBroadcast(intent)
        AdZeroWidget.refreshAll(applicationContext)
    }

    private fun showToastMessage(message: String) {
        mainHandler.post {
            Toast.makeText(applicationContext, message, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onRevoke() {
        AppLogger.warn(TAG, "VPN permission revoked by system or user")
        stopVpn(showToast = true)
        super.onRevoke()
    }

    override fun onDestroy() {
        try {
            unregisterReceiver(screenOnReceiver)
        } catch (_: Exception) {}
        stopVpn(showToast = false)
        serviceScope.cancel()
        super.onDestroy()
    }

    private data class DnsQuery(
        val domain: String,
        val qType: Int,
        val questionEndOffset: Int
    )

    companion object {
        private const val TAG = "AdZeroVpnService"
        private const val CHANNEL_ID = "adzero_vpn_channel"
        private const val NOTIFICATION_ID = 1001

        const val ACTION_START = "com.example.adguardtvtoggle.action.START_VPN"
        const val ACTION_STOP = "com.example.adguardtvtoggle.action.STOP_VPN"
        const val ACTION_TOGGLE = "com.example.adguardtvtoggle.action.TOGGLE_VPN"
        const val ACTION_STATE_CHANGED = "com.example.adguardtvtoggle.action.VPN_STATE_CHANGED"
        const val EXTRA_IS_RUNNING = "extra_is_running"

        private const val VIRTUAL_TUN_ADDRESS = "10.111.222.1"
        private const val VIRTUAL_DNS_ADDRESS = "10.111.222.2"
        private const val MTU = 1500
        private const val IPV4_MIN_HEADER_LEN = 20
        private const val UDP_HEADER_LEN = 8
        private const val DNS_HEADER_LEN = 12
        private const val PROTOCOL_UDP = 17
        private const val DNS_PORT = 53
        private const val DNS_TYPE_A = 1
        private const val DNS_CLASS_IN = 1
        private const val BLOCKED_TTL_SECONDS = 60
        private const val UPSTREAM_TIMEOUT_MS = 1200
        private const val DNS_WORKER_THREADS = 4

        private val isRunningState = AtomicBoolean(false)

        private val blocklistRef = AtomicReference<Set<String>>(emptySet())

        private const val MAX_RECENT_QUERIES = 200
        private val recentQueries = java.util.concurrent.ConcurrentLinkedQueue<DnsQueryLogEntry>()

        fun recordQuery(domain: String, isBlocked: Boolean, appName: String = "", packageName: String = "") {
            recentQueries.add(DnsQueryLogEntry(domain, System.currentTimeMillis(), isBlocked, appName, packageName))
            while (recentQueries.size > MAX_RECENT_QUERIES) {
                recentQueries.poll()
            }
        }

        fun getRecentQueries(): List<DnsQueryLogEntry> {
            return recentQueries.toList().asReversed()
        }

        fun clearRecentQueries() {
            recentQueries.clear()
        }

        fun isRunning(): Boolean = isRunningState.get()

        /**
         * Replaces the active in-memory blocklist atomically.
         * Intended to be called by BlocklistDatabase / BlocklistUpdateWorker after syncing rules.
         */
        fun updateBlocklist(domains: Set<String>) {
            val normalized = domains.mapTo(HashSet(domains.size)) {
                it.trim().lowercase(Locale.US).trimEnd('.')
            }
            blocklistRef.set(normalized)
        }

        private val defaultWhitelist = setOf(
            "service.hotstar.com",
            "apix.hotstar.com",
            "hf-apix.hotstar.com",
            "hotstar.com"
        )
        private val whitelistRef = AtomicReference<Set<String>>(defaultWhitelist)

        fun updateWhitelist(domains: Set<String>) {
            val normalized = domains.mapTo(HashSet(domains.size)) {
                it.trim().lowercase(Locale.US).trimEnd('.')
            }
            whitelistRef.set(if (normalized.isEmpty()) defaultWhitelist else normalized)
        }

        fun isDomainWhitelisted(domain: String): Boolean {
            val whitelist = whitelistRef.get()
            var candidate = domain.trim().lowercase(Locale.US).trimEnd('.')
            while (candidate.isNotEmpty()) {
                if (whitelist.contains(candidate)) return true
                val dotIndex = candidate.indexOf('.')
                if (dotIndex == -1) break
                candidate = candidate.substring(dotIndex + 1)
            }
            return false
        }

        /**
         * Matches exact domain and any parent domain (e.g. "sub.doubleclick.net" matches "doubleclick.net")
         * against active blocklist rules in Room Database (synced lists + user custom rules),
         * respecting custom user whitelists.
         */
        fun isDomainBlocked(domain: String): Boolean {
            val d = domain.trim().lowercase(Locale.US).trimEnd('.')
            if (isDomainWhitelisted(d)) return false

            val rules = blocklistRef.get()
            var candidate = d
            while (candidate.isNotEmpty()) {
                if (rules.contains(candidate)) return true
                val dotIndex = candidate.indexOf('.')
                if (dotIndex == -1) break
                candidate = candidate.substring(dotIndex + 1)
            }
            val cat = classifyDomain(domain)
            return cat == DomainCategory.AD_SERVER || cat == DomainCategory.TRACKER
        }

        fun startService(context: Context) {
            val intent = Intent(context, AdZeroVpnService::class.java).apply {
                action = ACTION_START
            }
            context.startForegroundService(intent)
        }

        fun stopService(context: Context) {
            val intent = Intent(context, AdZeroVpnService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }

        fun toggleService(context: Context) {
            val intent = Intent(context, AdZeroVpnService::class.java).apply {
                action = ACTION_TOGGLE
            }
            if (isRunning()) {
                context.startService(intent)
            } else {
                context.startForegroundService(intent)
            }
        }
    }
}
