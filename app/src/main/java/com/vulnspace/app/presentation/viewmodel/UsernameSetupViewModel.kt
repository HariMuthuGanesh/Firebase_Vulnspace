package com.vulnspace.app.presentation.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vulnspace.app.data.repository.MemberAccountRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class UsernameSetupViewModel : ViewModel() {
    private val repository = MemberAccountRepository()
    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error
    fun submit(inviteCode: String, username: String, password: String, onSuccess: () -> Unit) {
        if (_isLoading.value) return
        viewModelScope.launch {
            _isLoading.value = true
            _error.value = null
            try {
                repository.join(inviteCode, username, password)
                onSuccess()
            } catch (e: CancellationException) { throw e
            } catch (e: IllegalArgumentException) { _error.value = e.message
            } catch (e: IllegalStateException) { _error.value = e.message
            } catch (_: Exception) {
                _error.value = "Could not join. Check the invite code and username, then try again."
            } finally { _isLoading.value = false }
        }
    }
}
