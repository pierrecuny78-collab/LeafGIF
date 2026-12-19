package com.leafvibe.leafgif

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryLogicTest {
    private val items = listOf(
        GifItem(id = "1", name = "Chat étonné", uri = "content://a", addedAt = 100, manualOrder = 0),
        GifItem(id = "2", name = "Danse", uri = "content://b", addedAt = 300, manualOrder = 1,
            favorite = true, categoryId = "humour", tags = "fête"),
        GifItem(id = "3", name = "Ancien", uri = "content://c", addedAt = 200, manualOrder = 2,
            trashed = true)
    )

    @Test fun searchIgnoresAccents() {
        assertEquals(listOf("1"), filterAndSort(items, "etonne", null, SortMode.MANUAL).map { it.id })
        assertEquals(listOf("2"), filterAndSort(items, "fete", null, SortMode.MANUAL).map { it.id })
    }

    @Test fun scopesExcludeTrash() {
        assertEquals(setOf("1", "2"),
            filterAndSort(items, "", null, SortMode.MANUAL).map { it.id }.toSet())
        assertEquals(listOf("3"), filterAndSort(items, "", "trash", SortMode.MANUAL).map { it.id })
        assertEquals(listOf("2"), filterAndSort(items, "", "fav", SortMode.MANUAL).map { it.id })
        assertEquals(listOf("2"), filterAndSort(items, "", "humour", SortMode.MANUAL).map { it.id })
    }

    @Test fun sorts() {
        assertEquals(listOf("2", "1"),
            filterAndSort(items, "", null, SortMode.DATE_DESC).map { it.id })
        assertEquals(listOf("1", "2"),
            filterAndSort(items, "", null, SortMode.NAME).map { it.id })
        assertEquals(listOf("2", "1"),
            filterAndSort(items, "", null, SortMode.FAVORITES).map { it.id })
    }

    @Test fun manualMove() {
        val moved = moveInManualOrder(items, "1", 1)
        assertEquals(listOf("2", "1", "3"),
            moved.sortedBy { it.manualOrder }.map { it.id })
        assertEquals(items, moveInManualOrder(items, "1", -1))
    }

    @Test fun subcategoriesRecentAndSizeSort() {
        val list = listOf(
            GifItem(id = "a", name = "A", uri = "content://a", categoryId = "parent",
                sizeBytes = 300, lastViewedAt = 10, viewCount = 1),
            GifItem(id = "b", name = "B", uri = "content://b", categoryId = "enfant",
                sizeBytes = 100, lastViewedAt = 20, viewCount = 5),
            GifItem(id = "c", name = "C", uri = "content://c", sizeBytes = 200))
        assertEquals(setOf("a", "b"), filterAndSort(list, "", "parent",
            SortMode.MANUAL, setOf("enfant")).map { it.id }.toSet())
        assertEquals(listOf("b", "a"), filterAndSort(list, "", "recent",
            SortMode.MOST_VIEWED).map { it.id })
        assertEquals(listOf("a", "c", "b"), filterAndSort(list, "", null,
            SortMode.SIZE_DESC).map { it.id })
    }

    @Test fun duplicatesAndStats() {
        val list = listOf(
            GifItem(id = "a", name = "Chat", uri = "content://x", sizeBytes = 100, favorite = true),
            GifItem(id = "b", name = "Chat", uri = "content://y", sizeBytes = 100),
            GifItem(id = "c", name = "Chien", uri = "content://z", mime = "video/mp4",
                sizeBytes = 2048, trashed = true))
        assertEquals(setOf("a", "b"), findDuplicateIds(list))
        val s = libraryStats(list)
        assertEquals(2, s.total); assertEquals(1, s.favorites); assertEquals(1, s.trashed)
        assertEquals("2 Ko", formatBytes(2048))
    }

    @Test fun displayName() {
        assertEquals("mon gif", cleanDisplayName("dossier/mon gif.gif"))
        assertTrue(cleanDisplayName(null).isNotBlank())
    }
}
