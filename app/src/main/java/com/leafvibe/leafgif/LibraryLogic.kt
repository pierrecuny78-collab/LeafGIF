package com.leafvibe.leafgif

import java.text.Normalizer

data class GifItem(
    val id: String,
    val name: String,
    val uri: String,
    val mime: String = "image/gif",
    val categoryId: String? = null,
    val favorite: Boolean = false,
    val addedAt: Long = 0L,
    val manualOrder: Int = 0,
    val trashed: Boolean = false,
    val tags: String = "",
    val localPath: String? = null,
    val note: String = "",
    val sizeBytes: Long = 0L,
    val lastViewedAt: Long = 0L,
    val viewCount: Int = 0,
    // ---- 0.3.0 : Pinterest / échange / métadonnées (tous facultatifs,
    // les anciennes bibliothèques library_v2 se relisent sans perte) ----
    val description: String = "",
    val sourceUrl: String = "",
    val mediaUrl: String = "",
    val board: String = "",
    val source: String = "",          // "", "pinterest", "exchange", "share"
    val kind: String = "",            // "", "gif", "video", "link"
    val durationMs: Long = 0L,
    val width: Int = 0,
    val height: Int = 0,
    val coverPath: String? = null,
    // ---- 0.3.1 : vidéos/GIF distants importés par JSON (URL directe
    // lisible dans l'app + miniature distante), facultatif ----
    val coverUrl: String = "",
    // ---- 0.4.0 : identifiant stable de la source (anti-doublons même si
    // l'URL change), auteur et licence des médias libres importés ----
    val externalId: String = "",
    val author: String = "",
    val license: String = ""
) {
    /** Type effectif, déduit proprement pour les anciens éléments sans `kind`. */
    val effectiveKind: String get() = when {
        kind.isNotBlank() -> kind
        mime.startsWith("video/") -> "video"
        uri.startsWith("http://") || uri.startsWith("https://") -> "link"
        else -> "gif"
    }
    val isVideo: Boolean get() = effectiveKind == "video"
    val isLink: Boolean get() = effectiveKind == "link"
    val isPinterest: Boolean get() = source == "pinterest" ||
        isPinterestUrl(sourceUrl) || isPinterestUrl(uri)
    /** Lien à ouvrir dehors (Pinterest ou autre), jamais téléchargé en douce. */
    val externalUrl: String get() = sourceUrl.ifBlank {
        if (uri.startsWith("http://") || uri.startsWith("https://")) uri else ""
    }
    /**
     * Adresse réellement lisible dans LeafGIF. Pour un média distant
     * importé par JSON, c'est l'URL directe du fichier (mediaUrl), pas la
     * page source. Exception Pinterest : le média Pinterest n'est jamais
     * téléchargé ni lu en cachette, l'épingle se rouvre dans Pinterest.
     */
    val playableUrl: String get() = when {
        isPinterest -> uri
        mediaUrl.startsWith("http://") || mediaUrl.startsWith("https://") -> mediaUrl
        else -> uri
    }
    val isRemoteMedia: Boolean get() = !isPinterest && !isLink &&
        (playableUrl.startsWith("http://") || playableUrl.startsWith("https://"))
}

data class GifCategory(val id: String, val name: String, val colorArgb: Int, val parentId: String? = null)

enum class SortMode(val label: String) {
    MANUAL("Mon ordre"), DATE_DESC("Plus récents"), DATE_ASC("Plus anciens"),
    NAME("Titre (A → Z)"), NAME_DESC("Titre (Z → A)"), FAVORITES("Favoris d'abord"),
    CATEGORY("Par catégories"), BOARD("Par tableaux"),
    SIZE_DESC("Plus lourds"), SIZE_ASC("Plus légers"), MOST_VIEWED("Plus regardés"),
    DURATION_DESC("Plus longs"), DURATION_ASC("Plus courts"),
    RANDOM("Aléatoire")
}

