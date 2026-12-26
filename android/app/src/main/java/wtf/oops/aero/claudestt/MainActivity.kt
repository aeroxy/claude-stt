package wtf.oops.aero.claudestt

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import wtf.oops.aero.claudestt.ui.ClaudeSttApp
import wtf.oops.aero.claudestt.ui.ClaudeSttTheme

class MainActivity : ComponentActivity() {
    private val dictation: Dictation by viewModels()

    private val micConsent = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) dictation.tap() else dictation.micProblem = Dictation.MicProblem.NOT_ALLOWED
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { ClaudeSttTheme { ClaudeSttApp(dictation, onTap = ::tap) } }
    }

    override fun onStart() {
        super.onStart()
        dictation.connect()
    }

    // Android silences the microphone of an app that's off the screen, so there's nothing to stay connected for.
    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) dictation.disconnect()
    }

    private fun tap() {
        if (!dictation.tapRecords || checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            dictation.tap()
        } else {
            micConsent.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
}
