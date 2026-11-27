package com.example.preciseclicker.core

import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

object TimeSyncEngine {

    fun nowSyncedMs(): Long =
        System.currentTimeMillis() + RushController.state.value.clockOffsetMs

    suspend fun syncViaHttpDate(
        urls: List<String> = listOf(
            "https://www.baidu.com",
            "https://www.taobao.com",
            "https://www.jd.com"
        )
    ): Result<Long> = withContext(Dispatchers.IO) {
        runCatching {
            var lastError: Throwable? = null
            for (urlStr in urls) {
                try {
                    val t0 = System.currentTimeMillis()
                    val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                        requestMethod = "HEAD"
                        connectTimeout = 2000
                        readTimeout = 2000
                        instanceFollowRedirects = false
                    }
                    conn.connect()
                    val t1 = System.currentTimeMillis()
                    val dateHeader = conn.getHeaderField("Date")
                    conn.disconnect()

                    if (!dateHeader.isNullOrBlank()) {
                        val parser = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss z", Locale.ENGLISH).apply {
                            timeZone = TimeZone.getTimeZone("GMT")
                        }
                        val serverDateMs = parser.parse(dateHeader)?.time
                        if (serverDateMs != null) {
                            val estimatedServerNow = serverDateMs + ((t1 - t0) / 2)
                            val offset = estimatedServerNow - t1
                            RushController.update {
                                it.copy(
                                    clockOffsetMs = offset,
                                    statusText = "已校时 (${offset}ms)"
                                )
                            }
                            return@runCatching offset
                        }
                    }
                } catch (e: Throwable) {
                    lastError = e
                }
            }
            throw lastError ?: IllegalStateException("所有校时地址均未返回有效 Date 头")
        }
    }

    fun awaitTrigger(targetEpochMs: Long, leadTimeMs: Long, isActive: () -> Boolean) {
        val triggerAt = targetEpochMs + leadTimeMs
        while (isActive()) {
            val diff = triggerAt - nowSyncedMs()
            if (diff <= 0L) return

            when {
                diff > 60L -> SystemClock.sleep((diff - 25L).coerceAtMost(500L))
                diff > 3L -> SystemClock.sleep(1L)
                else -> Thread.onSpinWait()
            }
        }
    }
}