/**
 * Rapport largeur/hauteur réel du média, pour l'afficher ENTIER (fit,
 * jamais crop). Priorité : dimensions connues de l'élément, sinon celles
 * du décodage, sinon format par défaut selon le type (vidéo 16/9, GIF 4/3).
 * Borné pour qu'un média extrême ne casse pas la mise en page.
 */
fun mediaAspect(item: GifItem, decodedWidth: Int = 0, decodedHeight: Int = 0): Float {
    val ratio = when {
        item.width > 0 && item.height > 0 -> item.width.toFloat() / item.height
        decodedWidth > 0 && decodedHeight > 0 -> decodedWidth.toFloat() / decodedHeight
        item.isVideo -> 16f / 9f
        else -> 4f / 3f
    }
    return ratio.coerceIn(0.45f, 2.4f)
}

enum class TypeFilter(val label: String) {
    ALL("Tous types"), GIF("GIF"), VIDEO("Vidéos"), LINK("Liens"), PINTEREST("Pinterest")
}

enum class SizeFilter(val label: String) {
    ALL("Toutes tailles"), SMALL("Moins de 1 Mo"), MEDIUM("1 à 10 Mo"),
    LARGE("Plus de 10 Mo"), UNKNOWN("Taille inconnue")
}

enum class DurationFilter(val label: String) {
    ALL("Toutes durées"), SHORT("Moins de 10 s"), MEDIUM("10 à 60 s"),
    LONG("Plus de 60 s"), UNKNOWN("Durée inconnue")
}

fun normalizeSearch(s: String): String =
    Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "")

/** Recherche avancée : chaque mot doit se trouver quelque part (ET logique),
 *  sans accents, dans nom, description, étiquettes, note, tableau, source. */
fun searchHaystack(item: GifItem): String = normalizeSearch(
    listOf(item.name, item.description, item.tags, item.note, item.board,
        item.author, item.license,
        item.sourceUrl, item.effectiveKind,
        if (item.isPinterest) "pinterest" else "").joinToString(" "))

/** Index de recherche précalculé : indispensable pour de très grandes
 *  bibliothèques (on ne renormalise pas tout à chaque lettre tapée). */
fun buildSearchIndex(items: List<GifItem>): Map<String, String> =
    items.associate { it.id to searchHaystack(it) }

fun matchesQuery(item: GifItem, query: String, haystack: String? = null): Boolean {
    val tokens = normalizeSearch(query.trim()).split(Regex("\\s+")).filter { it.isNotBlank() }
    if (tokens.isEmpty()) return true
    val text = haystack ?: searchHaystack(item)
    return tokens.all { it in text }
}

