package com.abdownloadmanager.android.ui.configurable

import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import com.abdownloadmanager.android.ui.GlassSurface
import com.abdownloadmanager.android.ui.hyperGetGlass
import com.abdownloadmanager.shared.util.ui.icon.MyIcons
import com.abdownloadmanager.shared.util.ui.widget.MyIcon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.abdownloadmanager.android.ui.SheetHeader
import com.abdownloadmanager.android.ui.SheetTitle
import com.abdownloadmanager.android.ui.SheetTitleWithDescription
import com.abdownloadmanager.android.ui.SheetUI
import com.abdownloadmanager.shared.ui.widget.Text
import com.abdownloadmanager.shared.util.OnFullyDismissed
import com.abdownloadmanager.shared.util.ResponsiveDialog
import com.abdownloadmanager.shared.util.rememberResponsiveDialogState
import ir.amirab.util.compose.StringSource

@Composable
fun ConfigurableSheet(
    title: StringSource,
    isOpened: Boolean,
    onDismiss: () -> Unit,
    headerActions: @Composable RowScope.() -> Unit = {},
    glass: Boolean = false,
    description: StringSource? = null,
    content: @Composable () -> Unit,
) {
    val dialogState = rememberResponsiveDialogState(isOpened)
    LaunchedEffect(isOpened) {
        when (isOpened) {
            true -> dialogState.show()
            false -> dialogState.hide()
        }
    }
    dialogState.OnFullyDismissed {
        onDismiss()
    }
    ResponsiveDialog(
        state = dialogState,
        onDismiss = dialogState::hide,
    ) {
        SheetUI(
            glass = glass,
            floatingOffset = if (glass && LocalConfiguration.current.screenHeightDp >= 800) (-46).dp else 0.dp,
            header = {
                SheetHeader(
                    headerTitle = {
                        if (description == null) SheetTitle(title.rememberString())
                        else if (glass) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                MyIcon(MyIcons.appearance, null, Modifier.size(48.dp)
                                    .hyperGetGlass(15.dp, surface = GlassSurface.Control).padding(11.dp))
                                Spacer(Modifier.width(12.dp))
                                SheetTitleWithDescription(title.rememberString(), description.rememberString())
                            }
                        } else {
                            SheetTitleWithDescription(title.rememberString(), description.rememberString())
                        }
                    },
                    headerActions = headerActions,
                )
            }
        ) {
            content()
        }
    }
}
