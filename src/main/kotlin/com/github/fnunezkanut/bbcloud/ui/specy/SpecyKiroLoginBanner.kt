@file:Suppress("ktlint:standard:function-naming")

package com.github.fnunezkanut.bbcloud.ui.specy

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.github.fnunezkanut.bbcloud.DiffyBundle
import org.jetbrains.jewel.ui.component.InlineWarningBanner

/**
 * Tells the user that kiro-cli is not logged in to Kiro: copy the `kiro-cli login` command, open the login docs, or
 * check the login again after logging in from a terminal. Specy cannot send prompts until a login is detected.
 */
@Composable
internal fun SpecyKiroLoginBanner(onCopyCommand: () -> Unit, onOpenDocs: () -> Unit, onCheckAgain: () -> Unit, modifier: Modifier = Modifier) {
    InlineWarningBanner(
        text = DiffyBundle.message("specy.kiroLogin.text"),
        modifier = modifier,
        title = DiffyBundle.message("specy.kiroLogin.title"),
        linkActions = {
            action(text = DiffyBundle.message("specy.kiroLogin.copy"), onClick = onCopyCommand)
            action(text = DiffyBundle.message("specy.kiroLogin.docs"), onClick = onOpenDocs)
            action(text = DiffyBundle.message("specy.kiroLogin.checkAgain"), onClick = onCheckAgain)
        }
    )
}