package de.limoderkater.tv.data.network

import android.util.JsonReader
import android.util.JsonToken
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.Reader

/*
 * IPTV-Server liefern Zahlen mal als Text, mal als Zahl, leere Objekte als [] und umgekehrt.
 * Diese Helfer lesen tolerant, statt bei der ersten Abweichung abzubrechen.
 */

fun JsonElement?.obj(): JsonObject? = this as? JsonObject
fun JsonElement?.arr(): JsonArray? = this as? JsonArray
fun JsonElement?.text(): String = when (this) {
    null, JsonNull -> ""
    is JsonPrimitive -> content.trim()
    is JsonArray -> firstOrNull().text()
    is JsonObject -> ""
}
fun JsonObject?.str(vararg names: String): String {
    for (name in names) this?.get(name).text().let { if (it.isNotEmpty() && it != "null") return it }
    return ""
}
fun JsonObject?.int(vararg names: String): Int = str(*names).toDoubleOrNull()?.toInt() ?: 0
fun JsonObject?.long(vararg names: String): Long = str(*names).toDoubleOrNull()?.toLong() ?: 0L

/**
 * Liest ein großes JSON-Array Objekt für Objekt. Verschachtelte Werte werden übersprungen,
 * Arrays aus einfachen Werten liefern ihren ersten Eintrag (z. B. backdrop_path).
 */
inline fun streamJsonObjects(reader: Reader, onItem: (Map<String, String>) -> Unit) {
    val json = JsonReader(reader)
    json.isLenient = true
    when (json.peek()) {
        JsonToken.BEGIN_ARRAY -> {
            json.beginArray()
            while (json.hasNext()) if (json.peek() == JsonToken.BEGIN_OBJECT) onItem(readFlat(json)) else json.skipValue()
            json.endArray()
        }
        // Manche Server liefern {"0": {...}, "1": {...}}.
        JsonToken.BEGIN_OBJECT -> {
            json.beginObject()
            while (json.hasNext()) {
                json.nextName()
                if (json.peek() == JsonToken.BEGIN_OBJECT) onItem(readFlat(json)) else json.skipValue()
            }
            json.endObject()
        }
        else -> Unit
    }
}

fun readFlat(json: JsonReader): Map<String, String> {
    val map = HashMap<String, String>(24)
    json.beginObject()
    while (json.hasNext()) {
        val name = json.nextName()
        when (json.peek()) {
            JsonToken.STRING, JsonToken.NUMBER -> map[name] = json.nextString().trim()
            JsonToken.BOOLEAN -> map[name] = if (json.nextBoolean()) "1" else "0"
            JsonToken.NULL -> json.nextNull()
            JsonToken.BEGIN_ARRAY -> {
                json.beginArray()
                while (json.hasNext()) {
                    if (json.peek() == JsonToken.STRING && name !in map) map[name] = json.nextString().trim() else json.skipValue()
                }
                json.endArray()
            }
            else -> json.skipValue()
        }
    }
    json.endObject()
    return map
}
