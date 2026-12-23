package com.oflinetok.app

import android.os.Bundle
import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.oflinetok.app.data.ExternalVideoRequest
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.oflinetok.app.ui.OflineTokRoot
import com.oflinetok.app.ui.OflineTokTheme

class MainActivity : ComponentActivity() {
    private var externalRequest by mutableStateOf<ExternalVideoRequest?>(null)
    private var requestSequence = 0L
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.BLACK),
        )
        super.onCreate(savedInstanceState)
        receiveVideo(intent)
        setContent {
            OflineTokTheme {
                OflineTokRoot(externalRequest = externalRequest, onCloseExternal = { finish() })
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        receiveVideo(intent)
    }

    private fun receiveVideo(intent: Intent?) {
        if (intent?.action != Intent.ACTION_VIEW) return
        val uri = intent.data ?: return
        if (uri.scheme != "content" && uri.scheme != "file") return
        externalRequest = ExternalVideoRequest(uri, intent.type, ++requestSequence)
    }
}
