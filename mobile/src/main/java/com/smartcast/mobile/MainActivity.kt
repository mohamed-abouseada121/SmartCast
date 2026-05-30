package com.smartcast.mobile

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Size
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.smartcast.shared.DEFAULT_CONTROL_PORT
import com.smartcast.shared.DEFAULT_STREAM_PORT

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            SmartCastMobileApp()
        }
    }
}

@Composable
private fun SmartCastMobileApp() {
    MaterialTheme {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
        ) {
            val context = LocalContext.current
            var receiverAddress by remember { mutableStateOf("127.0.0.1:$DEFAULT_CONTROL_PORT") }
            var status by remember { mutableStateOf("Disconnected") }
            var selectedVideo by remember { mutableStateOf<SelectedVideo?>(null) }
            var videos by remember { mutableStateOf<List<SelectedVideo>>(emptyList()) }
            var discoveredDevices by remember { mutableStateOf<List<com.smartcast.shared.ReceiverDevice>>(emptyList()) }
            var showingVideoList by remember { mutableStateOf(false) }
            var searchQuery by remember { mutableStateOf("") }
            var sortOrder by remember { mutableStateOf(VideoLibraryScanner.SortOrder.DateDesc) }
            var groupByFolder by remember { mutableStateOf(false) }
            val streamServer = remember {
                VideoStreamServer(DEFAULT_STREAM_PORT, context.contentResolver).also { it.start() }
            }
            val controlClient = remember {
                CastControlClient { newStatus -> status = newStatus }
            }
            val nsdDiscovery = remember {
                NsdDiscovery(context) { devices -> discoveredDevices = devices }
            }
            fun scanVideos(query: String? = searchQuery.ifBlank { null }, sort: VideoLibraryScanner.SortOrder = sortOrder) {
                videos = VideoLibraryScanner.scan(context.contentResolver, sortOrder = sort, searchQuery = query)
                status = "Found ${videos.size} videos"
                showingVideoList = true
            }
            val permissionLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission(),
            ) { granted ->
                if (granted) {
                    scanVideos()
                } else {
                    status = "Video permission denied"
                }
            }
            val videoPicker = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocument(),
            ) { uri: Uri? ->
                if (uri != null) {
                    context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    selectedVideo = streamServer.setVideo(uri)
                    status = "Selected: ${selectedVideo?.title.orEmpty()}"
                }
            }

            LaunchedEffect(Unit) {
                val endpoint = parseReceiverEndpoint(receiverAddress)
                controlClient.connect(endpoint.host, endpoint.port)
            }

            DisposableEffect(Unit) {
                nsdDiscovery.startDiscovery()
                onDispose {
                    nsdDiscovery.stopDiscovery()
                    controlClient.disconnect()
                    streamServer.stop()
                }
            }

            if (showingVideoList) {
                VideoListScreen(
                    videos = videos,
                    searchQuery = searchQuery,
                    onSearchChange = { query ->
                        searchQuery = query
                        scanVideos(query = query.ifBlank { null })
                    },
                    sortOrder = sortOrder,
                    onSortChange = { newSort ->
                        sortOrder = newSort
                        scanVideos(sort = newSort)
                    },
                    groupByFolder = groupByFolder,
                    onGroupByFolderChange = { groupByFolder = it },
                    onBack = { showingVideoList = false },
                    onRefresh = { scanVideos() },
                    onSelect = { video ->
                        selectedVideo = streamServer.setVideo(video)
                        status = "Selected: ${video.title}"
                        showingVideoList = false
                    },
                )
            } else {
                ControllerScreen(
                    receiverAddress = receiverAddress,
                    onReceiverAddressChange = { receiverAddress = it },
                    discoveredDevices = discoveredDevices,
                    onDeviceSelected = { device ->
                        receiverAddress = "${device.host}:${device.port}"
                        controlClient.connect(device.host, device.port)
                    },
                    selectedVideo = selectedVideo,
                    status = status,
                    onConnect = {
                        val endpoint = parseReceiverEndpoint(receiverAddress)
                        if (endpoint.host.isEmpty()) {
                            status = "Enter TV address"
                        } else {
                            controlClient.connect(endpoint.host, endpoint.port)
                        }
                    },
                    onPickVideo = { videoPicker.launch(arrayOf("video/*")) },
                    onOpenVideoList = {
                        val permission = videoPermission()
                        if (permission == null || hasVideoPermission(context)) {
                            scanVideos()
                        } else {
                            permissionLauncher.launch(permission)
                        }
                    },
                    onCast = {
                        val video = selectedVideo
                        val phoneIp = DeviceNetwork.localIpv4Address()
                        if (video == null) {
                            status = "Select a video first"
                        } else if (phoneIp == null) {
                            status = "No Wi-Fi IP found"
                        } else {
                            val endpoint = parseReceiverEndpoint(receiverAddress)
                            val videoPath = Uri.encode(video.title)
                            val url = if (usesEmulatorBridge(endpoint)) {
                                "http://10.0.2.2:18080/video/$videoPath"
                            } else {
                                "http://$phoneIp:$DEFAULT_STREAM_PORT/video/$videoPath"
                            }
                            controlClient.play(url, video.title)
                        }
                    },
                    onSeekBack = { controlClient.seekBy(-10_000) },
                    onPlay = { controlClient.sendAction("resume") },
                    onPause = { controlClient.sendAction("pause") },
                    onSeekForward = { controlClient.seekBy(10_000) },
                    onStop = { controlClient.sendAction("stop") },
                )
            }
        }
    }
}

