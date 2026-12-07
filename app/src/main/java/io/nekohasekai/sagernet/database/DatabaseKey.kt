package io.nekohasekai.sagernet.database

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.io.RandomAccessFile
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** One SQLCipher passphrase, wrapped by Android Keystore and shared by both app processes. */
internal object DatabaseKey {
    private const val ALIAS = "alink.profile-database.v1"
    private const val NONCE_SIZE = 12
    private const val SECRET_SIZE = 32

    fun passphrase(context: Context, databaseName: String): ByteArray {
        val directory = context.noBackupFilesDir
        val envelope = AtomicFile(File(directory, "profile-key"))
        return RandomAccessFile(File(directory, "profile-key.lock"), "rw").use { lock ->
            lock.channel.lock().use guarded@ {
                val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                if (envelope.baseFile.exists()) {
                    val bytes = envelope.readFully()
                    check(bytes.size == NONCE_SIZE + SECRET_SIZE + 16)
                    val key = store.getKey(ALIAS, null) as? SecretKey ?: error("Profile key unavailable")
                    cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 0, NONCE_SIZE))
                    return@guarded cipher.doFinal(bytes, NONCE_SIZE, bytes.size - NONCE_SIZE)
                }

                check(!context.getDatabasePath(databaseName).exists()) { "Profile database key unavailable" }
                val key = store.getKey(ALIAS, null) as? SecretKey ?: KeyGenerator
                    .getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
                        init(KeyGenParameterSpec.Builder(
                            ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                        ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                            .setKeySize(256).build())
                        generateKey()
                    }
                cipher.init(Cipher.ENCRYPT_MODE, key)
                check(cipher.iv.size == NONCE_SIZE)
                val passphrase = ByteArray(SECRET_SIZE).also(SecureRandom()::nextBytes)
                val stream = envelope.startWrite()
                try {
                    stream.write(cipher.iv)
                    stream.write(cipher.doFinal(passphrase))
                    envelope.finishWrite(stream)
                } catch (error: Exception) {
                    passphrase.fill(0)
                    envelope.failWrite(stream)
                    throw error
                }
                passphrase
            }
        }
    }
}
