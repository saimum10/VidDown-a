package com.viddown.app.ui.screens

import com.viddown.core.ui.theme.vidDownButtonColors
import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.viddown.app.R
import com.viddown.app.presentation.AdvancedOptions
import com.viddown.app.presentation.DownloadTarget
import com.viddown.app.presentation.HomeUiState
import com.viddown.app.presentation.LinkState
import com.viddown.app.presentation.QualityState
import com.viddown.app.ui.UiTags
import com.viddown.core.model.SearchEngine
import com.viddown.core.model.SiteShortcuts
import com.viddown.core.ui.VidDownIcons
import com.viddown.core.ui.theme.spacing

@Composable
fun HomeScreen(
    state: HomeUiState?,
    link: LinkState,
    notificationsEnabled: Boolean,
    onOpenBrowser: (url: String?) -> Unit,
    onOpenDownloads: () -> Unit,
    onCheckLink: (String) -> Unit,
    onConfirmLink: () -> Unit,
    onDismissLink: () -> Unit,
    onOpenSettings: () -> Unit,
    onSelectLinkFormat: (String) -> Unit = {},
    onLinkAdvanced: (AdvancedOptions) -> Unit = {},
    onPrefetchClipboardLink: (String) -> Unit = {},
    onLinkTextChanged: (String) -> Unit = {},
    onTogglePlaylistEntry: (String) -> Unit = {},
    onTogglePlaylistAll: () -> Unit = {},
    onChoosePlaylistQuality: () -> Unit = {},
    onSelectPlaylistQuality: (String) -> Unit = {},
    onClosePlaylistQuality: () -> Unit = {},
    onConfirmPlaylist: () -> Unit = {},
    onAddShortcut: (title: String, url: String) -> Unit = { _, _ -> },
    onRemoveShortcut: (url: String) -> Unit = {},
) {
    val spacing = MaterialTheme.spacing
    val context = LocalContext.current
    var showLink by rememberSaveable { mutableStateOf(false) }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    // Right after the first download is queued is the natural moment to ask for notifications (Android 13+).
    LaunchedEffect(link) {
        if (link is LinkState.Queued && notificationsEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    var searching by rememberSaveable { mutableStateOf(false) }
    if (searching) {
        SearchOverlay(
            searchEngine = state?.searchEngine ?: SearchEngine.DUCKDUCKGO,
            onOpen = { url ->
                searching = false
                onOpenBrowser(url)
            },
            onDismiss = { searching = false },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(spacing.lg),
        verticalArrangement = Arrangement.spacedBy(spacing.lg),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Image(
                painter = painterResource(R.drawable.viddown_logo),
                contentDescription = null,
                modifier = Modifier.height(48.dp),
            )
            Spacer(Modifier.width(spacing.md))
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium)
        }

        Surface(
            onClick = { searching = true },
            shape = CircleShape,
            color = MaterialTheme.colorScheme.background,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier.fillMaxWidth().testTag(UiTags.HOME_URL_FIELD),
        ) {
            Row(Modifier.heightIn(min = 64.dp).padding(start = spacing.xl, end = spacing.sm), verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(VidDownIcons.ArrowToLine), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    stringResource(R.string.home_search_hint),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    modifier = Modifier.weight(1f).padding(start = spacing.lg),
                )
                val buttonColors = vidDownButtonColors()
                FilledIconButton(
                    onClick = { searching = true },
                    modifier = Modifier.size(48.dp).testTag(UiTags.HOME_GO),
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = buttonColors.containerColor,
                        contentColor = buttonColors.contentColor,
                    ),
                ) { Icon(painterResource(VidDownIcons.Search), contentDescription = stringResource(R.string.action_go)) }
            }
        }

        SiteShortcutsRow(
            shortcuts = state?.shortcuts ?: SiteShortcuts.defaults,
            searchEngine = state?.searchEngine ?: SearchEngine.DUCKDUCKGO,
            onOpen = { url -> onOpenBrowser(url) },
            onAdd = onAddShortcut,
            onRemove = onRemoveShortcut,
        )

        SectionHeader(stringResource(R.string.home_active_downloads))
        Card(modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenDownloads)) {
            Column(Modifier.padding(spacing.lg), verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
                val active = state?.active
                if (active != null && active.hasWork) {
                    Text("${active.active} downloading · ${active.queued} queued", style = MaterialTheme.typography.bodyLarge)
                    val progress = active.progress
                    if (progress != null) {
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                } else {
                    Text(
                        stringResource(R.string.home_no_active),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag(UiTags.HOME_ACTIVE_NONE),
                    )
                }
            }
        }

        SectionHeader(stringResource(R.string.home_recent_pages))
        val pages = state?.recentPages.orEmpty()
        if (pages.isEmpty()) {
            Text(
                stringResource(R.string.home_recent_pages_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag(UiTags.HOME_RECENT_PAGES_EMPTY),
            )
        } else {
            pages.forEach { page ->
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clickable { onOpenBrowser(page.url) }
                        .padding(vertical = spacing.sm),
                ) {
                    Text(page.title ?: page.url, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (page.title != null) {
                        Text(page.url, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }

        // One line: the paste icon ("Download from a link"), then Browser and Downloads.
        Row(horizontalArrangement = Arrangement.spacedBy(spacing.sm), verticalAlignment = Alignment.CenterVertically) {
            OutlinedIconButton(onClick = { showLink = true }, modifier = Modifier.testTag(UiTags.HOME_LINK_BUTTON)) {
                Icon(painterResource(VidDownIcons.Paste), contentDescription = stringResource(R.string.link_button))
            }
            OutlinedButton(onClick = { onOpenBrowser(null) }) { Text(stringResource(R.string.nav_browser)) }
            OutlinedButton(onClick = onOpenDownloads) { Text(stringResource(R.string.nav_downloads)) }
        }
    }

    if (showLink) {
        val close = {
            showLink = false
            onDismissLink()
        }
        when (link) {
            // Once the link has been read, the qualities are shown in the very same sheet as in the browser.
            is LinkState.Ready -> QualitySheet(
                state = link.quality,
                onSelect = onSelectLinkFormat,
                onConfirm = onConfirmLink,
                onDismiss = close,
                onOpenDownloads = {
                    close()
                    onOpenDownloads()
                },
                onOpenSettings = {
                    close()
                    onOpenSettings()
                },
                onAdvanced = onLinkAdvanced,
            )
            is LinkState.Queued -> QualitySheet(
                state = QualityState.Queued(DownloadTarget("", null, null, null), automatic = false),
                onSelect = {},
                onConfirm = {},
                onDismiss = close,
                onOpenDownloads = {
                    close()
                    onOpenDownloads()
                },
                onOpenSettings = {
                    close()
                    onOpenSettings()
                },
            )
            // A playlist link: its videos are listed with a tick box each, and "Select all" / "Unselect all" on top.
            is LinkState.Playlist, is LinkState.QueueingPlaylist, is LinkState.PlaylistQueued -> PlaylistSheet(
                link = link,
                onToggleEntry = onTogglePlaylistEntry,
                onToggleAll = onTogglePlaylistAll,
                onChooseQuality = onChoosePlaylistQuality,
                onSelectQuality = onSelectPlaylistQuality,
                onCloseQuality = onClosePlaylistQuality,
                onConfirm = onConfirmPlaylist,
                onDismiss = close,
                onOpenDownloads = {
                    close()
                    onOpenDownloads()
                },
            )
            else -> LinkDialog(
                link = link,
                onCheck = onCheckLink,
                onConfirm = onConfirmLink,
                onSelectFormat = onSelectLinkFormat,
                onPrefetchClipboard = onPrefetchClipboardLink,
                onTextChanged = onLinkTextChanged,
                onDismiss = close,
                onOpenDownloads = {
                    close()
                    onOpenDownloads()
                },
                onOpenSettings = {
                    close()
                    onOpenSettings()
                },
            )
        }
    }
}

@Composable
internal fun SectionHeader(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
}

/** The text of the last copied item, trimmed, or null when the clipboard is empty or cannot be read. */
internal fun readClipboardText(context: Context): String? = try {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    clipboard?.primaryClip
        ?.takeIf { it.itemCount > 0 }
        ?.getItemAt(0)
        ?.coerceToText(context)
        ?.toString()
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
} catch (e: SecurityException) {
    null
}
