package com.viddown.app.ui.screens

import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import com.viddown.app.AppContainer
import com.viddown.app.R
import com.viddown.core.ui.VidDownIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class Removal(val label: Int, val message: Int) {
    All(R.string.menu_remove_all, R.string.remove_all_message),
    Deleted(R.string.menu_remove_deleted, R.string.remove_deleted_message),
}

/** The three-dot menu beside the Downloads icon in the top bar. It removes list entries only, never files. */
@Composable
fun DownloadsOverflowMenu(container: AppContainer) {
    val context = LocalContext.current.applicationContext
    var open by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<Removal?>(null) }

    Box {
        IconButton(onClick = { open = true }, modifier = Modifier.testTag("action_more")) {
            Icon(painterResource(VidDownIcons.More), contentDescription = stringResource(R.string.menu_more))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            Removal.entries.forEach { removal ->
                DropdownMenuItem(
                    text = { Text(stringResource(removal.label)) },
                    onClick = { open = false; pending = removal },
                )
            }
        }
    }

    val removal = pending ?: return
    AlertDialog(
        onDismissRequest = { pending = null },
        title = { Text(stringResource(removal.label)) },
        text = { Text(stringResource(removal.message)) },
        confirmButton = {
            TextButton(
                onClick = {
                    pending = null
                    container.appScope.launch {
                        val count = when (removal) {
                            Removal.All -> container.downloadManager.clearHistory()
                            Removal.Deleted -> container.downloadManager.removeMissing()
                        }
                        withContext(Dispatchers.Main) {
                            Toast.makeText(context, context.getString(R.string.removed_count, count), Toast.LENGTH_SHORT).show()
                        }
                    }
                },
            ) { Text(stringResource(R.string.action_remove)) }
        },
        dismissButton = { TextButton(onClick = { pending = null }) { Text(stringResource(R.string.action_cancel)) } },
    )
}
