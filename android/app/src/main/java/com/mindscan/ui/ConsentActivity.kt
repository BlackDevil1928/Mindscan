package com.mindscan.ui

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.mindscan.databinding.ActivityConsentBinding
import com.mindscan.network.ApiClient
import com.mindscan.util.TokenManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Consent screen — shown to new users after registration.
 *
 * Explains:
 *   • What data is collected (app usage, sleep, activity)
 *   • Why (stress prediction model)
 *   • User rights (can delete account / withdraw consent any time)
 *
 * Sends consent decision to /api/auth/consent before proceeding.
 */
class ConsentActivity : AppCompatActivity() {

    private lateinit var binding: ActivityConsentBinding
    private lateinit var tokenManager: TokenManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityConsentBinding.inflate(layoutInflater)
        setContentView(binding.root)

        tokenManager = TokenManager(this)

        binding.tvConsentTitle.text = "Data Collection Consent"
        binding.tvConsentBody.text = """
            MindScan collects the following data to predict your stress level:

            📱 App usage statistics (screen time per app)
            😴 Sleep duration & quality (you enter manually)
            🚶 Physical activity & step count (you enter manually)
            🔔 Notification count (approximate)

            This data is sent to our secure server and analysed by our AI model.
            No data is sold to third parties.

            You can delete your account and all data at any time from Settings.

            By tapping "I Agree", you consent to this data collection.
        """.trimIndent()

        binding.btnConsentAccept.setOnClickListener { sendConsent(true) }
        binding.btnConsentDecline.setOnClickListener { sendConsent(false) }
    }

    private fun sendConsent(accepted: Boolean) {
        binding.btnConsentAccept.isEnabled  = false
        binding.btnConsentDecline.isEnabled = false

        lifecycleScope.launch {
            try {
                val username = withContext(Dispatchers.IO) {
                    tokenManager.getUsername().first()
                } ?: ""

                withContext(Dispatchers.IO) {
                    ApiClient.getApiService().recordConsent(username, accepted)
                }

                if (!accepted) {
                    Toast.makeText(
                        this@ConsentActivity,
                        "You can still use MindScan with manual input only.",
                        Toast.LENGTH_LONG
                    ).show()
                }

            } catch (e: Exception) {
                // Consent call failure is non-blocking — proceed anyway
            } finally {
                startActivity(Intent(this@ConsentActivity, MainActivity::class.java))
                finish()
            }
        }
    }
}
