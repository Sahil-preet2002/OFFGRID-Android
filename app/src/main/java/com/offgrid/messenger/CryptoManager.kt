package com.offgrid.messenger

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PublicKey
import java.security.spec.MGF1ParameterSpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource
import javax.crypto.SecretKey

/**
 * Hybrid encryption: AES-256-GCM encrypts each message; RSA-OAEP wraps its random AES key.
 * Private identity key remains in Android Keystore and is never sent to relay peers.
 */
class CryptoManager {
    private val alias = "offgrid_identity_rsa_v1"
    private val oaep = OAEPParameterSpec(
        "SHA-256", "MGF1", MGF1ParameterSpec.SHA1, PSource.PSpecified.DEFAULT
    )

    init { ensureIdentity() }

    @Synchronized private fun ensureIdentity() {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (store.containsAlias(alias)) return
        val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore")
        generator.initialize(
            KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setKeySize(3072)
                .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA1)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_RSA_OAEP)
                .build()
        )
        generator.generateKeyPair()
    }

    fun publicKeyBase64(): String {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val certificate = store.getCertificate(alias)
            ?: throw IllegalStateException("OFFGRID identity key is unavailable")
        return Base64.encodeToString(certificate.publicKey.encoded, Base64.NO_WRAP)
    }

    fun fingerprint(publicKeyBase64: String): String {
        val bytes = Base64.decode(publicKeyBase64, Base64.DEFAULT)
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.take(8).joinToString(":") { "%02X".format(it) }
    }

    fun encryptFor(recipientPublicKeyBase64: String, plaintext: String): JSONObject {
        val encoded = Base64.decode(recipientPublicKeyBase64, Base64.DEFAULT)
        val publicKey: PublicKey = KeyFactory.getInstance("RSA")
            .generatePublic(X509EncodedKeySpec(encoded))
        val keyGenerator = KeyGenerator.getInstance("AES").apply { init(256) }
        val aesKey: SecretKey = keyGenerator.generateKey()
        val iv = ByteArray(12).also { java.security.SecureRandom().nextBytes(it) }
        val aes = Cipher.getInstance("AES/GCM/NoPadding")
        aes.init(Cipher.ENCRYPT_MODE, aesKey, GCMParameterSpec(128, iv))
        val ciphertext = aes.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val wrap = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding")
        wrap.init(Cipher.ENCRYPT_MODE, publicKey, oaep)
        val wrappedKey = wrap.doFinal(aesKey.encoded)
        return JSONObject().apply {
            put("v", 1)
            put("key", Base64.encodeToString(wrappedKey, Base64.NO_WRAP))
            put("iv", Base64.encodeToString(iv, Base64.NO_WRAP))
            put("data", Base64.encodeToString(ciphertext, Base64.NO_WRAP))
        }
    }

    fun decrypt(envelope: JSONObject): String {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val privateKey = store.getKey(alias, null) as java.security.PrivateKey
        val unwrap = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding")
        unwrap.init(Cipher.DECRYPT_MODE, privateKey, oaep)
        val rawKey = unwrap.doFinal(Base64.decode(envelope.getString("key"), Base64.DEFAULT))
        val aesKey = javax.crypto.spec.SecretKeySpec(rawKey, "AES")
        val aes = Cipher.getInstance("AES/GCM/NoPadding")
        aes.init(
            Cipher.DECRYPT_MODE,
            aesKey,
            GCMParameterSpec(128, Base64.decode(envelope.getString("iv"), Base64.DEFAULT))
        )
        val clear = aes.doFinal(Base64.decode(envelope.getString("data"), Base64.DEFAULT))
        return String(clear, Charsets.UTF_8)
    }
}
