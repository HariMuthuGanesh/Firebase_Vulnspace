package com.vulnspace.app.presentation.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vulnspace.app.data.supabase.SupabaseApi
import io.github.jan.supabase.functions.functions
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.OtpType
import io.github.jan.supabase.auth.providers.builtin.OTP
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import io.github.jan.supabase.auth.providers.Google
import io.github.jan.supabase.auth.providers.builtin.Email
import io.github.jan.supabase.auth.providers.builtin.IDToken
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
        val trimmedEmail = state.email.trim()
        if (!android.util.Patterns.EMAIL_ADDRESS.matcher(trimmedEmail).matches()) {
            _uiState.value = state.copy(errorMessage = "Please enter a valid email address.")
            return
        }
        viewModelScope.launch {
            _uiState.value = state.copy(isLoading = true, errorMessage = null, infoMessage = null)
            try {
                SupabaseApi.client.auth.signInWith(OTP) {
                    email = trimmedEmail
                    createUser = true
                }
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    infoMessage = "Verification code requested. Check your inbox and spam folder.",
                    resendSeconds = 60
                )
                repeat(60) {
                    delay(1000)
                    _uiState.value = _uiState.value.copy(resendSeconds = (_uiState.value.resendSeconds - 1).coerceAtLeast(0))
                }
            } catch (e: Exception) {
                val msg = e.message?.lowercase().orEmpty()
                val friendlyError = when {
                    msg.contains("over_email_send_rate_limit") || msg.contains("rate limit") || msg.contains("429") ->
                        "Email rate limit exceeded. Please wait a few minutes before requesting another code."
                    msg.contains("error sending confirmation email") || msg.contains("smtp") || msg.contains("provider") ->
                        "Email could not be delivered. Please ask the administrator to verify Supabase Custom SMTP settings."
                    msg.contains("network") || msg.contains("unable to resolve") || msg.contains("connect") ->
                        "Network error. Please check your internet connection."
                    msg.contains("signups not allowed") || msg.contains("signup_disabled") ->
                        "Signups are disabled. Please contact the platform administrator."
                    else -> e.message ?: "Could not send verification code. Please try again."
                }
                _uiState.value = _uiState.value.copy(isLoading = false, errorMessage = friendlyError)
            }
        }
    }

    fun verifyEmailCode(onForceCreatePassword: () -> Unit, onSuccess: () -> Unit) {
        val state = _uiState.value
        if (state.isLoading || state.isGoogleLoading) return
        val trimmedEmail = state.email.trim()
        val trimmedCode = state.code.trim()
        if (trimmedEmail.isBlank() || trimmedCode.length !in 6..10) {
            _uiState.value = state.copy(errorMessage = "Enter your email and the 6–10 digit code from your email.")
            return
        }
        viewModelScope.launch {
            _uiState.value = state.copy(isLoading = true, errorMessage = null, infoMessage = null)
            try {
                try {
                    SupabaseApi.client.auth.verifyEmailOtp(
                        type = OtpType.Email.EMAIL,
                        email = trimmedEmail,
                        token = trimmedCode
                    )
                } catch (verifyEx: Exception) {
                    val verifyMsg = verifyEx.message?.lowercase().orEmpty()
                    if (verifyMsg.contains("invalid") || verifyMsg.contains("expired")) {
                        SupabaseApi.client.auth.verifyEmailOtp(
                            type = OtpType.Email.SIGNUP,
                            email = trimmedEmail,
                            token = trimmedCode
                        )
                    } else {
                        throw verifyEx
                    }
                }
                _uiState.value = _uiState.value.copy(code = "")
                handleClaimHeadGrant(onForceCreatePassword, onSuccess)
            } catch (e: Exception) {
                val msg = e.message?.lowercase().orEmpty()
                val friendlyError = when {
                    msg.contains("expired") ->
                        "Verification code has expired. Please request a fresh code."
                    msg.contains("invalid") || msg.contains("token") ->
                        "Incorrect verification code. Please check your email and try again."
                    msg.contains("429") || msg.contains("rate") ->
                        "Too many verification attempts. Please wait a moment before trying again."
                    msg.contains("network") || msg.contains("unable to resolve") ->
                        "Network error. Please check your internet connection."
                    else -> e.message ?: "Verification failed. Please check the code or request a new one."
                }
                _uiState.value = _uiState.value.copy(isLoading = false, errorMessage = friendlyError)
            }
        }
    }

    fun signInWithPassword(
        onForceCreatePassword: () -> Unit,
        onSuccess: () -> Unit
    ) {
        val state = _uiState.value
        val trimmedEmail = state.email.trim()
        if (trimmedEmail.isBlank() || state.password.isBlank()) {
            _uiState.value = state.copy(errorMessage = "Please enter both email and password.")
            return
        }

        viewModelScope.launch {
            _uiState.value = state.copy(isLoading = true, errorMessage = null)
            try {
                SupabaseApi.client.auth.signInWith(Email) {
                    email = trimmedEmail
                    password = state.password
                }

                // Call claim-head-grant to verify grant / membership and check password_configured
                handleClaimHeadGrant(
                    onForceCreatePassword = onForceCreatePassword,
                    onSuccess = onSuccess
                )
            } catch (e: Exception) {
                val msg = e.message?.lowercase().orEmpty()
                val friendlyError = when {
                    msg.contains("invalid login") || msg.contains("invalid_grant") || msg.contains("invalid credential") ->
                        "Incorrect password or no password set yet. Use Option 1 (One-Time Code) to sign in and set your initial password."
                    msg.contains("email not confirmed") ->
                        "Email is not verified yet. Please use Option 1 (One-Time Code) to verify."
                    msg.contains("rate") || msg.contains("429") ->
                        "Too many login attempts. Please wait a few minutes before trying again."
                    msg.contains("network") || msg.contains("unable to resolve") ->
                        "Network error. Please check your internet connection."
                    else -> e.message ?: "Authentication failed. Please check your credentials."
                }
                _uiState.value = state.copy(
                    isLoading = false,
                    errorMessage = friendlyError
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
                try {
                    SupabaseApi.client.auth.signOut()
                } catch (_: Exception) {}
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
            try {
                SupabaseApi.client.auth.signOut()
            } catch (_: Exception) {}
            _uiState.value = _uiState.value.copy(
                isLoading = false,
                isGoogleLoading = false,
                errorMessage = sanitizeErrorMessage(e.message)
            )
        }
    }

    private fun sanitizeErrorMessage(rawMessage: String?): String {
        val msg = rawMessage.orEmpty().lowercase()
        return when {
            msg.contains("rate limit") || msg.contains("429") ->
                "Rate limit exceeded. Please wait a few minutes before trying again."
            msg.contains("invalid or expired session") || msg.contains("401") || msg.contains("unauthorized") ->
                "Session expired or unauthorized. Please sign in again."
            msg.contains("no unclaimed community head grant") || msg.contains("no approved") ->
                "No approved Community Head application found for this email address."
            msg.contains("network") || msg.contains("unable to resolve") ->
                "Network error. Please check your internet connection."
            else -> "Could not complete Community Head sign-in. Please retry; if it continues, contact the admin."
        }
    }
}
