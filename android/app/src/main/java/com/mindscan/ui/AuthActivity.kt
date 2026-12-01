package com.mindscan.ui

import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.mindscan.databinding.ActivityAuthBinding
import com.mindscan.network.ApiClient
import com.mindscan.network.LoginRequest
import com.mindscan.network.RegisterRequest
import com.mindscan.util.TokenManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import retrofit2.HttpException
import java.net.UnknownHostException

/**
 * Handles Login + Register with full client-side validation.
 *
 * Username rules:  3–20 chars, letters/digits/underscores, must start with letter
 * Password rules:  8–72 chars, uppercase + lowercase + digit + special char
 * Confirm password: must match
 */
class AuthActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAuthBinding
    private lateinit var tokenManager: TokenManager
    private var showingLogin = true

    // Regex patterns matching backend DTO validation
    private val USERNAME_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9_]{1,18}[a-zA-Z0-9]$")
    private val PASSWORD_REGEX = Regex("^(?=.*[A-Z])(?=.*[a-z])(?=.*\\d)(?=.*[@#\$%^&+=!*()_\\-])[^\\s]{8,72}$")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAuthBinding.inflate(layoutInflater)
        setContentView(binding.root)
        tokenManager = TokenManager(this)

        binding.btnToggleMode.setOnClickListener { toggleMode() }
        binding.btnSubmit.setOnClickListener { handleSubmit() }

        setupRealTimeValidation()
    }

    // ── Real-time field validation ─────────────────────────────────────────────

    private fun setupRealTimeValidation() {
        binding.etUsername.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                val v = s.toString().trim()
                binding.tilUsername.error = when {
                    v.isEmpty()                        -> null
                    v.length < 3                       -> "At least 3 characters"
                    v.length > 20                      -> "Maximum 20 characters"
                    !v[0].isLetter()                   -> "Must start with a letter"
                    !v.matches(Regex("[a-zA-Z0-9_]+")) -> "Only letters, digits, underscores"
                    else                               -> null
                }
            }
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
        })

        binding.etPassword.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                if (showingLogin) { binding.tilPassword.error = null; return }
                val v = s.toString()
                binding.tilPassword.error = when {
                    v.isEmpty()          -> null
                    v.length < 8         -> "Minimum 8 characters"
                    v.length > 72        -> "Maximum 72 characters"
                    !v.any { it.isUpperCase() } -> "Add an uppercase letter (A-Z)"
                    !v.any { it.isLowerCase() } -> "Add a lowercase letter (a-z)"
                    !v.any { it.isDigit() }      -> "Add a number (0-9)"
                    !v.any { it in "@#\$%^&+=!*()_-" } -> "Add a special character (@#\$%^&+=!*()_-)"
                    v.contains(' ')      -> "No spaces allowed"
                    else                 -> null
                }
                // live confirm-password check
                val confirm = binding.etConfirmPassword.text.toString()
                if (confirm.isNotEmpty()) {
                    binding.tilConfirmPassword.error = if (v != confirm) "Passwords do not match" else null
                }
            }
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
        })

        binding.etConfirmPassword.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                val pass    = binding.etPassword.text.toString()
                val confirm = s.toString()
                binding.tilConfirmPassword.error =
                    if (confirm.isNotEmpty() && pass != confirm) "Passwords do not match" else null
            }
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
        })
    }

    // ── Toggle login / register ────────────────────────────────────────────────

    private fun toggleMode() {
        showingLogin = !showingLogin
        binding.tvTitle.text       = if (showingLogin) "Sign In" else "Create Account"
        binding.btnSubmit.text     = if (showingLogin) "Sign In" else "Register"
        binding.btnToggleMode.text =
            if (showingLogin) "Don't have an account? Register"
            else              "Already have an account? Sign In"
        binding.tilEmail.visibility          = if (showingLogin) View.GONE else View.VISIBLE
        binding.tilConfirmPassword.visibility = if (showingLogin) View.GONE else View.VISIBLE
        binding.tvPasswordHint.visibility    = if (showingLogin) View.GONE else View.VISIBLE
        clearErrors()
    }

    // ── Submit ─────────────────────────────────────────────────────────────────

    private fun handleSubmit() {
        val username = binding.etUsername.text.toString().trim()
        val password = binding.etPassword.text.toString()

        // ── Validate username ──────────────────────────────────────────────────
        if (username.isEmpty()) {
            binding.tilUsername.error = "Username is required"; return
        }
        if (username.length < 3) {
            binding.tilUsername.error = "At least 3 characters"; return
        }
        if (username.length > 20) {
            binding.tilUsername.error = "Maximum 20 characters"; return
        }
        if (!username[0].isLetter()) {
            binding.tilUsername.error = "Must start with a letter"; return
        }
        if (!username.matches(Regex("[a-zA-Z0-9_]+"))) {
            binding.tilUsername.error = "Only letters, digits, underscores"; return
        }

        if (!showingLogin) {
            // ── Full password validation for register ──────────────────────────
            if (password.length < 8) {
                binding.tilPassword.error = "Minimum 8 characters"; return
            }
            if (password.length > 72) {
                binding.tilPassword.error = "Maximum 72 characters"; return
            }
            if (!password.any { it.isUpperCase() }) {
                binding.tilPassword.error = "Add an uppercase letter (A-Z)"; return
            }
            if (!password.any { it.isLowerCase() }) {
                binding.tilPassword.error = "Add a lowercase letter (a-z)"; return
            }
            if (!password.any { it.isDigit() }) {
                binding.tilPassword.error = "Add a number (0-9)"; return
            }
            if (!password.any { it in "@#\$%^&+=!*()_-" }) {
                binding.tilPassword.error = "Add a special character (@#\$%^&+=!*()_-)"; return
            }
            if (password.contains(' ')) {
                binding.tilPassword.error = "No spaces allowed"; return
            }
            val confirm = binding.etConfirmPassword.text.toString()
            if (password != confirm) {
                binding.tilConfirmPassword.error = "Passwords do not match"; return
            }
        } else {
            // ── Login: just check non-empty ────────────────────────────────────
            if (password.isEmpty()) {
                binding.tilPassword.error = "Password is required"; return
            }
        }

        setLoading(true)
        lifecycleScope.launch {
            try {
                if (showingLogin) doLogin(username, password)
                else              doRegister(username, password)
            } catch (e: UnknownHostException) {
                showError("No internet connection")
            } catch (e: HttpException) {
                showError("Server error (${e.code()})")
            } catch (e: Exception) {
                showError(e.localizedMessage ?: "Unknown error")
            } finally {
                setLoading(false)
            }
        }
    }

    private suspend fun doLogin(username: String, password: String) {
        val resp = withContext(Dispatchers.IO) {
            ApiClient.getApiService().login(LoginRequest(username, password))
        }
        val body = resp.body()
        if (resp.isSuccessful && body?.success == true && body.token != null) {
            tokenManager.saveToken(body.token)
            tokenManager.saveUsername(body.username ?: username)
            routeAfterAuth(body.consentRequired)
        } else {
            showError(body?.message ?: "Login failed — check your credentials")
        }
    }

    private suspend fun doRegister(username: String, password: String) {
        val email = binding.etEmail.text.toString().trim()
        val resp = withContext(Dispatchers.IO) {
            ApiClient.getApiService().register(RegisterRequest(username, email, password))
        }
        val body = resp.body()
        if (resp.isSuccessful && body?.success == true && body.token != null) {
            tokenManager.saveToken(body.token)
            tokenManager.saveUsername(body.username ?: username)
            routeAfterAuth(body.consentRequired)
        } else {
            showError(body?.message ?: "Registration failed")
        }
    }

    private fun routeAfterAuth(consentRequired: Boolean) {
        val dest = if (consentRequired) ConsentActivity::class.java else MainActivity::class.java
        startActivity(Intent(this, dest))
        finish()
    }

    private fun setLoading(loading: Boolean) {
        binding.progressBar.visibility = if (loading) View.VISIBLE else View.GONE
        binding.btnSubmit.isEnabled    = !loading
        binding.btnSubmit.text         = if (loading) {
            if (showingLogin) "Signing in…" else "Creating account…"
        } else {
            if (showingLogin) "Sign In" else "Register"
        }
    }

    private fun showError(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    private fun clearErrors() {
        binding.tilUsername.error        = null
        binding.tilPassword.error        = null
        binding.tilEmail.error           = null
        binding.tilConfirmPassword.error = null
    }
}
