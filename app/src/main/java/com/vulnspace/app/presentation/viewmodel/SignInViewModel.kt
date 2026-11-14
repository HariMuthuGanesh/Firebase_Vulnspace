package com.vulnspace.app.presentation.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vulnspace.app.data.supabase.SupabaseApi
import io.github.jan.supabase.gotrue.auth
import io.github.jan.supabase.gotrue.providers.builtin.Email
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class SignInState(
    val email: String = "",
    val password: String = "",
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    val recovering: Boolean = false,
    val recoveryCode: String = "",
    val recoveryVerified: Boolean = false,
    val useBackupCode: Boolean = false,
    val recoveryMessage: String? = null
)

class SignInViewModel : ViewModel() {
    private val _uiState = MutableStateFlow(SignInState())
    val uiState: StateFlow<SignInState> = _uiState.asStateFlow()

    fun toggleRecovery() {
        if (!_uiState.value.isLoading) _uiState.value = SignInState(recovering = !_uiState.value.recovering)
    }
    fun onRecoveryCodeChange(code: String) { _uiState.value = _uiState.value.copy(recoveryCode = code, errorMessage = null) }
    fun toggleRecoveryMethod() {
        if (!_uiState.value.isLoading && !_uiState.value.recoveryVerified) _uiState.value = _uiState.value.copy(
            useBackupCode = !_uiState.value.useBackupCode, recoveryCode = "", errorMessage = null, recoveryMessage = null)
    }
    fun requestRecoveryEmail() {
        val current = _uiState.value
        if (current.isLoading || current.email.isBlank()) return
        _uiState.value = current.copy(isLoading = true, errorMessage = null)
        viewModelScope.launch {
            try {
                com.vulnspace.app.data.repository.MemberAccountRepository().requestRecoveryEmail(current.email)
                _uiState.value = _uiState.value.copy(recoveryMessage = "If a verified recovery email is set up, a code will arrive shortly.")
            } catch (e: kotlinx.coroutines.CancellationException) { throw e
            } catch (_: Exception) { _uiState.value = _uiState.value.copy(errorMessage = "Could not request recovery. Try again later.")
            } finally { _uiState.value = _uiState.value.copy(isLoading = false) }
        }
    }
    fun recover(onSuccess: () -> Unit) {
        if (_uiState.value.isLoading) return
        val current = _uiState.value
        if (current.password.length !in 12..128) {
            _uiState.value = current.copy(errorMessage = "Use a password with 12–128 characters."); return
        }
        _uiState.value = current.copy(isLoading = true, errorMessage = null)
        viewModelScope.launch {
            try {
                val repository = com.vulnspace.app.data.repository.MemberAccountRepository()
                if (!current.recoveryVerified) {
                    val username = if (current.useBackupCode) repository.recover(current.recoveryCode) else {
                        repository.recoverWithEmail(current.email, current.recoveryCode); current.email
                    }
                    _uiState.value = _uiState.value.copy(email = username, recoveryVerified = true, recoveryCode = "")
                }
                repository.setRecoveredPassword(current.password)
                _uiState.value = SignInState()
                onSuccess()
            } catch (e: kotlinx.coroutines.CancellationException) { throw e
            } catch (e: IllegalStateException) {
                _uiState.value = _uiState.value.copy(isLoading = false, errorMessage = e.message)
            } catch (_: Exception) {
                _uiState.value = _uiState.value.copy(isLoading = false, errorMessage = "Could not finish recovery. Please retry.")
            }
        }
    }

    fun onEmailChange(email: String) {
        _uiState.value = _uiState.value.copy(email = email, errorMessage = null)
    }

    fun onPasswordChange(password: String) {
        _uiState.value = _uiState.value.copy(password = password, errorMessage = null)
    }

    fun signIn(onSuccess: () -> Unit) {
        val state = _uiState.value
        if (state.isLoading || state.email.isBlank() || state.password.isBlank()) return

        _uiState.value = state.copy(isLoading = true, errorMessage = null)

        viewModelScope.launch {
            try {
                SupabaseApi.client.auth.signInWith(Email) {
                    email = com.vulnspace.app.data.repository.MemberAccountRepository.loginEmail(state.email)
                    password = state.password
                }
                _uiState.value = _uiState.value.copy(isLoading = false)
                onSuccess()
            } catch (e: kotlinx.coroutines.CancellationException) { throw e
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    errorMessage = "Invalid username or password. Please try again."
                )
            }
        }
    }
}
