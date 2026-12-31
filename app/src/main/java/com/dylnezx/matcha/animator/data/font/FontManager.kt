package com.dylnezx.matcha.animator.data.font

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap

object FontManager {
    private const val TAG = "FontManager"
    private const val FONTS_DIR_NAME = "fonts"
    private val typefaceCache = ConcurrentHashMap<String, Typeface>()

    fun getFontsDirectory(context: Context): File {
        val dir = File(context.filesDir, FONTS_DIR_NAME)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return dir
    }

    fun getAvailableFonts(context: Context): List<String> {
        val list = mutableListOf("Default", "SansSerif", "Serif", "Monospace")
        val dir = getFontsDirectory(context)
        val files = dir.listFiles { file ->
            val ext = file.extension.lowercase()
            ext == "ttf" || ext == "otf"
        }
        files?.sortedBy { it.name }?.forEach {
            list.add(it.name)
        }
        return list
    }

    fun importFont(context: Context, uri: Uri): Result<String> {
        return try {
            var fileName: String? = null
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameIndex >= 0 && cursor.moveToFirst()) {
                    fileName = cursor.getString(nameIndex)
                }
            }

            if (fileName == null) {
                fileName = "font_${System.currentTimeMillis()}.ttf"
            }

            // Ensure valid extension
            val lower = fileName!!.lowercase()
            if (!lower.endsWith(".ttf") && !lower.endsWith(".otf")) {
                fileName = "$fileName.ttf"
            }

            // Sanitize file name
            val safeFileName = fileName!!.replace("[^a-zA-Z0-9._-]".toRegex(), "_")
            val targetFile = File(getFontsDirectory(context), safeFileName)

            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(targetFile).use { output ->
                    input.copyTo(output)
                }
            } ?: return Result.failure(Exception("Failed to read selected font"))

            // Verify typeface is loadable
            val tf = try {
                Typeface.createFromFile(targetFile)
            } catch (e: Exception) {
                targetFile.delete()
                return Result.failure(Exception("Invalid TTF/OTF font file: ${e.localizedMessage}"))
            }

            if (tf == null) {
                targetFile.delete()
                return Result.failure(Exception("Failed to decode font file"))
            }

            typefaceCache.clear()
            Result.success(safeFileName)
        } catch (e: Exception) {
            Log.e(TAG, "Error importing font", e)
            Result.failure(e)
        }
    }

    fun deleteFont(context: Context, fileName: String): Boolean {
        val file = File(getFontsDirectory(context), fileName)
        if (file.exists()) {
            val deleted = file.delete()
            typefaceCache.clear()
            return deleted
        }
        return false
    }

    fun getTypeface(context: Context?, fontFamily: String, isBold: Boolean, isItalic: Boolean): Typeface {
        val style = when {
            isBold && isItalic -> Typeface.BOLD_ITALIC
            isBold -> Typeface.BOLD
            isItalic -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }

        val cacheKey = "$fontFamily-$style"
        typefaceCache[cacheKey]?.let { return it }

        // Check if custom font in app storage
        if (context != null) {
            val customFile = File(getFontsDirectory(context), fontFamily)
            if (customFile.exists()) {
                try {
                    val baseTf = Typeface.createFromFile(customFile)
                    val resultTf = if (style != Typeface.NORMAL) {
                        Typeface.create(baseTf, style)
                    } else {
                        baseTf
                    }
                    typefaceCache[cacheKey] = resultTf
                    return resultTf
                } catch (e: Exception) {
                    Log.w(TAG, "Could not load custom font $fontFamily, falling back to default", e)
                }
            }
        }

        val fallbackTf = when (fontFamily) {
            "Serif" -> Typeface.create(Typeface.SERIF, style)
            "Monospace" -> Typeface.create(Typeface.MONOSPACE, style)
            "SansSerif" -> Typeface.create(Typeface.SANS_SERIF, style)
            else -> Typeface.create(Typeface.DEFAULT, style)
        }
        typefaceCache[cacheKey] = fallbackTf
        return fallbackTf
    }
}
