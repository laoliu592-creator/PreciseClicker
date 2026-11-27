package com.example.preciseclicker.core

import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs

object TimeSyncEngine {

    private data class Sample(val offsetMs: Long, val rttMs: Long)

    @Volatile
    private var anchorElapsedMs: Long = 0L

    @Volatile
    private var anchorSyncedMs: Long = 0L

    fun nowSyncedMs(): Long {
        val elapsed = SystemClock.elapsedRealtime()
        if (anchorElapsedMs > 0L) {
            return anchorSyncedMs + (elapsed - anchorElapsedMs)
        }
        return System.currentTimeMillis() + RushController.state.value.clockOffsetMs
    }

    private fun updateAnchor(offsetMs: Long, status: String) {
        val nowWall = System.currentTimeMillis()
        val nowElapsed = SystemClock.elapsedRealtime()
        anchorElapsedMs = nowElapsed
        anchorSyncedMs = nowWall + offsetMs
        RushController.update {
            it.copy(
                clockOffsetMs = offsetMs,
                statusText = status
            )
        }
    }

    suspend fun syncTime(
        ntpHosts: List<String> = listOf(
            "ntp.aliyun.com",
            "ntp1.aliyun.com",
            "time1.cloud.tencent.com",
            "time2.cloud.tencent.com"
        ),
        httpUrls: List<String> = listOf(
            "https://www.baidu.com",
            "https://www.taobao.com",
            "https://www.jd.com"
        )
    ): Result<Long> = withContext(Dispatchers.IO) {
        runCatching {
            val ntpSamples = queryNtpConcurrent(ntpHosts, rounds = 2, timeoutMs = 1000)
            val bestSample = pickBestSample(ntpSamples)
            if (bestSample != null) {
                updateAnchor(
                    offsetMs = bestSample.offsetMs,
                    status = "NTP已校时 (${bestSample.offsetMs}ms / RTT ${bestSample.rttMs}ms)"
                )
                return@runCatching bestSample.offsetMs
            }

            val httpSamples = queryHttpDateConcurrent(httpUrls, rounds = 2, timeoutMs = 1200)
            val fallbackSample = pickBestSample(httpSamples)
            if (fallbackSample != null) {
                updateAnchor(
                    offsetMs = fallbackSample.offsetMs,
                    status = "HTTP兜底已校时 (${fallbackSample.offsetMs}ms / RTT ${fallbackSample.rttMs}ms)"
                )
                return@runCatching fallbackSample.offsetMs
            }

            throw IllegalStateException("NTP 与 HTTP 校时均失败")
        }
    }

    suspend fun syncViaHttpDate(
        urls: List<String> = listOf(
            "https://www.baidu.com",
            "https://www.taobao.com",
            "https://www.jd.com"
        )
    ): Result<Long> = syncTime(httpUrls = urls)

    private suspend fun queryNtpConcurrent(
        hosts: List<String>,
        rounds: Int,
        timeoutMs: Int
    ): List<Sample> = withContext(Dispatchers.IO) {
        hosts.map { host ->
            async {
                val list = mutableListOf<Sample>()
                repeat(rounds) { idx ->
                    probeNtpOnce(host, timeoutMs)?.let { list.add(it) }
                    if (idx < rounds - 1) SystemClock.sleep(50L)
                }
                list
            }
        }.awaitAll().flatten()
    }

    private fun probeNtpOnce(host: String, timeoutMs: Int): Sample? {
        return try {
            DatagramSocket().use { socket ->
                socket.soTimeout = timeoutMs
                val address = InetAddress.getByName(host)

                val request = ByteArray(48)
                request[0] = 0x1B

                val t0Wall = System.currentTimeMillis()
                val t0Elapsed = SystemClock.elapsedRealtime()
                val sendPacket = DatagramPacket(request, request.size, address, 123)
                socket.send(sendPacket)

                val response = ByteArray(48)
                val recvPacket = DatagramPacket(response, response.size)
                socket.receive(recvPacket)
                val t1Elapsed = SystemClock.elapsedRealtime()

                val rtt = (t1Elapsed - t0Elapsed).coerceAtLeast(1L)
                val transmitMs = extractNtpTimestampMs(response, offset = 40) ?: return null
                val estimatedServerNow = transmitMs + (rtt / 2L)
                val estimatedClientNow = t0Wall + rtt
                Sample(offsetMs = estimatedServerNow - estimatedClientNow, rttMs = rtt)
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun extractNtpTimestampMs(buf: ByteArray, offset: Int): Long? {
        if (buf.size < offset + 8) return null
        var seconds = 0L
        var fraction = 0L
        for (i in 0 until 4) {
            seconds = (seconds shl 8) or (buf[offset + i].toLong() and 0xFFL)
        }
        for (i in 4 until 8) {
            fraction = (fraction shl 8) or (buf[offset + i].toLong() and 0xFFL)
        }
        if (seconds == 0L) return null
        val ntpEpochSeconds = 2208988800L
        val unixSeconds = seconds - ntpEpochSeconds
        val millisFromFraction = (fraction * 1000L) ushr 32
        return unixSeconds * 1000L + millisFromFraction
    }

    private suspend fun queryHttpDateConcurrent(
        urls: List<String>,
        rounds: Int,
        timeoutMs: Int
    ): List<Sample> = withContext(Dispatchers.IO) {
        val parser = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss z", Locale.ENGLISH).apply {
            timeZone = TimeZone.getTimeZone("GMT")
        }
        urls.map { urlStr ->
            async {
                val list = mutableListOf<Sample>()
                repeat(rounds) { idx ->
                    probeHttpDateOnce(urlStr, timeoutMs, parser)?.let { list.add(it) }
                    if (idx < rounds - 1) SystemClock.sleep(50L)
                }
                list
            }
        }.awaitAll().flatten()
    }

    private fun probeHttpDateOnce(
        urlStr: String,
        timeoutMs: Int,
        parser: SimpleDateFormat
    ): Sample? {
        return try {
            val t0Wall = System.currentTimeMillis()
            val t0Elapsed = SystemClock.elapsedRealtime()
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "HEAD"
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                instanceFollowRedirects = false
            }
            conn.connect()
            val t1Elapsed = SystemClock.elapsedRealtime()
            val dateHeader = conn.getHeaderField("Date")
            conn.disconnect()

            if (dateHeader.isNullOrBlank()) return null
            val serverDateMs = synchronized(parser) { parser.parse(dateHeader)?.time } ?: return null
            val rtt = (t1Elapsed - t0Elapsed).coerceAtLeast(1L)
            val estimatedServerNow = serverDateMs + (rtt / 2L)
            val estimatedClientNow = t0Wall + rtt
            Sample(offsetMs = estimatedServerNow - estimatedClientNow, rttMs = rtt)
        } catch (_: Throwable) {
            null
        }
    }

    private fun pickBestSample(samples: List<Sample>): Sample? {
        if (samples.isEmpty()) return null
        val sortedByRtt = samples.sortedBy { it.rttMs }
        val topCandidates = sortedByRtt.take(3.coerceAtMost(sortedByRtt.size))
        val medianOffset = topCandidates.map { it.offsetMs }.sorted()[topCandidates.size / 2]
        val lowest = topCandidates.first()
        return if (abs(lowest.offsetMs - medianOffset) <= 800L) {
            lowest
        } else {
            Sample(offsetMs = medianOffset, rttMs = topCandidates[topCandidates.size / 2].rttMs)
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
