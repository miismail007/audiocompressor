package com.miismail.voicecompressor.ui

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.miismail.voicecompressor.R
import com.miismail.voicecompressor.core.Sizes
import com.miismail.voicecompressor.core.VoiceSettings
import com.miismail.voicecompressor.encoder.SourceFile
import com.miismail.voicecompressor.service.CompressionRepository
import com.miismail.voicecompressor.service.CompressionState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    onPick: () -> Unit,
    onCompress: (SourceFile) -> Unit,
    onCancel: () -> Unit,
    onReset: () -> Unit,
    onPlay: (Uri) -> Unit,
) {
    val state by CompressionRepository.state.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(title = {
                Column {
                    Text(stringResource(R.string.app_name))
                    Text(VoiceSettings.SUMMARY, style = MaterialTheme.typography.labelMedium)
                }
            })
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            when (val s = state) {
                CompressionState.Idle -> {
                    Text(stringResource(R.string.idle_hint), style = MaterialTheme.typography.bodyLarge)
                    Button(onClick = onPick, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.pick_file))
                    }
                    Text(stringResource(R.string.share_hint), style = MaterialTheme.typography.bodyMedium)
                }

                is CompressionState.Inspecting -> {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CircularProgressIndicator()
                        Text(stringResource(R.string.reading_file))
                    }
                }

                is CompressionState.Ready -> {
                    SourceCard(s.source)
                    Button(onClick = { onCompress(s.source) }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.compress))
                    }
                    OutlinedButton(onClick = onPick, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.pick_another))
                    }
                }

                is CompressionState.Running -> {
                    SourceCard(s.source)
                    if (s.progress == null) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text(stringResource(R.string.compressing))
                    } else {
                        LinearProgressIndicator(progress = { s.progress }, modifier = Modifier.fillMaxWidth())
                        Text(stringResource(R.string.compressing_pct, (s.progress * 100).toInt()))
                    }
                    OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.cancel))
                    }
                }

                is CompressionState.Done -> {
                    SourceCard(s.source)
                    ResultCard(s)
                    s.saved.uri?.let { uri ->
                        Button(onClick = { onPlay(uri) }, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.play))
                        }
                    }
                    OutlinedButton(onClick = onReset, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.compress_another))
                    }
                }

                is CompressionState.Skipped -> {
                    SourceCard(s.source)
                    Message(
                        stringResource(R.string.skipped_title),
                        stringResource(
                            R.string.skipped_body,
                            Sizes.human(s.source.sizeBytes),
                            Sizes.human(s.wouldBeBytes),
                        ),
                    )
                    OutlinedButton(onClick = onReset, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.compress_another))
                    }
                }

                is CompressionState.Failed -> {
                    s.source?.let { SourceCard(it) }
                    Message(stringResource(R.string.failed_title), s.message, error = true)
                    s.source?.let { src ->
                        Button(onClick = { onCompress(src) }, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.try_again))
                        }
                    }
                    OutlinedButton(onClick = onPick, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.pick_another))
                    }
                }

                is CompressionState.Cancelled -> {
                    SourceCard(s.source)
                    Message(stringResource(R.string.cancelled_title), stringResource(R.string.cancelled_body))
                    Button(onClick = { onCompress(s.source) }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.compress))
                    }
                    OutlinedButton(onClick = onPick, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.pick_another))
                    }
                }
            }
        }
    }
}

@Composable
private fun SourceCard(source: SourceFile) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(
                source.displayName,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            val details = listOfNotNull(
                source.sizeBytes.takeIf { it >= 0 }?.let(Sizes::human),
                source.durationMs?.let(Sizes::duration),
            ).joinToString(" · ")
            if (details.isNotEmpty()) Text(details, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun ResultCard(done: CompressionState.Done) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            StatRow(stringResource(R.string.original), Sizes.human(done.source.sizeBytes))
            StatRow(stringResource(R.string.compressed), Sizes.human(done.outputBytes))
            Sizes.percentSaved(done.source.sizeBytes, done.outputBytes)?.let {
                StatRow(stringResource(R.string.saved), "$it%", bold = true)
            }
            Spacer(Modifier.height(4.dp))
            Text(stringResource(R.string.saved_to, done.saved.location), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun StatRow(label: String, value: String, bold: Boolean = false) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label)
        Text(value, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)
    }
}

@Composable
private fun Message(title: String, body: String, error: Boolean = false) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = if (error) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
        else CardDefaults.cardColors(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(body, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
