package wtf.oops.aero.claudestt

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import wtf.oops.aero.claudestt.ui.BubbleScreen
import wtf.oops.aero.claudestt.ui.ClaudeSttTheme

/** Setting up the bubble. An activity of its own, so that Android's accessibility settings can open it too. */
class BubbleActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { ClaudeSttTheme { BubbleScreen(onBack = ::finish) } }
    }
}