fun filterAndSort(
    items: List<GifItem>,
    query: String,
    categoryId: String?, // null = toutes, "fav", "trash", "recent", sinon id de catégorie
    sort: SortMode,
    childCategoryIds: Set<String> = emptySet(),
    typeFilter: TypeFilter = TypeFilter.ALL,
    board: String? = null,
    tag: String? = null,
    sizeFilter: SizeFilter = SizeFilter.ALL,
    durationFilter: DurationFilter = DurationFilter.ALL,
    searchIndex: Map<String, String>? = null,
    categoryNames: Map<String, String> = emptyMap(),
    randomSeed: Long = 0L
): List<GifItem> {
    val filtered = items.filter { item ->
        val inScope = when (categoryId) {
            "trash" -> item.trashed
            "fav" -> !item.trashed && item.favorite
            "recent" -> !item.trashed && item.lastViewedAt > 0
            null -> !item.trashed
            else -> !item.trashed && (item.categoryId == categoryId ||
                item.categoryId in childCategoryIds)
        }
        val typeOk = when (typeFilter) {
            TypeFilter.ALL -> true
            TypeFilter.GIF -> item.effectiveKind == "gif"
            TypeFilter.VIDEO -> item.effectiveKind == "video"
            TypeFilter.LINK -> item.isLink
            TypeFilter.PINTEREST -> item.isPinterest
        }
        val boardOk = board == null || item.board.equals(board, ignoreCase = true)
        val tagOk = tag == null || item.tags.split(",").any {
            normalizeSearch(it.trim()) == normalizeSearch(tag) }
        val sizeOk = when (sizeFilter) {
            SizeFilter.ALL -> true
            SizeFilter.SMALL -> item.sizeBytes in 1 until 1024 * 1024
            SizeFilter.MEDIUM -> item.sizeBytes in (1024 * 1024)..(10 * 1024 * 1024)
            SizeFilter.LARGE -> item.sizeBytes > 10 * 1024 * 1024
            SizeFilter.UNKNOWN -> item.sizeBytes <= 0
        }
        val durationOk = when (durationFilter) {
            DurationFilter.ALL -> true
            DurationFilter.SHORT -> item.durationMs in 1 until 10_000
            DurationFilter.MEDIUM -> item.durationMs in 10_000..60_000
            DurationFilter.LONG -> item.durationMs > 60_000
            DurationFilter.UNKNOWN -> item.durationMs <= 0
        }
        inScope && typeOk && boardOk && tagOk && sizeOk && durationOk &&
            matchesQuery(item, query, searchIndex?.get(item.id))
    }
    return when (sort) {
        SortMode.MANUAL -> filtered.sortedWith(compareBy({ it.manualOrder }, { -it.addedAt }))
        SortMode.DATE_DESC -> filtered.sortedByDescending { it.addedAt }
        SortMode.DATE_ASC -> filtered.sortedBy { it.addedAt }
        SortMode.NAME -> filtered.sortedBy { normalizeSearch(it.name) }
        SortMode.FAVORITES -> filtered.sortedWith(
            compareByDescending<GifItem> { it.favorite }.thenByDescending { it.addedAt })
        SortMode.SIZE_DESC -> filtered.sortedByDescending { it.sizeBytes }
        SortMode.SIZE_ASC -> filtered.sortedBy { it.sizeBytes }
        SortMode.MOST_VIEWED -> filtered.sortedWith(
            compareByDescending<GifItem> { it.viewCount }.thenByDescending { it.lastViewedAt })
        SortMode.DURATION_DESC -> filtered.sortedByDescending { it.durationMs }
        SortMode.DURATION_ASC -> filtered.sortedWith(
            compareBy<GifItem> { if (it.durationMs <= 0) Long.MAX_VALUE else it.durationMs })
        SortMode.NAME_DESC -> filtered.sortedByDescending { normalizeSearch(it.name) }
        // Regroupés par catégorie (sans catégorie à la fin), ordre manuel dedans.
        SortMode.CATEGORY -> filtered.sortedWith(
            compareBy<GifItem> { item ->
                item.categoryId?.let { categoryNames[it] }
                    ?.let { normalizeSearch(it) } ?: "￿" }
                .thenBy { it.manualOrder }.thenByDescending { it.addedAt })
        SortMode.BOARD -> filtered.sortedWith(
            compareBy<GifItem> {
                if (it.board.isBlank()) "￿" else normalizeSearch(it.board) }
                .thenBy { it.manualOrder }.thenByDescending { it.addedAt })
        // Aléatoire stable pour une graine donnée : l'écran ne se remélange
        // pas tout seul à chaque lettre de recherche, « Mélanger » change la graine.
        SortMode.RANDOM -> filtered.shuffled(kotlin.random.Random(randomSeed))
    }
}

/** Nom du groupe d'affichage (en-têtes de sections du flux). */
fun groupLabelFor(item: GifItem, sort: SortMode,
                  categoryNames: Map<String, String>): String? = when (sort) {
    SortMode.CATEGORY -> item.categoryId?.let { categoryNames[it] } ?: "Sans catégorie"
    SortMode.BOARD -> item.board.ifBlank { "Sans tableau" }
    else -> null
}

/**
 * Déplace un élément dans l'ordre manuel EN SUIVANT L'ORDRE VISIBLE
 * (filtre/catégorie en cours) : monter/descendre échange avec le voisin
 * visible, pas avec un élément caché par le filtre.
 */
