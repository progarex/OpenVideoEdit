package org.libreframe.app

import java.io.File

internal fun withDeniedWrite(file: File, action: () -> Unit) {
    val parent = requireNotNull(file.parentFile)
    val existed = file.exists()
    check(parent.setWritable(false, false))
    try {
        if (existed) check(file.setWritable(false, false))
        action()
    } finally {
        check(parent.setWritable(true, true))
        if (existed) check(file.setWritable(true, true))
    }
}
