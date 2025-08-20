package com.vaeryn.nomem.network

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.DurationUnit
import androidx.core.content.edit
import com.vaeryn.nomem.network.ConnectionManager.CertResponse
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.jmdns.JmDNS
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import kotlin.time.toJavaDuration

data class ResolvedEndpoint(val host: String, val port: Int, val timeMillis: Long)

data class DiscoveryResponse(val endpoint: ResolvedEndpoint, val cert : CertResponse)

sealed interface ConnState {
    // Start state on boot.
    object Initial : ConnState

    // When actively seeking DNS resolution to know where to connect to.
    object Discovering : ConnState

    // For new servers, pending the user to ok the connection.
    data class AwaitingApproval(
        val discovery : DiscoveryResponse,
        val isFirst : Boolean,
        val userCode: String,
    ) : ConnState

    // Once approval for a new server is given, we then verify the connection
    // for future calls.
    data class Verifying(
        val discovery : DiscoveryResponse
    ) : ConnState

    // We're actively connected to the server.
    object Connected : ConnState

    // When we cannot connect (we lightly poll to try and get back connectivity).
    object Offline : ConnState
}

class ConnectionManager(
    private val appContext: Context,
    private val prefs: SharedPreferences,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val cfg: Config = Config()
) : AutoCloseable {

    data class Config(
        val healthInterval: Duration = 10.seconds,
        val discoverWindow: Duration = 5.seconds,
        val caCertTimeout: Duration = 2.seconds,
        val httpConnectTimeout: Duration = 2.seconds,
        val healthCheckTimeout: Duration = 2.seconds,
        // How long to wait if there is an error in the discovery machinery (rather than simply a failed discovery).
        val discoveryErrorDelay: Duration = 5.seconds,
    )

    private val _state = MutableStateFlow<ConnState>(ConnState.Initial)
    val state: StateFlow<ConnState> = _state.asStateFlow()

    private var loopJob: Job? = null

    // minimal external triggers (keep API small)
    fun start() {
        if (loopJob?.isActive == true) return
        loopJob = scope.launch {
            _setState(ConnState.Initial)
            loop()
        }
    }

    fun approvePairing() {
        pairingApproval?.complete(true)
    }

    fun rejectPairing() {
        pairingApproval?.complete(false)
    }

    fun hasEverPaired(): Boolean {
        return prefs.getString(BOUND_SERVER_ID, null) != null && hasStoredCA()
    }

    fun getServerName(): String? {
        return prefs.getString(BOUND_SERVER_NAME, null)
    }

    fun unpair() {
        loopJob?.cancel()
        lastValidConnection = null
        pairingApproval?.cancel()
        clearCA()

        loopJob = scope.launch {
            _setState(ConnState.Initial)
            loop()
        }
    }

    override fun close() {
        scope.cancel()
    }

    // ---- internal loop & signals ----
    private var pairingApproval: CompletableDeferred<Boolean>? = null

    private fun _setState(state : ConnState): Unit {
        val old = _state.value
        _state.value = state
        Log.i("nomem.ConnectionManager", "State transition from $old to $state")
    }


    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun loop() {
        try {
            while (true) {
                when (_state.value) {
                    ConnState.Initial -> {
                        if (!hasNetwork()) {
                            _setState(ConnState.Offline);
                            continue
                        }

                        _setState(ConnState.Discovering)
                    }

                    ConnState.Offline -> {
                        delay(1.seconds)

                        if (hasNetwork()) {
                            _setState(ConnState.Discovering)
                        }
                    }

                    ConnState.Discovering -> {
                        val deadline = now() + cfg.discoverWindow.toLong(DurationUnit.MILLISECONDS)
                        try {
                            val discovery = discoverUntil(deadline)

                            if (discovery != null) {
                                if (discovery.cert.userCode == null) {
                                    _setState(ConnState.Verifying(discovery))
                                } else {
                                    _setState(ConnState.AwaitingApproval(
                                        discovery,
                                        !hasEverPaired(),
                                        discovery.cert.userCode
                                    ))
                                }
                            } else  {
                                _setState(ConnState.Offline)
                            }
                        } catch (e: DiscoveryException) {
                            Log.e("nomem.ConnectionManager", "Discovery failed: ${e.message}")
                            _setState(ConnState.Offline)
                            delay(cfg.discoveryErrorDelay)
                        }
                    }

                    is ConnState.AwaitingApproval -> {
                        pairingApproval = CompletableDeferred()
                        val ok = runCatching { pairingApproval!!.await() }.getOrDefault(false)
                        pairingApproval = null

                        // TODO: Code display/verification etc.

                        if (ok) {
                            val discovered = (_state.value as ConnState.AwaitingApproval).discovery

                            // Store what the user has accepted immediately.
                            // Especially the server ID, which is immutable per install.
                            prefs.edit {
                                putString(KEY_CA, discovered.cert.pem)
                                putString(BOUND_SERVER_ID, discovered.cert.serverId)
                                putString(BOUND_SERVER_NAME, discovered.cert.serverName)
                            }

                            _setState(ConnState.Verifying(discovered))
                        } else {
                            _setState(ConnState.Discovering)
                        }
                    }

                    is ConnState.Verifying -> {
                        val discovered = (_state.value as ConnState.Verifying).discovery

                        if (healthCheck(discovered.endpoint)) {
                            lastValidConnection = discovered
                            _setState(ConnState.Connected)
                        } else {
                            _setState(ConnState.Discovering)
                        }
                    }

                    ConnState.Connected -> {
                        val ok = healthCheck(lastValidConnection?.endpoint!!)
                        if (!ok) {
                            _setState(ConnState.Discovering)
                        } else {
                            delay(cfg.healthInterval)
                        }
                    }
                }
            }
        } catch (ce: CancellationException) {
            // normal shutdown
        }
    }

    private var lastValidConnection: DiscoveryResponse? = null

    fun baseUrl(): String? = lastValidConnection?.let { "https://${it.endpoint.host}:${it.endpoint.port}" }

    fun httpClient(): OkHttpClient? {
        val pem = loadCA() ?: return null
        return safeHttpsClient(pem)
    }

    fun httpRequest(path: String): Request.Builder {
        val base = baseUrl()
        if (base == null) {
            throw RuntimeException("Cannot generate a URL as we have no connection details")
        }
        return Request.Builder().url(base.removeSuffix("/") + "/" + path.removePrefix("/"))
    }

    private val KEY_CA = "trusted_ca_pem"
    private val BOUND_SERVER_ID = "bound_server_id"
    private val BOUND_SERVER_NAME = "bound_server_name"
    private val CERT_ALT_NAME_PATTERN = "^urn:nomem:server:(.+)$".toRegex()
    private val MDNS_SERVICE_TYPE = "_http._tcp.local."
    private val MDNS_SERVICE_NAME = "nomem"

    private val unsafeCertHttpClient: OkHttpClient by lazy {
        // Trust-all TM (bootstrap ONLY)
        val trustAll = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val ssl = SSLContext.getInstance("TLS").apply {
            init(null, arrayOf<TrustManager>(trustAll), SecureRandom())
        }

        OkHttpClient.Builder()
            .sslSocketFactory(ssl.socketFactory, trustAll)
            .followRedirects(false)
            .hostnameVerifier { _, _ -> true }     // disable host verification (bootstrap ONLY)
            .connectTimeout(cfg.httpConnectTimeout.toJavaDuration())
            .readTimeout(cfg.caCertTimeout.toJavaDuration())
            .build()
    }

    private fun loadCA(): String? = prefs.getString(KEY_CA, null)

    private fun loadX509FromPem(pem: String?): X509Certificate? {
        if (pem == null) {
            return null
        }

        val der = Base64.decode(
            pem.substringAfter("-----BEGIN CERTIFICATE-----")
                .substringBefore("-----END CERTIFICATE-----")
                .replace("\\s+".toRegex(), ""),
            Base64.DEFAULT
        )

        val cf = CertificateFactory.getInstance("X.509")

        try {
            return cf.generateCertificate(ByteArrayInputStream(der)) as X509Certificate
        } catch (_: Exception) {
            return null
        }
    }

    private fun x509Fingerprint(cert : X509Certificate?): String? {
        if (cert == null) {
            return null
        }

        val md = MessageDigest.getInstance("SHA-256")
        val dig = md.digest(cert.encoded)
        return dig.joinToString("") { "%02x".format(it) }
    }

    private fun hasStoredCA(): Boolean = loadCA() != null

    private fun clearCA() {
        prefs.edit { remove(KEY_CA) }
    }

    fun hasNetwork(): Boolean {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ||
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    data class CertResponse(
        val pem: String,
        val serverId: String,
        val serverName: String,
        val userCode: String? // Only set for new certs.
    )

    // RFC 4648 Base32 (A–Z, 2–7), no padding
    private fun base32NoPad(data: ByteArray): String {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567".toCharArray()
        var bits = 0
        var value = 0
        val out = StringBuilder((data.size * 8 + 4) / 5)
        for (b in data) {
            value = (value shl 8) or (b.toInt() and 0xFF)
            bits += 8
            while (bits >= 5) {
                out.append(alphabet[(value shr (bits - 5)) and 0x1F])
                bits -= 5
            }
        }
        if (bits > 0) {
            out.append(alphabet[(value shl (5 - bits)) and 0x1F])
        }
        return out.toString()
    }

    private fun deriveUserCode(cert: X509Certificate, nonce: String, serverId: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(cert.encoded) // DER bytes
        md.update(nonce.toByteArray(StandardCharsets.US_ASCII))
        md.update(serverId.toByteArray(StandardCharsets.US_ASCII))
        val digest = md.digest()

        // First 7 bytes, then keep only the top 2 bits of the last byte (50-bit truncation)
        val trunc = digest.copyOfRange(0, 7)
        trunc[6] = (trunc[6].toInt() and 0xC0).toByte()

        val b32 = base32NoPad(trunc)           // length will be 12 for 7 bytes

        return b32.chunked(4).take(3).joinToString("-")  // "XXXX-XXXX-XXXX"
    }

    private fun fetchCaCertificate(endpoint: ResolvedEndpoint): DiscoveryResponse? {
        val existingCAFingerprint = x509Fingerprint(loadX509FromPem(loadCA()))

        val url = "https://${endpoint.host}:${endpoint.port}/ca.pem?existing=" + (existingCAFingerprint ?: "")
        val req = Request.Builder().url(url).get().build()

        return try {
            unsafeCertHttpClient.newCall(req).execute().use { resp ->

                if (!resp.isSuccessful) return null
                val body = resp.body ?: return null
                val bodyStr = body.string()

                val cert = loadX509FromPem(bodyStr)
                if (cert == null) {
                    return null
                }

                var serverId : String? = null

                for (entry in cert.subjectAlternativeNames ?: emptyList()) {
                    if ((entry[0] as Number).toInt() == 6) { // uri alternate names
                        if (entry[1] is String) {
                            val match = CERT_ALT_NAME_PATTERN.find(entry[1] as String)
                            serverId = match?.groupValues[1]
                            break
                        }
                    }
                }

                if (serverId == null) {
                    Log.w("nomem.ConnectionManager", "No server ID found in server certificate")
                    return null
                }

                val serverName = cert.subjectX500Principal.name
                if (!serverName.startsWith("CN=") || !serverName.endsWith(".nomem.local")) {
                    Log.w("nomem.ConnectionManager", "Server certificate contains invalid subject name: $serverName")
                    return null
                }

                val isNew = x509Fingerprint(cert) != existingCAFingerprint

                val nonce = resp.headers.get("X-CA-Nonce")

                if (isNew && nonce == null) {
                    Log.w(
                        "nomem.ConnectionManager",
                        "A new server certificate was provided, but we did not receive a nonce"
                    )
                    return null
                }

                return DiscoveryResponse(
                    endpoint,
                    CertResponse(
                        bodyStr,
                        serverId,
                        cert.subjectX500Principal.name
                            .removePrefix("CN=")
                            .removeSuffix(".nomem.local"),
                        if (nonce != null) deriveUserCode(cert, nonce, serverId) else null
                    )
                )
            }
        } catch (e: Exception) {
            Log.e("nomem.ConnectionManager", "Exception whilst fetching CA certificate", e)
            null
        }
    }

    class DiscoveryException(message: String) : Exception(message)

    private suspend fun discoverUntil(deadlineMillis: Long): DiscoveryResponse? = withContext(Dispatchers.IO) {
        val remaining = (deadlineMillis - System.currentTimeMillis()).coerceAtLeast(0)
        if (remaining == 0L) {
            throw DiscoveryException("a deadline of 0 was given to discoverUntil")
        }

        // Acquire multicast so mDNS packets are delivered on Android Wi-Fi
        val wifi = appContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val mlock = wifi.createMulticastLock("jmdns-lock").apply {
            setReferenceCounted(false)
            acquire()
        }

        // Bind JmDNS to a concrete site-local IPv4 (more reliable than wildcard)
        val bindAddr = pickSiteLocalIPv4() ?: run {
            mlock.safeRelease()
            throw DiscoveryException("could not resolve a local IPv4")
        }

        val jmdns = JmDNS.create(bindAddr)
        try {
            // Blocking query; waits up to 'remaining' ms and returns whatever it saw.
            val services = jmdns.list(MDNS_SERVICE_TYPE, remaining)

            for (svc in services) {
                if (!svc.name.endsWith(".$MDNS_SERVICE_NAME")) continue

                // pick IPv4 if present, else any
                val addr = svc.inet4Addresses.firstOrNull() ?: svc.inetAddresses.firstOrNull()
                if (addr == null || addr.hostAddress == null) {
                    continue
                }

                val resolved = ResolvedEndpoint(addr.hostAddress!!, svc.port, now())
                val discovery = fetchCaCertificate(resolved)

                if (discovery == null) {
                    Log.w(
                        "nomem.ConnectionManager",
                        "Resolved mDNS service $resolved but no certificate was available",
                    )
                    continue
                }

                // Check the server cert is generated for the server we're bound to (if any).
                val existingId = prefs.getString(BOUND_SERVER_ID, null)
                if (existingId != null && discovery.cert.serverId != existingId) {
                    Log.w(
                        "nomem.ConnectionManager",
                        "Received cert for server ${discovery.cert.serverId} vs bound server $existingId. Ignoring",
                    )
                    continue
                }

                return@withContext discovery
            }

            // none matched
            return@withContext null
        } finally {
            runCatching { jmdns.close() }
            mlock.safeRelease()
        }
    }

    private fun pickSiteLocalIPv4(): InetAddress? {
        val ifaces = NetworkInterface.getNetworkInterfaces() ?: return null
        for (ni in ifaces.asSequence()) {
            if (!ni.isUp || ni.isLoopback) continue
            for (addr in ni.inetAddresses.asSequence()) {
                if (addr is Inet4Address && addr.isSiteLocalAddress && !addr.isLoopbackAddress) {
                    return addr
                }
            }
        }
        return null
    }

    private fun WifiManager.MulticastLock.safeRelease() {
        try { if (isHeld) release() } catch (_: Throwable) {}
    }

    private fun healthCheck(ep: ResolvedEndpoint): Boolean {
        val pem = loadCA() ?: return false
        val client = safeHttpsClient(pem)

        val url = "https://${ep.host}:${ep.port}/status"
        val req = Request.Builder().url(url).get().build()

        return try {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return false
                // Optional: check body content if your API returns something specific
                // val body = resp.body?.string()
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    @Volatile private var cachedPem: String? = null
    @Volatile private var cachedClient: OkHttpClient? = null

    private fun safeHttpsClient(pem: String): OkHttpClient {
        val existing = cachedClient
        if (existing != null && cachedPem == pem) return existing

        val cf = CertificateFactory.getInstance("X.509")
        val caCert = cf.generateCertificate(pem.byteInputStream()) as X509Certificate

        val ks = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setCertificateEntry("ca", caCert)
        }

        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
            init(ks)
        }
        val trustManager = tmf.trustManagers.filterIsInstance<X509TrustManager>().single()

        val sslContext = SSLContext.getInstance("TLS").apply {
            init(null, arrayOf<TrustManager>(trustManager), null)
        }

        val client = OkHttpClient.Builder()
            .sslSocketFactory(sslContext.socketFactory, trustManager)
            .hostnameVerifier { host, session ->
                // Keep normal hostname/IP verification.
                // If you connect by IP, ensure the IP is in the cert SANs.
                HttpsURLConnection.getDefaultHostnameVerifier().verify(host, session)
            }
            .connectTimeout(cfg.httpConnectTimeout.toJavaDuration())
            .readTimeout(cfg.httpConnectTimeout.toJavaDuration())
            .build()

        cachedPem = pem
        cachedClient = client
        return client
    }

    private fun now(): Long = System.currentTimeMillis()
}