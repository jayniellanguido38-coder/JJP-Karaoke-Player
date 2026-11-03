package com.jjp.karaoke

import android.net.Uri
import android.graphics.Bitmap
import java.net.Inet4Address
import java.net.NetworkInterface
import org.json.JSONObject
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import android.os.Bundle
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicReference
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.*
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.documentfile.provider.DocumentFile
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.random.Random

private val Navy = Color(0xFF050505)
private val Panel = Color(0xFF111111)
private val Blue = Color(0xFFFF2633)
private val TextWhite = Color(0xFFF5F5F5)
private val Muted = Color(0xFFAAAAAA)

data class Song(
    val title: String,
    val uri: Uri,
    val path: String,
    val songNumber: Int = 0,
    val artist: String = ""
)

/**
 * Recursively collects supported audio/video files from the user-selected USB tree.
 * This runs on Dispatchers.IO so directory traversal does not block Compose or playback.
 */
private fun collectUsbSongs(root: DocumentFile): List<SongRecordInput> {
    val results = mutableListOf<SongRecordInput>()
    val pending = ArrayDeque<DocumentFile>()
    pending.add(root)

    while (pending.isNotEmpty()) {
        val current = pending.removeLast()
        val children = try {
            current.listFiles()
        } catch (_: SecurityException) {
            emptyArray()
        } catch (_: Exception) {
            emptyArray()
        }

        for (child in children) {
            try {
                if (child.isDirectory) {
                    pending.add(child)
                } else if (child.isFile) {
                    val name = child.name ?: continue
                    val extension = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
                    if (extension == "mp4" || extension == "mp3") {
                        val title = name.substringBeforeLast('.', name).trim().ifBlank { name }
                        results.add(
                            SongRecordInput(
                                title = title,
                                artist = "",
                                uri = child.uri.toString(),
                                fileType = extension,
                                fileSize = child.length().coerceAtLeast(0L),
                                modifiedTime = child.lastModified().coerceAtLeast(0L)
                            )
                        )
                    }
                }
            } catch (_: SecurityException) {
                // Skip entries that the selected document provider does not expose.
            } catch (_: Exception) {
                // One unreadable entry must not stop the rest of the USB scan.
            }
        }
    }
    return results
}

private fun SongRecord.toSong(): Song = Song(
    title = title,
    uri = Uri.parse(uri),
    path = uri,
    songNumber = songNumber,
    artist = artist
)

private fun getLocalIpv4Address(): String? {
    return try {
        NetworkInterface.getNetworkInterfaces().toList()
            .asSequence()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList().asSequence() }
            .filterIsInstance<Inet4Address>()
            .firstOrNull { !it.isLoopbackAddress && !it.isLinkLocalAddress }
            ?.hostAddress
    } catch (_: Exception) {
        null
    }
}

private fun createRemoteQrBitmap(value: String): Bitmap? {
    return try {
        val size = 512
        val matrix = QRCodeWriter().encode(value, BarcodeFormat.QR_CODE, size, size)
        val pixels = IntArray(size * size)
        for (y in 0 until size) {
            for (x in 0 until size) {
                pixels[y * size + x] = if (matrix[x, y]) android.graphics.Color.BLACK
                else android.graphics.Color.WHITE
            }
        }
        Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
    } catch (_: Exception) {
        null
    }
}

