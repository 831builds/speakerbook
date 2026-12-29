package com.kokororeader.app.parser

import com.kokororeader.app.data.Chapter
import com.kokororeader.app.data.TextSegment
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.URLDecoder
import java.util.zip.ZipInputStream

data class ParsedBookContent(
    val title: String,
    val author: String,
    val chapters: List<Chapter>,
    val segments: List<TextSegment>
)

object EpubParser {
    private const val MAX_ENTRIES = 20_000
    private const val MAX_ENTRY_BYTES = 16 * 1024 * 1024
    private const val MAX_TOTAL_BYTES = 48L * 1024 * 1024
    private const val MAX_DEPTH = 200

    private fun tooBig() = IllegalArgumentException("That book is too big to open.")

    private val TEXT_EXTENSIONS = setOf("xml", "opf", "ncx", "xhtml", "html", "htm")

    fun parse(inputStream: InputStream, fallbackTitle: String): ParsedBookContent {
        // Only buffer XML/HTML/OPF/NCX text entries into memory (skip images/fonts/media)
        // Limits stop a broken or malicious file from using up all the memory
        val entries = LinkedHashMap<String, ByteArray>()
        var totalBytes = 0L
        var entryCount = 0
        ZipInputStream(inputStream).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (++entryCount > MAX_ENTRIES) throw tooBig()
                if (!entry.isDirectory) {
                    val name = entry.name.replace("\\", "/")
                    val ext = name.substringAfterLast('.', "").lowercase()
                    if (ext in TEXT_EXTENSIONS || name.endsWith("container.xml", ignoreCase = true)) {
                        val out = ByteArrayOutputStream()
                        val buf = ByteArray(8192)
                        var n: Int
                        while (zis.read(buf).also { n = it } != -1) {
                            totalBytes += n
                            if (out.size() + n > MAX_ENTRY_BYTES || totalBytes > MAX_TOTAL_BYTES) throw tooBig()
                            out.write(buf, 0, n)
                        }
                        entries[name] = out.toByteArray()
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }

        if (entries.isEmpty()) {
            throw IllegalArgumentException("This EPUB file does not contain readable text chapters.")
        }

        // 1. Find OPF path from META-INF/container.xml
        val opfPath = findOpfPath(entries)
            ?: entries.keys.firstOrNull { it.endsWith(".opf", ignoreCase = true) }

        var title = fallbackTitle
        var author = "Unknown Author"
        val spineFiles = mutableListOf<String>()
        val tocLabels = mutableMapOf<String, String>()

        if (opfPath != null && entries.containsKey(opfPath)) {
            val opfDir = if (opfPath.contains('/')) opfPath.substringBeforeLast('/') + "/" else ""
            val opfXml = String(entries[opfPath]!!, Charsets.UTF_8)
            val opfDoc = Jsoup.parse(opfXml, "", Parser.xmlParser())

            val metaTitle = opfDoc.selectFirst("dc|title, title")?.text()?.trim()
            if (!metaTitle.isNullOrBlank()) title = metaTitle

            val metaAuthor = opfDoc.selectFirst("dc|creator, creator")?.text()?.trim()
            if (!metaAuthor.isNullOrBlank()) author = metaAuthor

            // Manifest id -> resolved path
            val manifest = mutableMapOf<String, String>()
            var ncxPath: String? = null
            for (item in opfDoc.select("manifest > item")) {
                val id = item.attr("id")
                val href = decodeHref(item.attr("href"))
                val mediaType = item.attr("media-type")
                if (id.isNotBlank() && href.isNotBlank()) {
                    val resolved = resolvePath(opfDir, href)
                    manifest[id] = resolved
                    if (mediaType.contains("dtbncx") || href.endsWith(".ncx", ignoreCase = true)) {
                        ncxPath = resolved
                    }
                }
            }

            // Parse NCX for clean chapter labels
            if (ncxPath != null && entries.containsKey(ncxPath)) {
                val ncxDir = if (ncxPath.contains('/')) ncxPath.substringBeforeLast('/') + "/" else ""
                parseNcxTitles(String(entries[ncxPath]!!, Charsets.UTF_8), ncxDir, tocLabels)
            }

            // Spine reading order
            for (itemRef in opfDoc.select("spine > itemref")) {
                val idRef = itemRef.attr("idref")
                val path = manifest[idRef]
                if (path != null && entries.containsKey(path)) {
                    spineFiles.add(path)
                }
            }
        }

        // Fallback if spine was empty
        if (spineFiles.isEmpty()) {
            spineFiles.addAll(
                entries.keys
                    .filter { k ->
                        val ext = k.substringAfterLast('.', "").lowercase()
                        ext == "xhtml" || ext == "html" || ext == "htm"
                    }
                    .sorted()
            )
        }

        val chapters = mutableListOf<Chapter>()
        val segments = mutableListOf<TextSegment>()
        var segmentIdx = 0
        var paragraphIdx = 0
        var chapterIdx = 0

        for (filePath in spineFiles) {
            val rawBytes = entries[filePath] ?: continue
            val html = String(rawBytes, Charsets.UTF_8)
            val doc = Jsoup.parse(html)
            doc.select("script, style, nav, svg").remove()

            val body = doc.body() ?: continue
            val blocks = extractTextBlocks(body)
            if (blocks.isEmpty()) continue

            val chapterStartSeg = segmentIdx
            val firstHeading = blocks.firstOrNull { it.second }?.first
            val tocTitle = tocLabels[filePath] ?: tocLabels[filePath.substringAfterLast('/')]
            val chapterTitle = (tocTitle ?: firstHeading ?: "Chapter ${chapterIdx + 1}").take(80)

            var addedAnyInChapter = false
            for ((blockText, isHeading) in blocks) {
                val sentences = if (isHeading) {
                    val cleaned = TextSplitter.normalizeWhitespace(blockText)
                    if (cleaned.any { it.isLetterOrDigit() }) listOf(cleaned) else emptyList()
                } else {
                    TextSplitter.splitIntoSentences(blockText)
                }

                if (sentences.isEmpty()) continue
                for (sentence in sentences) {
                    segments.add(
                        TextSegment(
                            segmentIndex = segmentIdx++,
                            paragraphIndex = paragraphIdx,
                            chapterIndex = chapterIdx,
                            text = sentence,
                            isHeading = isHeading
                        )
                    )
                    addedAnyInChapter = true
                }
                paragraphIdx++
            }

            if (addedAnyInChapter) {
                chapters.add(
                    Chapter(
                        chapterIndex = chapterIdx,
                        title = chapterTitle,
                        startSegmentIndex = chapterStartSeg
                    )
                )
                chapterIdx++
            }
        }

        if (segments.isEmpty()) {
            throw IllegalArgumentException("Could not find readable text inside this EPUB.")
        }

        return ParsedBookContent(
            title = title,
            author = author,
            chapters = chapters,
            segments = segments
        )
    }

    private fun findOpfPath(entries: Map<String, ByteArray>): String? {
        val containerEntry = entries.entries.firstOrNull {
            it.key.equals("META-INF/container.xml", ignoreCase = true)
        } ?: return null
        val doc = Jsoup.parse(String(containerEntry.value, Charsets.UTF_8), "", Parser.xmlParser())
        val fullPath = doc.selectFirst("rootfile")?.attr("full-path")?.trim()
        return fullPath?.takeIf { it.isNotBlank() }
    }

    private fun parseNcxTitles(ncxXml: String, ncxDir: String, out: MutableMap<String, String>) {
        val doc = Jsoup.parse(ncxXml, "", Parser.xmlParser())
        for (navPoint in doc.select("navPoint")) {
            val label = navPoint.selectFirst("navLabel > text")?.text()?.trim()
            val src = navPoint.selectFirst("content")?.attr("src")?.substringBefore('#')
            if (!label.isNullOrBlank() && !src.isNullOrBlank()) {
                val resolved = resolvePath(ncxDir, decodeHref(src))
                out.putIfAbsent(resolved, label)
                out.putIfAbsent(resolved.substringAfterLast('/'), label)
            }
        }
    }

    private fun extractTextBlocks(root: Element): List<Pair<String, Boolean>> {
        val blocks = mutableListOf<Pair<String, Boolean>>()
        val headingTags = setOf("h1", "h2", "h3", "h4", "h5", "h6")
        val blockTags = setOf("h1", "h2", "h3", "h4", "h5", "h6", "p", "blockquote", "li")

        fun walk(el: Element, depth: Int) {
            val tag = el.tagName().lowercase()
            if (tag in blockTags || depth > MAX_DEPTH) {
                val text = TextSplitter.normalizeWhitespace(el.text())
                if (text.isNotEmpty()) {
                    val isHeading = tag in headingTags
                    blocks.add(text to isHeading)
                }
                return
            }
            val children = el.children()
            if (children.isEmpty()) {
                val text = TextSplitter.normalizeWhitespace(el.text())
                if (text.isNotEmpty()) {
                    blocks.add(text to false)
                }
            } else {
                val hasBlockChild = children.any { it.tagName().lowercase() in blockTags || it.tagName().lowercase() == "div" || it.tagName().lowercase() == "section" }
                if (!hasBlockChild) {
                    val text = TextSplitter.normalizeWhitespace(el.text())
                    if (text.isNotEmpty()) {
                        blocks.add(text to false)
                    }
                } else {
                    for (child in children) {
                        walk(child, depth + 1)
                    }
                }
            }
        }

        walk(root, 0)
        return blocks
    }

    private fun decodeHref(href: String): String {
        return try {
            URLDecoder.decode(href.substringBefore('#'), "UTF-8")
        } catch (_: Exception) {
            href.substringBefore('#')
        }
    }

    private fun resolvePath(baseDir: String, relative: String): String {
        val combined = if (relative.startsWith("/")) relative.drop(1) else baseDir + relative
        val parts = mutableListOf<String>()
        for (part in combined.split('/')) {
            when (part) {
                "", "." -> Unit
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex)
                else -> parts.add(part)
            }
        }
        return parts.joinToString("/")
    }
}
