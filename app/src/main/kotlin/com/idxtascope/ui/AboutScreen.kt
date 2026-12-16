package com.idxtascope.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.idxtascope.BuildConfig
import com.idxtascope.data.Updater

@Composable
fun AboutScreen(update: UpdateUi, onCheck: () -> Unit, onInstall: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("About & updates", style = MaterialTheme.typography.headlineSmall)
        GlassCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("IDX TA Scope", fontWeight = FontWeight.Bold)
                Text("Installed version ${Updater.currentVersion}", style = MaterialTheme.typography.bodyMedium)
                if (Updater.configured) Text("Updates from github.com/${BuildConfig.GITHUB_REPO}/releases", style = MaterialTheme.typography.bodySmall)

                when (update) {
                    UpdateUi.Idle -> Button(onClick = onCheck) { Text("Check for updates") }
                    UpdateUi.Checking -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    UpdateUi.UpToDate -> {
                        Text("You're on the latest release.")
                        Button(onClick = onCheck) { Text("Check again") }
                    }
                    is UpdateUi.Available -> {
                        Text("Update ${update.info.tag} is available.", fontWeight = FontWeight.SemiBold)
                        if (update.info.notes.isNotBlank()) Text(update.info.notes.take(500), style = MaterialTheme.typography.bodySmall)
                        Button(onClick = onInstall) { Text("Download & install") }
                    }
                    is UpdateUi.Downloading -> {
                        Text("Downloading ${update.info.tag}…")
                        LinearProgressIndicator(progress = { update.progress }, modifier = Modifier.fillMaxWidth())
                    }
                    is UpdateUi.Ready -> {
                        Text("${update.info.tag} downloaded.")
                        Button(onClick = onInstall) { Text("Install") }
                    }
                    is UpdateUi.Failed -> {
                        Text(update.message, color = DownColor)
                        Button(onClick = onCheck) { Text("Try again") }
                    }
                }
                Text(
                    "Android asks you to confirm the install, and may ask you to allow installs from this app first.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}
