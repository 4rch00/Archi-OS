package com.nuvio.tv

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.os.Build
import android.os.StrictMode
import coil3.ImageLoader
import coil3.SingletonImageLoader
import com.nuvio.tv.core.image.CustomPosterFallbackInterceptor
import com.nuvio.tv.core.image.HardwareBitmapSettingInterceptor
import com.nuvio.tv.core.image.TmdbSizingMapper
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.gif.GifDecoder
import coil3.gif.AnimatedImageDecoder
import coil3.svg.SvgDecoder
import coil3.request.crossfade
import coil3.request.maxBitmapSize
import coil3.request.allowHardware
import coil3.request.allowRgb565
import coil3.bitmapFactoryMaxParallelism

import okio.Path.Companion.toOkioPath
import com.nuvio.tv.core.diagnostics.SentryInitializer
import com.nuvio.tv.core.image.StaleWhileRevalidateCacheStrategy
import com.nuvio.tv.core.runtime.PluginRuntimeHooks
import com.nuvio.tv.core.sync.androidtv.AndroidTvChannelSyncService
import com.nuvio.tv.core.network.IPv4FirstDns
import com.nuvio.tv.core.network.NoDelaySocketFactory
import com.nuvio.tv.core.network.imageConnectivityChecker
import com.nuvio.tv.core.image.CollectionCoverNetworkClient
import coil3.network.NetworkFetcher
import coil3.network.okhttp.asNetworkClient
import com.nuvio.tv.data.local.ImagePerformancePreferences
import com.nuvio.tv.data.local.SentrySettingsDataStore
import com.nuvio.tv.data.mediaserver.ServerUserStateProjection
import com.nuvio.tv.data.mediaserver.plex.PlexArtworkInterceptor
import com.nuvio.tv.data.mediaserver.plex.PlexArtworkSigner
import com.nuvio.tv.data.mediaserver.silo.SiloArtworkInterceptor
import com.nuvio.tv.data.mediaserver.silo.SiloArtworkRefresher
import com.nuvio.tv.ui.screens.settings.MemoryBudget
import dagger.hilt.android.HiltAndroidApp
import io.github.jan.supabase.SupabaseClient
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * The few singletons Application actually touches, fetched on demand instead of as
 * injected fields: field injection constructs every one of them (and their transitive
 * graphs) inside `super.onCreate()` on the main thread — measured at ~3.1s on a
 * Fire TV Stick, before the first frame. Two of the old fields were never used here.
 */
@dagger.hilt.EntryPoint
@dagger.hilt.InstallIn(dagger.hilt.components.SingletonComponent::class)
interface StartupEntryPoint {
    fun sentrySettingsDataStore(): SentrySettingsDataStore
    fun androidTvChannelSyncService(): AndroidTvChannelSyncService
    fun serverUserStateProjection(): ServerUserStateProjection
    fun imagePerformancePreferences(): ImagePerformancePreferences
    fun plexArtworkSigner(): PlexArtworkSigner
    fun siloArtworkRefresher(): SiloArtworkRefresher
    fun supabaseClient(): SupabaseClient
    fun profileManager(): com.nuvio.tv.core.profile.ProfileManager
    fun curioPicksSource(): com.nuvio.tv.core.curio.contract.CurioPicksSource
}

@HiltAndroidApp
class NuvioApplication : Application(), SingletonImageLoader.Factory {

    private fun startupEntryPoint(): StartupEntryPoint =
        dagger.hilt.android.EntryPointAccessors.fromApplication(this, StartupEntryPoint::class.java)

    private val imagePerformancePreferences: ImagePerformancePreferences by lazy {
        startupEntryPoint().imagePerformancePreferences()
    }

    // Built on the first Plex/Silo image request, not at app start.
    private val plexArtworkSigner: PlexArtworkSigner? by lazy {
        runCatching { startupEntryPoint().plexArtworkSigner() }.getOrNull()
    }
    private val siloArtworkRefresher: SiloArtworkRefresher? by lazy {
        runCatching { startupEntryPoint().siloArtworkRefresher() }.getOrNull()
    }

