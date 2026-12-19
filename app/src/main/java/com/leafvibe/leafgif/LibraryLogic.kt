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
    val localPath: String? = null
) {
    val isVideo: Boolean get() = mime.startsWith("video/")
}

data class GifCategory(val id: String, val name: String, val colorArgb: Int)

enum class SortMode(val label: String) {
    MANUAL("Mon ordre"), DATE_DESC("Plus récents"), DATE_ASC("Plus anciens"),
    NAME("Nom (A → Z)"), FAVORITES("Favoris d'abord")
}

fun normalizeSearch(s: String): String =
    Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "")

fun filterAndSort(
    items: List<GifItem>,
    query: String,
    categoryId: String?,          // null = toutes, "fav" = favoris, "trash" = corbeille
    sort: SortMode
): List<GifItem> {
    val q = normalizeSearch(query.trim())
    val filtered = items.filter { item ->
        val inScope = when (categoryId) {
            "trash" -> item.trashed
            "fav" -> !item.trashed && item.favorite
            null -> !item.trashed
            else -> !item.trashed && item.categoryId == categoryId
        }
        inScope && (q.isEmpty() ||
            normalizeSearch(item.name).contains(q) ||
            normalizeSearch(item.tags).contains(q))
    }
    return when (sort) {
        SortMode.MANUAL -> filtered.sortedWith(compareBy({ it.manualOrder }, { -it.addedAt }))
        SortMode.DATE_DESC -> filtered.sortedByDescending { it.addedAt }
        SortMode.DATE_ASC -> filtered.sortedBy { it.addedAt }
        SortMode.NAME -> filtered.sortedBy { normalizeSearch(it.name) }
        SortMode.FAVORITES -> filtered.sortedWith(
            compareByDescending<GifItem> { it.favorite }.thenByDescending { it.addedAt })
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
