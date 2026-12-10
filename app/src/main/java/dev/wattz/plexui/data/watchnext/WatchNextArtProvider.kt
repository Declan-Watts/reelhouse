package dev.wattz.plexui.data.watchnext

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileNotFoundException

internal const val WATCH_NEXT_ART_AUTHORITY_SUFFIX = ".watchnext"

/**
 * Read-only artwork for our Watch Next programs. The launcher loads content://<pkg>.watchnext/<name>
 * so it never needs a Plex URL with a token. Only names [WatchNextPublisher] writes are served.
 */
class WatchNextArtProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val name = uri.lastPathSegment
        if (mode != "r" || uri.pathSegments.size != 1 || !isWatchNextArtName(name)) throw FileNotFoundException()
        val dir = context?.filesDir ?: throw FileNotFoundException()
        val file = File(File(dir, WATCH_NEXT_ART_DIR), "$name.jpg")
        if (!file.isFile) throw FileNotFoundException()
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri): String = "image/jpeg"

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
