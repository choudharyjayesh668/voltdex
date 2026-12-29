package com.jayesh.voltdex

import com.jayesh.voltdex.data.supabase.AuthResult
import com.jayesh.voltdex.data.supabase.AuthState
import com.jayesh.voltdex.data.supabase.SupabaseSessionManager
import com.jayesh.voltdex.viewmodel.AuthFormValidator
import com.jayesh.voltdex.viewmodel.AuthValidationResult
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class AuthFlowValidationTest {

    @Test
    fun loginValidationChecksEmailAndNonEmptyPasswordOnly() {
        assertEquals(
            AuthValidationResult.Invalid("Enter a valid email address."),
            AuthFormValidator.validateLogin("", "secret")
        )
        assertEquals(
            AuthValidationResult.Invalid("Enter a valid email address."),
            AuthFormValidator.validateLogin("invalid-email", "secret")
        )
        assertEquals(
            AuthValidationResult.Invalid("Enter a valid email address."),
            AuthFormValidator.validateLogin("foo@.com", "secret")
        )
        assertEquals(
            AuthValidationResult.Invalid("Enter a valid email address."),
            AuthFormValidator.validateLogin("a b@example.com", "secret")
        )
        assertEquals(
            AuthValidationResult.Invalid("Enter your password."),
            AuthFormValidator.validateLogin("user@example.com", "")
        )
        // Login must NOT enforce registration password complexity rules.
        assertEquals(
            AuthValidationResult.Valid,
            AuthFormValidator.validateLogin("user@example.com", "simple")
        )
        assertEquals(
            AuthValidationResult.Valid,
            AuthFormValidator.validateLogin("  user@example.invalid  ", "pw")
        )
    }

    @Test
    fun registrationValidationEnforcesEmailComplexityAndMatchingConfirmPassword() {
        assertEquals(
            AuthValidationResult.Invalid("Enter a valid email address."),
            AuthFormValidator.validateRegistration("", "StrongPass1", "StrongPass1")
        )
        assertEquals(
            AuthValidationResult.Invalid("Enter your password."),
            AuthFormValidator.validateRegistration("user@example.com", "", "")
        )
        assertEquals(
            AuthValidationResult.Invalid(
                "Password must be at least 8 characters with uppercase, lowercase, and a number."
            ),
            AuthFormValidator.validateRegistration("user@example.com", "Short1A", "Short1A")
        )
        assertEquals(
            AuthValidationResult.Invalid(
                "Password must be at least 8 characters with uppercase, lowercase, and a number."
            ),
            AuthFormValidator.validateRegistration("user@example.com", "alllower123", "alllower123")
        )
        assertEquals(
            AuthValidationResult.Invalid(
                "Password must be at least 8 characters with uppercase, lowercase, and a number."
            ),
            AuthFormValidator.validateRegistration("user@example.com", "ALLUPPER123", "ALLUPPER123")
        )
        assertEquals(
            AuthValidationResult.Invalid(
                "Password must be at least 8 characters with uppercase, lowercase, and a number."
            ),
            AuthFormValidator.validateRegistration("user@example.com", "NoDigitsHere", "NoDigitsHere")
        )
        assertEquals(
            AuthValidationResult.Invalid("Confirm your password."),
            AuthFormValidator.validateRegistration("user@example.com", "StrongPass1", "")
        )
        assertEquals(
            AuthValidationResult.Invalid("Passwords do not match."),
            AuthFormValidator.validateRegistration("user@example.com", "StrongPass1", "StrongPass2")
        )
        assertEquals(
            AuthValidationResult.Valid,
            AuthFormValidator.validateRegistration("  newuser@example.invalid  ", "StrongPass1", "StrongPass1")
        )
    }

    @Test
    fun signUpAuthenticatesRegularUserWithoutGrantingOwnerAccess() = runTest {
        val server = MockWebServer()
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        try {
            val manager = SupabaseSessionManager(
                rawUrl = "http://127.0.0.1:${server.port}/",
                rawPublishableKey = "sb_publishable_test",
                allowLocalHttp = true
            )

            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"access_token":"reg_tok","refresh_token":"reg_ref","expires_in":3600,"user":{"id":"u-new","email":"new@example.invalid"}}"""
                )
            )
            server.enqueue(MockResponse().setResponseCode(200).setBody("false"))

            val result = manager.signUp("new@example.invalid", "StrongPass1")
            assertTrue(result is AuthResult.Authenticated)
            assertTrue(manager.isSignedIn)
            assertFalse(manager.isOwner)

            val state = manager.authState.value
            assertTrue(state is AuthState.SignedIn)
            state as AuthState.SignedIn
            assertEquals("u-new", state.userId)
            assertEquals("new@example.invalid", state.email)
            assertFalse(state.isOwner)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun signUpReturnsConfirmationRequiredWhenServerWithholdsSession() = runTest {
        val server = MockWebServer()
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        try {
            val manager = SupabaseSessionManager(
                rawUrl = "http://127.0.0.1:${server.port}/",
                rawPublishableKey = "sb_publishable_test",
                allowLocalHttp = true
            )

            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"id":"u-pending","email":"pending@example.invalid"}"""
                )
            )

            val result = manager.signUp("pending@example.invalid", "StrongPass1")
            assertTrue(result is AuthResult.ConfirmationRequired)
            assertFalse(manager.isSignedIn)
            assertTrue(manager.authState.value is AuthState.SignedOut)
        } finally {
            server.shutdown()
        }
    }
}
