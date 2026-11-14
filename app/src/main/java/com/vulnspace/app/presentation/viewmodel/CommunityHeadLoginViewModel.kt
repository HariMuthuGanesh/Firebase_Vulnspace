package com.vulnspace.app.presentation.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vulnspace.app.data.supabase.SupabaseApi
import io.github.jan.supabase.functions.functions
import io.github.jan.supabase.gotrue.auth
import io.github.jan.supabase.gotrue.OtpType
import io.github.jan.supabase.gotrue.providers.builtin.OTP
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import io.github.jan.supabase.gotrue.providers.Google
import io.github.jan.supabase.gotrue.providers.builtin.Email
import io.github.jan.supabase.gotrue.providers.builtin.IDToken
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class CommunityHeadLoginState(
    val email: String = "",
    val password: String = "",
    val code: String = "",
    val infoMessage: String? = null,
    val resendSeconds: Int = 0,
    val isLoading: Boolean = false,
    val isGoogleLoading: Boolean = false,
    val errorMessage: String? = null
)

class CommunityHeadLoginViewModel : ViewModel() {
    private val _uiState = MutableStateFlow(CommunityHeadLoginState())
    val uiState: StateFlow<CommunityHeadLoginState> = _uiState.asStateFlow()

    fun onEmailChange(email: String) {
        _uiState.value = _uiState.value.copy(email = email, code = "", infoMessage = null, errorMessage = null)
    }

    fun onPasswordChange(password: String) {
        _uiState.value = _uiState.value.copy(password = password, errorMessage = null)
    }

    fun onCodeChange(code: String) {
        _uiState.value = _uiState.value.copy(code = code.filter { it in '0'..'9' }.take(10), errorMessage = null)
    }

    fun sendEmailCode() {
        val state = _uiState.value
        if (state.isLoading || state.isGoogleLoading || state.resendSeconds > 0) return
        if (!android.util.Patterns.EMAIL_ADDRESS.matcher(state.email.trim()).matches()) {
            _uiState.value = state.copy(errorMessage = "Enter your application email address.")
            return
        }
        viewModelScope.launch {
            _uiState.value = state.copy(isLoading = true, errorMessage = null, infoMessage = null)
            try {
                SupabaseApi.client.auth.signInWith(OTP) {
                    email = state.email.trim()
                }
                _uiState.value = _uiState.value.copy(isLoading = false, infoMessage = "Code requested. Check your inbox and spam folder, then enter the latest code.", resendSeconds = 60)
                repeat(60) {
                    delay(1000)
                    _uiState.value = _uiState.value.copy(resendSeconds = (_uiState.value.resendSeconds - 1).coerceAtLeast(0))
                }
            } catch (_: Exception) {
                _uiState.value = _uiState.value.copy(isLoading = false, errorMessage = "Could not send code. Wait a minute and retry. If it continues, ask the admin to check email delivery settings.")
            }
        }
    }

    fun verifyEmailCode(onForceCreatePassword: () -> Unit, onSuccess: () -> Unit) {
        val state = _uiState.value
        if (state.isLoading || state.isGoogleLoading) return
        if (state.email.isBlank() || state.code.length !in 6..10) {
            _uiState.value = state.copy(errorMessage = "Enter your email and the code from your latest email.")
            return
        }
        viewModelScope.launch {
            _uiState.value = state.copy(isLoading = true, errorMessage = null, infoMessage = null)
            try {
                SupabaseApi.client.auth.verifyEmailOtp(
                    type = OtpType.Email.EMAIL, email = state.email.trim(), token = state.code
                )
                _uiState.value = _uiState.value.copy(code = "")
                handleClaimHeadGrant(onForceCreatePassword, onSuccess)
            } catch (_: Exception) {
                _uiState.value = _uiState.value.copy(isLoading = false, errorMessage = "Code is invalid or expired. Enter the latest code or request a new one.")
            }
        }
    }

