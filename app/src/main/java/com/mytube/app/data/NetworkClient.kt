package com.mytube.app.data

import android.content.Context
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.compression.ContentEncoding
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json
import okhttp3.Cache
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.dnsoverhttps.DnsOverHttps
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request as NpRequest
import org.schabi.newpipe.extractor.downloader.Response as NpResponse
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.Locale
import java.util.concurrent.TimeUnit

object NetworkClient {

    @Volatile
    private var appCacheDir: File? = null

    @Volatile
    private var newPipeInitialized = false

    fun init(context: Context) {
        appCacheDir = context.applicationContext.cacheDir
        initNewPipeIfNeeded()
    }

    fun initNewPipeIfNeeded() {
        if (newPipeInitialized) return
        synchronized(this) {
            if (newPipeInitialized) return
            val loc = Locale.getDefault()
            val lang = loc.language.ifBlank { "en" }
            val country = loc.country.takeIf { it.length == 2 } ?: "US"
            NewPipe.init(
                OkHttpNewPipeDownloader,
                Localization(lang, country),
                ContentCountry(country)
            )
            newPipeInitialized = true
        }
    }

    private val bootstrapClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build()
    }

    private val cloudflareDoh: Dns by lazy {
        DnsOverHttps.Builder()
            .client(bootstrapClient)
            .url("https://1.1.1.1/dns-query".toHttpUrl())
            .bootstrapDnsHosts(
                InetAddress.getByName("1.1.1.1"),
                InetAddress.getByName("1.0.0.1")
            )
            .build()
    }

    private val googleDoh: Dns by lazy {
        DnsOverHttps.Builder()
            .client(bootstrapClient)
            .url("https://8.8.8.8/dns-query".toHttpUrl())
            .bootstrapDnsHosts(
                InetAddress.getByName("8.8.8.8"),
                InetAddress.getByName("8.8.4.4")
            )
            .build()
    }

    val smartDns: Dns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            return try {
                Dns.SYSTEM.lookup(hostname)
            } catch (systemError: UnknownHostException) {
                try {
                    cloudflareDoh.lookup(hostname)
                } catch (_: Exception) {
                    try {
                        googleDoh.lookup(hostname)
                    } catch (_: Exception) {
                        throw systemError
                    }
                }
            }
        }
    }

    val sharedOkHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dns(smartDns)
            .dispatcher(
                Dispatcher().apply {
                    maxRequests = 96
                    maxRequestsPerHost = 24
                }
            )
            .connectionPool(ConnectionPool(16, 5, TimeUnit.MINUTES))
            .retryOnConnectionFailure(true)
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .build()
    }

    val apiOkHttpClient: OkHttpClient by lazy {
        val cacheParent = appCacheDir ?: File(System.getProperty("java.io.tmpdir") ?: ".")
        sharedOkHttpClient.newBuilder()
            .cache(Cache(File(cacheParent, "mytube_http_cache"), 32L * 1024L * 1024L))
            .build()
    }

    val directMediaHttpClient: OkHttpClient by lazy {
        sharedOkHttpClient.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .addInterceptor(DirectMediaRedirectInterceptor)
            .retryOnConnectionFailure(true)
            .build()
    }

    val hlsHttpClient: OkHttpClient by lazy {
        sharedOkHttpClient.newBuilder()
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
    }

    val sharedHttpEngine: HttpClientEngine by lazy {
        OkHttp.create { preconfigured = apiOkHttpClient }
    }

    val sharedJson: Json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
        isLenient = true
    }

    fun createKtorClient(): HttpClient = HttpClient(sharedHttpEngine) {
        install(ContentNegotiation) {
            json(sharedJson)
        }
        install(ContentEncoding) {
            gzip(0.9f)
            deflate(0.8f)
        }
        install(HttpTimeout) {
            requestTimeoutMillis = 28_000
            connectTimeoutMillis = 12_000
            socketTimeoutMillis = 28_000
        }
        expectSuccess = false
    }
}

internal object DirectMediaRedirectInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        var request = chain.request()
        repeat(6) {
            val url = request.url
            if (!isTrustedDirectMediaEndpoint(url)) {
                throw IOException("Direct media redirect is not a trusted HTTPS endpoint")
            }
            val response = chain.proceed(request)
            if (!response.isRedirect) return response
            val target = response.header("Location")?.let(url::resolve) ?: return response
            response.close()
            request = request.newBuilder().url(target).build()
        }
        throw IOException("Direct media exceeded the redirect limit")
    }
}

internal fun isTrustedDirectMediaEndpoint(url: HttpUrl): Boolean =
    url.isHttps && url.port == 443 && url.username.isEmpty() && url.password.isEmpty() &&
        (
            url.host == "googlevideo.com" || url.host.endsWith(".googlevideo.com") ||
                url.host == "youtube.com" || url.host.endsWith(".youtube.com")
            )

internal object OkHttpNewPipeDownloader : Downloader() {
    private const val DEFAULT_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    override fun execute(request: NpRequest): NpResponse {
        val method = request.httpMethod()
        val url = request.url()
        val headers = request.headers()
        val dataToSend = request.dataToSend()

        val contentType = headers["Content-Type"]?.firstOrNull()
            ?: headers["content-type"]?.firstOrNull()

        val requestBody = when {
            dataToSend != null -> dataToSend.toRequestBody(contentType?.toMediaTypeOrNull())
            method.equals("POST", ignoreCase = true) || method.equals("PUT", ignoreCase = true) ->
                ByteArray(0).toRequestBody(null)
            else -> null
        }

        val okBuilder = okhttp3.Request.Builder()
            .url(url)
            .method(method, requestBody)
            .header("User-Agent", DEFAULT_UA)

        for ((name, values) in headers) {
            okBuilder.removeHeader(name)
            for (v in values) {
                okBuilder.addHeader(name, v)
            }
        }

        NetworkClient.sharedOkHttpClient.newCall(okBuilder.build()).execute().use { response ->
            if (response.code == 429) {
                throw ReCaptchaException("reCaptcha Challenge requested", url)
            }
            val bodyString = response.body?.string()
            val latestUrl = response.request.url.toString()
            return NpResponse(
                response.code,
                response.message,
                response.headers.toMultimap(),
                bodyString,
                latestUrl
            )
        }
    }
}
