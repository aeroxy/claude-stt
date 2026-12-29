@file:OptIn(ExperimentalMaterial3Api::class)

package wtf.oops.aero.claudestt.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.google.zxing.client.android.Intents
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import wtf.oops.aero.claudestt.Dictation
import wtf.oops.aero.claudestt.Dictation.MicProblem
import wtf.oops.aero.claudestt.Dictation.Phase
import wtf.oops.aero.claudestt.Mode
import wtf.oops.aero.claudestt.R
import wtf.oops.aero.claudestt.core.Link
import wtf.oops.aero.claudestt.core.MacMode
import wtf.oops.aero.claudestt.core.Pairing
import kotlin.math.PI

@Composable
fun ClaudeSttApp(dictation: Dictation, onTap: () -> Unit) {
    var editing by rememberSaveable { mutableStateOf(false) }
    val pairing = dictation.pairing
    if (pairing == null || editing) {
        BackHandler(enabled = editing) { editing = false }
        PairScreen(pairing, onBack = { editing = false }.takeIf { pairing != null }) {
            dictation.pair(it)
            editing = false
        }
    } else {
        TalkScreen(dictation, pairing, onTap, onEdit = { editing = true })
    }
}

@Composable
private fun TalkScreen(dictation: Dictation, pairing: Pairing, onTap: () -> Unit, onEdit: () -> Unit) {
    val link = dictation.link
    val microphone = dictation.mode == Mode.MICROPHONE
    // What the Mac is transcribing doesn't matter to a microphone.
    val mac = (link as? Link.Connected)?.mode?.takeIf { !microphone }
    val recording = dictation.phase == Phase.RECORDING
    val finishing = dictation.phase == Phase.ENDING || mac == MacMode.FINISHING
    val (title, detail) = when {
        recording && microphone -> stringResource(R.string.streaming) to stringResource(R.string.streaming_hint)
        recording -> stringResource(R.string.listening) to stringResource(R.string.listening_hint)
        finishing -> stringResource(R.string.finishing) to ""
        mac == MacMode.BUSY -> stringResource(R.string.mac_listening) to stringResource(R.string.listening_hint)
        link is Link.Connected -> stringResource(if (microphone) R.string.ready_microphone else R.string.ready) to
            link.message.takeIf { dictation.tried == dictation.mode }.orEmpty().ifEmpty { stringResource(if (microphone) R.string.ready_microphone_hint else R.string.ready_hint) }
        link == Link.WrongCode -> stringResource(R.string.wrong_code) to stringResource(R.string.wrong_code_hint)
        link == Link.Unreachable -> stringResource(R.string.unreachable) to stringResource(R.string.unreachable_hint, pairing.host)
        else -> stringResource(R.string.connecting) to pairing.host
    }

    val view = LocalView.current
    DisposableEffect(recording) {
        view.keepScreenOn = recording
        onDispose { view.keepScreenOn = false }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.app_name)) },
                actions = {
                    IconButton(onClick = onEdit, enabled = dictation.phase == Phase.READY) { Icon(Icons.Default.Settings, contentDescription = stringResource(R.string.pair_title)) }
                },
            )
        },
    ) { padding ->
        BoxWithConstraints(Modifier.padding(padding)) {
            // The parts above and below the button are equally tall, so it stays in the middle whatever the text says. It scrolls when they don't fit, such as in landscape.
            Column(
                Modifier.verticalScroll(rememberScrollState()).heightIn(min = maxHeight).height(IntrinsicSize.Max).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    ModeSwitch(dictation.mode, enabled = dictation.phase == Phase.READY, onSelect = dictation::use)
                }
                TalkButton(
                    icon = if (microphone) R.drawable.ic_mic else R.drawable.ic_bot,
                    listening = recording || (mac == MacMode.BUSY && !finishing),
                    busy = finishing || link == Link.Connecting,
                    enabled = link is Link.Connected && !finishing,
                    level = dictation.level,
                    label = title,
                    onClick = onTap,
                )
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
                    Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                    if (link == Link.WrongCode) Button(onClick = onEdit, shape = MaterialTheme.shapes.medium) { Text(stringResource(R.string.pair_title)) }
                    dictation.micProblem?.let {
                        Text(
                            stringResource(if (it == MicProblem.NOT_ALLOWED) R.string.mic_not_allowed else R.string.mic_unavailable),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ModeSwitch(selected: Mode, enabled: Boolean, onSelect: (Mode) -> Unit) {
    val labels = listOf(Mode.TRANSCRIBE to R.string.mode_transcribe, Mode.MICROPHONE to R.string.mode_microphone)
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        labels.forEachIndexed { index, (mode, label) ->
            SegmentedButton(
                selected = mode == selected,
                onClick = { onSelect(mode) },
                enabled = enabled,
                shape = SegmentedButtonDefaults.itemShape(index = index, count = labels.size, baseShape = MaterialTheme.shapes.medium),
                // Material would fade the selected label too, and faded it can't be read on orange.
                colors = SegmentedButtonDefaults.colors(disabledActiveContentColor = MaterialTheme.colorScheme.onSecondaryContainer),
            ) { Text(stringResource(label), maxLines = 1) }
        }
    }
}

private val Grey = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })

/** The logo as a button, big enough to hit without looking. The outline follows the voice, and the bot is grey when there's no Mac to talk to, as on the Mac. */
@Composable
private fun TalkButton(@DrawableRes icon: Int, listening: Boolean, busy: Boolean, enabled: Boolean, level: Float, label: String, onClick: () -> Unit) {
    val scale by animateFloatAsState(1f + 0.28f * level, label = "outline")
    Box(Modifier.size(256.dp), contentAlignment = Alignment.Center) {
        if (listening) {
            Box(
                Modifier.size(196.dp).graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }.border(3.dp, Orange, RoundedCornerShape(50.dp)),
            )
        }
        if (busy) BusyOutline()
        Surface(
            onClick = onClick,
            enabled = enabled,
            shape = RoundedCornerShape(40.dp),
            color = Tile,
            contentColor = Paper,
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),  // the icon's rim, which shows the edge in dark mode
            modifier = Modifier.size(176.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Image(painterResource(icon), contentDescription = label, colorFilter = Grey.takeUnless { enabled || busy })
            }
        }
    }
}