fun moveInVisibleOrder(items: List<GifItem>, visibleIds: List<String>,
                       id: String, direction: Int): List<GifItem> {
    val index = visibleIds.indexOf(id)
    if (index < 0) return items
    val target = index + direction
    if (target !in visibleIds.indices) return items
    val byId = items.associateBy { it.id }
    val a = byId[id] ?: return items
    val b = byId[visibleIds[target]] ?: return items
    if (a.manualOrder == b.manualOrder) {
        // Ordres égaux (anciens imports) : on réindexe le visible d'abord.
        val reindexed = visibleIds.mapIndexed { i, vid -> vid to i }.toMap()
        val swapped = visibleIds.toMutableList()
        swapped[index] = visibleIds[target]; swapped[target] = id
        val finalOrder = swapped.mapIndexed { i, vid -> vid to i }.toMap()
        val base = items.minOfOrNull { it.manualOrder } ?: 0
        return items.map { item ->
            finalOrder[item.id]?.let { item.copy(manualOrder = base + it) } ?: item }
    }
    return items.map { item ->
        when (item.id) {
            a.id -> item.copy(manualOrder = b.manualOrder)
            b.id -> item.copy(manualOrder = a.manualOrder)
            else -> item
        }
    }
}

/** Met un élément en premier ou en dernier de l'ordre visible. */
fun moveToVisibleEdge(items: List<GifItem>, visibleIds: List<String>,
                      id: String, first: Boolean): List<GifItem> {
    if (id !in visibleIds) return items
    val reordered = if (first) listOf(id) + visibleIds.filterNot { it == id }
        else visibleIds.filterNot { it == id } + id
    val orders = visibleIds.mapNotNull { vid ->
        items.firstOrNull { it.id == vid }?.manualOrder }.sorted()
    if (orders.size != visibleIds.size) return items
    val newOrder = reordered.mapIndexed { i, vid -> vid to orders[i] }.toMap()
    return items.map { item -> newOrder[item.id]?.let { item.copy(manualOrder = it) } ?: item }
}

/**
 * Range en lot : applique une catégorie et/ou un tableau à une sélection.
 * [changeCategory]/[changeBoard] distinguent « ne pas toucher » de
 * « mettre sans catégorie / sans tableau » (valeur null / vide).
 * Rien d'autre n'est modifié : favoris, notes, ordre, fichiers intacts.
 */
fun assignSelection(items: List<GifItem>, ids: Set<String>,
                    changeCategory: Boolean, categoryId: String?,
                    changeBoard: Boolean, board: String): List<GifItem> =
    items.map { item ->
        if (item.id !in ids) item else item.copy(
            categoryId = if (changeCategory) categoryId else item.categoryId,
            board = if (changeBoard) board.trim() else item.board)
    }

/** Déplace un élément dans l'ordre manuel (direction -1 = monter, +1 = descendre). */
fun moveInManualOrder(items: List<GifItem>, id: String, direction: Int): List<GifItem> {
    val ordered = items.sortedWith(compareBy({ it.manualOrder }, { -it.addedAt })).toMutableList()
    val index = ordered.indexOfFirst { it.id == id }
    if (index < 0) return items
    val target = index + direction
    if (target !in ordered.indices) return items
    val tmp = ordered[index]; ordered[index] = ordered[target]; ordered[target] = tmp
    val reindexed = ordered.mapIndexed { i, item -> item.copy(manualOrder = i) }
    val byId = reindexed.associateBy { it.id }
    return items.map { byId[it.id] ?: it }
}

fun cleanDisplayName(raw: String?): String {
    val base = (raw ?: "").substringAfterLast('/').substringBeforeLast('.').trim()
    return base.ifBlank { "GIF sans titre" }
}

