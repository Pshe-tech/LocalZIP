package com.aistudio.sevenzipmobile.data.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.aistudio.sevenzipmobile.data.engine.replaceFileAtomically
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.inject.Inject
import javax.inject.Singleton

data class EncryptedSecret(
    val ivBase64: String,
    val ciphertextBase64: String,
)

@Singleton
class KeystoreCipher(
    private val fallbackKeyDir: File,
    private val forceFallbackForTesting: Boolean = false,
) {

    @Inject
    constructor(
        @ApplicationContext context: Context,
    ) : this(
        fallbackKeyDir = File(context.noBackupFilesDir, FALLBACK_DIR_NAME),
        forceFallbackForTesting = false,
    )

    private val secureRandom = SecureRandom()

    @Synchronized
    fun encrypt(password: CharArray): EncryptedSecret {
        val plainBytes = encodeUtf8(password)
        try {
            if (!forceFallbackForTesting) {
                runCatching { encryptWithAndroidKeystore(plainBytes) }
                    .getOrNull()
                    ?.let { return it }
            }
            return encryptWithFallbackKey(plainBytes)
        } finally {
            plainBytes.fill(0)
        }
    }

    @Synchronized
    fun decrypt(ivBase64: String, ciphertextBase64: String): CharArray {
        val ciphertext = Base64.getDecoder().decode(ciphertextBase64)
        val plainBytes = when {
            ivBase64.startsWith(PREFIX_FALLBACK) -> {
                val iv = Base64.getDecoder().decode(ivBase64.removePrefix(PREFIX_FALLBACK))
                decryptBytes(getOrCreateFallbackSecretKey(), iv, ciphertext)
            }
            ivBase64.startsWith(PREFIX_KEYSTORE) -> {
                val iv = Base64.getDecoder().decode(ivBase64.removePrefix(PREFIX_KEYSTORE))
                decryptBytes(getOrCreateKeystoreKey(forceRecreate = false), iv, ciphertext)
            }
            else -> {
                val iv = Base64.getDecoder().decode(ivBase64)
                decryptBytes(getOrCreateKeystoreKey(forceRecreate = false), iv, ciphertext)
            }
        }
        return try {
            decodeUtf8(plainBytes)
        } finally {
            plainBytes.fill(0)
        }
    }

    private fun encryptWithAndroidKeystore(plainBytes: ByteArray): EncryptedSecret {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        val initialized = runCatching {
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKeystoreKey(forceRecreate = false))
        }
        if (initialized.isFailure) {
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKeystoreKey(forceRecreate = true))
        }
        val encrypted = cipher.doFinal(plainBytes)
        val encoder = Base64.getEncoder()
        return EncryptedSecret(
            ivBase64 = PREFIX_KEYSTORE + encoder.encodeToString(cipher.iv),
            ciphertextBase64 = encoder.encodeToString(encrypted),
        )
    }

    private fun encryptWithFallbackKey(plainBytes: ByteArray): EncryptedSecret {
        val secretKey = getOrCreateFallbackSecretKey()
        val iv = ByteArray(GCM_IV_LENGTH_BYTES).also(secureRandom::nextBytes)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
        val encrypted = cipher.doFinal(plainBytes)
        val encoder = Base64.getEncoder()
        return EncryptedSecret(
            ivBase64 = PREFIX_FALLBACK + encoder.encodeToString(iv),
            ciphertextBase64 = encoder.encodeToString(encrypted),
        )
    }

    private fun decryptBytes(secretKey: SecretKey, iv: ByteArray, ciphertext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
        return cipher.doFinal(ciphertext)
    }

    private fun getOrCreateKeystoreKey(forceRecreate: Boolean): SecretKey {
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
            .setKeySize(AES_KEY_BITS)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    private fun getOrCreateFallbackSecretKey(): SecretKey {
        if (!fallbackKeyDir.exists()) {
            fallbackKeyDir.mkdirs()
            restrictPermissions(fallbackKeyDir)
        }
        val keyFile = File(fallbackKeyDir, FALLBACK_KEY_FILE)
        val existingBytes = runCatching {
            if (keyFile.exists()) keyFile.readBytes() else null
        }.getOrNull()

        if (existingBytes != null && existingBytes.size == FALLBACK_KEY_BYTES) {
            return try {
                SecretKeySpec(existingBytes, "AES")
            } finally {
                existingBytes.fill(0)
            }
        }

        val generated = ByteArray(FALLBACK_KEY_BYTES).also(secureRandom::nextBytes)
        val staged = File.createTempFile(".pwd_key_", ".tmp", fallbackKeyDir)
        return try {
            staged.writeBytes(generated)
            restrictPermissions(staged)
            replaceFileAtomically(staged, keyFile)
            restrictPermissions(keyFile)
            SecretKeySpec(generated, "AES")
        } finally {
            generated.fill(0)
            if (staged.exists()) {
                staged.delete()
            }
        }
    }

    private fun restrictPermissions(file: File) {
        runCatching {
            file.setReadable(false, false)
            file.setReadable(true, true)
            file.setWritable(false, false)
            file.setWritable(true, true)
            if (file.isDirectory) {
                file.setExecutable(false, false)
                file.setExecutable(true, true)
            }
        }
    }

    private fun encodeUtf8(chars: CharArray): ByteArray {
        val byteBuffer = Charsets.UTF_8.encode(CharBuffer.wrap(chars))
        return ByteArray(byteBuffer.remaining()).also { byteBuffer.get(it) }
    }

    private fun decodeUtf8(bytes: ByteArray): CharArray {
        val charBuffer = Charsets.UTF_8.decode(ByteBuffer.wrap(bytes))
        return CharArray(charBuffer.remaining()).also { charBuffer.get(it) }
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "sevenzip_mobile_transient_pwd_key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val AES_KEY_BITS = 256
        const val FALLBACK_KEY_BYTES = 32
        const val GCM_IV_LENGTH_BYTES = 12
        const val GCM_TAG_LENGTH_BITS = 128
        const val FALLBACK_DIR_NAME = "keystore_fallback"
        const val FALLBACK_KEY_FILE = ".transient_pwd.key"
        const val PREFIX_KEYSTORE = "ks:"
        const val PREFIX_FALLBACK = "fb:"
    }
}
