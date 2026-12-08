package com.ruizlenato.karabau.data.remote

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.io.IOException
import java.util.concurrent.TimeUnit

object RetrofitClient {
    private const val TIMEOUT = 30L
    // Serveur éteint ou injoignable : on abandonne vite pour afficher la copie locale au lieu de faire attendre 30 s.
    private const val CONNECT_TIMEOUT = 10L
    private const val ENABLE_LOGGING = false

    private data class CacheKey(
        val baseUrl: String,
        val customHeaders: Map<String, String>
    )

    @Volatile
    private var cachedKey: CacheKey? = null
    @Volatile
    private var cachedService: KarabauApiService? = null
    private val lock = Any()

    fun getOrCreate(baseUrl: String, customHeaders: Map<String, String> = emptyMap()): KarabauApiService {
        val key = CacheKey(baseUrl, customHeaders)
        cachedService?.let { service ->
            if (cachedKey == key) return service
        }
        synchronized(lock) {
            cachedService?.let { service ->
                if (cachedKey == key) return service
            }
            val service = createNew(baseUrl, customHeaders)
            cachedKey = key
            cachedService = service
            return service
        }
    }

    private fun createNew(baseUrl: String, customHeaders: Map<String, String>): KarabauApiService {
        val loggingInterceptor = HttpLoggingInterceptor().apply {
            level = if (ENABLE_LOGGING) {
                HttpLoggingInterceptor.Level.BODY
            } else {
                HttpLoggingInterceptor.Level.NONE
            }
        }

        val serverUrl = baseUrl.ensureTrailingSlash().toHttpUrl()
        val client = OkHttpClient.Builder()
            .addNetworkInterceptor { chain ->
                // Recheck each redirect before sending custom authentication headers or request data.
                val target = chain.request().url
                if (target.scheme != serverUrl.scheme || target.host != serverUrl.host || target.port != serverUrl.port) {
                    throw IOException("API request redirected outside the configured server")
                }
                chain.proceed(chain.request())
            }
            .addInterceptor(loggingInterceptor)
            .addInterceptor { chain ->
                val request = chain.request().newBuilder()
                    .apply {
                        header("Content-Type", "application/json")
                        customHeaders.forEach { (key, value) ->
                            header(key, value)
                        }
                    }
                    .build()
                chain.proceed(request)
            }
            .connectTimeout(CONNECT_TIMEOUT, TimeUnit.SECONDS)
            .readTimeout(TIMEOUT, TimeUnit.SECONDS)
            .writeTimeout(TIMEOUT, TimeUnit.SECONDS)
            .build()

        val retrofit = Retrofit.Builder()
            .baseUrl(serverUrl)
            .client(client)
            .addConverterFactory(GsonConverterFactory.create())
            .build()

        return retrofit.create(KarabauApiService::class.java)
    }

    private fun String.ensureTrailingSlash(): String {
        return if (endsWith("/")) this else "$this/"
    }
}
