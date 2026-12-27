package com.droiddeck.launcher.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import com.droiddeck.launcher.R
import com.droiddeck.launcher.pico.PicoFeatures
import com.flyfishxu.kadb.Kadb
import com.flyfishxu.kadb.cert.KadbCert
import java.io.File
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.ArrayDeque

object WirelessAdbFix {
    private const val CERT_FILE = "wireless-adb-cert.pem"
    private const val KEY_FILE = "wireless-adb-key.pem"
    private const val HOST_FILE = "wireless-adb-host.txt"
    private const val CONNECTION_FILE = "wireless-adb-connection.txt"
    const val LOOPBACK = "127.0.0.1"
    private const val TCP_PORT = 5555
    private const val WIRELESS_START_MS = 2_000L
    private const val NETWORK_PROMPT_MS = 30_000L

    private data class SavedConnection(val host: String, val port: Int?)

    @Synchronized
    private fun loadOrCreateIdentity(context: Context) {
        val directory = context.noBackupFilesDir
        val cert = File(directory, CERT_FILE)
        val key = File(directory, KEY_FILE)
        if (cert.isFile && key.isFile) {
            KadbCert.set(cert.readBytes(), key.readBytes())
            return
        }

        val identity = KadbCert.get(notAfter = System.currentTimeMillis() + TimeUnit.DAYS.toMillis(3650))
        KadbCert.set(identity.first, identity.second)
        writeAtomically(context, cert, identity.first)
        writeAtomically(context, key, identity.second)
    }

    @Synchronized
    private fun writeAtomically(context: Context, destination: File, contents: ByteArray) {
        val temporary = File(destination.parentFile, "${destination.name}.tmp")
        temporary.writeBytes(contents)
        check(temporary.renameTo(destination)) { context.getString(R.string.adbfix_save_failed) }
    }

    suspend fun pair(context: Context, host: String, port: Int, pairingCode: String) {
        val app = context.applicationContext
        val saved = if (PicoFeatures.spacePro()) {
            require(host == LOOPBACK && port in 1..65535 && port != TCP_PORT)
            savedConnection(app).also { check(it == null || it.host == LOOPBACK) }
        } else null
        loadOrCreateIdentity(app)
        Kadb.pair(host, port, pairingCode, "DroidDeck")
        if (saved == null) {
            writeAtomically(app, File(app.noBackupFilesDir, CONNECTION_FILE), ByteArray(0))
            writeAtomically(app, File(app.noBackupFilesDir, HOST_FILE), host.toByteArray())
        }
    }

    /**
     * Quest has no pairing screen. adbd in TCP mode (`adb tcpip 5555`) asks "Allow debugging?" for an
     * unknown key, and Wireless debugging accepts a key allowed there, so this stands in for pairing.
     * Blocks until the prompt is answered or times out.
     */
    fun trustOnDevice(context: Context) {
        check(!PicoFeatures.spacePro())
        val app = context.applicationContext
        // Already trusted, as after a reboot: Wireless debugging takes the key, and port 5555 is closed by then.
        val live = if (savedConnection(app) != null) liveConnectAddress(app) else null
        if (live != null && acceptsKey(app, live.substringBeforeLast(':').trim('[', ']'), live.substringAfterLast(':').toInt())) return
        GlobalSettings.turnOnWirelessDebugging(app)
        loadOrCreateIdentity(app)
        Kadb.create(LOOPBACK, TCP_PORT, 2_000, 120_000).use { check(it.shell("true").exitCode == 0) }
        writeAtomically(app, File(app.noBackupFilesDir, HOST_FILE), LOOPBACK.toByteArray())
        writeAtomically(app, File(app.noBackupFilesDir, CONNECTION_FILE), ByteArray(0))
    }