/** Doublons probables : même URI, même lien source, ou même nom + même taille connue. */
fun findDuplicateIds(items: List<GifItem>): Set<String> {
    val active = items.filter { !it.trashed }
    val byUri = active.groupBy { it.uri }.values.filter { it.size > 1 }.flatten()
    val bySource = active.filter { it.sourceUrl.isNotBlank() }
        .groupBy { it.sourceUrl }.values.filter { it.size > 1 }.flatten()
    val byNameSize = active.filter { it.sizeBytes > 0 }
        .groupBy { normalizeSearch(it.name) to it.sizeBytes }.values
        .filter { it.size > 1 }.flatten()
    return (byUri + bySource + byNameSize).map { it.id }.toSet()
}

data class LibraryStats(val total: Int, val favorites: Int, val trashed: Int,
                        val videos: Int, val totalBytes: Long, val totalViews: Int,
                        val gifs: Int = 0, val links: Int = 0, val pinterest: Int = 0,
                        val boards: Int = 0, val totalDurationMs: Long = 0L)

fun libraryStats(items: List<GifItem>): LibraryStats {
    val active = items.filter { !it.trashed }
    return LibraryStats(
        total = active.size,
        favorites = active.count { it.favorite },
        trashed = items.count { it.trashed },
        videos = active.count { it.isVideo },
        totalBytes = active.sumOf { it.sizeBytes },
        totalViews = items.sumOf { it.viewCount },
        gifs = active.count { it.effectiveKind == "gif" },
        links = active.count { it.isLink },
        pinterest = active.count { it.isPinterest },
        boards = active.map { it.board }.filter { it.isNotBlank() }
            .distinctBy { it.lowercase() }.size,
        totalDurationMs = active.sumOf { it.durationMs }
    )
}

fun formatBytes(bytes: Long): String = when {
    bytes <= 0 -> "taille inconnue"
    bytes < 1024 -> "$bytes o"
    bytes < 1024 * 1024 -> "${bytes / 1024} Ko"
    else -> String.format(java.util.Locale.FRANCE, "%.1f Mo", bytes / 1048576.0)
}

fun formatDuration(ms: Long): String = when {
    ms <= 0 -> "durée inconnue"
    ms < 60_000 -> "${(ms + 999) / 1000} s"
    else -> "${ms / 60_000} min ${(ms % 60_000) / 1000} s"
}

fun allBoards(items: List<GifItem>): List<String> =
    items.filter { !it.trashed }.map { it.board.trim() }.filter { it.isNotBlank() }
        .distinctBy { it.lowercase() }.sortedBy { normalizeSearch(it) }

fun allTags(items: List<GifItem>): List<String> =
    items.filter { !it.trashed }.flatMap { it.tags.split(",") }
        .map { it.trim() }.filter { it.isNotBlank() }
        .distinctBy { normalizeSearch(it) }.sortedBy { normalizeSearch(it) }

// =====================================================================
// Pinterest — proprement, sans scraping ni contournement.
// LeafGIF ne lit pas Pinterest en cachette et ne télécharge pas les
// médias Pinterest : il reçoit ce que Pierre partage ou colle, classe
// le lien, et rouvre l'épingle dans Pinterest au toucher.
// =====================================================================

private val URL_REGEX = Regex("""https?://[^\s<>"')\]]+""")

fun extractUrls(text: String?): List<String> =
    if (text.isNullOrBlank()) emptyList()
    else URL_REGEX.findAll(text).map { it.value.trimEnd('.', ',', ';') }.distinct().toList()

fun hostOf(url: String): String = url.substringAfter("://", "")
    .substringBefore('/').substringBefore('?').lowercase().removePrefix("www.")

fun isPinterestUrl(url: String): Boolean {
    if (url.isBlank()) return false
    val host = hostOf(url)
    return host == "pin.it" || host == "pinterest.com" ||
        host.startsWith("pinterest.") || host.endsWith(".pinterest.com")
}

private fun urlExtension(url: String): String =
    url.substringBefore('?').substringBefore('#').substringAfterLast('.', "").lowercase()