    companion object {
        /**
         * Shared cookie jar for CloudStream extension HTTP requests.
         * Accessible so the player's OkHttpClient can share cookies
         * obtained during scraping (e.g., session tokens needed for playback).
         */
        val extensionCookieJar: CookieJar = object : CookieJar {
            private val store = ConcurrentHashMap<String, MutableList<Cookie>>()

            override fun loadForRequest(url: HttpUrl): List<Cookie> {
                val hostCookies = store[url.host] ?: return emptyList()
                synchronized(hostCookies) {
                    return hostCookies.filter { cookie ->
                        cookie.expiresAt > System.currentTimeMillis()
                    }
                }
            }

            override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
                val hostCookies = store.getOrPut(url.host) { mutableListOf() }
                synchronized(hostCookies) {
                    cookies.forEach { newCookie ->
                        hostCookies.removeAll { it.name == newCookie.name }
                        hostCookies.add(newCookie)
                    }
                }
            }
        }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    override fun onCreate() {
        // Before super.onCreate(): Hilt creates injected services there, and the budget is read once.
        MemoryBudget.init(this)
        com.nuvio.tv.core.diagnostics.SafeStart.init(this)
        com.nuvio.tv.livetv.sync.SetupLeader.start(this)
        com.nuvio.tv.data.repository.SourceGuard.patient = com.nuvio.tv.ui.screens.settings.MemoryBudget.isLowRamTier
        com.nuvio.tv.core.tmdb.TmdbKey.init(this)
        com.nuvio.tv.ui.components.startPosterSigns(this)
        com.nuvio.tv.ui.components.HomeStreamingChoice.start(this)
        com.nuvio.tv.data.local.BadStreamLinks.init(this)
        com.nuvio.tv.data.mediaserver.ServerMemory.init(this)
        com.nuvio.tv.core.streams.SourceOrder.init(this) { startupEntryPoint().profileManager().activeProfileId.value }
        com.nuvio.tv.core.player.StreamThroughputStore.init(this)
        com.nuvio.tv.core.player.PlaybackDeviceSupport.init(this)
        // No codec/display warm-up here: enumerating every codec used to saturate a core
        // through the whole first-poster window. The checks are lazy and run once, on
        // the thread that first ranks streams (the player screen).
        super.onCreate()
        // Live TV fork: why the last app process ended, and memory pressure, for the debug report.
        com.nuvio.tv.livetv.record.LiveTvProcessReport.start(this)
        com.nuvio.tv.core.diagnostics.CrashCapture.install(this)
        // OneTube's engine connections leave from this device's address, not the VPN tunnel (see VpnBypassSockets).
        com.liskovsoft.sharedutils.okhttp.OkHttpManager.setSocketFactory(
            com.nuvio.vpn.android.VpnBypassSockets.factory(javax.net.SocketFactory.getDefault())
        )
        com.nuvio.tv.games.GameRemote.open = { com.nuvio.tv.remote.PhoneRemote.offer() }
        com.nuvio.tv.games.QuizSongs.source = com.nuvio.tv.games.ServerQuiz(this) {
            dagger.hilt.android.EntryPointAccessors.fromApplication(this, com.nuvio.tv.games.ServerQuizEntryPoint::class.java).serverRepository()
        }
        registerActivityLifecycleCallbacks(com.nuvio.tv.core.usenet.UsenetAppLifecycle())
        registerActivityLifecycleCallbacks(com.nuvio.tv.core.AppForeground)
        SentryInitializer.start(this, startupEntryPoint().sentrySettingsDataStore())
        PluginRuntimeHooks.onApplicationCreate(this)
        // Live TV fork: VPN progress lines go into the start-up report.
        com.nuvio.vpn.android.VpnPlaybackProtection.diagnostics =
            java.util.function.Consumer { line -> com.nuvio.tv.livetv.model.LiveTvLoadReport.add(line) }
        // ...and whether it's on and which profile (at start and whenever it changes).
        com.nuvio.tv.livetv.data.VpnReportLines.start()
        // Tell the VPN gate while video is playing, so background syncs wait instead of
        // restoring profiles underneath it.
        com.nuvio.tv.livetv.data.VpnPlaybackSignal.start()
        // Live TV fork: let go of guide hours and pictures not on screen when memory runs short.
        com.nuvio.tv.livetv.data.MemoryPressure.start(this)
        // The DNS setting (Live TV settings), before any Live TV or player request.
        com.nuvio.tv.livetv.data.ForkDns.init(this)
        // Constructed and started off the main thread: TV channel sync is a periodic
        // background job, and the media-server projection only feeds server screens —
        // neither belongs in the first-frame window.
        Thread {
            // Build the account client here: MainActivity injects services that depend on
            // it and would otherwise block the main thread on its runBlocking construction
            // before the first frame. Overlapping the build hides most of that cost.
            runCatching { startupEntryPoint().supabaseClient() }
            if (MemoryBudget.isLowRamTier) {
                // Leave account initialization early. Periodic launcher sync and the
                // media-server projection can wait for Home, with a service-only fallback.
                kotlinx.coroutines.runBlocking {
                    com.nuvio.tv.livetv.startup.AppSettled.awaitDrawn(maxWaitMs = 10_000L)
                    com.nuvio.tv.livetv.startup.startupWork.awaitReveal(4_000L)
                }
            }
            if (!com.nuvio.tv.core.diagnostics.SafeStart.active) runCatching { startupEntryPoint().androidTvChannelSyncService().start() }
            runCatching { startupEntryPoint().serverUserStateProjection().start() }
            // Curio's engine builds picks once a day and after new ratings or history, so it has to be
            // alive before the Curio page is opened. Created late, to stay out of the first-frame window.
            runCatching {
                Thread.sleep(8_000)
                if (!com.nuvio.tv.core.diagnostics.SafeStart.active) startupEntryPoint().curioPicksSource()
            }
        }.start()
        // Load locale synchronously so it's available before Activity.attachBaseContext.
        // SharedPreferences reads are fast (cached in memory after first access).
        val tag = getSharedPreferences("app_locale", Context.MODE_PRIVATE)
            .getString("locale_tag", null)
        LocaleCache.localeTag = tag ?: ""
        // Keep the chosen YouTube content region ready before the first feed request.
        com.nuvio.tv.youtube.YouTubeContentRegion.apply(this)
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    override fun newImageLoader(context: android.content.Context): ImageLoader {
        val imageOkHttpClient by lazy {
            val imageDispatcher = okhttp3.Dispatcher().apply {
                maxRequests = if (com.nuvio.tv.core.diagnostics.SafeStart.active) 6 else 32
                maxRequestsPerHost = if (com.nuvio.tv.core.diagnostics.SafeStart.active) 4 else 16
            }
            OkHttpClient.Builder()
                .dispatcher(imageDispatcher)
                .dns(IPv4FirstDns())
                .socketFactory(NoDelaySocketFactory)
                .connectTimeout(4, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .callTimeout(8, TimeUnit.SECONDS)
                .addInterceptor(PlexArtworkInterceptor { plexArtworkSigner })
                .addNetworkInterceptor(PlexArtworkInterceptor.Token { plexArtworkSigner })
                .addInterceptor(SiloArtworkInterceptor({ siloArtworkRefresher }))
                .addInterceptor { chain ->
                    try {
                        chain.proceed(chain.request())
                    } catch (e: java.net.SocketTimeoutException) {
                        chain.withConnectTimeout(3, TimeUnit.SECONDS)
                            .withReadTimeout(4, TimeUnit.SECONDS)
                            .proceed(chain.request())
                    }
                }
                .addNetworkInterceptor { chain ->
                    // Many poster hosts answer no-cache, so Coil's disk cache never keeps
                    // them and every cold start re-downloads every poster. Artwork URLs
                    // are effectively immutable per title, so a week is safe to serve.
                    val response = chain.proceed(chain.request())
                    val cacheControl = response.header("Cache-Control").orEmpty()
                    if (cacheControl.contains("no-store") || cacheControl.contains("no-cache") ||
                        cacheControl.contains("max-age=0")
                    ) {
                        response.newBuilder().header("Cache-Control", "public, max-age=604800").build()
                    } else {
                        response
                    }
                }
                .followRedirects(true)
                .followSslRedirects(true)
                .build()
        }

        val imageLoaderRef: () -> ImageLoader = { SingletonImageLoader.get(this) }

        return ImageLoader.Builder(this)
            .apply {
                if (MemoryBudget.isLowRamTier) decoderCoroutineContext(kotlinx.coroutines.Dispatchers.Default.limitedParallelism(2))
            }
            .components {
                add(TmdbSizingMapper())
                add(HardwareBitmapSettingInterceptor { imagePerformancePreferences.hardwareBitmapsEnabled })
                add(CustomPosterFallbackInterceptor())
                // A custom WebP decoder was tried for Fire OS 9's stream-decoder crash, but it
                // intercepted every static WebP (most addon posters) and left them blank on the
                // Fire TV. Coil's normal decoder is the path that showed posters before.
                if (Build.VERSION.SDK_INT >= 28) {
                    add(AnimatedImageDecoder.Factory())
                } else {
                    add(GifDecoder.Factory())
                }
                add(SvgDecoder.Factory())
                add(
                    NetworkFetcher.Factory(
                        networkClient = { CollectionCoverNetworkClient(imageOkHttpClient.asNetworkClient()) },
                        connectivityChecker = ::imageConnectivityChecker,
                        cacheStrategy = {
                            StaleWhileRevalidateCacheStrategy(
                                revalidationClient = { imageOkHttpClient },
                                imageLoaderProvider = imageLoaderRef,
                                lowRam = MemoryBudget.isLowRamTier,
                            )
                        },
                    )
                )
            }
            // Nothing is drawn larger than the screen, so cap decodes at the screen's long
            // side (Coil's default cap is 4096px, which unsized loads can reach).
            .maxBitmapSize(coil3.size.Size(
                maxOf(resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels)
                    .coerceAtLeast(1280),
                maxOf(resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels)
                    .coerceAtLeast(1280)
            ))
            .memoryCache {
                val activityManager = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                val memoryInfo = ActivityManager.MemoryInfo()
                activityManager.getMemoryInfo(memoryInfo)
                val totalRamMb = memoryInfo.totalMem / (1024 * 1024)
                // Low-RAM devices (≤2GB): use 0.15 — larger cache reduces GC pressure
                // from rapid bitmap eviction during scrolling.
                // Mid-range devices (≤3GB): use 0.20 for decent image caching.
                // Normal devices (>3GB): use 0.25 for snappy image loading.
                // Small-heap boxes keep a smaller cache so a huge channel list/guide still has
                // room for playback and guide data.
                val cachePercent = when {
                    com.nuvio.tv.ui.screens.settings.MemoryBudget.isLowRamTier ->
                        com.nuvio.tv.livetv.data.LiveTvMemoryPolicy.LOW_HEAP_IMAGE_CACHE_PERCENT
                    totalRamMb <= 2048 -> 0.15
                    totalRamMb <= 3072 -> 0.20
                    else -> 0.25
                }
                // maxSizePercent takes the share of largeMemoryClass under largeHeap (512 MB on
                // 1 GB TVs, ~77 MB of bitmaps), so when MemoryBudget sizes from a smaller heap on
                // such a TV the cache takes its share from that heap too.
                val budgetHeapBytes = MemoryBudget.heapMb * 1024L * 1024L
                val builder = MemoryCache.Builder()
                if (budgetHeapBytes < Runtime.getRuntime().maxMemory()) {
                    builder.maxSizeBytes((budgetHeapBytes * cachePercent).toLong())
                } else {
                    builder.maxSizePercent(context, cachePercent)
                }
                builder.build().also(com.nuvio.tv.core.image.PlaybackImageCache::attach)
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("image_cache").toOkioPath())
                    .maxSizeBytes(com.nuvio.tv.core.storage.DiskBudget.bytes(context, normalMb = 200, smallMb = 60))
                    .build()
            }
            .crossfade(false)
            .precision(coil3.size.Precision.INEXACT)
            .allowHardware(false)
            .allowRgb565(imagePerformancePreferences.rgb565Enabled)
            // Four parallel decodes spike the bitmap working set on a 1 GB TV.
            .bitmapFactoryMaxParallelism(if (MemoryBudget.isLowRamTier) 2 else 4)
            .build()
    }
}
