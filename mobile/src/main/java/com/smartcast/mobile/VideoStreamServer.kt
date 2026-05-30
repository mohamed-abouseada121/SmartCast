package com.smartcast.mobile

import android.content.ContentResolver
import android.database.Cursor
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import android.webkit.MimeTypeMap
import fi.iki.elonen.NanoHTTPD

class VideoStreamServer(
    port: Int,
    private val contentResolver: ContentResolver,
) : NanoHTTPD(port) {
    private var selectedVideo: SelectedVideo? = null

    companion object {
        private const val TAG = "SmartCastStream"
    }

    fun setVideo(uri: Uri): SelectedVideo {
        val metadata = readMetadata(uri)
        selectedVideo = metadata
        return metadata
    }

    fun setVideo(video: SelectedVideo): SelectedVideo {
        selectedVideo = video
        return video
    }

    override fun serve(session: IHTTPSession): Response {
        val video = selectedVideo
            ?: return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "No video selected")

        Log.d(TAG, "${session.method} ${session.uri} range=${session.headers["range"]}")

        // HEAD request support for ExoPlayer probing
        if (session.method == Method.HEAD) {
            return serveHead(video)
        }

        return runCatching {
            val totalSize = video.sizeBytes
            val mimeType = resolvedMimeType(video)
            val rangeHeader = session.headers["range"]

            if (rangeHeader == null || totalSize <= 0L) {
                // No range or unknown size: stream the whole file
                val input = contentResolver.openInputStream(video.uri)
                    ?: return@runCatching notFound("Video unavailable")
                if (totalSize <= 0L) {
                    return@runCatching newChunkedResponse(Response.Status.OK, mimeType, input).apply {
                        addHeader("Accept-Ranges", "none")
                    }
                }
                return@runCatching newFixedLengthResponse(Response.Status.OK, mimeType, input, totalSize).apply {
                    addHeader("Accept-Ranges", "bytes")
                    addHeader("Content-Length", totalSize.toString())
                }
            }

            // Parse Range header
            val rangeSpec = rangeHeader.removePrefix("bytes=").trim()
            val (start, end) = parseRange(rangeSpec, totalSize)
                ?: return@runCatching newFixedLengthResponse(
                    Response.Status.RANGE_NOT_SATISFIABLE,
                    MIME_PLAINTEXT,
                    "Invalid range: $rangeHeader",
                ).apply {
                    addHeader("Content-Range", "bytes */$totalSize")
                }

            val length = end - start + 1
            val input = contentResolver.openInputStream(video.uri)
                ?: return@runCatching notFound("Video unavailable")
            if (start > 0) {
                var skipped = 0L
                while (skipped < start) {
                    val n = input.skip(start - skipped)
                    if (n <= 0) break
                    skipped += n
                }
            }

            Log.d(TAG, "Serving range $start-$end/$totalSize (${length} bytes)")

            newFixedLengthResponse(Response.Status.PARTIAL_CONTENT, mimeType, input, length).apply {
                addHeader("Accept-Ranges", "bytes")
                addHeader("Content-Length", length.toString())
                addHeader("Content-Range", "bytes $start-$end/$totalSize")
            }
        }.getOrElse { error ->
            Log.e(TAG, "Stream error", error)
            newFixedLengthResponse(Response.Status.INTERNAL_ERROR, MIME_PLAINTEXT, error.message ?: "Stream error")
        }
    }

    private fun serveHead(video: SelectedVideo): Response {
        val mimeType = resolvedMimeType(video)
        val totalSize = video.sizeBytes
        return newFixedLengthResponse(Response.Status.OK, mimeType, "").apply {
            addHeader("Accept-Ranges", if (totalSize > 0L) "bytes" else "none")
            if (totalSize > 0L) {
                addHeader("Content-Length", totalSize.toString())
            }
        }
    }

    /**
     * Parses HTTP Range spec: "start-end", "start-", "-suffix"
     * Returns (start, end) inclusive, or null if invalid.
     */
    private fun parseRange(spec: String, totalSize: Long): Pair<Long, Long>? {
        if (spec.startsWith("-")) {
            // Suffix range: bytes=-500 means last 500 bytes
            val suffix = spec.substring(1).toLongOrNull() ?: return null
            if (suffix <= 0) return null
            val start = (totalSize - suffix).coerceAtLeast(0L)
            return start to (totalSize - 1)
        }
        val parts = spec.split("-", limit = 2)
        val start = parts[0].toLongOrNull() ?: return null
        if (start >= totalSize) return null
        val end = if (parts.size > 1 && parts[1].isNotBlank()) {
            parts[1].toLongOrNull() ?: return null
        } else {
            totalSize - 1
        }
        val clampedEnd = end.coerceAtMost(totalSize - 1)
        if (start > clampedEnd) return null
        return start to clampedEnd
    }

    private fun resolvedMimeType(video: SelectedVideo): String {
        // If the system gives us a specific type, use it
        if (video.mimeType != "video/*" && video.mimeType.isNotBlank()) {
            return video.mimeType
        }
        // Try to infer from file extension
        val ext = video.title.substringAfterLast('.', "").lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "video/mp4"
    }

    private fun notFound(message: String): Response {
        return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, message)
    }

    private fun readMetadata(uri: Uri): SelectedVideo {
        var name = "Selected video"
        var size = -1L
        val cursor: Cursor? = contentResolver.query(uri, null, null, null, null)
        cursor?.use {
            val nameIndex = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val sizeIndex = it.getColumnIndex(OpenableColumns.SIZE)
            if (it.moveToFirst()) {
                if (nameIndex >= 0) name = it.getString(nameIndex) ?: name
                if (sizeIndex >= 0) size = it.getLong(sizeIndex)
            }
        }
        val mimeType = contentResolver.getType(uri) ?: "video/*"
        return SelectedVideo(
            uri = uri,
            title = name,
            sizeBytes = knownSize(uri, size),
            mimeType = mimeType,
        )
    }

    private fun knownSize(uri: Uri, queriedSize: Long): Long {
        if (queriedSize > 0L) return queriedSize
        return runCatching {
            contentResolver.openAssetFileDescriptor(uri, "r")?.use { descriptor ->
                descriptor.length.takeIf { it > 0L } ?: 0L
            } ?: 0L
        }.getOrDefault(0L)
    }
}

data class SelectedVideo(
    val uri: Uri,
    val title: String,
    val sizeBytes: Long,
    val mimeType: String,
    val durationMs: Long = 0L,
    val folder: String = "",
)
