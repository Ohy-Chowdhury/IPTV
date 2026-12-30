package com.example.myiptv.data

import java.io.InputStream

data class Channel(
    val id: String,
    val name: String,
    val url: String,
    val group: String = "Uncategorized",
    val logo: String? = null,
    val tvgId: String? = null,
    val tvgChno: String? = null,
    val userAgent: String? = null,
    val referrer: String? = null
)

object M3uParser {
    private val ATTR_REGEX = Regex("([a-zA-Z0-9_-]+)\\s*=\\s*\"([^\"]*)\"")

    fun parse(inputStream: InputStream): List<Channel> {
        return inputStream.bufferedReader(Charsets.UTF_8).use { parse(it.readText()) }
    }

    fun parse(content: String): List<Channel> {
        val channels = mutableListOf<Channel>()

        var pendingName: String? = null
        var pendingGroup: String? = null
        var pendingLogo: String? = null
        var pendingTvgId: String? = null
        var pendingTvgChno: String? = null
        var pendingUserAgent: String? = null
        var pendingReferrer: String? = null

        for (rawLine in content.lineSequence()) {
            val line = rawLine.trimStart('\uFEFF').trim()
            if (line.isEmpty()) continue

            when {
                line.startsWith("#EXTINF:", ignoreCase = true) -> {
                    pendingUserAgent = null
                    pendingReferrer = null

                    val body = line.substring("#EXTINF:".length)
                    val lastComma = findLastUnquotedComma(body)
                    val header = if (lastComma >= 0) body.substring(0, lastComma) else body
                    val displayName = if (lastComma >= 0) body.substring(lastComma + 1).trim() else ""

                    val attrs = mutableMapOf<String, String>()
                    for (match in ATTR_REGEX.findAll(header)) {
                        attrs[match.groupValues[1].lowercase()] = match.groupValues[2].trim()
                    }

                    pendingTvgId = attrs["tvg-id"]?.takeIf { it.isNotEmpty() }
                    pendingTvgChno = attrs["tvg-chno"]?.takeIf { it.isNotEmpty() }
                    pendingLogo = attrs["tvg-logo"]?.takeIf { it.isNotEmpty() }
                    pendingGroup = attrs["group-title"]?.takeIf { it.isNotEmpty() } ?: "Uncategorized"
                    pendingName = displayName.ifEmpty {
                        attrs["tvg-name"]?.takeIf { it.isNotEmpty() } ?: "Unknown"
                    }
                }

                line.startsWith("#EXTVLCOPT:", ignoreCase = true) -> {
                    val opt = line.substring("#EXTVLCOPT:".length).trim()
                    val eqIdx = opt.indexOf('=')
                    if (eqIdx > 0) {
                        val key = opt.substring(0, eqIdx).trim().lowercase()
                        val value = opt.substring(eqIdx + 1).trim()
                        if (value.isNotEmpty()) {
                            when (key) {
                                "http-user-agent" -> pendingUserAgent = value
                                "http-referrer", "http-referer" -> pendingReferrer = value
                            }
                        }
                    }
                }

                line.startsWith("#EXTGRP:", ignoreCase = true) -> {
                    val group = line.substring("#EXTGRP:".length).trim()
                    if (group.isNotEmpty()) {
                        pendingGroup = group
                    }
                }

                line.startsWith("#") -> {
                    // Ignore #EXTM3U, #PLAYLIST:, # === category ===, metadata comments
                }

                line.startsWith("http://", ignoreCase = true) ||
                    line.startsWith("https://", ignoreCase = true) -> {
                    channels.add(
                        Channel(
                            id = line,
                            name = pendingName ?: "Unknown",
                            url = line,
                            group = pendingGroup ?: "Uncategorized",
                            logo = pendingLogo,
                            tvgId = pendingTvgId,
                            tvgChno = pendingTvgChno,
                            userAgent = pendingUserAgent,
                            referrer = pendingReferrer
                        )
                    )
                    pendingName = null
                    pendingGroup = null
                    pendingLogo = null
                    pendingTvgId = null
                    pendingTvgChno = null
                    pendingUserAgent = null
                    pendingReferrer = null
                }
            }
        }

        return channels
    }

    private fun findLastUnquotedComma(text: String): Int {
        var inQuotes = false
        var lastComma = -1
        for (i in text.indices) {
            when (text[i]) {
                '"' -> inQuotes = !inQuotes
                ',' -> if (!inQuotes) lastComma = i
            }
        }
        return lastComma
    }
}