class MainActivity : ComponentActivity() {
    private var onUsbSelected: ((Uri) -> Unit)? = null
    private val usbPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            contentResolver.takePersistableUriPermission(
                uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
            onUsbSelected?.invoke(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Blue,
                    background = Navy,
                    surface = Panel,
                    onBackground = TextWhite,
                    onSurface = TextWhite
                )
            ) {
                var showSplash by rememberSaveable { mutableStateOf(true) }
                LaunchedEffect(Unit) {
                    delay(1800)
                    showSplash = false
                }
                if (showSplash) {
                    SplashScreen()
                } else {
                    KaraokeApp(
                        onPickUsb = { callback ->
                            onUsbSelected = callback
                            usbPicker.launch(null)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun SplashScreen() {
    val infinite = androidx.compose.animation.core.rememberInfiniteTransition(label = "splash")
    val glow by infinite.animateFloat(
        initialValue = 0.55f,
        targetValue = 1f,
        animationSpec = androidx.compose.animation.core.infiniteRepeatable(
            animation = androidx.compose.animation.core.tween(850),
            repeatMode = androidx.compose.animation.core.RepeatMode.Reverse
        ),
        label = "logoGlow"
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF050505))
            .padding(horizontal = 24.dp, vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Image(
            painter = painterResource(id = R.drawable.jjp_karaoke_logo),
            contentDescription = "JJP Karaoke Player logo",
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        )

        LinearProgressIndicator(
            modifier = Modifier
                .fillMaxWidth(0.72f)
                .height(5.dp),
            color = Color(0xFFFF2633).copy(alpha = glow),
            trackColor = Color(0xFF292929)
        )

        Spacer(Modifier.height(12.dp))
        Text(
            text = "LOADING...",
            color = Color(0xFFBDBDBD).copy(alpha = glow),
            fontSize = 11.sp,
            letterSpacing = 4.sp
        )
        Spacer(Modifier.height(18.dp))
    }
}

@Composable
private fun KaraokeApp(onPickUsb: (((Uri) -> Unit)) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val songDatabase = remember(context) { SongDatabase(context.applicationContext) }
    var allSongs by remember { mutableStateOf<List<Song>>(emptyList()) }
    var search by remember { mutableStateOf("") }
    var librarySearch by rememberSaveable { mutableStateOf("") }
    var queue by remember { mutableStateOf<List<Song>>(emptyList()) }
    var current by remember { mutableStateOf<Song?>(null) }
    var status by remember { mutableStateOf("Connect your USB, then choose its song folder.") }
    var scanning by remember { mutableStateOf(false) }
    var isFullScreen by remember { mutableStateOf(false) } // WIDE SCREEN: expands only the video panel
    var playbackControlsVisible by remember { mutableStateOf(true) }
    var playbackUiTick by remember { mutableIntStateOf(0) }
    var playbackMonitorEnabled by remember { mutableStateOf(false) }
    var playerSurfaceView by remember { mutableStateOf<SurfaceView?>(null) }
    val latestMonitorFrame = remember { AtomicReference<ByteArray?>(null) }
    var previousSongs by remember { mutableStateOf<List<Song>>(emptyList()) }
    var isQueueExpanded by rememberSaveable { mutableStateOf(true) }
    var isNowPlayingExpanded by rememberSaveable { mutableStateOf(true) }
    var isSongListExpanded by rememberSaveable { mutableStateOf(true) }
    var showScoreScreen by remember { mutableStateOf(false) }
    var scoreValue by remember { mutableIntStateOf(0) }
    var scoreRating by remember { mutableStateOf("") }
    var showSideMenu by rememberSaveable { mutableStateOf(false) }
    var activeMenuPage by rememberSaveable { mutableStateOf("QR Phone Remote") }
    var showMenuPage by rememberSaveable { mutableStateOf(false) }
    val songListState = androidx.compose.foundation.lazy.rememberLazyListState()
    val phoneRemoteServer = remember(context) { PhoneRemoteServer(context.applicationContext) }
    var phoneRemoteUrl by remember { mutableStateOf<String?>(null) }
    var phoneRemoteQr by remember { mutableStateOf<Bitmap?>(null) }
    var phoneRemoteStatus by remember { mutableStateOf("Not started") }
    val latestAllSongs by rememberUpdatedState(allSongs)

    fun remoteSongJson(song: Song): JSONObject = JSONObject().apply {
        put("id", song.uri.toString())
        put("uri", song.uri.toString())
        put("songNumber", song.songNumber)
        put("title", song.title)
        put("artist", song.artist)
    }

    fun sendRemoteSongs(songs: List<Song>) {
        val array = org.json.JSONArray()
        songs.forEach { array.put(remoteSongJson(it)) }
        phoneRemoteServer.broadcast(JSONObject().put("type", "songs").put("songs", array).toString())
    }

    fun sendRemoteQueue() {
        val array = org.json.JSONArray()
        queue.forEach { array.put(remoteSongJson(it)) }
        phoneRemoteServer.broadcast(JSONObject().put("type", "queue").put("songs", array).toString())
    }

    // Restore the persistent catalog whenever this screen is created.
    LaunchedEffect(songDatabase) {
        val savedSongs = withContext(Dispatchers.IO) {
            songDatabase.getAllSongs()
        }
        allSongs = savedSongs.map { it.toSong() }
        if (savedSongs.isNotEmpty()) {
            status = "Loaded ${savedSongs.size} indexed songs."
        }
    }

    val player = remember {
        ExoPlayer.Builder(context).build().apply {
            repeatMode = Player.REPEAT_MODE_OFF
            addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) { playbackUiTick++ }
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_ENDED) {
                        val generatedScore = Random.nextInt(85, 101)
                        scoreValue = generatedScore
                        scoreRating = when {
                            generatedScore >= 95 -> "EXCELLENT"
                            generatedScore >= 90 -> "VERY GOOD"
                            else -> "GOOD"
                        }
                        current = null
                        isFullScreen = false
                        showScoreScreen = true
                        status = "Song completed. Score: $generatedScore"
                    }
                }
            })
        }
    }
    LaunchedEffect(showScoreScreen) {
        if (showScoreScreen) {
            delay(3000)
            showScoreScreen = false
            if (queue.isNotEmpty()) {
                val nextSong = queue.first()
                queue = queue.drop(1)
                current = nextSong
                player.setMediaItem(MediaItem.fromUri(nextSong.uri))
                player.prepare()
                player.play()
                status = "Playing: ${nextSong.title}"
            } else {
                status = "Choose your next song."
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            player.release()
        }
    }

    fun playSongDirect(song: Song) {
        current?.let { if (it.uri != song.uri) previousSongs = previousSongs + it }
        current = song
        player.setMediaItem(MediaItem.fromUri(song.uri))
        player.prepare()
        player.play()
        playbackControlsVisible = true
        status = "Playing: ${song.title}"
    }

    fun addToQueue(song: Song) {
        if (current == null) {
            playSongDirect(song)
        } else {
            if (queue.none { it.uri == song.uri } && current?.uri != song.uri) {
                queue = queue + song
                status = "Reserved: ${song.title} (${queue.size} in line)"
            } else {
                status = "This song is already reserved."
            }
        }
    }

    LaunchedEffect(showMenuPage, activeMenuPage) {
        if (showMenuPage && activeMenuPage == "QR Phone Remote") {
            phoneRemoteStatus = "Starting phone remote server..."
            val ipAddress = withContext(Dispatchers.IO) { getLocalIpv4Address() }
            if (ipAddress == null) {
                phoneRemoteStatus = "No Wi-Fi/LAN address found. Connect the TV to the same network as your phone."
                phoneRemoteUrl = null
                phoneRemoteQr = null
            } else {
                val url = "http://$ipAddress:${phoneRemoteServer.getPort()}/"
                val startResult = phoneRemoteServer.start(
                    onCommand = { rawCommand ->
                        scope.launch {
                            try {
                                val command = JSONObject(rawCommand)
                                when (command.optString("type")) {
                                    "play", "reserve" -> {
                                        val songId = command.optString("songId")
                                        val selectedSong = latestAllSongs.firstOrNull {
                                            it.uri.toString() == songId || it.path == songId ||
                                                    (it.songNumber > 0 && it.songNumber.toString() == songId)
                                        }
                                        if (selectedSong == null) {
                                            status = "Remote: song not found. Refresh the phone library and try again."
                                            phoneRemoteServer.broadcast(JSONObject().put("type", "status").put("text", status).toString())
                                        } else if (command.optString("type") == "play") {
                                            playSongDirect(selectedSong)
                                        } else {
                                            addToQueue(selectedSong)
                                        }
                                    }
                                    "wideScreen" -> {
                                        isFullScreen = !isFullScreen
                                        playbackControlsVisible = true
                                        playbackUiTick++
                                        phoneRemoteServer.broadcast(JSONObject()
                                            .put("type", "displayMode")
                                            .put("wideScreen", isFullScreen).toString())
                                    }
                                    "monitorStart" -> {
                                        playbackMonitorEnabled = true
                                        status = if (current != null) "Phone playback monitor connected." else "Playback monitor ready. Start a song to view it."
                                        phoneRemoteServer.broadcast(JSONObject().put("type", "status").put("text", status).toString())
                                    }
                                    "monitorStop" -> {
                                        playbackMonitorEnabled = false
                                        latestMonitorFrame.set(null)
                                    }
                                    "togglePlayback" -> {
                                        if (player.isPlaying) player.pause()
                                        else if (current != null) player.play()
                                        playbackControlsVisible = true
                                        playbackUiTick++
                                        status = if (player.isPlaying) "Playing: ${current?.title ?: ""}" else "Playback paused."
                                    }
                                    "next" -> {
                                        if (queue.isNotEmpty()) {
                                            val nextSong = queue.first()
                                            queue = queue.drop(1)
                                            playSongDirect(nextSong)
                                        } else {
                                            player.stop()
                                            current = null
                                            isFullScreen = false
                                            status = "Queue is empty."
                                        }
                                    }
                                    "search" -> {
                                        val query = command.optString("query").trim()
                                        search = query
                                        val q = query.lowercase(Locale.getDefault())
                                        val matches = if (q.isBlank()) latestAllSongs else latestAllSongs.filter {
                                            it.title.lowercase(Locale.getDefault()).contains(q) ||
                                                    it.artist.lowercase(Locale.getDefault()).contains(q) ||
                                                    it.songNumber.toString().contains(q)
                                        }
                                        sendRemoteSongs(matches.take(300))
                                        phoneRemoteServer.broadcast(JSONObject().put("type", "status").put("text", "${matches.size} matching songs").toString())
                                    }
                                    "getLibrary" -> sendRemoteSongs(latestAllSongs.take(1000))
                                    "previous" -> {
                                        val previous = previousSongs.lastOrNull()
                                        if (previous != null) {
                                            previousSongs = previousSongs.dropLast(1)
                                            current?.let { queue = listOf(it) + queue }
                                            current = null
                                            playSongDirect(previous)
                                        } else status = "No previous song in playback history."
                                    }
                                }
                            } catch (error: Exception) {
                                status = "Phone remote command error: ${error.localizedMessage ?: "Unknown error"}"
                                phoneRemoteServer.broadcast(JSONObject().put("type", "status").put("text", status).toString())
                            }
                        }
                    },
                    onClientConnected = {
                        scope.launch {
                            sendRemoteSongs(latestAllSongs.take(1000))
                            sendRemoteQueue()
                            phoneRemoteServer.broadcast(JSONObject().put("type", "nowPlaying").put("title", current?.title ?: "Nothing playing").toString())
                            phoneRemoteServer.broadcast(JSONObject().put("type", "status").put("text", status).toString())
                            phoneRemoteServer.broadcast(JSONObject().put("type", "displayMode").put("wideScreen", isFullScreen).toString())
                        }
                    },
                    monitorFrameProvider = { latestMonitorFrame.get() }
                )
                if (startResult.isSuccess) {
                    phoneRemoteUrl = url
                    phoneRemoteQr = withContext(Dispatchers.Default) { createRemoteQrBitmap(url) }
                    phoneRemoteStatus = "Server running. Connect your phone to the same Wi-Fi."
                } else {
                    phoneRemoteStatus = "Server failed: ${startResult.exceptionOrNull()?.localizedMessage ?: "Unknown error"}"
                    phoneRemoteUrl = null
                    phoneRemoteQr = null
                }
            }
        }
    }

    DisposableEffect(phoneRemoteServer) {
        onDispose { phoneRemoteServer.stop() }
    }

    val filtered = remember(allSongs, search) {
        val q = search.trim().lowercase(Locale.getDefault())
        if (q.isBlank()) allSongs else allSongs.filter {
            it.title.lowercase(Locale.getDefault()).contains(q) ||
                    it.artist.lowercase(Locale.getDefault()).contains(q) ||
                    it.path.lowercase(Locale.getDefault()).contains(q) ||
                    it.songNumber.toString().contains(q)
        }
    }

    val filteredLibrary = remember(allSongs, librarySearch) {
        val q = librarySearch.trim().lowercase(Locale.getDefault())
        if (q.isBlank()) allSongs else allSongs.filter {
            it.title.lowercase(Locale.getDefault()).contains(q) ||
                    it.artist.lowercase(Locale.getDefault()).contains(q) ||
                    it.songNumber.toString().contains(q)
        }
    }

    LaunchedEffect(allSongs, current, queue, status) {
        if (phoneRemoteServer.isRunning()) {
            sendRemoteSongs(allSongs.take(1000))
            sendRemoteQueue()
            phoneRemoteServer.broadcast(JSONObject().put("type", "nowPlaying").put("title", current?.title ?: "Nothing playing").toString())
            phoneRemoteServer.broadcast(JSONObject().put("type", "status").put("text", status).toString())
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Navy)
    ) {
        if (showScoreScreen) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Navy)
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    text = "SONG COMPLETED",
                    color = TextWhite,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 2.sp
                )
                Spacer(Modifier.height(28.dp))
                Text(
                    text = scoreValue.toString(),
                    color = Blue,
                    fontSize = 104.sp,
                    fontWeight = FontWeight.Black
                )
                Text(
                    text = scoreRating,
                    color = TextWhite,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 3.sp
                )
                Spacer(Modifier.height(28.dp))
                Text(
                    text = "Returning to song selection...",
                    color = Muted,
                    fontSize = 13.sp
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.MusicNote, contentDescription = null, tint = Blue, modifier = Modifier.size(30.dp))
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text("JJP KARAOKE", fontSize = 20.sp, fontWeight = FontWeight.Black, color = TextWhite)
                    }
                    IconButton(onClick = { showSideMenu = true }) {
                        Icon(Icons.Default.Menu, contentDescription = "Open menu", tint = Blue)
                    }
                    IconButton(
                        onClick = {
                            onPickUsb { uri ->
                                scanning = true
                                status = "Scanning USB files..."
                                scope.launch {
                                    try {
                                        val savedCount = withContext(Dispatchers.IO) {
                                            val tree = DocumentFile.fromTreeUri(context, uri)
                                                ?: throw IllegalStateException("Unable to open the selected USB folder.")
                                            val scanId = System.currentTimeMillis()
                                            val scannedInputs = collectUsbSongs(tree)
                                            val count = songDatabase.saveScannedSongs(
                                                songs = scannedInputs,
                                                treeUri = uri.toString(),
                                                scanId = scanId
                                            )
                                            songDatabase.finishScan(uri.toString(), scanId)
                                            count
                                        }
                                        val catalog = withContext(Dispatchers.IO) {
                                            songDatabase.getAllSongs()
                                        }
                                        allSongs = catalog.map { it.toSong() }
                                        status = "Indexed $savedCount files. ${catalog.size} songs available."
                                    } catch (error: Exception) {
                                        status = "USB scan failed: ${error.localizedMessage ?: "Unknown error"}"
                                    } finally {
                                        scanning = false
                                    }
                                }
                            }
                        }
                    ) {
                        Icon(Icons.Default.Usb, contentDescription = "Pick USB", tint = Blue)
                    }
                }

                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { isNowPlayingExpanded = !isNowPlayingExpanded },
                    color = Panel,
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isNowPlayingExpanded) {
                                "NOW PLAYING: ${current?.title ?: "Nothing playing"}"
                            } else {
                                "NOW PLAYING"
                            },
                            color = TextWhite,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            imageVector = if (isNowPlayingExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = if (isNowPlayingExpanded) "Collapse song title" else "Expand song title",
                            tint = Blue
                        )
                    }
                }

                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(if (isFullScreen) 380.dp else 200.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.Black),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clickable {
                                playbackControlsVisible = true
                            }
                    ) {
                        AndroidView(
                            factory = { ctx ->
                                PlayerView(ctx).apply {
                                    this.player = player
                                    useController = false
                                    playerSurfaceView = videoSurfaceView as? SurfaceView
                                }
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                        if (current != null && playbackControlsVisible) {
                            Surface(
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                                    .padding(8.dp),
                                color = Color.Black.copy(alpha = 0.82f),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    horizontalArrangement = Arrangement.SpaceEvenly,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    IconButton(onClick = {
                                        val previous = previousSongs.lastOrNull()
                                        if (previous != null) {
                                            previousSongs = previousSongs.dropLast(1)
                                            current?.let { queue = listOf(it) + queue }
                                            current = null
                                            playSongDirect(previous)
                                        } else status = "No previous song in playback history."
                                        playbackControlsVisible = true
                                    }) {
                                        Icon(Icons.Default.SkipPrevious, contentDescription = "Previous", tint = TextWhite)
                                    }
                                    IconButton(onClick = {
                                        if (player.isPlaying) player.pause() else if (current != null) player.play()
                                        playbackUiTick++
                                        playbackControlsVisible = true
                                    }) {
                                        Icon(
                                            if (player.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                            contentDescription = if (player.isPlaying) "Pause" else "Play",
                                            tint = Blue
                                        )
                                    }
                                    IconButton(onClick = {
                                        if (queue.isNotEmpty()) {
                                            val nextSong = queue.first()
                                            queue = queue.drop(1)
                                            playSongDirect(nextSong)
                                        } else {
                                            player.stop()
                                            current = null
                                            status = "Queue is empty."
                                        }
                                        playbackControlsVisible = true
                                    }) {
                                        Icon(Icons.Default.SkipNext, contentDescription = "Next", tint = TextWhite)
                                    }
                                    TextButton(onClick = {
                                        isFullScreen = !isFullScreen
                                        playbackControlsVisible = true
                                    }) {
                                        Icon(
                                            if (isFullScreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                                            contentDescription = "Wide screen",
                                            tint = Blue
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Text("WIDE SCREEN", color = TextWhite, fontSize = 10.sp)
                                    }
                                }
                            }
                        }
                        if (current == null) {
                            Text(
                                "JJP KARAOKE",
                                modifier = Modifier.align(Alignment.Center),
                                color = Muted,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                // Capture the TV's actual video surface only while the phone monitor is open.
                LaunchedEffect(playbackMonitorEnabled, playerSurfaceView, current) {
                    if (playbackMonitorEnabled && current != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                        val surfaceView = playerSurfaceView
                        if (surfaceView != null) {
                            while (playbackMonitorEnabled && current != null) {
                                val width = surfaceView.width.coerceAtLeast(1)
                                val height = surfaceView.height.coerceAtLeast(1)
                                if (surfaceView.holder.surface.isValid) {
                                    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                                    try {
                                        PixelCopy.request(surfaceView, bitmap, { result ->
                                            if (result == PixelCopy.SUCCESS && playbackMonitorEnabled) {
                                                val output = ByteArrayOutputStream()
                                                bitmap.compress(Bitmap.CompressFormat.JPEG, 58, output)
                                                latestMonitorFrame.set(output.toByteArray())
                                            }
                                            bitmap.recycle()
                                        }, Handler(Looper.getMainLooper()))
                                    } catch (_: Exception) {
                                        bitmap.recycle()
                                    }
                                }
                                delay(650)
                            }
                        }
                    }
                }

                LaunchedEffect(playbackControlsVisible, playbackUiTick, current, isFullScreen) {
                    if (playbackControlsVisible && current != null && player.isPlaying) {
                        delay(3500)
                        playbackControlsVisible = false
                    }
                }

                // Collapsible reserved queue; playing one item keeps the remaining queue intact.
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = Panel,
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable { isQueueExpanded = !isQueueExpanded },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("RESERVED SONGS (${queue.size})", modifier = Modifier.weight(1f), color = Blue, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            Icon(if (isQueueExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = "Toggle reserved songs", tint = Blue)
                        }
                        if (isQueueExpanded) {
                            if (queue.isEmpty()) Text("No reserved songs yet.", color = Muted, fontSize = 11.sp, modifier = Modifier.padding(vertical = 6.dp))
                            else queue.forEachIndexed { index, song ->
                                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(song.songNumber.toString().padStart(5, '0'), color = Blue, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    Text(song.title, modifier = Modifier.weight(1f).padding(horizontal = 8.dp), color = TextWhite, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    IconButton(onClick = {
                                        queue = queue.filterIndexed { i, _ -> i != index }
                                        playSongDirect(song)
                                    }, modifier = Modifier.size(30.dp)) {
                                        Icon(Icons.Default.PlayArrow, contentDescription = "Play reserved song", tint = Blue)
                                    }
                                }
                            }
                        }
                    }
                }

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = Panel,
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = if (scanning) "Scanning USB..." else status,
                        color = if (scanning) Blue else TextWhite,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(10.dp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Type song title to search...", color = Muted, fontSize = 14.sp) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = Muted) },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Blue,
                        unfocusedBorderColor = Panel,
                        focusedContainerColor = Panel,
                        unfocusedContainerColor = Panel,
                        focusedTextColor = TextWhite,
                        unfocusedTextColor = TextWhite
                    ),
                    shape = RoundedCornerShape(8.dp),
                    singleLine = true
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "SONG LIST (${filtered.size})",
                            fontSize = 12.sp,
                            color = Blue,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    IconButton(onClick = { isSongListExpanded = !isSongListExpanded }) {
                        Icon(
                            imageVector = if (isSongListExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = if (isSongListExpanded) "Collapse song list" else "Expand song list",
                            tint = Blue
                        )
                    }
                }

                if (isSongListExpanded) {
                    LazyColumn(
                        state = songListState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .onKeyEvent { event ->
                                if (event.type == KeyEventType.KeyDown) {
                                    when (event.key) {
                                        Key.DirectionDown -> {
                                            scope.launch { songListState.animateScrollToItem((songListState.firstVisibleItemIndex + 1).coerceAtMost((filtered.size - 1).coerceAtLeast(0))) }
                                            true
                                        }
                                        Key.DirectionUp -> {
                                            scope.launch { songListState.animateScrollToItem((songListState.firstVisibleItemIndex - 1).coerceAtLeast(0)) }
                                            true
                                        }
                                        else -> false
                                    }
                                } else false
                            },
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        itemsIndexed(filtered) { index, song ->
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { addToQueue(song) },
                                color = Panel,
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = if (song.songNumber > 0) String.format(Locale.ROOT, "%05d", song.songNumber) else "-----",
                                        color = Blue,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = song.title,
                                            color = TextWhite,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        IconButton(
                                            onClick = { playSongDirect(song) },
                                            modifier = Modifier.size(28.dp)
                                        ) {
                                            Icon(Icons.Default.PlayArrow, contentDescription = "Play Now", tint = TextWhite)
                                        }
                                        IconButton(
                                            onClick = { addToQueue(song) },
                                            modifier = Modifier.size(28.dp)
                                        ) {
                                            Icon(Icons.Default.Add, contentDescription = "Reserve", tint = Blue)
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    Spacer(modifier = Modifier.weight(1f))
                }


            }
        }

        if (showSideMenu) {
            AlertDialog(
                onDismissRequest = { showSideMenu = false },
                containerColor = Panel,
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("JJP KARAOKE MENU", modifier = Modifier.weight(1f), color = TextWhite, fontWeight = FontWeight.Bold)
                        IconButton(onClick = { showSideMenu = false }) {
                            Icon(Icons.Default.Close, contentDescription = "Close menu", tint = Blue)
                        }
                    }
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("QR Phone Remote", "Song Library", "Reserved Songs", "Display Settings").forEach { item ->
                            OutlinedButton(
                                onClick = {
                                    activeMenuPage = item
                                    showSideMenu = false
                                    showMenuPage = true
                                },
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = TextWhite)
                            ) {
                                if (item == "QR Phone Remote") {
                                    Icon(Icons.Default.QrCode2, contentDescription = null, tint = Blue)
                                    Spacer(Modifier.width(8.dp))
                                }
                                Text(item)
                            }
                        }
                    }
                },
                confirmButton = {}
            )
        }

        if (showMenuPage) {
            AlertDialog(
                onDismissRequest = { showMenuPage = false },
                containerColor = Panel,
                title = { Text(activeMenuPage, color = TextWhite, fontWeight = FontWeight.Bold) },
                text = {
                    when (activeMenuPage) {
                        "QR Phone Remote" -> Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (phoneRemoteQr != null) {
                                Image(
                                    bitmap = phoneRemoteQr!!.asImageBitmap(),
                                    contentDescription = "Scan to open JJP Karaoke Phone Remote",
                                    modifier = Modifier.size(220.dp)
                                        .background(Color.White, RoundedCornerShape(8.dp))
                                        .padding(8.dp)
                                )
                            } else {
                                Icon(
                                    Icons.Default.QrCode2,
                                    contentDescription = null,
                                    tint = Blue,
                                    modifier = Modifier.size(64.dp)
                                )
                            }
                            Text(
                                phoneRemoteUrl ?: "Waiting for network address...",
                                color = TextWhite,
                                fontSize = 12.sp
                            )
                            Text(
                                phoneRemoteStatus,
                                color = Blue,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp
                            )
                            Text(
                                "Connect the phone and TV to the same Wi-Fi, then scan this QR code.",
                                color = Muted,
                                fontSize = 11.sp
                            )
                        }
                        "Song Library" -> Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 520.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "${allSongs.size} songs indexed on this device.",
                                color = Blue,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp
                            )
                            OutlinedTextField(
                                value = librarySearch,
                                onValueChange = { librarySearch = it },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                placeholder = { Text("Search song title or number...", color = Muted) },
                                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = Muted) },
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = Blue,
                                    unfocusedBorderColor = Panel,
                                    focusedContainerColor = Panel,
                                    unfocusedContainerColor = Panel,
                                    focusedTextColor = TextWhite,
                                    unfocusedTextColor = TextWhite
                                )
                            )
                            Text(
                                text = "SHOWING ${filteredLibrary.size} SONGS",
                                color = Muted,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold
                            )
                            if (filteredLibrary.isEmpty()) {
                                Text(
                                    text = if (allSongs.isEmpty()) "No songs are loaded. Scan your USB folder first." else "No songs match your search.",
                                    color = Muted,
                                    modifier = Modifier.padding(vertical = 12.dp)
                                )
                            } else {
                                LazyColumn(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(1f, fill = false)
                                        .heightIn(max = 350.dp),
                                    verticalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    itemsIndexed(
                                        filteredLibrary,
                                        key = { _, song -> song.uri.toString() }
                                    ) { _, song ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .background(Panel, RoundedCornerShape(8.dp))
                                                .padding(horizontal = 8.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = song.songNumber.toString().padStart(5, '0'),
                                                color = Blue,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.width(52.dp)
                                            )
                                            Column(
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Text(
                                                    text = song.title,
                                                    color = TextWhite,
                                                    fontSize = 12.sp,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                if (song.artist.isNotBlank()) {
                                                    Text(song.artist, color = Muted, fontSize = 10.sp, maxLines = 1)
                                                }
                                            }
                                            IconButton(
                                                onClick = { playSongDirect(song) },
                                                modifier = Modifier.size(38.dp)
                                            ) {
                                                Icon(Icons.Default.PlayArrow, contentDescription = "Play ${song.title}", tint = Blue)
                                            }
                                            IconButton(
                                                onClick = { addToQueue(song) },
                                                modifier = Modifier.size(38.dp)
                                            ) {
                                                Icon(Icons.Default.Add, contentDescription = "Reserve ${song.title}", tint = TextWhite)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        "Reserved Songs" -> Column(modifier = Modifier.heightIn(max = 420.dp)) {
                            if (queue.isEmpty()) Text("No reserved songs.", color = Muted)
                            else queue.forEachIndexed { index, song ->
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text("${index + 1}. ${song.title}", modifier = Modifier.weight(1f), color = TextWhite)
                                    IconButton(onClick = { queue = queue.filterIndexed { i, _ -> i != index }; playSongDirect(song) }) {
                                        Icon(Icons.Default.PlayArrow, contentDescription = "Play reserved song", tint = Blue)
                                    }
                                }
                            }
                        }
                        "Display Settings" -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("WIDE SCREEN expands only the playback area. Song List and Reserved Songs remain available below it.", color = Muted)
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showMenuPage = false }) { Text("CLOSE", color = Blue) }
                }
            )
        }
    }
}
