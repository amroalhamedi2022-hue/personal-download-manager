package com.abdownloadmanager.android.pages.singledownload

import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Bundle
import android.util.Rational
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.abdownloadmanager.android.R
import com.abdownloadmanager.android.ui.GlassSurface
import com.abdownloadmanager.android.ui.downloadFraction
import com.abdownloadmanager.android.ui.hyperGetGlass
import com.abdownloadmanager.android.util.AndroidConstants
import com.abdownloadmanager.android.util.activity.ABDMActivity
import com.abdownloadmanager.shared.singledownloadpage.createStatusString
import com.abdownloadmanager.shared.ui.widget.Text
import com.abdownloadmanager.shared.util.DownloadSystem
import com.abdownloadmanager.shared.util.SizeAndSpeedUnitProvider
import com.abdownloadmanager.shared.util.TimeNames
import com.abdownloadmanager.shared.util.convertPositiveSpeedToHumanReadable
import com.abdownloadmanager.shared.util.convertTimeRemainingToHumanReadable
import com.abdownloadmanager.shared.util.ui.myColors
import com.abdownloadmanager.shared.util.ui.theme.myTextSizes
import ir.amirab.downloader.monitor.CompletedDownloadItemState
import ir.amirab.downloader.monitor.ProcessingDownloadItemState
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import org.koin.core.component.inject

/** User-initiated system PiP. It owns neither downloads nor a background service. */
class FloatingDownloadActivity : ABDMActivity() {
    private val system: DownloadSystem by inject()
    private val units: SizeAndSpeedUnitProvider by inject()
    private var downloadId by mutableStateOf(-1L)
    private var inPip by mutableStateOf(false)
    private var enterOnResume = false
    private var currentAction: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        downloadId = intent.getLongExtra(SingleDownloadPageActivity.DOWNLOAD_ID, -1)
        if (downloadId < 0 || !isSupported(this)) {
            finish()
            return
        }
        inPip = isInPictureInPictureMode
        enterOnResume = savedInstanceState == null
        setABDMContent {
            val id = downloadId
            val source = remember(id) {
                system.downloadMonitor.downloadListFlow.map { list -> list.firstOrNull { it.id == id } }.distinctUntilChanged()
            }
            val item by source.collectAsState(initial = system.downloadMonitor.downloadListFlow.value.firstOrNull { it.id == id })
            val processing = item as? ProcessingDownloadItemState
            val action = when {
                processing?.canBePaused() == true -> AndroidConstants.Intents.STOP_ACTION
                processing?.canBeResumed() == true -> AndroidConstants.Intents.RESUME_ACTION
                else -> null
            }
            LaunchedEffect(id, action, inPip) {
                currentAction = action
                if (inPip) runCatching { setPictureInPictureParams(params()) }
            }
            Column(
                Modifier.fillMaxSize().background(myColors.background)
                    .padding(if (inPip) 7.dp else 20.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Text(item?.name ?: getString(R.string.hyperget_float_waiting),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    fontSize = if (inPip) myTextSizes.base else myTextSizes.x2l)
                Spacer(Modifier.height(5.dp))
                val fraction = item?.downloadFraction()?.coerceIn(0f, 1f)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(fraction?.let { "${(it * 100).toInt()}%" } ?: "—",
                        fontSize = if (inPip) myTextSizes.lg else myTextSizes.x3l)
                    Spacer(Modifier.weight(1f))
                    val unit by units.speedUnit.collectAsState()
                    val speed = processing?.let { convertPositiveSpeedToHumanReadable(it.speed, unit) }
                    if (speed != null) Text(speed, maxLines = 1, fontSize = myTextSizes.base)
                }
                Spacer(Modifier.height(5.dp))
                Box(Modifier.fillMaxWidth().height(if (inPip) 7.dp else 12.dp)
                    .clip(CircleShape).background(myColors.onBackground.copy(alpha = .15f))
                    .semantics {
                        progressBarRangeInfo = fraction?.let { ProgressBarRangeInfo(it, 0f..1f) }
                            ?: ProgressBarRangeInfo.Indeterminate
                    }) {
                    if (fraction != null && fraction > 0f) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth(fraction)
                            .clip(CircleShape).background(if (item is CompletedDownloadItemState) myColors.success else myColors.primary))
                    }
                }
                Spacer(Modifier.height(5.dp))
                val stateText = item?.let { createStatusString(it).rememberString() }
                    ?: getString(R.string.hyperget_float_waiting)
                val eta = processing?.remainingTime?.let {
                    convertTimeRemainingToHumanReadable(it, TimeNames.ShortNames)
                }
                Text(listOfNotNull(stateText, eta).joinToString(" · "), maxLines = 1,
                    overflow = TextOverflow.Ellipsis, fontSize = myTextSizes.base)
                if (!inPip) {
                    Spacer(Modifier.height(16.dp))
                    Text(getString(R.string.hyperget_float_details),
                        modifier = Modifier.hyperGetGlass(13.dp, surface = GlassSurface.Control)
                            .clickable { openDetails() }.padding(12.dp))
                    Spacer(Modifier.height(8.dp))
                    if (item !is CompletedDownloadItemState) {
                        Text(getString(R.string.hyperget_float_enter),
                            modifier = Modifier.hyperGetGlass(13.dp, surface = GlassSurface.Control)
                                .clickable { enterFloating() }.padding(12.dp))
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(getString(R.string.hyperget_float_close),
                        modifier = Modifier.clickable { finish() }.padding(12.dp))
                }
            }
        }
    }

    override fun onPostResume() {
        super.onPostResume()
        if (enterOnResume) {
            enterOnResume = false
            window.decorView.post { if (!isFinishing && !isInPictureInPictureMode) enterFloating() }
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip = isInPictureInPictureMode
    }

    override fun onStop() {
        super.onStop()
        // PiP is visible/started. A dismissed or hidden window must not keep collecting state.
        if (!isChangingConfigurations) finish()
    }

    private fun enterFloating() {
        val entered = runCatching { enterPictureInPictureMode(params()) }.getOrDefault(false)
        if (!entered) Toast.makeText(this, R.string.hyperget_float_unavailable, Toast.LENGTH_SHORT).show()
    }

    private fun params(): PictureInPictureParams {
        val actions = currentAction?.let { action ->
            val pause = action == AndroidConstants.Intents.STOP_ACTION
            val title = getString(if (pause) R.string.hyperget_float_pause else R.string.hyperget_float_resume)
            val control = Intent(action).setPackage(packageName).apply {
                data = Uri.parse("hyperget-internal://download/$downloadId")
                putExtra(AndroidConstants.Intents.TOGGLE_DOWNLOAD_ACTION_DOWNLOAD_ID, downloadId)
            }
            listOf(RemoteAction(
                Icon.createWithResource(this, if (pause) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play),
                title, title,
                PendingIntent.getBroadcast(this, 0, control, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
            ))
        }.orEmpty()
        return PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).setActions(actions).build()
    }

    private fun openDetails() {
        startActivity(SingleDownloadPageActivity.createIntent(this, downloadId, true, externalCapture = true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    companion object {
        fun isSupported(context: Context) =
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

        fun createIntent(context: Context, id: Long) =
            Intent(context, FloatingDownloadActivity::class.java)
                .putExtra(SingleDownloadPageActivity.DOWNLOAD_ID, id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
