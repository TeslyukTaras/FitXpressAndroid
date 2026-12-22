package com.hexis.bi.data.scan

import android.content.Context
import android.net.Uri
import com.hexis.bi.utils.constants.ScanPhotoConstants
import java.io.File
import java.io.FileNotFoundException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class ScanPhotoStore(private val context: Context) {

    private val root get() = File(context.cacheDir, ScanPhotoConstants.SCAN_PHOTO_DIRECTORY)

    suspend fun keep(scanId: String, photo: Uri, fileName: String): Uri = withContext(Dispatchers.IO) {
        val target = File(File(root, scanId).apply { mkdirs() }, fileName)
        val source = context.contentResolver.openInputStream(photo)
            ?: throw FileNotFoundException("Scan photo is not available")
        source.use { input -> target.outputStream().use { input.copyTo(it) } }
        Uri.fromFile(target)
    }

    fun discard(scanId: String) {
        File(root, scanId).deleteRecursively()
    }

    fun clear() {
        root.deleteRecursively()
    }
}
