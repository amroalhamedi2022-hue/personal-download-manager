package com.abdownloadmanager.android.pages.add

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.abdownloadmanager.android.ui.SheetHeader
import com.abdownloadmanager.android.ui.SheetTitle
import com.abdownloadmanager.android.ui.SheetUI
import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.ui.widget.ActionButton
import com.abdownloadmanager.shared.ui.widget.MyTextField
import com.abdownloadmanager.shared.ui.widget.Text
import com.abdownloadmanager.shared.util.ClipboardUtil
import com.abdownloadmanager.shared.util.ResponsiveDialog
import com.abdownloadmanager.shared.util.rememberResponsiveDialogState
import ir.amirab.util.compose.resources.myStringResource

@Composable
internal fun BulkLinksDialog(onDismiss: () -> Unit, onReview: (List<String>) -> Unit) {
    var text by remember { mutableStateOf("") }
    var inputTooLarge by remember { mutableStateOf(false) }
    val links = remember(text) { collectBulkLinks(text) }
    val showSizeError = inputTooLarge || links.size > MAX_BULK_LINKS
    val updateText: (String) -> Unit = { value ->
        inputTooLarge = value.length > MAX_BULK_TEXT_LENGTH
        if (!inputTooLarge) text = value
    }

    ResponsiveDialog(rememberResponsiveDialogState(true), onDismiss) {
        SheetUI(
            header = {
                SheetHeader(headerTitle = { SheetTitle(myStringResource(Res.string.hyperget_bulk_links)) })
            },
            glass = true,
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(myStringResource(Res.string.hyperget_bulk_links_help))
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    MyTextField(
                        text = text,
                        onTextChange = updateText,
                        placeholder = "https://example.com/archive.part01.rar",
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = false,
                        minLines = 4,
                        maxLines = 7,
                    )
                }
                Text(
                    if (showSizeError) myStringResource(Res.string.hyperget_bulk_links_limit)
                    else "${myStringResource(Res.string.hyperget_links_found)} ${links.size}"
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ActionButton(
                        myStringResource(Res.string.paste),
                        onClick = { ClipboardUtil.read()?.let(updateText) },
                        modifier = Modifier.weight(1f),
                    )
                    ActionButton(
                        myStringResource(Res.string.hyperget_review_links),
                        enabled = links.isNotEmpty() && !showSizeError,
                        onClick = { onReview(links) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}
