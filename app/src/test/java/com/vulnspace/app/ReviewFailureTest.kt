package com.vulnspace.app

import com.vulnspace.app.domain.model.parseReviewFailure
import org.junit.Assert.*
import org.junit.Test

class ReviewFailureTest {
    @Test fun conflictCanBeResolvedFromHttpException() {
        val failure = parseReviewFailure("HTTP 409: {\"code\": \"EXISTING_APPROVAL\", \"error\": \"Existing approval\", \"existingCommunityName\": \"Old community\", \"canReplace\": true}", "Fallback")
        assertTrue(failure.canReplace)
        assertEquals("Old community", failure.conflictName)
    }
    @Test fun unsafeAndMalformedErrorsUseFallback() {
        assertEquals("Fallback", parseReviewFailure("SQL exception secret", "Fallback").message)
        assertEquals("Fallback", parseReviewFailure("{\"error\":\"private query\"}", "Fallback").message)
    }
    @Test fun occupiedCommunityCannotBeReplaced() {
        assertFalse(parseReviewFailure("{\"code\":\"EXISTING_APPROVAL\",\"canReplace\":false}", "Fallback").canReplace)
    }
}
