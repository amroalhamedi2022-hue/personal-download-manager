package com.abdownloadmanager.android.pages.add

import android.content.Intent
import android.os.Bundle
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.abdownloadmanager.android.R
import com.abdownloadmanager.android.ui.GlassSurface
import com.abdownloadmanager.android.ui.MainActivity
import com.abdownloadmanager.android.ui.hyperGetGlass
import com.abdownloadmanager.android.util.activity.ABDMActivity
import com.abdownloadmanager.shared.ui.widget.Text
import com.abdownloadmanager.shared.util.DownloadSystem
import com.abdownloadmanager.shared.util.ui.myColors
import com.abdownloadmanager.shared.util.ui.theme.myTextSizes
import ir.amirab.downloader.downloaditem.DownloadJobStatus
import ir.amirab.downloader.monitor.ProcessingDownloadItemState
import org.koin.core.component.inject

/** Only selects an existing inactive HTTP download; all edits remain in the existing guarded editor. */
class ExternalRefreshActivity : ABDMActivity() {
    private val system: DownloadSystem by inject()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val raw = intent.dataString.orEmpty()
        if (ExternalCaptureLinks.parseRefresh(raw) == null) {
            finish()
            return
        }
        setABDMContent {
            val downloads by system.downloadMonitor.downloadListFlow.collectAsState()
            val candidates = downloads.filterIsInstance<ProcessingDownloadItemState>()
                .filter {
                    it.status !is DownloadJobStatus.IsActive && !it.isWaiting &&
                        it.progress > 0 && (it.downloadLink.startsWith("https://", true) ||
                        it.downloadLink.startsWith("http://", true))
                }
            Column(Modifier.fillMaxSize().background(myColors.background)
                .systemBarsPadding().padding(16.dp)) {
                Text(getString(R.string.hyperget_refresh_title), fontSize = myTextSizes.x2l)
                Spacer(Modifier.height(8.dp))
                Text(getString(R.string.hyperget_refresh_explain))
                Spacer(Modifier.height(12.dp))
                if (candidates.isEmpty()) Text(getString(R.string.hyperget_refresh_empty))
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(candidates, key = { it.id }) { item ->
                        Column(Modifier.fillMaxWidth()
                            .hyperGetGlass(14.dp, surface = GlassSurface.Control)
                            .clickable {
                                startActivity(MainActivity.createExternalRefreshIntent(
                                    this@ExternalRefreshActivity, item.id, raw))
                                finish()
                            }.padding(14.dp)) {
                            Text(item.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(item.percent?.let { "$it%" } ?: "—", fontSize = myTextSizes.base)
                        }
                    }
                }
                Text(getString(R.string.hyperget_float_close),
                    modifier = Modifier.clickable { finish() }.padding(12.dp))
            }
        }
    }
}
