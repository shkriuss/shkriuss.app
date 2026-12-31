package app.shkriuss.core.design

import androidx.activity.compose.BackHandler
import androidx.annotation.RawRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource

/**
 * One third-party part that ships in an app, for [ShkLicencesScreen]
 * (docs/apps/water/spec.md, "Licences"). [name] is its name in the list.
 * [licence] is the name of its licence. [notice] is a raw resource with
 * its notice: whose it is and where it comes from, as read at its source.
 * [text] is a raw resource with the full text of its licence, byte for
 * byte as the source has it. [id] names it in saved state.
 *
 * The app holds its list and all of these texts, because what ships
 * differs between apps (docs/development/third-party.md).
 */
class ShkLicensedPart(
    val id: String,
    @param:StringRes val name: Int,
    @param:StringRes val licence: Int,
    @param:RawRes val notice: Int,
    @param:RawRes val text: Int,
)

/**
 * Licences (docs/apps/water/spec.md, "Licences"): a list of every
 * third-party part that ships in the app [appName], in the order of
 * [parts]. A tap shows that part's notice and the full text of its
 * licence. Below 840dp the notice opens in place of the list, with Back;
 * from 840dp it opens beside the list.
 *
 * Settings opens it in its own place. [onBack] goes back to Settings. Back
 * closes an open notice first, below 840dp. [windowWidth] is the window's
 * class; leave it out.
 */
@Composable
fun ShkLicencesScreen(
    appName: String,
    parts: List<ShkLicensedPart>,
    onBack: () -> Unit,
    windowWidth: ShkWindowWidth = ShkWindowWidth.current,
) {
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    val open = parts.firstOrNull { it.id == openId }
    // Before the scaffold, so that its own Back, which closes an open notice, comes first.
    BackHandler(onBack = onBack)
    ShkListDetailScaffold(
        detailOpen = open != null,
        onCloseDetail = { openId = null },
        list = { PartList(appName, parts, openId, onOpen = { openId = it.id }, onBack = onBack) },
        detail = { onCloseNotice ->
            if (open == null) {
                ShkScreen { ShkEmptyState(title = stringResource(R.string.shk_choose_a_part), modifier = Modifier.weight(1f)) }
            } else {
                // Each part opens at its top, also beside the list, where the pane stays while another part opens.
                key(open.id) { PartNotice(open, onCloseNotice) }
            }
        },
        windowWidth = windowWidth,
    )
}

/** The list of parts: each with its name, and the name of its licence under it. */
@Composable
private fun PartList(appName: String, parts: List<ShkLicensedPart>, openId: String?, onOpen: (ShkLicensedPart) -> Unit, onBack: () -> Unit) {
    ShkScreen(topBar = { ShkTopBar(title = stringResource(R.string.shk_licences), onBack = onBack) }) {
        ShkText(
            text = stringResource(R.string.shk_licences_intro, appName),
            color = ShkTheme.colors.textSecondary,
            modifier = Modifier.padding(bottom = ShkSpacing.Small),
        )
        LazyColumn(Modifier.fillMaxSize()) {
            items(parts, key = { it.id }) { part ->
                ShkListItem(
                    headline = stringResource(part.name),
                    supportingText = stringResource(part.licence),
                    onClick = { onOpen(part) },
                    selected = part.id == openId,
                )
            }
        }
    }
}

/** One part: its notice, then the full text of its licence. The whole of it scrolls. */
@Composable
private fun PartNotice(part: ShkLicensedPart, onBack: (() -> Unit)?) {
    ShkScreen(topBar = { ShkTopBar(title = stringResource(part.name), onBack = onBack) }, scrollable = true) {
        ShkSectionHeader(stringResource(R.string.shk_licence_notice))
        ShkText(text = rawText(part.notice))
        ShkSectionHeader(stringResource(part.licence))
        ShkText(text = rawText(part.text))
    }
}

/** The text of the raw resource [id], as it is in the app: a notice or a licence, never translated. */
@Composable
private fun rawText(@RawRes id: Int): String {
    val resources = LocalResources.current
    return remember(id, resources) { resources.openRawResource(id).bufferedReader().use { it.readText() }.trimEnd() }
}
