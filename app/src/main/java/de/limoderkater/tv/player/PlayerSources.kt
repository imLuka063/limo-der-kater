package de.limoderkater.tv.player

import android.content.Context
import android.net.Uri
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import de.limoderkater.tv.data.network.HttpClients
import de.limoderkater.tv.data.recording.SmbDataSource
import de.limoderkater.tv.data.recording.SmbShare
import de.limoderkater.tv.data.settings.DecoderMode
import de.limoderkater.tv.domain.StreamRequest

/** http(s), rtmp, Datei und udp laufen über Media3; smb:// übernimmt die eigene Quelle. */
@UnstableApi
class LimoDataSourceFactory(
    private val context: Context,
    private val http: HttpClients,
    private val smb: SmbShare,
    private val request: StreamRequest,
    private val listener: TransferListener?,
) : DataSource.Factory {
    private val web = OkHttpDataSource.Factory(http)
        .setUserAgent(request.userAgent ?: http.userAgent)
        .setDefaultRequestProperties(request.headers)
    private val default = DefaultDataSource.Factory(context, web)

    override fun createDataSource(): DataSource = object : DataSource {
        private val listeners = ArrayList<TransferListener>().apply { listener?.let(::add) }
        private var active: DataSource? = null

        override fun addTransferListener(transferListener: TransferListener) { listeners += transferListener }
        override fun open(dataSpec: DataSpec): Long {
            val source = if (dataSpec.uri.scheme == "smb") SmbDataSource(smb) else default.createDataSource()
            listeners.forEach(source::addTransferListener)
            active = source
            return source.open(dataSpec)
        }
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int = active!!.read(buffer, offset, length)
        override fun getUri(): Uri? = active?.uri
        override fun getResponseHeaders(): Map<String, List<String>> = active?.responseHeaders ?: emptyMap()
        override fun close() { active?.close(); active = null }
    }
}

/**
 * Tonversatz über die Medienuhr: Das Bild richtet sich nach der gemeldeten Tonposition.
 * Ein positiver Wert lässt das Bild vorlaufen, der Ton kommt also später.
 */
@UnstableApi
private class DelayAudioSink(sink: AudioSink, private val delayMs: () -> Int) : ForwardingAudioSink(sink) {
    override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
        val position = super.getCurrentPositionUs(sourceEnded)
        return if (position == AudioSink.CURRENT_POSITION_NOT_SET) position else position + delayMs() * 1000L
    }
}

@UnstableApi
class LimoRenderersFactory(context: Context, mode: DecoderMode, private val delayMs: () -> Int) : DefaultRenderersFactory(context) {
    init {
        setEnableDecoderFallback(true)
        setMediaCodecSelector { mime, secure, tunneling ->
            val all = MediaCodecSelector.DEFAULT.getDecoderInfos(mime, secure, tunneling)
            if (!MimeTypes.isVideo(mime)) all else when (mode) {
                DecoderMode.AUTOMATISCH -> all
                DecoderMode.HARDWARE -> all.sortedByDescending { it.hardwareAccelerated }
                DecoderMode.SOFTWARE -> all.sortedByDescending { it.softwareOnly }
            }
        }
    }

    override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioOutputPlaybackParams: Boolean): AudioSink? =
        super.buildAudioSink(context, enableFloatOutput, enableAudioOutputPlaybackParams)?.let { DelayAudioSink(it, delayMs) }
}

/** Misst die tatsächlich übertragenen Bytes für die Bitraten-Anzeige. */
@UnstableApi
class ByteCounter : TransferListener {
    @Volatile var total = 0L; private set
    override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
    override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
    override fun onBytesTransferred(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean, bytesTransferred: Int) {
        synchronized(this) { total += bytesTransferred }
    }
    override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
}

/** Container-Kennung anhand der Adresse; null überlässt ExoPlayer die Erkennung. */
@UnstableApi
fun guessMime(url: String): String? {
    val lower = url.lowercase()
    val path = lower.substringBefore('?')
    return when {
        path.endsWith(".m3u8") || "output=m3u8" in lower || "output=hls" in lower || "type=m3u8" in lower -> MimeTypes.APPLICATION_M3U8
        path.endsWith(".mpd") -> MimeTypes.APPLICATION_MPD
        else -> null
    }
}
