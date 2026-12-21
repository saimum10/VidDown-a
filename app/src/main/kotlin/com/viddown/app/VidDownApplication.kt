package com.viddown.app

import com.viddown.app.download.ThumbnailEmbedder
import android.app.Application
import android.content.Context
import com.viddown.app.browser.BrowserHub
import com.viddown.app.download.AndroidOutputStore
import com.viddown.app.download.ConnectivityMonitor
import com.viddown.app.download.DownloadRuntime
import com.viddown.app.download.Notifications
import com.viddown.app.download.RepositoryDownloadStore
import com.viddown.app.engines.AppEngineRegistry
import com.viddown.app.presentation.LinkDownloader
import com.viddown.app.presentation.MediaDownloader
import com.viddown.data.db.VidDownDatabase
import com.viddown.data.repo.BookmarkRepository
import com.viddown.data.repo.DownloadRepository
import com.viddown.data.repo.HistoryRepository
import com.viddown.data.settings.SettingsRepository
import com.viddown.data.settings.ShortcutRepository
import com.viddown.data.settings.createShortcutRepository
import com.viddown.data.settings.createSettingsRepository
import com.viddown.download.DownloadManager
import com.viddown.download.ManagerSettings
import com.viddown.engine.selector.EngineSelector
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** Manual dependency container (no DI framework: the object graph is small). Everything is created lazily. */
class AppContainer(private val context: Context) {
    init {
        // One User-Agent and one cookie store (the in-app browser's) for every request of the app, before anything can make one.
        AppIdentity.install(context)
    }

    val settings: SettingsRepository by lazy { createSettingsRepository(context) }
    val shortcuts: ShortcutRepository by lazy { createShortcutRepository(context) }
    val database: VidDownDatabase by lazy { VidDownDatabase.create(context) }
    val downloads: DownloadRepository by lazy { DownloadRepository(database.downloadDao()) }
    val history: HistoryRepository by lazy { HistoryRepository(database.pageVisitDao()) }
    val bookmarks: BookmarkRepository by lazy { BookmarkRepository(database.bookmarkDao()) }

    /**
     * The only object that may create an engine; it follows the persisted choice. A saved choice this version does not know means
     * NO engine (null), never the default: nothing is picked for the user.
     */
    val engineSelector: EngineSelector by lazy {
        EngineSelector(
            AppEngineRegistry(context),
            settings.settings.map { s -> if (s.unrecognizedEngineKey != null) null else s.engineMode }.distinctUntilChanged(),
        )
    }

    /** Lives as long as the process; downloads must not depend on any screen. */
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val connectivity: ConnectivityMonitor by lazy { ConnectivityMonitor(context) }

    /**
     * Partial downloads live in the app's own external folder (not the cache, which the system or the user may clear),
     * or in internal storage when external storage is not available.
     */
    private val partialDir: File by lazy { context.getExternalFilesDir("partial") ?: File(context.filesDir, "partial") }

    val downloadManager: DownloadManager by lazy {
        DownloadManager(
            store = RepositoryDownloadStore(downloads),
            engines = engineSelector,
            output = AndroidOutputStore(context, treeUri = { settings.settings.first().downloadTreeUri }),
            tempRoot = partialDir,
            settings = settings.settings.map { ManagerSettings(it.maxSimultaneousDownloads, it.wifiOnly) }.distinctUntilChanged(),
            network = connectivity.state,
            scope = appScope,
            // Every run (first try, retry, recovery) asks the browser's store again for the User-Agent and the cookies of its address.
            refreshHeaders = { pageUrl, url -> AppIdentity.requestHeaders(pageUrl, url) },
            embedThumbnail = ThumbnailEmbedder::embed,
        )
    }

    val linkDownloader: LinkDownloader by lazy {
        // A pasted link gets the same identity as a page: the app's one User-Agent and the in-app browser's cookies for that link's site.
        LinkDownloader(engineSelector, downloadManager, { url -> AppIdentity.requestHeaders(null, url) }) {
            settings.settings.first()
        }
    }

    /** Tabs, media detections and saved page state of the in-app browser. Holds no WebView. */
    val browser: BrowserHub by lazy { BrowserHub(context, appScope) }

    /** The browser's download flow: inspect with the selected engine, show its real formats, queue the choice. */
    val mediaDownloader: MediaDownloader by lazy {
        MediaDownloader(engineSelector, downloadManager, { settings.settings.first() }) { pageUrl, url -> AppIdentity.requestHeaders(pageUrl, url) }
    }

    val downloadRuntime: DownloadRuntime by lazy { DownloadRuntime(context, appScope, { downloadManager }, settings) }
}

class VidDownApplication : Application() {
    val container: AppContainer by lazy { AppContainer(this) }

    override fun onCreate() {
        super.onCreate()
        AppIdentity.install(this)
        Notifications.ensureChannels(this)
        container.downloadRuntime.start()
    }
}
