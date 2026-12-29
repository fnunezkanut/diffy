@file:Suppress("ktlint:standard:function-naming")
@file:OptIn(ExperimentalLayoutApi::class)

package com.github.fnunezkanut.bbcloud.ui.setup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.kiro.KIRO_LOGIN_DOCS_URL
import com.github.fnunezkanut.bbcloud.kiro.KiroCliLoginStatus
import com.github.fnunezkanut.bbcloud.kiro.KiroCliMinimumVersion
import com.github.fnunezkanut.bbcloud.kiro.KiroCliStatus
import com.github.fnunezkanut.bbcloud.ui.components.rememberColoredLinkStyle
import com.intellij.ide.BrowserUtil
import com.intellij.openapi.diagnostic.Logger
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import org.jetbrains.jewel.foundation.theme.JewelTheme
import org.jetbrains.jewel.ui.component.GroupHeader
import org.jetbrains.jewel.ui.component.Icon
import org.jetbrains.jewel.ui.component.Link
import org.jetbrains.jewel.ui.component.OutlinedButton
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.component.TextField
import org.jetbrains.jewel.ui.icons.AllIconsKeys

private const val PATH_EDIT_DEBOUNCE_MS = 500L
private const val KIRO_CLI_URL = "https://kiro.dev/cli/"

private val LOG = Logger.getInstance("com.github.fnunezkanut.bbcloud.ui.setup.KiroCliSection")

/**
 * The "Specy + Kiro cli" section of Settings: the `kiro-cli` path field, Browse..., Detect, the result of the last
 * check, for a supported kiro-cli whether it is logged in to Kiro, and the Edit plan instructions / Edit implement
 * instructions links that open the Specy instructions editor. The links are shown whatever the kiro-cli status, and a
 * customized template is marked "(customized)".
 *
 * A typed path is passed to [onPathEdited] 500 ms after the last keystroke. A path set by the view model (autodetect,
 * Browse, Detect, Reset) replaces the field text, except when it is the echo of the user's own edit, so typing is never
 * overwritten by an older value.
 */
@Composable
internal fun KiroCliSection(
    path: String,
    status: KiroCliStatus,
    login: KiroCliLoginStatus,
    onPathEdited: (String) -> Unit,
    onBrowse: () -> Unit,
    onDetect: () -> Unit,
    onCheckLoginAgain: () -> Unit,
    planInstructionsCustomized: Boolean,
    implementInstructionsCustomized: Boolean,
    onEditPlanInstructions: () -> Unit,
    onEditImplementInstructions: () -> Unit
) {
    val fieldState = remember { TextFieldState(initialText = path) }
    var lastSubmitted by remember { mutableStateOf<String?>(null) }
    val latestPath by rememberUpdatedState(path)
    val latestOnPathEdited by rememberUpdatedState(onPathEdited)

    LaunchedEffect(path) {
        val fieldText = fieldState.text.toString()
        if (fieldText.trim() != path && lastSubmitted?.trim() != path) {
            fieldState.setTextAndPlaceCursorAtEnd(path)
        }
    }
    LaunchedEffect(fieldState) {
        snapshotFlow { fieldState.text.toString() }
            .drop(1)
            .collectLatest { text ->
                delay(PATH_EDIT_DEBOUNCE_MS)
                if (text.trim() != latestPath) {
                    lastSubmitted = text
                    latestOnPathEdited(text)
                }
            }
    }

    GroupHeader(text = DiffyBundle.message("setup.section.kiroCli.title"))
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        TextField(
            state = fieldState,
            modifier = Modifier.weight(1f),
            placeholder = { Text(text = DiffyBundle.message("setup.kiroCli.path.placeholder")) }
        )
        OutlinedButton(onClick = onBrowse, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) {
            ButtonContent(
                icon = AllIconsKeys.Nodes.Folder,
                iconDescription = "Browse for kiro-cli",
                text = DiffyBundle.message("setup.kiroCli.browse.button")
            )
        }
        OutlinedButton(onClick = onDetect, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) {
            ButtonContent(
                icon = AllIconsKeys.Actions.Search,
                iconDescription = "Detect kiro-cli",
                text = DiffyBundle.message("setup.kiroCli.detect.button")
            )
        }
    }
    KiroCliStatusLine(status = status)
    if (KiroCliMinimumVersion.isSupported(status = status)) {
        KiroCliLoginLine(login = login, onCheckAgain = onCheckLoginAgain)
    }
    Text(
        text = DiffyBundle.message("setup.kiroCli.comment"),
        color = JewelTheme.globalColors.text.info
    )
    SpecyInstructionsLinks(
        planCustomized = planInstructionsCustomized,
        implementCustomized = implementInstructionsCustomized,
        onEditPlan = onEditPlanInstructions,
        onEditImplement = onEditImplementInstructions
    )
}

/** Links to edit the Specy Plan and Implement instructions, each marked "(customized)" when the user replaced it. */
@Composable
private fun SpecyInstructionsLinks(planCustomized: Boolean, implementCustomized: Boolean, onEditPlan: () -> Unit, onEditImplement: () -> Unit) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically
    ) {
        SpecyInstructionsLink(
            text = DiffyBundle.message("setup.specy.instructions.editPlan"),
            customized = planCustomized,
            onClick = onEditPlan
        )
        SpecyInstructionsLink(
            text = DiffyBundle.message("setup.specy.instructions.editImplement"),
            customized = implementCustomized,
            onClick = onEditImplement
        )
    }
}

