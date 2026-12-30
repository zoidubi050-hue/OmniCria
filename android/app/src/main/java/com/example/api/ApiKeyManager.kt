package com.example.api

import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.MessageDigest
import java.security.SecureRandom

private const val KEY_PREFIX_TAG = "oc_"
private const val RANDOM_BYTES_LEN = 20 // 40 hex chars = 160 bits of entropy

data class GeneratedApiKey(
    val plaintext: String,
    val displayPrefix: String,
    val hashHex: String,
)

object ApiKeyManager {
    private val secureRandom = SecureRandom()

    fun generateKey(): GeneratedApiKey {
        val randomBytes = ByteArray(RANDOM_BYTES_LEN)
        secureRandom.nextBytes(randomBytes)
        val hexPart = randomBytes.toHex()
        val plaintext = "$KEY_PREFIX_TAG$hexPart"
        val displayPrefix = "${plaintext.take(9)}…"
        return GeneratedApiKey(
            plaintext = plaintext,
            displayPrefix = displayPrefix,
            hashHex = hashKey(plaintext),
        )
    }

    fun hashKey(plaintext: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val bytes = digest.digest(plaintext.toByteArray(Charsets.UTF_8))
        return bytes.toHex()
    }

    fun constantTimeHashEquals(candidateHashHex: String, storedHashHex: String): Boolean {
        val a = candidateHashHex.lowercase().toByteArray(Charsets.UTF_8)
        val b = storedHashHex.lowercase().toByteArray(Charsets.UTF_8)
        return MessageDigest.isEqual(a, b)
    }

    fun findLocalIpv4Address(): String? {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
            while (interfaces.hasMoreElements()) {
                val networkInterface = interfaces.nextElement()
                if (!networkInterface.isUp || networkInterface.isLoopback) continue
                val addresses = networkInterface.inetAddresses
                while (addresses.hasMoreElements()) {
                    val addr = addresses.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                        return addr.hostAddress
                    }
                }
            }
            null
        } catch (_: Exception) {
            null
        }
    }

    private fun ByteArray.toHex(): String {
        val out = StringBuilder(size * 2)
        for (b in this) {
            val v = b.toInt() and 0xFF
            out.append("0123456789abcdef"[v ushr 4])
            out.append("0123456789abcdef"[v and 0x0F])
        }
        return out.toString()
    }
}
