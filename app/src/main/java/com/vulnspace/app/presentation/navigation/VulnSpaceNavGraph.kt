package com.vulnspace.app.presentation.navigation

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.vulnspace.app.domain.model.*
import com.vulnspace.app.presentation.viewmodel.AdminViewModel
import com.vulnspace.app.presentation.viewmodel.CommunitySetupViewModel
import com.vulnspace.app.presentation.viewmodel.HeadConsoleViewModel
import com.vulnspace.app.presentation.viewmodel.*
import com.vulnspace.app.data.supabase.SupabaseApi
import io.github.jan.supabase.auth.auth
import com.vulnspace.app.ui.components.BottomNavigationBar
import com.vulnspace.app.ui.screens.*
import com.vulnspace.app.ui.theme.PrimaryBlue

@Composable
fun VulnSpaceNavGraph(
    sessionViewModel: SessionViewModel = viewModel()
) {
    val sessionState by sessionViewModel.sessionState.collectAsStateWithLifecycle()

    when (val state = sessionState) {
        is SessionState.LoadingSession -> {
            // Full-screen loading while resolving role from Supabase
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = PrimaryBlue)
            }
        }

        is SessionState.Unauthenticated,
        is SessionState.AnonymousMemberWithoutCommunity -> {
            AuthNavGraph(
                onSessionResolved = { sessionViewModel.resolveSession() },
                onSignOut = { sessionViewModel.signOut() }
            )
        }

        is SessionState.HeadApplicationPending,
        is SessionState.PendingHeadApplication -> {
            AuthNavGraph(
                onSessionResolved = { sessionViewModel.resolveSession() },
                onSignOut = { sessionViewModel.signOut() },
                startDestination = Destinations.HEAD_APPLICATION_PENDING
            )
        }

        is SessionState.HeadApplicationRejected -> {
            AuthNavGraph(
                onSessionResolved = { sessionViewModel.resolveSession() },
                onSignOut = { sessionViewModel.signOut() },
                startDestination = Destinations.HEAD_APPLICATION_REJECTED
            )
        }

        is SessionState.HeadApprovedSetupRequired -> {
            AuthNavGraph(
                onSessionResolved = { sessionViewModel.resolveSession() },
                onSignOut = { sessionViewModel.signOut() },
                startDestination = Destinations.COMMUNITY_SETUP
            )
        }

        is SessionState.MustChangePassword -> {
            AuthNavGraph(
                onSessionResolved = { sessionViewModel.resolveSession() },
                onSignOut = { sessionViewModel.signOut() },
                startDestination = Destinations.CREATE_HEAD_PASSWORD
            )
        }

        is SessionState.Member -> {
            MemberNavGraph(
                userId = state.userId,
                communityId = state.communityId,
                username = state.username,
                role = "MEMBER",
                onSignOut = { sessionViewModel.signOut() }
            )
        }

        is SessionState.CommunityHead -> {
            MemberNavGraph(
                userId = state.userId,
                communityId = state.communityId,
                username = state.username,
                role = "COMMUNITY_HEAD",
                onSignOut = { sessionViewModel.signOut() }
            )
        }

        is SessionState.PlatformAdmin -> {
            AdminNavGraph(
                userId = state.userId,
                onSignOut = { sessionViewModel.signOut() }
            )
        }

        is SessionState.SuspendedUser -> {
            SuspendedUserScreen(
                reason = state.reason,
                onSignOut = { sessionViewModel.signOut() }
            )
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Auth flow — shown to unauthenticated users
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun AuthNavGraph(
    onSessionResolved: () -> Unit,
    onSignOut: () -> Unit = {},
    startDestination: String = Destinations.WELCOME
) {
    val navController = rememberNavController()
    NavHost(
        navController = navController,
        startDestination = startDestination,
        enterTransition = { EnterTransition.None },
        exitTransition = { ExitTransition.None },
        popEnterTransition = { EnterTransition.None },
        popExitTransition = { ExitTransition.None }
    ) {
        composable(Destinations.WELCOME) {
            WelcomeScreen(
                onJoinCommunity = { navController.navigate(Destinations.JOIN_COMMUNITY) },
                onMemberLogin = { navController.navigate(Destinations.SIGN_IN) },
                onApplyAsHead = { navController.navigate(Destinations.HEAD_APPLICATION_FORM) },
                onHeadLogin = { navController.navigate(Destinations.COMMUNITY_HEAD_LOGIN) },
                onAdminLogin = { navController.navigate(Destinations.PLATFORM_ADMIN_LOGIN) },
                onCheckStatus = { navController.navigate(Destinations.HEAD_APPLICATION_PENDING) }
            )
        }
        composable(Destinations.PLATFORM_ADMIN_LOGIN) {
            val adminLoginVm: PlatformAdminLoginViewModel = viewModel()
            val adminLoginState by adminLoginVm.uiState.collectAsStateWithLifecycle()
            PlatformAdminLoginScreen(
                state = adminLoginState,
                onEmailChange = adminLoginVm::onEmailChange,
                onPasswordChange = adminLoginVm::onPasswordChange,
                onSubmit = {
                    adminLoginVm.signInAsAdmin(onSuccess = onSessionResolved)
                },
                onBack = { navController.popBackStack() }
            )
        }
        composable(Destinations.SIGN_IN) {
            val signInVm: SignInViewModel = viewModel()
            val signInState by signInVm.uiState.collectAsStateWithLifecycle()
            SignInScreen(
                state = signInState,
                onEmailChange = signInVm::onEmailChange,
                onPasswordChange = signInVm::onPasswordChange,
                onToggleRecovery = signInVm::toggleRecovery,
                onToggleRecoveryMethod = signInVm::toggleRecoveryMethod,
                onRequestRecoveryEmail = signInVm::requestRecoveryEmail,
                onRecoveryCodeChange = signInVm::onRecoveryCodeChange,
                onSubmit = {
                    if (signInState.recovering) signInVm.recover(onSessionResolved) else signInVm.signIn(onSuccess = onSessionResolved)
                },
                onBack = { navController.popBackStack() }
            )
        }
        composable(Destinations.JOIN_COMMUNITY) {
            var joinState by remember { mutableStateOf(JoinState()) }
            JoinCommunityScreen(
                state = joinState,
                onCodeChange = { joinState = joinState.copy(code = it, errorMessage = null) },
                onJoin = {
                    // On valid join → navigate to username setup
                    navController.navigate(Destinations.usernameSetup(joinState.code))
                },
                onBack = { navController.popBackStack() }
            )
        }
        composable(Destinations.USERNAME_SETUP) { backStackEntry ->
            val inviteCode = backStackEntry.arguments?.getString("inviteCode") ?: ""
            var username by remember { mutableStateOf(SupabaseApi.client.auth.currentUserOrNull()?.email?.takeIf { it.endsWith("@members.vulnspace.invalid") }?.substringBefore("@") ?: "") }
            var password by remember { mutableStateOf("") }
            val needsCredentials = SupabaseApi.client.auth.currentUserOrNull()?.email.isNullOrBlank()
            val vm: UsernameSetupViewModel = viewModel()
            val isLoading by vm.isLoading.collectAsStateWithLifecycle()
            val error by vm.error.collectAsStateWithLifecycle()
            
            UsernameSetupScreen(
                inviteCode = inviteCode,
                password = password,
                onPasswordChange = { password = it },
                needsCredentials = needsCredentials,
                username = username,
                onUsernameChange = { username = it },
                isLoading = isLoading,
                errorMessage = error,
                onSubmit = {
                    vm.submit(inviteCode, username, password, onSuccess = onSessionResolved)
                },
                onBack = { navController.popBackStack() }
            )
        }
        composable(Destinations.HEAD_APPLICATION_FORM) {
            val appVm: HeadApplicationViewModel = viewModel()
            val formState by appVm.uiState.collectAsStateWithLifecycle()
            HeadApplicationFormScreen(
                state = formState,
                onFieldChange = appVm::onFieldChange,
                onSubmit = { 
                    appVm.submitApplication(onSuccess = {
                        navController.navigate(Destinations.HEAD_APPLICATION_PENDING) {
                            popUpTo(Destinations.HEAD_APPLICATION_FORM) { inclusive = true }
                        }
                    }) 
                },
                onBack = { navController.popBackStack() }
            )
        }
        composable(Destinations.HEAD_APPLICATION_PENDING) {
            HeadApplicationStatusScreen(
                onEmailLogin = { navController.navigate(Destinations.COMMUNITY_HEAD_LOGIN) },
                onClaimSuccess = onSessionResolved,
                onBack = { 
                    navController.navigate(Destinations.WELCOME) {
                        popUpTo(Destinations.WELCOME) { inclusive = true }
                    }
                }
            )
        }
        composable(Destinations.HEAD_APPLICATION_REJECTED) {
            HeadApplicationStatusScreen(
                onEmailLogin = { navController.navigate(Destinations.COMMUNITY_HEAD_LOGIN) },
                onClaimSuccess = onSessionResolved,
                onBack = { 
                    navController.navigate(Destinations.WELCOME) {
                        popUpTo(Destinations.WELCOME) { inclusive = true }
                    }
                }
            )
        }
        composable(Destinations.COMMUNITY_SETUP) {
            val setupVm: CommunitySetupViewModel = viewModel()
            val isLoading by setupVm.isLoading.collectAsStateWithLifecycle()
            val error by setupVm.error.collectAsStateWithLifecycle()
            CommunitySetupScreen(
                isLoading = isLoading,
                errorMessage = error,
                onSubmit = { name, desc ->
                    setupVm.submitSetup(name, desc, onSuccess = onSessionResolved)
                }
            )
        }
        composable(Destinations.COMMUNITY_HEAD_LOGIN) {
            val loginVm: CommunityHeadLoginViewModel = viewModel()
            CommunityHeadLoginScreen(
                vm = loginVm,
                onForceCreatePassword = {
                    navController.navigate(Destinations.CREATE_HEAD_PASSWORD) {
                        popUpTo(Destinations.COMMUNITY_HEAD_LOGIN) { inclusive = true }
                    }
                },
                onSuccess = onSessionResolved,
                onBack = { navController.popBackStack() }
            )
        }
        composable(Destinations.CREATE_HEAD_PASSWORD) {
            val pwdVm: CreateHeadPasswordViewModel = viewModel()
            CreateHeadPasswordScreen(
                vm = pwdVm,
                onSuccess = onSessionResolved,
                onBack = onSignOut
            )
        }
        composable(Destinations.CREATE_NEW_PASSWORD) {
            val pwdVm: CreateHeadPasswordViewModel = viewModel()
            CreateHeadPasswordScreen(
                vm = pwdVm,
                onSuccess = onSessionResolved,
                onBack = onSignOut
            )
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Member flow — bottom nav with 5 tabs; head gets extra console tab
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun MemberNavGraph(
    userId: String,
    communityId: String,
    username: String,
    role: String,
    onSignOut: () -> Unit
) {
    val navController = rememberNavController()
    val currentEntry by navController.currentBackStackEntryAsState()
    val currentRoute = currentEntry?.destination?.route
    val feedViewModel: HomeFeedViewModel = viewModel(key = "feed-$userId-$communityId")
    val submitVm: SubmitUrlViewModel = viewModel(key = "submit-$userId-$communityId")
    val feedState by feedViewModel.uiState.collectAsStateWithLifecycle()
    val submitState by submitVm.uiState.collectAsStateWithLifecycle()

    val notificationsVm: NotificationsViewModel = viewModel(key = "alerts-$userId")
    val notificationsState by notificationsVm.uiState.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    val pushTarget by com.vulnspace.app.notifications.PushNotifications.pending.collectAsStateWithLifecycle()
    LaunchedEffect(userId) { com.vulnspace.app.notifications.PushNotifications.bind(context, userId) }
    DisposableEffect(userId) {
        notificationsVm.startRealtime()
        notificationsVm.load()
        onDispose { notificationsVm.stopRealtime() }
    }
    LaunchedEffect(pushTarget, userId) {
        pushTarget?.let { target ->
            if (target.userId == userId) {
                notificationsVm.markRead(target.notificationId)
                navController.navigate(target.contentId?.let { Destinations.contentDetail(it) } ?: Destinations.NOTIFICATIONS)
            }
            com.vulnspace.app.notifications.PushNotifications.pending.value = null
        }
    }

    // Load the real feed (and community name) as soon as the community is known
    LaunchedEffect(communityId) { feedViewModel.loadFeed(communityId) }
    val communityDisplayName = feedState.communityName.ifBlank { "My Community" }

    // Build nav items based on role — resolved server-side, not from client claim
    val navItems = if (role == "COMMUNITY_HEAD") getHeadNavItems() else getMemberNavItems()

    Scaffold(
        bottomBar = {
            val isDetailScreen = currentRoute == Destinations.CONTENT_DETAIL ||
                currentRoute == Destinations.INVITE_CODES ||
                currentRoute == Destinations.MEMBER_MANAGEMENT ||
                currentRoute == Destinations.CONTENT_MANAGEMENT
            if (!isDetailScreen) {
                BottomNavigationBar(
                    items = navItems,
                    unreadCount = notificationsState.unreadCount,
                    currentRoute = currentRoute,
                    onNavigate = { route ->
                        navController.navigate(route) {
                            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                        }
                    }
                )
            }
        }
    ) { padding ->
        NavHost(
            navController = navController,
            startDestination = Destinations.HOME,
            modifier = Modifier.padding(padding),
            enterTransition = { EnterTransition.None },
            exitTransition = { ExitTransition.None },
            popEnterTransition = { EnterTransition.None },
            popExitTransition = { ExitTransition.None }
        ) {
            composable(Destinations.HOME) {
                HomeFeedScreen(
                    state = feedState,
                    onSearch = feedViewModel::onSearchChange,
                    onCategorySelect = feedViewModel::onCategorySelect,
                    onToggleEvents = feedViewModel::toggleEventsOnly,
                    onToggleResources = feedViewModel::toggleResourcesOnly,
                    onRefresh = feedViewModel::refresh,
                    onContentClick = { id -> navController.navigate(Destinations.contentDetail(id)) },
                    onBookmark = feedViewModel::toggleBookmark,
                    communityName = communityDisplayName,
                    onToggleReminder = feedViewModel::toggleReminder,
                    onSortOrderChange = feedViewModel::setSortOrder,
                    onToggleShowEnded = feedViewModel::toggleShowEnded
                )
            }
            composable(Destinations.SUBMIT_URL) {
                SubmitUrlScreen(
                    state = submitState,
                    onUrlChange = submitVm::onUrlChange,
                    onSubmit = { submitVm.submit(communityId) },
                    onManual = { submitVm.startManual(communityId) },
                    onConfirmPublish = {
                        submitVm.confirmPublish {
                            feedViewModel.loadFeed(communityId)
                            navController.navigate(Destinations.HOME) {
                                popUpTo(Destinations.HOME) { inclusive = false }
                            }
                        }
                    },
                    onReset = submitVm::reset,
                    onMetadataChange = submitVm::onMetadataChange,
                    onToggleInferenceSource = submitVm::toggleInferenceSource,
                    onBack = {
                        submitVm.reset()
                        navController.popBackStack()
                    }
                )
            }
            composable(Destinations.CONTENT_DETAIL) { backStackEntry ->
                val contentId = backStackEntry.arguments?.getString("contentId") ?: ""
                val detailVm: ContentDetailViewModel = viewModel()
                LaunchedEffect(contentId) { detailVm.load(contentId) }
                val detailState by detailVm.uiState.collectAsStateWithLifecycle()
                ContentDetailScreen(
                    content = detailState.content,
                    isLoading = detailState.isLoading,
                    isBookmarked = detailState.isBookmarked,
                    onBookmark = detailVm::toggleBookmark,
                    onReport = detailVm::report,
                    isHead = role == "COMMUNITY_HEAD",
                    canEdit = detailState.content?.let { it.submittedBy == userId || role == "COMMUNITY_HEAD" } == true,
                    error = detailState.error,
                    reminderEnabled = detailState.reminderEnabled,
                    reminderBusy = detailState.reminderBusy,
                    onNotify = detailVm::toggleReminder,
                    onRetry = detailVm::retry,
                    onEdit = { detailState.content?.let { submitVm.edit(it); navController.navigate(Destinations.SUBMIT_URL) } },
                    onRemoveContent = {
                        detailVm.removeContent {
                            feedViewModel.loadFeed(communityId)
                            navController.popBackStack()
                        }
                    },
                    onBack = { navController.popBackStack() }
                )
            }
            composable(Destinations.BOOKMARKS) {
                val bookmarksVm: BookmarksViewModel = viewModel()
                LaunchedEffect(Unit) { bookmarksVm.load() }
                val bookmarksState by bookmarksVm.uiState.collectAsStateWithLifecycle()
                BookmarksScreen(
                    bookmarks = bookmarksState.visible,
                    isLoading = bookmarksState.isLoading,
                    error = bookmarksState.error,
                    searchQuery = bookmarksState.searchQuery,
                    onSearch = bookmarksVm::onSearch,
                    onRemoveBookmark = bookmarksVm::removeBookmark,
                    onContentClick = { id -> navController.navigate(Destinations.contentDetail(id)) },
                    showEventsOnly = bookmarksState.showEventsOnly,
                    showResourcesOnly = bookmarksState.showResourcesOnly,
                    onToggleEvents = bookmarksVm::toggleEvents,
                    onToggleResources = bookmarksVm::toggleResources
                )
            }
            composable(Destinations.NOTIFICATIONS) {
                LaunchedEffect(Unit) { notificationsVm.load() }
                NotificationsScreen(
                    notifications = notificationsState.notifications,
                    isLoading = notificationsState.isLoading,
                    unreadCount = notificationsState.unreadCount,
                    errorMessage = notificationsState.errorMessage,
                    onRefresh = notificationsVm::load,
                    onMarkRead = notificationsVm::markRead,
                    onBack = { navController.popBackStack() },
                    onOpenContent = { id -> navController.navigate(Destinations.contentDetail(id)) },
                    onMarkAllRead = notificationsVm::markAllRead
                )
            }
            composable("my_content") {
                val ownVm: HomeFeedViewModel = viewModel()
                val ownState by ownVm.uiState.collectAsStateWithLifecycle()
                LaunchedEffect(communityId) { ownVm.loadFeed(communityId, ownOnly = true) }
                HomeFeedScreen(
                    state = ownState, communityName = "My content",
                    onSearch = ownVm::onSearchChange, onCategorySelect = ownVm::onCategorySelect,
                    onToggleEvents = ownVm::toggleEventsOnly, onToggleResources = ownVm::toggleResourcesOnly,
                    onRefresh = ownVm::refresh, onBookmark = ownVm::toggleBookmark,
                    onContentClick = { id -> navController.navigate(Destinations.contentDetail(id)) },
                    onToggleReminder = ownVm::toggleReminder,
                    onSortOrderChange = ownVm::setSortOrder,
                    onToggleShowEnded = ownVm::toggleShowEnded,
                    onBack = { navController.popBackStack() }
                )
            }
            composable(Destinations.PROFILE) {
                val profileVm: ProfileViewModel = viewModel()
                val profileState by profileVm.uiState.collectAsStateWithLifecycle()
                ProfileScreen(
                    state = profileState,
                    onSecure = profileVm::secure,
                    onCreateRecoveryCode = profileVm::createRecoveryCode,
                    onClearRecoveryCode = profileVm::clearRecoveryCode,
                    onSetRecoveryEmail = profileVm::setRecoveryEmail,
                    onVerifyRecoveryEmail = profileVm::verifyRecoveryEmail,
                    onRestartRecoveryEmail = profileVm::restartRecoveryEmail,
                    onLoadRecoveryEmail = profileVm::loadRecoveryEmail,
                    onLeave = { profileVm.leave(communityId, onSignOut) },
                    onManageCommunity = { navController.navigate(Destinations.HEAD_CONSOLE) },
                    onAlerts = { navController.navigate(Destinations.NOTIFICATIONS) },
                    onMyContent = { navController.navigate("my_content") },
                    username = username,
                    communityName = communityDisplayName,
                    role = role,
                    onApplyAsHead = { navController.navigate(Destinations.HEAD_APPLICATION_FORM) },
                    onSignOut = onSignOut
                )
            }
            composable(Destinations.HEAD_APPLICATION_FORM) {
                val appVm: HeadApplicationViewModel = viewModel()
                val formState by appVm.uiState.collectAsStateWithLifecycle()
                HeadApplicationFormScreen(
                    state = formState,
                    onFieldChange = appVm::onFieldChange,
                    onSubmit = { appVm.submitApplication(onSuccess = { navController.popBackStack() }) },
                    onBack = { navController.popBackStack() }
                )
            }
            // Head-only routes
            if (role == "COMMUNITY_HEAD") {
                composable(Destinations.HEAD_CONSOLE) {
                    HeadConsoleScreen(
                        communityName = communityDisplayName,
                        onInviteCodesClick = { navController.navigate(Destinations.INVITE_CODES) },
                        onMembersClick = { navController.navigate(Destinations.MEMBER_MANAGEMENT) },
                        onContentClick = { navController.navigate(Destinations.CONTENT_MANAGEMENT) },
                        onBack = { navController.popBackStack() }
                    )
                }
                composable(Destinations.INVITE_CODES) {
                    val headVm: HeadConsoleViewModel = viewModel()
                    LaunchedEffect(communityId) { headVm.initialize(communityId) }
                    val inviteCodes by headVm.codes.collectAsStateWithLifecycle()
                    val invitesLoading by headVm.isLoading.collectAsStateWithLifecycle()
                    val invitesError by headVm.errorMessage.collectAsStateWithLifecycle()
                    InviteCodeManagementScreen(
                        codes = inviteCodes,
                        isLoading = invitesLoading,
                        errorMessage = invitesError,
                        onGenerateCode = headVm::generateCode,
                        onRevokeCode = headVm::revokeCode,
                        onRefresh = headVm::loadCodes,
                        onBack = { navController.popBackStack() }
                    )
                }
                composable(Destinations.MEMBER_MANAGEMENT) {
                    val membersVm: MemberManagementViewModel = viewModel()
                    LaunchedEffect(communityId) { membersVm.initialize(communityId) }
                    val membersState by membersVm.uiState.collectAsStateWithLifecycle()
                    MemberManagementScreen(
                        members = membersState.visible,
                        totalCount = membersState.members.size,
                        isLoading = membersState.isLoading,
                        searchQuery = membersState.searchQuery,
                        errorMessage = membersState.errorMessage,
                        onSearch = membersVm::onSearch,
                        onRemoveMember = membersVm::removeMember,
                        onRefresh = membersVm::loadMembers,
                        onBack = { navController.popBackStack() }
                    )
                }
                composable(Destinations.CONTENT_MANAGEMENT) {
                    // Heads review the same live feed; detail screen carries the actions
                    HomeFeedScreen(
                        state = feedState,
                        onSearch = feedViewModel::onSearchChange,
                        onCategorySelect = feedViewModel::onCategorySelect,
                        onToggleEvents = feedViewModel::toggleEventsOnly,
                        onToggleResources = feedViewModel::toggleResourcesOnly,
                        onRefresh = feedViewModel::refresh,
                        onContentClick = { id -> navController.navigate(Destinations.contentDetail(id)) },
                        onBookmark = feedViewModel::toggleBookmark,
                        communityName = "Manage Content",
                        onToggleReminder = feedViewModel::toggleReminder,
                        onSortOrderChange = feedViewModel::setSortOrder,
                        onToggleShowEnded = feedViewModel::toggleShowEnded,
                        onBack = { navController.popBackStack() }
                    )
                }
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Admin flow — platform admin only
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun AdminNavGraph(userId: String, onSignOut: () -> Unit) {
    val navController = rememberNavController()
    val adminVm: AdminViewModel = viewModel()

    NavHost(
        navController = navController,
        startDestination = Destinations.ADMIN_DASHBOARD,
        enterTransition = { EnterTransition.None },
        exitTransition = { ExitTransition.None },
        popEnterTransition = { EnterTransition.None },
        popExitTransition = { ExitTransition.None }
    ) {
        composable(Destinations.ADMIN_DASHBOARD) {
            val state by adminVm.dashboardState.collectAsStateWithLifecycle()
            
            LaunchedEffect(Unit) {
                adminVm.loadDashboardStats()
            }

            AdminDashboardScreen(
                state = state,
                onRefresh = adminVm::loadDashboardStats,
                onApplicationsClick = { navController.navigate(Destinations.HEAD_APPLICATIONS) },
                onCommunitiesClick = { navController.navigate(Destinations.COMMUNITIES) },
                onAuditLogsClick = { navController.navigate(Destinations.AUDIT_LOGS) },
                onSignOut = onSignOut
            )
        }
        composable(Destinations.HEAD_APPLICATIONS) {
            val reviewingId by adminVm.reviewingId.collectAsStateWithLifecycle()
            val approvalConflict by adminVm.approvalConflict.collectAsStateWithLifecycle()
            val apps by adminVm.applications.collectAsStateWithLifecycle()
            val isLoading by adminVm.isApplicationsLoading.collectAsStateWithLifecycle()
            val errorMessage by adminVm.applicationError.collectAsStateWithLifecycle()
            val actionMessage by adminVm.actionMessage.collectAsStateWithLifecycle()
            val approvalResult by adminVm.approvalResult.collectAsStateWithLifecycle()
            
            LaunchedEffect(Unit) {
                adminVm.loadApplications()
            }

            HeadApplicationsScreen(
                applications = apps,
                reviewingId = reviewingId,
                approvalConflict = approvalConflict,
                onRetryAction = adminVm::retryApplicationAction,
                onReplaceApproval = adminVm::replaceUnusedApproval,
                isLoading = isLoading,
                errorMessage = errorMessage,
                actionMessage = actionMessage,
                approvalResult = approvalResult,
                onRefresh = adminVm::loadApplications,
                onDismissError = adminVm::clearApplicationError,
                onApprove = { adminVm.approveApplication(it) },
                onReject = adminVm::rejectApplication,
                onViewApprovedCommunity = {
                    adminVm.dismissApprovalResult()
                    navController.navigate(Destinations.COMMUNITIES)
                },
                onDismissApprovalResult = adminVm::dismissApprovalResult,
                onBack = { navController.popBackStack() }
            )
        }
        composable(Destinations.COMMUNITIES) {
            val communities by adminVm.communities.collectAsStateWithLifecycle()
            val isLoading by adminVm.isCommunitiesLoading.collectAsStateWithLifecycle()

            LaunchedEffect(Unit) {
                adminVm.loadCommunities()
            }

            CommunitiesScreen(
                communities = communities,
                isLoading = isLoading,
                onRefresh = adminVm::loadCommunities,
                onSuspend = adminVm::suspendCommunity,
                onReactivate = adminVm::reactivateCommunity,
                onBack = { navController.popBackStack() }
            )
        }
        composable(Destinations.AUDIT_LOGS) {
            val logs by adminVm.auditLogs.collectAsStateWithLifecycle()
            val isLoading by adminVm.isAuditLogsLoading.collectAsStateWithLifecycle()

            LaunchedEffect(Unit) {
                adminVm.loadAuditLogs()
            }

            AuditLogsScreen(
                logs = logs,
                isLoading = isLoading,
                onRefresh = adminVm::loadAuditLogs,
                onBack = { navController.popBackStack() }
            )
        }
    }
}
