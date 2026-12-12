package com.nedrichards.brooklet

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.nedrichards.brooklet.designsystem.BrookletTheme

class MainActivity : ComponentActivity() {
    private var sharedUrl by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState?.getBoolean(SHARE_HANDLED) != true) sharedUrl = intent.subscriptionUrl()
        enableEdgeToEdge()
        setContent {
            BrookletTheme {
                BrookletApp(sharedUrl, onSharedUrlHandled = {
                    sharedUrl = null
                    setIntent(Intent(this, MainActivity::class.java))
                })
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        sharedUrl = intent.subscriptionUrl()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(SHARE_HANDLED, sharedUrl == null)
        super.onSaveInstanceState(outState)
    }

    private fun Intent.subscriptionUrl(): String? {
        if (action != Intent.ACTION_SEND || type != "text/plain") return null
        return try {
            sharedHttpUrl(action, type, getCharSequenceExtra(Intent.EXTRA_TEXT))
        } catch (_: android.os.BadParcelableException) {
            null
        }
    }

    private companion object {
        const val SHARE_HANDLED = "share_handled"
    }
}
