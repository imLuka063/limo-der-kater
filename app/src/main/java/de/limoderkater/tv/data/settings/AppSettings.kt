package de.limoderkater.tv.data.settings

import kotlinx.serialization.Serializable

enum class BufferMode { KLEIN, MITTEL, GROSS, INDIVIDUELL }
enum class DecoderMode { AUTOMATISCH, HARDWARE, SOFTWARE }
enum class AspectMode { ORIGINAL, FIT, BREITBILD, ZOOM, STRETCH }
enum class ExternalPlayer { INTERN, VLC, MX_PLAYER, SYSTEM }
enum class DohMode { AUS, CLOUDFLARE, GOOGLE, QUAD9, EIGENER }
enum class ProxyMode { AUS, HTTP, SOCKS }
enum class LiveFormat { TS, HLS }
enum class RecordingTarget { INTERN, USB, SMB }

@Serializable
data class AppSettings(
    val onboardingDone: Boolean = false,
    val activeProfileId: Long = 0,

    // Wiedergabe
    val bufferMode: BufferMode = BufferMode.MITTEL,
    val bufferCustomSeconds: Int = 30,
    val decoderMode: DecoderMode = DecoderMode.AUTOMATISCH,
    val aspectMode: AspectMode = AspectMode.FIT,
    val frameRateMatching: Boolean = false,
    val pictureInPicture: Boolean = true,
    val externalPlayer: ExternalPlayer = ExternalPlayer.INTERN,
    val liveFormat: LiveFormat = LiveFormat.TS,
    val audioDelayMs: Int = 0,
    val audioLanguage: String = "de",
    val subtitleLanguage: String = "",
    val autoplayNext: Boolean = true,
    val skipIntroButton: Boolean = true,
    val livePreview: Boolean = true,

    // Netzwerk
    val userAgent: String = "",
    val timeoutSeconds: Int = 20,
    val dohMode: DohMode = DohMode.AUS,
    val dohUrl: String = "",
    val proxyMode: ProxyMode = ProxyMode.AUS,
    val proxyHost: String = "",
    val proxyPort: Int = 0,
    val proxyUser: String = "",
    val proxyPassword: String = "",

    // TV-Guide
    /** 0 = nur manuell. */
    val epgRefreshHours: Int = 12,
    val reminderLeadMinutes: Int = 2,

    // Aufnahmen
    val recordingTarget: RecordingTarget = RecordingTarget.INTERN,
    val smbHost: String = "",
    val smbShare: String = "",
    val smbPath: String = "",
    val smbUser: String = "",
    val smbPassword: String = "",
    val recordingLeadMinutes: Int = 1,
    val recordingTrailMinutes: Int = 5,

    // Schutz
    val pinHash: String = "",
    val pinSalt: String = "",
    val lockSettings: Boolean = false,

    // System
    val autostart: Boolean = false,
    val resumeLastChannel: Boolean = false,
    val autoBackup: Boolean = false,
    val backupPassword: String = "",
    val updateRepo: String = "",
    val updateCheck: Boolean = true,

    // Zuletzt verwendet
    val lastChannelKey: String = "",
    val previousChannelKey: String = "",
) {
    val hasPin: Boolean get() = pinHash.isNotEmpty()

    /** Zielpuffer in Millisekunden. */
    val bufferMs: Int
        get() = when (bufferMode) {
            BufferMode.KLEIN -> 6_000
            BufferMode.MITTEL -> 20_000
            BufferMode.GROSS -> 50_000
            BufferMode.INDIVIDUELL -> bufferCustomSeconds.coerceIn(2, 120) * 1000
        }
}
