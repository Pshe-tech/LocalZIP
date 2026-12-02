package com.aistudio.sevenzipmobile.data.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

data class EncryptedSecret(
    val ivBase64: String,
    val ciphertextBase64: String,
)

@Singleton
class KeystoreCipher @Inject constructor() {

    fun encrypt(password: CharArray): EncryptedSecret {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        try {
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey(forceRecreate = false))
        } catch (_: Exception) {
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey(forceRecreate = true))
        }
        val byteBuffer = Charsets.UTF_8.encode(CharBuffer.wrap(password))
        val plainBytes = ByteArray(byteBuffer.remaining())
        byteBuffer.get(plainBytes)
        return try {
            val encrypted = cipher.doFinal(plainBytes)
            EncryptedSecret(
                ivBase64 = Base64.encodeToString(cipher.iv, Base64.NO_WRAP),
                ciphertextBase64 = Base64.encodeToString(encrypted, Base64.NO_WRAP),
            )
        } finally {
            plainBytes.fill(0)
        }
    }

    fun decrypt(ivBase64: String, ciphertextBase64: String): CharArray {
        val secretKey = getOrCreateKey(forceRecreate = false)
        val iv = Base64.decode(ivBase64, Base64.NO_WRAP)
        val ciphertext = Base64.decode(ciphertextBase64, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
        val plainBytes = cipher.doFinal(ciphertext)
        return try {
            val charBuffer = Charsets.UTF_8.decode(ByteBuffer.wrap(plainBytes))
            CharArray(charBuffer.remaining()).also { charBuffer.get(it) }
        } finally {
            plainBytes.fill(0)
        }
    }

    @Synchronized
    private fun getOrCreateKey(forceRecreate: Boolean): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        if (forceRecreate) {
            runCatching { keyStore.deleteEntry(KEY_ALIAS) }
        } else {
            val existing = runCatching { keyStore.getKey(KEY_ALIAS, null) as? SecretKey }.getOrNull()
            if (existing != null) return existing
        }

        val keyGenerator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            ANDROID_KEYSTORE,
        )
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "sevenzip_mobile_transient_pwd_key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_TAG_LENGTH_BITS = 128
    }
}
