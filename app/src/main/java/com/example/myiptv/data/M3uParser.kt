package com.example.myiptv.data

import java.io.BufferedReader
import java.io.InputStream
import java.io.StringReader

data class Channel(
    val id: String,
    val number: Int,
    val name: String,
    val groupTitle: String,
    val logoUrl: String?,
    val streamUrl: String,
    val tvgId: String? = null,
    val isFavorite: Boolean = false,
)

class M3uParser {

    fun parse(
        m3uContent: String,
        favoriteIds: Set<String> = emptySet(),
        sortByNumber: Boolean = true,
    ): List<Channel> = parse(
        reader = BufferedReader(StringReader(m3uContent)),
        favoriteIds = favoriteIds,
        sortByNumber = sortByNumber,
    )

    fun parse(
        inputStream: InputStream,
        favoriteIds: Set<String> = emptySet(),
        sortByNumber: Boolean = true,
    ): List<Channel> = parse(
        reader = inputStream.bufferedReader(Charsets.UTF_8),
        favoriteIds = favoriteIds,
        sortByNumber = sortByNumber,
    )

    fun parse(
        reader: BufferedReader,
        favoriteIds: Set<String> = emptySet(),
        sortByNumber: Boolean = true,
    ): List<Channel> {
        val drafts = mutableListOf<ChannelDraft>()
        var pending: ExtInfMeta? = null

        reader.useLines { lines ->
            for (rawLine in lines) {
                val line = rawLine.trimStart('\uFEFF').trim()
                if (line.isEmpty()) continue

                when {
                    line.startsWith(EXT_INF_PREFIX, ignoreCase = true) -> {
                        pending = parseExtInf(line)
                    }

                    line.startsWith(EXT_GRP_PREFIX, ignoreCase = true) -> {
                        val extGroup = line.substring(EXT_GRP_PREFIX.length).trim()
                        if (extGroup.isNotEmpty() && pending?.groupTitle == null) {
                            pending = pending?.copy(groupTitle = extGroup)
                        }
                    }

                    line.startsWith("#") -> {
                        // Skip #EXTM3U, #EXTVLCOPT, #KODIPROP, and comments
                        continue
                    }

                    else -> {
                        val meta = pending ?: continue
                        if (STREAM_SCHEME_REGEX.matches(line)) {
                            drafts.add(ChannelDraft(meta = meta, streamUrl = line))
                        }
                        pending = null
                    }
                }
            }
        }

        val channels = assignNumbersAndFavorites(drafts, favoriteIds)
        return if (sortByNumber) channels.sortedBy { it.number } else channels
    }

    private fun parseExtInf(line: String): ExtInfMeta {
        val content = line.substring(EXT_INF_PREFIX.length)
        val commaIndex = findCommaOutsideQuotes(content)

        val metaPart = if (commaIndex >= 0) content.substring(0, commaIndex) else content
        val displayName = if (commaIndex >= 0) content.substring(commaIndex + 1).trim() else ""

        val attrs = buildMap<String, String> {
            ATTRIBUTE_REGEX.findAll(metaPart).forEach { match ->
                val key = match.groupValues[1].lowercase()
                val value = match.groupValues[2]
                    .ifEmpty { match.groupValues[3] }
                    .ifEmpty { match.groupValues[4] }
                    .trim()
                put(key, value)
            }
        }

        val name = displayName
            .ifBlank { attrs["tvg-name"].orEmpty() }
            .ifBlank { DEFAULT_CHANNEL_NAME }

        return ExtInfMeta(
            name = name,
            tvgId = attrs["tvg-id"]?.takeIf { it.isNotEmpty() },
            logoUrl = attrs["tvg-logo"]?.takeIf { it.isNotEmpty() },
            groupTitle = attrs["group-title"]?.takeIf { it.isNotEmpty() },
            explicitNumber = attrs["tvg-chno"]?.toIntOrNull()?.takeIf { it > 0 },
        )
    }

    private fun findCommaOutsideQuotes(text: String): Int {
        var activeQuote: Char? = null
        for (i in text.indices) {
            val ch = text[i]
            when {
                activeQuote == null && (ch == '"' || ch == '\'') -> activeQuote = ch
                activeQuote == ch -> activeQuote = null
                activeQuote == null && ch == ',' -> return i
            }
        }
        return -1
    }

