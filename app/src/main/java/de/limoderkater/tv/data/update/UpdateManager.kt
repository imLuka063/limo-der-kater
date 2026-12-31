package de.limoderkater.tv.data.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import dagger.hilt.android.qualifiers.ApplicationContext
import de.limoderkater.tv.BuildConfig
import de.limoderkater.tv.R
import de.limoderkater.tv.data.network.PortalApi
import de.limoderkater.tv.data.repo.SourceRepository
import de.limoderkater.tv.data.settings.SettingsStore
import de.limoderkater.tv.domain.UserException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

data class UpdateInfo(val version: String, val notes: String, val url: String, val size: Long)

/** Vergleicht mit dem neuesten GitHub-Release und startet die Installation. */
@Singleton
class UpdateManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val api: PortalApi,
    private val settings: SettingsStore,
    private val sources: SourceRepository,
) {
    suspend fun repo(): String = settings.current().updateRepo.trim().ifEmpty { BuildConfig.GITHUB_REPO }

    /** null bedeutet: Die installierte Version ist aktuell. */
    suspend fun check(): Result<UpdateInfo?> = sources.guarded {
        val repo = repo()
        if (!REPO.matches(repo)) throw UserException(context.getString(R.string.fehler_update_repo))
        val release = api.latestRelease("https://api.github.com/repos/$repo/releases/latest")
        val apk = release.assets.firstOrNull { it.name.endsWith(".apk", true) } ?: throw UserException(context.getString(R.string.fehler_update_apk))
        val version = release.tag.removePrefix("v")
        if (isNewer(version, BuildConfig.VERSION_NAME)) UpdateInfo(version, release.body.orEmpty(), apk.url, apk.size) else null
    }

    suspend fun download(info: UpdateInfo, onProgress: (Float) -> Unit): Result<File> = sources.guarded {
        withContext(Dispatchers.IO) {
            val folder = File(context.cacheDir, "updates").apply { deleteRecursively(); mkdirs() }
            val file = File(folder, "LimoDerKater-v${info.version}.apk")
            val response = api.stream(info.url)
            val body = response.body() ?: throw UserException(context.getString(R.string.fehler_leere_antwort))
            val total = body.contentLength().takeIf { it > 0 } ?: info.size
            body.byteStream().use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        done += read
                        if (total > 0) onProgress(done.toFloat() / total)
                    }
                }
            }
            file
        }
    }

    /** Öffnet die Systeminstallation; ohne Freigabe zuerst die passende Einstellungsseite. */
    fun install(file: File): Boolean {
        if (!context.packageManager.canRequestPackageInstalls()) {
            val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(intent) }
            return false
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.dateien", file)
        return runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION),
            )
        }.isSuccess
    }

    companion object {
        private val REPO = Regex("[\\w.-]+/[\\w.-]+")

        fun isNewer(candidate: String, installed: String): Boolean {
            fun parts(v: String) = v.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
            val a = parts(candidate)
            val b = parts(installed)
            for (i in 0 until maxOf(a.size, b.size)) {
                val d = a.getOrElse(i) { 0 } - b.getOrElse(i) { 0 }
                if (d != 0) return d > 0
            }
            return false
        }
    }
}
