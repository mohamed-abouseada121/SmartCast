package com.smartcast.tv

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.smartcast.shared.DEFAULT_CONTROL_PORT
import org.json.JSONObject

class MainActivity : ComponentActivity() {
    private var server: CastControlServer? = null
    private var player: ExoPlayer? = null
    private var nsdAdvertiser: NsdAdvertiser? = null
    private val serverStatus = mutableStateOf("Starting receiver")
    private val hasVideo = mutableStateOf(false)
    private val currentStreamUrl = mutableStateOf("")

    // Thread-safe cached player state (updated on main thread, read from any thread)
    @Volatile private var cachedPositionMs = 0L
    @Volatile private var cachedDurationMs = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        player = ExoPlayer.Builder(this).build().also { exoPlayer ->
            exoPlayer.addListener(
                object : Player.Listener {
                    override fun onPlayerError(error: PlaybackException) {
                        serverStatus.value = "Playback error: ${error.message ?: error.errorCodeName}"
                    }

                    override fun onPlaybackStateChanged(playbackState: Int) {
                        updateCachedPosition(exoPlayer)
                        serverStatus.value = when (playbackState) {
                            Player.STATE_BUFFERING -> "Buffering"
                            Player.STATE_READY -> if (exoPlayer.isPlaying) "Playing" else "Ready"
                            Player.STATE_ENDED -> "Ended"
                            Player.STATE_IDLE -> serverStatus.value
                            else -> serverStatus.value
                        }
                    }

                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        updateCachedPosition(exoPlayer)
                        if (isPlaying) {
                            serverStatus.value = "Playing"
                        }
                    }
                },
            )
        }
        startControlServer()
        setContent {
            SmartCastTvApp(
                status = serverStatus.value,
                streamUrl = currentStreamUrl.value,
                player = player,
                hasVideo = hasVideo.value,
            )
        }
    }

    override fun onDestroy() {
        nsdAdvertiser?.unregister()
        nsdAdvertiser = null
        server?.stop()
        server = null
        player?.release()
        player = null
        super.onDestroy()
    }

    private fun startControlServer() {
        server = CastControlServer(
            port = DEFAULT_CONTROL_PORT,
            onEvent = { event -> runOnUiThread { serverStatus.value = event } },
            onCommand = ::handleCommand,
        ).also {
            runCatching {
                it.start()
                serverStatus.value = "Ready on port $DEFAULT_CONTROL_PORT"
                // Advertise via NSD
                nsdAdvertiser = NsdAdvertiser(this).also { adv -> adv.register(DEFAULT_CONTROL_PORT) }
            }.onFailure { error ->
                serverStatus.value = "Server error: ${error.message ?: "unknown"}"
            }
        }
    }

    private fun handleCommand(rawMessage: String): String? {
        return runCatching {
            val json = JSONObject(rawMessage)
            when (json.optString("action")) {
                "hello" -> {
                    runOnUiThread {
                        serverStatus.value = "Mobile connected"
                    }
                    statusJson("connected", "TV ready")
                }

                "pause" -> {
                    runOnUiThread {
                        player?.pause()
                        player?.let { updateCachedPosition(it) }
                        serverStatus.value = "Paused"
                    }
                    playerStatusJson("paused", "Paused")
                }

                "resume" -> {
                    runOnUiThread {
                        player?.play()
                        player?.let { updateCachedPosition(it) }
                        serverStatus.value = "Playing"
                    }
                    playerStatusJson("playing", "Playing")
                }

                "stop" -> {
                    runOnUiThread {
                        player?.stop()
                        player?.clearMediaItems()
                        hasVideo.value = false
                        currentStreamUrl.value = ""
                        cachedPositionMs = 0L
                        cachedDurationMs = 0L
                        serverStatus.value = "Stopped"
                    }
                    statusJson("stopped", "Stopped")
                }

                "seekBy" -> {
                    val deltaMs = json.optLong("deltaMs", 0)
                    runOnUiThread {
                        val currentPlayer = player
                        val newPosition = ((currentPlayer?.currentPosition ?: 0L) + deltaMs)
                            .coerceAtLeast(0L)
                        currentPlayer?.seekTo(newPosition)
                        currentPlayer?.let { updateCachedPosition(it) }
                        serverStatus.value = "Seek: ${newPosition / 1000}s"
                    }
                    playerStatusJson("seeking", "Seeked")
                }

                "play" -> {
                    val url = json.getString("url")
                    val title = json.optString("title", "Playing video")
                    runOnUiThread {
                        serverStatus.value = "Playing: $title"
                        currentStreamUrl.value = url
                        hasVideo.value = true
                        player?.setMediaItem(MediaItem.fromUri(url))
                        player?.prepare()
                        player?.playWhenReady = true
                    }
                    statusJson("playing", "Playing: $title")
                }

                "status" -> {
                    playerStatusJson("status", serverStatus.value)
                }

                else -> statusJson("ignored", "Unknown command")
            }
        }.getOrElse { error ->
            runOnUiThread {
                serverStatus.value = "Command error: ${error.message ?: "unknown"}"
            }
            statusJson("error", error.message ?: "Command error")
        }
    }

    private fun playerStatusJson(state: String, message: String): String {
        return statusJson(state, message, cachedPositionMs, cachedDurationMs)
    }

    private fun updateCachedPosition(exoPlayer: ExoPlayer) {
        cachedPositionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
        cachedDurationMs = exoPlayer.duration.coerceAtLeast(0L)
    }

    private fun statusJson(
        state: String,
        message: String,
        positionMs: Long = 0L,
        durationMs: Long = 0L,
    ): String {
        return JSONObject()
            .put("type", "status")
            .put("state", state)
            .put("message", message)
            .put("positionMs", positionMs)
            .put("durationMs", durationMs)
            .toString()
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun SmartCastTvApp(
    status: String,
    streamUrl: String,
    player: ExoPlayer?,
    hasVideo: Boolean,
) {
    MaterialTheme {
        if (hasVideo && player != null) {
            Box(modifier = Modifier.fillMaxSize()) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { context ->
                        PlayerView(context).apply {
                            this.player = player
                            useController = true
                        }
                    },
                    update = { view -> view.player = player },
                )
                Column(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .background(Color(0xAA101820))
                        .padding(18.dp),
                ) {
                    Text(
                        text = status,
                        style = MaterialTheme.typography.titleLarge,
                        color = Color(0xFF2EC4B6),
                    )
                    if (streamUrl.isNotBlank()) {
                        Text(
                            text = streamUrl,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xAAFFFFFF),
                        )
                    }
                }
            }
        } else {
            Surface(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xFF101820)),
                color = Color(0xFF101820),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(56.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = "SmartCast TV",
                        style = MaterialTheme.typography.displayMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                    )
                    Spacer(modifier = Modifier.height(18.dp))
                    Text(
                        text = "Ready to receive on port $DEFAULT_CONTROL_PORT",
                        style = MaterialTheme.typography.headlineSmall,
                        color = Color(0xFFB8C7D9),
                    )
                    Spacer(modifier = Modifier.height(18.dp))
                    Text(
                        text = status,
                        style = MaterialTheme.typography.titleLarge,
                        color = Color(0xFF2EC4B6),
                    )
                }
            }
        }
    }
}