    fun signInWithPassword(
        onForceCreatePassword: () -> Unit,
        onSuccess: () -> Unit
    ) {
        val state = _uiState.value
        if (state.email.isBlank() || state.password.isBlank()) {
            _uiState.value = state.copy(errorMessage = "Please enter both email and password.")
            return
        }

        viewModelScope.launch {
            _uiState.value = state.copy(isLoading = true, errorMessage = null)
            try {
                SupabaseApi.client.auth.signInWith(Email) {
                    email = state.email.trim()
                    password = state.password
                }

                // Call claim-head-grant to verify grant / membership and check password_configured
                handleClaimHeadGrant(
                    onForceCreatePassword = onForceCreatePassword,
                    onSuccess = onSuccess
                )
            } catch (_: Exception) {
                _uiState.value = state.copy(
                    isLoading = false,
                    errorMessage = "Incorrect password or no password set yet. Use an email code to sign in."
                )
            }
        }
    }

    fun signInWithGoogle(
        idToken: String? = null,
        onForceCreatePassword: () -> Unit,
        onSuccess: () -> Unit
    ) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isGoogleLoading = true, errorMessage = null)
            try {
                if (!idToken.isNullOrBlank()) {
                    SupabaseApi.client.auth.signInWith(IDToken) {
                        this.idToken = idToken
                        provider = Google
                    }
                    handleClaimHeadGrant(
                        onForceCreatePassword = onForceCreatePassword,
                        onSuccess = onSuccess
                    )
                } else {
                    SupabaseApi.client.auth.signInWith(Google)
                    _uiState.value = _uiState.value.copy(isGoogleLoading = false)
                }
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isGoogleLoading = false,
                    errorMessage = sanitizeErrorMessage(e.message)
                )
            }
        }
    }

    private suspend fun handleClaimHeadGrant(
        onForceCreatePassword: () -> Unit,
        onSuccess: () -> Unit
    ) {
        val currentSession = SupabaseApi.client.auth.currentSessionOrNull()
        if (currentSession == null) {
            _uiState.value = _uiState.value.copy(
                isLoading = false,
                isGoogleLoading = false,
                errorMessage = "Please complete Google Sign-In or enter your password."
            )
            return
        }

        try {
            val claimResponse = SupabaseApi.client.functions.invoke(
                function = "claim-head-grant"
            )
            val responseText = claimResponse.bodyAsText()
            if (claimResponse.status.value !in 200..299) throw Exception("Claim unavailable")
            val result = Json.parseToJsonElement(responseText).jsonObject
            val isClaimed = result["claimed"]?.jsonPrimitive?.booleanOrNull == true
            val isAlreadyHead = result["already_head"]?.jsonPrimitive?.booleanOrNull == true
            val isPasswordConfigured = result["password_configured"]?.jsonPrimitive?.booleanOrNull == true

            if (!isClaimed && !isAlreadyHead) {
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    isGoogleLoading = false,
                    errorMessage = "No approved Community Head application found for this account. Please apply first."
                )
                return
            }

            _uiState.value = _uiState.value.copy(isLoading = false, isGoogleLoading = false)

            if (!isPasswordConfigured) {
                onForceCreatePassword()
            } else {
                onSuccess()
            }
        } catch (e: Exception) {
            _uiState.value = _uiState.value.copy(
                isLoading = false,
                isGoogleLoading = false,
                errorMessage = sanitizeErrorMessage(e.message)
            )
        }
    }

    private fun sanitizeErrorMessage(rawMessage: String?): String {
        val msg = rawMessage.orEmpty()
        return when {
            msg.contains("Invalid or expired session", ignoreCase = true) ||
            msg.contains("401", ignoreCase = true) ->
                "Session expired. Please sign in with your email and password."
            msg.contains("No unclaimed community head grant", ignoreCase = true) ->
                "No approved Community Head application found for this email address."
            else -> "Could not complete Community Head sign-in. Please retry; if it continues, contact the admin."
        }
    }
}
