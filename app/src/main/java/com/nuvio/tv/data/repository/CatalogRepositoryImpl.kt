package com.nuvio.tv.data.repository

import android.content.Context
import android.util.Log
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.core.network.safeApiCall
import com.nuvio.tv.core.poster.withCustomPosterUrls
import com.nuvio.tv.data.mapper.toDomainOrNull
import com.nuvio.tv.data.mediaserver.ServerCatalog
import com.nuvio.tv.data.mediaserver.messageRes
import com.nuvio.tv.data.mediaserver.serverFailure
import com.nuvio.tv.data.local.LayoutPreferenceDataStore
import com.google.gson.Gson
import com.nuvio.tv.data.remote.api.AddonApi
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.repository.CatalogRepository
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.withContext
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Names to delete (oldest first) so [entries] fit [maxFiles]/[maxBytes], never [justWritten].
 * [entries] are (name, lastModified, length) snapshots taken before sorting: sorting by live
 * filesystem stats instead let a concurrent write shift values mid-sort (TimSort contract
 * violation), and the old loop tested the fixed list size, so past the cap it deleted everything.
 */
internal fun catalogCacheDeletions(
    entries: List<Triple<String, Long, Long>>,
    justWritten: String,
    maxFiles: Int,
    maxBytes: Long
): List<String> {
    val sorted = entries.sortedWith(
        compareByDescending<Triple<String, Long, Long>> { it.second }.thenBy { it.first }
    )
    var count = sorted.size
    var bytes = sorted.sumOf { it.third }
    val out = ArrayList<String>()
    for ((name, _, size) in sorted.asReversed()) {
        if (count <= maxFiles && bytes <= maxBytes) break
        if (name == justWritten) continue
        out.add(name)
        count--
        bytes -= size
    }
    return out
}