@Composable
private fun SpecyInstructionsLink(text: String, customized: Boolean, onClick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Link(text = text, onClick = onClick, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand))
        if (customized) {
            Text(
                text = DiffyBundle.message("setup.specy.instructions.customized"),
                color = JewelTheme.globalColors.text.info
            )
        }
    }
}

@Composable
private fun KiroCliStatusLine(status: KiroCliStatus) {
    when (status) {
        is KiroCliStatus.Found -> {
            if (KiroCliMinimumVersion.isOlder(version = status.version)) {
                KiroCliTooOldLine(version = status.version)
                return
            }
            StatusContent(
                icon = AllIconsKeys.General.InspectionsOK,
                iconDescription = "kiro-cli found",
                text = DiffyBundle.message("setup.kiroCli.status.found", status.version),
                color = SUCCESS_COLOR
            )
        }
        KiroCliStatus.Checking -> {
            Text(
                text = DiffyBundle.message("setup.kiroCli.status.checking"),
                color = JewelTheme.globalColors.text.info
            )
        }
        KiroCliStatus.NotSet -> {
            StatusContent(
                icon = AllIconsKeys.General.Warning,
                iconDescription = "kiro-cli not found",
                text = DiffyBundle.message("setup.kiroCli.status.notSet"),
                color = JewelTheme.globalColors.text.warning
            )
        }
        is KiroCliStatus.NotExecutable -> {
            StatusContent(
                icon = AllIconsKeys.General.Warning,
                iconDescription = "kiro-cli not executable",
                text = DiffyBundle.message("setup.kiroCli.status.notExecutable", status.path),
                color = JewelTheme.globalColors.text.warning
            )
        }
        is KiroCliStatus.Failed -> {
            StatusContent(
                icon = AllIconsKeys.General.Warning,
                iconDescription = "kiro-cli check failed",
                text = DiffyBundle.message("setup.kiroCli.status.failed", status.path),
                color = JewelTheme.globalColors.text.warning
            )
        }
    }
}

@Composable
private fun KiroCliLoginLine(login: KiroCliLoginStatus, onCheckAgain: () -> Unit) {
    when (login) {
        is KiroCliLoginStatus.LoggedIn -> {
            val label = kiroAccountTypeLabel(accountType = login.accountType)
            val text = if (label == null) {
                DiffyBundle.message("setup.kiroCli.login.loggedInPlain")
            } else {
                DiffyBundle.message("setup.kiroCli.login.loggedIn", label)
            }
            StatusContent(icon = AllIconsKeys.General.InspectionsOK, iconDescription = "Logged in to Kiro", text = text, color = SUCCESS_COLOR)
        }
        KiroCliLoginStatus.NotLoggedIn -> {
            KiroCliNotLoggedInLine(onCheckAgain = onCheckAgain)
        }
        KiroCliLoginStatus.Checking -> {
            Text(text = DiffyBundle.message("setup.kiroCli.login.checking"), color = JewelTheme.globalColors.text.info)
        }
        KiroCliLoginStatus.Unknown, KiroCliLoginStatus.CheckFailed -> {}
    }
}

/** kiro-cli is not logged in to Kiro: red, with links to the login docs and to check again. */
@Composable
private fun KiroCliNotLoggedInLine(onCheckAgain: () -> Unit) {
    val color = JewelTheme.globalColors.text.error
    val linkStyle = rememberColoredLinkStyle(color = color)
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically
    ) {
        Icon(key = AllIconsKeys.General.Error, contentDescription = "Not logged in to Kiro", tint = color)
        Text(text = DiffyBundle.message("setup.kiroCli.login.notLoggedIn"), color = color)
        Link(
            text = DiffyBundle.message("setup.kiroCli.login.docs"),
            onClick = {
                LOG.info("User opened the Kiro login docs from Settings")
                BrowserUtil.browse(KIRO_LOGIN_DOCS_URL)
            },
            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
            style = linkStyle
        )
        Link(
            text = DiffyBundle.message("setup.kiroCli.login.checkAgain"),
            onClick = onCheckAgain,
            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
            style = linkStyle
        )
    }
}

/** A readable name for kiro-cli's `accountType`; the raw value when it is not known, null when there is none. */
internal fun kiroAccountTypeLabel(accountType: String?): String? {
    val trimmed = accountType?.trim()
    if (trimmed.isNullOrEmpty()) {
        return null
    }
    return when (trimmed) {
        "IamIdentityCenter" -> "IAM Identity Center"
        "ApiKey" -> "API key"
        "BuilderId" -> "Builder ID"
        else -> trimmed
    }
}

/** A kiro-cli older than [KiroCliMinimumVersion.VERSION]: red, with a link to the kiro-cli download page. */
@Composable
private fun KiroCliTooOldLine(version: String) {
    val color = JewelTheme.globalColors.text.error
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically
    ) {
        Icon(key = AllIconsKeys.General.Error, contentDescription = "kiro-cli too old", tint = color)
        Text(text = DiffyBundle.message("setup.kiroCli.status.tooOld", version), color = color)
        Link(
            text = DiffyBundle.message("setup.kiroCli.status.tooOld.link", KiroCliMinimumVersion.VERSION),
            onClick = {
                LOG.info("User opened the kiro-cli download page from Settings (found kiro-cli $version)")
                BrowserUtil.browse(KIRO_CLI_URL)
            },
            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
            style = rememberColoredLinkStyle(color = color)
        )
    }
}