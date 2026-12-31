package com.dylnezx.matcha.animator.engine.export

import android.content.Context
import android.net.Uri
import android.util.Log
import com.dylnezx.matcha.animator.data.model.Project
import com.dylnezx.matcha.animator.data.project.ProjectSerializer

class ProjectFileExporter(private val context: Context) {

    fun export(
        project: Project,
        outputUri: Uri,
        onProgress: (Float) -> Unit,
        onComplete: () -> Unit,
        onError: (Exception) -> Unit,
        isCancelled: () -> Boolean = { false }
    ) {
        Thread {
            try {
                if (isCancelled()) throw java.util.concurrent.CancellationException("Export cancelled")
                onProgress(0.2f)
                val json = ProjectSerializer.serializeProject(project)
                if (isCancelled()) throw java.util.concurrent.CancellationException("Export cancelled")
                onProgress(0.6f)

                val outputStream = context.contentResolver.openOutputStream(outputUri)
                    ?: throw IllegalStateException("Cannot open output stream for Project file")

                outputStream.use { out ->
                    out.write(json.toByteArray(Charsets.UTF_8))
                    out.flush()
                }

                onProgress(1.0f)
                onComplete()
            } catch (e: Exception) {
                if (e !is java.util.concurrent.CancellationException) {
                    Log.e("ProjectFileExporter", "Project File Export failed", e)
                }
                onError(e)
            }
        }.start()
    }
}
