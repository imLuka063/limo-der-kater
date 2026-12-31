package de.limoderkater.tv.data.recording

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import de.limoderkater.tv.R
import de.limoderkater.tv.core.LogBuch
import de.limoderkater.tv.data.network.HttpClients
import de.limoderkater.tv.domain.StreamRequest
import de.limoderkater.tv.domain.UserException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.io.OutputStream
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.inject.Inject

/** Teil einer HLS-Playlist. */
data class HlsSegment(val url: String, val sequence: Long, val keyUrl: String?, val iv: ByteArray?, val rangeStart: Long = -1, val rangeLength: Long = -1)

data class HlsMedia(val segments: List<HlsSegment>, val initUrl: String?, val targetSeconds: Double, val ended: Boolean)

/** Kleiner HLS-Leser für die Aufnahme; die Wiedergabe übernimmt ExoPlayer. */
object HlsPlaylist {
    private val attr = Regex("([A-Z0-9-]+)=(\"[^\"]*\"|[^,]*)")
    private fun attrs(line: String) = attr.findAll(line.substringAfter(':')).associate { it.groupValues[1] to it.groupValues[2].trim('"') }
    fun isMaster(text: String) = "#EXT-X-STREAM-INF" in text

    /** Beste Variante mit eingebettetem Ton; null, wenn der Ton nur als getrennte Spur vorliegt. */
    fun bestVariant(text: String, base: HttpUrl): String? {
        val external = text.lineSequence().filter { it.startsWith("#EXT-X-MEDIA:") }.map(::attrs)
            .filter { it["TYPE"] == "AUDIO" && !it["URI"].isNullOrEmpty() }.mapNotNull { it["GROUP-ID"] }.toSet()
        var best: String? = null
        var bestRate = -1L
        var pending: Map<String, String>? = null
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.startsWith("#EXT-X-STREAM-INF:")) pending = attrs(line)
            else if (line.isNotEmpty() && !line.startsWith("#")) {
                val info = pending ?: continue
                pending = null
                val rate = info["BANDWIDTH"]?.toLongOrNull() ?: 0
                if (info["AUDIO"] !in external && rate > bestRate) { best = base.resolve(line)?.toString(); bestRate = rate }
            }
        }
        return best
    }

    fun media(text: String, base: HttpUrl): HlsMedia {
        var sequence = 0L
        var target = 6.0
        var key: String? = null
        var iv: ByteArray? = null
        var init: String? = null
        var ended = false
        var rangeLength = -1L
        var rangeStart = -1L
        var rangeNext = 0L
        val out = ArrayList<HlsSegment>()
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            when {
                line.startsWith("#EXT-X-MEDIA-SEQUENCE:") -> sequence = line.substringAfter(':').trim().toLongOrNull() ?: 0
                line.startsWith("#EXT-X-TARGETDURATION:") -> target = line.substringAfter(':').trim().toDoubleOrNull() ?: 6.0
                line.startsWith("#EXT-X-ENDLIST") -> ended = true
                line.startsWith("#EXT-X-MAP:") -> init = attrs(line)["URI"]?.let { base.resolve(it)?.toString() }
                line.startsWith("#EXT-X-BYTERANGE:") -> {
                    val value = line.substringAfter(':')
                    rangeLength = value.substringBefore('@').trim().toLongOrNull() ?: -1
                    rangeStart = value.substringAfter('@', "").trim().toLongOrNull() ?: rangeNext
                    rangeNext = rangeStart + rangeLength
                }
                line.startsWith("#EXT-X-KEY:") -> {
                    val a = attrs(line)
                    when (a["METHOD"]) {
                        "NONE", null -> { key = null; iv = null }
                        "AES-128" -> { key = a["URI"]?.let { base.resolve(it)?.toString() }; iv = a["IV"]?.let(::hex) }
                        else -> throw IOException("Verschlüsselung ${a["METHOD"]} nicht unterstützt")
                    }
                }
                line.isNotEmpty() && !line.startsWith("#") -> {
                    base.resolve(line)?.let { out += HlsSegment(it.toString(), sequence, key, iv, rangeStart, rangeLength) }
                    sequence++
                    rangeStart = -1; rangeLength = -1
                }
            }
        }
        return HlsMedia(out, init, target, ended)
    }

    private fun hex(value: String): ByteArray {
        val digits = value.removePrefix("0x").removePrefix("0X").padStart(32, '0')
        return ByteArray(16) { digits.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }

    fun sequenceIv(sequence: Long) = ByteArray(16) { if (it < 8) 0 else (sequence ushr (8 * (15 - it))).toByte() }
}

/**
 * Schreibt einen Live-Stream unverändert mit (kein Umrechnen, dadurch kaum Prozessorlast).
 * Verbindungsabbrüche werden überbrückt, solange die Aufnahmezeit läuft.
 */
