package com.viddown.app.ui.screens

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.view.textclassifier.TextClassifier
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.viddown.app.R
import com.viddown.app.presentation.HomeAction
import com.viddown.app.presentation.HomePresenter
import com.viddown.app.ui.UiTags
import com.viddown.core.model.SearchEngine
import com.viddown.core.ui.VidDownIcons

/** What was typed into the home search screen, newest first. Stored only on this device. */
internal object SearchHistory {
    private const val KEY = "queries"
    private const val LIMIT = 20

    private fun prefs(context: Context) = context.getSharedPreferences("search_history", Context.MODE_PRIVATE)

    fun load(context: Context): List<String> = prefs(context).getString(KEY, null)?.split('\n')?.filter { it.isNotBlank() }.orEmpty()

    fun add(context: Context, query: String) {
        val list = (listOf(query) + load(context).filter { it != query }).take(LIMIT)
        prefs(context).edit().putString(KEY, list.joinToString("\n")).apply()
    }

    fun clear(context: Context) = prefs(context).edit().clear().apply()
}

/** On Android 12+ only the clip's description is checked, so nothing is read until the row is tapped. */
private fun clipboardMayHoldLink(context: Context): Boolean {
    val description = context.getSystemService(ClipboardManager::class.java)?.primaryClipDescription ?: return false
    if (!description.hasMimeType("text/*")) return false
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        return description.classificationStatus != ClipDescription.CLASSIFICATION_COMPLETE ||
            description.getConfidenceScore(TextClassifier.TYPE_URL) > 0.5f
    }
    val text = readClipboardText(context) ?: return false
    return text.none { it.isWhitespace() } && '.' in text
}

@Composable
internal fun SearchOverlay(searchEngine: SearchEngine, onOpen: (String) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue("")) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var hasLink by remember { mutableStateOf(false) }
    val history = remember { SearchHistory.load(context) }
    val focus = remember { FocusRequester() }

    fun fill(value: String) {
        val line = value.replace('\n', ' ')
        field = TextFieldValue(line, TextRange(line.length))
        error = null
    }

    fun go(value: String) {
        val query = value.replace('\n', ' ').trim()
        when (val action = HomePresenter.interpret(query, searchEngine)) {
            is HomeAction.OpenInBrowser -> {
                SearchHistory.add(context, query)
                onOpen(action.url)
            }
            is HomeAction.ShowError -> error = action.message
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        // The clipboard can only be read by the focused window.
        val windowFocused = LocalWindowInfo.current.isWindowFocused
        LaunchedEffect(windowFocused) {
            if (windowFocused) {
                hasLink = clipboardMayHoldLink(context)
                focus.requestFocus()
            }
        }
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.imePadding()) {
                Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onDismiss, modifier = Modifier.testTag(UiTags.HOME_SEARCH_BACK)) {
                        Icon(painterResource(VidDownIcons.Back), contentDescription = stringResource(R.string.action_back))
                    }
                    TextField(
                        value = field,
                        onValueChange = {
                            field = it
                            error = null
                        },
                        modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag(UiTags.HOME_SEARCH_INPUT),
                        singleLine = true,
                        placeholder = { Text(stringResource(R.string.home_search_input_hint)) },
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                        ),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { go(field.text) }),
                    )
                }
                HorizontalDivider()
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp).testTag(UiTags.HOME_ERROR))
                }
                LazyColumn {
                    if (hasLink) {
                        item {
                            SuggestionRow(
                                icon = VidDownIcons.Browser,
                                text = stringResource(R.string.home_copied_link),
                                actionIcon = VidDownIcons.Add,
                                actionLabel = stringResource(R.string.action_paste),
                                onClick = { readClipboardText(context)?.let(::go) },
                                onAction = { readClipboardText(context)?.let(::fill) },
                                modifier = Modifier.testTag(UiTags.HOME_COPIED_LINK),
                            )
                        }
                    }
                    items(history) { query ->
                        SuggestionRow(
                            icon = VidDownIcons.History,
                            text = query,
                            actionIcon = VidDownIcons.ArrowUpLeft,
                            actionLabel = stringResource(R.string.action_paste),
                            onClick = { go(query) },
                            onAction = { fill(query) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SuggestionRow(
    icon: Int,
    text: String,
    actionIcon: Int,
    actionLabel: String,
    onClick: () -> Unit,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 56.dp).padding(start = 16.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(icon), contentDescription = null)
        Text(text, Modifier.weight(1f).padding(horizontal = 24.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        IconButton(onClick = onAction) { Icon(painterResource(actionIcon), contentDescription = actionLabel) }
    }
}
