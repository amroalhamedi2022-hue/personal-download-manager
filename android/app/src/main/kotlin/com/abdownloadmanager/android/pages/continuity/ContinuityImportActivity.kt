package com.abdownloadmanager.android.pages.continuity

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import com.abdownloadmanager.android.util.activity.ABDMActivity
import com.abdownloadmanager.shared.util.ui.myColors

/** Explicit share/open target for Continuity files. Does not accept URLs,
 * paths, text, multiple files or auto-import untrusted content. */
class ContinuityImportActivity : ABDMActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            }
            else -> null
        }
        if (uri == null || uri.scheme != "content") {
            Toast.makeText(this,"Choose a shared HyperGet continuity file",Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        setABDMContent {
            Box(Modifier.fillMaxSize().background(myColors.background)) {
                ContinuityPanel(existing = emptyList(), externalUri = uri,
                    onDismiss = { finish() })
            }
        }
    }
    companion object {
        const val PASSPORT_MIME = "application/vnd.hyperget.passport"
        const val PARTS_MIME = "application/vnd.hyperget.parts"
    }
}
