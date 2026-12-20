package com.leafvibe.leafgif

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.ImageView
import android.widget.VideoView
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.items as staggeredItems
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import com.leafvibe.leafgif.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.io.PrintWriter
import java.io.StringWriter
import java.util.UUID

// Journal de crash + écran d'erreur : voir CrashGuard.kt (installé dès l'Application).

// ---------- Stockage (migration sans perte, grandes quantités) ----------
// Bibliothèque dans un fichier JSON atomique (tmp + renommage + copie .bak),
// sauvegarde en arrière-plan regroupée : pensée pour de très grandes
// quantités sans bloquer l'écran. Repli sans perte : fichier -> .bak ->
// anciennes préférences library_v2 -> clé "gifs" 0.1.0 (jamais effacées).
private class LibraryStore(private val ctx: Context) {
    private val prefs = ctx.getSharedPreferences("leafgif", Context.MODE_PRIVATE)
    private val itemsFile = File(ctx.filesDir, "library.json")
    private val backupFile = File(ctx.filesDir, "library.json.bak")
    private val categoriesFile = File(ctx.filesDir, "categories.json")
    private val writer = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "leafgif-store").apply { isDaemon = true } }
    @Volatile private var pendingItems: List<GifItem>? = null
    @Volatile private var pendingCategories: List<GifCategory>? = null
    @Volatile private var writeQueued = false

    private fun parseItems(raw: String): List<GifItem>? = try {
        val a = JSONArray(raw)
        (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val uri = o.optString("uri"); if (uri.isBlank()) return@mapNotNull null
            GifItem(
                id = o.optString("id").ifBlank { uri },
                name = o.optString("name").ifBlank { "GIF sans titre" },
                uri = uri,
                mime = o.optString("mime").ifBlank { "image/gif" },
                categoryId = o.optString("categoryId").ifBlank { null },
                favorite = o.optBoolean("favorite"),
                addedAt = o.optLong("addedAt"),
                manualOrder = o.optInt("manualOrder", i),
                trashed = o.optBoolean("trashed"),
                tags = o.optString("tags"),
                localPath = o.optString("localPath").ifBlank { null },
                note = o.optString("note"),
                sizeBytes = o.optLong("sizeBytes"),
                lastViewedAt = o.optLong("lastViewedAt"),
                viewCount = o.optInt("viewCount"),
                description = o.optString("description"),
                sourceUrl = o.optString("sourceUrl"),
                mediaUrl = o.optString("mediaUrl"),
                board = o.optString("board"),
                source = o.optString("source"),
                kind = o.optString("kind"),
                durationMs = o.optLong("durationMs"),
                width = o.optInt("width"),
                height = o.optInt("height"),
                coverPath = o.optString("coverPath").ifBlank { null },
                coverUrl = o.optString("coverUrl"),
                externalId = o.optString("externalId"),
                author = o.optString("author"),
                license = o.optString("license")
            )
        }
    } catch (_: Exception) { null }

    private fun itemsToJson(items: List<GifItem>): String {
        val a = JSONArray()
        items.forEach { item ->
            a.put(JSONObject()
                .put("id", item.id).put("name", item.name).put("uri", item.uri)
                .put("mime", item.mime).put("categoryId", item.categoryId ?: "")
                .put("favorite", item.favorite).put("addedAt", item.addedAt)
                .put("manualOrder", item.manualOrder).put("trashed", item.trashed)
                .put("tags", item.tags).put("localPath", item.localPath ?: "")
                .put("note", item.note).put("sizeBytes", item.sizeBytes)
                .put("lastViewedAt", item.lastViewedAt).put("viewCount", item.viewCount)
                .put("description", item.description).put("sourceUrl", item.sourceUrl)
                .put("mediaUrl", item.mediaUrl).put("board", item.board)
                .put("source", item.source).put("kind", item.kind)
                .put("durationMs", item.durationMs).put("width", item.width)
                .put("height", item.height).put("coverPath", item.coverPath ?: "")
                .put("coverUrl", item.coverUrl)
                .put("externalId", item.externalId).put("author", item.author)
                .put("license", item.license))
        }
        return a.toString()
    }

    private fun writeAtomically(target: File, content: String, backup: File? = null) {
        try {
            val tmp = File(target.parentFile, target.name + ".tmp")
            tmp.writeText(content)
            if (backup != null && target.exists()) {
                try { target.copyTo(backup, overwrite = true) } catch (_: Exception) {}
            }
            if (!tmp.renameTo(target)) { target.writeText(content); tmp.delete() }
        } catch (_: Exception) { /* l'ancien fichier reste en place */ }
    }

    private fun queueWrite() {
        synchronized(this) {
            if (writeQueued) return
            writeQueued = true
        }
        writer.execute {
            while (true) {
                val items: List<GifItem>?
                val cats: List<GifCategory>?
                synchronized(this) {
                    items = pendingItems; pendingItems = null
                    cats = pendingCategories; pendingCategories = null
                    if (items == null && cats == null) { writeQueued = false; return@execute }
                }
                if (items != null) writeAtomically(itemsFile, itemsToJson(items), backupFile)
                if (cats != null) writeAtomically(categoriesFile, categoriesToJson(cats))
            }
        }
    }

    fun loadItems(): List<GifItem> {
        // 1) fichier principal, 2) copie de secours
        for (file in listOf(itemsFile, backupFile)) {
            if (file.exists()) {
                val parsed = try { parseItems(file.readText()) } catch (_: Exception) { null }
                if (parsed != null) return parsed
            }
        }
        // 3) anciennes préférences 0.2.x (conservées intactes comme repli)
        val v2 = prefs.getString("library_v2", null)
        if (v2 != null) {
            val parsed = parseItems(v2)
            if (parsed != null) { saveItems(parsed); return parsed }
        }
        // 4) Migration 0.1.0 : clé "gifs" = [{name, uri}], conservée intacte.
        val old = prefs.getString("gifs", null) ?: return emptyList()
        val migrated = try {
            val a = JSONArray(old)
            (0 until a.length()).mapNotNull { i ->
                val o = a.optJSONObject(i) ?: return@mapNotNull null
                val uri = o.optString("uri"); if (uri.isBlank()) return@mapNotNull null
                GifItem(id = uri, name = o.optString("name").ifBlank { "GIF sans titre" },
                    uri = uri, addedAt = System.currentTimeMillis() - i, manualOrder = i)
            }
        } catch (_: Exception) { emptyList() }
        if (migrated.isNotEmpty()) saveItems(migrated)
        return migrated
    }

    fun saveItems(items: List<GifItem>) {
        synchronized(this) { pendingItems = items }
        queueWrite()
    }

    private fun categoriesToJson(categories: List<GifCategory>): String {
        val a = JSONArray()
        categories.forEach {
            a.put(JSONObject().put("id", it.id).put("name", it.name).put("colorArgb", it.colorArgb)
                .put("parentId", it.parentId ?: ""))
        }
        return a.toString()
    }

    private fun parseCategories(raw: String): List<GifCategory>? = try {
        val a = JSONArray(raw)
        (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            GifCategory(o.optString("id"), o.optString("name"), o.optInt("colorArgb"),
                o.optString("parentId").ifBlank { null })
        }.filter { it.id.isNotBlank() && it.name.isNotBlank() }
    } catch (_: Exception) { null }

    fun loadCategories(): List<GifCategory> {
        if (categoriesFile.exists()) {
            val parsed = try { parseCategories(categoriesFile.readText()) }
                catch (_: Exception) { null }
            if (parsed != null) return parsed
        }
        val raw = prefs.getString("categories_v2", null)
        if (raw != null) {
            val parsed = parseCategories(raw)
            if (parsed != null) { saveCategories(parsed); return parsed }
        }
        val defaults = listOf(
            GifCategory("reactions", "Réactions", GifPalettes.swatches[0].toArgb()),
            GifCategory("humour", "Humour", GifPalettes.swatches[3].toArgb()),
            GifCategory("animaux", "Animaux", GifPalettes.swatches[2].toArgb()),
            GifCategory("a-envoyer", "À envoyer", GifPalettes.swatches[1].toArgb())
        )
        saveCategories(defaults); return defaults
    }

    fun saveCategories(categories: List<GifCategory>) {
        synchronized(this) { pendingCategories = categories }
        queueWrite()
    }
}

private fun displayNameOf(ctx: Context, uri: Uri): String {
    var name: String? = null
    try {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) name = c.getString(0) }
    } catch (_: Exception) {}
    return cleanDisplayName(name ?: uri.lastPathSegment)
}

private fun shareUriOf(ctx: Context, item: GifItem): Uri {
    val local = item.localPath?.let { File(it) }
    return if (local != null && local.exists()) {
        try { FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", local) }
        catch (_: Exception) { Uri.parse(item.uri) }
    } else Uri.parse(item.uri)
}

/**
 * Adresse à lire/apercevoir dans LeafGIF : fichier local d'abord, sinon
 * URL directe du média distant importé par JSON (jamais la page source,
 * jamais un média Pinterest téléchargé en cachette).
 */
private fun playableUriOf(ctx: Context, item: GifItem): Uri {
    val local = item.localPath?.let { File(it) }
    return if (local != null && local.exists()) shareUriOf(ctx, item)
        else Uri.parse(item.playableUrl)
}

private fun openExternal(ctx: Context, item: GifItem) {
    val url = item.externalUrl
    if (url.isBlank()) return
    try {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Exception) {}
}

private fun shareItem(ctx: Context, item: GifItem) {
    try {
        val intent = if (item.isLink || item.externalUrl.isNotBlank() && item.localPath == null
            && !item.uri.startsWith("content://") && !item.uri.startsWith("file://")) {
            Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, item.name)
                .putExtra(Intent.EXTRA_TEXT,
                    listOf(item.name, item.description, item.externalUrl)
                        .filter { it.isNotBlank() }.joinToString("\n"))
        } else {
            Intent(Intent.ACTION_SEND).setType(item.mime)
                .putExtra(Intent.EXTRA_STREAM, shareUriOf(ctx, item))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(Intent.createChooser(intent, "Partager"))
    } catch (_: Exception) {}
}

/** Durée et dimensions d'une vidéo locale (hors fil d'affichage). */
private fun probeVideo(ctx: Context, item: GifItem): Triple<Long, Int, Int>? = try {
    val r = MediaMetadataRetriever()
    try {
        if (item.isRemoteMedia && item.localPath == null)
            r.setDataSource(item.playableUrl, HashMap<String, String>())
        else r.setDataSource(ctx, playableUriOf(ctx, item))
        val duration = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            ?.toLongOrNull() ?: 0L
        val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
            ?.toIntOrNull() ?: 0
        val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
            ?.toIntOrNull() ?: 0
        if (duration > 0 || w > 0) Triple(duration, w, h) else null
    } finally { try { r.release() } catch (_: Exception) {} }
} catch (_: Exception) { null }

/**
 * Image de couverture extraite proprement depuis le fichier local
 * (première image vidéo ou du GIF), rangée dans LeafGIF.
 * Jamais depuis Pinterest : aucun téléchargement direct.
 */
private suspend fun extractCover(ctx: Context, item: GifItem): String? =
    withContext(Dispatchers.IO) {
        try {
            val bitmap: Bitmap? = when {
                item.isLink -> null
                item.isVideo -> {
                    val r = MediaMetadataRetriever()
                    try {
                        if (item.isRemoteMedia && item.localPath == null)
                            r.setDataSource(item.playableUrl, HashMap<String, String>())
                        else r.setDataSource(ctx, playableUriOf(ctx, item))
                        r.getFrameAtTime(0)
                    } finally { try { r.release() } catch (_: Exception) {} }
                }
                Build.VERSION.SDK_INT >= 28 -> {
                    val source = ImageDecoder.createSource(ctx.contentResolver, playableUriOf(ctx, item))
                    ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                        val scale = maxOf(1, maxOf(info.size.width, info.size.height) / 720)
                        if (scale > 1) decoder.setTargetSampleSize(scale)
                    }
                }
                else -> ctx.contentResolver.openInputStream(playableUriOf(ctx, item))?.use {
                    BitmapFactory.decodeStream(it) }
            }
            if (bitmap == null) null else {
                val dir = File(ctx.filesDir, "covers").apply { mkdirs() }
                val file = File(dir, item.id + ".jpg")
                file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) }
                file.absolutePath
            }
        } catch (_: Exception) { null }
    }

class MainActivity : ComponentActivity() {
    private val incoming = mutableStateOf<Intent?>(null)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        incoming.value = intent
        setContent { LeafGifApp(incoming.value) { incoming.value = null } }
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent); setIntent(intent); incoming.value = intent
    }
}

// ---------- Aperçu animé (décodage échantillonné, hors UI, cache) ----------
private object PreviewCache {
    private val map = object : LinkedHashMap<String, Drawable>(32, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Drawable>) = size > 24
    }
    @Synchronized fun get(key: String): Drawable? = map[key]
    @Synchronized fun put(key: String, value: Drawable) { map[key] = value }
}
private val decodeSemaphore = Semaphore(3)

/**
 * Télécharge un aperçu distant (miniature ou GIF) avec limites strictes :
 * délais, taille maximale, un seul élément fautif n'affecte que lui-même.
 * Jamais utilisé pour Pinterest (aucun média Pinterest téléchargé).
 */
