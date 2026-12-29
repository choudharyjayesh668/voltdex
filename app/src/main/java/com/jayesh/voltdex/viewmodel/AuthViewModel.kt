package com.jayesh.voltdex.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.jayesh.voltdex.data.local.VoltDexAppContainer
import com.jayesh.voltdex.data.supabase.AuthResult
import com.jayesh.voltdex.data.supabase.AuthState
import com.jayesh.voltdex.data.supabase.SupabaseConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class AuthMode {
    LOGIN,
    REGISTER
}

sealed class AuthValidationResult {
    data object Valid : AuthValidationResult()
    data class Invalid(val message: String) : AuthValidationResult()
}

object AuthFormValidator {
    fun validateLogin(email: String, password: String): AuthValidationResult {
        if (!isValidEmail(email.trim())) {
            return AuthValidationResult.Invalid("Enter a valid email address.")
        }
        if (password.isEmpty()) {
            return AuthValidationResult.Invalid("Enter your password.")
        }
        return AuthValidationResult.Valid
    }

    fun validateRegistration(
        email: String,
        password: String,
        confirmPassword: String
    ): AuthValidationResult {
        if (!isValidEmail(email.trim())) {
            return AuthValidationResult.Invalid("Enter a valid email address.")
        }
        if (password.isEmpty()) {
            return AuthValidationResult.Invalid("Enter your password.")
        }
        val hasUpper = password.any { it.isUpperCase() }
        val hasLower = password.any { it.isLowerCase() }
        val hasDigit = password.any { it.isDigit() }
        if (password.length < 8 || !hasUpper || !hasLower || !hasDigit) {
            return AuthValidationResult.Invalid(
                "Password must be at least 8 characters with uppercase, lowercase, and a number."
            )
        }
        if (confirmPassword.isEmpty()) {
            return AuthValidationResult.Invalid("Confirm your password.")
        }
        if (password != confirmPassword) {
            return AuthValidationResult.Invalid("Passwords do not match.")
        }
        return AuthValidationResult.Valid
    }

    fun isValidEmail(email: String): Boolean {
        if (email.isEmpty() || email.any { it.isWhitespace() }) return false
        val atIndex = email.indexOf('@')
        if (atIndex <= 0 || atIndex != email.lastIndexOf('@')) return false
        val domain = email.substring(atIndex + 1)
        val dotIndex = domain.indexOf('.')
        return dotIndex > 0 && !domain.endsWith('.') && !domain.contains("..")
    }
}

data class AuthUiState(
    val mode: AuthMode = AuthMode.LOGIN,
    val isSubmitting: Boolean = false,
    val errorMessage: String? = null,
    val infoMessage: String? = null,
    val isOffline: Boolean = false,
    val isNotConfigured: Boolean = false
)

class AuthViewModel(application: Application) : AndroidViewModel(application) {
    private val container = VoltDexAppContainer.getInstance(application)
    val sessionManager = container.sessionManager

    val authState: StateFlow<AuthState> = sessionManager.authState

    private val _uiState = MutableStateFlow(initialState())
    val uiState: StateFlow<AuthUiState> = _uiState.asStateFlow()

    init {
        if (sessionManager.isSignedIn) {
            viewModelScope.launch {
                sessionManager.restoreSessionIfNeeded()
            }
        }
    }

    private fun initialState(): AuthUiState = when (val cfg = sessionManager.configValidation) {
        is SupabaseConfig.ValidationResult.NotConfigured ->
            AuthUiState(errorMessage = cfg.reason, isNotConfigured = true)
        is SupabaseConfig.ValidationResult.Invalid ->
            AuthUiState(errorMessage = cfg.reason, isNotConfigured = true)
        is SupabaseConfig.ValidationResult.Valid ->
            AuthUiState()
    }

    fun navigateToRegister() {
        switchMode(AuthMode.REGISTER)
    }

    fun navigateToLogin() {
        switchMode(AuthMode.LOGIN)
    }

    private fun switchMode(targetMode: AuthMode) {
        _uiState.update { state ->
            if (state.isSubmitting) return@update state
            if (state.isNotConfigured) {
                state.copy(mode = targetMode)
            } else {
                state.copy(
                    mode = targetMode,
                    errorMessage = null,
                    infoMessage = null,
                    isOffline = false
                )
            }
        }
    }

    fun signIn(email: String, password: String) {
        when (val validation = AuthFormValidator.validateLogin(email, password)) {
            is AuthValidationResult.Invalid -> {
                _uiState.update { it.copy(errorMessage = validation.message, infoMessage = null) }
                return
            }
            AuthValidationResult.Valid -> Unit
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isSubmitting = true, errorMessage = null, infoMessage = null, isOffline = false) }
            val result = sessionManager.signIn(email, password)
            applyResult(result)
        }
    }

    fun signUp(email: String, password: String, confirmPassword: String) {
        when (val validation = AuthFormValidator.validateRegistration(email, password, confirmPassword)) {
            is AuthValidationResult.Invalid -> {
                _uiState.update { it.copy(errorMessage = validation.message, infoMessage = null) }
                return
            }
            AuthValidationResult.Valid -> Unit
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isSubmitting = true, errorMessage = null, infoMessage = null, isOffline = false) }
            val result = sessionManager.signUp(email, password)
            applyResult(result)
        }
    }

    fun clearFeedback() {
        _uiState.update {
            if (it.isNotConfigured) it else it.copy(errorMessage = null, infoMessage = null, isOffline = false)
        }
    }

    fun signOut() {
        viewModelScope.launch {
            sessionManager.signOut()
            _uiState.value = initialState()
        }
    }

    private fun applyResult(result: AuthResult) {
        when (result) {
            is AuthResult.Authenticated -> {
                _uiState.value = AuthUiState()
            }
            is AuthResult.ConfirmationRequired -> {
                _uiState.update {
                    it.copy(
                        isSubmitting = false,
                        infoMessage = result.message,
                        errorMessage = null
                    )
                }
            }
            is AuthResult.Error -> {
                _uiState.update {
                    it.copy(
                        isSubmitting = false,
                        errorMessage = result.message,
                        isOffline = result.isOffline,
                        isNotConfigured = result.isNotConfigured
                    )
                }
            }
        }
    }
}
