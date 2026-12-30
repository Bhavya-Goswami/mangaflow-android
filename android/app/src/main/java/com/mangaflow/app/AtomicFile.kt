package com.mangaflow.app

import java.io.File
import java.io.FileOutputStream
import java.io.IOException

object AtomicFile {

    fun writeText(file: File, text: String) {
        val parent = file.parentFile
        if (parent != null && !parent.exists()) {
            parent.mkdirs()
        }
        val tmp = if (parent != null) {
            File(parent, file.name + ".tmp")
        } else {
            File(file.name + ".tmp")
        }
        try {
            FileOutputStream(tmp).use { out ->
                out.write(text.toByteArray(Charsets.UTF_8))
                out.flush()
                out.fd.sync()
            }
            if (!tmp.renameTo(file)) {
                if (file.exists()) {
                    file.delete()
                }
                if (!tmp.renameTo(file)) {
                    throw IOException("Failed to rename $tmp to $file")
                }
            }
        } catch (t: Throwable) {
            try {
                tmp.delete()
            } catch (_: Exception) {
                // Best effort cleanup.
            }
            throw t
        }
    }
}
