package com.example.watchsepawv2.data

import org.json.JSONObject
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * AES-128/CBC/PKCS5 (คีย์และรูปแบบ payload ตรงกับ backend เดิม)
 * TODO: ย้ายคีย์ออกจากซอร์สโค้ด (ต้องปรับฝั่ง backend พร้อมกัน)
 */
object AesCrypto {
    private const val KEY_HEX = "6c28fd956a4353458ff7c6a85c59f885"

    private val keyBytes: ByteArray by lazy { hexToBytes(KEY_HEX) }
    private val random = SecureRandom()

    fun hexToBytes(hex: String): ByteArray =
        hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    /** เข้ารหัส plaintext → JSON { iv, ciphertext } (base64, ไม่ตัดบรรทัด) */
    fun encrypt(plaintext: String): JSONObject {
        val iv = ByteArray(16).also { random.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), IvParameterSpec(iv))
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val b64 = Base64.getEncoder()
        return JSONObject().apply {
            put("iv", b64.encodeToString(iv))
            put("ciphertext", b64.encodeToString(ciphertext))
        }
    }

    /** ใช้ในการทดสอบ (round-trip) */
    fun decrypt(payload: JSONObject): String {
        val d = Base64.getDecoder()
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(keyBytes, "AES"),
            IvParameterSpec(d.decode(payload.getString("iv")))
        )
        return String(cipher.doFinal(d.decode(payload.getString("ciphertext"))), Charsets.UTF_8)
    }
}