    private fun savedConnection(context: Context): SavedConnection? {
        val directory = context.applicationContext.noBackupFilesDir
        if (!File(directory, CERT_FILE).isFile || !File(directory, KEY_FILE).isFile) return null
        val host = File(directory, HOST_FILE).takeIf(File::isFile)?.readText()?.trim()
            ?.takeIf(String::isNotEmpty) ?: return null
        val lines = File(directory, CONNECTION_FILE).takeIf(File::isFile)?.readLines()
        val port = lines?.takeIf { it.size == 2 && it[0] == host }
            ?.get(1)?.toIntOrNull()?.takeIf { it in 1..65535 }
        return SavedConnection(host, port)
    }

    fun savedConnectionAddress(context: Context): String? = savedConnection(context)?.let { saved ->
        val host = if (':' in saved.host) "[${saved.host}]" else saved.host
        "$host:${saved.port ?: ""}"
    }

    /**
     * The saved pairing's connect address, looked up again when it no longer answers: Wireless
     * debugging moves to another port whenever it restarts.
     */
    fun liveConnectAddress(context: Context): String? {
        val app = context.applicationContext
        val saved = savedConnection(app) ?: return null
        if (PicoFeatures.spacePro() && saved.host == LOOPBACK) {
            return runCatching { withPairedLoopback(app, null) { savedConnectionAddress(app) } }.getOrNull()
        }
        val turnedOn = GlobalSettings.turnOnWirelessDebugging(app)
        val host = if (':' in saved.host) "[${saved.host}]" else saved.host
        if (!turnedOn) saved.port?.takeIf { answers(saved.host, it) }?.let { return "$host:$it" }
        val loopback = runCatching { InetAddress.getByName(saved.host).isLoopbackAddress }.getOrDefault(false)
        // Turning it on can first ask "Allow wireless debugging on this network?", so keep looking while that is answered.
        val deadline = android.os.SystemClock.elapsedRealtime() + if (turnedOn) NETWORK_PROMPT_MS else 0L
        var port: Int?
        do {
            if (turnedOn) Thread.sleep(WIRELESS_START_MS)
            port = if (loopback) loopbackAdbPort(app) else findConnectPort(app, saved.host, accept = { answers(saved.host, it) })
        } while (port == null && android.os.SystemClock.elapsedRealtime() < deadline)
        port ?: return null
        saveConnection(app, saved.host, port)
        return "$host:$port"
    }

    /**
     * Wireless debugging's port on this device. Apps can read neither service.adb.tls.port nor the
     * socket table, and mDNS often advertises nothing, so the ephemeral range Linux gives adbd is
     * scanned on loopback (closed ports refuse at once) and the open ports are tried with our key.
     */
    private fun loopbackAdbPort(app: Context, exclude: Int? = null): Int? {
        val open = java.util.concurrent.ConcurrentLinkedQueue<Int>()
        val workers = 32
        val range = EPHEMERAL_PORTS
        (0 until workers).map { worker ->
            Thread {
                var port = range.first + worker
                while (port <= range.last) {
                    if (port != exclude && answers(LOOPBACK, port, 150)) open += port
                    port += workers
                }
            }.apply { start() }
        }.forEach { it.join() }
        return open.sorted().firstOrNull { port -> acceptsKey(app, LOOPBACK, port) }
    }

    private fun acceptsKey(app: Context, host: String, port: Int): Boolean {
        loadOrCreateIdentity(app)
        return runCatching { Kadb.create(host, port, 1_000, 3_000).use { it.shell("true").exitCode == 0 } }.getOrDefault(false)
    }

    private val EPHEMERAL_PORTS = 32768..60999

    private fun answers(host: String, port: Int, timeoutMs: Int = 500) = runCatching {
        java.net.Socket().use { it.connect(java.net.InetSocketAddress(host, port), timeoutMs) }
    }.isSuccess

    private fun saveConnection(context: Context, host: String, port: Int) {
        writeAtomically(
            context,
            File(context.applicationContext.noBackupFilesDir, CONNECTION_FILE),
            "$host\n$port".toByteArray(),
        )
    }