    private fun assignNumbersAndFavorites(
        drafts: List<ChannelDraft>,
        favoriteIds: Set<String>,
    ): List<Channel> {
        val usedNumbers = mutableSetOf<Int>()
        val assignedNumbers = arrayOfNulls<Int>(drafts.size)

        // Pass 1: reserve valid explicit tvg-chno values (first occurrence wins on collision)
        drafts.forEachIndexed { index, draft ->
            val explicit = draft.meta.explicitNumber
            if (explicit != null && usedNumbers.add(explicit)) {
                assignedNumbers[index] = explicit
            }
        }

        // Pass 2: fill remaining channels with the lowest unused positive numbers
        var nextNumber = 1
        return drafts.mapIndexed { index, draft ->
            val number = assignedNumbers[index] ?: run {
                while (nextNumber in usedNumbers) {
                    nextNumber++
                }
                usedNumbers.add(nextNumber)
                nextNumber
            }

            val stableId = draft.meta.tvgId ?: draft.streamUrl

            Channel(
                id = stableId,
                number = number,
                name = draft.meta.name,
                groupTitle = draft.meta.groupTitle ?: DEFAULT_GROUP,
                logoUrl = draft.meta.logoUrl,
                streamUrl = draft.streamUrl,
                tvgId = draft.meta.tvgId,
                isFavorite = stableId in favoriteIds,
            )
        }
    }

    private data class ExtInfMeta(
        val name: String,
        val tvgId: String?,
        val logoUrl: String?,
        val groupTitle: String?,
        val explicitNumber: Int?,
    )

    private data class ChannelDraft(
        val meta: ExtInfMeta,
        val streamUrl: String,
    )

    companion object {
        private const val EXT_INF_PREFIX = "#EXTINF:"
        private const val EXT_GRP_PREFIX = "#EXTGRP:"
        private const val DEFAULT_GROUP = "Uncategorized"
        private const val DEFAULT_CHANNEL_NAME = "Unnamed Channel"

        private val ATTRIBUTE_REGEX = Regex(
            """([a-zA-Z0-9_-]+)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s,]+))"""
        )
        private val STREAM_SCHEME_REGEX = Regex("""^[a-zA-Z][a-zA-Z0-9+.-]*://.+""")
    }
}

interface FavoriteStore {
    fun load(): Set<String>
    fun save(favoriteIds: Set<String>)
}

class InMemoryFavoriteStore(initial: Set<String> = emptySet()) : FavoriteStore {
    private var ids: Set<String> = initial.toSet()
    override fun load(): Set<String> = ids
    override fun save(favoriteIds: Set<String>) {
        ids = favoriteIds.toSet()
    }
}

class ChannelCatalog(
    initialChannels: List<Channel>,
    private val favoriteStore: FavoriteStore,
) {
    private val favoriteIds: MutableSet<String> = favoriteStore.load().toMutableSet()

    var channels: List<Channel> = applyFavorites(initialChannels)
        private set

    private var numberIndex: Map<Int, Channel> = channels.associateBy { it.number }

    val favorites: List<Channel>
        get() = channels.filter { it.isFavorite }

    val groupedByCategory: Map<String, List<Channel>>
        get() = buildMap<String, List<Channel>> {
            val favs = favorites
            if (favs.isNotEmpty()) {
                put(FAVORITES_CATEGORY, favs)
            }
            putAll(channels.groupBy { it.groupTitle })
        }

    fun findByNumber(number: Int): Channel? = numberIndex[number]

    fun nextChannel(currentNumber: Int): Channel? {
        if (channels.isEmpty()) return null
        val index = channels.indexOfFirst { it.number == currentNumber }
        return if (index < 0) channels.first() else channels[(index + 1) % channels.size]
    }

    fun previousChannel(currentNumber: Int): Channel? {
        if (channels.isEmpty()) return null
        val index = channels.indexOfFirst { it.number == currentNumber }
        return if (index < 0) channels.last() else channels[(index - 1 + channels.size) % channels.size]
    }

    fun toggleFavorite(channelId: String): Boolean {
        val added = if (channelId in favoriteIds) {
            favoriteIds.remove(channelId)
            false
        } else {
            favoriteIds.add(channelId)
            true
        }
        favoriteStore.save(favoriteIds)
        channels = channels.map { channel ->
            if (channel.id == channelId) channel.copy(isFavorite = added) else channel
        }
        numberIndex = channels.associateBy { it.number }
        return added
    }

    private fun applyFavorites(list: List<Channel>): List<Channel> =
        list.map { it.copy(isFavorite = it.id in favoriteIds) }

    companion object {
        const val FAVORITES_CATEGORY = "Favorites"
    }
}
