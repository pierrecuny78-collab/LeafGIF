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
    val viewCount: Int = 0
) {
    val isVideo: Boolean get() = mime.startsWith("video/")
}

data class GifCategory(val id: String, val name: String, val colorArgb: Int, val parentId: String? = null)

enum class SortMode(val label: String) {
    MANUAL("Mon ordre"), DATE_DESC("Plus récents"), DATE_ASC("Plus anciens"),
    NAME("Nom (A → Z)"), FAVORITES("Favoris d'abord"),
    SIZE_DESC("Plus lourds"), SIZE_ASC("Plus légers"), MOST_VIEWED("Plus regardés")
}

fun normalizeSearch(s: String): String =
    Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "")

fun filterAndSort(
    items: List<GifItem>,
    query: String,
    categoryId: String?, // null = toutes, "fav", "trash", "recent", sinon id de catégorie
    sort: SortMode,
    childCategoryIds: Set<String> = emptySet()
): List<GifItem> {
    val q = normalizeSearch(query.trim())
    val filtered = items.filter { item ->
        val inScope = when (categoryId) {
            "trash" -> item.trashed
            "fav" -> !item.trashed && item.favorite
            "recent" -> !item.trashed && item.lastViewedAt > 0
            null -> !item.trashed
            else -> !item.trashed && (item.categoryId == categoryId ||
                item.categoryId in childCategoryIds)
        }
        inScope && (q.isEmpty() ||
            normalizeSearch(item.name).contains(q) ||
            normalizeSearch(item.tags).contains(q) ||
            normalizeSearch(item.note).contains(q))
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
    }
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

/** Doublons probables : même URI, ou même nom + même taille connue. */
fun findDuplicateIds(items: List<GifItem>): Set<String> {
    val active = items.filter { !it.trashed }
    val byUri = active.groupBy { it.uri }.values.filter { it.size > 1 }.flatten()
    val byNameSize = active.filter { it.sizeBytes > 0 }
        .groupBy { normalizeSearch(it.name) to it.sizeBytes }.values
        .filter { it.size > 1 }.flatten()
    return (byUri + byNameSize).map { it.id }.toSet()
}

data class LibraryStats(val total: Int, val favorites: Int, val trashed: Int,
                        val videos: Int, val totalBytes: Long, val totalViews: Int)

fun libraryStats(items: List<GifItem>): LibraryStats = LibraryStats(
    total = items.count { !it.trashed },
    favorites = items.count { !it.trashed && it.favorite },
    trashed = items.count { it.trashed },
    videos = items.count { !it.trashed && it.isVideo },
    totalBytes = items.filter { !it.trashed }.sumOf { it.sizeBytes },
    totalViews = items.sumOf { it.viewCount }
)

fun formatBytes(bytes: Long): String = when {
    bytes <= 0 -> "taille inconnue"
    bytes < 1024 -> "$bytes o"
    bytes < 1024 * 1024 -> "${bytes / 1024} Ko"
    else -> String.format(java.util.Locale.FRANCE, "%.1f Mo", bytes / 1048576.0)
}
