package org.libreframe.app

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File
import java.io.FileNotFoundException

internal fun exportDocumentIdentities(context: Context, uri: Uri, metadataOnlySource: Boolean = false): Set<String> = buildSet {
    add(uri.normalizeScheme().toString())
    if (uri.scheme == "file") add("file:${File(requireNotNull(uri.path)).canonicalPath}")
    if (DocumentsContract.isDocumentUri(context, uri)) {
        add("document:${uri.authority}:${DocumentsContract.getDocumentId(uri)}")
    }
    val canonical = try {
        context.contentResolver.canonicalize(uri)
    } catch (error: SecurityException) {
        if (!metadataOnlySource) throw error
        null
    } catch (error: FileNotFoundException) {
        if (!metadataOnlySource) throw error
        null
    }
    canonical?.let {
        add(it.normalizeScheme().toString())
        if (DocumentsContract.isDocumentUri(context, it)) {
            add("document:${it.authority}:${DocumentsContract.getDocumentId(it)}")
        }
    }
}