@Singleton
class CatalogRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val api: AddonApi,
    private val layoutPreferenceDataStore: LayoutPreferenceDataStore,
    private val serverCatalog: ServerCatalog
) : CatalogRepository {
    companion object {
        private const val TAG = "CatalogRepository"
        /** How long a catalog page is served from disk without asking the add-on again. */
        private const val CATALOG_CACHE_TTL_MS = 15 * 60 * 1000L
        private const val CATALOG_CACHE_DIR = "catalog_cache"
        private const val CATALOG_CACHE_MAX_FILES = 400
        private const val CATALOG_CACHE_MAX_BYTES = 64L * 1024 * 1024
        /** Cache file schema. Bump on any CatalogCacheEntry/CatalogRow shape change:
         *  older files are discarded on read instead of being half-parsed. */
        private const val CATALOG_CACHE_ENTRY_VERSION = 1
    }

    private val catalogCacheGson = Gson()

    private class CatalogCacheEntry(val atMs: Long, val row: CatalogRow, val v: Int = 0)

    private fun catalogCacheKey(
        addonBaseUrl: String,
        type: String,
        catalogId: String,
        skip: Int,
        extraArgs: Map<String, String>,
        posterPattern: String,
        posterScreens: String,
        posterScreen: com.nuvio.tv.core.poster.CustomPosterScreen
    ): String {
        val raw = buildString {
            append(addonBaseUrl); append('|'); append(type); append('|'); append(catalogId)
            append('|'); append(skip); append('|')
            extraArgs.entries.sortedBy { it.key }.joinTo(this, "&") { "${it.key}=${it.value}" }
            append('|'); append(posterPattern); append('|'); append(posterScreens); append('|')
            append(posterScreen.name)
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }.take(40)
    }

    private suspend fun readCatalogCache(key: String): CatalogCacheEntry? = withContext(Dispatchers.IO) {
        var file: File? = null
        runCatching {
            val f = File(File(context.cacheDir, CATALOG_CACHE_DIR), "$key.json")
            file = f
            if (!f.exists()) return@runCatching null
            val entry = catalogCacheGson.fromJson(f.readText(), CatalogCacheEntry::class.java)
                ?: return@runCatching null
            // Gson can leave Kotlin non-null fields null when keys are missing, and
            // files from another schema version must never be served half-parsed:
            // validate, and drop the file so the add-on is asked again below.
            val row: CatalogRow? = entry.row
            val items = row?.items
            if (entry.v != CATALOG_CACHE_ENTRY_VERSION || row == null || items == null) {
                runCatching { f.delete() }
                return@runCatching null
            }
            entry
        }.onFailure {
            Log.w(TAG, "catalog cache read failed", it)
            file?.let { runCatching { it.delete() } }
        }.getOrNull()
    }

    private suspend fun writeCatalogCache(key: String, row: CatalogRow) = withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(context.cacheDir, CATALOG_CACHE_DIR)
            if (!dir.exists()) dir.mkdirs()
            val tmp = File(dir, "$key.tmp")
            val dest = File(dir, "$key.json")
            tmp.writeText(
                catalogCacheGson.toJson(
                    CatalogCacheEntry(System.currentTimeMillis(), row, CATALOG_CACHE_ENTRY_VERSION)
                )
            )
            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
            }
            // Bound the cache: drop the oldest pages first (never the page just written).
            // Stats are snapped up front, before sorting, so a concurrent write can't
            // change values mid-sort.
            val entries = dir.listFiles()?.filter { it.name.endsWith(".json") }
                ?.map { Triple(it.name, it.lastModified(), it.length()) }.orEmpty()
            catalogCacheDeletions(entries, dest.name, CATALOG_CACHE_MAX_FILES, CATALOG_CACHE_MAX_BYTES)
                .forEach { name -> runCatching { File(dir, name).delete() } }
        }.onFailure { Log.w(TAG, "catalog cache write failed", it) }
    }

    override fun getCatalog(
        addonBaseUrl: String,
        addonId: String,
        addonName: String,
        catalogId: String,
        catalogName: String,
        type: String,
        skip: Int,
        skipStep: Int,
        extraArgs: Map<String, String>,
        supportsSkip: Boolean,
        posterScreen: com.nuvio.tv.core.poster.CustomPosterScreen,
        forceRefresh: Boolean
    ): Flow<NetworkResult<CatalogRow>> = flow {
        emit(NetworkResult.Loading)

        if (ServerCatalog.isServerAddon(addonBaseUrl)) {
            val row = try {
                // A media server that is offline must not hold one of Home's catalog slots
                // forever; the row then stays a gray placeholder.
                kotlinx.coroutines.withTimeout(75_000L) {
                    serverCatalog.catalog(addonBaseUrl, addonId, addonName, catalogId, catalogName, type, skip, extraArgs)
                }
            } catch (error: kotlinx.coroutines.TimeoutCancellationException) {
                emit(NetworkResult.Error("Timed out loading this catalog"))
                return@flow
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                emit(NetworkResult.Error(context.getString(error.serverFailure().messageRes())))
                return@flow
            }
            emit(NetworkResult.Success(row))
            return@flow
        }

        val url = buildCatalogUrl(addonBaseUrl, type, catalogId, skip, extraArgs)
        Log.d(
            TAG,
            "Fetching catalog addonId=$addonId addonName=$addonName type=$type catalogId=$catalogId skip=$skip skipStep=$skipStep supportsSkip=$supportsSkip url=$url"
        )

        // Disk cache, stale-while-revalidate: a cold start used to wait on every add-on's
        // network before Home could show a single poster (one slow catalog held the eager
        // batch for ~8s on the test TV). A fresh entry is served as-is; a stale one is
        // shown immediately and replaced when the add-on answers. Manual refreshes
        // (forceRefresh) always ask the add-on.
        val posterPattern = layoutPreferenceDataStore.customPosterUrlPattern.first()
        val enabledScreens = layoutPreferenceDataStore.customPosterEnabledScreens.first()
        val cacheKey = catalogCacheKey(
            addonBaseUrl, type, catalogId, skip, extraArgs,
            posterPattern, enabledScreens.joinToString(","), posterScreen
        )
        val cached = if (forceRefresh) null else readCatalogCache(cacheKey)
        // A poster lookup collects only the first answer. Replaying an old empty search
        // would prevent revalidation and keep renewing the negative cache indefinitely.
        val cachedRow = cached?.row?.takeUnless {
            it.items.isEmpty() && !extraArgs["search"].isNullOrBlank()
        }
        val staleRow = cachedRow
        if (cached != null && staleRow != null && System.currentTimeMillis() - cached.atMs < CATALOG_CACHE_TTL_MS) {
            emit(NetworkResult.Success(staleRow))
            return@flow
        }
        if (staleRow != null) {
            emit(NetworkResult.Success(staleRow))
        }

        when (val result = safeApiCall(context) { api.getCatalog(url) }) {
            is NetworkResult.Success -> {
                val rawItemCount = result.data.metas.size

                val items = result.data.metas
                    .mapNotNull { it?.toDomainOrNull(type, addonBaseUrl) }
                    .distinctBy { it.id }
                    .withCustomPosterUrls(
                        com.nuvio.tv.core.poster.patternForScreen(posterPattern, posterScreen, enabledScreens)
                    )
                Log.d(
                    TAG,
                    "Catalog fetch success addonId=$addonId type=$type catalogId=$catalogId items=${items.size}"
                )

                val catalogRow = CatalogRow(
                    addonId = addonId,
                    addonName = addonName,
                    addonBaseUrl = addonBaseUrl,
                    catalogId = catalogId,
                    catalogName = catalogName,
                    type = ContentType.fromString(type),
                    rawType = type,
                    items = items,
                    isLoading = false,
                    hasMore = supportsSkip && rawItemCount > 0,
                    currentPage = if (skipStep > 0) skip / skipStep else 0,
                    supportsSkip = supportsSkip,
                    skipStep = skipStep,
                    nextSkip = if (supportsSkip && rawItemCount > 0) skip + rawItemCount else skip,
                    extraArgs = extraArgs
                )
                emit(NetworkResult.Success(catalogRow))
                writeCatalogCache(cacheKey, catalogRow)
            }
            is NetworkResult.Error -> {
                Log.w(
                    TAG,
                    "Catalog fetch failed addonId=$addonId type=$type catalogId=$catalogId code=${result.code} message=${result.message} url=$url"
                )
                // With a stale cached row already shown, a failed refresh changes nothing.
                if (cachedRow == null) emit(result)
            }
            NetworkResult.Loading -> { /* Already emitted */ }
        }
    }.flowOn(Dispatchers.Default) // Row mapping and de-duplication run off the thread that draws Home (issue 67).

    private fun buildCatalogUrl(
        baseUrl: String,
        type: String,
        catalogId: String,
        skip: Int,
        extraArgs: Map<String, String>
    ): String {
        val trimmedBase = baseUrl.trimEnd('/')
        val queryStart = trimmedBase.indexOf('?')
        val basePath = if (queryStart >= 0) trimmedBase.substring(0, queryStart).trimEnd('/') else trimmedBase
        val baseQuery = if (queryStart >= 0) trimmedBase.substring(queryStart) else ""

        val catalogPath = if (extraArgs.isEmpty()) {
            if (skip > 0) {
                "$basePath/catalog/$type/$catalogId/skip=$skip.json"
            } else {
                "$basePath/catalog/$type/$catalogId.json"
            }
        } else {
            val allArgs = LinkedHashMap<String, String>()
            allArgs.putAll(extraArgs)

            if (!allArgs.containsKey("skip") && skip > 0) {
                allArgs["skip"] = skip.toString()
            }

            val encodedArgs = allArgs.entries.joinToString("&") { (key, value) ->
                "${encodeArg(key)}=${encodeArg(value)}"
            }

            "$basePath/catalog/$type/$catalogId/$encodedArgs.json"
        }

        return catalogPath + baseQuery
    }

    private fun encodeArg(value: String): String {
        return URLEncoder.encode(value, "UTF-8").replace("+", "%20")
    }
}
