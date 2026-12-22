package io.github.tanay7.photostudio.core

import android.app.PendingIntent
import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext

/** One picture in the device's media store. Width and height are as displayed (orientation applied). */
data class MediaItem(
    val id: Long,
    val uri: Uri,
    val name: String,
    val mime: String,
    val size: Long,
    val width: Int,
    val height: Int,
    /** Milliseconds since 1970: when it was taken, or when the file was last changed if that is unknown. */
    val date: Long,
    /** When the file last changed (seconds since 1970): a changed picture needs a new thumbnail. */
    val modified: Long,
    val bucketId: Long,
    val bucketName: String,
    val relativePath: String,
    val favorite: Boolean,
    /** For pictures in the recycle bin: when Android deletes them for good (milliseconds since 1970). */
    val expires: Long = 0L,
)

/** An album: a folder of pictures, as Samsung Gallery lists them. */
data class Album(val id: Long, val name: String, val count: Int, val cover: MediaItem)

/** Reads pictures from MediaStore and asks Android for the user's consent to change ones the app didn't make. */
class MediaRepository(private val context: Context) {
    private val resolver: ContentResolver get() = context.contentResolver
    private val collection: Uri = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)

    private val projection = arrayOf(
        MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME, MediaStore.Images.Media.MIME_TYPE,
        MediaStore.Images.Media.SIZE, MediaStore.Images.Media.WIDTH, MediaStore.Images.Media.HEIGHT,
        MediaStore.Images.Media.ORIENTATION, MediaStore.Images.Media.DATE_TAKEN, MediaStore.Images.Media.DATE_MODIFIED,
        MediaStore.Images.Media.BUCKET_ID, MediaStore.Images.Media.BUCKET_DISPLAY_NAME, MediaStore.Images.Media.RELATIVE_PATH,
        MediaStore.Images.Media.IS_FAVORITE, MediaStore.Images.Media.DATE_EXPIRES,
    )

    /** Every picture, newest first. */
    suspend fun load(trashed: Boolean = false): List<MediaItem> = withContext(Dispatchers.IO) {
        val args = Bundle().apply {
            putStringArray(ContentResolver.QUERY_ARG_SORT_COLUMNS, arrayOf(MediaStore.Images.Media.DATE_MODIFIED))
            putInt(ContentResolver.QUERY_ARG_SORT_DIRECTION, ContentResolver.QUERY_SORT_DIRECTION_DESCENDING)
            putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, if (trashed) MediaStore.MATCH_ONLY else MediaStore.MATCH_EXCLUDE)
            putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_EXCLUDE)
        }
        val out = ArrayList<MediaItem>()
        try {
            resolver.query(collection, projection, args, null)?.use { c ->
                val iId = c.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                val iName = c.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
                val iMime = c.getColumnIndexOrThrow(MediaStore.Images.Media.MIME_TYPE)
                val iSize = c.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE)
                val iW = c.getColumnIndexOrThrow(MediaStore.Images.Media.WIDTH)
                val iH = c.getColumnIndexOrThrow(MediaStore.Images.Media.HEIGHT)
                val iO = c.getColumnIndexOrThrow(MediaStore.Images.Media.ORIENTATION)
                val iTaken = c.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_TAKEN)
                val iMod = c.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_MODIFIED)
                val iBucket = c.getColumnIndexOrThrow(MediaStore.Images.Media.BUCKET_ID)
                val iBucketName = c.getColumnIndexOrThrow(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
                val iPath = c.getColumnIndexOrThrow(MediaStore.Images.Media.RELATIVE_PATH)
                val iFav = c.getColumnIndexOrThrow(MediaStore.Images.Media.IS_FAVORITE)
                val iExp = c.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_EXPIRES)
                while (c.moveToNext()) {
                    val id = c.getLong(iId)
                    val rot = c.getInt(iO)
                    val w = c.getInt(iW); val h = c.getInt(iH)
                    val taken = if (c.isNull(iTaken)) 0L else c.getLong(iTaken)
                    out += MediaItem(
                        id = id,
                        uri = ContentUris.withAppendedId(collection, id),
                        name = c.getString(iName) ?: "Picture",
                        mime = c.getString(iMime) ?: "image/*",
                        size = c.getLong(iSize),
                        width = if (rot == 90 || rot == 270) h else w,
                        height = if (rot == 90 || rot == 270) w else h,
                        date = if (taken > 0) taken else c.getLong(iMod) * 1000L,
                        modified = c.getLong(iMod),
                        bucketId = c.getLong(iBucket),
                        bucketName = c.getString(iBucketName) ?: "Pictures",
                        relativePath = c.getString(iPath) ?: "",
                        favorite = c.getInt(iFav) == 1,
                        expires = if (c.isNull(iExp)) 0L else c.getLong(iExp) * 1000L,
                    )
                }
            }
        } catch (_: Exception) {
            // No permission (yet) or no shared storage: an empty gallery, and the permission card says why.
        }
        out.sortedByDescending { it.date }
    }

    /** Emits whenever any picture is added, changed or removed. */
    fun changes(): Flow<Unit> = callbackFlow {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { trySend(Unit) }
        }
        resolver.registerContentObserver(collection, true, observer)
        awaitClose { resolver.unregisterContentObserver(observer) }
    }

    fun trashRequest(uris: List<Uri>, trash: Boolean): PendingIntent = MediaStore.createTrashRequest(resolver, uris, trash)
    fun deleteRequest(uris: List<Uri>): PendingIntent = MediaStore.createDeleteRequest(resolver, uris)
    fun favoriteRequest(uris: List<Uri>, favorite: Boolean): PendingIntent = MediaStore.createFavoriteRequest(resolver, uris, favorite)

    companion object {
        fun albums(items: List<MediaItem>): List<Album> =
            items.groupBy { it.bucketId }.map { (id, list) -> Album(id, list.first().bucketName, list.size, list.first()) }
                .sortedWith(compareByDescending<Album> { it.name.equals("Camera", true) }.thenByDescending { it.count })
    }
}
