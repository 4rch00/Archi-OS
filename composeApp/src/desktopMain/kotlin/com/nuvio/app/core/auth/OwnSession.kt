package com.nuvio.app.core.auth

import com.nuvio.app.core.network.SupabaseProvider
import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.features.iptv.IptvSourceStore
import com.nuvio.app.core.storage.DesktopSecretStore
import io.github.jan.supabase.auth.SessionManager
import io.github.jan.supabase.auth.SettingsSessionManager
import io.github.jan.supabase.auth.user.UserSession
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlinx.serialization.json.Json

/**
 * The sign-in, in a file of this app alone and locked for this Windows account. Its usual place on a PC is one
 * that every app built on the same code shares: two of them took turns in signing each other out.
 */
internal class OwnSession(private val folder: Path, private val before: suspend () -> UserSession?) : SessionManager {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val file get() = folder.resolve("session")
    private val moved get() = folder.resolve("moved")

    override suspend fun saveSession(session: UserSession) {
        runCatching {
            Files.createDirectories(folder)
            val next = Files.createTempFile(folder, "session-", ".tmp")
            try {
                IptvSourceStore.setOwnerOnly(next)
                Files.writeString(next, DesktopSecretStore.protect(json.encodeToString(UserSession.serializer(), session)))
                Files.move(next, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } finally {
                Files.deleteIfExists(next)
            }
            if (!Files.exists(moved)) Files.writeString(moved, "")
        }
    }

    override suspend fun loadSession(): UserSession? {
        val own = runCatching { Files.readString(file) }.getOrNull()?.let { text -> runCatching { json.decodeFromString(UserSession.serializer(), DesktopSecretStore.unprotect(text)) }.getOrNull() }
        if (own != null || Files.exists(moved)) return own
        // Once, with the first version that has a place of its own: nobody has to sign in again for it.
        return runCatching { before() }.getOrNull()?.also { saveSession(it) }
    }

    override suspend fun deleteSession() {
        runCatching {
            Files.createDirectories(folder)
            Files.writeString(moved, "")
            Files.deleteIfExists(file)
        }
    }

    companion object {
        fun use() {
            // Beside the app's data, so clearing that never takes the sign-in with it.
            val folder = DesktopStorage.rootDir.resolveSibling(DesktopStorage.rootDir.fileName.toString() + "-login")
            SupabaseProvider.ownSessions = { OwnSession(folder) { SettingsSessionManager().loadSession() } }
        }
    }
}
