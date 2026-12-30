package com.example.data

import java.util.Locale

data class BundledProjectPreview(
    val entryPath: String,
    val html: String,
    val inlinedAssetsCount: Int,
    val missingRefs: List<String>,
)

/**
 * Safely bundles a multi-file web/game/app project into a single self-contained HTML
 * document so it can execute live inside the sandboxed WebView without external servers.
 */
object ProjectHtmlBundler {

    private val STYLESHEET_LINK_REGEX = Regex(
        """<link\b[^>]*rel\s*=\s*["']stylesheet["'][^>]*href\s*=\s*["']([^"']+)["'][^>]*\/?>|<link\b[^>]*href\s*=\s*["']([^"']+)["'][^>]*rel\s*=\s*["']stylesheet["'][^>]*\/?>""",
        setOf(RegexOption.IGNORE_CASE),
    )
    private val SCRIPT_SRC_REGEX = Regex(
        """<script\b([^>]*)src\s*=\s*["']([^"']+)["']([^>]*)>\s*</script>""",
        setOf(RegexOption.IGNORE_CASE),
    )

    fun findEntryHtml(files: List<ProjectFileEntity>): ProjectFileEntity? {
        if (files.isEmpty()) return null
        val htmlFiles = files.filter {
            val lower = it.relativePath.lowercase(Locale.ROOT)
            lower.endsWith(".html") || lower.endsWith(".htm")
        }
        if (htmlFiles.isEmpty()) return null
        return htmlFiles.firstOrNull { it.relativePath.equals("index.html", ignoreCase = true) }
            ?: htmlFiles.firstOrNull { it.relativePath.lowercase(Locale.ROOT).endsWith("/index.html") }
            ?: htmlFiles.firstOrNull { it.relativePath.lowercase(Locale.ROOT).startsWith("public/") }
            ?: htmlFiles.firstOrNull { it.relativePath.lowercase(Locale.ROOT).startsWith("src/") }
            ?: htmlFiles.minByOrNull { it.relativePath.count { ch -> ch == '/' } }
    }

    fun bundleForPreview(files: List<ProjectFileEntity>): BundledProjectPreview? {
        val entry = findEntryHtml(files) ?: return null
        val byLowerPath = files.associateBy { normalizePath(it.relativePath).lowercase(Locale.ROOT) }
        val entryDir = normalizePath(entry.relativePath).substringBeforeLast('/', "")
        val missing = mutableListOf<String>()
        var inlined = 0

        var html = entry.content

        // Inline local CSS <link rel="stylesheet" href="...">
        html = STYLESHEET_LINK_REGEX.replace(html) { match ->
            val rawHref = match.groupValues[1].ifBlank { match.groupValues[2] }.trim()
            if (isExternalUrl(rawHref)) {
                match.value
            } else {
                val resolved = resolveProjectFile(rawHref, entryDir, byLowerPath, files)
                if (resolved != null) {
                    inlined++
                    val safeCss = resolved.content.replace("</style", "<\\/style", ignoreCase = true)
                    "<style data-bundled=\"${escapeAttr(resolved.relativePath)}\">\n$safeCss\n</style>"
                } else {
                    missing.add(rawHref)
                    "<!-- OmniCria preview: CSS não encontrado: $rawHref -->"
                }
            }
        }

        // Inline local <script src="..."></script>
        html = SCRIPT_SRC_REGEX.replace(html) { match ->
            val beforeAttrs = match.groupValues[1]
            val rawSrc = match.groupValues[2].trim()
            val afterAttrs = match.groupValues[3]
            if (isExternalUrl(rawSrc)) {
                match.value
            } else {
                val resolved = resolveProjectFile(rawSrc, entryDir, byLowerPath, files)
                if (resolved != null) {
                    inlined++
                    val isModule = (beforeAttrs + " " + afterAttrs).contains("module", ignoreCase = true)
                    val safeJs = resolved.content.replace("</script", "<\\/script", ignoreCase = true)
                    val typeAttr = if (isModule) " type=\"module\"" else ""
                    "<script$typeAttr data-bundled=\"${escapeAttr(resolved.relativePath)}\">\n$safeJs\n</script>"
                } else {
                    missing.add(rawSrc)
                    "<!-- OmniCria preview: JS não encontrado: $rawSrc -->"
                }
            }
        }

        // If entry HTML doesn't wrap with <!DOCTYPE html> or <html>, wrap it safely
        if (!html.contains("<html", ignoreCase = true)) {
            html = """
                <!DOCTYPE html>
                <html lang="pt-BR">
                <head>
                  <meta charset="UTF-8" />
                  <meta name="viewport" content="width=device-width,initial-scale=1.0" />
                </head>
                <body>
                $html
                </body>
                </html>
            """.trimIndent()
        }

        return BundledProjectPreview(
            entryPath = entry.relativePath,
            html = html,
            inlinedAssetsCount = inlined,
            missingRefs = missing.distinct(),
        )
    }

    private fun isExternalUrl(ref: String): Boolean {
        val lower = ref.lowercase(Locale.ROOT)
        return lower.startsWith("http://") ||
            lower.startsWith("https://") ||
            lower.startsWith("//") ||
            lower.startsWith("data:") ||
            lower.startsWith("blob:")
    }

    private fun resolveProjectFile(
        rawRef: String,
        baseDir: String,
        byLowerPath: Map<String, ProjectFileEntity>,
        allFiles: List<ProjectFileEntity>,
    ): ProjectFileEntity? {
        val cleanRef = rawRef.substringBefore('?').substringBefore('#').trim()
        if (cleanRef.isEmpty()) return null
        val normalizedRef = normalizePath(cleanRef.removePrefix("/"))
        val relativeCandidate = if (baseDir.isNotEmpty() && !cleanRef.startsWith('/')) {
            normalizePath("$baseDir/$cleanRef")
        } else {
            normalizedRef
        }
        return byLowerPath[relativeCandidate.lowercase(Locale.ROOT)]
            ?: byLowerPath[normalizedRef.lowercase(Locale.ROOT)]
            ?: allFiles.firstOrNull {
                val p = normalizePath(it.relativePath).lowercase(Locale.ROOT)
                p.endsWith("/${normalizedRef.lowercase(Locale.ROOT)}")
            }
    }

    private fun normalizePath(raw: String): String {
        val parts = raw.replace('\\', '/').split('/')
        val resolved = ArrayDeque<String>()
        for (part in parts) {
            when {
                part.isEmpty() || part == "." -> Unit
                part == ".." -> if (resolved.isNotEmpty()) resolved.removeLast()
                else -> resolved.addLast(part)
            }
        }
        return resolved.joinToString("/")
    }

    private fun escapeAttr(raw: String): String =
        raw.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;")
}
