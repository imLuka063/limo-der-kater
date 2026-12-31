package de.limoderkater.tv.data.source

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import de.limoderkater.tv.R
import de.limoderkater.tv.data.network.PortalApi
import de.limoderkater.tv.domain.UserException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.util.zip.GZIPInputStream
import javax.inject.Inject

/** Lädt große Antworten zuerst in eine Zwischendatei. Die Datenbank wird so nie durch langsame Server blockiert. */
class Downloads @Inject constructor(
    @ApplicationContext private val context: Context,
    private val api: PortalApi,
) {
    suspend fun <T> toFile(
        url: String,
        query: Map<String, String> = emptyMap(),
        headers: Map<String, String> = emptyMap(),
        use: suspend (File) -> T,
    ): T = withContext(Dispatchers.IO) {
        val file = File.createTempFile("abruf", ".tmp", context.cacheDir)
        try {
            val response = api.stream(url, query, headers)
            if (!response.isSuccessful) {
                response.errorBody()?.close()
                throw UserException(context.httpMessage(response.code()))
            }
            val body = response.body() ?: throw UserException(context.getString(R.string.fehler_leere_antwort))
            body.byteStream().use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                    }
                }
            }
            use(file)
        } finally {
            file.delete()
        }
    }
}

fun Context.httpMessage(code: Int): String = when (code) {
    401, 403 -> getString(R.string.fehler_zugang_verweigert)
    404 -> getString(R.string.fehler_nicht_gefunden)
    in 500..599 -> getString(R.string.fehler_server, code)
    else -> getString(R.string.fehler_http, code)
}

/** Öffnet eine Datei und entpackt Gzip automatisch, unabhängig von der Dateiendung. */
fun File.openMaybeGzip(): InputStream {
    val input = BufferedInputStream(inputStream(), 64 * 1024)
    input.mark(2)
    val magic = input.read() or (input.read() shl 8)
    input.reset()
    return if (magic == GZIPInputStream.GZIP_MAGIC) GZIPInputStream(input, 64 * 1024) else input
}