/** Type déterminable depuis le lien seul, sans aller chercher la page.
 *  .gif/.webp animé -> gif, .mp4/.webm/.mov -> video, sinon lien classé. */
fun kindForUrl(url: String): String = when (urlExtension(url)) {
    "gif", "webp" -> "gif"
    "mp4", "webm", "mov", "m4v" -> "video"
    else -> "link"
}

/** Type MIME exact d'après l'extension du média direct (WebM ≠ MP4). */
fun mimeForUrl(url: String, kind: String): String = when (urlExtension(url)) {
    "webm" -> "video/webm"
    "mp4", "m4v" -> "video/mp4"
    "mov" -> "video/quicktime"
    "gif" -> "image/gif"
    "webp" -> "image/webp"
    else -> when (kind) { "video" -> "video/mp4"; "gif" -> "image/gif"
        else -> "application/x-leaf-link" }
}

/** Catégorie automatique quand le type est déterminable, sinon « Liens Pinterest ». */
fun suggestedCategoryForUrl(url: String): String = when {
    isPinterestUrl(url) && kindForUrl(url) == "gif" -> "Pinterest GIF"
    isPinterestUrl(url) && kindForUrl(url) == "video" -> "Pinterest vidéos"
    isPinterestUrl(url) -> "Liens Pinterest"
    kindForUrl(url) == "gif" -> "GIF partagés"
    kindForUrl(url) == "video" -> "Vidéos partagées"
    else -> "Liens partagés"
}

/** Titre donné par le partage (sujet ou première ligne sans lien).
 *  Jamais inventé : null si la source ne donne rien. */
fun titleFromSharedText(subject: String?, text: String?): String? {
    subject?.trim()?.takeIf { it.isNotBlank() && extractUrls(it).isEmpty() }?.let { return it }
    val firstLine = text?.lines()?.map { it.trim() }
        ?.firstOrNull { it.isNotBlank() && extractUrls(it).isEmpty() }
    return firstLine?.take(120)
}

// =====================================================================
// Fichier d'échange commun Leaf (LeafPinterestRecovery / LeafMeme / LeafGIF)
// {"format":"leaf-pinterest-exchange","version":1,"items":[{...}]}
// LeafGIF prend video/gif (+ liens), signale les images pour LeafMeme.
// =====================================================================

data class ExchangeItem(
    val type: String = "",
    val title: String = "",
    val description: String = "",
    val category: String = "",
    val board: String = "",
    val sourceUrl: String = "",
    val mediaUrl: String = "",
    val tags: String = "",
    val coverUrl: String = "",
    // 0.4.0 : identifiant stable + dimensions/durée/taille/auteur/licence,
    // pour afficher chaque vidéo entière dès l'import et trier pour de vrai.
    val id: String = "",
    val width: Int = 0,
    val height: Int = 0,
    val durationMs: Long = 0L,
    val sizeBytes: Long = 0L,
    val author: String = "",
    val license: String = ""
)

data class ImportReport(
    val addedVideos: Int = 0,
    val addedGifs: Int = 0,
    val addedLinks: Int = 0,
    val skippedImages: List<String> = emptyList(),
    val duplicates: Int = 0,
    val unreadable: Int = 0,
    val enriched: Int = 0
) {
    val added: Int get() = addedVideos + addedGifs + addedLinks
    fun summaryFr(): String = buildString {
        append("Import terminé : $added ajouté(s)")
        if (addedVideos > 0) append(", $addedVideos vidéo(s)")
        if (addedGifs > 0) append(", $addedGifs GIF")
        if (addedLinks > 0) append(", $addedLinks lien(s) classé(s)")
        append(".")
        if (duplicates > 0) append(" $duplicates déjà présent(s), non dupliqué(s).")
        if (enriched > 0) append(" $enriched déjà présent(s) enrichi(s) " +
            "(dimensions, durée, auteur, licence) sans toucher à ton rangement.")
        if (skippedImages.isNotEmpty()) append(
            " ${skippedImages.size} image(s) non importée(s) dans LeafGIF : " +
            "elles sont pour LeafMeme (rien n'est perdu, le fichier d'origine les garde).")
        if (unreadable > 0) append(" $unreadable élément(s) illisible(s) ignoré(s).")
    }
}

