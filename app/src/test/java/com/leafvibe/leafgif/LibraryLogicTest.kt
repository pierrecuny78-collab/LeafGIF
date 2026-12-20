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

    @Test fun pinterestUrlsAndKinds() {
        assertTrue(isPinterestUrl("https://pin.it/abc123"))
        assertTrue(isPinterestUrl("https://www.pinterest.fr/pin/123/"))
        assertTrue(isPinterestUrl("https://pinterest.com/pin/123/"))
        assertEquals(false, isPinterestUrl("https://example.com/pin/123"))
        assertEquals("gif", kindForUrl("https://i.pinimg.com/originals/x.gif"))
        assertEquals("video", kindForUrl("https://v.pinimg.com/videos/x.mp4?foo=1"))
        assertEquals("link", kindForUrl("https://pin.it/abc123"))
        assertEquals("Liens Pinterest", suggestedCategoryForUrl("https://pin.it/abc123"))
        assertEquals("Pinterest vidéos",
            suggestedCategoryForUrl("https://www.pinterest.com/x.mp4"))
        assertEquals(listOf("https://pin.it/abc123"),
            extractUrls("Regarde ça https://pin.it/abc123."))
        assertEquals("Mon épingle",
            titleFromSharedText(null, "Mon épingle\nhttps://pin.it/abc123"))
        assertEquals(null, titleFromSharedText(null, "https://pin.it/abc123"))
    }

    @Test fun exchangeImportKeepsMetadataAndReportsImages() {
        val exchange = listOf(
            ExchangeItem(type = "video", title = "Danse", description = "desc",
                category = "Humour", board = "Mes vidéos",
                sourceUrl = "https://www.pinterest.com/pin/1/",
                mediaUrl = "https://v.pinimg.com/x.mp4"),
            ExchangeItem(type = "gif", title = "", board = "Réactions",
                sourceUrl = "https://pin.it/xyz"),
            ExchangeItem(type = "image", title = "Photo pour LeafMeme",
                sourceUrl = "https://www.pinterest.com/pin/2/"),
            ExchangeItem(type = "", title = "Sans lien"),
            ExchangeItem(type = "video", title = "Doublon",
                sourceUrl = "https://www.pinterest.com/pin/1/")
        )
        var n = 0
        val (added, report) = exchangeToGifItems(exchange, emptyList(),
            categoryIdFor = { "cat-$it" }, now = 1000L, newId = { "id-${n++}" })
        assertEquals(2, added.size)
        assertEquals(1, report.addedVideos); assertEquals(1, report.addedGifs)
        assertEquals(listOf("Photo pour LeafMeme"), report.skippedImages)
        assertEquals(1, report.duplicates); assertEquals(1, report.unreadable)
        val video = added.first { it.effectiveKind == "video" }
        assertEquals("Danse", video.name); assertEquals("desc", video.description)
        assertEquals("Mes vidéos", video.board); assertEquals("cat-Humour", video.categoryId)
        assertTrue(video.isPinterest)
        assertTrue(report.summaryFr().contains("LeafMeme"))
        // Export aller-retour au format commun
        val back = toExchangeItems(added, mapOf("cat-Humour" to "Humour"))
        assertEquals("video", back[0].type); assertEquals("Humour", back[0].category)
        assertEquals("Mes vidéos", back[0].board)
    }

    @Test fun advancedFiltersAndSearch() {
        val list = listOf(
            GifItem(id = "a", name = "Chat", uri = "content://a", sizeBytes = 500_000,
                durationMs = 5_000, board = "Animaux", tags = "drôle, chat"),
            GifItem(id = "b", name = "Danse vidéo", uri = "https://pin.it/x",
                mime = "application/x-leaf-link", kind = "link", source = "pinterest",
                description = "chorégraphie", board = "Danse"),
            GifItem(id = "c", name = "Long film", uri = "content://c", mime = "video/mp4",
                sizeBytes = 50_000_000, durationMs = 120_000))
        assertEquals(listOf("b"), filterAndSort(list, "choregraphie danse", null,
            SortMode.MANUAL).map { it.id })
        assertEquals(listOf("b"), filterAndSort(list, "", null, SortMode.MANUAL,
            typeFilter = TypeFilter.PINTEREST).map { it.id })
        assertEquals(listOf("a"), filterAndSort(list, "", null, SortMode.MANUAL,
            board = "animaux", tag = "drole").map { it.id })
        assertEquals(listOf("c"), filterAndSort(list, "", null, SortMode.MANUAL,
            sizeFilter = SizeFilter.LARGE, durationFilter = DurationFilter.LONG).map { it.id })
        assertEquals(listOf("b"), filterAndSort(list, "", null, SortMode.MANUAL,
            durationFilter = DurationFilter.UNKNOWN).map { it.id })
        assertEquals(listOf("c", "a", "b"), filterAndSort(list, "", null,
            SortMode.DURATION_DESC).map { it.id })
        assertEquals(listOf("Animaux", "Danse"), allBoards(list))
        assertTrue(allTags(list).contains("drôle"))
        val s = libraryStats(list)
        assertEquals(1, s.links); assertEquals(1, s.pinterest); assertEquals(2, s.boards)
        assertEquals("5 s", formatDuration(4_200)); assertEquals("2 min 0 s", formatDuration(120_000))
    }

    @Test fun remoteJsonMediaIsPlayableInApp() {
        // JSON d'échange distant : page source + URL directe + miniature.
        // L'élément doit se lire dans LeafGIF (uri = média direct), avec
        // type exact (WebM), étiquettes et miniature conservées.
        val exchange = listOf(
            ExchangeItem(type = "video", title = "Chat qui joue",
                description = "desc", category = "Animaux",
                sourceUrl = "https://commons.wikimedia.org/wiki/File:Chat.webm",
                mediaUrl = "https://upload.wikimedia.org/chat.webm",
                tags = "chat, drôle",
                coverUrl = "https://thumb.wikimedia.org/chat.jpg"),
            ExchangeItem(type = "gif", title = "Terre qui tourne",
                category = "Espace",
                sourceUrl = "https://commons.wikimedia.org/wiki/File:Terre.gif",
                mediaUrl = "https://upload.wikimedia.org/terre.gif",
                tags = "terre, espace"),
            // Pinterest : jamais de média téléchargé, l'épingle reste classée.
            ExchangeItem(type = "video", title = "Épingle",
                sourceUrl = "https://www.pinterest.com/pin/9/",
                mediaUrl = "https://v.pinimg.com/x.mp4")
        )
        var n = 0
        val (added, report) = exchangeToGifItems(exchange, emptyList(),
            categoryIdFor = { "cat-$it" }, now = 1000L, newId = { "id-${n++}" })
        assertEquals(3, added.size); assertEquals(2, report.addedVideos)
        assertEquals(1, report.addedGifs)
        val video = added[0]
        assertEquals("https://upload.wikimedia.org/chat.webm", video.uri)
        assertEquals(video.uri, video.playableUrl)
        assertEquals("video/webm", video.mime)
        assertEquals("chat, drôle", video.tags)
        assertEquals("https://thumb.wikimedia.org/chat.jpg", video.coverUrl)
        assertTrue(video.isRemoteMedia)
        assertEquals("image/gif", added[1].mime)
        assertTrue(added[1].isRemoteMedia)
        val pin = added[2]
        assertTrue(pin.isPinterest)
        assertEquals(false, pin.isRemoteMedia)
        assertEquals("https://www.pinterest.com/pin/9/", pin.externalUrl)
        // Aller-retour export : étiquettes et miniature conservées.
        val back = toExchangeItems(added, mapOf("cat-Animaux" to "Animaux"))
        assertEquals("chat, drôle", back[0].tags)
        assertEquals("https://thumb.wikimedia.org/chat.jpg", back[0].coverUrl)
        assertEquals("video/webm", mimeForUrl("https://x/y.WEBM?z=1", "video"))
        assertEquals("video/mp4", mimeForUrl("https://x/y.mp4", "video"))
    }

    @Test fun mediaAspectEntier() {
        // Vidéo paysage 16/9, portrait 9/16, bornes, replis par type.
        assertEquals(16f/9f, mediaAspect(GifItem(id="a",name="x",uri="u",
            mime="video/mp4",kind="video",width=854,height=480)), 0.01f)
        assertEquals(0.5625f, mediaAspect(GifItem(id="b",name="x",uri="u",
            mime="video/mp4",kind="video",width=480,height=854)), 0.01f)
        assertEquals(16f/9f, mediaAspect(GifItem(id="c",name="x",uri="u",
            mime="video/mp4",kind="video")), 0.01f)
        assertEquals(4f/3f, mediaAspect(GifItem(id="d",name="x",uri="u")), 0.01f)
        assertEquals(1.5f, mediaAspect(GifItem(id="e",name="x",uri="u"), 600, 400), 0.01f)
        assertTrue(mediaAspect(GifItem(id="f",name="x",uri="u",width=4000,height=100)) <= 2.4f)
        assertTrue(mediaAspect(GifItem(id="g",name="x",uri="u",width=100,height=4000)) >= 0.45f)
    }

    @Test fun trisCategoriesTableauxAleatoire() {
        val list = listOf(
            GifItem(id="1",name="Zèbre",uri="u1",categoryId="animaux",board="B",addedAt=10),
            GifItem(id="2",name="Chat",uri="u2",categoryId="animaux",board="A",addedAt=20),
            GifItem(id="3",name="Mer",uri="u3",categoryId="nature",board="A",addedAt=30),
            GifItem(id="4",name="Sans",uri="u4",addedAt=40))
        val names = mapOf("animaux" to "Animaux", "nature" to "Nature")
        assertEquals(listOf("1","4","3","2"),
            filterAndSort(list,"",null,SortMode.NAME_DESC).map{it.id})
        val byCat = filterAndSort(list,"",null,SortMode.CATEGORY,
            categoryNames=names).map{it.id}
        assertEquals("4", byCat.last()) // sans catégorie à la fin
        assertEquals(setOf("1","2"), byCat.take(2).toSet())
        assertEquals("Sans catégorie",
            groupLabelFor(list[3], SortMode.CATEGORY, names))
        assertEquals("Animaux", groupLabelFor(list[0], SortMode.CATEGORY, names))
        val byBoard = filterAndSort(list,"",null,SortMode.BOARD).map{it.id}
        assertEquals("4", byBoard.last())
        // Aléatoire stable pour une même graine, différent avec une autre.
        val r1 = filterAndSort(list,"",null,SortMode.RANDOM,randomSeed=7).map{it.id}
        val r2 = filterAndSort(list,"",null,SortMode.RANDOM,randomSeed=7).map{it.id}
        assertEquals(r1, r2); assertEquals(setOf("1","2","3","4"), r1.toSet())
    }

    @Test fun rangementLotEtOrdreVisible() {
        val list = listOf(
            GifItem(id="1",name="A",uri="u1",manualOrder=0,favorite=true,note="ma note"),
            GifItem(id="2",name="B",uri="u2",manualOrder=1,categoryId="x"),
            GifItem(id="3",name="C",uri="u3",manualOrder=2))
        val ranged = assignSelection(list, setOf("1","3"),
            changeCategory=true, categoryId="animaux",
            changeBoard=true, board="Mes préférées")
        assertEquals("animaux", ranged[0].categoryId)
        assertEquals("Mes préférées", ranged[2].board)
        assertEquals("x", ranged[1].categoryId) // non sélectionné intact
        assertTrue(ranged[0].favorite); assertEquals("ma note", ranged[0].note)
        val cleared = assignSelection(ranged, setOf("1"),
            changeCategory=true, categoryId=null, changeBoard=false, board="")
        assertEquals(null, cleared[0].categoryId)
        assertEquals("Mes préférées", cleared[0].board) // tableau non touché
        // Monter dans l'ordre visible (3 avant 1, 2 caché par le filtre)
        val moved = moveInVisibleOrder(list, listOf("1","3"), "3", -1)
        assertTrue(moved.first{it.id=="3"}.manualOrder <
            moved.first{it.id=="1"}.manualOrder)
        assertEquals(1, moved.first{it.id=="2"}.manualOrder)
        val first = moveToVisibleEdge(list, listOf("1","2","3"), "3", true)
        assertEquals(listOf("3","1","2"),
            first.sortedBy{it.manualOrder}.map{it.id})
        val last = moveToVisibleEdge(list, listOf("1","2","3"), "1", false)
        assertEquals(listOf("2","3","1"),
            last.sortedBy{it.manualOrder}.map{it.id})
    }

    @Test fun reimportEnrichitSansPerteNiDoublon() {
        val existing = listOf(GifItem(id="perso",name="Mon titre",uri="https://x/v.webm",
            mediaUrl="https://x/v.webm",sourceUrl="https://commons/File:V.webm",
            categoryId="ma-cat",board="Mon tableau",favorite=true,note="à garder",
            manualOrder=5,kind="video",mime="video/webm"))
        val exchange = listOf(ExchangeItem(type="video",title="Titre source",
            category="Animaux",board="Wikimedia",
            sourceUrl="https://commons/File:V.webm",mediaUrl="https://x/v.webm",
            coverUrl="https://x/c.jpg",id="commons-123",width=854,height=480,
            durationMs=12000,sizeBytes=999,author="Auteur",license="CC BY 4.0"))
        var n=0
        val (added, report) = exchangeToGifItems(exchange, existing,
            categoryIdFor={it}, now=1000L, newId={"id-${n++}"})
        assertEquals(0, added.size); assertEquals(1, report.duplicates)
        assertEquals(1, report.enriched)
        val updates = exchangeMetadataUpdates(existing, exchange)
        assertEquals(1, updates.size)
        val u = updates[0]
        assertEquals("Mon titre", u.name); assertEquals("ma-cat", u.categoryId)
        assertEquals("Mon tableau", u.board); assertTrue(u.favorite)
        assertEquals("à garder", u.note); assertEquals(5, u.manualOrder)
        assertEquals(854, u.width); assertEquals(480, u.height)
        assertEquals(12000L, u.durationMs); assertEquals("commons-123", u.externalId)
        assertEquals("Auteur", u.author); assertEquals("CC BY 4.0", u.license)
        // Nouvel élément : métadonnées complètes dès l'import.
        val (fresh, _) = exchangeToGifItems(exchange, emptyList(),
            categoryIdFor={it}, now=1000L, newId={"id-${n++}"})
        assertEquals(854, fresh[0].width); assertEquals("commons-123", fresh[0].externalId)
        // Doublon par identifiant stable même si l'URL a changé.
        val (again, rep2) = exchangeToGifItems(
            listOf(exchange[0].copy(mediaUrl="https://x/autre.webm",
                sourceUrl="https://commons/File:Autre.webm")),
            listOf(u), categoryIdFor={it}, now=1000L, newId={"id-${n++}"})
        assertEquals(0, again.size); assertEquals(1, rep2.duplicates)
    }

    @Test fun oldItemsDeriveKind() {
        assertEquals("gif", GifItem(id = "1", name = "x", uri = "content://a").effectiveKind)
        assertEquals("video", GifItem(id = "2", name = "x", uri = "content://b",
            mime = "video/mp4").effectiveKind)
        assertEquals("link", GifItem(id = "3", name = "x",
            uri = "https://pin.it/abc").effectiveKind)
    }
}
