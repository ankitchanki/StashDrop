package com.vibe.stashdrop.features.stashshelf

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import com.vibe.stashdrop.MainActivity
import com.vibe.stashdrop.StashDropApplication
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Retain an in-flight import over configuration changes; don't re-run the share on rotation. */
internal class ShareImportViewModel(application: android.app.Application) : AndroidViewModel(application) {
    private var started = false
    private val mutableResult = MutableStateFlow<ShareImportResult?>(null)
    val result = mutableResult.asStateFlow()

    fun start(payload: SharePayload) {
        if (started) return
        started = true
        val repository = getApplication<StashDropApplication>().repository
        viewModelScope.launch {
            mutableResult.value = importShare(payload,
                saveText = { repository.addText(it) },
                saveUri = { repository.importUri(it) })
        }
    }
}

class ReceiveShareActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val model = ViewModelProvider(this)[ShareImportViewModel::class.java]
        model.start(readSharePayload(intent, packageName))
        lifecycleScope.launch {
            val result = model.result.filterNotNull().first()
            if (result.skipped == 0) {
                Toast.makeText(this@ReceiveShareActivity, result.message(), Toast.LENGTH_SHORT).show()
                finish()
            } else {
                // A toast can truncate partial failures on modern Android. Keep a small,
                // dismissible receipt with actual per-reason counts; never claim a failed save.
                val receipt = AlertDialog.Builder(this@ReceiveShareActivity)
                    .setTitle(result.message())
                    .setMessage(result.details() + "\n\nStashDrop did not remove the original items.")
                    .setPositiveButton("Done") { _, _ -> finish() }
                    .setOnCancelListener { finish() }
                if(result.saved > 0) receipt.setNegativeButton("View shelf") { _, _ ->
                    startActivity(Intent(this@ReceiveShareActivity, MainActivity::class.java)
                        .putExtra(MainActivity.OPEN_SHELF, true))
                    finish()
                }
                receipt.show()
            }
        }
    }
}