/** "video" / "gif" / "link" / "image" / "unknown" — depuis le type déclaré,
 *  sinon depuis l'extension du média, sinon lien si une source existe. */
fun classifyExchangeItem(e: ExchangeItem): String {
    val declared = e.type.trim().lowercase()
    return when {
        declared in setOf("video", "vidéo", "mp4", "webm", "mov") -> "video"
        declared in setOf("gif", "animated", "webp") -> "gif"
        declared in setOf("image", "photo", "picture", "jpg", "jpeg", "png") -> "image"
        declared in setOf("link", "lien", "pin") -> "link"
        else -> {
            val mediaKind = kindForUrl(e.mediaUrl)
            when {
                e.mediaUrl.isNotBlank() && mediaKind != "link" -> mediaKind
                e.sourceUrl.isNotBlank() || e.mediaUrl.isNotBlank() -> "link"
                else -> "unknown"
            }
        }
    }
}

/**
 * Convertit des éléments d'échange en éléments LeafGIF.
 * Titre/description/catégorie/tableau conservés tels que la source les donne,
 * jamais inventés (titre vide -> libellé générique selon le type).
 * Les images sont signalées dans le rapport, pas perdues en silence.
 * [categoryIdFor] crée ou retrouve la catégorie par nom (côté application).
 */
fun exchangeToGifItems(
    exchange: List<ExchangeItem>,
    existing: List<GifItem>,
    categoryIdFor: (String) -> String?,
    now: Long,
    newId: () -> String
): Pair<List<GifItem>, ImportReport> {
    val known = existing.flatMap {
        listOf(it.uri, it.sourceUrl, it.mediaUrl) }.filter { it.isNotBlank() }.toMutableSet()
    val knownExternalIds = existing.map { it.externalId }
        .filter { it.isNotBlank() }.toMutableSet()
    var order = (existing.maxOfOrNull { it.manualOrder } ?: -1) + 1
    val added = mutableListOf<GifItem>()
    var videos = 0; var gifs = 0; var links = 0; var duplicates = 0; var unreadable = 0
    val skippedImages = mutableListOf<String>()
    for (e in exchange) {
        val kind = classifyExchangeItem(e)
        if (kind == "image") {
            skippedImages.add(e.title.ifBlank { e.sourceUrl.ifBlank { "Image sans titre" } })
            continue
        }
        if (kind == "unknown") { unreadable++; continue }
        // Média direct lisible dans l'app quand le JSON le donne (vidéo/GIF
        // distant) ; sinon la page source reste l'adresse classée (lien,
        // épingle Pinterest). La page source est gardée dans sourceUrl.
        val uri = if (kind in setOf("video", "gif") && e.mediaUrl.isNotBlank())
            e.mediaUrl else e.sourceUrl.ifBlank { e.mediaUrl }
        if (uri.isBlank()) { unreadable++; continue }
        if (uri in known || (e.mediaUrl.isNotBlank() && e.mediaUrl in known) ||
            (e.sourceUrl.isNotBlank() && e.sourceUrl in known) ||
            (e.id.isNotBlank() && e.id in knownExternalIds)) {
            duplicates++; continue
        }
        val pinterest = isPinterestUrl(e.sourceUrl) || isPinterestUrl(e.mediaUrl)
        val categoryName = e.category.ifBlank {
            if (pinterest) suggestedCategoryForUrl(uri) else "" }
        added.add(GifItem(
            id = newId(),
            name = e.title.ifBlank {
                when (kind) {
                    "video" -> if (pinterest) "Vidéo Pinterest" else "Vidéo partagée"
                    "gif" -> if (pinterest) "GIF Pinterest" else "GIF partagé"
                    else -> if (pinterest) "Lien Pinterest" else "Lien partagé" } },
            uri = uri,
            mime = mimeForUrl(e.mediaUrl.ifBlank { uri }, kind),
            categoryId = if (categoryName.isBlank()) null else categoryIdFor(categoryName),
            addedAt = now, manualOrder = order++,
            description = e.description, sourceUrl = e.sourceUrl,
            mediaUrl = e.mediaUrl, board = e.board,
            source = if (pinterest) "pinterest" else "exchange", kind = kind,
            tags = e.tags, coverUrl = e.coverUrl,
            externalId = e.id, author = e.author, license = e.license,
            width = e.width, height = e.height,
            durationMs = e.durationMs, sizeBytes = e.sizeBytes
        ))
        known.add(uri)
        if (e.id.isNotBlank()) knownExternalIds.add(e.id)
        if (e.mediaUrl.isNotBlank()) known.add(e.mediaUrl)
        if (e.sourceUrl.isNotBlank()) known.add(e.sourceUrl)
        when (kind) { "video" -> videos++; "gif" -> gifs++; else -> links++ }
    }
    val enriched = exchangeMetadataUpdates(existing, exchange).size
    return added to ImportReport(videos, gifs, links, skippedImages, duplicates,
        unreadable, enriched)
}

