package com.kokororeader.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.kokororeader.app.playback.EngineStatus
import com.kokororeader.app.tts.VoiceFiles

private val totalMb = VoiceFiles.TOTAL_BYTES / 1_000_000

/** Everything about getting the voices ready. Shows nothing once they are. */
@Composable
fun VoiceSetupCard(status: EngineStatus, onDownload: () -> Unit, onCancel: () -> Unit) {
    when (status) {
        EngineStatus.Idle, EngineStatus.Ready -> Unit

        is EngineStatus.NeedsVoices -> SetupCard("Get the voices") {
            Text(
                "SpeakerBook needs a one-time $totalMb MB download before it can read aloud. " +
                    "Use Wi-Fi if you can. After that it works without internet.",
                style = MaterialTheme.typography.bodyMedium
            )
            if (status.problem != null) {
                Text(status.problem, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            }
            Button(onClick = onDownload, modifier = Modifier.fillMaxWidth().height(50.dp)) {
                Text(if (status.problem == null) "Download voices" else "Try again")
            }
        }

        is EngineStatus.Downloading -> SetupCard("Downloading the voices") {
            Bar(status.done.toFloat() / VoiceFiles.TOTAL_BYTES)
            Text(
                "${status.done / 1_000_000} of $totalMb MB. Keep the app open. If it stops, it picks up where it left off.",
                style = MaterialTheme.typography.bodyMedium
            )
            TextButton(onClick = onCancel) { Text("Stop") }
        }

        is EngineStatus.Preparing -> SetupCard(status.label) { Bar(status.progress) }

        is EngineStatus.Error -> SetupCard("The voices couldn't start") {
            Text(status.message, style = MaterialTheme.typography.bodyMedium)
            Button(onClick = onDownload) { Text("Try again") }
        }
    }
}

@Composable
private fun Bar(progress: Float) {
    LinearProgressIndicator(
        progress = { progress.coerceIn(0.02f, 1f) },
        modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp))
    )
}

@Composable
private fun SetupCard(title: String, content: @Composable () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
        ),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}
