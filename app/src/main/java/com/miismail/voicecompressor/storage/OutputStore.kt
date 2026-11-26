package com.miismail.voicecompressor.storage

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import com.miismail.voicecompressor.core.Naming
import com.miismail.voicecompressor.core.VoiceSettings
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

data class SavedFile(
    val displayName: String,
    /** Human-readable location, e.g. "Music/VoiceCompressor/memo.mp3". */
    val location: String,
    /** content:// URI for playing it, if the system indexed it. */
    val uri: Uri?,
)

/**
 * Publishes a finished MP3 into the shared Music/VoiceCompressor folder.
 * Existing files are never overwritten: a clash becomes "name (1).mp3".
 */
object OutputStore {

    /** True if saving needs the legacy WRITE_EXTERNAL_STORAGE permission (Android 8-9). */
    val needsLegacyPermission: Boolean get() = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q

    suspend fun publish(context: Context, finished: File, desiredName: String): SavedFile =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) publishMediaStore(context, finished, desiredName)
        else publishLegacy(context, finished, desiredName)

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun publishMediaStore(context: Context, finished: File, desiredName: String): SavedFile {
        val resolver = context.contentResolver
        val collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val relativePath = "${Environment.DIRECTORY_MUSIC}/${VoiceSettings.OUTPUT_FOLDER}/"
        // Pick a free name ourselves: MediaStore's own de-duplication isn't consistent across versions.
        val name = Naming.uniqueName(desiredName) { candidate -> mediaStoreHas(context, relativePath, candidate) }

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, VoiceSettings.OUTPUT_MIME)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            // Hidden from other apps until fully written: the MediaStore analogue of a .part file.
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: throw IOException("Could not create file in Music folder.")
        try {
            resolver.openOutputStream(uri, "w")?.use { out ->
                finished.inputStream().use { it.copyTo(out) }
            } ?: throw IOException("Could not open file in Music folder for writing.")
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
        val finalName = resolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: name
        return SavedFile(finalName, "$relativePath$finalName", uri)
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun mediaStoreHas(context: Context, relativePath: String, name: String): Boolean {
        val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val args = arrayOf(relativePath, name)
        val sel = "${MediaStore.MediaColumns.RELATIVE_PATH}=? AND ${MediaStore.MediaColumns.DISPLAY_NAME}=?"
        val queryArgs = android.os.Bundle().apply {
            putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, sel)
            putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args)
            // Count pending (half-written) and trashed entries too: they still hold the name.
            // (Android 10 has no query arg for this; an insert clash there is renamed by MediaStore.)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
                putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
            }
        }
        return context.contentResolver.query(collection, arrayOf(MediaStore.MediaColumns._ID), queryArgs, null)
            ?.use { it.count > 0 } ?: false
    }

    @Suppress("DEPRECATION")
    private suspend fun publishLegacy(context: Context, finished: File, desiredName: String): SavedFile {
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), VoiceSettings.OUTPUT_FOLDER)
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Cannot create ${dir.path}.")
        val name = Naming.uniqueName(desiredName) { File(dir, it).exists() }
        val target = File(dir, name)
        val part = File(dir, "$name.part")
        try {
            finished.inputStream().use { input -> part.outputStream().use { input.copyTo(it) } }
            if (!part.renameTo(target)) throw IOException("Cannot rename ${part.name}.")
        } catch (e: Exception) {
            part.delete()
            throw e
        }
        val uri = withTimeoutOrNull(5_000) {
            suspendCancellableCoroutine { cont ->
                MediaScannerConnection.scanFile(context, arrayOf(target.path), arrayOf(VoiceSettings.OUTPUT_MIME)) { _, u ->
                    if (cont.isActive) cont.resume(u)
                }
            }
        }
        return SavedFile(name, "${Environment.DIRECTORY_MUSIC}/${VoiceSettings.OUTPUT_FOLDER}/$name", uri)
    }
}