@Composable
private fun ControllerScreen(
    receiverAddress: String,
    onReceiverAddressChange: (String) -> Unit,
    discoveredDevices: List<com.smartcast.shared.ReceiverDevice>,
    onDeviceSelected: (com.smartcast.shared.ReceiverDevice) -> Unit,
    selectedVideo: SelectedVideo?,
    status: String,
    onConnect: () -> Unit,
    onPickVideo: () -> Unit,
    onOpenVideoList: () -> Unit,
    onCast: () -> Unit,
    onSeekBack: () -> Unit,
    onPlay: () -> Unit,
    onPause: () -> Unit,
    onSeekForward: () -> Unit,
    onStop: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.Top,
        horizontalAlignment = Alignment.Start,
    ) {
        Text(
            text = "SmartCast",
            style = MaterialTheme.typography.headlineLarge,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = "Mobile controller",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(24.dp))
        // Discovered devices
        Text(
            text = if (discoveredDevices.isEmpty()) "Scanning for TVs on network..." else "Discovered TVs:",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = if (discoveredDevices.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(8.dp))
        if (discoveredDevices.isNotEmpty()) {
            discoveredDevices.forEach { device ->
                Button(
                    onClick = { onDeviceSelected(device) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("${device.name} (${device.host}:${device.port})")
                }
                Spacer(modifier = Modifier.height(4.dp))
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
        OutlinedTextField(
            value = receiverAddress,
            onValueChange = onReceiverAddressChange,
            label = { Text("TV address") },
            singleLine = true,
        )
        Spacer(modifier = Modifier.height(16.dp))
        Button(onClick = onConnect) {
            Text("Connect")
        }
        Spacer(modifier = Modifier.height(16.dp))
        Button(onClick = onPickVideo) {
            Text("Select video file")
        }
        Spacer(modifier = Modifier.height(16.dp))
        Button(onClick = onOpenVideoList) {
            Text("Choose from videos")
        }
        Spacer(modifier = Modifier.height(16.dp))
        Button(onClick = onCast) {
            Text("Cast selected video")
        }
        Spacer(modifier = Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = onSeekBack) { Text("-10") }
            Button(onClick = onPlay) { Text("Play") }
            Button(onClick = onPause) { Text("Pause") }
            Button(onClick = onSeekForward) { Text("+10") }
            Button(onClick = onStop) { Text("Stop") }
        }
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = selectedVideo?.title ?: "No video selected",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = status,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun VideoListScreen(
    videos: List<SelectedVideo>,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    sortOrder: VideoLibraryScanner.SortOrder,
    onSortChange: (VideoLibraryScanner.SortOrder) -> Unit,
    groupByFolder: Boolean,
    onGroupByFolderChange: (Boolean) -> Unit,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onSelect: (SelectedVideo) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.Start,
    ) {
        Text(
            text = "Choose video",
            style = MaterialTheme.typography.headlineLarge,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = "${videos.size} videos found",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(12.dp))
        // Search field
        OutlinedTextField(
            value = searchQuery,
            onValueChange = onSearchChange,
            label = { Text("Search videos") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(modifier = Modifier.height(8.dp))
        // Sort and group controls
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Button(onClick = onBack) { Text("Back") }
            Button(onClick = onRefresh) { Text("Refresh") }
            Button(onClick = { onGroupByFolderChange(!groupByFolder) }) {
                Text(if (groupByFolder) "Ungroup" else "Group")
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            SortButton("Date", sortOrder, VideoLibraryScanner.SortOrder.DateDesc, VideoLibraryScanner.SortOrder.DateAsc, onSortChange)
            SortButton("Name", sortOrder, VideoLibraryScanner.SortOrder.NameAsc, VideoLibraryScanner.SortOrder.NameDesc, onSortChange)
            SortButton("Size", sortOrder, VideoLibraryScanner.SortOrder.SizeDesc, VideoLibraryScanner.SortOrder.SizeAsc, onSortChange)
            SortButton("Duration", sortOrder, VideoLibraryScanner.SortOrder.DurationDesc, VideoLibraryScanner.SortOrder.DurationAsc, onSortChange)
        }
        Spacer(modifier = Modifier.height(12.dp))
        if (videos.isEmpty()) {
            Text(
                text = "No videos found",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // Video list with optional folder grouping
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
        ) {
            if (groupByFolder) {
                val grouped = videos.groupBy { it.folder.ifBlank { "Other" } }
                grouped.forEach { (folder, folderVideos) ->
                    Text(
                        text = folder,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                    folderVideos.forEach { video ->
                        VideoItem(video, onSelect)
                    }
                }
            } else {
                videos.forEach { video ->
                    VideoItem(video, onSelect)
                }
            }
        }
    }
}

@Composable
private fun SortButton(
    label: String,
    current: VideoLibraryScanner.SortOrder,
    primary: VideoLibraryScanner.SortOrder,
    secondary: VideoLibraryScanner.SortOrder,
    onChange: (VideoLibraryScanner.SortOrder) -> Unit,
) {
    val isActive = current == primary || current == secondary
    val arrow = when (current) {
        primary -> " ↓"
        secondary -> " ↑"
        else -> ""
    }
    Button(
        onClick = { onChange(if (current == primary) secondary else primary) },
        colors = if (isActive) {
            androidx.compose.material3.ButtonDefaults.buttonColors()
        } else {
            androidx.compose.material3.ButtonDefaults.outlinedButtonColors()
        },
    ) {
        Text("$label$arrow", style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun VideoItem(video: SelectedVideo, onSelect: (SelectedVideo) -> Unit) {
    Button(
        onClick = { onSelect(video) },
        modifier = Modifier.fillMaxWidth(),
    ) {
        VideoChoiceContent(video)
    }
    Spacer(modifier = Modifier.height(6.dp))
}

@Composable
private fun VideoChoiceContent(video: SelectedVideo) {
    val context = LocalContext.current
    var thumbnail by remember(video.uri) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(video.uri) {
        thumbnail = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                context.contentResolver.loadThumbnail(video.uri, Size(320, 180), null)
            } else {
                null
            }
        }.getOrNull()
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .width(128.dp)
                .aspectRatio(16f / 9f)
                .background(Color(0xFF1B1B1F)),
            contentAlignment = Alignment.Center,
        ) {
            val image = thumbnail
            if (image != null) {
                Image(
                    bitmap = image.asImageBitmap(),
                    contentDescription = video.title,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            } else {
                Text(
                    text = "Video",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White,
                )
            }
        }
        Column(
            modifier = Modifier.weight(1f),
        ) {
            Text(
                text = video.title,
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                text = buildString {
                    append(formatFileSize(video.sizeBytes))
                    if (video.durationMs > 0) {
                        append(" • ")
                        append(formatDuration(video.durationMs))
                    }
                    if (video.folder.isNotBlank()) {
                        append(" • ")
                        append(video.folder)
                    }
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.72f),
            )
        }
    }
}

private fun formatFileSize(bytes: Long): String {
    if (bytes <= 0L) return "Unknown size"
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1024.0) {
        "%.1f GB".format(mb / 1024.0)
    } else {
        "%.1f MB".format(mb)
    }
}

private fun formatDuration(ms: Long): String {
    val totalSeconds = (ms / 1000).coerceAtLeast(0)
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%d:%02d".format(minutes, seconds)
    }
}

private fun videoPermission(): String? {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.READ_MEDIA_VIDEO
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }
}

private fun hasVideoPermission(context: android.content.Context): Boolean {
    val permission = videoPermission() ?: return true
    return ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
}

private data class ReceiverEndpoint(
    val host: String,
    val port: Int,
)

private fun parseReceiverEndpoint(value: String): ReceiverEndpoint {
    val trimmed = value.trim()
    val host = trimmed.substringBefore(":").trim()
    val port = trimmed.substringAfter(":", "")
        .toIntOrNull()
        ?: DEFAULT_CONTROL_PORT
    return ReceiverEndpoint(host = host, port = port)
}

private fun usesEmulatorBridge(endpoint: ReceiverEndpoint): Boolean {
    return endpoint.host == "127.0.0.1" ||
        endpoint.host.equals("localhost", ignoreCase = true) ||
        endpoint.port != DEFAULT_CONTROL_PORT
}
