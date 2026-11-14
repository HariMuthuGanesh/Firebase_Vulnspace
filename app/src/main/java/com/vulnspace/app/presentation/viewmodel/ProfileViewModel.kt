package com.vulnspace.app.presentation.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vulnspace.app.data.repository.MemberAccountRepository
import com.vulnspace.app.data.supabase.SupabaseApi
import io.github.jan.supabase.gotrue.auth
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException

data class ProfileUiState(val busy: Boolean = false, val error: String? = null, val secured: Boolean = false, val recoveryCode: String? = null,
    val emailPending: Boolean = false, val emailVerified: Boolean = false, val recoveryEmail: String? = null)
class ProfileViewModel : ViewModel() {
    private val repository = MemberAccountRepository()
    private val state = MutableStateFlow(ProfileUiState(secured = !SupabaseApi.client.auth.currentUserOrNull()?.email.isNullOrBlank()))
    val uiState = state.asStateFlow()
    fun createRecoveryCode(password: String) = runAction {
        state.value = state.value.copy(recoveryCode = repository.createRecoveryCode(password))
    }
    fun clearRecoveryCode() { state.value = state.value.copy(recoveryCode = null) }
    fun setRecoveryEmail(email: String, password: String) = runAction {
        repository.setRecoveryEmail(email, password)
        state.value = state.value.copy(emailPending = true, emailVerified = false)
    }
    fun verifyRecoveryEmail(code: String) = runAction {
        repository.verifyRecoveryEmail(code)
        state.value = state.value.copy(emailPending = false, emailVerified = true, recoveryEmail = repository.recoveryEmail())
    }
    fun loadRecoveryEmail() = runAction { state.value = state.value.copy(recoveryEmail = repository.recoveryEmail()) }
    fun restartRecoveryEmail() { state.value = state.value.copy(emailPending = false, error = null) }
    fun secure(username: String, password: String) = runAction {
        repository.secureAccount(username, password)
        state.value = state.value.copy(secured = true)
    }
    fun leave(communityId: String, onSuccess: () -> Unit) = runAction {
        check(state.value.secured) { "Create a password before leaving." }
        repository.leave(communityId)
        onSuccess()
    }
    private fun runAction(action: suspend () -> Unit) {
        if (state.value.busy) return
        viewModelScope.launch {
            state.value = state.value.copy(busy = true, error = null)
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (e: IllegalArgumentException) { state.value = state.value.copy(error = e.message) }
            catch (e: IllegalStateException) { state.value = state.value.copy(error = e.message) }
            catch (_: Exception) { state.value = state.value.copy(error = "Could not save changes. Please try again.") }
            finally { state.value = state.value.copy(busy = false) }
        }
    }
}
