package io.github.berusella.wesearch.ui.signin

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** Review D-L9: the typed password doesn't stay in the form's state after an attempt. */
class SignInFormTest {
    @Test
    fun submittingTakesThePasswordOutOfTheForm() {
        val form = SignInForm()
        form.username = "someone"
        form.password = "hunter2"
        form.showPassword = true
        assertArrayEquals("hunter2".toCharArray(), form.takePassword())
        assertEquals("", form.password)
        assertFalse(form.showPassword)
        assertEquals("someone", form.username)
    }

    @Test
    fun theEndOfAnAttemptClearsWhateverWasTypedMeanwhile() {
        val form = SignInForm()
        form.onSigningIn(false)
        form.password = "typed before"
        form.onSigningIn(false)
        assertEquals("typed before", form.password) // no attempt ended
        form.onSigningIn(true)
        form.password = "typed during"
        form.onSigningIn(true)
        assertEquals("typed during", form.password)
        form.onSigningIn(false) // refused, cancelled, failed or signed in
        assertEquals("", form.password)
    }
}
