package com.vaeryn.nomem.network

import android.content.Context
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import java.security.cert.CertificateFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Utility for trusting the server's dynamically generated CA certificate.
 */
object ServerTrust {
    private const val CA_FILENAME = "nomem-ca.pem"

    private fun caFile(context: Context): File = File(context.filesDir, CA_FILENAME)

    private fun fetchCa(baseUrl: String, dest: File) {
        val trustAll = arrayOf<TrustManager>(object : X509TrustManager {
            override fun getAcceptedIssuers() = arrayOf<java.security.cert.X509Certificate>()
            override fun checkClientTrusted(chain: Array<java.security.cert.X509Certificate>, authType: String) {}
            override fun checkServerTrusted(chain: Array<java.security.cert.X509Certificate>, authType: String) {}
        })
        val ssl = SSLContext.getInstance("TLS").apply { init(null, trustAll, SecureRandom()) }
        val client = OkHttpClient.Builder()
            .sslSocketFactory(ssl.socketFactory, trustAll[0] as X509TrustManager)
            .hostnameVerifier { _, _ -> true }
            .build()
        val req = Request.Builder().url("${baseUrl.trimEnd('/')}/ca.pem").build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw java.io.IOException("Unexpected code $resp")
            dest.outputStream().use { out -> resp.body!!.byteStream().copyTo(out) }
        }
    }

    fun getHttpClient(context: Context, baseUrl: String): OkHttpClient {
        val caFile = caFile(context)
        if (!caFile.exists()) {
            fetchCa(baseUrl, caFile)
        }
        val cf = CertificateFactory.getInstance("X.509")
        val ca = caFile.inputStream().use { cf.generateCertificate(it) }
        val keyStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setCertificateEntry("ca", ca)
        }
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
            init(keyStore)
        }
        val trustManager = tmf.trustManagers[0] as X509TrustManager
        val sslContext = SSLContext.getInstance("TLS").apply {
            init(null, arrayOf<TrustManager>(trustManager), null)
        }
        return OkHttpClient.Builder()
            .sslSocketFactory(sslContext.socketFactory, trustManager)
            .build()
    }
}
