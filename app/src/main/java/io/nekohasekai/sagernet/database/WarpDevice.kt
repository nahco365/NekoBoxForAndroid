package io.nekohasekai.sagernet.database

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import libcore.Libcore

// Room nodes only reference the local ID. The core requests credentials at dial time.
internal class WarpDevice(val id: String) {
    enum class State { Missing, Pending, Ready, Unreadable }

    companion object {
        private const val PROVIDER = "AndroidKeyStore"
        private const val TRANSFORM = "AES/GCM/NoPadding"
        private val validId = Regex("[0-9a-f]{32}")
        val validLicense = Regex("[a-zA-Z0-9]{8}-[a-zA-Z0-9]{8}-[a-zA-Z0-9]{8}")
        private fun directory(context: Context) = File(context.noBackupFilesDir, "warp")

        fun accounts(context: Context): List<String> = directory(context).listFiles().orEmpty()
            .filter { it.name.endsWith(".bin") || it.name.endsWith(".bin.bak") }
            .sortedBy { it.lastModified() }
            .map { it.name.substringBefore('.') }.filter { validId.matches(it) }.distinct()
    }

    init { require(validId.matches(id)) }
    private val alias = "nekobox.warp.v1.$id"

    private fun file(context: Context) = AtomicFile(File(directory(context), "$id.bin"))

    private fun key(create: Boolean): SecretKey {
        val store = KeyStore.getInstance(PROVIDER).apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        check(create)
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
        generator.init(KeyGenParameterSpec.Builder(
            alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).build())
        return generator.generateKey()
    }

    private fun read(context: Context): ByteArray? {
        val storage = file(context)
        val bytes = try {
            storage.readFully()
        } catch (e: java.io.FileNotFoundException) {
            if (storage.baseFile.exists() || File(storage.baseFile.path + ".bak").exists()) throw e
            return null
        }
        check(bytes.size > 28)
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.DECRYPT_MODE, key(false), GCMParameterSpec(128, bytes, 0, 12))
        return cipher.doFinal(bytes, 12, bytes.size - 12)
    }

    private fun write(context: Context, secret: SecretKey, record: ByteArray) {
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, secret)
        check(cipher.iv.size == 12)
        val bytes = cipher.iv + cipher.doFinal(record)
        val storage = file(context)
        val stream = storage.startWrite()
        try {
            stream.write(bytes)
            storage.finishWrite(stream)
        } catch (e: Exception) {
            storage.failWrite(stream)
            throw e
        }
        check(storage.readFully().contentEquals(bytes))
    }

    @Synchronized
    fun state(context: Context): State {
        return try {
            val record = read(context) ?: return State.Missing
            try {
                if (Libcore.usqueReady(record)) State.Ready else State.Pending
            } finally {
                record.fill(0)
            }
        } catch (_: Exception) {
            State.Unreadable
        }
    }

    @Synchronized
    fun register(context: Context, consent: Boolean) {
        check(consent && state(context) == State.Missing)
        val secret = key(true)
        val pending = try {
            Libcore.registerUsque(consent)
        } catch (e: Exception) {
            KeyStore.getInstance(PROVIDER).apply { load(null) }.deleteEntry(alias)
            throw e
        }
        try {
            write(context, secret, pending)
        } finally {
            pending.fill(0)
        }
        enroll(context)
    }

    @Synchronized
    fun enroll(context: Context) {
        val pending = checkNotNull(read(context))
        try {
            val device = Libcore.enrollUsque(pending)
            try {
                write(context, key(false), device)
            } finally {
                device.fill(0)
            }
        } finally {
            pending.fill(0)
        }
    }

    @Synchronized
    fun bind(context: Context, license: String) {
        require(validLicense.matches(license))
        val record = checkNotNull(read(context))
        try {
            val pending = Libcore.bindUsqueLicense(record, license)
            try {
                write(context, key(false), pending)
            } finally {
                pending.fill(0)
            }
        } finally {
            record.fill(0)
        }
        enroll(context)
    }

    @Synchronized
    fun record(context: Context): ByteArray = checkNotNull(read(context))

    @Synchronized
    fun test(context: Context, settings: String): String {
        val record = checkNotNull(read(context))
        return try {
            Libcore.probeWarp(record, settings)
        } finally {
            record.fill(0)
        }
    }

    @Synchronized
    fun forget(context: Context) {
        file(context).delete()
        check(state(context) == State.Missing)
        KeyStore.getInstance(PROVIDER).apply { load(null) }.deleteEntry(alias)
    }
}
