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

    @Test fun displayName() {
        assertEquals("mon gif", cleanDisplayName("dossier/mon gif.gif"))
        assertTrue(cleanDisplayName(null).isNotBlank())
    }
}
