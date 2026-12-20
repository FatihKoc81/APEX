package com.apex.app

import java.io.IOException
import java.net.SocketTimeoutException
import java.io.InterruptedIOException
import okhttp3.Interceptor
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

/**
 * Render önce, olmazsa Cloudflare (owner 2026-12-20: "Render hakkı bitince Cloudflare geçsin, yenilenince tekrar Render").
 * Every APEX API call goes to Render first. When Render can't be reached or answers with its own platform error
 * (suspended for the monthly quota, 502/503/504 without the app's JSON), the same request is sent to the Cloudflare
 * yedek Worker (cloudflare/yedek), which accepts the same device token. Render is tried again after a few minutes,
 * so once its quota renews the app is back on Render by itself.
 */
object ServerFallback {
    private val primary = BuildConfig.API_BASE_URL.trimEnd('/')
    private val backup = BuildConfig.API_FALLBACK_URL.trimEnd('/')
    private const val RETRY_PRIMARY_MS = 5 * 60_000L
    @Volatile private var primaryDownUntil = 0L
    /** True while the last answer came from the Cloudflare yedek server. */
    @Volatile var usingBackup = false
        private set

    internal fun renderDown(code: Int, routing: String?, contentType: String?): Boolean = when (code) {
        502, 504 -> true
        503 -> routing != null || contentType?.contains("json", ignoreCase = true) != true
        404 -> routing != null
        else -> false
    }

    val interceptor = Interceptor { chain ->
        val req = chain.request()
        val url = req.url.toString()
        if (backup.isEmpty() || backup == primary || !url.startsWith(primary)) return@Interceptor chain.proceed(req)
        val backupReq = req.newBuilder().url(backup + url.substring(primary.length)).build()
        // A 401 from the yedek server must not wipe the device token (the app re-enrolls on 401): it means the yedek
        // server doesn't know Render's signing secret yet, so it is answered as "yedek not ready" instead.
        fun toBackup(): Response {
            val r = chain.proceed(backupReq)
            usingBackup = true
            if (r.code != 401 || req.url.encodedPath.startsWith("/auth/enroll")) return r
            r.close()
            return r.newBuilder().code(503).message("Service Unavailable")
                .body("{\"error\":\"Yedek sunucu cihaz anahtarını henüz tanımıyor\",\"code\":\"fallback_auth\"}".toResponseBody(JSON_TYPE))
                .build()
        }

        if (System.currentTimeMillis() < primaryDownUntil) {
            return@Interceptor try { toBackup() } catch (e: IOException) {
                if (chain.call().isCanceled()) throw e
                chain.proceed(req).also { usingBackup = false }
            }
        }
        val resp: Response = try {
            chain.proceed(req)
        } catch (e: IOException) {
            if (chain.call().isCanceled() || (e is InterruptedIOException && e !is SocketTimeoutException)) throw e
            primaryDownUntil = System.currentTimeMillis() + RETRY_PRIMARY_MS
            return@Interceptor try { toBackup() } catch (e2: IOException) { e.addSuppressed(e2); throw e }
        }
        if (renderDown(resp.code, resp.header("x-render-routing"), resp.header("content-type"))) {
            primaryDownUntil = System.currentTimeMillis() + RETRY_PRIMARY_MS
            resp.close()
            return@Interceptor toBackup()
        }
        usingBackup = false
        resp
    }
}
