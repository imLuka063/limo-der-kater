package de.limoderkater.tv.data.recording

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.share.DiskShare
import com.hierynomus.smbj.share.File
import de.limoderkater.tv.data.settings.AppSettings
import de.limoderkater.tv.data.settings.SettingsStore
import java.io.Closeable
import java.io.FilterOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.EnumSet
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** Zugriff auf die in den Einstellungen hinterlegte Netzwerkfreigabe (SMB 2/3). */
@Singleton
class SmbShare @Inject constructor(private val settings: SettingsStore) {

    class Session(private val client: SMBClient, private val connection: Closeable, val share: DiskShare) : Closeable {
        override fun close() {
            runCatching { share.close() }
            runCatching { connection.close() }
            runCatching { client.close() }
        }
    }

    fun open(s: AppSettings = settings.state.value): Session {
        if (s.smbHost.isBlank() || s.smbShare.isBlank()) throw IOException("SMB nicht eingerichtet")
        val client = SMBClient(
            SmbConfig.builder().withTimeout(20, TimeUnit.SECONDS).withSoTimeout(30, TimeUnit.SECONDS).withDfsEnabled(false).build(),
        )
        try {
            val connection = client.connect(s.smbHost.trim())
            val auth = if (s.smbUser.isBlank()) AuthenticationContext.guest()
            else AuthenticationContext(s.smbUser.substringAfter('\\'), s.smbPassword.toCharArray(), s.smbUser.substringBefore('\\', "").ifEmpty { null })
            return Session(client, connection, connection.authenticate(auth).connectShare(s.smbShare.trim()) as DiskShare)
        } catch (e: Exception) {
            client.close()
            throw if (e is IOException) e else IOException(e.message, e)
        }
    }

    private fun folder(s: AppSettings) = s.smbPath.trim().replace('/', '\\').trim('\\')

    /** Legt die Datei an und liefert Pfad und Schreibstrom; close() beendet auch die Verbindung. */
    fun create(name: String): Pair<String, OutputStream> {
        val s = settings.state.value
        val session = open(s)
        try {
            val folder = folder(s)
            var current = ""
            folder.split('\\').filter { it.isNotEmpty() }.forEach {
                current = if (current.isEmpty()) it else "$current\\$it"
                if (!session.share.folderExists(current)) session.share.mkdir(current)
            }
            val path = if (folder.isEmpty()) name else "$folder\\$name"
            val file = session.share.openFile(
                path, EnumSet.of(AccessMask.GENERIC_WRITE), null, SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OVERWRITE_IF, null,
            )
            val stream = object : FilterOutputStream(file.outputStream) {
                override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
                override fun close() { try { super.close() } finally { runCatching { file.close() }; session.close() } }
            }
            return "smb://${s.smbHost.trim()}/${s.smbShare.trim()}/${path.replace('\\', '/')}" to stream
        } catch (e: Exception) {
            session.close()
            throw if (e is IOException) e else IOException(e.message, e)
        }
    }

    fun delete(url: String) = open().use { it.share.rm(relative(url)) }

    fun space(): Pair<Long, Long> = open().use { val info = it.share.shareInformation; info.callerFreeSpace to info.totalSpace }

    /** Pfad innerhalb der Freigabe. */
    fun relative(url: String): String = url.removePrefix("smb://").substringAfter('/').substringAfter('/').replace('/', '\\')
}

/** Spielt Aufnahmen direkt von der Freigabe ab, inklusive Spulen. */
@UnstableApi
class SmbDataSource(private val smb: SmbShare) : BaseDataSource(true) {
    private var session: SmbShare.Session? = null
    private var file: File? = null
    private var uri: Uri? = null
    private var offset = 0L
    private var remaining = 0L

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        try {
            val s = smb.open().also { session = it }
            val f = s.share.openFile(
                smb.relative(Uri.decode(dataSpec.uri.toString())), EnumSet.of(AccessMask.GENERIC_READ), null,
                SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OPEN, null,
            ).also { file = it }
            uri = dataSpec.uri
            offset = dataSpec.position
            val size = f.fileInformation.standardInformation.endOfFile
            remaining = if (dataSpec.length == C.LENGTH_UNSET.toLong()) size - offset else minOf(dataSpec.length, size - offset)
        } catch (e: Exception) {
            throw if (e is IOException) e else IOException(e.message, e)
        }
        if (remaining < 0) throw IOException("Position außerhalb der Datei")
        transferStarted(dataSpec)
        return remaining
    }

    override fun read(buffer: ByteArray, off: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        val read = try {
            file!!.read(buffer, offset, off, minOf(length.toLong(), remaining).toInt())
        } catch (e: RuntimeException) {
            throw IOException(e.message, e)
        }
        if (read < 0) return C.RESULT_END_OF_INPUT
        offset += read
        remaining -= read
        bytesTransferred(read)
        return read
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        val wasOpen = file != null
        runCatching { file?.close() }
        session?.close()
        file = null; session = null; uri = null
        if (wasOpen) transferEnded()
    }
}
