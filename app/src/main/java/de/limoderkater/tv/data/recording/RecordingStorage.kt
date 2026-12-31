package de.limoderkater.tv.data.recording

import android.content.Context
import android.os.Environment
import android.os.StatFs
import dagger.hilt.android.qualifiers.ApplicationContext
import de.limoderkater.tv.R
import de.limoderkater.tv.data.settings.RecordingTarget
import de.limoderkater.tv.data.settings.SettingsStore
import de.limoderkater.tv.domain.UserException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.OutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton

data class StorageInfo(val target: RecordingTarget, val available: Boolean, val free: Long = 0, val total: Long = 0)

@Singleton
class RecordingStorage @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: SettingsStore,
    private val smb: SmbShare,
) {
    private fun internal(): File = (context.getExternalFilesDir(null) ?: context.filesDir).resolve(FOLDER)

    /** App-eigener Ordner auf dem ersten USB-Laufwerk; dafür ist keine Berechtigung nötig. */
    private fun usb(): File? = context.getExternalFilesDirs(null).drop(1).filterNotNull()
        .firstOrNull { Environment.getExternalStorageState(it) == Environment.MEDIA_MOUNTED }?.resolve(FOLDER)

    suspend fun create(title: String, start: Long): Pair<String, OutputStream> = withContext(Dispatchers.IO) {
        val stamp = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss").format(Instant.ofEpochMilli(start).atZone(ZoneId.systemDefault()))
        val name = "${stamp}_${title.replace(Regex("[^\\p{L}\\p{N} ._-]+"), "").trim().take(60).ifEmpty { "Aufnahme" }}.ts"
        when (settings.current().recordingTarget) {
            RecordingTarget.SMB -> try {
                smb.create(name)
            } catch (e: java.io.IOException) {
                throw UserException(context.getString(R.string.fehler_smb), e)
            }
            RecordingTarget.USB -> file(usb() ?: throw UserException(context.getString(R.string.fehler_kein_usb)), name)
            RecordingTarget.INTERN -> file(internal(), name)
        }
    }

    private fun file(folder: File, name: String): Pair<String, OutputStream> {
        folder.mkdirs()
        if (StatFs(folder.path).availableBytes < MIN_FREE) throw UserException(context.getString(R.string.fehler_speicher_voll))
        val file = folder.resolve(name)
        return file.path to file.outputStream().buffered(256 * 1024)
    }

    /** FAT32-Sticks fassen höchstens 4 GB pro Datei; deshalb wird dort rechtzeitig aufgeteilt. */
    suspend fun maxFileSize(): Long = if (settings.current().recordingTarget == RecordingTarget.USB) 3_900_000_000L else Long.MAX_VALUE

    suspend fun delete(path: String): Boolean = withContext(Dispatchers.IO) {
        runCatching { if (path.startsWith("smb://")) { smb.delete(path); true } else File(path).let { !it.exists() || it.delete() } }.getOrDefault(false)
    }

    suspend fun info(target: RecordingTarget): StorageInfo = withContext(Dispatchers.IO) {
        runCatching {
            when (target) {
                RecordingTarget.SMB -> smb.space().let { (free, total) -> StorageInfo(target, true, free, total) }
                RecordingTarget.USB -> usb()?.let { stat(target, it) } ?: StorageInfo(target, false)
                RecordingTarget.INTERN -> stat(target, internal())
            }
        }.getOrDefault(StorageInfo(target, false))
    }

    private fun stat(target: RecordingTarget, folder: File): StorageInfo {
        folder.mkdirs()
        val stat = StatFs(folder.path)
        return StorageInfo(target, true, stat.availableBytes, stat.totalBytes)
    }

    private companion object {
        const val FOLDER = "Aufnahmen"
        const val MIN_FREE = 300L * 1024 * 1024
    }
}
