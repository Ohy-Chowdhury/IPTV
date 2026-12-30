package com.example.myiptv.data

import java.io.InputStream
import java.util.Locale

data class M3uChannel(
    val id: String,
    val name: String,
    val url: String,
    val group: String = "Uncategorized",
    val logoUrl: String? = null,
    val tvgId: String? = null,
    val userAgent: String? = null,
    val referrer: String? = null
)

object M3uParser {

    private val attributeRegex = Regex("""([a-zA-Z0-9_-]+)=(?:"([^"]*)"|([^,\s]+))""")
    private val streamSchemeRegex = Regex("""^[a-zA-Z][a-zA-Z0-9+.-]*://.+""")

    /**
     * Parses an M3U/M3U8 playlist string into a list of [M3uChannel] items.
     */
    fun parse(content: String): List<M3uChannel> {
        return parseLines(content.lineSequence())
    }

    /**
     * Reads UTF-8 text from [inputStream] and parses it as an M3U/M3U8 playlist.
     * Closes [inputStream] after reading.
     */
    fun parse(inputStream: InputStream): List<M3uChannel> {
        return inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
            parseLines(reader.lineSequence())
        }
    }

    private fun parseLines(lines: Sequence<String>): List<M3uChannel> {
        val channels = mutableListOf<M3uChannel>()
        val seenIds = mutableSetOf<String>()

        var pendingName: String? = null
        var pendingGroup: String? = null
        var pendingLogo: String? = null
        var pendingTvgId: String? = null
        var pendingUserAgent: String? = null
        var pendingReferrer: String? = null
        var isFirstLine = true

        fun resetPending() {
            pendingName = null
            pendingGroup = null
            pendingLogo = null
            pendingTvgId = null
            pendingUserAgent = null
            pendingReferrer = null
        }

        for (rawLine in lines) {
            var line = rawLine.trim()
            if (isFirstLine) {
                line = line.removePrefix("\uFEFF").trim()
                isFirstLine = false
            }
            if (line.isEmpty()) continue

            when {
                line.startsWith("#EXTM3U", ignoreCase = true) -> {
                    continue
                }

                line.startsWith("#EXTINF:", ignoreCase = true) -> {
                    resetPending()
                    val commaIndex = findExtInfCommaIndex(line)
                    val headerPart = if (commaIndex >= 0) {
                        line.substring(0, commaIndex)
                    } else {
                        line
                    }
                    val displayName = if (commaIndex >= 0) {
                        line.substring(commaIndex + 1).trim()
                    } else {
                        ""
                    }

                    val attrs = extractAttributes(headerPart)
                    pendingTvgId = attrs["tvg-id"]?.takeIf { it.isNotBlank() }
                    pendingLogo = attrs["tvg-logo"]?.takeIf { it.isNotBlank() }
                    pendingGroup = attrs["group-title"]?.takeIf { it.isNotBlank() }
                    val tvgName = attrs["tvg-name"]?.takeIf { it.isNotBlank() }
                    pendingName = displayName.ifBlank { tvgName }
                }

                line.startsWith("#EXTGRP:", ignoreCase = true) -> {
                    val grp = line.substringAfter(':').trim()
                    if (grp.isNotEmpty() && pendingGroup.isNullOrBlank()) {
                        pendingGroup = grp
                    }
                }

                line.startsWith("#EXTVLCOPT:", ignoreCase = true) -> {
                    val option = line.substringAfter(':').trim()
                    when {
                        option.startsWith("http-user-agent=", ignoreCase = true) -> {
                            pendingUserAgent = option.substringAfter('=').trim().takeIf { it.isNotBlank() }
                        }
                        option.startsWith("http-referrer=", ignoreCase = true) ||
                            option.startsWith("http-referer=", ignoreCase = true) -> {
                            pendingReferrer = option.substringAfter('=').trim().takeIf { it.isNotBlank() }
                        }
                    }
                }

                line.startsWith("#") -> {
                    continue
                }

                streamSchemeRegex.matches(line) -> {
                    val name = pendingName?.takeIf { it.isNotBlank() }
                        ?: "Channel ${channels.size + 1}"
                    val group = pendingGroup?.takeIf { it.isNotBlank() }
                        ?: "Uncategorized"
                    val id = buildUniqueId(line, seenIds)

                    channels.add(
                        M3uChannel(
                            id = id,
                            name = name,
                            url = line,
                            group = group,
                            logoUrl = pendingLogo,
                            tvgId = pendingTvgId,
                            userAgent = pendingUserAgent,
                            referrer = pendingReferrer
                        )
                    )
                    resetPending()
                }
            }
        }

        return channels
    }

    private fun findExtInfCommaIndex(line: String): Int {
        var inQuotes = false
        var escaped = false
        for (i in line.indices) {
            val ch = line[i]
            when {
                escaped -> escaped = false
                ch == '\\' && inQuotes -> escaped = true
                ch == '"' -> inQuotes = !inQuotes
                ch == ',' && !inQuotes -> return i
            }
        }
        return -1
    }

    private fun extractAttributes(headerPart: String): Map<String, String> {
        val attrs = mutableMapOf<String, String>()
        for (match in attributeRegex.findAll(headerPart)) {
            val key = match.groupValues[1].lowercase(Locale.ROOT)
            val value = match.groupValues[2].ifEmpty { match.groupValues[3] }.trim()
            if (value.isNotEmpty()) {
                attrs[key] = value
            }
        }
        return attrs
    }

    private fun buildUniqueId(url: String, seenIds: MutableSet<String>): String {
        if (seenIds.add(url)) return url
        var suffix = 2
        while (true) {
            val candidate = "$url#$suffix"
            if (seenIds.add(candidate)) return candidate
            suffix++
        }
    }
}