class StreamRecorder @Inject constructor(
    @ApplicationContext private val context: Context,
    private val http: HttpClients,
) {
    enum class Ende { ZEIT, GROESSE }

    suspend fun record(
        resolve: suspend () -> StreamRequest,
        output: OutputStream,
        until: () -> Long,
        maxBytes: Long,
        onBytes: suspend (Long) -> Unit,
    ): Ende = withContext(Dispatchers.IO) {
        val sink = Sink(output, maxBytes, until, onBytes)
        var failures = 0
        var lastSequence = -1L
        while (System.currentTimeMillis() < until() && !sink.full) {
            ensureActive()
            val before = sink.total
            try {
                val request = resolve()
                val response = open(request, request.url)
                response.use {
                    if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
                    val source = it.body.source()
                    source.request(7)
                    if (source.buffer.snapshot().utf8().trimStart('\uFEFF').startsWith("#EXTM3U")) {
                        lastSequence = hls(request, source.readUtf8(), it.request.url, sink, lastSequence, until)
                    } else {
                        sink.copy(source.inputStream())
                    }
                }
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                LogBuch.fehler("Aufnahme", "Unterbrechung: ${e.message}")
                if (sink.writeFailed) throw UserException(context.getString(R.string.fehler_aufnahme_schreiben), e)
                if (failures >= MAX_FAILURES) throw UserException(context.getString(R.string.fehler_aufnahme_stream), e)
            }
            failures = if (sink.total > before) 0 else failures + 1
            if (failures > MAX_FAILURES) throw UserException(context.getString(R.string.fehler_aufnahme_stream))
            if (System.currentTimeMillis() < until() && !sink.full) delay((1000L * (failures + 1)).coerceAtMost(10_000))
        }
        output.flush()
        onBytes(sink.total)
        if (sink.total == 0L) throw UserException(context.getString(R.string.fehler_aufnahme_stream))
        if (sink.full) Ende.GROESSE else Ende.ZEIT
    }

    private fun open(request: StreamRequest, url: String, range: LongRange? = null): Response {
        val builder = Request.Builder().url(url)
        request.userAgent?.let { builder.header("User-Agent", it) }
        request.headers.forEach { (k, v) -> builder.header(k, v) }
        if (range != null) builder.header("Range", "bytes=${range.first}-${range.last}")
        return http.newCall(builder.build()).execute()
    }

    private fun text(request: StreamRequest, url: String): Pair<String, HttpUrl> = open(request, url).use {
        if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
        it.body.string() to it.request.url
    }

    private suspend fun hls(request: StreamRequest, first: String, firstUrl: HttpUrl, sink: Sink, resume: Long, until: () -> Long): Long {
        var text = first
        var url = firstUrl
        if (HlsPlaylist.isMaster(text)) {
            val variant = HlsPlaylist.bestVariant(text, url) ?: throw UserException(context.getString(R.string.fehler_aufnahme_ton))
            text(request, variant).let { (t, u) -> text = t; url = u }
        }
        var last = resume
        var init: String? = null
        val keys = HashMap<String, ByteArray>()
        while (System.currentTimeMillis() < until() && !sink.full) {
            val media = HlsPlaylist.media(text, url)
            // Server-Neustart: Die Zählung beginnt wieder vorn.
            val newest = media.segments.lastOrNull()?.sequence ?: -1
            if (newest < last - 5) last = -1
            if (media.initUrl != null && media.initUrl != init) {
                init = media.initUrl
                open(request, init).use { if (it.isSuccessful) sink.copy(it.body.byteStream()) }
            }
            // Beim Einstieg nur die letzten drei Segmente, sonst alles Neue.
            val fresh = if (last < 0) media.segments.takeLast(3) else media.segments.filter { it.sequence > last }
            for (segment in fresh) {
                if (sink.full) break
                val range = if (segment.rangeLength > 0) segment.rangeStart until segment.rangeStart + segment.rangeLength else null
                open(request, segment.url, range).use { response ->
                    if (response.isSuccessful) {
                        if (segment.keyUrl == null) {
                            sink.copy(response.body.byteStream())
                        } else {
                            val key = keys.getOrPut(segment.keyUrl) { open(request, segment.keyUrl).use { it.body.bytes() } }
                            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
                            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(segment.iv ?: HlsPlaylist.sequenceIv(segment.sequence)))
                            sink.write(cipher.doFinal(response.body.bytes()))
                        }
                    }
                }
                last = segment.sequence
            }
            if (media.ended) return last
            delay((media.targetSeconds * 500).toLong().coerceIn(1000, 6000))
            text = text(request, url.toString()).first
        }
        return last
    }

    private class Sink(private val out: OutputStream, private val max: Long, private val until: () -> Long, private val onBytes: suspend (Long) -> Unit) {
        var total = 0L; private set
        var writeFailed = false; private set
        private var reported = 0L
        val full: Boolean get() = total >= max

        suspend fun copy(input: java.io.InputStream) {
            val buffer = ByteArray(64 * 1024)
            while (System.currentTimeMillis() < until() && !full) {
                currentCoroutineContext().ensureActive()
                val read = input.read(buffer)
                if (read < 0) return
                write(buffer, read)
            }
        }

        suspend fun write(data: ByteArray, length: Int = data.size) {
            try {
                out.write(data, 0, length)
            } catch (e: IOException) {
                writeFailed = true
                throw e
            } catch (e: RuntimeException) {
                // smbj meldet Verbindungsfehler als Laufzeitfehler.
                writeFailed = true
                throw IOException(e.message, e)
            }
            total += length
            if (total - reported > 2_000_000) { reported = total; onBytes(total) }
        }
    }

    private companion object { const val MAX_FAILURES = 12 }
}
