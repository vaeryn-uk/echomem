package com.vaeryn.nomem.network

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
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
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.security.KeyStore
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

sealed interface ConnState {
    // Start state on boot.
    object Initial : ConnState

    // When actively seeking DNS resolution to know where to connect to.
    object Discovering : ConnState

    // For new servers, pending the user to ok the connection.
    object AwaitingApproval : ConnState

    // Once approval for a new server is given, we then verify the connection
    // for future calls.
    object Verifying : ConnState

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

    fun unpair() {
        loopJob?.cancel()
        lastDiscovered = null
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
                            val (endpoint, cert) = discoverUntil(deadline) ?: Pair(null, null)

                            if (endpoint != null) {
                                lastDiscovered = endpoint
                            }

                            if (lastDiscovered != null && hasStoredCA()) {
                                _setState(ConnState.Verifying)
                            } else if (cert != null) {
                                persistCA(cert.pem)
                                // TODO: Code verification etc.
                                _setState(ConnState.AwaitingApproval)
                            } else  {
                                _setState(ConnState.Offline)
                            }
                        } catch (e: DiscoveryException) {
                            Log.e("nomem.ConnectionManager", "Discovery failed: ${e.message}")
                            _setState(ConnState.Offline)
                            delay(cfg.discoveryErrorDelay)
                        }
                    }

                    ConnState.AwaitingApproval -> {
                        pairingApproval = CompletableDeferred<Boolean>()
                        val ok = runCatching { pairingApproval!!.await() }.getOrDefault(false)
                        pairingApproval = null
                        if (ok) {
                            _setState(ConnState.Verifying)
                        } else {
                            _setState(ConnState.Discovering)
                        }
                    }

                    ConnState.Verifying -> {
                        val ok = lastDiscovered?.let { healthCheck(it) } ?: false
                        if (ok) {
                            _setState(ConnState.Connected)
                        } else {
                            _setState(ConnState.Discovering)
                        }
                    }

                    ConnState.Connected -> {
                        val ok = healthCheck(lastDiscovered!!)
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

    private var lastDiscovered: ResolvedEndpoint? = null

    fun baseUrl(): String? = lastDiscovered?.let { "https://${it.host}:${it.port}" }

    fun httpClient(): OkHttpClient? {
        val pem = loadCA() ?: return null
        return safeHttpsClient(pem)
    }

    private val KEY_CA = "trusted_ca_pem"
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

    private fun persistCA(pem: String) {
        prefs.edit { putString(KEY_CA, pem) }
    }

    private fun loadCA(): String? = prefs.getString(KEY_CA, null)

    private fun hasStoredCA(): Boolean = loadCA() != null

    private fun clearCA() {
        prefs.edit { remove(KEY_CA) }
    }

    // ---- placeholders (implement in your app) ----
    private data class ResolvedEndpoint(val host: String, val port: Int, val timeMillis: Long)

    private fun hasNetwork(): Boolean {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ||
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    data class CertResponse(val pem: String)

    private fun fetchCaCertificate(endpoint: ResolvedEndpoint, requestCode: Boolean = false): CertResponse? {
        val url = "https://${endpoint.host}:${endpoint.port}/ca.pem?request_code=" + if (requestCode) "true" else "false"
        val req = Request.Builder().url(url).get().build()

        return try {
            unsafeCertHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string() ?: return null
                if ("-----BEGIN CERTIFICATE-----" in body) CertResponse(body) else null
            }
        } catch (_: Exception) {
            null
        }
    }

    class DiscoveryException(message: String) : Exception(message)

    private suspend fun discoverUntil(deadlineMillis: Long): Pair<ResolvedEndpoint, CertResponse>? = withContext(Dispatchers.IO) {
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
                if (svc.name != MDNS_SERVICE_NAME) continue

                // pick IPv4 if present, else any
                val addr = svc.inet4Addresses.firstOrNull() ?: svc.inetAddresses.firstOrNull()
                if (addr == null || addr.hostAddress == null) {
                    continue
                }

                val resolved = ResolvedEndpoint(addr.hostAddress!!, svc.port, now())
                val cert = fetchCaCertificate(resolved, !hasStoredCA())

                if (cert == null) {
                    Log.w("nomem.ConnectionManager", "Resolved mDNS service $resolved but no certificate was available")
                    continue
                }

                return@withContext Pair(resolved, cert)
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