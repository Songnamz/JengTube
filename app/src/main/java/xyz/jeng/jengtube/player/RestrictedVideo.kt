package xyz.jeng.jengtube.player

import org.schabi.newpipe.extractor.exceptions.AccountTerminatedException
import org.schabi.newpipe.extractor.exceptions.AgeRestrictedContentException
import org.schabi.newpipe.extractor.exceptions.GeographicRestrictionException
import org.schabi.newpipe.extractor.exceptions.PaidContentException
import org.schabi.newpipe.extractor.exceptions.PrivateContentException
import org.schabi.newpipe.extractor.exceptions.YoutubeMusicPremiumContentException

/**
 * Why YouTube won't play this video to anyone who isn't signed in to an account allowed to watch it
 * (members only, age check, private, not in this country), or null for any other failure.
 *
 * Neither player can help with these. The web player isn't signed in either, so switching to it only
 * left a page stuck loading. They were also sent as error reports, but the app can't fix them
 * (#50, #52, #53).
 */
internal fun restrictedVideoReason(error: Throwable): String? {
    for (e in generateSequence(error) { it.cause }.take(10)) {
        val text = e.message.orEmpty()
        when {
            e is PaidContentException && text.contains("members", ignoreCase = true) -> return "This video is for channel members only."
            e is PaidContentException || e is YoutubeMusicPremiumContentException -> return "This video has to be bought or needs YouTube Premium."
            e is AgeRestrictedContentException || text.contains("confirm your age", ignoreCase = true) ->
                return "YouTube asks you to sign in to confirm your age for this video."
            e is PrivateContentException -> return "This video is private."
            e is GeographicRestrictionException -> return "This video isn't available in your country."
            e is AccountTerminatedException -> return "This video's channel was taken down."
        }
    }
    return null
}