/** A quarter of the outline, running around the button. */
@Composable
private fun BusyOutline() {
    val turn by rememberInfiniteTransition(label = "busy").animateFloat(0f, 1f, infiniteRepeatable(tween(1200, easing = LinearEasing)), label = "turn")
    Canvas(Modifier.size(196.dp).progressSemantics()) {
        val stroke = 3.dp.toPx()
        val side = size.width - stroke
        val radius = 50.dp.toPx() - stroke / 2
        val length = 4 * (side - 2 * radius) + 2 * PI.toFloat() * radius
        drawRoundRect(
            color = Orange,
            topLeft = Offset(stroke / 2, stroke / 2),
            size = Size(side, side),
            cornerRadius = CornerRadius(radius),
            style = Stroke(stroke, cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(length / 4, length * 3 / 4), (1 - turn) * length)),
        )
    }
}

@Composable
private fun PairScreen(current: Pairing?, onBack: (() -> Unit)?, onPair: (Pairing) -> Unit) {
    var address by rememberSaveable {
        mutableStateOf(current?.run { if (port == Pairing.DEFAULT_PORT) host else "$host:$port" }.orEmpty())
    }
    var code by rememberSaveable { mutableStateOf(current?.code.orEmpty()) }
    val pairing = Pairing.of(address, code)
    var scanProblem by rememberSaveable { mutableStateOf<Int?>(null) }
    val scanner = rememberLauncherForActivityResult(ScanContract()) { result ->
        val text = result.contents
        val scanned = text?.let(Pairing::fromQr)
        scanProblem = when {
            result.originalIntent?.hasExtra(Intents.Scan.MISSING_CAMERA_PERMISSION) == true -> R.string.scan_no_camera
            text != null && scanned == null -> R.string.scan_not_ours
            else -> null
        }
        scanned?.let(onPair)
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.pair_title)) },
                navigationIcon = {
                    if (onBack != null) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).imePadding().fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(stringResource(R.string.pair_body), style = MaterialTheme.typography.bodyMedium)
            Button(
                onClick = {
                    scanner.launch(
                        ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setPrompt("").setBeepEnabled(false).setOrientationLocked(false)
                            .addExtra(Intents.Scan.SHOW_MISSING_CAMERA_PERMISSION_DIALOG, false),  // its text blames a broken camera
                    )
                },
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.scan)) }
            scanProblem?.let { Text(stringResource(it), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
            HorizontalDivider()
            Text(stringResource(R.string.pair_type), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(
                value = address,
                onValueChange = { address = it },
                label = { Text(stringResource(R.string.pair_address)) },
                placeholder = { Text("192.168.1.20") },
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = code,
                onValueChange = { code = it },
                label = { Text(stringResource(R.string.pair_code)) },
                placeholder = { Text("XXXX-XXXX-XXXX-XXXX") },
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedButton(
                onClick = { pairing?.let(onPair) },
                enabled = pairing != null,
                shape = MaterialTheme.shapes.medium,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = if (pairing != null) 1f else 0.38f)),
            ) { Text(stringResource(R.string.pair_connect)) }
        }
    }
}
