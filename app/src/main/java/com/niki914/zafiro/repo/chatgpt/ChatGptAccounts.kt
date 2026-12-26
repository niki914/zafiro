package com.niki914.zafiro.repo.chatgpt

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import androidx.core.util.writeBytes
import com.niki914.zafiro.api.util.runCatchingCancellable
import com.niki914.zafiro.repo.XRepo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@Serializable
private class Accounts(
    val hostId: String,
    val entries: MutableMap<String, Registration> = mutableMapOf(),
)

// WHY: Only the configuration ID crosses into the settings store and its exports.
internal object ChatGptAccounts {
    private const val KEY = "zafiro.chatgpt.sessions"
    private val mutex = Mutex()

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY, null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(KEY, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .setKeySize(256).build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            .apply { init(spec) }.generateKey()
    }

    private fun read(file: AtomicFile): Accounts =
        Json.decodeFromString(SessionCipher.decrypt(key(), file.readFully()).decodeToString())

    private fun write(file: AtomicFile, accounts: Accounts) {
        file.writeBytes(SessionCipher.encrypt(key(), Json.encodeToString(accounts).toByteArray()))
    }

    private suspend fun <T> locked(block: (Accounts, AtomicFile) -> T): T = withContext(Dispatchers.IO) {
        mutex.withLock {
            val file = AtomicFile(File(XRepo.context().noBackupFilesDir, "chatgpt.bin"))
            val accounts = if (file.baseFile.exists()) read(file) else {
                Accounts("urn:uuid:" + UUID.randomUUID()).also { write(file, it) }
            }
            block(accounts, file)
        }
    }

    suspend fun hostId() = locked { accounts, _ -> accounts.hostId }

    suspend fun get(id: String) = locked { accounts, _ -> accounts.entries[id] }

    suspend fun save(id: String, registration: Registration) = locked { accounts, file ->
        accounts.entries[id] = registration
        write(file, accounts)
    }

    suspend fun discardDraft(id: String) = locked { accounts, file ->
        if (accounts.entries.remove(id) != null) write(file, accounts)
    }

    suspend fun accessToken(id: String): String = locked { accounts, file ->
        val registration = accounts.entries[id] ?: throw SignInRequired()
        val tokens = registration.credentials ?: throw SignInRequired()
        if (tokens.expiresAt > System.currentTimeMillis() + 60_000) return@locked tokens.accessToken
        val renewed = try {
            ChatGptOAuth.refresh(registration)
        } catch (failure: PlanPermissionMissing) {
            accounts.entries[id] = registration.copy(credentials = null)
            write(file, accounts)
            throw failure
        } catch (failure: SignInRequired) {
            accounts.entries[id] = registration.copy(credentials = null)
            write(file, accounts)
            throw failure
        }
        accounts.entries[id] = renewed
        write(file, accounts)
        checkNotNull(renewed.credentials).accessToken
    }

    suspend fun signOut(id: String, forget: Boolean = false) {
        val registration = locked { accounts, file ->
            val saved = accounts.entries[id] ?: return@locked null
            if (forget) accounts.entries.remove(id) else accounts.entries[id] = saved.copy(credentials = null)
            write(file, accounts)
            saved
        } ?: return
        withContext(Dispatchers.IO) { runCatchingCancellable { ChatGptOAuth.revoke(registration) } }
    }
}

// WHY: Android Keystore generates a fresh IV for every write. Only decryption accepts a stored IV.
internal object SessionCipher {
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128

    fun encrypt(key: SecretKey, plaintext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        check(iv.size == IV_BYTES)
        return iv + cipher.doFinal(plaintext)
    }

    fun decrypt(key: SecretKey, bytes: ByteArray): ByteArray {
        require(bytes.size >= IV_BYTES + TAG_BITS / 8)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, bytes, 0, IV_BYTES))
        return cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES)
    }
}
