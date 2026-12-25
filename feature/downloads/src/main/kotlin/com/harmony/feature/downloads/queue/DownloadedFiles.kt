package com.harmony.feature.downloads.queue

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** Removes a saved file the listener chose not to keep (a lossy copy they skipped, R12). */
@Singleton
class DownloadedFiles @Inject constructor(@ApplicationContext private val context: Context) {
    suspend fun delete(uri: String): Boolean = withContext(Dispatchers.IO) {
        val parsed = Uri.parse(uri)
        if (parsed.scheme == "file") return@withContext parsed.path?.let { File(it).delete() } ?: false
        runCatching {
            if (DocumentsContract.isDocumentUri(context, parsed)) DocumentsContract.deleteDocument(context.contentResolver, parsed)
            else context.contentResolver.delete(parsed, null, null) > 0
        }.getOrDefault(false)
    }
}
