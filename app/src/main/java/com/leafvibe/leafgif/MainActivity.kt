package com.leafvibe.leafgif

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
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
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.util.UUID

// ---------- Journal de crash lisible ----------
private fun installCrashJournal(ctx: Context) {
    val previous = Thread.getDefaultUncaughtExceptionHandler()
    Thread.setDefaultUncaughtExceptionHandler { thread, error ->
        try {
            val sw = StringWriter(); error.printStackTrace(PrintWriter(sw))
            File(ctx.filesDir, "crash.txt").writeText(
                "LeafGIF — journal de crash\n${java.util.Date()}\n$sw")
        } catch (_: Exception) {}
        previous?.uncaughtException(thread, error)
    }
}

// ---------- Stockage (migration sans perte depuis la 0.1.0) ----------
private class LibraryStore(private val ctx: Context) {
    private val prefs = ctx.getSharedPreferences("leafgif", Context.MODE_PRIVATE)

    fun loadItems(): List<GifItem> {
        val v2 = prefs.getString("library_v2", null)
        if (v2 != null) {
            return try {
                val a = JSONArray(v2)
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
                        viewCount = o.optInt("viewCount")
                    )
                }
            } catch (_: Exception) { emptyList() }
        }
        // Migration 0.1.0 : clé "gifs" = [{name, uri}]. L'ancienne clé est conservée intacte.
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
        val a = JSONArray()
        items.forEach { item ->
            a.put(JSONObject()
                .put("id", item.id).put("name", item.name).put("uri", item.uri)
                .put("mime", item.mime).put("categoryId", item.categoryId ?: "")
                .put("favorite", item.favorite).put("addedAt", item.addedAt)
                .put("manualOrder", item.manualOrder).put("trashed", item.trashed)
                .put("tags", item.tags).put("localPath", item.localPath ?: "")
                .put("note", item.note).put("sizeBytes", item.sizeBytes)
                .put("lastViewedAt", item.lastViewedAt).put("viewCount", item.viewCount))
        }
        prefs.edit().putString("library_v2", a.toString()).apply()
    }

    fun loadCategories(): List<GifCategory> {
        val raw = prefs.getString("categories_v2", null)
        if (raw != null) return try {
            val a = JSONArray(raw)
            (0 until a.length()).mapNotNull { i ->
                val o = a.optJSONObject(i) ?: return@mapNotNull null
                GifCategory(o.optString("id"), o.optString("name"), o.optInt("colorArgb"),
                    o.optString("parentId").ifBlank { null })
            }.filter { it.id.isNotBlank() && it.name.isNotBlank() }
        } catch (_: Exception) { emptyList() }
        val defaults = listOf(
            GifCategory("reactions", "Réactions", GifPalettes.swatches[0].toArgb()),
            GifCategory("humour", "Humour", GifPalettes.swatches[3].toArgb()),
            GifCategory("animaux", "Animaux", GifPalettes.swatches[2].toArgb()),
            GifCategory("a-envoyer", "À envoyer", GifPalettes.swatches[1].toArgb())
        )
        saveCategories(defaults); return defaults
    }

    fun saveCategories(categories: List<GifCategory>) {
        val a = JSONArray()
        categories.forEach {
            a.put(JSONObject().put("id", it.id).put("name", it.name).put("colorArgb", it.colorArgb)
                .put("parentId", it.parentId ?: ""))
        }
        prefs.edit().putString("categories_v2", a.toString()).apply()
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

class MainActivity : ComponentActivity() {
    private val incoming = mutableStateOf<Intent?>(null)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        installCrashJournal(this)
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

private suspend fun decodePreview(ctx: Context, item: GifItem, maxPx: Int): Drawable? =
    decodeSemaphore.withPermit {
        withContext(Dispatchers.IO) {
            try {
                val uri = shareUriOf(ctx, item)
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

@Composable
private fun GifPreview(item: GifItem, modifier: Modifier, animated: Boolean = true, playing: Boolean = true) {
    val ctx = LocalContext.current
    val cacheKey = item.id + if (animated) "" else "-still"
    var drawable by remember(cacheKey) { mutableStateOf(PreviewCache.get(cacheKey)) }
    LaunchedEffect(cacheKey) {
        if (drawable == null) {
            val decoded = decodePreview(ctx, item, if (animated) 360 else 1080)
            if (decoded != null) { if (animated) PreviewCache.put(cacheKey, decoded); drawable = decoded }
        }
    }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
        val d = drawable
        if (d == null) {
            Text(if (item.isVideo) "Vidéo" else "GIF", style = MaterialTheme.typography.labelLarge)
        } else {
            AndroidView(
                factory = { c -> ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP } },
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

@Composable
private fun VideoPlayer(item: GifItem, playing: Boolean, speed: Float, modifier: Modifier) {
    val ctx = LocalContext.current
    var viewRef by remember(item.id) { mutableStateOf<VideoView?>(null) }
    AndroidView(
        factory = { c ->
            VideoView(c).also { vv ->
                viewRef = vv
                vv.setVideoURI(shareUriOf(ctx, item))
                vv.setOnPreparedListener { mp ->
                    mp.isLooping = true
                    try { mp.playbackParams = mp.playbackParams.setSpeed(speed) } catch (_: Exception) {}
                    if (playing) vv.start()
                }
            }
        },
        update = { vv ->
            if (playing && !vv.isPlaying) vv.start()
            if (!playing && vv.isPlaying) vv.pause()
        },
        modifier = modifier
    )
    LaunchedEffect(speed) {
        // La vitesse s'applique à la prochaine ouverture si le lecteur la refuse en cours de lecture.
        try { viewRef?.let { if (it.isPlaying) { it.pause(); it.start() } } } catch (_: Exception) {}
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
    var sort by remember { mutableStateOf(SortMode.MANUAL) }
    var status by remember { mutableStateOf("Ta bibliothèque de GIF et mèmes vidéo, triée comme tu veux.") }
    var viewer by remember { mutableStateOf<GifItem?>(null) }
    var optionsFor by remember { mutableStateOf<GifItem?>(null) }
    var editingCategory by remember { mutableStateOf<GifCategory?>(null) }
    var newCategory by remember { mutableStateOf(false) }
    val uiPrefs = remember { ctx.getSharedPreferences("leafgif_ui", Context.MODE_PRIVATE) }
    var densityDp by remember { mutableIntStateOf(uiPrefs.getInt("densityDp", 140)) }
    var fontScale by remember { mutableFloatStateOf(uiPrefs.getFloat("fontScale", 1f)) }
    var calmMode by remember { mutableStateOf(uiPrefs.getBoolean("calmMode", false)) }
    var fluxMode by remember { mutableStateOf(uiPrefs.getBoolean("fluxMode", false)) }
    var welcomeText by remember { mutableStateOf(
        uiPrefs.getString("welcomeText", "Ta bibliothèque de GIF et mèmes vidéo, triée comme tu veux.") ?: "") }
    var selection by remember { mutableStateOf<Set<String>>(emptySet()) }
    var lastTrashed by remember { mutableStateOf<List<String>>(emptyList()) }

    fun persistItems(list: List<GifItem>) { itemsState.value = list; store.saveItems(list) }
    fun persistCategories(list: List<GifCategory>) { categoriesState.value = list; store.saveCategories(list) }
    fun updateItem(updated: GifItem) =
        persistItems(itemsState.value.map { if (it.id == updated.id) updated else it })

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
                sizeBytes = if (localPath != null) File(localPath).length() else sizeBytes
            )
            persistItems(listOf(item) + itemsState.value)
            status = "« ${item.name} » ajouté à ta bibliothèque."
        } catch (_: Exception) { status = "Impossible d'importer ce fichier." }
    }

    // Partage entrant depuis une autre application (ACTION_SEND / SEND_MULTIPLE)
    LaunchedEffect(incomingIntent) {
        val intent = incomingIntent ?: return@LaunchedEffect
        if (intent.action == Intent.ACTION_SEND || intent.action == Intent.ACTION_SEND_MULTIPLE) {
            @Suppress("DEPRECATION")
            val uris: List<Uri> = when (intent.action) {
                Intent.ACTION_SEND ->
                    listOfNotNull(intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
                else -> intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM) ?: emptyList()
            }
            uris.forEach { addImported(it, copyInside = true) }
            if (uris.isNotEmpty()) tab = 0
        }
        onIncomingConsumed()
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
    val importer = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) try {
            val text = ctx.contentResolver.openInputStream(uri)?.bufferedReader()?.readText() ?: ""
            run {
                val root = JSONObject(text)
                val cats = root.optJSONArray("categories") ?: JSONArray()
                val mergedCats = categoriesState.value.toMutableList()
                val idByName = mergedCats.associate { it.name.lowercase() to it.id }.toMutableMap()
                for (i in 0 until cats.length()) {
                    val o = cats.optJSONObject(i) ?: continue
                    val name = o.optString("name"); if (name.isBlank()) continue
                    if (name.lowercase() !in idByName) {
                        val cat = GifCategory(UUID.randomUUID().toString(), name, o.optInt("colorArgb"))
                        mergedCats.add(cat); idByName[name.lowercase()] = cat.id
                    }
                }
                val withParents = mergedCats.map { cat ->
                    val parentName = (0 until cats.length()).mapNotNull { cats.optJSONObject(it) }
                        .firstOrNull { it.optString("name").equals(cat.name, true) }
                        ?.optString("parentName")?.lowercase()
                    if (parentName.isNullOrBlank()) cat
                    else cat.copy(parentId = idByName[parentName]?.takeIf { it != cat.id })
                }
                persistCategories(withParents)
                val arr = root.optJSONArray("items") ?: JSONArray()
                var added = 0
                val merged = itemsState.value.toMutableList()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val itemUri = o.optString("uri"); if (itemUri.isBlank()) continue
                    if (merged.any { it.uri == itemUri }) continue
                    merged.add(GifItem(
                        id = UUID.randomUUID().toString(),
                        name = o.optString("name").ifBlank { "GIF sans titre" },
                        uri = itemUri, mime = o.optString("mime").ifBlank { "image/gif" },
                        categoryId = idByName[o.optString("categoryName").lowercase()],
                        favorite = o.optBoolean("favorite"),
                        addedAt = o.optLong("addedAt", System.currentTimeMillis()),
                        manualOrder = merged.size, tags = o.optString("tags"),
                        note = o.optString("note"), sizeBytes = o.optLong("sizeBytes"),
                        viewCount = o.optInt("viewCount")))
                    added++
                }
                persistItems(merged)
                status = "Organisation importée : $added élément(s) ajouté(s), aucun doublon."
            }
        } catch (_: Exception) { status = "Import impossible : fichier illisible." }
    }

    fun exportOrganisation() {
        val catName = categoriesState.value.associate { it.id to it.name }
        val root = JSONObject().put("app", "LeafGIF").put("version", 2)
        val cats = JSONArray()
        categoriesState.value.forEach {
            cats.put(JSONObject().put("name", it.name).put("colorArgb", it.colorArgb)
                .put("parentName", categoriesState.value.firstOrNull { p -> p.id == it.parentId }?.name ?: ""))
        }
        val arr = JSONArray()
        itemsState.value.filter { !it.trashed }.forEach { item ->
            arr.put(JSONObject().put("name", item.name).put("uri", item.uri)
                .put("mime", item.mime).put("categoryName", catName[item.categoryId] ?: "")
                .put("favorite", item.favorite).put("addedAt", item.addedAt)
                .put("tags", item.tags).put("note", item.note)
                .put("sizeBytes", item.sizeBytes).put("viewCount", item.viewCount))
        }
        pendingExport = root.put("categories", cats).put("items", arr).toString(2)
        exporter.launch("leafgif-organisation.json")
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
                        val visible = filterAndSort(itemsState.value, query, scope,
                            if (scope == "recent") SortMode.MOST_VIEWED else sort, childIds)
                        val duplicateIds = remember(itemsState.value) {
                            findDuplicateIds(itemsState.value) }
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (welcomeText.isNotBlank())
                                Text(welcomeText, style = MaterialTheme.typography.bodyMedium)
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
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Button(onClick = {
                                    picker.launch(arrayOf("image/gif", "image/webp", "video/mp4", "video/webm"))
                                }, Modifier.weight(1f)) { Text("Importer GIF / vidéos") }
                                var sortMenu by remember { mutableStateOf(false) }
                                Box {
                                    OutlinedButton(onClick = { sortMenu = true }) { Text("Trier : ${sort.label}") }
                                    DropdownMenu(sortMenu, { sortMenu = false }) {
                                        SortMode.entries.forEach { mode ->
                                            DropdownMenuItem({ Text(mode.label) },
                                                { sort = mode; sortMenu = false })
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
                                    fluxMode = !fluxMode
                                    uiPrefs.edit().putBoolean("fluxMode", fluxMode).apply()
                                }, Modifier.weight(1f)) {
                                    Text(if (fluxMode) "Vue grille" else "Flux vertical") }
                            }
                            if (selection.isNotEmpty()) {
                                Text("${selection.size} sélectionné(s) — appui long pour sélectionner, touche pour cocher/décocher.")
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(onClick = {
                                        persistItems(itemsState.value.map {
                                            if (it.id in selection) it.copy(favorite = true) else it })
                                        selection = emptySet(); status = "Mis en favoris."
                                    }, Modifier.weight(1f)) { Text("Favoris") }
                                    Button(onClick = {
                                        lastTrashed = selection.toList()
                                        persistItems(itemsState.value.map {
                                            if (it.id in selection) it.copy(trashed = true) else it })
                                        selection = emptySet(); status = "Mis à la corbeille."
                                    }, Modifier.weight(1f)) { Text("Corbeille") }
                                    OutlinedButton(onClick = { selection = emptySet() },
                                        Modifier.weight(1f)) { Text("Annuler sélection") }
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(status, style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.weight(1f))
                                if (lastTrashed.isNotEmpty()) TextButton(onClick = {
                                    persistItems(itemsState.value.map {
                                        if (it.id in lastTrashed) it.copy(trashed = false) else it })
                                    lastTrashed = emptyList(); status = "Suppression annulée."
                                }) { Text("Annuler") }
                            }
                        }
                        if (visible.isEmpty()) {
                            Box(Modifier.fillMaxSize().padding(24.dp), Alignment.Center) {
                                Text("Rien ici pour l'instant.\nImporte un GIF ou partage-en un vers LeafGIF depuis une autre application.",
                                    style = MaterialTheme.typography.bodyLarge)
                            }
                        } else if (fluxMode) {
                            LazyColumn(contentPadding = PaddingValues(12.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.fillMaxSize()) {
                                items(visible, key = { it.id }) { item ->
                                    Card(Modifier.fillMaxWidth().clickable { viewer = item }) {
                                        GifPreview(item, Modifier.fillMaxWidth().aspectRatio(1.2f),
                                            animated = !calmMode)
                                        Row(Modifier.padding(10.dp),
                                            verticalAlignment = Alignment.CenterVertically) {
                                            Text(item.name, Modifier.weight(1f),
                                                style = MaterialTheme.typography.titleMedium,
                                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            TextButton(onClick = {
                                                updateItem(item.copy(favorite = !item.favorite))
                                            }) { Text(if (item.favorite) "★" else "☆") }
                                            TextButton(onClick = { optionsFor = item }) { Text("Options") }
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
                                items(visible, key = { it.id }) { item ->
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
                                            GifPreview(item, Modifier.fillMaxWidth().aspectRatio(1f),
                                                animated = !calmMode)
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
                                                TextButton(onClick = { optionsFor = item }) { Text("Options") }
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
                        onImportOrg = { importer.launch(arrayOf("application/json", "text/plain")) }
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
                onOptions = { optionsFor = item })
        }
        optionsFor?.let { item ->
            ItemOptionsDialog(
                item = item, categories = categoriesState.value,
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ViewerDialog(item: GifItem, category: GifCategory?, onClose: () -> Unit,
                         onFavorite: () -> Unit, onOptions: () -> Unit) {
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
                Box(Modifier.weight(1f).fillMaxWidth().clickable { playing = !playing },
                    Alignment.Center) {
                    if (item.isVideo) VideoPlayer(item, playing, speed, Modifier.fillMaxSize())
                    else GifPreview(item, Modifier.fillMaxSize(), animated = true, playing = playing)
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
                    Button(onClick = {
                        try {
                            ctx.startActivity(Intent.createChooser(
                                Intent(Intent.ACTION_SEND).setType(item.mime)
                                    .putExtra(Intent.EXTRA_STREAM, shareUriOf(ctx, item))
                                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                                "Partager"))
                        } catch (_: Exception) {}
                    }, Modifier.weight(1f)) { Text("Partager") }
                    OutlinedButton(onClick = onFavorite, Modifier.weight(1f)) {
                        Text(if (item.favorite) "★ Favori" else "☆ Favori")
                    }
                    OutlinedButton(onClick = onOptions, Modifier.weight(1f)) { Text("Options") }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun ItemOptionsDialog(item: GifItem, categories: List<GifCategory>, onClose: () -> Unit,
                              onUpdate: (GifItem) -> Unit, onMove: (Int) -> Unit,
                              onPermanentDelete: () -> Unit) {
    val ctx = LocalContext.current
    var name by remember(item.id) { mutableStateOf(item.name) }
    var tags by remember(item.id) { mutableStateOf(item.tags) }
    var note by remember(item.id) { mutableStateOf(item.note) }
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
                Text("Informations : ${item.mime} • ${formatBytes(item.sizeBytes)} • " +
                    "regardé ${item.viewCount} fois • ajouté le " +
                    java.text.SimpleDateFormat("dd/MM/yyyy", java.util.Locale.FRANCE)
                        .format(java.util.Date(item.addedAt)) +
                    ". Renommer ici ne touche jamais le fichier d'origine.",
                    style = MaterialTheme.typography.bodySmall)
                Text("Catégorie", style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(item.categoryId == null,
                        { onUpdate(item.copy(name = name.ifBlank { item.name }, tags = tags, note = note, categoryId = null)) },
                        { Text("Sans catégorie") })
                    categories.forEach { cat ->
                        FilterChip(item.categoryId == cat.id,
                            { onUpdate(item.copy(name = name.ifBlank { item.name }, tags = tags, note = note, categoryId = cat.id)) },
                            { Text(cat.name) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { onMove(-1) }, Modifier.weight(1f)) { Text("Monter") }
                    OutlinedButton(onClick = { onMove(1) }, Modifier.weight(1f)) { Text("Descendre") }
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
            Button(onClick = { onUpdate(item.copy(name = name.ifBlank { item.name }, tags = tags, note = note)) }) {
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
                        onExportOrg: () -> Unit, onImportOrg: () -> Unit) {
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
        Text("${stats.total} élément(s) • ${stats.videos} vidéo(s) • ${stats.favorites} favori(s) • " +
            "${stats.trashed} à la corbeille • ${formatBytes(stats.totalBytes)} • " +
            "${stats.totalViews} lecture(s). Sauvegarde automatique à chaque changement.")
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
        Text("Sauvegarde de l'organisation", style = MaterialTheme.typography.titleMedium)
        Text("Exporte catégories, noms, favoris et étiquettes en JSON. " +
            "Les fichiers GIF/vidéo d'origine ne sont jamais modifiés.")
        Button(onClick = onExportOrg, Modifier.fillMaxWidth()) { Text("Exporter l'organisation (JSON)") }
        OutlinedButton(onClick = onImportOrg, Modifier.fillMaxWidth()) { Text("Importer l'organisation (JSON)") }
        HorizontalDivider()
        Text("Limite honnête", style = MaterialTheme.typography.titleMedium)
        Text("Android ne permet pas à LeafGIF de lire le clavier Gboard/Samsung des autres " +
            "applications ni de récupérer tout seul les GIF que tu y vois. Enregistre le GIF " +
            "sur ton téléphone puis importe-le, ou partage-le vers LeafGIF depuis " +
            "l'application où tu le vois.")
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
        Text("LeafGIF 0.2.0",
            style = MaterialTheme.typography.bodySmall)
    }
}
