package com.simbuild.folia.engine

import android.graphics.Bitmap
import com.artifex.mupdf.fitz.Document
import com.artifex.mupdf.fitz.Matrix
import com.artifex.mupdf.fitz.Outline
import com.artifex.mupdf.fitz.StructuredText
import com.artifex.mupdf.fitz.android.AndroidDrawDevice

/**
 * MuPDF engine implementation for Folia:
 * - PDF, XPS, OpenXPS, EPUB, MOBI, FB2, CBZ, and HTML documents
 * - TOC outline navigation
 * - In-document text search
 * - Password authentication
 * - High-speed native page rendering and text reflow
 */
class MuPdfEngine private constructor(
    private val doc: Document,
    override val title: String,
    override val format: String,
    override val fileSize: Long,
    override val supportStatus: SupportLevel = SupportLevel.NATIVE_RENDERING
) : DocEngine {

    private val lock = Any()

    override val isReflowable: Boolean = doc.isReflowable

    @Volatile
    override var pageCount: Int = doc.countPages()
        private set

    override fun pageSize(index: Int): Pair<Float, Float> = synchronized(lock) {
        val page = doc.loadPage(index)
        try {
            val b = page.bounds
            (b.x1 - b.x0) to (b.y1 - b.y0)
        } finally {
            page.destroy()
        }
    }

    override fun render(index: Int, widthPx: Int): Bitmap = synchronized(lock) {
        require(widthPx > 0) { "Page width must be positive." }
        val safeWidthPx = widthPx.coerceAtMost(MAX_RENDER_WIDTH_PX)
        val page = doc.loadPage(index)
        try {
            val b = page.bounds
            val pageWidth = b.x1 - b.x0
            require(pageWidth.isFinite() && pageWidth > 0f) { "Document page has invalid dimensions." }
            val scale = safeWidthPx / pageWidth
            AndroidDrawDevice.drawPage(page, Matrix(scale))
        } finally {
            page.destroy()
        }
    }

    override fun relayout(widthPt: Float, heightPt: Float, fontSizePt: Float) {
        if (!isReflowable) return
        require(widthPt.isFinite() && widthPt > 0f) { "Layout width must be positive." }
        require(heightPt.isFinite() && heightPt > 0f) { "Layout height must be positive." }
        require(fontSizePt.isFinite() && fontSizePt > 0f) { "Font size must be positive." }
        synchronized(lock) {
            doc.layout(widthPt, heightPt, fontSizePt)
            pageCount = doc.countPages()
        }
    }

    override fun extractText(index: Int): String? = synchronized(lock) {
        try {
            val page = doc.loadPage(index)
            try {
                extractPlainText(page.toStructuredText())
            } finally {
                page.destroy()
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Build text from MuPDF's public structured-text block/line/character API.
     * This is compatible with the pinned MuPDF 1.25.2 artifact, which doesn't
     * expose StructuredText.asText() in its Java bindings.
     */
    private fun extractPlainText(structuredText: StructuredText?): String? {
        if (structuredText == null) return null
        return try {
            buildString {
                for (block in structuredText.blocksOrEmpty()) {
                    for (line in block.lines) {
                        for (character in line.chars) {
                            appendCodePoint(character.c)
                        }
                        append('\n')
                    }
                    append('\n')
                }
            }.takeIf { it.isNotBlank() }
        } finally {
            structuredText.destroy()
        }
    }

    private fun StructuredText.blocksOrEmpty(): Array<StructuredText.TextBlock> =
        getBlocks() ?: emptyArray()

    override fun tableOfContents(): List<TocItem> = synchronized(lock) {
        val list = mutableListOf<TocItem>()
        try {
            doc.loadOutline()?.let { outlines ->
                collectOutlines(outlines, 0, list)
            }
        } catch (_: Exception) {}
        list
    }

    private fun collectOutlines(outlines: Array<Outline>, level: Int, list: MutableList<TocItem>) {
        for (outline in outlines) {
            val title = outline.title?.takeIf { it.isNotBlank() } ?: "Chapter"
            // MuPDF exposes outline destinations as URIs rather than a page property.
            // Parse common internal "#page=N" destinations; unknown links safely default to page 0.
            val page = outline.uri
                ?.let { Regex("(?:page=|#)(\\d+)", RegexOption.IGNORE_CASE).find(it)?.groupValues?.get(1)?.toIntOrNull() }
                ?.minus(1)
                ?.coerceAtLeast(0) ?: 0
            list.add(TocItem(title = title, page = page, level = level))
            outline.down?.let { children -> collectOutlines(children, level + 1, list) }
        }
    }

    override fun search(query: String): List<SearchResult> = synchronized(lock) {
        val needle = query.trim().take(MAX_SEARCH_QUERY_LENGTH)
        if (needle.isBlank()) return emptyList()

        val results = mutableListOf<SearchResult>()
        val total = pageCount
        for (i in 0 until total) {
            try {
                val page = doc.loadPage(i)
                try {
                    val matches = page.search(needle)
                    if (matches != null && matches.isNotEmpty()) {
                        val text = extractPlainText(page.toStructuredText()).orEmpty()
                        results.add(
                            SearchResult(
                                page = i,
                                snippet = createSnippet(text, needle)
                                    ?: "Match on page ${i + 1} (${matches.size} occurrences)",
                                matchIndex = results.size
                            )
                        )
                    }
                } finally {
                    page.destroy()
                }
            } catch (_: Exception) {}
        }
        return results
    }

    private fun createSnippet(text: String, query: String): String? {
        if (text.isBlank()) return null
        val matchStart = text.indexOf(query, ignoreCase = true)
        if (matchStart < 0) return null
        val start = (matchStart - SNIPPET_CONTEXT_CHARS).coerceAtLeast(0)
        val end = (matchStart + query.length + SNIPPET_CONTEXT_CHARS).coerceAtMost(text.length)
        val snippet = text.substring(start, end).replace(Regex("\\s+"), " ").trim()
        return (if (start > 0) "… " else "") + snippet + (if (end < text.length) " …" else "")
    }

    fun authenticatePassword(password: String): Boolean = synchronized(lock) {
        try {
            doc.authenticatePassword(password)
        } catch (_: Exception) {
            false
        }
    }

    fun needsPassword(): Boolean = synchronized(lock) {
        try {
            doc.needsPassword()
        } catch (_: Exception) {
            false
        }
    }

    override fun close() {
        synchronized(lock) { doc.destroy() }
    }

    companion object {
        private const val MAX_RENDER_WIDTH_PX = 4096
        private const val MAX_SEARCH_QUERY_LENGTH = 256
        private const val SNIPPET_CONTEXT_CHARS = 48

        fun open(
            path: String,
            title: String = "Document",
            format: String = "DOC",
            fileSize: Long = 0L,
            supportStatus: SupportLevel = SupportLevel.NATIVE_RENDERING
        ): MuPdfEngine {
            val doc = Document.openDocument(path)
            return MuPdfEngine(doc, title, format, fileSize, supportStatus)
        }
    }
}
