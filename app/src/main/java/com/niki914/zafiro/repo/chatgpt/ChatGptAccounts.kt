package com.niki914.zafiro.repo.chatgpt

import android.util.AtomicFile
import androidx.core.util.writeBytes
import com.google.crypto.tink.Aead
import com.google.crypto.tink.integration.android.AndroidKeystore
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
import java.util.UUID

@Serializable
internal class ChatGptSessions(
    val hostId: String,
    val entries: MutableMap<String, Registration> = mutableMapOf(),
) {
    fun encrypt(aead: Aead): ByteArray =
        aead.encrypt(Json.encodeToString(this).toByteArray(), byteArrayOf())

    companion object {
        fun decrypt(aead: Aead, bytes: ByteArray): ChatGptSessions =
            Json.decodeFromString(aead.decrypt(bytes, byteArrayOf()).decodeToString())
    }
}

// WHY: Only the configuration ID crosses into the settings store and its exports.
internal object ChatGptAccounts {
    private const val KEY = "zafiro.chatgpt.sessions"
    private val mutex = Mutex()

    private fun write(file: AtomicFile, accounts: ChatGptSessions) {
        file.writeBytes(accounts.encrypt(AndroidKeystore.getAead(KEY)))
    }

    private suspend fun <T> locked(block: (ChatGptSessions, AtomicFile) -> T): T = withContext(Dispatchers.IO) {
        mutex.withLock {
            val file = AtomicFile(File(XRepo.context().noBackupFilesDir, "chatgpt.bin"))
            val accounts = if (file.baseFile.exists()) {
                ChatGptSessions.decrypt(AndroidKeystore.getAead(KEY), file.readFully())
            } else {
                if (!AndroidKeystore.hasKey(KEY)) AndroidKeystore.generateNewAes256GcmKey(KEY)
                ChatGptSessions("urn:uuid:" + UUID.randomUUID()).also { write(file, it) }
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
