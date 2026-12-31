package de.limoderkater.tv.data.network

import de.limoderkater.tv.domain.StreamRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.IOException
import javax.inject.Inject

data class SpeedResult(val mbit: Double, val firstByteMs: Long, val bytes: Long)

class SpeedTest @Inject constructor(private val http: HttpClients) {

    /** Internetgeschwindigkeit über den öffentlichen Messserver von Cloudflare. */
    suspend fun internet(onProgress: (Double) -> Unit): SpeedResult =
        measure(Request.Builder().url("https://speed.cloudflare.com/__down?bytes=50000000").build(), 10_000, onProgress)

    /** Antwortzeit und Datenrate eines einzelnen Senders. */
    suspend fun stream(request: StreamRequest, onProgress: (Double) -> Unit): SpeedResult {
        val builder = Request.Builder().url(request.url)
        request.userAgent?.let { builder.header("User-Agent", it) }
        request.headers.forEach { (k, v) -> builder.header(k, v) }
        return measure(builder.build(), 6_000, onProgress)
    }

    private suspend fun measure(request: Request, maxMs: Long, onProgress: (Double) -> Unit): SpeedResult = withContext(Dispatchers.IO) {
        val start = System.nanoTime()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val input = response.body.byteStream()
            val buffer = ByteArray(64 * 1024)
            var bytes = 0L
            var first = 0L
            var report = 0L
            while (true) {
                ensureActive()
                val read = input.read(buffer)
                val now = (System.nanoTime() - start) / 1_000_000
                if (read < 0) break
                if (bytes == 0L) first = now
                bytes += read
                if (now - report > 250) { report = now; onProgress(rate(bytes, now - first)) }
                if (now - first > maxMs) break
            }
            SpeedResult(rate(bytes, (System.nanoTime() - start) / 1_000_000 - first), first, bytes)
        }
    }

    private fun rate(bytes: Long, ms: Long) = if (ms <= 0) 0.0 else bytes * 8.0 / ms / 1000
}
