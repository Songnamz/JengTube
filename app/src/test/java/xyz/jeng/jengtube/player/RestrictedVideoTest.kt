package xyz.jeng.jengtube.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.PaidContentException
import org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException

class RestrictedVideoTest {
    @Test
    fun membersOnlyAndAgeCheckAreRestricted() {
        assertEquals(
            "This video is for channel members only.",
            restrictedVideoReason(PaidContentException("This video is only available for members of the channel of this video")),
        )
        assertEquals(
            "YouTube asks you to sign in to confirm your age for this video.",
            restrictedVideoReason(RuntimeException(ContentNotAvailableException("Got error LOGIN_REQUIRED: \"Sign in to confirm your age\""))),
        )
    }

    @Test
    fun botCheckIsNot() {
        // The web player works around this one, so it still falls back to it.
        assertNull(restrictedVideoReason(SignInConfirmNotBotException("Sign in to confirm that you're not a bot")))
        assertNull(restrictedVideoReason(ContentNotAvailableException("Got error LOGIN_REQUIRED: \"Sign in to confirm you're not a bot\"")))
    }
}
