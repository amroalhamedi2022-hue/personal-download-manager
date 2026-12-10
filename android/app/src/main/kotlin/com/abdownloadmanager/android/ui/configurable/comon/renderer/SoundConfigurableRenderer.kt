package com.abdownloadmanager.android.ui.configurable.comon.renderer

import android.content.Context
import android.media.RingtoneManager
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.abdownloadmanager.android.ui.configurable.ConfigTemplate
import com.abdownloadmanager.android.ui.configurable.SheetInput
import com.abdownloadmanager.android.ui.configurable.TitleAndDescription
import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.ui.configurable.ConfigurableRenderer
import com.abdownloadmanager.shared.ui.configurable.ConfigurableUiProps
import com.abdownloadmanager.shared.ui.configurable.item.SoundConfigurable
import com.abdownloadmanager.shared.ui.widget.IconActionButton
import com.abdownloadmanager.shared.ui.widget.Text
import com.abdownloadmanager.shared.util.div
import com.abdownloadmanager.shared.util.notification.INotificationSound
import com.abdownloadmanager.shared.util.notification.platformNotificationSound
import com.abdownloadmanager.shared.util.ui.WithContentAlpha
import com.abdownloadmanager.shared.util.ui.icon.MyIcons
import com.abdownloadmanager.shared.util.ui.myColors
import com.abdownloadmanager.shared.util.ui.theme.mySpacings
import com.abdownloadmanager.shared.util.ui.widget.MyIcon
import ir.amirab.util.compose.asStringSource
import ir.amirab.util.ifThen
import kotlinx.coroutines.launch

object SoundConfigurableRenderer : ConfigurableRenderer<SoundConfigurable> {
    @Composable
    override fun RenderConfigurable(configurable: SoundConfigurable, configurableUiProps: ConfigurableUiProps) {
        RenderStringConfig(configurable, configurableUiProps)
    }

    @Composable
    fun RenderStringConfig(cfg: SoundConfigurable, configurableUiProps: ConfigurableUiProps) {
        val value by cfg.stateFlow.collectAsState()
        val setValue = cfg::set
        var isOpened by remember { mutableStateOf(false) }
        val onDismiss = {
            isOpened = false
        }
        ConfigTemplate(
            modifier = configurableUiProps.modifier
                .clickable { isOpened = true }
                .padding(configurableUiProps.itemPaddingValues),
            title = {
                TitleAndDescription(cfg)
            },
            value = {
                Row(
                    Modifier,
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.End,
                ) {
                    if (value != INotificationSound.DEFAULT_VALUE) {
                        IconActionButton(
                            MyIcons.undo,
                            Res.string.reset.asStringSource(),
                            onClick = {
                                setValue(INotificationSound.DEFAULT_VALUE)
                            }
                        )
                        Spacer(Modifier.width(mySpacings.smallSpace))
                    }
                    IconActionButton(
                        MyIcons.resume,
                        "".asStringSource(),
                        onClick = {
                            platformNotificationSound().actualPlay(value)
                        }
                    )
                }
            },
            nestedContent = {
            }
        )
        SheetInput(
            configurable = cfg,
            isOpened = isOpened,
            onDismiss = onDismiss,
            inputContent = { params ->
                val context = LocalContext.current
                val scope = rememberCoroutineScope()
                var fileNotice by remember { mutableStateOf("") }
                var customSound by remember { mutableStateOf<Uri?>(null) }
                val picker = androidx.activity.compose.rememberLauncherForActivityResult(
                    androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
                ) { uri ->
                    if (uri != null) scope.launch {
                        val valid = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            runCatching {
                                require(uri.scheme == "content")
                                val metadata = android.media.MediaMetadataRetriever()
                                try {
                                    metadata.setDataSource(context,uri)
                                    val ms = metadata.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)
                                        ?.toLongOrNull() ?: error("Unknown audio duration")
                                    require(ms in 100L..10000L)
                                    require(metadata.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes")
                                } finally { metadata.release() }
                                context.contentResolver.takePersistableUriPermission(uri,android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }.isSuccess
                        }
                        if (valid) {
                            customSound=uri
                            params.setEditingValue(uri.toString())
                            platformNotificationSound().actualPlay(uri.toString())
                            fileNotice = "Custom audio selected. Confirm to save."
                        } else fileNotice = "Choose a readable audio file between 0.1 and 10 seconds."
                    }
                }
                val notifications = remember {
                    buildList {
                        add("System default".asStringSource() to null)
                        addAll(com.abdownloadmanager.shared.util.notification.HyperGetSoundPack.choices.map {
                            ("HyperGet · " + it.key).asStringSource() to Uri.parse(it.value)
                        })
                        addAll(
                            loadNotificationSounds(context).map {
                                it.first.asStringSource() to it.second
                            }
                        )
                    }
                }
                LazyColumn(
                    modifier = params.modifier,
                ) {
                    item {
                        Column(Modifier.fillMaxWidth().clickable { picker.launch(arrayOf("audio/*")) }
                            .padding(vertical = mySpacings.mediumSpace)) {
                            Text("Choose a custom audio file")
                            Text("0.1–10 seconds · saved permission",color=myColors.onSurface.copy(alpha=.65f))
                            if (fileNotice.isNotEmpty()) Text(fileNotice)
                        }
                    }
                    items(
                        notifications + listOfNotNull(customSound?.let { "Custom audio".asStringSource() to it })
                    ) { (name, uri) ->
                        val isSelected = params.editingValue == uri?.toString().orEmpty()
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = mySpacings.thumbSize)
                                .ifThen(isSelected) {
                                    background(myColors.onBackground / 0.05f)
                                }
                                .clickable {
                                    val audioSource = uri?.toString().orEmpty()
                                    params.setEditingValue(audioSource)
                                    platformNotificationSound().actualPlay(audioSource)
                                },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            WithContentAlpha(
                                if (isSelected) 1f else 0.75f
                            ) {
                                Text(
                                    name.rememberString(),
                                    modifier = Modifier.weight(1f)
                                )
                                if (isSelected) {
                                    MyIcon(
                                        MyIcons.check,
                                        contentDescription = null,
                                        modifier = Modifier.size(mySpacings.iconSize)
                                    )
                                }
                            }
                        }
                    }
                }
            },
            onConfirm = {
                cfg.set(it)
                onDismiss()
            },
        )
    }
}

private fun loadNotificationSounds(context: Context): List<Pair<String, Uri>> {
    val manager = RingtoneManager(context).apply {
        setType(RingtoneManager.TYPE_NOTIFICATION)
    }

    val cursor = manager.cursor
    val list = mutableListOf<Pair<String, Uri>>()

    while (cursor.moveToNext()) {
        val title = cursor.getString(RingtoneManager.TITLE_COLUMN_INDEX)
        val uri = manager.getRingtoneUri(cursor.position)
        list.add(title to uri)
    }

    cursor.close()
    return list
}
