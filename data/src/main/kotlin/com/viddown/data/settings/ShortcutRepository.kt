package com.viddown.data.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.viddown.core.model.SiteShortcut
import com.viddown.core.model.SiteShortcuts
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** The site shortcuts on the Home screen. Until the user changes the list it holds [SiteShortcuts.defaults]. */
interface ShortcutRepository {
    val shortcuts: Flow<List<SiteShortcut>>

    /** Adds [shortcut] at the end. Does nothing when the same site is already there or the list is full. */
    suspend fun add(shortcut: SiteShortcut)

    suspend fun remove(url: String)
}

private val shortcutsKey = stringPreferencesKey("shortcuts")

/** One shortcut per line, "title<TAB>url". A stored empty text means the user removed every shortcut; no stored value means defaults. */
internal fun decodeShortcuts(raw: String?): List<SiteShortcut> {
    if (raw == null) return SiteShortcuts.defaults
    return raw.lines().mapNotNull { line ->
        val parts = line.split('\t', limit = 2)
        val url = parts.getOrNull(1)?.trim().orEmpty()
        if (url.isEmpty()) null else SiteShortcut(parts[0].trim(), url)
    }
}

internal fun encodeShortcuts(list: List<SiteShortcut>): String =
    list.joinToString("\n") { "${it.title.clean()}\t${it.url.clean()}" }

private fun String.clean(): String = replace('\t', ' ').replace('\n', ' ').replace('\r', ' ').trim()

class DataStoreShortcutRepository(private val store: DataStore<Preferences>) : ShortcutRepository {
    override val shortcuts: Flow<List<SiteShortcut>> = store.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { decodeShortcuts(it[shortcutsKey]) }
        .distinctUntilChanged()

    override suspend fun add(shortcut: SiteShortcut) {
        store.edit { prefs ->
            val current = decodeShortcuts(prefs[shortcutsKey])
            if (current.size >= SiteShortcuts.MAX || current.any { SiteShortcuts.sameSite(it.url, shortcut.url) }) return@edit
            prefs[shortcutsKey] = encodeShortcuts(current + shortcut)
        }
    }

    override suspend fun remove(url: String) {
        store.edit { prefs ->
            val current = decodeShortcuts(prefs[shortcutsKey])
            prefs[shortcutsKey] = encodeShortcuts(current.filterNot { SiteShortcuts.sameSite(it.url, url) })
        }
    }
}

// One DataStore per file name per process: this delegate must exist exactly once.
private val Context.shortcutsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "shortcuts",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

fun createShortcutRepository(context: Context): ShortcutRepository =
    DataStoreShortcutRepository(context.applicationContext.shortcutsDataStore)
