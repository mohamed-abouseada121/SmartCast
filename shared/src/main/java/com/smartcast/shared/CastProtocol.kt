package com.smartcast.shared

const val DEFAULT_CONTROL_PORT = 9090
const val DEFAULT_STREAM_PORT = 8080

enum class CastAction {
    Play,
    Pause,
    Stop,
    Seek,
    Status,
    Error
}

data class CastCommand(
    val action: CastAction,
    val url: String? = null,
    val positionMs: Long? = null,
    val requestId: String = "",
)

data class PlaybackState(
    val isConnected: Boolean = false,
    val isPlaying: Boolean = false,
    val title: String = "",
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val message: String = "",
)

data class ReceiverDevice(
    val name: String,
    val host: String,
    val port: Int = DEFAULT_CONTROL_PORT,
    val isConnected: Boolean = false,
)
