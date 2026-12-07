package com.moongram.sanke

import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import com.moongram.sanke.databinding.ActivityLoginBinding

class LoginActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLoginBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityLoginBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnSendCode.setOnClickListener {
            val phone = binding.etPhone.text.toString().trim()
            if (phone.isNotEmpty()) {
                TelegramForkApplication.instance.sendAuthenticationCodeRequest(phone)
            }
        }

        binding.btnCheckCode.setOnClickListener {
            val code = binding.etCode.text.toString().trim()
            if (code.isNotEmpty()) {
                TelegramForkApplication.instance.submitAuthenticationCode(code)
            }
        }

        binding.btnCheckPassword.setOnClickListener {
            val password = binding.etPassword.text.toString()
            if (password.isNotEmpty()) {
                TelegramForkApplication.instance.submitAuthenticationPassword(password)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val app = TelegramForkApplication.instance
        app.authStateListener = { state ->
            runOnUiThread { onAuthStateChanged(state) }
        }
        app.authErrorListener = { message ->
            runOnUiThread { showError(message) }
        }
        app.currentAuthorizationState?.let {
            onAuthStateChanged(it)
        }
    }

    override fun onStop() {
        super.onStop()
        val app = TelegramForkApplication.instance
        app.authStateListener = null
        app.authErrorListener = null
    }

    private fun onAuthStateChanged(state: String) {
        hideError()
        when (state) {
            "AuthorizationStateWaitPhoneNumber" -> showPhoneStep()
            "AuthorizationStateWaitCode" -> showCodeStep()
            "AuthorizationStateWaitPassword" -> showPasswordStep()
            "AuthorizationStateReady" -> {
                startActivity(Intent(this, MainActivity::class.java))
                finish()
            }
        }
    }

    private fun showError(message: String) {
        binding.tvLoginError.text = message
        binding.tvLoginError.visibility = View.VISIBLE
    }

    private fun hideError() {
        binding.tvLoginError.visibility = View.GONE
    }

    private fun showPhoneStep() {
        binding.etPhone.visibility = View.VISIBLE
        binding.btnSendCode.visibility = View.VISIBLE
        binding.etCode.visibility = View.GONE
        binding.btnCheckCode.visibility = View.GONE
        binding.etPassword.visibility = View.GONE
        binding.btnCheckPassword.visibility = View.GONE
    }

    private fun showCodeStep() {
        binding.etPhone.visibility = View.GONE
        binding.btnSendCode.visibility = View.GONE
        binding.etCode.visibility = View.VISIBLE
        binding.btnCheckCode.visibility = View.VISIBLE
        binding.etPassword.visibility = View.GONE
        binding.btnCheckPassword.visibility = View.GONE
    }

    private fun showPasswordStep() {
        binding.etPhone.visibility = View.GONE
        binding.btnSendCode.visibility = View.GONE
        binding.etCode.visibility = View.GONE
        binding.btnCheckCode.visibility = View.GONE
        binding.etPassword.visibility = View.VISIBLE
        binding.btnCheckPassword.visibility = View.VISIBLE
    }
}
