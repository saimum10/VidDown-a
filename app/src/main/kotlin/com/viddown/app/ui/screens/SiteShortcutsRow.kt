package com.viddown.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.viddown.app.R
import com.viddown.core.model.SearchEngine
import com.viddown.core.model.SiteShortcut
import com.viddown.core.model.SiteShortcuts
import com.viddown.core.model.UrlInput
import com.viddown.core.model.UrlInputResult
import com.viddown.core.ui.VidDownIcons
import com.viddown.core.ui.theme.spacing

private val IconSize = 56.dp
private val ItemWidth = 72.dp

/**
 * The site icons under the address field: tap opens the site in the browser, long press offers "Remove",
 * and the last "+" icon asks for a name and an address to keep another site here.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SiteShortcutsRow(
    shortcuts: List<SiteShortcut>,
    searchEngine: SearchEngine,
    onOpen: (String) -> Unit,
    onAdd: (title: String, url: String) -> Unit,
    onRemove: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = MaterialTheme.spacing
    var adding by rememberSaveable { mutableStateOf(false) }
    Row(
        modifier = modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        verticalAlignment = Alignment.Top,
    ) {
        shortcuts.forEach { shortcut ->
            var menuOpen by remember { mutableStateOf(false) }
            Box {
                Column(
                    modifier = Modifier
                        .width(ItemWidth)
                        .clip(MaterialTheme.shapes.medium)
                        .combinedClickable(onClick = { onOpen(shortcut.url) }, onLongClick = { menuOpen = true })
                        .padding(vertical = spacing.xs)
                        .testTag("home_shortcut_${shortcut.url}"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(spacing.xs),
                ) {
                    ShortcutIcon(shortcut)
                    Text(
                        shortcut.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = spacing.xxs),
                    )
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.shortcut_remove)) },
                        onClick = {
                            menuOpen = false
                            onRemove(shortcut.url)
                        },
                    )
                }
            }
        }
        if (shortcuts.size < SiteShortcuts.MAX) {
            Column(
                modifier = Modifier
                    .width(ItemWidth)
                    .clip(MaterialTheme.shapes.medium)
                    .combinedClickable(onClick = { adding = true })
                    .padding(vertical = spacing.xs)
                    .testTag("home_shortcut_add"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(spacing.xs),
            ) {
                Surface(
                    shape = CircleShape,
                    color = Color.Transparent,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.size(IconSize),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            painterResource(VidDownIcons.Add),
                            contentDescription = stringResource(R.string.shortcut_add),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                // Same height as the names of the other icons, so the row stays level.
                Text(" ", style = MaterialTheme.typography.labelMedium, maxLines = 1)
            }
        }
    }

    if (adding) {
        AddShortcutDialog(
            searchEngine = searchEngine,
            onAdd = { title, url ->
                adding = false
                onAdd(title, url)
            },
            onDismiss = { adding = false },
        )
    }
}

@Composable
private fun AddShortcutDialog(
    searchEngine: SearchEngine,
    onAdd: (title: String, url: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    var address by rememberSaveable { mutableStateOf("") }
    var invalid by rememberSaveable { mutableStateOf(false) }

    fun submit() {
        // Only a real web address is kept: a search phrase or another kind of link is refused.
        val result = UrlInput.parse(address, searchEngine)
        if (result is UrlInputResult.Url) onAdd(name.trim(), result.url) else invalid = true
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.shortcut_add)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.sm)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.shortcut_name)) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth().testTag("shortcut_name"),
                )
                OutlinedTextField(
                    value = address,
                    onValueChange = {
                        address = it
                        invalid = false
                    },
                    singleLine = true,
                    isError = invalid,
                    label = { Text(stringResource(R.string.shortcut_address)) },
                    supportingText = if (invalid) ({ Text(stringResource(R.string.shortcut_invalid)) }) else null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                    modifier = Modifier.fillMaxWidth().testTag("shortcut_address"),
                )
            }
        },
        confirmButton = { TextButton(onClick = ::submit) { Text(stringResource(R.string.action_add)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** YouTube and Google get their own round icon; every other site gets its first letter on a colour taken from its name. */
@Composable
private fun ShortcutIcon(shortcut: SiteShortcut) {
    val host = shortcut.host.orEmpty().lowercase()
    when {
        host == "youtube.com" || host.endsWith(".youtube.com") || host == "youtu.be" -> YouTubeIcon()
        host == "google.com" || host.startsWith("google.") -> LetterIcon("G", Color.White, Color(0xFF4285F4))
        else -> {
            val letter = shortcut.label.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString() ?: "?"
            LetterIcon(letter, letterBackground(host.ifEmpty { shortcut.label }), Color.White)
        }
    }
}

@Composable
private fun YouTubeIcon() {
    val red = Color(0xFFFF0000)
    Canvas(Modifier.size(IconSize)) {
        drawCircle(red)
        val w = size.width * 0.56f
        val h = size.height * 0.40f
        val left = (size.width - w) / 2
        val top = (size.height - h) / 2
        drawRoundRect(Color.White, Offset(left, top), Size(w, h), CornerRadius(h * 0.32f))
        val cx = size.width / 2
        val cy = size.height / 2
        val th = h * 0.55f
        val tw = th * 0.9f
        val triangle = Path().apply {
            moveTo(cx - tw * 0.35f, cy - th / 2)
            lineTo(cx + tw * 0.65f, cy)
            lineTo(cx - tw * 0.35f, cy + th / 2)
            close()
        }
        drawPath(triangle, red)
    }
}

@Composable
private fun LetterIcon(letter: String, background: Color, content: Color) {
    Box(Modifier.size(IconSize).clip(CircleShape).background(background), contentAlignment = Alignment.Center) {
        Text(letter, color = content, fontSize = 26.sp, fontWeight = FontWeight.Bold)
    }
}

private val letterColors = listOf(
    Color(0xFF3F51B5), Color(0xFF009688), Color(0xFFE91E63), Color(0xFFFF9800),
    Color(0xFF795548), Color(0xFF607D8B), Color(0xFF9C27B0), Color(0xFF2E7D32),
)

private fun letterBackground(key: String): Color = letterColors[(key.hashCode() and Int.MAX_VALUE) % letterColors.size]
