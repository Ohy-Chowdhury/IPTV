package com.example.myiptv

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.example.myiptv.data.Channel
import com.example.myiptv.data.ChannelCatalog
import com.example.myiptv.data.M3uParser
import com.example.myiptv.data.SharedPreferencesFavoriteStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                IptvApp()
            }
        }
    }
}

private const val MAX_RETRY_ATTEMPTS = 3
private const val PREFS_NAME = "iptv_prefs"
private const val KEY_PLAYLIST_URI = "saved_playlist_uri"

@OptIn(UnstableApi::class)
@Composable
private fun IptvApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val parser = remember { M3uParser() }
    val favoriteStore = remember { SharedPreferencesFavoriteStore(context) }
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }

    var catalog by remember { mutableStateOf<ChannelCatalog?>(null) }
    var catalogVersion by remember { mutableIntStateOf(0) }
    var currentChannel by remember { mutableStateOf<Channel?>(null) }
    var selectedCategory by remember { mutableStateOf<String?>(null) }
    var showOverlay by remember { mutableStateOf(true) }
    var showOsd by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }

    var retryCount by remember { mutableIntStateOf(0) }
    var retryPending by remember { mutableStateOf(false) }
    var playbackError by remember { mutableStateOf<String?>(null) }
    var digitBuffer by remember { mutableStateOf("") }

    val rootFocusRequester = remember { FocusRequester() }

    val exoPlayer = remember {
        ExoPlayer.Builder(context).build().apply {
            playWhenReady = true
        }
    }

    suspend fun loadPlaylist(uri: Uri?) {
        loadError = null
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val stream = if (uri != null) {
                    context.contentResolver.openInputStream(uri)
                        ?: error("Unable to open selected file")
                } else {
                    context.assets.open("sample.m3u")
                }
                stream.use { parser.parse(it, favoriteIds = favoriteStore.load()) }
            }
        }
        result.onSuccess { list ->
            val newCatalog = ChannelCatalog(list, favoriteStore)
            catalog = newCatalog
            catalogVersion++
            selectedCategory = newCatalog.groupedByCategory.keys.firstOrNull()
            currentChannel = newCatalog.channels.firstOrNull()
            if (list.isEmpty()) {
                loadError = "No valid channels found in playlist."
            }
        }.onFailure { err ->
            loadError = "Failed to load playlist: ${err.message ?: "unknown error"}"
            if (uri != null) {
                prefs.edit().remove(KEY_PLAYLIST_URI).apply()
            }
        }
    }

    val openM3uLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            prefs.edit().putString(KEY_PLAYLIST_URI, uri.toString()).apply()
            scope.launch { loadPlaylist(uri) }
        }
    }

    // Initial load: saved URI if available, otherwise bundled sample.m3u
    LaunchedEffect(Unit) {
        val savedUri = prefs.getString(KEY_PLAYLIST_URI, null)?.let { Uri.parse(it) }
        loadPlaylist(savedUri)
    }

    // Release player when leaving composition
    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    retryCount = 0
                    playbackError = null
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (retryCount < MAX_RETRY_ATTEMPTS) {
                    retryCount++
                    playbackError = "Reconnecting ($retryCount/$MAX_RETRY_ATTEMPTS)..."
                    retryPending = true
                } else {
                    playbackError = "Stream unavailable"
                }
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    // Switch stream whenever current channel changes
    val activeStreamUrl = currentChannel?.streamUrl
    LaunchedEffect(activeStreamUrl) {
        retryCount = 0
        retryPending = false
        playbackError = null
        if (activeStreamUrl != null) {
            exoPlayer.setMediaItem(MediaItem.fromUri(activeStreamUrl))
            exoPlayer.prepare()
            exoPlayer.playWhenReady = true
        }
    }

    // Delayed auto-retry (auto-cancels if user switches channels)
    LaunchedEffect(retryPending) {
        if (retryPending) {
            delay(2000)
            retryPending = false
            if (activeStreamUrl != null) {
                exoPlayer.prepare()
                exoPlayer.playWhenReady = true
            }
        }
    }

    // Auto-hide Mini Info Bar (OSD) on channel switch
    val activeChannelId = currentChannel?.id
    LaunchedEffect(activeChannelId) {
        if (activeChannelId != null) {
            showOsd = true
            delay(3500)
            showOsd = false
        }
    }

    // Remote keypad jump buffer (0-9)
    LaunchedEffect(digitBuffer) {
        if (digitBuffer.isNotEmpty()) {
            delay(1500)
            val targetNumber = digitBuffer.toIntOrNull()
            digitBuffer = ""
            if (targetNumber != null) {
                catalog?.findByNumber(targetNumber)?.let {
                    currentChannel = it
                }
            }
        }
    }

    // Return D-pad focus to player surface when closing the overlay
    LaunchedEffect(showOverlay) {
        if (!showOverlay) {
            runCatching { rootFocusRequester.requestFocus() }
        }
    }

    val grouped = remember(catalog, catalogVersion) {
        catalog?.groupedByCategory.orEmpty()
    }
    val categories = remember(grouped) { grouped.keys.toList() }
    val activeCategory = selectedCategory?.takeIf { it in grouped } ?: categories.firstOrNull()
    val visibleChannels = activeCategory?.let { grouped[it] }.orEmpty()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(rootFocusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false

                if (showOverlay) {
                    if (event.key == Key.Back) {
                        showOverlay = false
                        return@onPreviewKeyEvent true
                    }
                    return@onPreviewKeyEvent false
                }

                val digit = keyToDigit(event.key)
                if (digit != null) {
                    if (digitBuffer.length < 4) digitBuffer += digit
                    return@onPreviewKeyEvent true
                }

                val activeCatalog = catalog
                val currentNum = currentChannel?.number ?: 0
                when (event.key) {
                    Key.DirectionUp -> {
                        activeCatalog?.previousChannel(currentNum)?.let { currentChannel = it }
                        true
                    }
                    Key.DirectionDown -> {
                        activeCatalog?.nextChannel(currentNum)?.let { currentChannel = it }
                        true
                    }
                    Key.DirectionCenter, Key.Enter -> {
                        showOverlay = true
                        true
                    }
                    else -> false
                }
            }
    ) {
        // Video Surface
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    player = exoPlayer
                }
            },
            update = { view ->
                if (view.player !== exoPlayer) view.player = exoPlayer
            },
            modifier = Modifier
                .fillMaxSize()
                .clickable { showOverlay = !showOverlay },
        )

        // Subtle menu button when overlay is closed (touch devices)
        if (!showOverlay) {
            IconButton(
                onClick = { showOverlay = true },
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(16.dp)
                    .background(Color.Black.copy(alpha = 0.45f), RoundedCornerShape(8.dp)),
            ) {
                Icon(Icons.Filled.Menu, contentDescription = "Channels", tint = Color.White)
            }
        }

        // Playback error / retry banner
        val errText = playbackError ?: loadError
        if (errText != null) {
            Surface(
                color = Color.Black.copy(alpha = 0.78f),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.align(Alignment.Center),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
                ) {
                    Text(errText, color = Color.White, fontSize = 15.sp)
                    if (playbackError == "Stream unavailable") {
                        Spacer(modifier = Modifier.width(12.dp))
                        Button(onClick = {
                            retryCount = 0
                            playbackError = null
                            exoPlayer.prepare()
                            exoPlayer.playWhenReady = true
                        }) {
                            Icon(Icons.Filled.Refresh, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Retry")
                        }
                    }
                }
            }
        }

        // Number keypad indicator (e.g., CH 101)
        if (digitBuffer.isNotEmpty()) {
            Surface(
                color = Color(0xCC111827),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(20.dp),
            ) {
                Text(
                    text = "CH $digitBuffer",
                    color = Color.White,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }

        // Mini Info Bar (OSD)
        val osdChannel = currentChannel
        if (showOsd && !showOverlay && osdChannel != null) {
            Surface(
                color = Color.Black.copy(alpha = 0.78f),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(24.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    Text(
                        text = osdChannel.number.toString(),
                        color = Color(0xFF38BDF8),
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(modifier = Modifier.width(14.dp))
                    if (!osdChannel.logoUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = osdChannel.logoUrl,
                            contentDescription = osdChannel.name,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color.White.copy(alpha = 0.1f)),
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                    }
                    Column {
                        Text(
                            text = osdChannel.name,
                            color = Color.White,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = osdChannel.groupTitle,
                            color = Color.LightGray,
                            fontSize = 13.sp,
                        )
                    }
                }
            }
        }

        // Translucent Channel Browser Overlay
        if (showOverlay) {
            Column(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(0.58f)
                    .background(Color(0xE60B0F19))
                    .padding(16.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "Channels (${catalog?.channels?.size ?: 0})",
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { openM3uLauncher.launch(arrayOf("*/*")) }) {
                            Text("Open M3U")
                        }
                        IconButton(onClick = { showOverlay = false }) {
                            Icon(Icons.Filled.Close, contentDescription = "Close", tint = Color.White)
                        }
                    }
                }

                if (categories.isNotEmpty()) {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(vertical = 8.dp),
                    ) {
                        items(categories) { category ->
                            FilterChip(
                                selected = category == activeCategory,
                                onClick = { selectedCategory = category },
                                label = { Text(category) },
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))

                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    items(visibleChannels, key = { it.id }) { channel ->
                        val isSelected = channel.id == currentChannel?.id
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(
                                    if (isSelected) Color(0xFF1E3A5F) else Color(0xFF161D2D)
                                )
                                .clickable {
                                    currentChannel = channel
                                    showOverlay = false
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                        ) {
                            Text(
                                text = channel.number.toString().padStart(3, ' '),
                                color = Color(0xFF38BDF8),
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                                modifier = Modifier.width(36.dp),
                            )
                            if (!channel.logoUrl.isNullOrBlank()) {
                                AsyncImage(
                                    model = channel.logoUrl,
                                    contentDescription = channel.name,
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier
                                        .size(32.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(Color.White.copy(alpha = 0.08f)),
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                            }
                            Text(
                                text = channel.name,
                                color = Color.White,
                                fontSize = 15.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(
                                onClick = {
                                    catalog?.toggleFavorite(channel.id)
                                    catalogVersion++
                                    if (currentChannel?.id == channel.id) {
                                        currentChannel = catalog?.findByNumber(channel.number)
                                    }
                                },
                                modifier = Modifier.size(36.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Star,
                                    contentDescription = "Favorite",
                                    tint = if (channel.isFavorite) {
                                        Color(0xFFFBBF24)
                                    } else {
                                        Color.White.copy(alpha = 0.28f)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun keyToDigit(key: Key): Char? = when (key) {
    Key.Zero, Key.NumPad0 -> '0'
    Key.One, Key.NumPad1 -> '1'
    Key.Two, Key.NumPad2 -> '2'
    Key.Three, Key.NumPad3 -> '3'
    Key.Four, Key.NumPad4 -> '4'
    Key.Five, Key.NumPad5 -> '5'
    Key.Six, Key.NumPad6 -> '6'
    Key.Seven, Key.NumPad7 -> '7'
    Key.Eight, Key.NumPad8 -> '8'
    Key.Nine, Key.NumPad9 -> '9'
    else -> null
}