private fun downloadBytes(url: String, maxBytes: Int): ByteArray? = try {
    val conn = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 8_000; readTimeout = 15_000
        instanceFollowRedirects = true
        setRequestProperty("User-Agent", "LeafGIF/0.4.0 (Android)")
    }
    try {
        if (conn.responseCode != 200) null
        else conn.inputStream.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(16_384)
            var total = 0
            while (true) {
                val n = input.read(buf); if (n < 0) break
                total += n; if (total > maxBytes) return null
                out.write(buf, 0, n)
            }
            out.toByteArray().takeIf { it.isNotEmpty() }
        }
    } finally { conn.disconnect() }
} catch (_: Exception) { null }

/** Aperçu distant mis en cache sur le téléphone (miniature/GIF seulement,
 *  jamais la vidéo entière) : la grille reste fluide au second passage. */
private fun cachedRemoteBytes(ctx: Context, url: String, maxBytes: Int): ByteArray? {
    val dir = File(ctx.cacheDir, "previews").apply { mkdirs() }
    val file = File(dir, url.hashCode().toUInt().toString(16) + ".bin")
    if (file.exists() && file.length() in 1..maxBytes.toLong())
        return try { file.readBytes() } catch (_: Exception) { null }
    val bytes = downloadBytes(url, maxBytes) ?: return null
    try { file.writeBytes(bytes) } catch (_: Exception) {}
    return bytes
}

private suspend fun decodePreview(ctx: Context, item: GifItem, maxPx: Int,
                                  animated: Boolean = true): Drawable? =
    decodeSemaphore.withPermit {
        withContext(Dispatchers.IO) {
            try {
                val cover = item.coverPath?.let { File(it) }
                if (cover != null && cover.exists() && (!animated || item.isLink)) {
                    return@withContext BitmapFactory.decodeFile(cover.absolutePath)
                        ?.let { BitmapDrawable(ctx.resources, it) }
                }
                if (item.isLink) return@withContext null // lien classé : pas de téléchargement
                // ---- Média distant importé par JSON (0.3.1) ----
                if (item.isRemoteMedia && item.localPath == null) {
                    // Vidéo : miniature distante si le JSON la donne (rapide),
                    // sinon première image lue en flux depuis l'URL directe.
                    if (item.isVideo || !animated) {
                        if (item.coverUrl.startsWith("http")) {
                            val bytes = cachedRemoteBytes(ctx, item.coverUrl, 3_000_000)
                            val bmp = bytes?.let {
                                BitmapFactory.decodeByteArray(it, 0, it.size) }
                            if (bmp != null)
                                return@withContext BitmapDrawable(ctx.resources, bmp)
                        }
                        if (!item.isVideo) return@withContext null
                        val r = MediaMetadataRetriever()
                        try {
                            r.setDataSource(item.playableUrl, HashMap<String, String>())
                            return@withContext r.getFrameAtTime(0)
                                ?.let { BitmapDrawable(ctx.resources, it) }
                        } finally { try { r.release() } catch (_: Exception) {} }
                    }
                    // GIF distant : téléchargé (limité) puis animé dans la grille.
                    val bytes = cachedRemoteBytes(ctx, item.playableUrl, 12_000_000)
                    if (bytes != null && Build.VERSION.SDK_INT >= 28) {
                        return@withContext ImageDecoder.decodeDrawable(
                            ImageDecoder.createSource(ByteBuffer.wrap(bytes))
                        ) { decoder, info, _ ->
                            val scale = maxOf(1, maxOf(info.size.width, info.size.height) / maxPx)
                            if (scale > 1) decoder.setTargetSampleSize(scale)
                        }
                    }
                    if (bytes != null) {
                        return@withContext BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                            ?.let { BitmapDrawable(ctx.resources, it) }
                    }
                    // Repli miniature si le GIF distant est trop lourd/injoignable.
                    if (item.coverUrl.startsWith("http")) {
                        val thumb = cachedRemoteBytes(ctx, item.coverUrl, 3_000_000)
                        return@withContext thumb?.let {
                            BitmapFactory.decodeByteArray(it, 0, it.size) }
                            ?.let { BitmapDrawable(ctx.resources, it) }
                    }
                    return@withContext null
                }
                val uri = playableUriOf(ctx, item)
                when {
                    item.isVideo -> {
                        val r = MediaMetadataRetriever()
                        try {
                            r.setDataSource(ctx, uri)
                            r.getFrameAtTime(0)?.let { BitmapDrawable(ctx.resources, it) }
                        } finally { try { r.release() } catch (_: Exception) {} }
                    }
                    Build.VERSION.SDK_INT >= 28 -> {
                        val source = ImageDecoder.createSource(ctx.contentResolver, uri)
                        ImageDecoder.decodeDrawable(source) { decoder, info, _ ->
                            val scale = maxOf(1, maxOf(info.size.width, info.size.height) / maxPx)
                            if (scale > 1) decoder.setTargetSampleSize(scale)
                        }
                    }
                    else -> ctx.contentResolver.openInputStream(uri)?.use { input ->
                        BitmapFactory.decodeStream(input)?.let { BitmapDrawable(ctx.resources, it) }
                    }
                }
            } catch (_: Exception) { null } // élément fautif isolé : jamais de crash de la grille
        }
    }

/**
 * Aperçu TOUJOURS ENTIER (0.4.0) : FIT_CENTER, jamais CENTER_CROP.
 * Avant, les miniatures étaient recadrées dans des cadres carrés/1,2 :
 * une vidéo paysage perdait ses côtés, une vidéo portrait perdait le
 * haut et le bas — « vues de moitié quand je scrolle ». Maintenant le
 * média entier tient dans son cadre, avec des bandes neutres si besoin,
 * et ses dimensions réelles sont remontées pour les mémoriser.
 */
