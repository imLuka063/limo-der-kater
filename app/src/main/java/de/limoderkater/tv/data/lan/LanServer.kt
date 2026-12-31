package de.limoderkater.tv.data.lan

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkAddress
import dagger.hilt.android.qualifiers.ApplicationContext
import de.limoderkater.tv.R
import de.limoderkater.tv.core.LogBuch
import de.limoderkater.tv.data.backup.BackupManager
import de.limoderkater.tv.data.db.SourceEntity
import de.limoderkater.tv.data.repo.SourceRepository
import de.limoderkater.tv.data.repo.fehlertext
import de.limoderkater.tv.di.AppScope
import de.limoderkater.tv.domain.SourceType
import de.limoderkater.tv.domain.UserException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.SecureRandom
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import javax.inject.Inject
import javax.inject.Singleton

data class LanState(val address: String? = null, val message: String? = null, val completed: Int = 0)

/**
 * Winziger Webserver für die Einrichtung vom Smartphone. Er läuft nur, solange der QR-Code
 * sichtbar ist, und antwortet ausschließlich auf Adressen mit dem zufälligen Zugangsschlüssel.
 */
@Singleton
class LanServer @Inject constructor(
    @ApplicationContext private val context: Context,
    @AppScope private val scope: CoroutineScope,
    private val sources: SourceRepository,
    private val backup: BackupManager,
) {
    private val _state = MutableStateFlow(LanState())
    val state: StateFlow<LanState> = _state
    private var server: ServerSocket? = null
    private var token = ""
    private val slots = Semaphore(8)

    @Synchronized
    fun start() {
        if (server != null) return
        val ip = localAddress()
        if (ip == null) { _state.value = LanState(message = context.getString(R.string.lan_kein_netz)); return }
        token = randomToken()
        val socket = ServerSocket(0)
        server = socket
        _state.value = LanState(address = "http://$ip:${socket.localPort}/$token")
        scope.launch(Dispatchers.IO) {
            val pool = Executors.newCachedThreadPool()
            while (!socket.isClosed) {
                val client = try { socket.accept() } catch (_: java.io.IOException) { break }
                if (!slots.tryAcquire()) { client.close(); continue }
                pool.execute { try { client.use(::handle) } catch (e: Exception) { LogBuch.info("LAN", "Anfrage abgebrochen: ${e.message}") } finally { slots.release() } }
            }
            pool.shutdown()
        }
    }

    @Synchronized
    fun stop() { server?.close(); server = null; _state.value = LanState() }

    private fun randomToken(): String {
        val alphabet = "abcdefghjkmnpqrstuvwxyz23456789"
        val random = SecureRandom()
        return (1..10).map { alphabet[random.nextInt(alphabet.length)] }.joinToString("")
    }

    private fun localAddress(): String? {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val network = manager.activeNetwork ?: return null
        return manager.getLinkProperties(network)?.linkAddresses?.map(LinkAddress::getAddress)
            ?.filterIsInstance<Inet4Address>()?.firstOrNull { !it.isLoopbackAddress }?.hostAddress
    }

    private fun handle(socket: Socket) {
        socket.soTimeout = 30_000
        val input = BufferedInputStream(socket.getInputStream(), 32 * 1024)
        val output = socket.getOutputStream()
        val start = line(input)?.split(' ') ?: return
        if (start.size < 2) return
        var length = 0L
        while (true) {
            val header = line(input) ?: return
            if (header.isEmpty()) break
            if (header.startsWith("content-length:", true)) length = header.substringAfter(':').trim().toLongOrNull() ?: 0
        }
        val path = start[1].substringBefore('?').trim('/')
        val query = form(start[1].substringAfter('?', ""))
        if (path.substringBefore('/') != token) return respond(output, 404, "text/plain", context.getString(R.string.lan_ungueltig).toByteArray())
        if (length > MAX_UPLOAD) return respond(output, 413, "text/plain", context.getString(R.string.lan_zu_gross).toByteArray())
        val action = path.substringAfter('/', "")
        try {
            when {
                start[0] == "GET" && action.isEmpty() ->
                    respond(output, 200, "text/html", context.assets.open("einrichtung.html").use { it.readBytes() })
                start[0] == "GET" && action == "protokoll" ->
                    respond(output, 200, "text/plain", LogBuch.export().toByteArray(), "limo-protokoll.txt")
                start[0] == "POST" && action == "quelle" -> ok(output, addSource(form(body(input, length).decodeToString())))
                start[0] == "POST" && action == "datei" -> ok(output, addFile(query["name"].orEmpty(), input, length))
                start[0] == "POST" && action == "backup" -> {
                    val password = form(body(input, length).decodeToString())["passwort"].orEmpty()
                    respond(output, 200, "application/json", runBlocking { backup.export(password) }, "Limo-Backup${BackupManager.EXTENSION}")
                }
                start[0] == "POST" && action == "wiederherstellen" -> {
                    // Erste Zeile: Passwort, danach der Dateiinhalt. So steht es nie in einer Adresse.
                    val data = body(input, length)
                    val split = data.indexOf('\n'.code.toByte())
                    if (split < 0) throw UserException(context.getString(R.string.fehler_backup_datei))
                    runBlocking { backup.restore(data.copyOfRange(split + 1, data.size), data.copyOf(split).decodeToString().trim()) }
                    scope.launch { sources.syncDue(force = true) }
                    ok(output, context.getString(R.string.lan_backup_fertig))
                }
                else -> respond(output, 404, "text/plain", ByteArray(0))
            }
        } catch (e: Exception) {
            respond(output, 400, "text/plain", context.fehlertext(e).toByteArray())
        }
    }

    private fun ok(output: OutputStream, message: String) {
        _state.value = _state.value.let { it.copy(message = message, completed = it.completed + 1) }
        respond(output, 200, "text/plain", message.toByteArray())
    }

    private fun addSource(f: Map<String, String>): String {
        val type = runCatching { SourceType.valueOf(f["art"].orEmpty()) }.getOrNull() ?: throw UserException(context.getString(R.string.fehler_adresse))
        val url = f["url"].orEmpty().trim()
        if (url.isEmpty()) throw UserException(context.getString(R.string.fehler_adresse))
        return save(
            SourceEntity(
                name = f["name"].orEmpty().trim().ifEmpty { context.getString(R.string.quelle_standardname) }, type = type,
                url = if ("://" in url) url else "http://$url", username = f["benutzer"].orEmpty().trim(), password = f["passwort"].orEmpty().trim(),
                mac = f["mac"].orEmpty().trim(), epgUrl = f["epg"].orEmpty().trim(),
            ),
        )
    }

    private fun addFile(name: String, input: InputStream, length: Long): String {
        val folder = File(context.filesDir, "playlists").apply { mkdirs() }
        val file = File(folder, "upload-${System.currentTimeMillis()}.m3u")
        file.outputStream().use { copy(input, it, length) }
        return try {
            save(SourceEntity(name = name.substringBeforeLast('.').ifBlank { context.getString(R.string.quelle_standardname) }, type = SourceType.M3U_FILE, url = file.path, refreshHours = 0))
        } catch (e: Exception) {
            file.delete()
            throw e
        }
    }

    private fun save(source: SourceEntity): String {
        val id = runBlocking { sources.save(source) }.getOrThrow()
        sources.syncInBackground(id)
        return context.getString(R.string.lan_quelle_fertig, source.name)
    }

    private fun line(input: InputStream): String? {
        val out = StringBuilder()
        while (true) {
            val c = input.read()
            if (c < 0) return if (out.isEmpty()) null else out.toString()
            if (c == '\n'.code) return out.toString().trimEnd('\r')
            if (out.length > 8192) return null
            out.append(c.toChar())
        }
    }

    private fun body(input: InputStream, length: Long): ByteArray =
        java.io.ByteArrayOutputStream(length.toInt().coerceAtLeast(16)).also { copy(input, it, length) }.toByteArray()

    private fun copy(input: InputStream, output: OutputStream, length: Long) {
        val buffer = ByteArray(32 * 1024)
        var left = length
        while (left > 0) {
            val read = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
            if (read < 0) throw java.io.EOFException()
            output.write(buffer, 0, read)
            left -= read
        }
    }

    private fun form(text: String): Map<String, String> = text.split('&').filter { '=' in it }
        .associate { URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8") }

    private fun respond(output: OutputStream, code: Int, type: String, data: ByteArray, download: String? = null) {
        val head = buildString {
            append("HTTP/1.1 $code ${if (code == 200) "OK" else "Fehler"}\r\nContent-Type: $type; charset=utf-8\r\nContent-Length: ${data.size}\r\n")
            append("Cache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nConnection: close\r\n")
            if (download != null) append("Content-Disposition: attachment; filename=\"$download\"\r\n")
            append("\r\n")
        }
        output.write(head.toByteArray())
        output.write(data)
        output.flush()
    }

    private companion object { const val MAX_UPLOAD = 64L * 1024 * 1024 }
}
