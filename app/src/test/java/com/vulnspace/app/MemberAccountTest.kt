package com.vulnspace.app

import com.vulnspace.app.data.repository.MemberAccountRepository
import org.junit.Assert.*
import org.junit.Test
import java.util.Locale

class MemberAccountTest {
    @Test fun joinFailuresDoNotBlameInvitesForAuthenticationProblems() {
        val failures = com.vulnspace.app.domain.model.JoinFailure
        assertEquals("Account registration is unavailable. Contact your community head.", failures.authentication("anonymous_provider_disabled"))
        assertEquals("This invite code has reached its limit.", failures.invitation("backend: This invite code has reached its limit."))
        assertEquals("Invalid or expired invite code.", failures.invitation("Invalid or expired invite code."))
        assertFalse(failures.invitation("secret database trace").contains("secret"))
        assertFalse(failures.authentication("internal_error").contains("invite"))
    }
    @Test fun loginIdentityIsStableAcrossLocaleAndCase() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale("tr", "TR"))
            assertEquals("indigo@members.vulnspace.invalid", MemberAccountRepository.loginEmail(" INDIGO "))
        } finally { Locale.setDefault(previous) }
    }
    @Test fun usernamesCannotEscapeTheInternalIdentityNamespace() {
        for (username in listOf("ab", "a@b.com", "a b", "a/b", "a".repeat(25), "ümlaut")) {
            assertFalse(username, MemberAccountRepository.validUsername(username))
        }
        assertTrue(MemberAccountRepository.validUsername("member_42-test"))
    }
}
