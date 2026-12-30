package com.example.myiptv

import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.myiptv.data.Channel
import com.example.myiptv.data.M3uParser
import com.example.myiptv.data.SharedPreferencesFavoriteStore
import java.io.File

@OptIn(UnstableApi::class)
class MainActivity : ComponentActivity() {

    private lateinit var rootLayout: LinearLayout
    private lateinit var topBar: LinearLayout
    private lateinit var countView: TextView
    private lateinit var playerContainer: FrameLayout
    private lateinit var playerView: PlayerView
    private lateinit var fullscreenBtn: Button
    private lateinit var statusView: TextView
    private lateinit var filterRow: LinearLayout
    private lateinit var searchInput: EditText
    private lateinit var groupSpinner: Spinner
    private lateinit var channelList: RecyclerView

    private lateinit var favoriteStore: SharedPreferencesFavoriteStore
    private lateinit var spinnerAdapter: ArrayAdapter<String>
    private lateinit var channelAdapter: ChannelAdapter

    private var exoPlayer: ExoPlayer? = null
    private val allChannels = mutableListOf<Channel>()
    private val categories = mutableListOf<String>()

    private var currentChannel: Channel? = null
    private var retriedWithoutUserInfo = false
    private var isFullscreen = false
    private var activeStatusPrefix = ""

