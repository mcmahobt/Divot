package io.github.mcmahobt.golfswing

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.mcmahobt.golfswing.ui.AppTheme
import io.github.mcmahobt.golfswing.ui.CameraTestScreen
import io.github.mcmahobt.golfswing.ui.ScrubberScreen
import io.github.mcmahobt.golfswing.ui.ScrubberViewModel

class MainActivity : ComponentActivity() {

    private val viewModel: ScrubberViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) openFromIntent(intent)
        setContent {
            AppTheme {
                if (showCamera) {
                    BackHandler { showCamera = false }
                    CameraTestScreen(
                        onBack = { showCamera = false },
                        onRecorded = { file ->
                            showCamera = false
                            viewModel.open(Uri.fromFile(file))
                        },
                    )
                } else {
                    ScrubberScreen(viewModel, onCamera = { showCamera = true })
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openFromIntent(intent)
    }

    private var showCamera by mutableStateOf(false)

    /** A video shared or opened from Gallery (or sent by adb while testing). */
    private fun openFromIntent(intent: Intent?) {
        // For testing from the PC: adb ... --ez camera_test true
        if (intent?.getBooleanExtra("camera_test", false) == true) showCamera = true
        val uri: Uri? = when (intent?.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND ->
                if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
            else -> null
        }
        if (uri != null) viewModel.open(uri)
    }
}