    fun isLocalAddress(address: InetAddress): Boolean = runCatching {
        if (address.isLoopbackAddress) return true
        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().any { network ->
            network.inetAddresses.toList().any { it.address.contentEquals(address.address) }
        }
    }.getOrDefault(address is Inet4Address)

    fun localConnectPort(context: Context): Int? =
        if (PicoFeatures.spacePro()) tlsPortProperty()?.takeUnless { it == TCP_PORT }
            ?: findConnectPort(context, LOOPBACK, 3) { it != TCP_PORT }
        else discoverConnectPort(context, LOOPBACK)

    private fun discoverConnectPort(context: Context, host: String, exclude: Int? = null): Int? =
        chooseConnectPort(host, exclude,
            property = ::tlsPortProperty,
            advertised = { acceptable -> findConnectPort(context, host, accept = acceptable) },
            answers = { port -> answers(host, port) },
            // Some local devices never advertise their connect port. Try only
            // loopback and require the app's existing paired key to authenticate.
            authenticatedLocal = { loopbackAdbPort(context.applicationContext, exclude) },
        )

    internal fun chooseConnectPort(
        host: String, exclude: Int?,
        property: () -> Int?, advertised: ((Int) -> Boolean) -> Int?,
        answers: (Int) -> Boolean, authenticatedLocal: () -> Int?,
    ): Int? {
        val local = host == LOOPBACK
        val acceptable: (Int) -> Boolean = { port -> port != exclude && (!local || answers(port)) }
        val propertyPort = if (local) property()?.takeIf(acceptable) else null
        return propertyPort ?: advertised(acceptable) ?: if (local) authenticatedLocal() else null
    }

    private fun tlsPortProperty(): Int? = runCatching {
        Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
            .invoke(null, "service.adb.tls.port") as? String
    }.getOrNull()?.trim()?.toIntOrNull()?.takeIf { it in 1..65535 }

    /** [accept] can pass over stale services that still advertise a port Wireless debugging left. */
    fun findConnectPort(context: Context, pairedHost: String, timeoutSeconds: Long = 12, accept: (Int) -> Boolean = { true }): Int? =
        findServicePort(context, pairedHost, "_adb-tls-connect._tcp", timeoutSeconds, accept)

    internal fun localPairingPort(context: Context, connection: Int?): Int? =
        findServicePort(context, LOOPBACK, "_adb-tls-pairing._tcp", 4) {
            it in 1..65535 && it != TCP_PORT && it != connection
        }

    internal fun serviceMatches(advertised: String?, expected: String): Boolean =
        advertised?.trim('.')?.removeSuffix(".local")?.equals(expected, ignoreCase = true) == true

