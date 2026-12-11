package com.ivy.domain

/**
 * Intent extras that open Ivy straight on a specific screen.
 *
 * Lives here (and not in a feature module) because both the capture notifier and the
 * app's `RootViewModel` need it, and neither may depend on the other.
 */
object CaptureStartExtra {
    const val EXTRA_CAPTURE_REVIEW = "capture_review_extra"
    const val EXTRA_CREDIT_CARDS = "credit_cards_extra"
}
