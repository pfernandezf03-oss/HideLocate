package com.example.geo

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class TileResult(
    val bitmap: Bitmap,
    val imageBitmap: ImageBitmap,
    val source: String
)

private const val MAX_DISK_CACHE_FILES = 260
private const val MAX_MEM_CACHE_KB = 12 * 1024 // ~12 MB budget (RGB_565 = ~128 KB/tile -> ~96 tiles)

class OsmTileCache(context: Context) {
    private val cacheDir = File(context.applicationContext.cacheDir, "topo_tiles").apply {
        mkdirs()
    }

    private val memCache = object : LruCache<String, TileResult>(MAX_MEM_CACHE_KB) {
        override fun sizeOf(key: String, value: TileResult): Int {
            return (value.bitmap.allocationByteCount / 1024).coerceAtLeast(1)
        }
    }

    private val failedKeys = ConcurrentHashMap<String, Long>()
    private val decodeOptions = BitmapFactory.Options().apply {
        inPreferredConfig = Bitmap.Config.RGB_565 // 50% less memory for opaque map tiles
        inDither = false
    }

    private val client = OkHttpClient.Builder()
        .dispatcher(
            Dispatcher().apply {
                maxRequests = 12
                maxRequestsPerHost = 6
            }
        )
        .connectionPool(ConnectionPool(6, 30, TimeUnit.SECONDS))
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var writesSincePrune = 0

    fun getMemoryCached(z: Int, x: Int, y: Int): TileResult? {
        return memCache.get(key(z, x, y))
    }

    suspend fun loadTile(z: Int, x: Int, y: Int): TileResult? = withContext(Dispatchers.IO) {
        val k = key(z, x, y)
        memCache.get(k)?.let { return@withContext it }

        val lastFail = failedKeys[k]
        if (lastFail != null && System.currentTimeMillis() - lastFail < 20_000L) {
            return@withContext null
        }

        val maxTile = (1 shl z)
        if (y < 0 || y >= maxTile) return@withContext null
        val wrappedX = ((x % maxTile) + maxTile) % maxTile

        // 1. Disk cache check (OpenTopoMap relief first, then OSM fallback)
        val topoFile = File(cacheDir, "topo_${z}_${wrappedX}_${y}.png")
        decodeDiskFile(topoFile, "OpenTopoMap")?.let { res ->
            memCache.put(k, res)
            return@withContext res
        }

        val osmFile = File(cacheDir, "osm_${z}_${wrappedX}_${y}.png")
        decodeDiskFile(osmFile, "OpenStreetMap")?.let { res ->
            memCache.put(k, res)
            return@withContext res
        }

        // 2. Primary: OpenTopoMap relief/topographic tiles (up to z=17)
        if (z <= 17) {
            val topoUrl = "https://tile.opentopomap.org/$z/$wrappedX/$y.png"
            val topoBmp = fetchBitmap(topoUrl, topoFile)
            if (topoBmp != null) {
                val res = TileResult(topoBmp, topoBmp.asImageBitmap(), "OpenTopoMap")
                memCache.put(k, res)
                failedKeys.remove(k)
                return@withContext res
            }
        }

        // 3. Fallback: OpenStreetMap standard tiles (z > 17 or if OpenTopoMap unreachable)
        val osmUrl = "https://tile.openstreetmap.org/$z/$wrappedX/$y.png"
        val osmBmp = fetchBitmap(osmUrl, osmFile)
        if (osmBmp != null) {
            val res = TileResult(osmBmp, osmBmp.asImageBitmap(), "OpenStreetMap")
            memCache.put(k, res)
            failedKeys.remove(k)
            return@withContext res
        }

        failedKeys[k] = System.currentTimeMillis()
        null
    }

    private fun decodeDiskFile(file: File, source: String): TileResult? {
        if (!file.exists() || file.length() <= 100L) return null
        val opts = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        val bmp = runCatching { BitmapFactory.decodeFile(file.absolutePath, opts) }.getOrNull()
            ?: return null
        return TileResult(bmp, bmp.asImageBitmap(), source)
    }

    private fun fetchBitmap(url: String, targetFile: File): Bitmap? {
        return try {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "HideLocate/1.2 (Android Topographic Hide&Seek)")
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val bytes = response.body?.bytes() ?: return null
                val opts = BitmapFactory.Options().apply {
                    inPreferredConfig = decodeOptions.inPreferredConfig
                }
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
                runCatching {
                    targetFile.writeBytes(bytes)
                    maybePruneDiskCache()
                }
                bmp
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun maybePruneDiskCache() {
        writesSincePrune += 1
        if (writesSincePrune < 40) return
        writesSincePrune = 0
        runCatching {
            val files = cacheDir.listFiles() ?: return
            if (files.size <= MAX_DISK_CACHE_FILES) return
            files.sortedBy { it.lastModified() }
                .take(files.size - MAX_DISK_CACHE_FILES)
                .forEach { it.delete() }
        }
    }

    private fun key(z: Int, x: Int, y: Int): String = "$z/$x/$y"
}
