package com.simbuild.folia.data

import com.simbuild.folia.model.RecentDocument

/**
 * Pure (Android-free) rules for the Recent list: what makes two entries "the same document",
 * how an open is recorded (upsert, newest first) and how old duplicates are collapsed.
 *
 * Identity is derived from the URI string only, so it works on the JVM and costs almost nothing:
 *  - Storage Access Framework document URIs are reduced to authority + document id, so
 *    `.../document/primary%3AFoo%2Fa.pdf`, `.../tree/<id>/document/primary:Foo/a.pdf` and
 *    `file:///storage/emulated/0/Foo/a.pdf` all map to one key.
 *  - Query strings, fragments, case of scheme/authority and percent-encoding differences are ignored.
 *  - Opaque `content://` URIs (for example a mail attachment provider that hands out a new URI on every
 *    open) have no stable id; for those only, the same name and the same non-zero size count as one file.
 */
object RecentLogic {
    const val MAX_RECENTS = 50

    private const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"
    private const val DOWNLOADS_AUTHORITY = "com.android.providers.downloads.documents"

    /** Canonical identity of the document behind [uriString]. Equal keys mean the same document. */
    fun identityKey(uriString: String): String {
        val raw = uriString.trim()
        val colon = raw.indexOf(':')
        if (colon <= 0) return "raw:$raw"
        val scheme = raw.substring(0, colon).lowercase()
        var rest = raw.substring(colon + 1).substringBefore('#').substringBefore('?')
        if (rest.startsWith("//")) rest = rest.substring(2) else return "$scheme:${decode(rest).trimEnd('/')}"
        val slash = rest.indexOf('/')
        val authority = (if (slash < 0) rest else rest.substring(0, slash)).lowercase()
        val encodedPath = if (slash < 0) "" else rest.substring(slash)

        if (scheme == "file") return filePathKey(decode(encodedPath).trimEnd('/'))
        if (scheme == "content") {
            val id = documentId(encodedPath)
            if (id != null) {
                if (authority == EXTERNAL_STORAGE_AUTHORITY) return "fs:$id"
                if (authority == DOWNLOADS_AUTHORITY && id.startsWith("raw:")) return filePathKey(id.removePrefix("raw:"))
                return "doc:$authority:$id"
            }
        }
        return "$scheme:$authority${decode(encodedPath).trimEnd('/')}"
    }

    /** True when the URI carries no stable document id, so a new URI may point at a file already listed. */
    fun isOpaque(uriString: String): Boolean {
        val key = identityKey(uriString)
        return !(key.startsWith("fs:") || key.startsWith("doc:") || key.startsWith("file:"))
    }

    fun sameDocument(a: RecentDocument, b: RecentDocument): Boolean {
        if (identityKey(a.uriString) == identityKey(b.uriString)) return true
        return a.fileSize > 0 && a.fileSize == b.fileSize &&
            a.title.equals(b.title, ignoreCase = true) &&
            isOpaque(a.uriString) && isOpaque(b.uriString)
    }

    fun sameUri(a: String, b: String): Boolean = identityKey(a) == identityKey(b)

    /** The entry for [uriString], if the document is already listed. */
    fun find(list: List<RecentDocument>, uriString: String): RecentDocument? {
        val key = identityKey(uriString)
        return list.firstOrNull { identityKey(it.uriString) == key }
    }

    /**
     * Records an open of [incoming]: removes every entry for the same document and puts one merged
     * entry at the top. The newest URI wins (it holds the freshest permission grant), the favourite
     * flag survives, and [now] becomes the last-read time.
     */
    fun upsert(list: List<RecentDocument>, incoming: RecentDocument, now: Long): List<RecentDocument> {
        val matches = list.filter { sameDocument(it, incoming) }
        val merged = incoming.copy(
            lastReadTime = now,
            isFavorite = incoming.isFavorite || matches.any { it.isFavorite }
        )
        return limit(listOf(merged) + list.filterNot { sameDocument(it, incoming) })
    }

    /** Sorts newest first, collapses duplicates left by older versions of the app, and applies the size cap. */
    fun normalize(list: List<RecentDocument>): List<RecentDocument> {
        val result = ArrayList<RecentDocument>(list.size)
        for (doc in list.sortedByDescending { it.lastReadTime }) {
            val index = result.indexOfFirst { sameDocument(it, doc) }
            if (index < 0) result.add(doc)
            else if (doc.isFavorite && !result[index].isFavorite) result[index] = result[index].copy(isFavorite = true)
        }
        return limit(result)
    }

    /** Drops the oldest non-favourites first when the list is over the cap. */
    private fun limit(list: List<RecentDocument>): List<RecentDocument> {
        val result = list.toMutableList()
        while (result.size > MAX_RECENTS) {
            val victim = result.indexOfLast { !it.isFavorite }
            result.removeAt(if (victim >= 0) victim else result.lastIndex)
        }
        return result
    }

    /** Document id from `/document/<id>` or `/tree/<tree>/document/<id>`, or null when the path has none. */
    private fun documentId(encodedPath: String): String? {
        val segments = encodedPath.split('/')
        val at = if (segments.size >= 3 && segments[1] == "tree") 3 else 1
        if (segments.getOrNull(at) != "document" || segments.size <= at + 1) return null
        return decode(segments.drop(at + 1).joinToString("/")).trimEnd('/')
    }

    /** Maps raw storage paths to the same `fs:<volume>:<relative path>` key the storage provider produces. */
    private fun filePathKey(path: String): String {
        for (prefix in listOf("/storage/emulated/0/", "/sdcard/", "/storage/self/primary/")) {
            if (path.startsWith(prefix)) return "fs:primary:" + path.removePrefix(prefix)
        }
        val volume = Regex("^/storage/([A-Za-z0-9]{4}-[A-Za-z0-9]{4})/(.*)$").find(path)
        if (volume != null) return "fs:" + volume.groupValues[1] + ":" + volume.groupValues[2]
        return "file:$path"
    }

    /** Percent-decoding that tolerates stray `%` and keeps `+` literal (these are paths, not form data). */
    private fun decode(text: String): String {
        if (!text.contains('%')) return text
        val bytes = java.io.ByteArrayOutputStream(text.length)
        var i = 0
        while (i < text.length) {
            val hi = if (text[i] == '%' && i + 2 < text.length) Character.digit(text[i + 1], 16) else -1
            val lo = if (hi >= 0) Character.digit(text[i + 2], 16) else -1
            val hex = if (lo >= 0) hi * 16 + lo else null
            if (hex != null) {
                bytes.write(hex)
                i += 3
            } else {
                val codePoint = text.codePointAt(i)
                val encoded = String(Character.toChars(codePoint)).toByteArray(Charsets.UTF_8)
                bytes.write(encoded, 0, encoded.size)
                i += Character.charCount(codePoint)
            }
        }
        return bytes.toString("UTF-8")
    }
}