@Composable
private fun GifPreview(item: GifItem, modifier: Modifier, animated: Boolean = true,
                       playing: Boolean = true, darkBackground: Boolean = false,
                       onDimensions: ((Int, Int) -> Unit)? = null) {
    val ctx = LocalContext.current
    val cacheKey = item.id + if (animated) "" else "-still"
    var drawable by remember(cacheKey) { mutableStateOf(PreviewCache.get(cacheKey)) }
    LaunchedEffect(cacheKey) {
        if (drawable == null) {
            val decoded = decodePreview(ctx, item, if (animated) 480 else 1080, animated)
            if (decoded != null) { if (animated) PreviewCache.put(cacheKey, decoded); drawable = decoded }
        }
        drawable?.let { d ->
            if (d.intrinsicWidth > 0 && d.intrinsicHeight > 0)
                onDimensions?.invoke(d.intrinsicWidth, d.intrinsicHeight)
        }
    }
    Box(modifier.background(
        if (darkBackground) Color.Black else MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center) {
        val d = drawable
        if (d == null) {
            Column(horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(8.dp)) {
                Text(when {
                    item.isPinterest -> "Pinterest"
                    item.isLink -> "Lien"
                    item.isVideo -> "Vidéo"
                    else -> "GIF"
                }, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                if (item.board.isNotBlank())
                    Text(item.board, style = MaterialTheme.typography.labelSmall,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        } else {
            AndroidView(
                factory = { c -> ImageView(c).apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    adjustViewBounds = false } },
                update = { view ->
                    view.setImageDrawable(d)
                    (d as? AnimatedImageDrawable)?.let {
                        it.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
                        if (animated && playing) it.start() else it.stop()
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

/**
 * Lecteur vidéo ENTIER (0.4.0) : le cadre épouse le vrai rapport
 * largeur/hauteur de la vidéo (connu à l'import ou dès la préparation),
 * centré dans l'espace disponible, portrait comme paysage. La miniature
 * entière s'affiche pendant le chargement, au lieu d'un écran noir.
 */
@Composable
private fun VideoPlayer(item: GifItem, playing: Boolean, speed: Float, modifier: Modifier,
                        onDimensions: ((Int, Int, Long) -> Unit)? = null) {
    val ctx = LocalContext.current
    var viewRef by remember(item.id) { mutableStateOf<VideoView?>(null) }
    var error by remember(item.id) { mutableStateOf(false) }
    var prepared by remember(item.id) { mutableStateOf(false) }
    var videoRatio by remember(item.id) { mutableFloatStateOf(mediaAspect(item)) }
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val ratio = videoRatio.coerceIn(0.4f, 2.6f)
        val frameW = minOf(maxWidth, maxHeight * ratio)
        val frameH = frameW / ratio
        Box(Modifier.size(frameW, frameH), contentAlignment = Alignment.Center) {
            if (!prepared && !error)
                GifPreview(item, Modifier.fillMaxSize(), animated = false,
                    darkBackground = true)
            AndroidView(
                factory = { c ->
                    VideoView(c).also { vv ->
                        viewRef = vv
                        vv.setVideoURI(playableUriOf(ctx, item))
                        vv.setOnPreparedListener { mp ->
                            prepared = true
                            if (mp.videoWidth > 0 && mp.videoHeight > 0) {
                                videoRatio = mp.videoWidth.toFloat() / mp.videoHeight
                                onDimensions?.invoke(mp.videoWidth, mp.videoHeight,
                                    mp.duration.toLong())
                            }
                            mp.isLooping = true
                            try { mp.playbackParams = mp.playbackParams.setSpeed(speed) } catch (_: Exception) {}
                            if (playing) vv.start()
                        }
                        vv.setOnErrorListener { _, _, _ -> error = true; true }
                    }
                },
                update = { vv ->
                    if (playing && prepared && !vv.isPlaying && !error) vv.start()
                    if (!playing && vv.isPlaying) vv.pause()
                },
                modifier = Modifier.fillMaxSize()
            )
        }
        if (error) Column(horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Lecture impossible pour cette vidéo.", color = Color.White,
                fontWeight = FontWeight.Bold)
            Text(if (item.isRemoteMedia)
                "Vérifie ta connexion Internet, puis rouvre la vidéo. " +
                "Elle reste classée dans ta bibliothèque."
                else "Le fichier local semble illisible.",
                color = Color.LightGray)
            if (item.externalUrl.isNotBlank()) Button(onClick = { openExternal(ctx, item) }) {
                Text("Ouvrir la page source") }
        }
    }
    LaunchedEffect(speed) {
        try { viewRef?.let { if (it.isPlaying) { it.pause(); it.start() } } } catch (_: Exception) {}
    }
}


/**
 * Carte du flux vertical (0.4.0) : le média entier, au vrai rapport
 * largeur/hauteur, jamais coupé ni déformé, hauteur bornée pour que la
 * carte tienne dans l'écran en défilant. Appui long = sélection.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FluxCard(item: GifItem, categoryName: String?, selected: Boolean,
                     calmMode: Boolean, manualSort: Boolean,
                     onOpen: () -> Unit, onLongPress: () -> Unit,
                     onFavorite: () -> Unit, onRange: () -> Unit,
                     onOptions: () -> Unit, onMove: (Int) -> Unit,
                     onDimensions: (Int, Int) -> Unit) {
    val ctx = LocalContext.current
    Card(Modifier.fillMaxWidth().combinedClickable(
        onClick = onOpen, onLongClick = onLongPress)) {
        BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            val ratio = mediaAspect(item)
            val frameW = minOf(maxWidth, 460.dp * ratio)
            GifPreview(item, Modifier.size(frameW, frameW / ratio),
                animated = !calmMode, onDimensions = onDimensions)
            if (selected) Text("✓ Sélectionné", Modifier.align(Alignment.TopStart)
                .padding(8.dp).background(Color.Black.copy(alpha = 0.55f))
                .padding(horizontal = 8.dp, vertical = 4.dp),
                color = Color.White, fontWeight = FontWeight.Bold)
        }
        Row(Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(item.name, style = MaterialTheme.typography.titleMedium,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                val meta = listOfNotNull(categoryName,
                    item.board.ifBlank { null },
                    if (item.durationMs > 0) formatDuration(item.durationMs) else null,
                    if (item.width > 0 && item.height > 0)
                        "${item.width}×${item.height}" else null)
                    .joinToString(" • ")
                if (meta.isNotBlank()) Text(meta,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            TextButton(onClick = onFavorite) { Text(if (item.favorite) "★" else "☆") }
            if (manualSort) {
                TextButton(onClick = { onMove(-1) }) { Text("↑") }
                TextButton(onClick = { onMove(1) }) { Text("↓") }
            }
            TextButton(onClick = onRange) { Text("Ranger") }
            TextButton(onClick = onOptions) { Text("Options") }
        }
        if (item.description.isNotBlank())
            Text(item.description,
                Modifier.padding(horizontal = 10.dp, vertical = 2.dp),
                style = MaterialTheme.typography.bodySmall,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (item.isLink) TextButton(
            onClick = { openExternal(ctx, item) },
            Modifier.padding(horizontal = 4.dp)) {
            Text(if (item.isPinterest) "Ouvrir dans Pinterest" else "Ouvrir le lien") }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun LeafGifApp(incomingIntent: Intent?, onIncomingConsumed: () -> Unit) {
    val ctx = LocalContext.current
    val store = remember { LibraryStore(ctx) }
    val colourStore = remember { GifThemeStore(ctx) }
    val itemsState = remember { mutableStateOf(store.loadItems()) }
    val categoriesState = remember { mutableStateOf(store.loadCategories()) }
    val colourState = remember { mutableStateOf(colourStore.load()) }
    var tab by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var scope by remember { mutableStateOf<String?>(null) }
    var sort by remember { mutableStateOf(
        SortMode.entries.firstOrNull {
            it.name == ctx.getSharedPreferences("leafgif_ui", Context.MODE_PRIVATE)
                .getString("sortMode", null) } ?: SortMode.MANUAL) }
    var randomSeed by remember { mutableLongStateOf(
        ctx.getSharedPreferences("leafgif_ui", Context.MODE_PRIVATE)
            .getLong("randomSeed", 42L)) }
    var rangeIds by remember { mutableStateOf<Set<String>?>(null) }
    var status by remember { mutableStateOf("Ta bibliothèque de GIF et mèmes vidéo, triée comme tu veux.") }
    var viewer by remember { mutableStateOf<GifItem?>(null) }
    var optionsFor by remember { mutableStateOf<GifItem?>(null) }
    var editingCategory by remember { mutableStateOf<GifCategory?>(null) }
    var newCategory by remember { mutableStateOf(false) }
    val uiPrefs = remember { ctx.getSharedPreferences("leafgif_ui", Context.MODE_PRIVATE) }
    var densityDp by remember { mutableIntStateOf(uiPrefs.getInt("densityDp", 140)) }
    var fontScale by remember { mutableFloatStateOf(uiPrefs.getFloat("fontScale", 1f)) }
    var calmMode by remember { mutableStateOf(uiPrefs.getBoolean("calmMode", false)) }
    var welcomeText by remember { mutableStateOf(
        uiPrefs.getString("welcomeText", "Ta bibliothèque de GIF et mèmes vidéo, triée comme tu veux.") ?: "") }
    var selection by remember { mutableStateOf<Set<String>>(emptySet()) }
    var lastTrashed by remember { mutableStateOf<List<String>>(emptyList()) }
    // 0.3.0 : Pinterest, filtres avancés, grandes quantités
    var typeFilter by remember { mutableStateOf(TypeFilter.ALL) }
    var boardFilter by remember { mutableStateOf<String?>(null) }
    var tagFilter by remember { mutableStateOf<String?>(null) }
    var sizeFilter by remember { mutableStateOf(SizeFilter.ALL) }
    var durationFilter by remember { mutableStateOf(DurationFilter.ALL) }
    var viewMode by remember { mutableStateOf(
        uiPrefs.getString("viewMode", null)
            ?: if (uiPrefs.getBoolean("fluxMode", false)) "flux" else "grille") }
    var showAddLink by remember { mutableStateOf(false) }
    var showFilters by remember { mutableStateOf(false) }
    var importReport by remember { mutableStateOf<ImportReport?>(null) }
    var fluxItems by remember { mutableStateOf<List<GifItem>>(emptyList()) }
    var fluxStart by remember { mutableIntStateOf(0) }
    var slideshow by remember { mutableStateOf(false) }
    var slideshowDelay by remember { mutableIntStateOf(uiPrefs.getInt("slideshowDelay", 5)) }
    var displayLimit by remember { mutableIntStateOf(120) }
    val searchIndex = remember(itemsState.value) { buildSearchIndex(itemsState.value) }
    val scope2 = androidx.compose.runtime.rememberCoroutineScope()

    LaunchedEffect(query, scope, sort, typeFilter, boardFilter, tagFilter,
        sizeFilter, durationFilter) { displayLimit = 120 }

    fun persistItems(list: List<GifItem>) { itemsState.value = list; store.saveItems(list) }
    fun persistCategories(list: List<GifCategory>) { categoriesState.value = list; store.saveCategories(list) }
    fun updateItem(updated: GifItem) =
        persistItems(itemsState.value.map { if (it.id == updated.id) updated else it })

    /** Mémorise les dimensions réelles vues à l'affichage (une seule fois),
     *  pour que les cadres épousent ensuite le vrai format du média. */
    fun rememberDimensions(id: String, width: Int, height: Int, durationMs: Long = 0L) {
        if (width <= 0 || height <= 0) return
        val stored = itemsState.value.firstOrNull { it.id == id } ?: return
        if (stored.width > 0 && stored.height > 0 &&
            (durationMs <= 0 || stored.durationMs > 0)) return
        persistItems(itemsState.value.map { item ->
            if (item.id != id) item else item.copy(
                width = if (item.width > 0) item.width else width,
                height = if (item.height > 0) item.height else height,
                durationMs = if (item.durationMs > 0) item.durationMs else durationMs)
        })
    }

    fun addImported(uri: Uri, copyInside: Boolean) {
        try {
            if (!copyInside) try {
                ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) {}
            val mime = ctx.contentResolver.getType(uri) ?: "image/gif"
            var sizeBytes = 0L
            try {
                ctx.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
                    ?.use { c -> if (c.moveToFirst() && !c.isNull(0)) sizeBytes = c.getLong(0) }
            } catch (_: Exception) {}
            var finalUri = uri.toString(); var localPath: String? = null
            if (copyInside) {
                val ext = when { mime.contains("mp4") -> "mp4"; mime.contains("webm") -> "webm"
                    mime.contains("webp") -> "webp"; else -> "gif" }
                val dir = File(ctx.filesDir, "imports").apply { mkdirs() }
                val file = File(dir, "${System.currentTimeMillis()}-${UUID.randomUUID()}.$ext")
                ctx.contentResolver.openInputStream(uri)?.use { input ->
                    file.outputStream().use { input.copyTo(it) }
                } ?: throw IllegalStateException("fichier illisible")
                localPath = file.absolutePath; finalUri = Uri.fromFile(file).toString()
            }
            if (itemsState.value.any { it.uri == finalUri && !it.trashed }) {
                status = "Déjà dans ta bibliothèque."; return
            }
            val item = GifItem(
                id = UUID.randomUUID().toString(),
                name = displayNameOf(ctx, uri), uri = finalUri, mime = mime,
                addedAt = System.currentTimeMillis(),
                manualOrder = (itemsState.value.maxOfOrNull { it.manualOrder } ?: -1) + 1,
                localPath = localPath,
                sizeBytes = if (localPath != null) File(localPath).length() else sizeBytes,
                source = "share",
                kind = if (mime.startsWith("video/")) "video" else "gif"
            )
            persistItems(listOf(item) + itemsState.value)
            status = "« ${item.name} » ajouté à ta bibliothèque."
        } catch (_: Exception) { status = "Impossible d'importer ce fichier." }
    }

    fun ensureCategory(name: String): String? {
        if (name.isBlank()) return null
        val existing = categoriesState.value.firstOrNull { it.name.equals(name, true) }
        if (existing != null) return existing.id
        val color = GifPalettes.swatches[
            (categoriesState.value.size) % GifPalettes.swatches.size].toArgb()
        val created = GifCategory(UUID.randomUUID().toString(), name, color)
        persistCategories(categoriesState.value + created)
        return created.id
    }

    /** Classe un lien (Pinterest ou autre) sans rien télécharger. */
    fun addLinkItem(url: String, title: String?, categoryName: String? = null,
                    description: String = "", board: String = "") {
        val clean = url.trim()
        if (clean.isBlank()) return
        if (itemsState.value.any { !it.trashed &&
                (it.uri == clean || it.sourceUrl == clean) }) {
            status = "Ce lien est déjà dans ta bibliothèque."; return
        }
        val kind = kindForUrl(clean)
        val pinterest = isPinterestUrl(clean)
        val catName = categoryName?.ifBlank { null } ?: suggestedCategoryForUrl(clean)
        val item = GifItem(
            id = UUID.randomUUID().toString(),
            name = title?.ifBlank { null } ?: when {
                pinterest && kind == "video" -> "Vidéo Pinterest"
                pinterest && kind == "gif" -> "GIF Pinterest"
                pinterest -> "Lien Pinterest"
                kind == "video" -> "Vidéo partagée"
                kind == "gif" -> "GIF partagé"
                else -> "Lien partagé"
            },
            uri = clean,
            mime = when (kind) { "video" -> "video/mp4"; "gif" -> "image/gif"
                else -> "application/x-leaf-link" },
            categoryId = ensureCategory(catName),
            addedAt = System.currentTimeMillis(),
            manualOrder = (itemsState.value.maxOfOrNull { it.manualOrder } ?: -1) + 1,
            description = description, sourceUrl = clean, board = board,
            source = if (pinterest) "pinterest" else "share", kind = kind
        )
        persistItems(listOf(item) + itemsState.value)
        status = if (pinterest)
            "Lien Pinterest classé dans « $catName ». Touche-le pour l'ouvrir dans Pinterest."
        else "Lien classé dans « $catName »."
    }

    // Partage entrant depuis une autre application (ACTION_SEND / SEND_MULTIPLE)
    LaunchedEffect(incomingIntent) {
        val intent = incomingIntent ?: return@LaunchedEffect
        when (intent.action) {
            Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> {
                @Suppress("DEPRECATION")
                val uris: List<Uri> = when (intent.action) {
                    Intent.ACTION_SEND ->
                        listOfNotNull(intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
                    else -> intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
                        ?: emptyList()
                }
                uris.forEach { addImported(it, copyInside = true) }
                // Partage de lien/texte (Pinterest et autres) : classé, jamais téléchargé.
                val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
                val sharedSubject = intent.getStringExtra(Intent.EXTRA_SUBJECT)
                val urls = extractUrls(sharedText) + extractUrls(sharedSubject)
                urls.distinct().forEach { url ->
                    addLinkItem(url, titleFromSharedText(sharedSubject, sharedText))
                }
                if (uris.isNotEmpty() || urls.isNotEmpty()) tab = 0
            }
            Intent.ACTION_VIEW -> {
                intent.dataString?.let { url ->
                    if (url.startsWith("http")) { addLinkItem(url, null); tab = 0 }
                }
            }
        }
        onIncomingConsumed()
    }

    // Durées/dimensions des vidéos locales, en arrière-plan, par petits lots.
    val probedIds = remember { mutableStateOf<Set<String>>(emptySet()) }
    LaunchedEffect(itemsState.value) {
        val missing = itemsState.value.filter {
            it.isVideo && !it.isLink &&
                (it.durationMs <= 0 || it.width <= 0 || it.height <= 0) &&
                it.id !in probedIds.value
        }.take(60)
        if (missing.isEmpty()) return@LaunchedEffect
        probedIds.value = probedIds.value + missing.map { it.id }
        val results = withContext(Dispatchers.IO) {
            missing.mapNotNull { item -> probeVideo(ctx, item)?.let { item.id to it } }
        }
        if (results.isNotEmpty()) {
            val byId = results.toMap()
            persistItems(itemsState.value.map { item ->
                byId[item.id]?.let { (d, w, h) -> item.copy(
                    durationMs = if (item.durationMs > 0) item.durationMs else d,
                    width = if (item.width > 0) item.width else w,
                    height = if (item.height > 0) item.height else h) } ?: item
            })
        }
    }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        uris.forEach { addImported(it, copyInside = false) }
    }
    var pendingExport by remember { mutableStateOf<String?>(null) }
    val exporter = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val content = pendingExport; pendingExport = null
        if (uri != null && content != null) try {
            ctx.contentResolver.openOutputStream(uri)?.use { it.write(content.toByteArray()) }
            status = "Export enregistré."
        } catch (_: Exception) { status = "Export impossible." }
    }
    // Import JSON : organisation LeafGIF, fichier d'échange commun
    // (leaf-pinterest-exchange) ou export LeafPinterestRecovery tolérant.
    // Traitement en arrière-plan pour les très grands fichiers.
    fun importJsonText(text: String) {
        status = "Import en cours…"
        scope2.launch {
            try {
                val root = withContext(Dispatchers.IO) { JSONObject(text) }
                val format = root.optString("format")
                val isExchange = format == "leaf-pinterest-exchange" ||
                    root.has("pins") || root.optString("app") == "LeafPinterestRecovery"
                if (isExchange || (root.has("items") && root.optString("app") != "LeafGIF")) {
                    val arr = root.optJSONArray("items") ?: root.optJSONArray("pins")
                        ?: JSONArray()
                    val exchange = withContext(Dispatchers.IO) {
                        (0 until arr.length()).mapNotNull { i ->
                            val o = arr.optJSONObject(i) ?: return@mapNotNull null
                            fun pick(vararg keys: String): String {
                                for (k in keys) {
                                    val v = o.optString(k)
                                    if (v.isNotBlank()) return v
                                }
                                return ""
                            }
                            val tagsArray = o.optJSONArray("tags")
                            val tagsText = if (tagsArray != null)
                                (0 until tagsArray.length())
                                    .map { tagsArray.optString(it) }
                                    .filter { it.isNotBlank() }.joinToString(", ")
                                else pick("tags", "tag", "keywords")
                            ExchangeItem(
                                type = pick("type", "mediaType", "kind"),
                                title = pick("title", "name"),
                                description = pick("description", "desc", "note"),
                                category = pick("category", "categoryName"),
                                board = pick("board", "boardName", "collection"),
                                sourceUrl = pick("sourceUrl", "url", "link", "pinUrl"),
                                mediaUrl = pick("mediaUrl", "videoUrl", "gifUrl", "media"),
                                tags = tagsText,
                                coverUrl = pick("coverUrl", "thumbnailUrl",
                                    "thumbnail", "cover", "posterUrl"),
                                id = pick("id", "externalId"),
                                width = o.optInt("width"),
                                height = o.optInt("height"),
                                durationMs = o.optLong("durationMs").takeIf { it > 0 }
                                    ?: (o.optDouble("durationSec", 0.0) * 1000).toLong(),
                                sizeBytes = o.optLong("sizeBytes"),
                                author = pick("author", "auteur"),
                                license = pick("license", "licence")
                            )
                        }
                    }
                    val (added, report) = exchangeToGifItems(
                        exchange, itemsState.value,
                        categoryIdFor = { name -> ensureCategory(name) },
                        now = System.currentTimeMillis(),
                        newId = { UUID.randomUUID().toString() })
                    // Réimport sans doublons : les déjà présents sont enrichis
                    // (dimensions/durée/auteur/licence) sans toucher au rangement.
                    val updates = exchangeMetadataUpdates(itemsState.value, exchange)
                    if (added.isNotEmpty() || updates.isNotEmpty()) {
                        val byId = updates.associateBy { it.id }
                        persistItems(added + itemsState.value.map { byId[it.id] ?: it })
                    }
                    importReport = report
                    status = report.summaryFr()
                } else {
                    // Organisation LeafGIF (format historique, inchangé)
                    val cats = root.optJSONArray("categories") ?: JSONArray()
                    val mergedCats = categoriesState.value.toMutableList()
                    val idByName = mergedCats.associate { it.name.lowercase() to it.id }
                        .toMutableMap()
                    for (i in 0 until cats.length()) {
                        val o = cats.optJSONObject(i) ?: continue
                        val name = o.optString("name"); if (name.isBlank()) continue
                        if (name.lowercase() !in idByName) {
                            val cat = GifCategory(UUID.randomUUID().toString(), name,
                                o.optInt("colorArgb"))
                            mergedCats.add(cat); idByName[name.lowercase()] = cat.id
                        }
                    }
                    val withParents = mergedCats.map { cat ->
                        val parentName = (0 until cats.length())
                            .mapNotNull { cats.optJSONObject(it) }
                            .firstOrNull { it.optString("name").equals(cat.name, true) }
                            ?.optString("parentName")?.lowercase()
                        if (parentName.isNullOrBlank()) cat
                        else cat.copy(parentId = idByName[parentName]?.takeIf { it != cat.id })
                    }
                    persistCategories(withParents)
                    val arr = root.optJSONArray("items") ?: JSONArray()
                    var added = 0
                    val merged = itemsState.value.toMutableList()
                    val knownUris = merged.map { it.uri }.toMutableSet()
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val itemUri = o.optString("uri"); if (itemUri.isBlank()) continue
                        if (itemUri in knownUris) continue
                        knownUris.add(itemUri)
                        merged.add(GifItem(
                            id = UUID.randomUUID().toString(),
                            name = o.optString("name").ifBlank { "GIF sans titre" },
                            uri = itemUri, mime = o.optString("mime").ifBlank { "image/gif" },
                            categoryId = idByName[o.optString("categoryName").lowercase()],
                            favorite = o.optBoolean("favorite"),
                            addedAt = o.optLong("addedAt", System.currentTimeMillis()),
                            manualOrder = merged.size, tags = o.optString("tags"),
                            note = o.optString("note"), sizeBytes = o.optLong("sizeBytes"),
                            viewCount = o.optInt("viewCount"),
                            description = o.optString("description"),
                            sourceUrl = o.optString("sourceUrl"),
                            mediaUrl = o.optString("mediaUrl"),
                            board = o.optString("board"),
                            source = o.optString("source"), kind = o.optString("kind"),
                            durationMs = o.optLong("durationMs"),
                            width = o.optInt("width"), height = o.optInt("height"),
                            coverUrl = o.optString("coverUrl"),
                            externalId = o.optString("externalId"),
                            author = o.optString("author"),
                            license = o.optString("license")))
                        added++
                    }
                    persistItems(merged)
                    status = "Organisation importée : $added élément(s) ajouté(s), aucun doublon."
                }
            } catch (_: Exception) { status = "Import impossible : fichier illisible." }
        }
    }

    val importer = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope2.launch {
            val text = withContext(Dispatchers.IO) {
                try {
                    ctx.contentResolver.openInputStream(uri)?.bufferedReader()?.readText()
                } catch (_: Exception) { null }
            }
            if (text.isNullOrBlank()) status = "Import impossible : fichier illisible."
            else importJsonText(text)
        }
    }

    fun exportOrganisation() {
        val catName = categoriesState.value.associate { it.id to it.name }
        scope2.launch {
            pendingExport = withContext(Dispatchers.IO) {
                val root = JSONObject().put("app", "LeafGIF").put("version", 3)
                val cats = JSONArray()
                categoriesState.value.forEach {
                    cats.put(JSONObject().put("name", it.name).put("colorArgb", it.colorArgb)
                        .put("parentName", categoriesState.value
                            .firstOrNull { p -> p.id == it.parentId }?.name ?: ""))
                }
                val arr = JSONArray()
                itemsState.value.filter { !it.trashed }.forEach { item ->
                    arr.put(JSONObject().put("name", item.name).put("uri", item.uri)
                        .put("mime", item.mime).put("categoryName", catName[item.categoryId] ?: "")
                        .put("favorite", item.favorite).put("addedAt", item.addedAt)
                        .put("tags", item.tags).put("note", item.note)
                        .put("sizeBytes", item.sizeBytes).put("viewCount", item.viewCount)
                        .put("description", item.description)
                        .put("sourceUrl", item.sourceUrl).put("mediaUrl", item.mediaUrl)
                        .put("board", item.board).put("source", item.source)
                        .put("kind", item.kind).put("durationMs", item.durationMs)
                        .put("width", item.width).put("height", item.height)
                        .put("coverUrl", item.coverUrl)
                        .put("externalId", item.externalId)
                        .put("author", item.author).put("license", item.license))
                }
                root.put("categories", cats).put("items", arr).toString(2)
            }
            exporter.launch("leafgif-organisation.json")
        }
    }

    /** Export au format d'échange commun, lisible par LeafMeme et
     *  LeafPinterestRecovery : vidéos, GIF et liens classés. */
    fun exportExchange() {
        val catName = categoriesState.value.associate { it.id to it.name }
        scope2.launch {
            pendingExport = withContext(Dispatchers.IO) {
                val arr = JSONArray()
                toExchangeItems(itemsState.value, catName).forEach { e ->
                    arr.put(JSONObject().put("type", e.type).put("title", e.title)
                        .put("description", e.description).put("category", e.category)
                        .put("board", e.board).put("sourceUrl", e.sourceUrl)
                        .put("mediaUrl", e.mediaUrl).put("tags", e.tags)
                        .put("coverUrl", e.coverUrl).put("id", e.id)
                        .put("width", e.width).put("height", e.height)
                        .put("durationMs", e.durationMs)
                        .put("sizeBytes", e.sizeBytes)
                        .put("author", e.author).put("license", e.license))
                }
                JSONObject().put("format", "leaf-pinterest-exchange").put("version", 1)
                    .put("items", arr).toString(2)
            }
            exporter.launch("leaf-pinterest-exchange.json")
        }
    }

    val baseDensity = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides
        Density(baseDensity.density, baseDensity.fontScale * fontScale)) {
    MaterialTheme(colorScheme = leafGifColorScheme(colourState.value)) {
        Scaffold(
            topBar = { CenterAlignedTopAppBar(title = { Text("LeafGIF", fontWeight = FontWeight.Bold) }) },
            bottomBar = {
                NavigationBar {
                    NavigationBarItem(tab == 0, { tab = 0 }, { Text("▦") }, label = { Text("Bibliothèque") })
                    NavigationBarItem(tab == 1, { tab = 1 }, { Text("◈") }, label = { Text("Catégories") })
                    NavigationBarItem(tab == 2, { tab = 2 }, { Text("⚙") }, label = { Text("Réglages") })
                }
            }
        ) { pad ->
            Column(Modifier.fillMaxSize().padding(pad)) {
                when (tab) {
                    0 -> {
                        val childIds = categoriesState.value
                            .filter { it.parentId == scope }.map { it.id }.toSet()
                        val categoryNames = categoriesState.value.associate { it.id to it.name }
                        val visible = remember(itemsState.value, query, scope, sort,
                            typeFilter, boardFilter, tagFilter, sizeFilter, durationFilter,
                            categoriesState.value, randomSeed) {
                            filterAndSort(itemsState.value, query, scope,
                                if (scope == "recent") SortMode.MOST_VIEWED else sort,
                                childIds, typeFilter, boardFilter, tagFilter,
                                sizeFilter, durationFilter, searchIndex,
                                categoryNames, randomSeed) }
                        val paged = visible.take(displayLimit)
                        val stats = libraryStats(itemsState.value)
                        val duplicateIds = remember(itemsState.value) {
                            findDuplicateIds(itemsState.value) }
                        Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("${stats.videos + stats.gifs} vidéos/GIF • ${stats.links} liens" +
                                " • ${categoriesState.value.size} catégories • " +
                                "${stats.boards} tableaux • ${formatBytes(stats.totalBytes)}" +
                                if (visible.size != stats.total)
                                    " — ${visible.size} résultat(s)" else "",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Bold)
                            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(),
                                label = { Text("Rechercher un GIF, un mot, une étiquette") },
                                singleLine = true)
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                item { FilterChip(scope == null, { scope = null }, { Text("Tous") }) }
                                item { FilterChip(scope == "fav", { scope = "fav" }, { Text("★ Favoris") }) }
                                item { FilterChip(scope == "recent", { scope = "recent" }, { Text("Récents") }) }
                                items(categoriesState.value, key = { it.id }) { cat ->
                                    FilterChip(scope == cat.id, { scope = cat.id }, {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Box(Modifier.size(10.dp).clip(CircleShape)
                                                .background(Color(cat.colorArgb)))
                                            Spacer(Modifier.width(6.dp)); Text((if (cat.parentId != null) "↳ " else "") + cat.name)
                                        }
                                    })
                                }
                                item { FilterChip(scope == "trash", { scope = "trash" }, { Text("Corbeille") }) }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Button(onClick = {
                                    picker.launch(arrayOf("image/gif", "image/webp", "video/mp4", "video/webm"))
                                }, Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 6.dp)) {
                                    Text("Importer", maxLines = 1) }
                                OutlinedButton(onClick = { showAddLink = true },
                                    Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 6.dp)) {
                                    Text("Lien Pinterest", maxLines = 1) }
                                OutlinedButton(onClick = {
                                    importer.launch(arrayOf("application/json", "text/plain"))
                                }, Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 6.dp)) {
                                    Text("JSON", maxLines = 1) }
                                var sortMenu by remember { mutableStateOf(false) }
                                Box {
                                    OutlinedButton(onClick = { sortMenu = true },
                                        contentPadding = PaddingValues(horizontal = 8.dp)) {
                                        Text("Trier : ${sort.label}", maxLines = 1) }
                                    DropdownMenu(sortMenu, { sortMenu = false }) {
                                        SortMode.entries.forEach { mode ->
                                            DropdownMenuItem({ Text(
                                                (if (mode == sort) "✓ " else "") + mode.label) },
                                                { sort = mode; sortMenu = false
                                                  uiPrefs.edit()
                                                      .putString("sortMode", mode.name).apply()
                                                  if (mode == SortMode.RANDOM) {
                                                      randomSeed = System.currentTimeMillis()
                                                      uiPrefs.edit()
                                                          .putLong("randomSeed", randomSeed)
                                                          .apply()
                                                  } })
                                        }
                                    }
                                }
                                if (sort == SortMode.RANDOM) OutlinedButton(onClick = {
                                    randomSeed = System.currentTimeMillis()
                                    uiPrefs.edit().putLong("randomSeed", randomSeed).apply()
                                }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                                    Text("Mélanger", maxLines = 1) }
                            }
                            // Filtres avancés repliés par défaut : à l'ouverture,
                            // toute la bibliothèque se voit immédiatement.
                            if (showFilters) {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(TypeFilter.entries.toList(), key = { it.name }) { tf ->
                                    FilterChip(typeFilter == tf, { typeFilter = tf },
                                        { Text(tf.label) })
                                }
                            }
                            val boards = remember(itemsState.value) { allBoards(itemsState.value) }
                            if (boards.isNotEmpty()) LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                item { FilterChip(boardFilter == null,
                                    { boardFilter = null }, { Text("Tous tableaux") }) }
                                items(boards, key = { it }) { board ->
                                    FilterChip(boardFilter == board,
                                        { boardFilter = if (boardFilter == board) null else board },
                                        { Text("Tableau : $board") })
                                }
                            }
                            val tags = remember(itemsState.value) { allTags(itemsState.value) }
                            if (tags.isNotEmpty()) LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                item { FilterChip(tagFilter == null,
                                    { tagFilter = null }, { Text("Toutes étiquettes") }) }
                                items(tags.take(60), key = { it }) { tag ->
                                    FilterChip(tagFilter == tag,
                                        { tagFilter = if (tagFilter == tag) null else tag },
                                        { Text("#$tag") })
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                var sizeMenu by remember { mutableStateOf(false) }
                                Box(Modifier.weight(1f)) {
                                    OutlinedButton(onClick = { sizeMenu = true },
                                        Modifier.fillMaxWidth()) {
                                        Text(sizeFilter.label, maxLines = 1) }
                                    DropdownMenu(sizeMenu, { sizeMenu = false }) {
                                        SizeFilter.entries.forEach { f ->
                                            DropdownMenuItem({ Text(f.label) },
                                                { sizeFilter = f; sizeMenu = false })
                                        }
                                    }
                                }
                                var durationMenu by remember { mutableStateOf(false) }
                                Box(Modifier.weight(1f)) {
                                    OutlinedButton(onClick = { durationMenu = true },
                                        Modifier.fillMaxWidth()) {
                                        Text(durationFilter.label, maxLines = 1) }
                                    DropdownMenu(durationMenu, { durationMenu = false }) {
                                        DurationFilter.entries.forEach { f ->
                                            DropdownMenuItem({ Text(f.label) },
                                                { durationFilter = f; durationMenu = false })
                                        }
                                    }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = {
                                    visible.randomOrNull()?.let { viewer = it }
                                        ?: run { status = "Rien à tirer au hasard ici." }
                                }, Modifier.weight(1f)) { Text("Aléatoire") }
                                OutlinedButton(onClick = {
                                    if (visible.isEmpty()) status = "Rien à faire défiler ici."
                                    else { fluxItems = visible.shuffled(); fluxStart = 0
                                        slideshow = false }
                                }, Modifier.weight(1f)) { Text("Flux aléatoire") }
                            }
                            }
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                item { FilterChip(showFilters, { showFilters = !showFilters },
                                    { Text(if (showFilters) "Masquer les filtres"
                                        else "Filtres") }) }
                                items(listOf("grille" to "Grille", "mosaique" to "Mosaïque",
                                    "flux" to "Flux"), key = { it.first }) { (mode, label) ->
                                    FilterChip(viewMode == mode, {
                                        viewMode = mode
                                        uiPrefs.edit().putString("viewMode", mode).apply()
                                    }, { Text(label) })
                                }
                                item { Button(onClick = {
                                    if (visible.isEmpty()) status = "Rien à faire défiler ici."
                                    else { fluxItems = visible; fluxStart = 0; slideshow = false }
                                }, contentPadding = PaddingValues(horizontal = 10.dp)) {
                                    Text("Plein écran", maxLines = 1) } }
                                item { OutlinedButton(onClick = {
                                    if (visible.isEmpty()) status = "Rien pour le diaporama."
                                    else { fluxItems = visible; fluxStart = 0; slideshow = true }
                                }, contentPadding = PaddingValues(horizontal = 10.dp)) {
                                    Text("Diaporama", maxLines = 1) } }
                                item { OutlinedButton(onClick = {
                                    selection = visible.map { it.id }.toSet()
                                    status = "${visible.size} élément(s) sélectionné(s) : " +
                                        "touche « Ranger… » pour les classer en lot."
                                }, contentPadding = PaddingValues(horizontal = 10.dp)) {
                                    Text("Tout sélectionner", maxLines = 1) } }
                            }
                            if (selection.isNotEmpty()) {
                                Text("${selection.size} sélectionné(s) — appui long pour " +
                                    "sélectionner, touche pour cocher/décocher.",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Bold)
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    item { Button(onClick = { rangeIds = selection },
                                        contentPadding = PaddingValues(horizontal = 12.dp)) {
                                        Text("Ranger…", maxLines = 1) } }
                                    item { OutlinedButton(onClick = {
                                        persistItems(itemsState.value.map {
                                            if (it.id in selection) it.copy(favorite = true) else it })
                                        selection = emptySet(); status = "Mis en favoris."
                                    }) { Text("Favoris", maxLines = 1) } }
                                    item { OutlinedButton(onClick = {
                                        lastTrashed = selection.toList()
                                        persistItems(itemsState.value.map {
                                            if (it.id in selection) it.copy(trashed = true) else it })
                                        selection = emptySet(); status = "Mis à la corbeille."
                                    }) { Text("Corbeille", maxLines = 1) } }
                                    item { OutlinedButton(onClick = { selection = emptySet() }) {
                                        Text("Annuler sélection", maxLines = 1) } }
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(status, style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.weight(1f))
                                if (visible.size > displayLimit) TextButton(onClick = {
                                    displayLimit += 120 }) {
                                    Text("Afficher plus (${paged.size}/${visible.size})") }
                                if (lastTrashed.isNotEmpty()) TextButton(onClick = {
                                    persistItems(itemsState.value.map {
                                        if (it.id in lastTrashed) it.copy(trashed = false) else it })
                                    lastTrashed = emptyList(); status = "Suppression annulée."
                                }) { Text("Annuler") }
                            }
                        }
                        if (visible.isEmpty()) {
                            Box(Modifier.fillMaxSize().padding(24.dp), Alignment.Center) {
                                Text("Rien ici pour l'instant.\nImporte des GIF/vidéos du téléphone, partage vers LeafGIF depuis Pinterest ou une autre application, colle un lien, ou importe un JSON : tout apparaîtra ici, dans la bibliothèque.",
                                    style = MaterialTheme.typography.bodyLarge)
                            }
                        } else if (viewMode == "flux") {
                            // Tri par catégories/tableaux : en-têtes de sections.
                            val grouped = if (sort == SortMode.CATEGORY ||
                                sort == SortMode.BOARD)
                                paged.groupBy { groupLabelFor(it, sort, categoryNames) ?: "" }
                                else mapOf("" to paged)
                            LazyColumn(contentPadding = PaddingValues(12.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.fillMaxSize()) {
                                grouped.forEach { (label, groupItems) ->
                                    if (label.isNotBlank()) item(key = "head-$label") {
                                        Text("$label — ${groupItems.size}",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(top = 6.dp))
                                    }
                                    items(groupItems, key = { it.id }) { item ->
                                        FluxCard(item,
                                            categoryName = categoryNames[item.categoryId],
                                            selected = item.id in selection,
                                            calmMode = calmMode,
                                            manualSort = sort == SortMode.MANUAL,
                                            onOpen = {
                                                if (selection.isNotEmpty())
                                                    selection = if (item.id in selection)
                                                        selection - item.id
                                                        else selection + item.id
                                                else viewer = item },
                                            onLongPress = { selection = selection + item.id },
                                            onFavorite = {
                                                updateItem(item.copy(
                                                    favorite = !item.favorite)) },
                                            onRange = { rangeIds = setOf(item.id) },
                                            onOptions = { optionsFor = item },
                                            onMove = { dir ->
                                                persistItems(moveInVisibleOrder(
                                                    itemsState.value,
                                                    visible.map { it.id }, item.id, dir))
                                                status = "Ordre personnel mis à jour." },
                                            onDimensions = { w, h ->
                                                rememberDimensions(item.id, w, h) })
                                    }
                                }
                            }
                        } else if (viewMode == "mosaique") {
                            LazyVerticalStaggeredGrid(
                                columns = StaggeredGridCells.Adaptive(densityDp.dp),
                                contentPadding = PaddingValues(12.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalItemSpacing = 10.dp,
                                modifier = Modifier.fillMaxSize()
                            ) {
                                staggeredItems(paged, key = { it.id }) { item ->
                                    Card(Modifier.combinedClickable(
                                        onClick = {
                                            if (selection.isNotEmpty())
                                                selection = if (item.id in selection)
                                                    selection - item.id else selection + item.id
                                            else viewer = item },
                                        onLongClick = { selection = selection + item.id })) {
                                        Box {
                                            GifPreview(item,
                                                Modifier.fillMaxWidth()
                                                    .aspectRatio(mediaAspect(item)),
                                                animated = !calmMode,
                                                onDimensions = { w, h ->
                                                    rememberDimensions(item.id, w, h) })
                                            if (item.id in selection)
                                                Text("✓ Sélectionné", Modifier.padding(6.dp),
                                                    color = MaterialTheme.colorScheme.primary,
                                                    fontWeight = FontWeight.Bold)
                                        }
                                        Column(Modifier.padding(8.dp)) {
                                            Text(item.name, maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                                style = MaterialTheme.typography.titleSmall)
                                            Text(listOf(
                                                if (item.isPinterest) "Pinterest"
                                                else item.effectiveKind.uppercase(),
                                                item.board,
                                                if (item.durationMs > 0)
                                                    formatDuration(item.durationMs) else "")
                                                .filter { it.isNotBlank() }.joinToString(" • "),
                                                style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                }
                            }
                        } else {
                            LazyVerticalGrid(
                                columns = GridCells.Adaptive(densityDp.dp),
                                contentPadding = PaddingValues(12.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.fillMaxSize()
                            ) {
                                items(paged, key = { it.id }) { item ->
                                    val cat = categoriesState.value.firstOrNull { it.id == item.categoryId }
                                    Card(Modifier.combinedClickable(
                                        onClick = {
                                            if (selection.isNotEmpty())
                                                selection = if (item.id in selection)
                                                    selection - item.id else selection + item.id
                                            else viewer = item
                                        },
                                        onLongClick = { selection = selection + item.id })) {
                                        Box {
                                            GifPreview(item,
                                                Modifier.fillMaxWidth().aspectRatio(1.25f),
                                                animated = !calmMode,
                                                onDimensions = { w, h ->
                                                    rememberDimensions(item.id, w, h) })
                                            if (item.id in selection)
                                                Text("✓ Sélectionné", Modifier.padding(6.dp),
                                                    color = MaterialTheme.colorScheme.primary,
                                                    fontWeight = FontWeight.Bold)
                                            else if (item.id in duplicateIds)
                                                Text("Doublon ?", Modifier.padding(6.dp),
                                                    color = MaterialTheme.colorScheme.error,
                                                    fontWeight = FontWeight.Bold)
                                        }
                                        Column(Modifier.padding(8.dp)) {
                                            Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                                style = MaterialTheme.typography.titleSmall)
                                            Text(listOf(
                                                if (item.isPinterest) "Pinterest"
                                                else when (item.effectiveKind) {
                                                    "video" -> "Vidéo"; "link" -> "Lien"
                                                    else -> "GIF" },
                                                item.board,
                                                if (item.durationMs > 0)
                                                    formatDuration(item.durationMs) else "")
                                                .filter { it.isNotBlank() }.joinToString(" • "),
                                                style = MaterialTheme.typography.labelSmall,
                                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                if (cat != null) {
                                                    Box(Modifier.size(8.dp).clip(CircleShape)
                                                        .background(Color(cat.colorArgb)))
                                                    Spacer(Modifier.width(4.dp))
                                                    Text(cat.name, style = MaterialTheme.typography.labelSmall,
                                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                                        modifier = Modifier.weight(1f))
                                                } else Spacer(Modifier.weight(1f))
                                                TextButton(onClick = {
                                                    updateItem(item.copy(favorite = !item.favorite))
                                                }) { Text(if (item.favorite) "★" else "☆") }
                                                TextButton(onClick = {
                                                    rangeIds = setOf(item.id)
                                                }) { Text("Ranger") }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    1 -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                        .padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Mes catégories", style = MaterialTheme.typography.headlineSmall)
                        Text("Chaque catégorie a sa couleur. Ranger un GIF ne déplace jamais le fichier d'origine.")
                        Button(onClick = { newCategory = true }, Modifier.fillMaxWidth()) {
                            Text("Créer une catégorie")
                        }
                        val boards = remember(itemsState.value) { allBoards(itemsState.value) }
                        if (boards.isNotEmpty()) {
                            Text("Mes tableaux Pinterest / collections",
                                style = MaterialTheme.typography.titleMedium)
                            boards.forEach { board ->
                                val count = itemsState.value.count {
                                    !it.trashed && it.board.equals(board, true) }
                                ElevatedCard(Modifier.fillMaxWidth()) {
                                    Row(Modifier.padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically) {
                                        Column(Modifier.weight(1f)) {
                                            Text(board,
                                                style = MaterialTheme.typography.titleMedium)
                                            Text("$count élément(s)",
                                                style = MaterialTheme.typography.bodySmall)
                                        }
                                        TextButton(onClick = {
                                            boardFilter = board; scope = null; tab = 0
                                        }) { Text("Voir") }
                                        TextButton(onClick = {
                                            val list = itemsState.value.filter {
                                                !it.trashed && it.board.equals(board, true) }
                                            if (list.isNotEmpty()) {
                                                fluxItems = list; fluxStart = 0
                                                slideshow = false }
                                        }) { Text("Flux") }
                                    }
                                }
                            }
                            HorizontalDivider()
                        }
                        categoriesState.value.forEach { cat ->
                            val count = itemsState.value.count { it.categoryId == cat.id && !it.trashed }
                            ElevatedCard(Modifier.fillMaxWidth()) {
                                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(22.dp).clip(CircleShape).background(Color(cat.colorArgb)))
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text((if (cat.parentId != null) "↳ " else "") + cat.name,
                                            style = MaterialTheme.typography.titleMedium)
                                        Text("$count élément(s)", style = MaterialTheme.typography.bodySmall)
                                    }
                                    TextButton(onClick = { scope = cat.id; tab = 0 }) { Text("Voir") }
                                    TextButton(onClick = { editingCategory = cat }) { Text("Modifier") }
                                }
                            }
                        }
                    }
                    else -> SettingsTab(
                        stats = libraryStats(itemsState.value),
                        densityDp = densityDp,
                        onDensity = { densityDp = it; uiPrefs.edit().putInt("densityDp", it).apply() },
                        fontScale = fontScale,
                        onFontScale = { fontScale = it; uiPrefs.edit().putFloat("fontScale", it).apply() },
                        calmMode = calmMode,
                        onCalmMode = { calmMode = it; uiPrefs.edit().putBoolean("calmMode", it).apply() },
                        welcomeText = welcomeText,
                        onWelcomeText = { welcomeText = it; uiPrefs.edit().putString("welcomeText", it).apply() },
                        colour = colourState.value,
                        onColour = { colourState.value = it; colourStore.save(it) },
                        onExportOrg = { exportOrganisation() },
                        onImportOrg = { importer.launch(arrayOf("application/json", "text/plain")) },
                        onAddLink = { showAddLink = true },
                        onExportExchange = { exportExchange() },
                        slideshowDelay = slideshowDelay,
                        onSlideshowDelay = { slideshowDelay = it
                            uiPrefs.edit().putInt("slideshowDelay", it).apply() }
                    )
                }
            }
        }

        LaunchedEffect(viewer?.id) {
            val current = viewer ?: return@LaunchedEffect
            val stored = itemsState.value.firstOrNull { it.id == current.id }
            if (stored != null && System.currentTimeMillis() - stored.lastViewedAt > 2000) {
                val updated = stored.copy(lastViewedAt = System.currentTimeMillis(),
                    viewCount = stored.viewCount + 1)
                persistItems(itemsState.value.map { if (it.id == updated.id) updated else it })
            }
        }
        viewer?.let { item ->
            ViewerDialog(item, categoriesState.value.firstOrNull { it.id == item.categoryId },
                onClose = { viewer = null },
                onFavorite = { val u = item.copy(favorite = !item.favorite); updateItem(u); viewer = u },
                onOptions = { optionsFor = item },
                onRange = { rangeIds = setOf(item.id) },
                onDimensions = { w, h, d -> rememberDimensions(item.id, w, h, d) })
        }
        rangeIds?.let { ids ->
            val singleItem = if (ids.size == 1)
                itemsState.value.firstOrNull { it.id in ids } else null
            RangeDialog(count = ids.size, categories = categoriesState.value,
                boards = allBoards(itemsState.value),
                initialCategoryId = singleItem?.categoryId,
                initialBoard = singleItem?.board ?: "",
                single = singleItem != null,
                onClose = { rangeIds = null },
                onApply = { changeCat, catId, changeBoard, board, newCatName ->
                    val finalCatId = if (newCatName.isNotBlank())
                        ensureCategory(newCatName) else catId
                    persistItems(assignSelection(itemsState.value, ids,
                        changeCat, finalCatId, changeBoard, board))
                    val catLabel = categoriesState.value
                        .firstOrNull { it.id == finalCatId }?.name ?: newCatName
                    status = when {
                        changeCat && catLabel.isNotBlank() ->
                            "${ids.size} élément(s) rangé(s) dans « $catLabel »."
                        changeBoard && board.isNotBlank() ->
                            "${ids.size} élément(s) rangé(s) dans le tableau « $board »."
                        else -> "${ids.size} élément(s) rangé(s)."
                    }
                    rangeIds = null
                    if (selection == ids) selection = emptySet()
                    // Le plein écran et le lecteur reflètent le nouveau rangement.
                    fluxItems = fluxItems.map { old ->
                        itemsState.value.firstOrNull { it.id == old.id } ?: old }
                })
        }
        optionsFor?.let { item ->
            ItemOptionsDialog(
                item = item, categories = categoriesState.value,
                boards = allBoards(itemsState.value),
                onCreateCategory = { name -> ensureCategory(name) },
                onMoveEdge = { first ->
                    val orderedIds = itemsState.value.filter { !it.trashed }
                        .sortedWith(compareBy({ it.manualOrder }, { -it.addedAt }))
                        .map { it.id }
                    persistItems(moveToVisibleEdge(itemsState.value, orderedIds,
                        item.id, first))
                    optionsFor = null
                    status = if (first) "Mis en premier de ton ordre."
                        else "Mis en dernier de ton ordre."
                },
                onClose = { optionsFor = null },
                onUpdate = { updateItem(it); optionsFor = null; if (viewer?.id == it.id) viewer = it },
                onMove = { dir -> persistItems(moveInManualOrder(itemsState.value, item.id, dir)); optionsFor = null },
                onPermanentDelete = {
                    persistItems(itemsState.value.filterNot { it.id == item.id })
                    optionsFor = null; if (viewer?.id == item.id) viewer = null
                    status = "Retiré de LeafGIF. Le fichier d'origine n'a pas été touché."
                }
            )
        }
        if (newCategory) CategoryDialog(null, onClose = { newCategory = false },
            parents = categoriesState.value) { name, color, parentId ->
            persistCategories(categoriesState.value +
                GifCategory(UUID.randomUUID().toString(), name, color.toArgb(), parentId))
            newCategory = false
        }
        if (showAddLink) AddLinkDialog(
            categories = categoriesState.value,
            onClose = { showAddLink = false },
            onAdd = { url, title, categoryName, description, board ->
                addLinkItem(url, title.ifBlank { null }, categoryName, description, board)
                showAddLink = false; tab = 0
            })
        importReport?.let { report ->
            AlertDialog(onDismissRequest = { importReport = null },
                title = { Text("Compte rendu d'import") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(report.summaryFr())
                        if (report.skippedImages.isNotEmpty()) {
                            Text("Images à importer dans LeafMeme :",
                                fontWeight = FontWeight.Bold)
                            report.skippedImages.take(50).forEach { Text("• $it") }
                            if (report.skippedImages.size > 50)
                                Text("… et ${report.skippedImages.size - 50} autre(s).")
                        }
                    }
                },
                confirmButton = {
                    Button(onClick = { importReport = null }) { Text("Compris") } })
        }
        if (fluxItems.isNotEmpty()) {
            FluxPagerDialog(
                items = fluxItems, startPage = fluxStart, slideshow = slideshow,
                slideshowDelaySec = slideshowDelay, calmMode = calmMode,
                categories = categoriesState.value,
                onClose = { fluxItems = emptyList(); slideshow = false },
                onFavorite = { item ->
                    val updated = itemsState.value.firstOrNull { it.id == item.id }
                        ?.copy(favorite = !item.favorite)
                    if (updated != null) {
                        updateItem(updated)
                        fluxItems = fluxItems.map {
                            if (it.id == updated.id) updated else it }
                    }
                },
                onOptions = { optionsFor = it },
                onRange = { rangeIds = setOf(it.id) },
                onDimensions = { item, w, h, d -> rememberDimensions(item.id, w, h, d) },
                onViewed = { item ->
                    val stored = itemsState.value.firstOrNull { it.id == item.id }
                    if (stored != null &&
                        System.currentTimeMillis() - stored.lastViewedAt > 2000) {
                        persistItems(itemsState.value.map {
                            if (it.id == stored.id) it.copy(
                                lastViewedAt = System.currentTimeMillis(),
                                viewCount = it.viewCount + 1) else it })
                    }
                })
        }
        editingCategory?.let { cat ->
            CategoryDialog(cat, onClose = { editingCategory = null },
                onDelete = {
                    persistItems(itemsState.value.map {
                        if (it.categoryId == cat.id) it.copy(categoryId = null) else it })
                    persistCategories(categoriesState.value.filterNot { it.id == cat.id })
                    if (scope == cat.id) scope = null
                    editingCategory = null
                }, parents = categoriesState.value) { name, color, parentId ->
                persistCategories(categoriesState.value.map {
                    if (it.id == cat.id) it.copy(name = name, colorArgb = color.toArgb(),
                        parentId = parentId) else it })
                editingCategory = null
            }
        }
    }
    }
}


