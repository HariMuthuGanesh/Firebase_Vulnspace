package com.vulnspace.app.presentation.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vulnspace.app.data.supabase.SupabaseApi
import com.vulnspace.app.domain.model.AuditLog
import com.vulnspace.app.domain.model.Community
import com.vulnspace.app.domain.model.parseReviewFailure
import com.vulnspace.app.domain.model.ReviewFailure
import com.vulnspace.app.domain.model.HeadApplication
import com.vulnspace.app.ui.screens.AdminStats
import com.vulnspace.app.ui.screens.ApprovalResult
import com.vulnspace.app.ui.screens.DashboardState
import io.github.jan.supabase.functions.functions
import io.github.jan.supabase.gotrue.auth
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.realtime.PostgresAction
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.postgresChangeFlow
import io.github.jan.supabase.realtime.realtime
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

data class ApprovalConflict(val applicationId: String, val communityName: String)

class AdminViewModel : ViewModel() {
    private val _reviewingId = MutableStateFlow<String?>(null)
    val reviewingId = _reviewingId.asStateFlow()
    private val _applicationError = MutableStateFlow<String?>(null)
    val applicationError = _applicationError.asStateFlow()
    private val _approvalConflict = MutableStateFlow<ApprovalConflict?>(null)
    val approvalConflict = _approvalConflict.asStateFlow()
    private var retryReview: (() -> Unit)? = null

    fun clearApplicationError() {
        _applicationError.value = null
        _approvalConflict.value = null
        retryReview = null
    }

    fun retryApplicationAction() {
        val retry = retryReview
        if (retry != null) retry() else loadApplications()
    }

    fun replaceUnusedApproval(applicationId: String) = approveApplication(applicationId, true)


    private val _dashboardState = MutableStateFlow<DashboardState>(DashboardState.Loading)
    val dashboardState: StateFlow<DashboardState> = _dashboardState.asStateFlow()

    private val _stats = MutableStateFlow(AdminStats())
    val stats: StateFlow<AdminStats> = _stats.asStateFlow()

    private val _isStatsLoading = MutableStateFlow(false)
    val isStatsLoading: StateFlow<Boolean> = _isStatsLoading.asStateFlow()

    private val _applications = MutableStateFlow<List<HeadApplication>>(emptyList())
    val applications: StateFlow<List<HeadApplication>> = _applications.asStateFlow()

    private val _isApplicationsLoading = MutableStateFlow(false)
    val isApplicationsLoading: StateFlow<Boolean> = _isApplicationsLoading.asStateFlow()

    private val _auditLogs = MutableStateFlow<List<AuditLog>>(emptyList())
    val auditLogs: StateFlow<List<AuditLog>> = _auditLogs.asStateFlow()

    private val _isAuditLogsLoading = MutableStateFlow(false)
    val isAuditLogsLoading: StateFlow<Boolean> = _isAuditLogsLoading.asStateFlow()

    private val _communities = MutableStateFlow<List<Community>>(emptyList())
    val communities: StateFlow<List<Community>> = _communities.asStateFlow()

    private val _isCommunitiesLoading = MutableStateFlow(false)
    val isCommunitiesLoading: StateFlow<Boolean> = _isCommunitiesLoading.asStateFlow()

    private val _actionMessage = MutableStateFlow<String?>(null)
    val actionMessage: StateFlow<String?> = _actionMessage.asStateFlow()

    private val _approvalResult = MutableStateFlow<ApprovalResult?>(null)
    val approvalResult: StateFlow<ApprovalResult?> = _approvalResult.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    init {
        loadDashboardStats()
        subscribeToRealtimeUpdates()
    }

    fun refreshAll() {
        loadDashboardStats()
        loadApplications()
        loadAuditLogs()
        loadCommunities()
    }