/**
 * Enrichit les éléments DÉJÀ présents avec les métadonnées du fichier
 * réimporté (dimensions, durée, taille, miniature, auteur, licence,
 * identifiant stable) en ne remplissant que les cases vides.
 * Le rangement de Pierre n'est jamais touché : catégorie, tableau,
 * favori, note, ordre manuel et titre restent exactement comme il les a mis.
 */
fun exchangeMetadataUpdates(existing: List<GifItem>,
                            exchange: List<ExchangeItem>): List<GifItem> {
    fun matches(item: GifItem, e: ExchangeItem): Boolean =
        (e.id.isNotBlank() && item.externalId == e.id) ||
        (e.mediaUrl.isNotBlank() && (item.mediaUrl == e.mediaUrl || item.uri == e.mediaUrl)) ||
        (e.sourceUrl.isNotBlank() && (item.sourceUrl == e.sourceUrl || item.uri == e.sourceUrl))
    val updates = mutableListOf<GifItem>()
    for (item in existing) {
        val e = exchange.firstOrNull { matches(item, it) } ?: continue
        val updated = item.copy(
            externalId = item.externalId.ifBlank { e.id },
            author = item.author.ifBlank { e.author },
            license = item.license.ifBlank { e.license },
            coverUrl = item.coverUrl.ifBlank { e.coverUrl },
            description = item.description.ifBlank { e.description },
            tags = item.tags.ifBlank { e.tags },
            width = if (item.width > 0) item.width else e.width,
            height = if (item.height > 0) item.height else e.height,
            durationMs = if (item.durationMs > 0) item.durationMs else e.durationMs,
            sizeBytes = if (item.sizeBytes > 0) item.sizeBytes else e.sizeBytes
        )
        if (updated != item) updates.add(updated)
    }
    return updates
}

/** Export au format d'échange commun (vidéos, GIF et liens classés). */
fun toExchangeItems(items: List<GifItem>, categoryNameById: Map<String, String>): List<ExchangeItem> =
    items.filter { !it.trashed }.map { item ->
        ExchangeItem(
            type = when (item.effectiveKind) { "video" -> "video"; "gif" -> "gif"; else -> "link" },
            title = item.name,
            description = item.description,
            category = item.categoryId?.let { categoryNameById[it] } ?: "",
            board = item.board,
            sourceUrl = item.externalUrl,
            mediaUrl = item.mediaUrl.ifBlank {
                if (item.uri.startsWith("http")) item.uri else "" },
            tags = item.tags,
            coverUrl = item.coverUrl,
            id = item.externalId, width = item.width, height = item.height,
            durationMs = item.durationMs, sizeBytes = item.sizeBytes,
            author = item.author, license = item.license
        )
    }
