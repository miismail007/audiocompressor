package com.miismail.voicecompressor.encoder

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import com.miismail.voicecompressor.core.Tags

/** The one file the user picked or shared. */
data class SourceFile(
    val uri: Uri,
    val displayName: String,
    /** -1 if the provider doesn't report a size. */
    val sizeBytes: Long,
    val durationMs: Long?,
    val tags: Tags,
) {
    companion object {
        /** Reads name, size, duration and tags. Does blocking I/O; call off the main thread. */
        fun inspect(context: Context, uri: Uri): SourceFile {
            var name: String? = null
            var size = -1L
            if (uri.scheme == "file") {
                val f = java.io.File(uri.path!!)
                name = f.name
                size = f.length()
            } else {
                context.contentResolver.query(
                    uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null,
                )?.use { c ->
                    if (c.moveToFirst()) {
                        val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val si = c.getColumnIndex(OpenableColumns.SIZE)
                        if (ni >= 0 && !c.isNull(ni)) name = c.getString(ni)
                        if (si >= 0 && !c.isNull(si)) size = c.getLong(si)
                    }
                }
            }
            if (size < 0) {
                size = runCatching {
                    context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length }
                }.getOrNull() ?: -1L
            }

            var duration: Long? = null
            var tags = Tags()
            runCatching {
                val r = MediaMetadataRetriever()
                try {
                    r.setDataSource(context, uri)
                    fun get(key: Int) = r.extractMetadata(key)?.takeIf { it.isNotBlank() }
                    duration = get(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                    tags = Tags(
                        title = get(MediaMetadataRetriever.METADATA_KEY_TITLE),
                        artist = get(MediaMetadataRetriever.METADATA_KEY_ARTIST),
                        album = get(MediaMetadataRetriever.METADATA_KEY_ALBUM),
                        albumArtist = get(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST),
                        year = get(MediaMetadataRetriever.METADATA_KEY_YEAR),
                        genre = get(MediaMetadataRetriever.METADATA_KEY_GENRE),
                        track = get(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER),
                    )
                } finally {
                    r.release()
                }
            }

            return SourceFile(
                uri = uri,
                displayName = name ?: uri.lastPathSegment ?: "recording",
                sizeBytes = size,
                durationMs = duration,
                tags = tags,
            )
        }
    }
}
