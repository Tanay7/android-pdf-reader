package io.github.tanay7.photostudio

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.content.IntentCompat
import io.github.tanay7.photostudio.ui.Nav
import io.github.tanay7.photostudio.ui.PhotoStudioApp
import io.github.tanay7.photostudio.ui.Screen
import io.github.tanay7.photostudio.ui.ViewerSource

/**
 * The one activity. Opened from the launcher it shows the gallery; opened with a picture (View, Edit with, Share to)
 * it shows the viewer or goes straight to the editor, and an Edit from another app gets the saved picture back.
 * Configuration changes (rotation, folding, resizing a window) are handled by Compose without restarting.
 */
class MainActivity : ComponentActivity() {
    private val nav = Nav()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        route(intent)
        setContent {
            PhotoStudioApp(nav, finish = { finish() }, returnResult = { uri ->
                setResult(RESULT_OK, Intent().setData(uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                finish()
            })
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        route(intent)
    }

    private fun route(intent: Intent?) {
        val uri: Uri? = when (intent?.action) {
            Intent.ACTION_VIEW, Intent.ACTION_EDIT -> intent.data
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            else -> null
        }
        if (uri == null) return
        when (intent?.action) {
            Intent.ACTION_VIEW -> nav.replaceAll(Screen.Viewer(ViewerSource.Single(uri), 0))
            Intent.ACTION_EDIT -> nav.replaceAll(Screen.Editor(uri, forResult = callingActivity != null, mime = intent.type))
            else -> nav.replaceAll(Screen.Editor(uri, mime = intent?.type))
        }
    }
}