    /**
     * Sanitizes errors to strictly prevent exposing URLs, Bearer tokens,
     * JWT access tokens, or internal database secrets, while preserving
     * meaningful server error messages (e.g. from Edge Functions or PostgREST).
     */
    private fun sanitizeErrorMessage(e: Throwable, defaultMessage: String): String {
        val raw = e.message.orEmpty()

        // Extract clean error message from JSON response payload {"error":"..."} or {"message":"..."}
        val serverError = Regex("\"(?:error|message)\"\\s*:\\s*\"([^\"]+)\"")
            .find(raw)?.groupValues?.get(1)

        // Strip any literal URL instead of nuking the whole message on "http"
        val target = (serverError ?: raw).replace(Regex("https?://\\S+"), "[redacted]")
        val lower = target.lowercase()

        return when {
            lower.contains("bearer ") || lower.contains("apikey") || lower.contains("eyj") ->
                defaultMessage
            lower.contains("permission denied") || lower.contains("42501") ->
                "Access denied: Missing database permissions. Run the latest SQL migration and verify your admin status."
            lower.contains("failed to fetch") || lower.contains("network") ||
                    lower.contains("timeout") ->
                "Network error: Please check your connection and try again."
            target.isNotBlank() && target.length < 240 && !target.contains("{") ->
                target
            else ->
                defaultMessage
        }
    }

    private fun responseString(body: String, key: String): String? =
        Regex("\\\"${Regex.escape(key)}\\\"\\s*:\\s*\\\"([^\\\"]*)\\\"")
            .find(body)
            ?.groupValues
            ?.getOrNull(1)

    fun clearErrorMessage() {
        _errorMessage.value = null
    }

    fun dismissApprovalResult() {
        _approvalResult.value = null
    }

    fun loadDashboardStats() {
        viewModelScope.launch {
            _isStatsLoading.value = true
            _errorMessage.value = null
            _dashboardState.value = DashboardState.Loading

            try {
                android.util.Log.d("AdminViewModel", "Dashboard stats request started")
                val currentUserId = SupabaseApi.client.auth.currentUserOrNull()?.id
                android.util.Log.d("AdminViewModel", "Current authenticated user UUID: $currentUserId")

                // 1. Pending applications count: status = PENDING
                val pendingApps = SupabaseApi.client.postgrest["head_applications"]
                    .select {
                        filter {
                            eq("status", "PENDING")
                        }
                    }
                    .decodeList<JsonObject>()
                val pendingCount = pendingApps.size

                // 2. Active communities count: status = ACTIVE
                val activeCommunities = SupabaseApi.client.postgrest["communities"]
                    .select {
                        filter {
                            eq("status", "ACTIVE")
                        }
                    }
                    .decodeList<JsonObject>()
                val communitiesCount = activeCommunities.size

                // 3. Active Community Heads count: role = COMMUNITY_HEAD (or HEAD) and status = ACTIVE
                val activeHeads = SupabaseApi.client.postgrest["community_members"]
                    .select {
                        filter {
                            isIn("role", listOf("COMMUNITY_HEAD", "HEAD"))
                            eq("status", "ACTIVE")
                        }
                    }
                    .decodeList<JsonObject>()
                val headsCount = activeHeads.size

                // 4. Total active members count: status = ACTIVE
                val allMembers = SupabaseApi.client.postgrest["community_members"]
                    .select {
                        filter {
                            eq("status", "ACTIVE")
                        }
                    }
                    .decodeList<JsonObject>()
                val membersCount = allMembers.size

                val currentStats = AdminStats(
                    pendingApplications = pendingCount,
                    activeCommunities = communitiesCount,
                    activeHeads = headsCount,
                    totalMembers = membersCount
                )
                _stats.value = currentStats

                _dashboardState.value = if (pendingCount == 0 && communitiesCount == 0 && headsCount == 0 && membersCount == 0) {
                    DashboardState.Empty
                } else {
                    DashboardState.Loaded(currentStats)
                }

                android.util.Log.d(
                    "AdminViewModel",
                    "Stats request succeeded: pending=$pendingCount, communities=$communitiesCount, heads=$headsCount, members=$membersCount"
                )
            } catch (e: Exception) {
                android.util.Log.e("AdminViewModel", "Stats request failed (sanitized)")
                val safeMessage = sanitizeErrorMessage(e, "Unable to load dashboard statistics. Please try again.")
                _errorMessage.value = safeMessage
                _dashboardState.value = DashboardState.Error(safeMessage)
            } finally {
                _isStatsLoading.value = false
            }
        }
    }