    private fun findServicePort(context: Context, pairedHost: String, type: String, timeoutSeconds: Long,
                                accept: (Int) -> Boolean): Int? {
        val manager = context.applicationContext.getSystemService(Context.NSD_SERVICE) as NsdManager
        val paired = runCatching { InetAddress.getByName(pairedHost) }.getOrNull() ?: return null
        val localAddresses by lazy {
            runCatching {
                val cm = checkNotNull(context.getSystemService(ConnectivityManager::class.java))
                cm.allNetworks.flatMap { cm.getLinkProperties(it)?.linkAddresses.orEmpty() }.map { it.address }.toSet()
            }.getOrDefault(emptySet())
        }
        fun matches(address: InetAddress): Boolean {
            if (!paired.isLoopbackAddress) return address.address.contentEquals(paired.address)
            return address.isLoopbackAddress || address in localAddresses ||
                runCatching { NetworkInterface.getByInetAddress(address) != null }.getOrDefault(false)
        }
        val resolvedPort = AtomicInteger(-1)
        val finished = AtomicBoolean(false)
        val latch = CountDownLatch(1)
        val queue = ArrayDeque<NsdServiceInfo>()
        val seen = mutableSetOf<String>()
        var resolving = false
        val lock = Any()

        lateinit var resolveNext: () -> Unit
        resolveNext = {
            val next = synchronized(lock) {
                if (finished.get() || resolving || queue.isEmpty()) null
                else queue.removeFirst().also { resolving = true }
            }
            if (next != null) {
                val listener = object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                        synchronized(lock) { resolving = false }
                        resolveNext()
                    }

                    override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                        val hosts = if (Build.VERSION.SDK_INT >= 34) serviceInfo.hostAddresses else listOfNotNull(serviceInfo.host)
                        if (!finished.get() && hosts.any(::matches) && accept(serviceInfo.port) && finished.compareAndSet(false, true)) {
                            resolvedPort.set(serviceInfo.port)
                            latch.countDown()
                        } else {
                            synchronized(lock) { resolving = false }
                            resolveNext()
                        }
                    }
                }
                runCatching { manager.resolveService(next, listener) }.onFailure {
                    synchronized(lock) { resolving = false }
                    resolveNext()
                }
            }
        }

        val discoveryListener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) = Unit
            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (serviceMatches(serviceInfo.serviceType, type)) {
                    synchronized(lock) {
                        if (seen.add(serviceInfo.serviceName)) queue.addLast(serviceInfo)
                    }
                    resolveNext()
                }
            }
            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                synchronized(lock) { seen.remove(serviceInfo.serviceName) }
            }
            override fun onDiscoveryStopped(serviceType: String) { latch.countDown() }
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) { latch.countDown() }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) { latch.countDown() }
        }

        try {
            manager.discoverServices("$type.", NsdManager.PROTOCOL_DNS_SD, discoveryListener)
            latch.await(timeoutSeconds, TimeUnit.SECONDS)
        } catch (_: Exception) {
            return null
        } finally {
            finished.set(true)
            runCatching { manager.stopServiceDiscovery(discoveryListener) }
        }
        return resolvedPort.get().takeIf { it in 1..65535 }
    }

    fun setChildProcessLimit(context: Context, host: String, port: Int, enabled: Boolean) {
        check(!PicoFeatures.spacePro()) {
            "Space Pro 保留进程监控，请到 DD 首页选择临时上限。"
        }
        loadOrCreateIdentity(context.applicationContext)
        Kadb.create(host, port).use { adb ->
            PhantomProcessLimit.shellCommands(enabled).forEach { command ->
                val change = adb.shell(command)
                check(change.exitCode == 0) { change.allOutput.ifBlank { context.getString(R.string.adbfix_command_failed, change.exitCode) } }
            }
            val result = adb.shell(PhantomProcessLimit.verifyCommand())
            check(result.exitCode == 0 && PhantomProcessLimit.verified(result.output, enabled)) {
                context.getString(R.string.adbfix_not_confirmed, result.allOutput.trim())
            }
        }
        if (PhantomProcessLimit.usesDeviceConfig()) PhantomProcessLimit.rememberAndroid12(context, !enabled)
        saveConnection(context, host, port)
    }

    fun setUsingSavedPairing(context: Context, enabled: Boolean) {
        check(!PicoFeatures.spacePro()) {
            "Space Pro 保留进程监控，请到 DD 首页选择临时上限。"
        }
        withSavedPairing(context) { appContext, host, port -> setChildProcessLimit(appContext, host, port, enabled) }
    }

    fun hasSavedPairing(context: Context): Boolean = savedConnection(context.applicationContext) != null

    internal fun hasPairedLoopback(context: Context): Boolean =
        runCatching { savedConnection(context.applicationContext)?.host == LOOPBACK }.getOrDefault(false)

    internal fun pairedPorts(explicit: Int?, property: Int?, saved: Int?, discover: (Set<Int>) -> Int?) = sequence {
        fun usable(port: Int) = port in 1..65535 && port != TCP_PORT
        if (explicit != null) {
            require(usable(explicit))
            yield(explicit)
        } else {
            val known = listOfNotNull(property, saved).filter(::usable).toMutableSet()
            yieldAll(known)
            repeat(3) {
                val port = discover(known.toSet()) ?: return@sequence
                if (!usable(port) || !known.add(port)) return@sequence
                yield(port)
            }
        }
    }

    internal fun <T> withPairedLoopback(context: Context, connectPort: Int?, block: ((String) -> String) -> T): T {
        val app = context.applicationContext
        val saved = checkNotNull(savedConnection(app))
        check(saved.host == LOOPBACK)
        loadOrCreateIdentity(app)
        var deadline = 0L
        val ports = pairedPorts(connectPort, tlsPortProperty(), saved.port) { attempted ->
            val now = android.os.SystemClock.elapsedRealtime()
            if (deadline == 0L) deadline = now + 4_000
            val left = (deadline - now + 999) / 1000
            if (left <= 0) null
            else findConnectPort(app, LOOPBACK, timeoutSeconds = left) { it != TCP_PORT && it !in attempted }
        }
        for (port in ports) {
            var authenticated = false
            try {
                Kadb.create(LOOPBACK, port, 2_000, 5_000).use { adb ->
                    check(adb.shell("true").exitCode == 0)
                    authenticated = true
                    if (port != saved.port) saveConnection(app, LOOPBACK, port)
                    return block { command ->
                        val result = adb.shell(command)
                        check(result.exitCode == 0)
                        result.output.trim()
                    }
                }
            } catch (e: Exception) {
                // A failed command may already have changed the limit. Never replay the block.
                if (authenticated) throw e
            }
        }
        error("Paired local wireless debugging unavailable")
    }

    fun savedPairingIsLocal(context: Context): Boolean = savedConnection(context.applicationContext)?.host
        ?.let { host ->
            // Unlike isLocalAddress, an address that cannot be matched to this device's own counts as remote.
            runCatching {
                val address = InetAddress.getByName(host)
                address.isLoopbackAddress || NetworkInterface.getNetworkInterfaces().toList().any { network ->
                    network.inetAddresses.toList().any { it.address.contentEquals(address.address) }
                }
            }.getOrDefault(false)
        } == true

    fun clearCachedApps(context: Context) {
        shell(context, "am kill-all")
    }

    fun shell(context: Context, command: String): String {
        if (PicoFeatures.spacePro() && hasPairedLoopback(context)) {
            return withPairedLoopback(context, null) { it(command) }
        }
        var output = ""
        withSavedPairing(context) { appContext, host, port ->
            loadOrCreateIdentity(appContext)
            Kadb.create(host, port).use { adb ->
                val result = adb.shell(command)
                check(result.exitCode == 0) { result.allOutput.ifBlank { appContext.getString(R.string.adbfix_command_failed, result.exitCode) } }
                output = result.output
            }
            saveConnection(appContext, host, port)
        }
        return output
    }

    private fun withSavedPairing(context: Context, action: (Context, String, Int) -> Unit) {
        val appContext = context.applicationContext
        val saved = savedConnection(appContext)
            ?: error(appContext.getString(R.string.adbfix_no_pairing))
        val cachedPort = saved.port
        if (cachedPort != null) {
            val cachedResult = runCatching { action(appContext, saved.host, cachedPort) }
            if (cachedResult.isSuccess) return
            val discoveredPort = discoverConnectPort(appContext, saved.host, exclude = cachedPort)
            if (discoveredPort != null && discoveredPort != cachedPort) {
                action(appContext, saved.host, discoveredPort)
            } else {
                cachedResult.getOrThrow()
            }
        } else {
            val discoveredPort = discoverConnectPort(appContext, saved.host)
                ?: error(appContext.getString(R.string.adbfix_enter_address))
            action(appContext, saved.host, discoveredPort)
        }
    }
}
