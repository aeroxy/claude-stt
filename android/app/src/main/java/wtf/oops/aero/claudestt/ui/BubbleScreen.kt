@file:OptIn(ExperimentalMaterial3Api::class)

package wtf.oops.aero.claudestt.ui

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import wtf.oops.aero.claudestt.BubbleSettings
import wtf.oops.aero.claudestt.R
import wtf.oops.aero.claudestt.core.VoiceServer

/** The three things the bubble needs, each with a tick once it's there: a server, the microphone and Android's permission. */
@Composable
internal fun BubbleScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val settings = remember { BubbleSettings(context) }
    var saved by remember { mutableStateOf(settings.server) }
    var address by rememberSaveable { mutableStateOf(saved?.address.orEmpty()) }
    var key by rememberSaveable { mutableStateOf(saved?.key.orEmpty()) }
    var scanProblem by rememberSaveable { mutableStateOf<Int?>(null) }
    val server = VoiceServer.of(address, key)
    val scan = rememberQrScanner { text ->
        val scanned = text?.let(VoiceServer::normalizeKey)
        scanProblem = if (text == null) R.string.scan_no_camera else if (scanned == null) R.string.bubble_scan_not_a_key else null
        if (scanned != null) key = scanned
    }

    // Both are given outside this screen, so look again whenever it's back in front.
    val focused = LocalWindowInfo.current.isWindowFocused
    val hears = remember(focused) { context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED }
    val on = remember(focused) { isBubbleOn(context) }
    var micRefused by rememberSaveable { mutableStateOf(false) }
    val askForMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { micRefused = !it }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.bubble_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back)) }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).imePadding().fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(stringResource(if (saved != null && hears && on) R.string.bubble_ready else R.string.bubble_body), style = MaterialTheme.typography.bodyMedium)

            Step(R.string.bubble_server, done = saved != null)
            OutlinedTextField(
                value = address,
                onValueChange = { address = it },
                label = { Text(stringResource(R.string.pair_address)) },
                placeholder = { Text("stt.example.com") },
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = key,
                onValueChange = { key = it },
                label = { Text(stringResource(R.string.bubble_key)) },
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth(),
            )
            scanProblem?.let { Text(stringResource(it), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Secondary(R.string.bubble_scan_key, onClick = scan)
                Button(
                    onClick = {
                        settings.server = server
                        saved = server
                    },
                    // Emptying both forgets the server, which turns the bubble off.
                    enabled = (server != null || (address.isBlank() && key.isBlank())) && (server?.address != saved?.address || server?.key != saved?.key),
                    shape = MaterialTheme.shapes.medium,
                ) { Text(stringResource(R.string.bubble_save)) }
            }

            HorizontalDivider()
            Step(R.string.bubble_mic, done = hears)
            if (!hears) {
                // Android stops asking after a second no, and the button would seem dead.
                if (micRefused) Hint(R.string.mic_not_allowed)
                Secondary(R.string.bubble_allow) { askForMic.launch(Manifest.permission.RECORD_AUDIO) }
            }

            HorizontalDivider()
            Step(R.string.bubble_access, done = on)
            Hint(R.string.bubble_access_hint)
            Secondary(R.string.bubble_access_open) { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            if (!on) {
                Hint(R.string.bubble_restricted)
                Secondary(R.string.bubble_app_info) {
                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
                }
            }

            HorizontalDivider()
            Hint(R.string.bubble_use)
            Hint(R.string.bubble_killed)
        }
    }
}

@Composable
private fun Step(title: Int, done: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
        if (done) Icon(Icons.Default.Check, contentDescription = stringResource(R.string.bubble_done), tint = Orange)
    }
}

@Composable
private fun Hint(text: Int) = Text(stringResource(text), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Secondary(text: Int, onClick: () -> Unit) = OutlinedButton(
    onClick = onClick,
    shape = MaterialTheme.shapes.medium,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
) { Text(stringResource(text)) }

private fun isBubbleOn(context: Context): Boolean =
    context.getSystemService(AccessibilityManager::class.java)
        .getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
        .any { it.resolveInfo.serviceInfo.packageName == context.packageName }
