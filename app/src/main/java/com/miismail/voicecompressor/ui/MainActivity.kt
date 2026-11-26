package com.miismail.voicecompressor.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import com.miismail.voicecompressor.R
import com.miismail.voicecompressor.core.VoiceSettings
import com.miismail.voicecompressor.encoder.SourceFile
import com.miismail.voicecompressor.service.CompressionRepository
import com.miismail.voicecompressor.service.CompressionService
import com.miismail.voicecompressor.service.CompressionState
import com.miismail.voicecompressor.storage.OutputStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    private val pickFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) load(uri)
    }

    /** Runtime permissions needed before compressing; result handling just proceeds. */
    private val requestPermissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
            val legacyDenied = OutputStore.needsLegacyPermission &&
                granted[Manifest.permission.WRITE_EXTERNAL_STORAGE] == false
            if (legacyDenied) {
                Toast.makeText(this, R.string.storage_permission_needed, Toast.LENGTH_LONG).show()
            } else {
                startPending()
            }
        }
    private var awaitingPermissionFor: SourceFile? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            VoiceCompressorTheme {
                MainScreen(
                    onPick = { pickFile.launch(arrayOf("audio/*", "video/*")) },
                    onCompress = ::compress,
                    onCancel = { CompressionService.cancel(this) },
                    onReset = { CompressionRepository.set(CompressionState.Idle) },
                    onPlay = ::play,
                )
            }
        }
        if (savedInstanceState == null) handleShare(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    override fun onStart() {
        super.onStart()
        CompressionRepository.uiVisible = true
    }

    override fun onStop() {
        CompressionRepository.uiVisible = false
        super.onStop()
    }

    private fun handleShare(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val uri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
        if (uri == null) {
            Toast.makeText(this, R.string.share_no_file, Toast.LENGTH_LONG).show()
            return
        }
        load(uri)
    }

    private fun load(uri: Uri) {
        if (CompressionRepository.isBusy) {
            Toast.makeText(this, R.string.busy, Toast.LENGTH_LONG).show()
            return
        }
        CompressionRepository.set(CompressionState.Inspecting(uri.lastPathSegment))
        lifecycleScope.launch {
            val state = try {
                CompressionState.Ready(withContext(Dispatchers.IO) { SourceFile.inspect(this@MainActivity, uri) })
            } catch (e: SecurityException) {
                CompressionState.Failed(null, getString(R.string.cannot_read))
            } catch (e: Exception) {
                CompressionState.Failed(null, e.message ?: getString(R.string.cannot_read))
            }
            if (!CompressionRepository.isBusy) CompressionRepository.set(state)
        }
    }

    private fun compress(source: SourceFile) {
        val needed = buildList {
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
            if (OutputStore.needsLegacyPermission) add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }

        awaitingPermissionFor = source
        if (needed.isEmpty()) startPending() else requestPermissions.launch(needed.toTypedArray())
    }

    private fun startPending() {
        val source = awaitingPermissionFor ?: return
        awaitingPermissionFor = null
        CompressionService.start(this, source)
    }

    private fun play(uri: Uri) {
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, VoiceSettings.OUTPUT_MIME)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, R.string.no_player, Toast.LENGTH_LONG).show()
        }
    }
}