    private val openPlaylistLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                loadPlaylistFromUri(uri)
            }
        }

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_BUFFERING -> setStatus("$activeStatusPrefix • Buffering...", isError = false)
                Player.STATE_READY -> {
                    val playing = exoPlayer?.isPlaying == true
                    setStatus(
                        "$activeStatusPrefix • ${if (playing) "Playing" else "Ready"}",
                        isError = false,
                        isPlaying = playing
                    )
                }
                Player.STATE_ENDED -> setStatus("$activeStatusPrefix • Stream ended", isError = false)
                Player.STATE_IDLE -> Unit
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (exoPlayer?.playbackState == Player.STATE_READY) {
                setStatus(
                    "$activeStatusPrefix • ${if (isPlaying) "Playing" else "Paused"}",
                    isError = false,
                    isPlaying = isPlaying
                )
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            val ch = currentChannel
            if (!retriedWithoutUserInfo && ch != null) {
                val userInfo = Uri.parse(ch.url).userInfo
                if (!userInfo.isNullOrEmpty() && !userInfo.contains(":") && ch.url.contains("://$userInfo@")) {
                    retriedWithoutUserInfo = true
                    val cleanedUrl = ch.url.replaceFirst("://$userInfo@", "://")
                    setStatus("Retrying without URL userinfo...", isError = false)
                    playChannel(ch, overrideUrl = cleanedUrl)
                    return
                }
            }

            val httpDetail = findHttpStatus(error)
            val errMsg = listOfNotNull(
                error.errorCodeName,
                httpDetail,
                error.message
            ).joinToString(" | ")
            setStatus("Error: $errMsg", isError = true)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        favoriteStore = SharedPreferencesFavoriteStore(this)
        buildUi()
        initPlayer()
        loadInitialPlaylist()
    }

    private fun buildUi() {
        rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#121212"))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        // Top bar
        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#1E1E1E"))
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val titleView = TextView(this).apply {
            text = "MyIPTV"
            textSize = 18f
            setTextColor(Color.WHITE)
        }
        countView = TextView(this).apply {
            text = "0 channels"
            textSize = 12f
            setTextColor(Color.parseColor("#AAAAAA"))
        }
        titleCol.addView(titleView)
        titleCol.addView(countView)

        val sampleBtn = Button(this).apply {
            text = "Sample"
            isAllCaps = false
            textSize = 12f
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#333333"))
            setPadding(dp(10), dp(4), dp(10), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(36)
            ).apply { rightMargin = dp(8) }
            setOnClickListener { loadSampleFromAssets() }
        }

        val openBtn = Button(this).apply {
            text = "Open M3U"
            isAllCaps = false
            textSize = 12f
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#1976D2"))
            setPadding(dp(12), dp(4), dp(12), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(36)
            )
            setOnClickListener {
                openPlaylistLauncher.launch(arrayOf("*/*"))
            }
        }

        topBar.addView(titleCol)
        topBar.addView(sampleBtn)
        topBar.addView(openBtn)

        // Player container
        playerContainer = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(220)
            )
        }

        playerView = PlayerView(this).apply {
            useController = true
            setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        fullscreenBtn = Button(this).apply {
            text = "Full"
            isAllCaps = false
            textSize = 11f
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#88000000"))
            setPadding(dp(8), dp(2), dp(8), dp(2))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(30),
                Gravity.TOP or Gravity.END
            ).apply {
                topMargin = dp(6)
                rightMargin = dp(6)
            }
            setOnClickListener { toggleFullscreen() }
        }

        playerContainer.addView(playerView)
        playerContainer.addView(fullscreenBtn)

        // Status / debug line
        statusView = TextView(this).apply {
            text = "Tap a channel to play, or use Open M3U."
            textSize = 12f
            setTextColor(Color.parseColor("#DDDDDD"))
            setBackgroundColor(Color.parseColor("#1A1A1A"))
            setPadding(dp(12), dp(7), dp(12), dp(7))
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }

        // Search + category row
        filterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#242424"))
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }

        searchInput = EditText(this).apply {
            hint = "Search channel..."
            textSize = 14f
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#888888"))
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine(true)
            setBackgroundColor(Color.parseColor("#181818"))
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = dp(8)
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    applyFilters()
                }
                override fun afterTextChanged(s: Editable?) = Unit
            })
        }

        spinnerAdapter = object : ArrayAdapter<String>(
            this,
            android.R.layout.simple_spinner_item,
            categories
        ) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = super.getView(position, convertView, parent)
                (view as? TextView)?.apply {
                    setTextColor(Color.WHITE)
                    textSize = 13f
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }
                return view
            }

            override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = super.getDropDownView(position, convertView, parent)
                (view as? TextView)?.apply {
                    setTextColor(Color.WHITE)
                    setBackgroundColor(Color.parseColor("#242424"))
                    textSize = 14f
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                }
                return view
            }
        }
        spinnerAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)

        groupSpinner = Spinner(this).apply {
            adapter = spinnerAdapter
            layoutParams = LinearLayout.LayoutParams(dp(155), ViewGroup.LayoutParams.WRAP_CONTENT)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    applyFilters()
                }
                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            }
        }

        filterRow.addView(searchInput)
        filterRow.addView(groupSpinner)

        // Channel list
        channelAdapter = ChannelAdapter(
            favoriteStore = favoriteStore,
            onChannelClick = { channel -> playChannel(channel) },
            onFavoriteToggle = { channel ->
                val fav = favoriteStore.toggle(channel.url)
                Toast.makeText(
                    this,
                    if (fav) "Added to Favorites" else "Removed from Favorites",
                    Toast.LENGTH_SHORT
                ).show()
                applyFilters()
            }
        )

        channelList = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = channelAdapter
            setBackgroundColor(Color.parseColor("#121212"))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }

        rootLayout.addView(topBar)
        rootLayout.addView(playerContainer)
        rootLayout.addView(statusView)
        rootLayout.addView(filterRow)
        rootLayout.addView(channelList)

        setContentView(rootLayout)
    }

    private fun initPlayer() {
        val player = ExoPlayer.Builder(this).build()
        player.addListener(playerListener)
        playerView.player = player
        exoPlayer = player
    }

    private fun loadInitialPlaylist() {
        val savedFile = File(filesDir, LAST_PLAYLIST_FILE)
        if (savedFile.exists()) {
            try {
                loadPlaylistFromText(savedFile.readText(Charsets.UTF_8), "Saved playlist", saveToInternal = false)
                return
            } catch (_: Exception) {
                // Fall through to bundled sample.m3u
            }
        }
        loadSampleFromAssets()
    }

    private fun loadSampleFromAssets() {
        try {
            val content = assets.open("sample.m3u").bufferedReader(Charsets.UTF_8).use { it.readText() }
            loadPlaylistFromText(content, "sample.m3u", saveToInternal = false)
        } catch (e: Exception) {
            setStatus("Failed to load sample.m3u: ${e.message}", isError = true)
        }
    }

    private fun loadPlaylistFromUri(uri: Uri) {
        try {
            val stream = contentResolver.openInputStream(uri)
                ?: throw IllegalStateException("Could not open selected file")
            val content = stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            loadPlaylistFromText(content, "Selected M3U", saveToInternal = true)
        } catch (e: Exception) {
            setStatus("Import error: ${e.message}", isError = true)
            Toast.makeText(this, "Failed to open playlist", Toast.LENGTH_SHORT).show()
        }
    }

    private fun loadPlaylistFromText(raw: String, sourceLabel: String, saveToInternal: Boolean) {
        val parsed = M3uParser.parse(raw)
        if (parsed.isEmpty()) {
            setStatus("No valid http/https channels found in $sourceLabel", isError = true)
            return
        }

        if (saveToInternal) {
            try {
                File(filesDir, LAST_PLAYLIST_FILE).writeText(raw, Charsets.UTF_8)
            } catch (_: Exception) {
                // Non-fatal: still play loaded channels for this session
            }
        }

        allChannels.clear()
        allChannels.addAll(parsed)

        val uniqueGroups = parsed.map { it.group }.distinct()
        categories.clear()
        categories.add(CAT_ALL)
        categories.add(CAT_FAVORITES)
        categories.addAll(uniqueGroups)
        spinnerAdapter.notifyDataSetChanged()
        groupSpinner.setSelection(0)

        val uaCount = parsed.count { !it.userAgent.isNullOrBlank() }
        countView.text = "${parsed.size} channels • ${uniqueGroups.size} groups • $uaCount UA"
        setStatus("Loaded ${parsed.size} channels from $sourceLabel", isError = false)
        applyFilters()
    }

    private fun applyFilters() {
        val query = searchInput.text?.toString()?.trim()?.lowercase().orEmpty()
        val selectedCat = categories.getOrNull(groupSpinner.selectedItemPosition) ?: CAT_ALL
        val favs = favoriteStore.getAll()

        val filtered = allChannels.filter { ch ->
            val catMatch = when (selectedCat) {
                CAT_ALL -> true
                CAT_FAVORITES -> favs.contains(ch.url)
                else -> ch.group == selectedCat
            }
            val queryMatch = query.isEmpty() ||
                ch.name.lowercase().contains(query) ||
                ch.group.lowercase().contains(query) ||
                ch.tvgChno.orEmpty().contains(query)
            catMatch && queryMatch
        }

        channelAdapter.submitList(filtered, currentChannel?.url)
    }

    private fun playChannel(channel: Channel, overrideUrl: String? = null) {
        val player = exoPlayer ?: return
        val playUrl = overrideUrl ?: channel.url

        if (overrideUrl == null) {
            currentChannel = channel
            retriedWithoutUserInfo = false
        }

        val effectiveUa = channel.userAgent?.takeIf { it.isNotBlank() } ?: DEFAULT_USER_AGENT
        val dataSourceFactory = DefaultHttpDataSource.Factory()
            .setUserAgent(effectiveUa)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(15_000)

        channel.referrer?.takeIf { it.isNotBlank() }?.let { ref ->
            dataSourceFactory.setDefaultRequestProperties(mapOf("Referer" to ref))
        }

        val pathLower = Uri.parse(playUrl).path?.lowercase().orEmpty()
        val mediaItemBuilder = MediaItem.Builder().setUri(playUrl)
        if (pathLower.contains(".m3u8")) {
            mediaItemBuilder.setMimeType(MimeTypes.APPLICATION_M3U8)
        }

        val uaTag = if (!channel.userAgent.isNullOrBlank()) " [UA]" else ""
        activeStatusPrefix = "${channel.name} (${streamTypeBadge(playUrl)})$uaTag"
        setStatus("$activeStatusPrefix • Loading...", isError = false)

        val mediaSource = DefaultMediaSourceFactory(dataSourceFactory)
            .createMediaSource(mediaItemBuilder.build())

        player.setMediaSource(mediaSource)
        player.prepare()
        player.playWhenReady = true
        applyFilters()
    }

    private fun toggleFullscreen() {
        isFullscreen = !isFullscreen
        val visibility = if (isFullscreen) View.GONE else View.VISIBLE
        topBar.visibility = visibility
        statusView.visibility = visibility
        filterRow.visibility = visibility
        channelList.visibility = visibility

        playerContainer.layoutParams = if (isFullscreen) {
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        } else {
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(220))
        }
        fullscreenBtn.text = if (isFullscreen) "Exit" else "Full"
    }

    private fun findHttpStatus(error: PlaybackException): String? {
        var cause: Throwable? = error
        while (cause != null) {
            if (cause is HttpDataSource.InvalidResponseCodeException) {
                val msg = cause.responseMessage?.takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty()
                return "HTTP ${cause.responseCode}$msg"
            }
            cause = cause.cause
        }
        return null
    }

    private fun setStatus(text: String, isError: Boolean, isPlaying: Boolean = false) {
        statusView.text = text
        val color = when {
            isError -> "#FF8A80"
            isPlaying -> "#81C784"
            else -> "#DDDDDD"
        }
        statusView.setTextColor(Color.parseColor(color))
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).toInt()
    }

    override fun onStop() {
        super.onStop()
        exoPlayer?.pause()
    }

    override fun onDestroy() {
        exoPlayer?.removeListener(playerListener)
        exoPlayer?.release()
        exoPlayer = null
        super.onDestroy()
    }

    private inner class ChannelAdapter(
        private val favoriteStore: SharedPreferencesFavoriteStore,
        private val onChannelClick: (Channel) -> Unit,
        private val onFavoriteToggle: (Channel) -> Unit
    ) : RecyclerView.Adapter<ChannelAdapter.ViewHolder>() {

        private val items = mutableListOf<Channel>()
        private var playingUrl: String? = null

        fun submitList(newItems: List<Channel>, currentUrl: String?) {
            items.clear()
            items.addAll(newItems)
            playingUrl = currentUrl
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val row = LinearLayout(parent.context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(9), dp(8), dp(9))
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }

            val badgeView = TextView(parent.context).apply {
                textSize = 11f
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor("#CCCCCC"))
                setBackgroundColor(Color.parseColor("#2A2A2A"))
                layoutParams = LinearLayout.LayoutParams(dp(40), dp(28)).apply {
                    rightMargin = dp(10)
                }
            }

            val textCol = LinearLayout(parent.context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }

            val nameView = TextView(parent.context).apply {
                textSize = 14f
                setTextColor(Color.WHITE)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }

            val metaView = TextView(parent.context).apply {
                textSize = 11f
                setTextColor(Color.parseColor("#999999"))
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }

            textCol.addView(nameView)
            textCol.addView(metaView)

            val favBtn = TextView(parent.context).apply {
                textSize = 20f
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(dp(44), dp(36))
            }

            row.addView(badgeView)
            row.addView(textCol)
            row.addView(favBtn)

            return ViewHolder(row, badgeView, nameView, metaView, favBtn)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val ch = items[position]
            val isPlaying = ch.url == playingUrl
            val isFav = favoriteStore.isFavorite(ch.url)

            holder.row.setBackgroundColor(
                Color.parseColor(if (isPlaying) "#143322" else if (position % 2 == 0) "#181818" else "#151515")
            )
            holder.badgeView.text = ch.tvgChno ?: (position + 1).toString()
            holder.nameView.text = ch.name
            holder.nameView.setTextColor(if (isPlaying) Color.parseColor("#81C784") else Color.WHITE)

            val protoTag = if (ch.url.startsWith("http://", ignoreCase = true)) " • HTTP" else ""
            val uaTag = if (!ch.userAgent.isNullOrBlank()) " • UA" else ""
            holder.metaView.text = "${ch.group} • ${streamTypeBadge(ch.url)}$protoTag$uaTag"

            holder.favBtn.text = if (isFav) "★" else "☆"
            holder.favBtn.setTextColor(
                Color.parseColor(if (isFav) "#FFD54F" else "#777777")
            )

            holder.row.setOnClickListener { onChannelClick(ch) }
            holder.favBtn.setOnClickListener { onFavoriteToggle(ch) }
        }

        override fun getItemCount(): Int = items.size

        inner class ViewHolder(
            val row: LinearLayout,
            val badgeView: TextView,
            val nameView: TextView,
            val metaView: TextView,
            val favBtn: TextView
        ) : RecyclerView.ViewHolder(row)
    }

    companion object {
        private const val CAT_ALL = "All"
        private const val CAT_FAVORITES = "★ Favorites"
        private const val LAST_PLAYLIST_FILE = "last_playlist.m3u8"
        private const val DEFAULT_USER_AGENT = "MyIPTV/1.0 (Android)"

        private fun streamTypeBadge(url: String): String {
            val path = Uri.parse(url).path?.lowercase().orEmpty()
            return when {
                path.endsWith(".fmp4.m3u8") -> "fMP4"
                path.contains(".m3u8") -> "HLS"
                path.endsWith(".ts") -> "TS"
                path.endsWith(".mp3") -> "MP3"
                else -> "STREAM"
            }
        }
    }
}
