package com.jayesh.voltdex

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jayesh.voltdex.ui.screens.AuthScreen
import com.jayesh.voltdex.ui.theme.VoltDexTheme
import com.jayesh.voltdex.viewmodel.AuthFormValidator
import com.jayesh.voltdex.viewmodel.AuthMode
import com.jayesh.voltdex.viewmodel.AuthUiState
import com.jayesh.voltdex.viewmodel.AuthValidationResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AuthScreenUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun loginAndRegistrationScreensNavigateAndClearErrorsProperly() {
        var state by mutableStateOf(AuthUiState(mode = AuthMode.LOGIN))
        var signInCalls = 0
        var signUpCalls = 0
        var lastSignIn: Pair<String, String>? = null
        var lastSignUp: Triple<String, String, String>? = null

        composeRule.setContent {
            VoltDexTheme(darkTheme = true) {
                AuthScreen(
                    uiState = state,
                    onSignIn = { email, password ->
                        signInCalls++
                        lastSignIn = email to password
                        when (val v = AuthFormValidator.validateLogin(email, password)) {
                            is AuthValidationResult.Invalid -> state = state.copy(errorMessage = v.message)
                            AuthValidationResult.Valid -> state = state.copy(errorMessage = null)
                        }
                    },
                    onSignUp = { email, password, confirmPassword ->
                        signUpCalls++
                        lastSignUp = Triple(email, password, confirmPassword)
                        when (val v = AuthFormValidator.validateRegistration(email, password, confirmPassword)) {
                            is AuthValidationResult.Invalid -> state = state.copy(errorMessage = v.message)
                            AuthValidationResult.Valid -> state = state.copy(errorMessage = null)
                        }
                    },
                    onNavigateToRegister = {
                        state = state.copy(mode = AuthMode.REGISTER, errorMessage = null, infoMessage = null)
                    },
                    onNavigateToLogin = {
                        state = state.copy(mode = AuthMode.LOGIN, errorMessage = null, infoMessage = null)
                    },
                    onClearFeedback = {
                        state = state.copy(errorMessage = null, infoMessage = null)
                    }
                )
            }
        }

        // Login screen shows only Email, Password, Sign in, Create account — NO password requirements.
        composeRule.onNodeWithText("Email").assertIsDisplayed()
        composeRule.onNodeWithText("Password").assertIsDisplayed()
        composeRule.onNodeWithText("Sign in").assertIsDisplayed()
        composeRule.onNodeWithText("Create account").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithText("Confirm password").fetchSemanticsNodes().isEmpty())
        assertTrue(
            composeRule.onAllNodesWithText(
                "Password must be at least 8 characters with uppercase, lowercase, and a number."
            ).fetchSemanticsNodes().isEmpty()
        )

        // Trigger a validation error on login screen.
        composeRule.onNodeWithText("Sign in").performScrollTo().performClick()
        composeRule.onNodeWithText("Enter a valid email address.").assertIsDisplayed()
        assertEquals(1, signInCalls)

        // Tapping Create account MUST navigate immediately without validation and clear previous error.
        composeRule.onNodeWithText("Create account").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Confirm password").assertIsDisplayed()
        composeRule.onNodeWithText("Already have an account? Sign in").assertIsDisplayed()
        composeRule.onNodeWithText(
            "Password must be at least 8 characters with uppercase, lowercase, and a number."
        ).assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithText("Enter a valid email address.").fetchSemanticsNodes().isEmpty())
        assertEquals(0, signUpCalls)

        // Typing invalid values on registration does NOT trigger validation before submit.
        composeRule.onNodeWithText("Email").performScrollTo().performTextInput("bad-email")
        composeRule.onNodeWithText("Password").performScrollTo().performTextInput("weak")
        composeRule.onNodeWithText("Confirm password").performScrollTo().performTextInput("mismatch")
        assertTrue(composeRule.onAllNodesWithText("Enter a valid email address.").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("Passwords do not match.").fetchSemanticsNodes().isEmpty())

        // Submitting registration triggers validation.
        composeRule.onNodeWithText("Create account").performScrollTo().performClick()
        composeRule.onNodeWithText("Enter a valid email address.").assertIsDisplayed()
        assertEquals(1, signUpCalls)

        // Returning to login clears the registration error and hides registration-only UI.
        composeRule.onNodeWithText("Already have an account? Sign in").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Sign in").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithText("Enter a valid email address.").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("Confirm password").fetchSemanticsNodes().isEmpty())
        assertTrue(
            composeRule.onAllNodesWithText(
                "Password must be at least 8 characters with uppercase, lowercase, and a number."
            ).fetchSemanticsNodes().isEmpty()
        )

        // Login submits cleanly with email + password (no complexity restriction).
        composeRule.onNodeWithText("Email").performScrollTo().performTextInput("user@example.invalid")
        composeRule.onNodeWithText("Password").performScrollTo().performTextInput("simple")
        composeRule.onNodeWithText("Sign in").performScrollTo().performClick()
        assertEquals("user@example.invalid" to "simple", lastSignIn)
        assertEquals(AuthMode.LOGIN, state.mode)
        assertEquals(null, state.errorMessage)

        // Navigate back to registration and verify mismatched password error then valid submit.
        composeRule.onNodeWithText("Create account").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Email").performScrollTo().performTextInput("new@example.invalid")
        composeRule.onNodeWithText("Password").performScrollTo().performTextInput("StrongPass1")
        composeRule.onNodeWithText("Confirm password").performScrollTo().performTextInput("StrongPass2")
        composeRule.onNodeWithText("Create account").performScrollTo().performClick()
        composeRule.onNodeWithText("Passwords do not match.").assertIsDisplayed()

        // Navigate back and verify clean valid submission values.
        composeRule.onNodeWithText("Already have an account? Sign in").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Create account").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Email").performScrollTo().performTextInput("new@example.invalid")
        composeRule.onNodeWithText("Password").performScrollTo().performTextInput("StrongPass1")
        composeRule.onNodeWithText("Confirm password").performScrollTo().performTextInput("StrongPass1")
        composeRule.onNodeWithText("Create account").performScrollTo().performClick()
        assertEquals(Triple("new@example.invalid", "StrongPass1", "StrongPass1"), lastSignUp)
        assertEquals(null, state.errorMessage)
    }
}
