package com.vulnspace.app.data.repository

import com.vulnspace.app.data.supabase.SupabaseApi
import io.github.jan.supabase.functions.functions
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.providers.builtin.Email
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.rpc
import io.ktor.client.statement.bodyAsText
import kotlinx.serialization.json.*
import java.util.Locale
import com.vulnspace.app.domain.model.JoinFailure
import io.github.jan.supabase.auth.exception.AuthRestException
import kotlinx.coroutines.CancellationException

class MemberAccountRepository {
    private suspend fun recoveryRequest(body: JsonObject): JsonObject {
        val response = SupabaseApi.client.functions.invoke("member-recovery", body)
        val result = Json.parseToJsonElement(response.bodyAsText()).jsonObject
        if (response.status.value !in 200..299) throw IllegalStateException(result["error"]?.jsonPrimitive?.content ?: "Recovery unavailable. Try again.")
        return result
    }
    suspend fun createRecoveryCode(password: String): String = recoveryRequest(buildJsonObject {
        put("action", "issue"); put("password", password)
    })["code"]!!.jsonPrimitive.content

    suspend fun recover(code: String): String {
        val result = recoveryRequest(buildJsonObject { put("action", "redeem"); put("code", code) })
        SupabaseApi.client.auth.verifyEmailOtp(type = io.github.jan.supabase.auth.OtpType.Email.RECOVERY,
            email = loginEmail(result["username"]!!.jsonPrimitive.content), token = result["otp"]!!.jsonPrimitive.content)
        return result["username"]!!.jsonPrimitive.content
    }
    suspend fun setRecoveredPassword(password: String) {
        require(password.length in 12..128) { "Use a password with 12–128 characters." }
        SupabaseApi.client.auth.updateUser { this.password = password }
    }
    suspend fun setRecoveryEmail(email: String, password: String) {
        recoveryRequest(buildJsonObject { put("action", "set_email"); put("email", email); put("password", password) })
    }
    suspend fun recoveryEmail(): String? = recoveryRequest(buildJsonObject { put("action", "status") })["email"]?.jsonPrimitive?.contentOrNull
    suspend fun verifyRecoveryEmail(code: String) {
        recoveryRequest(buildJsonObject { put("action", "verify_email"); put("code", code.trim()) })
    }
    suspend fun requestRecoveryEmail(username: String) {
        recoveryRequest(buildJsonObject { put("action", "request_email"); put("username", normalizedUsername(username)) })
    }
    suspend fun recoverWithEmail(username: String, code: String) {
        SupabaseApi.client.auth.verifyEmailOtp(type = io.github.jan.supabase.auth.OtpType.Email.RECOVERY,
            email = loginEmail(username), token = code.trim())
    }
    companion object {
        fun normalizedUsername(username: String) = username.trim().lowercase(Locale.ROOT)
        fun loginEmail(username: String) = "${normalizedUsername(username)}@members.vulnspace.invalid"
        fun validUsername(username: String) = Regex("^[a-zA-Z0-9_-]{3,24}$").matches(username.trim())
    }
    suspend fun join(code: String, username: String, password: String) {
        require(validUsername(username)) { "Use 3 to 24 letters, numbers, underscores or hyphens." }
        require(code.trim().isNotEmpty()) { "Enter an invite code." }
        val auth = SupabaseApi.client.auth
        auth.awaitInitialization()
        val needsCredentials = auth.currentUserOrNull()?.email.isNullOrBlank()
        if (needsCredentials) require(password.length in 12..128) { "Use a password with 12 to 128 characters." }
        try {
            if (auth.currentSessionOrNull() == null) auth.signInAnonymously()
        } catch (e: CancellationException) { throw e
        } catch (e: AuthRestException) {
            throw IllegalStateException(JoinFailure.authentication(e.errorCode?.value))
        } catch (_: Exception) {
            throw IllegalStateException(JoinFailure.authentication(null))
        }
        try {
            SupabaseApi.client.postgrest.rpc("join_community_atomic", buildJsonObject {
                put("p_code", code.trim().uppercase(Locale.ROOT)); put("p_username", normalizedUsername(username))
            })
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) {
            throw IllegalStateException(JoinFailure.invitation(e.message))
        }
        if (needsCredentials) {
            try { secureAccount(username, password)
            } catch (e: CancellationException) { throw e
            } catch (e: IllegalArgumentException) { throw e
            } catch (e: IllegalStateException) { throw e
            } catch (_: Exception) {
                throw IllegalStateException("Your invite was accepted, but account setup failed. Retry to finish setup.")
            }
        }
    }
    suspend fun secureAccount(username: String, password: String) {
        require(validUsername(username)) { "Use 3 to 24 letters, numbers, underscores or hyphens." }
        require(password.length in 12..128) { "Use a password with 12 to 128 characters." }
        val response = SupabaseApi.client.functions.invoke("configure-member-account", buildJsonObject {
            put("username", normalizedUsername(username)); put("password", password)
        })
        if (response.status.value !in 200..299) {
            val message = runCatching { Json.parseToJsonElement(response.bodyAsText()).jsonObject["error"]?.jsonPrimitive?.content }.getOrNull()
            throw IllegalStateException(message ?: "Could not secure your account. Please try again.")
        }
        SupabaseApi.client.auth.signInWith(Email) { email = loginEmail(username); this.password = password }
    }
    suspend fun leave(communityId: String) {
        SupabaseApi.client.postgrest.rpc("leave_community", buildJsonObject { put("p_community_id", communityId) })
    }
}

