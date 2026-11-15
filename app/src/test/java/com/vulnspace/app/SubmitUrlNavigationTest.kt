package com.vulnspace.app

import com.vulnspace.app.presentation.viewmodel.SubmitStep
import com.vulnspace.app.presentation.viewmodel.SubmitUrlUiState
import com.vulnspace.app.presentation.viewmodel.SubmitUrlViewModel
import org.junit.Assert.*
import org.junit.Test

class SubmitUrlNavigationTest {

    @Test
    fun testStartManualSetsStateToReadyAndManual() {
        val vm = SubmitUrlViewModel()
        vm.startManual("test-community-id")

        val state = vm.uiState.value
        assertTrue("State should be manual", state.manual)
        assertFalse("State should not be editing", state.editing)
        assertEquals(SubmitStep.READY, state.step)
        assertNotNull("Metadata draft should be present", state.metadata)
        assertEquals("test-community-id", state.communityId)
    }

    @Test
    fun testReturnActionInManualModeTriggersResetNotPopBack() {
        val vm = SubmitUrlViewModel()
        vm.startManual("test-community-id")

        var resetCalled = false
        var backCalled = false

        val state = vm.uiState.value

        // Simulating the navigation action wired to the CyberTopBar back button:
        // if (state.manual && !state.editing) onReset() else onBack()
        if (state.manual && !state.editing) {
            resetCalled = true
            vm.reset()
        } else {
            backCalled = true
        }

        assertTrue("onReset must be called when manual and not editing", resetCalled)
        assertFalse("onBack (pop to Home) must NOT be called when in manual mode", backCalled)

        // After reset, verify the state is back to the initial Submit URL screen
        val resetState = vm.uiState.value
        assertFalse("State must not be manual after reset", resetState.manual)
        assertEquals("Step must be IDLE after reset", SubmitStep.IDLE, resetState.step)
        assertNull("Metadata must be null after reset", resetState.metadata)
    }

    @Test
    fun testReturnActionInIdleModeTriggersBackToHome() {
        val vm = SubmitUrlViewModel()
        // Default initial Submit URL state
        val state = vm.uiState.value
        assertEquals(SubmitStep.IDLE, state.step)
        assertFalse(state.manual)

        var resetCalled = false
        var backCalled = false

        if (state.manual && !state.editing) {
            resetCalled = true
            vm.reset()
        } else {
            backCalled = true
        }

        assertFalse("onReset must not be called when idle", resetCalled)
        assertTrue("onBack must be called to return to Home when on the initial Submit URL page", backCalled)
    }

    @Test
    fun testReturnActionInEditModeTriggersBackToDetail() {
        val vm = SubmitUrlViewModel()
        val dummyContent = com.vulnspace.app.domain.model.Content(
            id = "content-1",
            communityId = "comm-1",
            title = "Test CTF",
            sourceUrl = "https://example.com",
            category = "CTF",
            tags = listOf("crypto"),
            submittedBy = "user-1",
            submittedByUsername = "testuser",
            createdAt = "2026-10-18T00:00:00Z"
        )
        vm.edit(dummyContent)

        val state = vm.uiState.value
        assertTrue("State should be manual", state.manual)
        assertTrue("State should be editing", state.editing)

        var resetCalled = false
        var backCalled = false

        if (state.manual && !state.editing) {
            resetCalled = true
            vm.reset()
        } else {
            backCalled = true
        }

        assertFalse("onReset must not be called when editing existing content", resetCalled)
        assertTrue("onBack must be called when editing to return to ContentDetail", backCalled)
    }

    @Test
    fun testInferenceSourceDefaultsToOnDevice() {
        val vm = SubmitUrlViewModel()
        assertEquals("ON_DEVICE", vm.uiState.value.inferenceSource)
    }

    @Test
    fun testUrlChangeValidatesCorrectly() {
        val vm = SubmitUrlViewModel()
        vm.onUrlChange("https://ctftime.org/event/1234")
        assertTrue(vm.uiState.value.isUrlValid)
        assertEquals("https://ctftime.org/event/1234", vm.uiState.value.url)

        vm.onUrlChange("not-a-valid-url")
        assertFalse(vm.uiState.value.isUrlValid)
    }
}
