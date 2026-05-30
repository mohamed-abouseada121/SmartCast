package com.smartcast.mobile

import android.content.ContentResolver
import android.content.ContentUris
import android.provider.MediaStore

object VideoLibraryScanner {

    enum class SortOrder {
        DateDesc, DateAsc, NameAsc, NameDesc, SizeDesc, SizeAsc, DurationDesc, DurationAsc
    }

    fun scan(
        contentResolver: ContentResolver,
        limit: Int = 200,
        sortOrder: SortOrder = SortOrder.DateDesc,
        searchQuery: String? = null,
    ): List<SelectedVideo> {
        val collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.MIME_TYPE,
            MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.DATA,
        )
        val orderClause = when (sortOrder) {
            SortOrder.DateDesc -> "${MediaStore.Video.Media.DATE_ADDED} DESC"
            SortOrder.DateAsc -> "${MediaStore.Video.Media.DATE_ADDED} ASC"
            SortOrder.NameAsc -> "${MediaStore.Video.Media.DISPLAY_NAME} ASC"
            SortOrder.NameDesc -> "${MediaStore.Video.Media.DISPLAY_NAME} DESC"
            SortOrder.SizeDesc -> "${MediaStore.Video.Media.SIZE} DESC"
            SortOrder.SizeAsc -> "${MediaStore.Video.Media.SIZE} ASC"
            SortOrder.DurationDesc -> "${MediaStore.Video.Media.DURATION} DESC"
            SortOrder.DurationAsc -> "${MediaStore.Video.Media.DURATION} ASC"
        }

        val selection = if (!searchQuery.isNullOrBlank()) {
            "${MediaStore.Video.Media.DISPLAY_NAME} LIKE ?"
        } else null

        val selectionArgs = if (!searchQuery.isNullOrBlank()) {
            arrayOf("%$searchQuery%")
        } else null

        return contentResolver.query(
            collection,
            projection,
            selection,
            selectionArgs,
            orderClause,
        )?.use { cursor ->
            val idIndex = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
            val nameIndex = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
            val sizeIndex = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
            val mimeIndex = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.MIME_TYPE)
            val durationIndex = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
            val dataIndex = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATA)
            buildList {
                while (cursor.moveToNext() && size < limit) {
                    val id = cursor.getLong(idIndex)
                    val uri = ContentUris.withAppendedId(collection, id)
                    val filePath = cursor.getString(dataIndex) ?: ""
                    val folder = filePath.substringBeforeLast('/').substringAfterLast('/')
                    add(
                        SelectedVideo(
                            uri = uri,
                            title = cursor.getString(nameIndex) ?: "Video $id",
                            sizeBytes = cursor.getLong(sizeIndex).coerceAtLeast(0L),
                            mimeType = cursor.getString(mimeIndex) ?: "video/*",
                            durationMs = cursor.getLong(durationIndex).coerceAtLeast(0L),
                            folder = folder,
                        ),
                    )
                }
            }
        }.orEmpty()
    }
}
