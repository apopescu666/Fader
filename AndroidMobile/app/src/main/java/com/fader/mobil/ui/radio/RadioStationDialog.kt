package com.fader.mobil.ui.radio

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fader.mobil.radio.RadioStation
import com.fader.mobil.radio.RadioStreamTester
import com.fader.mobil.radio.RadioUrlPolicy
import com.fader.mobil.ui.theme.Accent
import com.fader.mobil.ui.theme.TextSecondary
import kotlinx.coroutines.launch

/** Add or edit a custom station. Validation is local and never plays audio. */
@Composable
fun RadioStationDialog(
    initial: RadioStation?,
    onDismiss: () -> Unit,
    onSave: (name: String, url: String, logo: String, country: String, genre: String, description: String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val tester = remember { RadioStreamTester() }
    var name by remember(initial) { mutableStateOf(initial?.name.orEmpty()) }
    var url by remember(initial) { mutableStateOf(initial?.url.orEmpty()) }
    var logo by remember(initial) { mutableStateOf(initial?.faviconUrl.orEmpty()) }
    var country by remember(initial) { mutableStateOf(initial?.countryName.orEmpty()) }
    var genre by remember(initial) { mutableStateOf(initial?.genreLabel.orEmpty()) }
    var description by remember(initial) { mutableStateOf(initial?.description.orEmpty()) }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<String?>(null) }

    val urlValid = RadioUrlPolicy.isSecure(url)
    val logoValid = logo.isBlank() || RadioUrlPolicy.isSecure(logo)
    val canSave = name.isNotBlank() && urlValid && logoValid && !testing

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = com.fader.mobil.ui.theme.Surface1,
        title = { Text(if (initial == null) "Add station" else "Edit station") },
        text = {
            Column(
                Modifier
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Station name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = {
                        url = it
                        testResult = null
                    },
                    label = { Text("HTTPS stream URL") },
                    singleLine = true,
                    isError = url.isNotBlank() && !urlValid,
                    supportingText = {
                        if (url.isNotBlank() && !urlValid) {
                            Text("Only valid HTTPS URLs are accepted", color = com.fader.mobil.ui.theme.FavoriteRed, fontSize = 11.sp)
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                )
                OutlinedTextField(
                    value = logo,
                    onValueChange = { logo = it },
                    label = { Text("Logo URL (optional)") },
                    singleLine = true,
                    isError = logo.isNotBlank() && !logoValid,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                )
                OutlinedTextField(
                    value = country,
                    onValueChange = { country = it },
                    label = { Text("Country (optional)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                )
                OutlinedTextField(
                    value = genre,
                    onValueChange = { genre = it },
                    label = { Text("Genre (optional)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Description (optional)") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                )
                androidx.compose.foundation.layout.Row(
                    Modifier.fillMaxWidth().padding(top = 10.dp),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                ) {
                    TextButton(
                        enabled = urlValid && !testing,
                        onClick = {
                            scope.launch {
                                testing = true
                                testResult = tester.test(url).detail
                                testing = false
                            }
                        },
                    ) {
                        Text("Test connection", color = if (urlValid) Accent else TextSecondary)
                    }
                    if (testing) {
                        CircularProgressIndicator(
                            color = Accent,
                            strokeWidth = 2.dp,
                            modifier = Modifier.padding(start = 6.dp).then(Modifier.heightIn(min = 16.dp)),
                        )
                    }
                }
                testResult?.let {
                    Text(it, color = TextSecondary, fontSize = 12.sp, modifier = Modifier.padding(start = 6.dp))
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = canSave,
                onClick = {
                    onSave(name, url, logo, country, genre, description)
                },
            ) {
                Text("Save", color = if (canSave) Accent else TextSecondary)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = TextSecondary) }
        },
    )
}