/**
 * Ranger une vidéo ou toute une sélection (0.4.0) : catégorie existante,
 * nouvelle catégorie, sans catégorie, et/ou tableau existant ou nouveau.
 * « Garder » = ne pas toucher à ce classement-là. Tout est enregistré
 * immédiatement et survit à la fermeture (stockage atomique existant).
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun RangeDialog(count: Int, categories: List<GifCategory>,
                        boards: List<String>, initialCategoryId: String?,
                        initialBoard: String, single: Boolean,
                        onClose: () -> Unit,
                        onApply: (Boolean, String?, Boolean, String, String) -> Unit) {
    // "__keep__" = garder, "__none__" = sans catégorie, sinon id de catégorie
    var catChoice by remember {
        mutableStateOf(if (single) (initialCategoryId ?: "__none__") else "__keep__") }
    var newCategory by remember { mutableStateOf("") }
    // "__keep__" = garder, "" = sans tableau, sinon nom du tableau
    var boardChoice by remember {
        mutableStateOf(if (single) initialBoard else "__keep__") }
    var newBoard by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = onClose,
        title = { Text(if (count == 1) "Ranger cette vidéo"
            else "Ranger $count éléments") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Catégorie", style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!single) FilterChip(catChoice == "__keep__" && newCategory.isBlank(),
                        { catChoice = "__keep__"; newCategory = "" },
                        { Text("Garder les catégories") })
                    FilterChip(catChoice == "__none__" && newCategory.isBlank(),
                        { catChoice = "__none__"; newCategory = "" },
                        { Text("Sans catégorie") })
                    categories.forEach { cat ->
                        FilterChip(catChoice == cat.id && newCategory.isBlank(),
                            { catChoice = cat.id; newCategory = "" },
                            { Text((if (cat.parentId != null) "↳ " else "") + cat.name) })
                    }
                }
                OutlinedTextField(newCategory, { newCategory = it },
                    Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("…ou nouvelle catégorie") })
                Text("Tableau / collection", style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!single) FilterChip(boardChoice == "__keep__" && newBoard.isBlank(),
                        { boardChoice = "__keep__"; newBoard = "" },
                        { Text("Garder les tableaux") })
                    FilterChip(boardChoice.isEmpty() && newBoard.isBlank(),
                        { boardChoice = ""; newBoard = "" },
                        { Text("Sans tableau") })
                    boards.forEach { board ->
                        FilterChip(boardChoice == board && newBoard.isBlank(),
                            { boardChoice = board; newBoard = "" },
                            { Text(board) })
                    }
                }
                OutlinedTextField(newBoard, { newBoard = it },
                    Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("…ou nouveau tableau") })
                Text("Ranger ne déplace jamais le fichier d'origine et ne touche " +
                    "ni aux favoris, ni aux notes, ni à ton ordre personnel.",
                    style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            Button(onClick = {
                val changeCat = newCategory.isNotBlank() || catChoice != "__keep__"
                val catId = when {
                    newCategory.isNotBlank() -> null // créée par l'appelant
                    catChoice == "__none__" -> null
                    else -> catChoice
                }
                val changeBoard = newBoard.isNotBlank() || boardChoice != "__keep__"
                val board = if (newBoard.isNotBlank()) newBoard.trim() else boardChoice
                onApply(changeCat, catId, changeBoard, board, newCategory.trim())
            }) { Text("Ranger") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Annuler") } })
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun AddLinkDialog(categories: List<GifCategory>, onClose: () -> Unit,
                          onAdd: (String, String, String?, String, String) -> Unit) {
    val ctx = LocalContext.current
    var url by remember { mutableStateOf("") }
    var title by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var board by remember { mutableStateOf("") }
    var categoryName by remember { mutableStateOf<String?>(null) } // null = automatique
    val urls = extractUrls(url)
    val firstUrl = urls.firstOrNull() ?: url.trim()
    AlertDialog(onDismissRequest = onClose,
        title = { Text("Ajouter un lien Pinterest") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Colle un lien Pinterest (ou un autre lien vidéo/GIF). " +
                    "LeafGIF le classe sans rien télécharger : l'épingle se rouvre " +
                    "dans Pinterest au toucher. Aucun scraping, aucun contournement.")
                OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth(),
                    label = { Text("Lien Pinterest") }, singleLine = false, minLines = 2)
                OutlinedButton(onClick = {
                    val clipboard = ctx.getSystemService(Context.CLIPBOARD_SERVICE)
                        as ClipboardManager
                    val pasted = clipboard.primaryClip?.takeIf { it.itemCount > 0 }
                        ?.getItemAt(0)?.coerceToText(ctx)?.toString() ?: ""
                    if (pasted.isNotBlank()) url = pasted
                }, Modifier.fillMaxWidth()) { Text("Coller depuis le presse-papiers") }
                if (firstUrl.startsWith("http")) {
                    Text("Classement automatique : ${suggestedCategoryForUrl(firstUrl)}" +
                        if (isPinterestUrl(firstUrl)) " (lien Pinterest reconnu)" else "",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Bold)
                }
                OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(),
                    label = { Text("Titre (facultatif, sinon libellé générique)") },
                    singleLine = true)
                OutlinedTextField(description, { description = it }, Modifier.fillMaxWidth(),
                    label = { Text("Description (facultative)") }, minLines = 2)
                OutlinedTextField(board, { board = it }, Modifier.fillMaxWidth(),
                    label = { Text("Tableau / collection (facultatif)") }, singleLine = true)
                Text("Catégorie", style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(categoryName == null, { categoryName = null },
                        { Text("Automatique") })
                    categories.forEach { cat ->
                        FilterChip(categoryName == cat.name,
                            { categoryName = cat.name }, { Text(cat.name) })
                    }
                }
                Text("Astuce : dans Pinterest, « Partager » puis « LeafGIF » classe " +
                    "l'épingle directement, avec son titre quand Pinterest le donne.",
                    style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            Button(onClick = {
                urls.ifEmpty { listOf(firstUrl) }.forEach {
                    onAdd(it, title, categoryName, description, board) }
            }, enabled = firstUrl.startsWith("http")) { Text("Classer le lien") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Annuler") } })
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun FluxPagerDialog(items: List<GifItem>, startPage: Int, slideshow: Boolean,
                            slideshowDelaySec: Int, calmMode: Boolean,
                            categories: List<GifCategory>, onClose: () -> Unit,
                            onFavorite: (GifItem) -> Unit,
                            onOptions: (GifItem) -> Unit,
                            onRange: (GifItem) -> Unit,
                            onDimensions: (GifItem, Int, Int, Long) -> Unit,
                            onViewed: (GifItem) -> Unit) {
    val ctx = LocalContext.current
    val pagerState = rememberPagerState(initialPage = startPage.coerceIn(0, items.lastIndex),
        pageCount = { items.size })
    var playing by remember { mutableStateOf(true) }
    var autoAdvance by remember { mutableStateOf(slideshow) }
    LaunchedEffect(pagerState.currentPage) {
        items.getOrNull(pagerState.currentPage)?.let { onViewed(it) }
    }
    LaunchedEffect(autoAdvance, pagerState.currentPage) {
        if (autoAdvance && items.size > 1) {
            delay(slideshowDelaySec.coerceIn(2, 30) * 1000L)
            val next = (pagerState.currentPage + 1) % items.size
            pagerState.animateScrollToPage(next)
        }
    }
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = Color.Black) {
            Box(Modifier.fillMaxSize()) {
                VerticalPager(state = pagerState, modifier = Modifier.fillMaxSize(),
                    beyondViewportPageCount = 0) { page ->
                    val item = items[page]
                    val isCurrent = page == pagerState.currentPage
                    // Marges haute/basse : la vidéo entière reste visible,
                    // jamais cachée sous le compteur ni sous le panneau infos.
                    Box(Modifier.fillMaxSize()
                        .padding(top = 52.dp, bottom = 196.dp)
                        .clickable { playing = !playing }, Alignment.Center) {
                        when {
                            item.isLink -> Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.padding(24.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                GifPreview(item, Modifier.fillMaxWidth().aspectRatio(1.2f),
                                    animated = false)
                                Text(item.name, color = Color.White,
                                    style = MaterialTheme.typography.headlineSmall)
                                if (item.description.isNotBlank())
                                    Text(item.description, color = Color.LightGray)
                                Button(onClick = { openExternal(ctx, item) }) {
                                    Text(if (item.isPinterest) "Ouvrir dans Pinterest"
                                        else "Ouvrir le lien") }
                                Text("Lien classé dans LeafGIF. Le média n'est pas " +
                                    "téléchargé : il se regarde dans Pinterest.",
                                    color = Color.Gray,
                                    style = MaterialTheme.typography.bodySmall)
                            }
                            item.isVideo -> if (isCurrent)
                                VideoPlayer(item, playing, 1f, Modifier.fillMaxSize(),
                                    onDimensions = { w, h, d ->
                                        onDimensions(item, w, h, d) })
                            else GifPreview(item, Modifier.fillMaxSize(),
                                animated = false, darkBackground = true,
                                onDimensions = { w, h -> onDimensions(item, w, h, 0L) })
                            else -> GifPreview(item, Modifier.fillMaxSize(),
                                animated = !calmMode, playing = playing && isCurrent,
                                darkBackground = true,
                                onDimensions = { w, h -> onDimensions(item, w, h, 0L) })
                        }
                    }
                }
                // Barre haute : compteur honnête + fermeture
                Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("${pagerState.currentPage + 1} / ${items.size}" +
                        if (autoAdvance) " • diaporama ${slideshowDelaySec} s" else "",
                        color = Color.White, fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f))
                    TextButton(onClick = { autoAdvance = !autoAdvance }) {
                        Text(if (autoAdvance) "Arrêter le diaporama" else "Diaporama",
                            color = Color.White) }
                    TextButton(onClick = onClose) { Text("Fermer", color = Color.White) }
                }
                // Infos + actions de l'élément courant
                val current = items.getOrNull(pagerState.currentPage)
                if (current != null) {
                    val cat = categories.firstOrNull { it.id == current.categoryId }
                    Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.55f)).padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(current.name, color = Color.White,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        val meta = listOfNotNull(cat?.name, current.board.ifBlank { null },
                            if (current.isPinterest) "Pinterest" else null,
                            if (current.durationMs > 0) formatDuration(current.durationMs)
                            else null).joinToString(" • ")
                        if (meta.isNotBlank()) Text(meta, color = Color.LightGray,
                            style = MaterialTheme.typography.bodySmall)
                        if (current.description.isNotBlank())
                            Text(current.description, color = Color.LightGray,
                                maxLines = 3, overflow = TextOverflow.Ellipsis)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { playing = !playing },
                                Modifier.weight(1f)) {
                                Text(if (playing) "Pause" else "Lecture") }
                            OutlinedButton(onClick = { onFavorite(current) },
                                Modifier.weight(1f)) {
                                Text(if (current.favorite) "★ Favori" else "☆ Favori",
                                    color = Color.White) }
                            OutlinedButton(onClick = { onRange(current) },
                                Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 4.dp)) {
                                Text("Ranger", color = Color.White, maxLines = 1) }
                            OutlinedButton(onClick = { shareItem(ctx, current) },
                                Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 4.dp)) {
                                Text("Partager", color = Color.White, maxLines = 1) }
                            OutlinedButton(onClick = { onOptions(current) },
                                Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 4.dp)) {
                                Text("Options", color = Color.White, maxLines = 1) }
                        }
                        Text("Glisse vers le haut ou le bas pour défiler, " +
                            "touche l'image pour pause/lecture.",
                            color = Color.Gray, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ViewerDialog(item: GifItem, category: GifCategory?, onClose: () -> Unit,
                         onFavorite: () -> Unit, onOptions: () -> Unit,
                         onRange: () -> Unit,
                         onDimensions: (Int, Int, Long) -> Unit) {
    val ctx = LocalContext.current
    var playing by remember(item.id) { mutableStateOf(true) }
    var speed by remember(item.id) { mutableFloatStateOf(1f) }
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = Color.Black) {
            Column(Modifier.fillMaxSize().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(item.name, color = Color.White, style = MaterialTheme.typography.titleLarge,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (category != null) Text(category.name, color = Color(category.colorArgb))
                    }
                    TextButton(onClick = onClose) { Text("Fermer", color = Color.White) }
                }
                if (item.board.isNotBlank() || item.description.isNotBlank()) {
                    Text(listOf(item.board, item.description)
                        .filter { it.isNotBlank() }.joinToString(" — "),
                        color = Color.LightGray, maxLines = 3,
                        overflow = TextOverflow.Ellipsis)
                }
                Box(Modifier.weight(1f).fillMaxWidth().clickable { playing = !playing },
                    Alignment.Center) {
                    when {
                        item.isLink -> Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.padding(24.dp)) {
                            GifPreview(item, Modifier.fillMaxWidth().aspectRatio(1.2f),
                                animated = false)
                            Button(onClick = { openExternal(ctx, item) }) {
                                Text(if (item.isPinterest) "Ouvrir dans Pinterest"
                                    else "Ouvrir le lien") }
                            Text("Lien classé dans LeafGIF, sans téléchargement du média.",
                                color = Color.Gray,
                                style = MaterialTheme.typography.bodySmall)
                        }
                        item.isVideo -> VideoPlayer(item, playing, speed,
                            Modifier.fillMaxSize(), onDimensions = onDimensions)
                        else -> GifPreview(item, Modifier.fillMaxSize(),
                            animated = true, playing = playing, darkBackground = true,
                            onDimensions = { w, h -> onDimensions(w, h, 0L) })
                    }
                }
                Text(if (playing) "Lecture en boucle — touche l'image pour mettre en pause."
                     else "En pause — touche l'image pour relancer.", color = Color.LightGray)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { playing = !playing }, Modifier.weight(1f)) {
                        Text(if (playing) "Pause" else "Lecture")
                    }
                    if (item.isVideo) listOf(0.5f, 1f, 1.5f, 2f).forEach { s ->
                        FilterChip(speed == s, { speed = s }, { Text("${s}×") })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { shareItem(ctx, item) }, Modifier.weight(1f)) {
                        Text("Partager") }
                    OutlinedButton(onClick = onFavorite, Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 4.dp)) {
                        Text(if (item.favorite) "★ Favori" else "☆ Favori", maxLines = 1)
                    }
                    OutlinedButton(onClick = onRange, Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 4.dp)) {
                        Text("Ranger", maxLines = 1) }
                    OutlinedButton(onClick = onOptions, Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 4.dp)) {
                        Text("Options", maxLines = 1) }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun ItemOptionsDialog(item: GifItem, categories: List<GifCategory>, onClose: () -> Unit,
                              boards: List<String> = emptyList(),
                              onCreateCategory: (String) -> String? = { null },
                              onMoveEdge: (Boolean) -> Unit = {},
                              onUpdate: (GifItem) -> Unit, onMove: (Int) -> Unit,
                              onPermanentDelete: () -> Unit) {
    val ctx = LocalContext.current
    var name by remember(item.id) { mutableStateOf(item.name) }
    var tags by remember(item.id) { mutableStateOf(item.tags) }
    var note by remember(item.id) { mutableStateOf(item.note) }
    var description by remember(item.id) { mutableStateOf(item.description) }
    var board by remember(item.id) { mutableStateOf(item.board) }
    val optionsScope = androidx.compose.runtime.rememberCoroutineScope()
    var coverStatus by remember(item.id) { mutableStateOf(
        if (item.coverPath != null) "Image de couverture déjà extraite." else "") }
    var confirmDelete by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest = onClose,
        title = { Text("Options") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Nom") }, singleLine = true)
                OutlinedTextField(tags, { tags = it },
                    label = { Text("Étiquettes, séparées par des virgules") }, singleLine = true)
                OutlinedTextField(note, { note = it },
                    label = { Text("Ma note sur ce GIF") }, minLines = 2)
                OutlinedTextField(description, { description = it },
                    label = { Text("Description (donnée par la source ou par toi)") },
                    minLines = 2)
                OutlinedTextField(board, { board = it },
                    label = { Text("Tableau / collection Pinterest") }, singleLine = true)
                if (item.externalUrl.isNotBlank()) {
                    Text("Source : ${item.externalUrl}",
                        style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = { openExternal(ctx, item) },
                        Modifier.fillMaxWidth()) {
                        Text(if (item.isPinterest) "Ouvrir dans Pinterest"
                            else "Ouvrir le lien") }
                }
                if (!item.isLink) {
                    OutlinedButton(onClick = {
                        coverStatus = "Extraction de la couverture…"
                        optionsScope.launch {
                            val path = extractCover(ctx, item)
                            if (path != null) {
                                onUpdate(item.copy(coverPath = path,
                                    name = name.ifBlank { item.name }, tags = tags,
                                    note = note, description = description, board = board))
                            } else coverStatus =
                                "Couverture impossible pour ce fichier."
                        }
                    }, Modifier.fillMaxWidth()) {
                        Text("Extraire une image de couverture") }
                    if (coverStatus.isNotBlank())
                        Text(coverStatus, style = MaterialTheme.typography.bodySmall)
                }
                if (item.author.isNotBlank() || item.license.isNotBlank())
                    Text("Auteur : ${item.author.ifBlank { "inconnu" }}" +
                        if (item.license.isNotBlank()) " • Licence : ${item.license}" else "",
                        style = MaterialTheme.typography.bodySmall)
                Text("Informations : ${item.mime} • ${formatBytes(item.sizeBytes)} • " +
                    (if (item.width > 0 && item.height > 0)
                        "${item.width}×${item.height} • " else "") +
                    "${formatDuration(item.durationMs)} • " +
                    "regardé ${item.viewCount} fois • ajouté le " +
                    java.text.SimpleDateFormat("dd/MM/yyyy", java.util.Locale.FRANCE)
                        .format(java.util.Date(item.addedAt)) +
                    ". Renommer ici ne touche jamais le fichier d'origine.",
                    style = MaterialTheme.typography.bodySmall)
                Text("Catégorie", style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(item.categoryId == null,
                        { onUpdate(item.copy(name = name.ifBlank { item.name }, tags = tags, note = note, description = description, board = board, categoryId = null)) },
                        { Text("Sans catégorie") })
                    categories.forEach { cat ->
                        FilterChip(item.categoryId == cat.id,
                            { onUpdate(item.copy(name = name.ifBlank { item.name }, tags = tags, note = note, description = description, board = board, categoryId = cat.id)) },
                            { Text(cat.name) })
                    }
                }
                var newCategoryName by remember(item.id) { mutableStateOf("") }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(newCategoryName, { newCategoryName = it },
                        Modifier.weight(1f), singleLine = true,
                        label = { Text("Nouvelle catégorie") })
                    Button(onClick = {
                        val createdId = onCreateCategory(newCategoryName.trim())
                        if (createdId != null) onUpdate(item.copy(
                            name = name.ifBlank { item.name }, tags = tags, note = note,
                            description = description, board = board,
                            categoryId = createdId))
                    }, enabled = newCategoryName.isNotBlank()) { Text("Créer et ranger") }
                }
                if (boards.isNotEmpty()) {
                    Text("Tableau / collection (touche pour choisir, puis Enregistrer)",
                        style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(board.isBlank(), { board = "" },
                            { Text("Sans tableau") })
                        boards.forEach { b ->
                            FilterChip(board == b, { board = b }, { Text(b) })
                        }
                    }
                }
                Text("Mon ordre personnel", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { onMove(-1) }, Modifier.weight(1f)) { Text("↑ Monter") }
                    OutlinedButton(onClick = { onMove(1) }, Modifier.weight(1f)) { Text("↓ Descendre") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { onMoveEdge(true) },
                        Modifier.weight(1f)) { Text("Mettre en premier") }
                    OutlinedButton(onClick = { onMoveEdge(false) },
                        Modifier.weight(1f)) { Text("Mettre en dernier") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        try {
                            ctx.startActivity(Intent(Intent.ACTION_VIEW)
                                .setDataAndType(shareUriOf(ctx, item), item.mime)
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                        } catch (_: Exception) {}
                    }, Modifier.weight(1f)) { Text("Ouvrir ailleurs") }
                    OutlinedButton(onClick = {
                        val clipboard = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newUri(ctx.contentResolver, item.name, shareUriOf(ctx, item)))
                        copied = true
                    }, Modifier.weight(1f)) { Text(if (copied) "Copié ✓" else "Copier") }
                }
                if (!item.trashed) {
                    OutlinedButton(onClick = { onUpdate(item.copy(trashed = true)) },
                        Modifier.fillMaxWidth()) { Text("Mettre à la corbeille") }
                } else {
                    OutlinedButton(onClick = { onUpdate(item.copy(trashed = false)) },
                        Modifier.fillMaxWidth()) { Text("Restaurer") }
                    if (!confirmDelete) {
                        Button(onClick = { confirmDelete = true }, Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error)) {
                            Text("Supprimer définitivement de LeafGIF")
                        }
                    } else {
                        Text("Confirmer ? Seule l'entrée LeafGIF est supprimée, " +
                            "le fichier d'origine reste sur ton téléphone.")
                        Button(onClick = onPermanentDelete, Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error)) {
                            Text("Oui, supprimer de LeafGIF")
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onUpdate(item.copy(name = name.ifBlank { item.name }, tags = tags, note = note, description = description, board = board)) }) {
                Text("Enregistrer")
            }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Annuler") } })
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun CategoryDialog(existing: GifCategory?, onClose: () -> Unit,
                           onDelete: (() -> Unit)? = null,
                           parents: List<GifCategory> = emptyList(),
                           onSave: (String, Color, String?) -> Unit) {
    var name by remember(existing?.id) { mutableStateOf(existing?.name ?: "") }
    var color by remember(existing?.id) {
        mutableStateOf(existing?.let { Color(it.colorArgb) } ?: GifPalettes.swatches.first())
    }
    var parentId by remember(existing?.id) { mutableStateOf(existing?.parentId) }
    AlertDialog(onDismissRequest = onClose,
        title = { Text(if (existing == null) "Nouvelle catégorie" else "Modifier la catégorie") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Nom de la catégorie") },
                    singleLine = true)
                Text("Couleur de la catégorie")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    GifPalettes.swatches.forEach { swatch ->
                        Box(Modifier.size(38.dp).clip(CircleShape).background(swatch)
                            .clickable { color = swatch },
                            contentAlignment = Alignment.Center) {
                            if (swatch == color) Text("✓", color = Color.White,
                                fontWeight = FontWeight.Bold)
                        }
                    }
                }
                Text("Dossier parent (sous-catégorie, facultatif)")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(parentId == null, { parentId = null }, { Text("Aucun") })
                    parents.filter { it.id != existing?.id && it.parentId == null }.forEach { parent ->
                        FilterChip(parentId == parent.id, { parentId = parent.id },
                            { Text(parent.name) })
                    }
                }
                if (existing != null && onDelete != null) {
                    TextButton(onClick = onDelete) {
                        Text("Supprimer la catégorie (les GIF restent, sans catégorie)",
                            color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { if (name.isNotBlank()) onSave(name.trim(), color, parentId) },
                enabled = name.isNotBlank()) { Text("Enregistrer") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Annuler") } })
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun SettingsTab(stats: LibraryStats, densityDp: Int, onDensity: (Int) -> Unit,
                        fontScale: Float, onFontScale: (Float) -> Unit,
                        calmMode: Boolean, onCalmMode: (Boolean) -> Unit,
                        welcomeText: String, onWelcomeText: (String) -> Unit,
                        colour: GifThemeSettings, onColour: (GifThemeSettings) -> Unit,
                        onExportOrg: () -> Unit, onImportOrg: () -> Unit,
                        onAddLink: () -> Unit, onExportExchange: () -> Unit,
                        slideshowDelay: Int, onSlideshowDelay: (Int) -> Unit) {
    val ctx = LocalContext.current
    var hex by remember { mutableStateOf("") }
    var crash by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Réglages", style = MaterialTheme.typography.headlineSmall)
        Text("Couleurs propres à LeafGIF — palette signature : Néon violet. " +
            "Tes réglages sont gardés dans l'application.",
            style = MaterialTheme.typography.bodyMedium)
        Text("Ma bibliothèque en chiffres", style = MaterialTheme.typography.titleMedium)
        Text("${stats.total} élément(s) : ${stats.videos} vidéo(s), ${stats.gifs} GIF, " +
            "${stats.links} lien(s) classé(s) dont ${stats.pinterest} Pinterest • " +
            "${stats.boards} tableau(x) • ${stats.favorites} favori(s) • " +
            "${stats.trashed} à la corbeille • ${formatBytes(stats.totalBytes)} • " +
            "durée totale ${formatDuration(stats.totalDurationMs)} • " +
            "${stats.totalViews} lecture(s). Sauvegarde automatique à chaque changement, " +
            "affichage par lots de 120 et recherche indexée pour les très grandes " +
            "bibliothèques.")
        Text("Densité de la grille", style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(180 to "Grande", 140 to "Normale", 105 to "Dense").forEach { (dp, label) ->
                FilterChip(densityDp == dp, { onDensity(dp) }, { Text(label) })
            }
        }
        Text("Taille du texte", style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0.9f to "Petit", 1f to "Normal", 1.15f to "Grand", 1.3f to "Très grand")
                .forEach { (scale, label) ->
                    FilterChip(fontScale == scale, { onFontScale(scale) }, { Text(label) })
                }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Mode calme", style = MaterialTheme.typography.titleMedium)
                Text("Aperçus figés dans la grille, animations réduites.")
            }
            Switch(calmMode, onCalmMode)
        }
        var welcomeDraft by remember(welcomeText) { mutableStateOf(welcomeText) }
        OutlinedTextField(welcomeDraft, { welcomeDraft = it }, Modifier.fillMaxWidth(),
            label = { Text("Message d'accueil (chargement éditable)") }, singleLine = true)
        Button(onClick = { onWelcomeText(welcomeDraft) }, Modifier.fillMaxWidth()) {
            Text("Enregistrer le message d'accueil") }
        HorizontalDivider()
        Text("Palette", style = MaterialTheme.typography.titleMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GifPalettes.all.forEach { palette ->
                FilterChip(colour.paletteId == palette.id,
                    { onColour(colour.copy(paletteId = palette.id)) }, {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(12.dp).clip(CircleShape)
                                .background(palette.lightPrimary))
                            Spacer(Modifier.width(6.dp)); Text(palette.name)
                        }
                    })
            }
        }
        Text("Mode", style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GifThemeMode.entries.forEach { mode ->
                FilterChip(colour.mode == mode, { onColour(colour.copy(mode = mode)) },
                    { Text(mode.label) })
            }
        }
        Text("Couleur d'accent libre", style = MaterialTheme.typography.titleMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            GifPalettes.swatches.forEach { swatch ->
                Box(Modifier.size(38.dp).clip(CircleShape).background(swatch)
                    .clickable { onColour(colour.copy(accentArgb = swatch.toArgb())) },
                    contentAlignment = Alignment.Center) {
                    if (colour.accentArgb == swatch.toArgb())
                        Text("✓", color = Color.White, fontWeight = FontWeight.Bold)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(hex, { hex = it }, Modifier.weight(1f),
                label = { Text("Accent en hexadécimal, ex. #EC4899") }, singleLine = true)
            Button(onClick = { parseHexColor(hex)?.let { onColour(colour.copy(accentArgb = it.toArgb())) } }) {
                Text("Appliquer")
            }
        }
        TextButton(onClick = { onColour(colour.copy(accentArgb = null)) }) {
            Text("Revenir à l'accent de la palette")
        }
        HorizontalDivider()
        Text("Pinterest vidéos / GIF", style = MaterialTheme.typography.titleMedium)
        Text("Trois façons propres de remplir LeafGIF depuis Pinterest, sans scraping " +
            "ni contournement : 1) dans Pinterest, « Partager » puis « LeafGIF » " +
            "(fichier, vidéo, GIF ou lien) ; 2) coller un lien ici, il est classé " +
            "automatiquement quand le type est déterminable, sinon dans " +
            "« Liens Pinterest » ; 3) importer un JSON d'échange " +
            "(LeafPinterestRecovery / leaf-pinterest-exchange) : vidéos et GIF " +
            "arrivent ici, les images sont signalées pour LeafMeme. " +
            "LeafGIF ne télécharge pas les médias Pinterest : le lien classé se " +
            "rouvre dans Pinterest au toucher. L'API officielle Pinterest demande " +
            "un compte professionnel et une approbation de Pinterest : ce n'est " +
            "pas la route immédiate, et rien n'est promis de ce côté.")
        Button(onClick = onAddLink, Modifier.fillMaxWidth()) {
            Text("Ajouter un lien Pinterest") }
        OutlinedButton(onClick = onImportOrg, Modifier.fillMaxWidth()) {
            Text("Importer un JSON (vidéos, GIF, échange)") }
        OutlinedButton(onClick = onExportExchange, Modifier.fillMaxWidth()) {
            Text("Exporter l'échange Pinterest (JSON)") }
        Text("Délai du diaporama plein écran", style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(3, 5, 8, 12).forEach { sec ->
                FilterChip(slideshowDelay == sec, { onSlideshowDelay(sec) },
                    { Text("$sec s") })
            }
        }
        HorizontalDivider()
        Text("Sauvegarde de l'organisation", style = MaterialTheme.typography.titleMedium)
        Text("Exporte catégories, noms, favoris et étiquettes en JSON. " +
            "Les fichiers GIF/vidéo d'origine ne sont jamais modifiés.")
        Button(onClick = onExportOrg, Modifier.fillMaxWidth()) { Text("Exporter l'organisation (JSON)") }
        OutlinedButton(onClick = onImportOrg, Modifier.fillMaxWidth()) { Text("Importer l'organisation (JSON)") }
        HorizontalDivider()
        Text("Limites honnêtes", style = MaterialTheme.typography.titleMedium)
        Text("Android ne permet pas à LeafGIF de lire le clavier Gboard/Samsung des autres " +
            "applications ni de récupérer tout seul les GIF que tu y vois. Enregistre le GIF " +
            "sur ton téléphone puis importe-le, ou partage-le vers LeafGIF depuis " +
            "l'application où tu le vois. Pinterest : pas de téléchargement direct des " +
            "médias, pas de lecture de ton compte en cachette ; partage, lien classé ou " +
            "JSON d'échange seulement. Vidéos/GIF distants importés par JSON " +
            "(URL directe, par exemple Wikimedia Commons) : aperçus et lecture " +
            "dans LeafGIF, connexion Internet nécessaire, aperçus mis en cache. " +
            "Conversion GIF vers vidéo et vidéo vers GIF : " +
            "pas dans cette version, car elle demanderait un moteur de conversion lourd " +
            "qui fragiliserait l'ouverture ; l'extraction d'image de couverture, elle, " +
            "est dans les Options de chaque élément local.")
        HorizontalDivider()
        Text("Journal de crash", style = MaterialTheme.typography.titleMedium)
        OutlinedButton(onClick = {
            val file = File(ctx.filesDir, "crash.txt")
            crash = if (file.exists()) file.readText().take(4000)
                    else "Aucun crash enregistré. Tout va bien."
        }, Modifier.fillMaxWidth()) { Text("Voir le journal de crash") }
        crash?.let {
            Text(it, style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = {
                File(ctx.filesDir, "crash.txt").delete(); crash = "Journal effacé."
            }) { Text("Effacer le journal") }
        }
        Text("LeafGIF 0.4.0",
            style = MaterialTheme.typography.bodySmall)
    }
}