    fun loadApplications() {
        if (_isApplicationsLoading.value) return
        viewModelScope.launch {
            _isApplicationsLoading.value = true
            _applicationError.value = null
            try {
                android.util.Log.d("AdminViewModel", "Querying pending head_applications...")
                val result = SupabaseApi.client.postgrest["head_applications"]
                    .select {
                        filter {
                            eq("status", "PENDING")
                        }
                    }
                    .decodeList<HeadApplication>()

                android.util.Log.d("AdminViewModel", "Pending applications returned: ${result.size}")
                _applications.value = result.sortedByDescending { it.created_at }
            } catch (e: Exception) {
                android.util.Log.e("AdminViewModel", "Applications query failed (sanitized)")
                _applicationError.value = sanitizeErrorMessage(e, "Unable to load applications. Please try again.")
            } finally {
                _isApplicationsLoading.value = false
            }
        }
    }

    fun loadAuditLogs() {
        viewModelScope.launch {
            _isAuditLogsLoading.value = true
            try {
                val rawLogs = SupabaseApi.client.postgrest["audit_logs"]
                    .select()
                    .decodeList<AuditLog>()

                val actorIds = rawLogs.map { it.actorUserId }.filter { it.isNotBlank() }.distinct()
                val communityIds = rawLogs.mapNotNull { it.communityId }.filter { it.isNotBlank() }.distinct()

                val profileMap = try {
                    if (actorIds.isNotEmpty()) {
                        SupabaseApi.client.postgrest["profiles"]
                            .select {
                                filter {
                                    isIn("id", actorIds)
                                }
                            }
                            .decodeList<JsonObject>()
                            .associate {
                                val id = it["id"]?.jsonPrimitive?.contentOrNull.orEmpty()
                                val username = it["username"]?.jsonPrimitive?.contentOrNull
                                id to username
                            }
                    } else emptyMap()
                } catch (e: Exception) {
                    android.util.Log.w("AdminViewModel", "Could not resolve actor profiles: ${e.message}")
                    emptyMap()
                }

                val communityMap = try {
                    if (communityIds.isNotEmpty()) {
                        SupabaseApi.client.postgrest["communities"]
                            .select {
                                filter {
                                    isIn("id", communityIds)
                                }
                            }
                            .decodeList<JsonObject>()
                            .associate {
                                val id = it["id"]?.jsonPrimitive?.contentOrNull.orEmpty()
                                val name = it["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                                id to name
                            }
                    } else emptyMap()
                } catch (e: Exception) {
                    android.util.Log.w("AdminViewModel", "Could not resolve community names: ${e.message}")
                    emptyMap()
                }

                val currentUserId = SupabaseApi.client.auth.currentUserOrNull()?.id

                val enrichedLogs = rawLogs.map { log ->
                    val resolvedUsername = profileMap[log.actorUserId]
                        ?: if (log.actorUserId == currentUserId) "You (Admin)" else null
                    val resolvedCommunity = log.communityId?.let { communityMap[it] }

                    log.copy(
                        actorUsername = resolvedUsername,
                        communityName = resolvedCommunity
                    )
                }

                _auditLogs.value = enrichedLogs.sortedByDescending { it.createdAt }
            } catch (e: Exception) {
                android.util.Log.e("AdminViewModel", "Audit logs query failed (sanitized)")
                _errorMessage.value = sanitizeErrorMessage(e, "Unable to load audit logs.")
            } finally {
                _isAuditLogsLoading.value = false
            }
        }
    }

    fun loadCommunities() {
        viewModelScope.launch {
            _isCommunitiesLoading.value = true
            try {
                val rawCommunities = SupabaseApi.client.postgrest["communities"]
                    .select()
                    .decodeList<Community>()

                val activeMembers = try {
                    SupabaseApi.client.postgrest["community_members"]
                        .select {
                            filter {
                                eq("status", "ACTIVE")
                            }
                        }
                        .decodeList<JsonObject>()
                } catch (e: Exception) {
                    android.util.Log.w("AdminViewModel", "Could not fetch member counts: ${e.message}")
                    emptyList()
                }

                val memberCounts = activeMembers.groupingBy {
                    it["community_id"]?.jsonPrimitive?.contentOrNull.orEmpty()
                }.eachCount()

                val enrichedCommunities = rawCommunities.map { comm ->
                    comm.copy(memberCount = memberCounts[comm.id] ?: 0)
                }

                _communities.value = enrichedCommunities.sortedByDescending { it.createdAt }
            } catch (e: Exception) {
                android.util.Log.e("AdminViewModel", "Communities query failed (sanitized)")
                _errorMessage.value = sanitizeErrorMessage(e, "Unable to load communities.")
            } finally {
                _isCommunitiesLoading.value = false
            }
        }
    }

    fun approveApplication(applicationId: String, replaceExisting: Boolean = false) {
        if (_reviewingId.value != null) return
        _reviewingId.value = applicationId
        clearApplicationError()
        viewModelScope.launch {
            _actionMessage.value = null
            _approvalResult.value = null
            _applicationError.value = null
            // Keep these details before the pending item is removed, so the
            // completion panel can explain exactly what the admin should do next.
            val approvedApplication = _applications.value.firstOrNull { it.id == applicationId }
            try {
                android.util.Log.d("AdminViewModel", "Invoking manage-head-application for APPROVE: $applicationId")
                val response = SupabaseApi.client.functions.invoke(
                    function = "manage-head-application",
                    body = buildJsonObject {
                        put("applicationId", applicationId)
                        put("application_id", applicationId)
                        put("action", "APPROVE")
                        put("replaceExisting", replaceExisting)
                    }
                )
                android.util.Log.d("AdminViewModel", "Approval function response received")

                val responseText = try { response.bodyAsText() } catch (_: Exception) { "" }

                // Non-2xx from the function -> surface the server's real message
                if (response.status.value !in 200..299) {
                    val serverMsg = Regex("\"(?:error|message)\"\\s*:\\s*\"([^\"]+)\"")
                        .find(responseText)?.groupValues?.get(1)
                    throw Exception(responseText)
                }

                // Eagerly remove the item from pending list
                _applications.value = _applications.value.filter { it.id != applicationId }

                // Set approval result for admin confirmation display
                val commName = responseString(responseText, "communityName")
                    ?: responseString(responseText, "community_name")
                    ?: approvedApplication?.proposed_community_name
                    ?: "Approved community"

                _approvalResult.value = ApprovalResult(
                    communityName = commName,
                    applicantName = approvedApplication?.full_name ?: "The applicant",
                    emailStatus = responseString(responseText, "emailStatus") ?: "UNKNOWN"
                )

                // Refresh all related records fresh from database

                loadApplications()
                loadDashboardStats()
                loadAuditLogs()
                loadCommunities()
            } catch (e: Exception) {
                android.util.Log.e("AdminViewModel", "Approve failed: ${e.message}", e)
                val failure = parseReviewFailure(e.message.orEmpty(), "Could not approve this application. Check your connection and try again.")
                _applicationError.value = failure.message
                if (failure.canReplace && failure.conflictName != null) {
                    _approvalConflict.value = ApprovalConflict(applicationId, failure.conflictName)
                } else {
                    retryReview = { approveApplication(applicationId) }
                }
            } finally {
                _reviewingId.value = null
            }
        }
    }

    fun rejectApplication(applicationId: String, reason: String) {
        if (_reviewingId.value != null) return
        _reviewingId.value = applicationId
        clearApplicationError()
        viewModelScope.launch {
            _actionMessage.value = null
            _applicationError.value = null
            try {
                android.util.Log.d("AdminViewModel", "Invoking manage-head-application for REJECT: $applicationId")
                val response = SupabaseApi.client.functions.invoke(
                    function = "manage-head-application",
                    body = buildJsonObject {
                        put("applicationId", applicationId)
                        put("application_id", applicationId)
                        put("action", "REJECT")
                        put("reason", reason.trim())
                        put("rejection_reason", reason.trim())
                    }
                )
                android.util.Log.d("AdminViewModel", "Reject function response received")

                if (response.status.value !in 200..299) {
                    val responseText = try { response.bodyAsText() } catch (_: Exception) { "" }
                    val serverMsg = Regex("\"(?:error|message)\"\\s*:\\s*\"([^\"]+)\"")
                        .find(responseText)?.groupValues?.get(1)
                    throw Exception(responseText)
                }

                _applications.value = _applications.value.filter { it.id != applicationId }
                _actionMessage.value = "Application rejected"

                loadApplications()
                loadDashboardStats()
                loadAuditLogs()
            } catch (e: Exception) {
                android.util.Log.e("AdminViewModel", "Reject failed: ${e.message}", e)
                _applicationError.value = parseReviewFailure(e.message.orEmpty(), "Could not reject this application. Check your connection and try again.").message
                retryReview = { rejectApplication(applicationId, reason) }
            } finally {
                _reviewingId.value = null
            }
        }
    }

    fun suspendCommunity(communityId: String) {
        viewModelScope.launch {
            try {
                SupabaseApi.client.postgrest["communities"]
                    .update(buildJsonObject { put("status", "SUSPENDED") }) {
                        filter { eq("id", communityId) }
                    }
                loadCommunities()
                loadDashboardStats()
            } catch (e: Exception) {
                android.util.Log.e("AdminViewModel", "Suspend community failed (sanitized)")
                _errorMessage.value = sanitizeErrorMessage(e, "Failed to update community status.")
            }
        }
    }

    fun reactivateCommunity(communityId: String) {
        viewModelScope.launch {
            try {
                SupabaseApi.client.postgrest["communities"]
                    .update(buildJsonObject { put("status", "ACTIVE") }) {
                        filter { eq("id", communityId) }
                    }
                loadCommunities()
                loadDashboardStats()
            } catch (e: Exception) {
                android.util.Log.e("AdminViewModel", "Reactivate community failed (sanitized)")
                _errorMessage.value = sanitizeErrorMessage(e, "Failed to update community status.")
            }
        }
    }

    private fun subscribeToRealtimeUpdates() {
        viewModelScope.launch {
            try {
                val user = SupabaseApi.client.auth.currentUserOrNull()
                if (user != null) {
                    val channel = SupabaseApi.client.realtime.channel("admin-dashboard-channel")
                    val appChanges = channel.postgresChangeFlow<PostgresAction>(schema = "public") {
                        table = "head_applications"
                    }
                    val auditChanges = channel.postgresChangeFlow<PostgresAction>(schema = "public") {
                        table = "audit_logs"
                    }
                    val memberChanges = channel.postgresChangeFlow<PostgresAction>(schema = "public") {
                        table = "community_members"
                    }
                    val communityChanges = channel.postgresChangeFlow<PostgresAction>(schema = "public") {
                        table = "communities"
                    }
                    channel.subscribe()

                    launch {
                        appChanges.collect {
                            loadDashboardStats()
                            loadApplications()
                            loadAuditLogs()
                        }
                    }
                    launch {
                        auditChanges.collect {
                            loadDashboardStats()
                            loadAuditLogs()
                            loadCommunities()
                        }
                    }
                    launch {
                        memberChanges.collect {
                            loadDashboardStats()
                            loadCommunities()
                            loadAuditLogs()
                        }
                    }
                    launch {
                        communityChanges.collect {
                            loadDashboardStats()
                            loadCommunities()
                        }
                    }
                }
            } catch (e: Exception) {
                android.util.Log.w("AdminViewModel", "Realtime subscription inactive or disconnected: ${e.message}")
            }
        }
    }
}
