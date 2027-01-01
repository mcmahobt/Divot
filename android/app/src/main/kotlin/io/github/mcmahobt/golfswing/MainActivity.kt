package io.github.mcmahobt.golfswing

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.mcmahobt.golfswing.ui.AppTheme
import io.github.mcmahobt.golfswing.ui.CameraTestScreen
import io.github.mcmahobt.golfswing.ui.HandsFreeScreen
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
                when (screen) {
                    Screen.SPEED_TEST -> {
                        BackHandler { screen = Screen.HANDS_FREE }
                        CameraTestScreen(
                            onBack = { screen = Screen.HANDS_FREE },
                            onRecorded = { file ->
                                screen = Screen.MAIN
                                viewModel.open(Uri.fromFile(file))
                            },
                        )
                    }
                    Screen.HANDS_FREE -> {
                        BackHandler { screen = Screen.MAIN }
                        HandsFreeScreen(
                            onBack = { screen = Screen.MAIN },
                            onSpeedTest = { screen = Screen.SPEED_TEST },
                            onOpen = { file ->
                                screen = Screen.MAIN
                                viewModel.open(Uri.fromFile(file))
                            },
                        )
                    }
                    Screen.MAIN -> ScrubberScreen(viewModel, onCamera = { screen = Screen.HANDS_FREE })
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openFromIntent(intent)
    }

    private enum class Screen { MAIN, HANDS_FREE, SPEED_TEST }
    private var screen by mutableStateOf(Screen.MAIN)

    /** A video shared or opened from Gallery (or sent by adb while testing). */
    private fun openFromIntent(intent: Intent?) {
        // For testing from the PC: adb ... --ez camera_test true / --ez hands_free true
        if (intent?.getBooleanExtra("camera_test", false) == true) screen = Screen.SPEED_TEST
        if (intent?.getBooleanExtra("hands_free", false) == true) screen = Screen.HANDS_FREE
        // Debug builds: adb ... --ez pro_batch true runs files/probatch/jobs.json (see ProBatch).
        if (intent?.getBooleanExtra("pro_batch", false) == true &&
            applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0
        ) {
            val dir = java.io.File(getExternalFilesDir(null), "probatch")
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            lifecycleScope.launch {
                try { io.github.mcmahobt.golfswing.pose.ProBatch.run(this@MainActivity, dir) }
                finally { window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
            }
            return
        }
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
