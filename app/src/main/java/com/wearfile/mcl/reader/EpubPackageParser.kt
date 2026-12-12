package com.wearfile.mcl.reader

import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.io.StringReader
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.zip.ZipFile
import javax.xml.parsers.SAXParserFactory

internal data class EpubSpineEntry(
    val id: String,
    val path: String
)

internal object EpubPackageParser {
    fun readSpine(zip: ZipFile): List<EpubSpineEntry> {
        val packagePath = findPackagePath(zip) ?: return emptyList()
        val packageEntry = zip.getEntry(packagePath) ?: return emptyList()
        val handler = PackageHandler()
        runCatching {
            zip.getInputStream(packageEntry).use { parseXml(it, handler) }
        }

        val spineEntries = handler.spine.mapNotNull { id ->
            val href = handler.manifest[id] ?: return@mapNotNull null
            val path = resolvePackagePath(packagePath, href)
            EpubSpineEntry(id, path).takeIf { zip.getEntry(path) != null }
        }
        if (spineEntries.isNotEmpty()) return spineEntries

        return handler.manifest.mapNotNull { (id, href) ->
            val lower = href.lowercase()
            if (lower.endsWith(".xhtml") || lower.endsWith(".html") || lower.endsWith(".htm")) {
                val path = resolvePackagePath(packagePath, href)
                EpubSpineEntry(id, path).takeIf { zip.getEntry(path) != null }
            } else null
        }
    }

    private fun findPackagePath(zip: ZipFile): String? {
        var containerName: String? = null
        var fallbackPackagePath: String? = null
        val entries = zip.entries()
        while (entries.hasMoreElements()) {
            val name = entries.nextElement().name
            if (containerName == null && name.equals("META-INF/container.xml", ignoreCase = true)) {
                containerName = name
            }
            if (fallbackPackagePath == null && name.endsWith(".opf", ignoreCase = true)) {
                fallbackPackagePath = name
            }
        }
        if (containerName != null) {
            val handler = ContainerHandler()
            runCatching {
                zip.getInputStream(zip.getEntry(containerName)).use { parseXml(it, handler) }
            }
            handler.packagePaths.firstOrNull { zip.getEntry(it) != null }?.let { return it }
        }
        return fallbackPackagePath
    }

    internal fun resolvePackagePath(packagePath: String, href: String): String {
        val hrefPath = href.substringBefore('#').substringBefore('?').replace('\\', '/')
        val decoded = URLDecoder.decode(hrefPath.replace("+", "%2B"), StandardCharsets.UTF_8.name())
        val base = packagePath.substringBeforeLast('/', "")
        val combined = if (decoded.startsWith('/')) {
            decoded
        } else {
            listOf(base, decoded).filter { it.isNotEmpty() }.joinToString("/")
        }
        val normalized = ArrayDeque<String>()
        for (part in combined.split('/')) {
            when (part) {
                "", "." -> Unit
                ".." -> if (normalized.isNotEmpty()) normalized.removeLast()
                else -> normalized.addLast(part)
            }
        }
        return normalized.joinToString("/")
    }

    private fun parseXml(input: java.io.InputStream, handler: DefaultHandler) {
        val factory = SAXParserFactory.newInstance().apply { isNamespaceAware = true }
        runCatching { factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        runCatching { factory.setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        factory.newSAXParser().parse(input, handler)
    }

    private abstract class SafeXmlHandler : DefaultHandler() {
        override fun resolveEntity(publicId: String?, systemId: String?): InputSource =
            InputSource(StringReader(""))

        fun elementName(localName: String, qName: String): String =
            localName.ifEmpty { qName.substringAfterLast(':') }

        fun attribute(attributes: Attributes, name: String): String? {
            for (index in 0 until attributes.length) {
                val actual = attributes.getLocalName(index).ifEmpty {
                    attributes.getQName(index).substringAfterLast(':')
                }
                if (actual == name) return attributes.getValue(index)
            }
            return null
        }
    }

    private class ContainerHandler : SafeXmlHandler() {
        val packagePaths = mutableListOf<String>()

        override fun startElement(uri: String, localName: String, qName: String, attributes: Attributes) {
            if (elementName(localName, qName) != "rootfile") return
            attribute(attributes, "full-path")?.takeIf { it.isNotBlank() }?.let {
                packagePaths += it.trimStart('/')
            }
        }
    }

    private class PackageHandler : SafeXmlHandler() {
        val manifest = linkedMapOf<String, String>()
        val spine = mutableListOf<String>()

        override fun startElement(uri: String, localName: String, qName: String, attributes: Attributes) {
            when (elementName(localName, qName)) {
                "item" -> {
                    val id = attribute(attributes, "id")
                    val href = attribute(attributes, "href")
                    if (!id.isNullOrBlank() && !href.isNullOrBlank()) manifest[id] = href
                }
                "itemref" -> attribute(attributes, "idref")?.takeIf { it.isNotBlank() }?.let(spine::add)
            }
        }
    }
}
