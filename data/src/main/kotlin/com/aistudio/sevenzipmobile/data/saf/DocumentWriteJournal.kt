package com.aistudio.sevenzipmobile.data.saf

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.DigestInputStream
import java.security.MessageDigest

/** A pending file contains the URI, the intended SHA-256, then the original document bytes. */
internal class DocumentWriteJournal(
    private val directory: File,
    private val openRead: (String) -> InputStream,
    private val openWrite: (String) -> OutputStream,
    private val identity: (String) -> String = { it },
) {
    @Synchronized
    fun replace(uri: String, source: File, write: (OutputStream) -> Unit) {
        directory.mkdirs()
        val pending = record(uri)
        if (pending.exists()) recover(pending, uri)
        val expected = source.inputStream().use(::digest)
        val preparing = File.createTempFile("saving-", ".tmp", directory)
        try {
            preparing.outputStream().use { file ->
                val data = DataOutputStream(file)
                data.writeUTF(uri)
                data.write(expected)
                openRead(uri).use { it.copyTo(data) }
                file.fd.sync()
            }
            Files.move(preparing.toPath(), pending.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } finally {
            preparing.delete()
        }
        try {
            openWrite(uri).use(write)
            verify(uri, expected)
        } catch (failure: Exception) {
            try {
                recover(pending, uri, acceptCompleted = false)
            } catch (recoveryFailure: Exception) {
                failure.addSuppressed(recoveryFailure)
            }
            throw failure
        }
        Files.delete(pending.toPath())
    }

    @Synchronized
    fun recoverPending() {
        directory.listFiles()?.forEach { file ->
            when (file.extension) {
                "tmp" -> file.delete()
                "pending" -> try {
                    recover(file)
                } catch (_: Exception) {
                    // Keep the original until the provider is available again.
                }
            }
        }
    }

    @Synchronized
    fun open(uri: String): InputStream {
        val pending = record(uri)
        if (pending.exists()) {
            try {
                recover(pending, uri)
            } catch (_: Exception) {
                val original = DataInputStream(pending.inputStream().buffered())
                try {
                    original.readUTF()
                    original.readFully(ByteArray(32))
                    return original
                } catch (failure: Exception) {
                    original.close()
                    throw failure
                }
            }
        }
        return openRead(uri)
    }

    @Synchronized
    fun delete(uri: String, deleteDocument: () -> Boolean): Boolean {
        val pending = record(uri)
        if (pending.exists()) recover(pending, uri)
        return deleteDocument()
    }

    private fun recover(pending: File, currentUri: String? = null, acceptCompleted: Boolean = true) {
        DataInputStream(pending.inputStream().buffered()).use { original ->
            val savedUri = original.readUTF()
            val uri = currentUri ?: savedUri
            val expected = ByteArray(32).also(original::readFully)
            if (!acceptCompleted || !openRead(uri).use(::digest).contentEquals(expected)) {
                val sha = MessageDigest.getInstance("SHA-256")
                openWrite(uri).use { DigestInputStream(original, sha).copyTo(it) }
                verify(uri, sha.digest())
            }
        }
        Files.delete(pending.toPath())
    }

    private fun verify(uri: String, expected: ByteArray) {
        if (!openRead(uri).use(::digest).contentEquals(expected)) {
            throw IOException("The document provider returned different bytes after saving")
        }
    }

    private fun record(uri: String): File {
        val hash = MessageDigest.getInstance("SHA-256").digest(identity(uri).toByteArray())
        return File(directory, hash.joinToString("") { "%02x".format(it) } + ".pending")
    }

    private fun digest(input: InputStream): ByteArray {
        val sha = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val size = input.read(buffer)
            if (size < 0) return sha.digest()
            sha.update(buffer, 0, size)
        }
    }
}
