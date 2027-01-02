package com.nuvio.tv.ui.screens.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.data.mediaserver.ServerConnection
import com.nuvio.tv.data.mediaserver.ServerException
import com.nuvio.tv.data.mediaserver.ServerFailure
import com.nuvio.tv.data.mediaserver.ServerProvider
import com.nuvio.tv.data.mediaserver.ServerRepository
import com.nuvio.tv.data.mediaserver.ServersUiState
import com.nuvio.tv.data.mediaserver.serverFailure
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class ServerSignInState(
    val connecting: Boolean = false,
    val error: ServerFailure? = null,
    /** To be typed on a device that is signed in. */
    val code: String? = null,
    /** This server does not let anybody in with a code. */
    val noCode: Boolean = false,
    /** The account has no sign-in for it that still works. */
    val notInAccount: Boolean = false
)

@HiltViewModel
class MediaServersViewModel @Inject constructor(
    private val repository: ServerRepository
) : ViewModel() {
    val uiState: StateFlow<ServersUiState> = repository.uiState

    val providers: List<ServerProvider>
        get() = repository.providers

    private val mutableSignIn = MutableStateFlow(ServerSignInState())
    val signIn: StateFlow<ServerSignInState> = mutableSignIn.asStateFlow()

    private val mutableRefreshing = MutableStateFlow<String?>(null)
    val refreshing: StateFlow<String?> = mutableRefreshing.asStateFlow()

    val plexSignIn: PlexSignInFlow by lazy { PlexSignInFlow(repository, viewModelScope) }
    /** Withdrawing an unused code and ending an unsaved sign-in still run after this screen is gone. */
    private val cleanupScope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.IO) }

    val siloSignIn: SiloSignInFlow by lazy { SiloSignInFlow(repository, viewModelScope, cleanupScope) }

    init {
        repository.ensureLoaded()
    }

    fun provider(connection: ServerConnection): ServerProvider? = repository.provider(connection)

    private var byCode: kotlinx.coroutines.Job? = null

    fun connectByCode(provider: ServerProvider, address: String, onConnected: (ServerConnection) -> Unit) {
        byCode?.cancel()
        mutableSignIn.value = ServerSignInState(connecting = true)
        byCode = viewModelScope.launch {
            try {
                val ticket = provider.signInCode(address)
                if (ticket == null) {
                    mutableSignIn.value = ServerSignInState(noCode = true)
                    return@launch
                }
                mutableSignIn.value = ServerSignInState(code = ticket.code)
                val connection = repository.connect(provider) {
                    var signedIn = provider.signInWithCode(ticket)
                    while (signedIn == null) {
                        kotlinx.coroutines.delay(3_000)
                        signedIn = provider.signInWithCode(ticket)
                    }
                    signedIn
                }
                mutableSignIn.value = ServerSignInState()
                onConnected(connection)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                mutableSignIn.value = ServerSignInState(error = (error as? ServerException)?.failure ?: ServerFailure.FAILED)
            }
        }
    }

    /** Without a password: another device of this account is signed in. */
    fun signInFromAccount(connection: ServerConnection, onConnected: (ServerConnection) -> Unit) {
        if (mutableSignIn.value.connecting) return
        mutableSignIn.value = ServerSignInState(connecting = true)
        viewModelScope.launch {
            try {
                val found = repository.signInFromAccount(connection.id)
                mutableSignIn.value = ServerSignInState(notInAccount = !found)
                if (found) onConnected(connection)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                mutableSignIn.value = ServerSignInState(error = (error as? ServerException)?.failure ?: ServerFailure.FAILED)
            }
        }
    }

    /** Every device of the account gets the sign-in of this one. [onDone]: null when it worked. */
    fun signInEverywhere(connectionId: String, onDone: (ServerFailure?) -> Unit) {
        if (mutableRefreshing.value != null) return
        mutableRefreshing.value = connectionId
        viewModelScope.launch {
            try {
                onDone(if (repository.shareSignIn(connectionId)) null else ServerFailure.FAILED)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                onDone(error.serverFailure())
            } finally {
                mutableRefreshing.value = null
            }
        }
    }

    fun resetSignIn() {
        byCode?.cancel()
        mutableSignIn.value = ServerSignInState()
    }

    fun connect(
        provider: ServerProvider,
        address: String,
        username: String,
        password: String,
        onConnected: (ServerConnection) -> Unit
    ) {
        if (mutableSignIn.value.connecting) return
        mutableSignIn.value = ServerSignInState(connecting = true)
        viewModelScope.launch {
            try {
                val connection = repository.connect(provider, address, username.trim(), password)
                mutableSignIn.value = ServerSignInState()
                onConnected(connection)
            } catch (error: CancellationException) {
                mutableSignIn.value = ServerSignInState()
                throw error
            } catch (error: ServerException) {
                mutableSignIn.value = ServerSignInState(error = error.failure)
            } catch (_: Exception) {
                mutableSignIn.value = ServerSignInState(error = ServerFailure.FAILED)
            }
        }
    }

    fun refreshLibraries(connectionId: String, onFailure: (ServerFailure) -> Unit) {
        if (mutableRefreshing.value != null) return
        mutableRefreshing.value = connectionId
        viewModelScope.launch {
            try {
                repository.refreshLibraries(connectionId)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                onFailure(error.serverFailure())
            } finally {
                mutableRefreshing.value = null
            }
        }
    }

    fun setEnabled(connectionId: String, enabled: Boolean) = repository.setEnabled(connectionId, enabled)

    fun setCatalogMetadata(connectionId: String, enabled: Boolean) = repository.setCatalogMetadata(connectionId, enabled)

    fun setImportWatchState(connectionId: String, enabled: Boolean) = repository.setImportWatchState(connectionId, enabled)

    fun setLibrarySelected(connectionId: String, libraryId: String, selected: Boolean) =
        repository.setLibrarySelected(connectionId, libraryId, selected)

    fun remove(connectionId: String) = repository.remove(connectionId)

    override fun onCleared() {
        plexSignIn.close()
        siloSignIn.close()
    }
}
