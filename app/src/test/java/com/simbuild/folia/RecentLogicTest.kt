package com.simbuild.folia

import com.simbuild.folia.data.RecentLogic
import com.simbuild.folia.model.RecentDocument
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecentLogicTest {

    private fun doc(uri: String, title: String = "a.pdf", size: Long = 100, page: Int = 0, time: Long = 0, fav: Boolean = false) =
        RecentDocument(uriString = uri, title = title, format = "PDF", lastReadPage = page, pageCount = 10, lastReadTime = time, fileSize = size, isFavorite = fav)

    private val storage = "content://com.android.externalstorage.documents/document/primary%3ADownload%2Fa.pdf"

    @Test
    fun openingTheSameDocumentFiveTimesKeepsOneEntry() {
        var list = emptyList<RecentDocument>()
        for (i in 1..5) list = RecentLogic.upsert(list, doc(storage), now = i * 1000L)
        assertEquals(1, list.size)
        assertEquals(5000L, list[0].lastReadTime)
    }

    @Test
    fun equivalentUrisOfOneFileAreTheSameDocument() {
        val variants = listOf(
            storage,
            "content://com.android.externalstorage.documents/document/primary:Download/a.pdf",
            "content://com.android.externalstorage.documents/tree/primary%3ADownload/document/primary%3ADownload%2Fa.pdf",
            "CONTENT://Com.Android.ExternalStorage.Documents/document/primary%3ADownload%2Fa.pdf?x=1#frag",
            "file:///storage/emulated/0/Download/a.pdf",
            "file:///sdcard/Download/a.pdf"
        )
        var list = emptyList<RecentDocument>()
        variants.forEachIndexed { i, uri -> list = RecentLogic.upsert(list, doc(uri), now = i + 1L) }
        assertEquals(1, list.size)
        // The newest URI (freshest permission grant) is the one kept
        assertEquals(variants.last(), list[0].uriString)
    }

    @Test
    fun distinctFilesStayDistinctAndLatestIsFirst() {
        var list = emptyList<RecentDocument>()
        val a = "content://com.android.externalstorage.documents/document/primary%3ADownload%2Fa.pdf"
        val b = "content://com.android.externalstorage.documents/document/primary%3ADownload%2Fb.pdf"
        val c = "content://com.android.providers.media.documents/document/document%3A42"
        list = RecentLogic.upsert(list, doc(a, "a.pdf"), 1)
        list = RecentLogic.upsert(list, doc(b, "b.pdf"), 2)
        list = RecentLogic.upsert(list, doc(c, "c.pdf"), 3)
        assertEquals(listOf(c, b, a), list.map { it.uriString })
        // Reopening the oldest moves it to the top without adding an entry
        list = RecentLogic.upsert(list, doc(a, "a.pdf"), 4)
        assertEquals(listOf(a, c, b), list.map { it.uriString })
    }

    @Test
    fun sameNameInDifferentFoldersIsNotMerged() {
        val one = "content://com.android.externalstorage.documents/document/primary%3AWork%2Fa.pdf"
        val two = "content://com.android.externalstorage.documents/document/primary%3AHome%2Fa.pdf"
        val list = RecentLogic.upsert(RecentLogic.upsert(emptyList(), doc(one), 1), doc(two), 2)
        assertEquals(2, list.size)
    }

    @Test
    fun opaqueUrisFallBackToNameAndSize() {
        val first = "content://mail.attachments/cache/1234/a.pdf"
        val second = "content://mail.attachments/cache/9999/a.pdf"
        assertTrue(RecentLogic.isOpaque(first))
        var list = RecentLogic.upsert(emptyList(), doc(first, "a.pdf", size = 500), 1)
        list = RecentLogic.upsert(list, doc(second, "a.pdf", size = 500), 2)
        assertEquals(1, list.size)
        // Different size means a different file
        list = RecentLogic.upsert(list, doc("content://mail.attachments/cache/5/a.pdf", "a.pdf", size = 600), 3)
        assertEquals(2, list.size)
        // A stable document id is never merged by name and size
        val stable = RecentLogic.upsert(list, doc(storage, "a.pdf", size = 500), 4)
        assertEquals(3, stable.size)
        assertFalse(RecentLogic.isOpaque(storage))
    }

    @Test
    fun upsertKeepsFavouriteAndSetsProgress() {
        var list = RecentLogic.upsert(emptyList(), doc(storage, fav = true, page = 3), 1)
        list = RecentLogic.upsert(list, doc(storage, page = 7), 2)
        assertEquals(1, list.size)
        assertTrue(list[0].isFavorite)
        assertEquals(7, list[0].lastReadPage)
    }

    @Test
    fun normalizeCollapsesDuplicatesFromOlderVersions() {
        val stored = listOf(
            doc(storage, time = 10, page = 1),
            doc("file:///storage/emulated/0/Download/a.pdf", time = 30, page = 5, fav = true),
            doc("content://com.android.externalstorage.documents/document/primary%3ADownload%2Fb.pdf", title = "b.pdf", time = 20)
        )
        val result = RecentLogic.normalize(stored)
        assertEquals(2, result.size)
        assertEquals(5, result[0].lastReadPage)
        assertTrue(result[0].isFavorite)
        assertEquals("b.pdf", result[1].title)
    }

    @Test
    fun listIsCappedDroppingOldestNonFavourites() {
        var list = emptyList<RecentDocument>()
        for (i in 1..(RecentLogic.MAX_RECENTS + 5)) {
            list = RecentLogic.upsert(list, doc("content://p.documents/document/id$i", "f$i.pdf", fav = i == 1), i.toLong())
        }
        assertEquals(RecentLogic.MAX_RECENTS, list.size)
        assertTrue(list.any { it.title == "f1.pdf" })
        assertFalse(list.any { it.title == "f2.pdf" })
        assertEquals("f${RecentLogic.MAX_RECENTS + 5}.pdf", list[0].title)
    }

    @Test
    fun findAndSameUriUseIdentity() {
        val list = RecentLogic.upsert(emptyList(), doc(storage), 1)
        assertEquals(storage, RecentLogic.find(list, "file:///storage/emulated/0/Download/a.pdf")?.uriString)
        assertTrue(RecentLogic.sameUri(storage, "file:///sdcard/Download/a.pdf"))
        assertNull(RecentLogic.find(list, "file:///sdcard/Download/other.pdf"))
    }

    @Test
    fun malformedAndEncodedInputDoesNotThrow() {
        RecentLogic.identityKey("")
        RecentLogic.identityKey("not a uri")
        RecentLogic.identityKey("content://auth/document/100%")
        RecentLogic.identityKey("content://auth/document/%ZZ%4")
        assertEquals(
            RecentLogic.identityKey("content://auth/document/caf%C3%A9.pdf"),
            RecentLogic.identityKey("content://auth/document/café.pdf")
        )
    }
}
