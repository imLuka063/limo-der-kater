package de.limoderkater.tv.core

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

object Krypto {
    private const val ROUNDS = 120_000
    private val random = SecureRandom()

    fun zufall(bytes: Int): ByteArray = ByteArray(bytes).also(random::nextBytes)
    fun b64(data: ByteArray): String = Base64.getEncoder().encodeToString(data)
    fun unb64(text: String): ByteArray = Base64.getDecoder().decode(text)

    private fun derive(secret: String, salt: ByteArray, rounds: Int): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(secret.toCharArray(), salt, rounds, 256)).encoded

    fun pinHash(pin: String, salt: String): String = b64(derive(pin, unb64(salt), 20_000))
    fun gleich(a: String, b: String): Boolean = MessageDigest.isEqual(a.toByteArray(), b.toByteArray())

    /** AES-256-GCM; Ergebnis ist (Salz, IV, Chiffrat). */
    fun verschluesseln(text: ByteArray, password: String): Triple<String, String, String> {
        val salt = zufall(16)
        val iv = zufall(12)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(derive(password, salt, ROUNDS), "AES"), GCMParameterSpec(128, iv))
        return Triple(b64(salt), b64(iv), b64(cipher.doFinal(text)))
    }

    /** Gibt null zurück, wenn Passwort oder Datei nicht stimmen. */
    fun entschluesseln(salt: String, iv: String, data: String, password: String): ByteArray? = try {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(derive(password, unb64(salt), ROUNDS), "AES"), GCMParameterSpec(128, unb64(iv)))
        cipher.doFinal(unb64(data))
    } catch (_: AEADBadTagException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }
}
