package com.moongram.sanke

import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import com.moongram.sanke.databinding.ActivityApiSettingsBinding

/**
 * Экран ввода api_id / api_hash прямо на устройстве.
 *
 * Показывается, когда креды не настроены (нет ни в local.properties,
 * ни в SharedPreferences). После сохранения уходит в LoginActivity.
 */
class ApiSettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityApiSettingsBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityApiSettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // Подставляем уже известные креды, если они есть (например, из BuildConfig)
        if (TdConfig.API_ID != TdConfig.STUB_API_ID) {
            binding.etApiId.setText(TdConfig.API_ID.toString())
        }
        if (TdConfig.API_HASH.isNotEmpty()) {
            binding.etApiHash.setText(TdConfig.API_HASH)
        }

        binding.btnSaveApi.setOnClickListener { saveAndContinue() }
    }

    private fun saveAndContinue() {
        val idText = binding.etApiId.text?.toString()?.trim().orEmpty()
        val hash = binding.etApiHash.text?.toString()?.trim().orEmpty()

        if (idText.isEmpty() || hash.isEmpty()) {
            showError(getString(R.string.api_error_empty))
            return
        }

        val apiId = idText.toIntOrNull()
        if (apiId == null || apiId == 0) {
            showError(getString(R.string.api_error_bad_id))
            return
        }

        hideError()
        TdConfig.save(applicationContext, apiId, hash)

        // TDLib-клиент уже создан в Application.onCreate и завис в
        // WaitTdlibParameters — переотправляем параметры с новыми кредами.
        TelegramForkApplication.instance?.retryTdlibParameters()

        startActivity(Intent(this, LoginActivity::class.java))
        finish()
    }

    private fun showError(message: String) {
        binding.tvApiError.text = message
        binding.tvApiError.visibility = View.VISIBLE
    }

    private fun hideError() {
        binding.tvApiError.visibility = View.GONE
    }
}
