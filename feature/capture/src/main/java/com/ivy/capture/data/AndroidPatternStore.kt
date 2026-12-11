package com.ivy.capture.data

import android.content.Context
import com.ivy.capture.engine.ml.PatternStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Learned patterns in the app's private storage.
 *
 * Kept out of Room and out of Ivy's backup on purpose: patterns are re-learned from a
 * handful of review decisions, and they are derived data. Keeping them here means no
 * schema surface and no backup-format compatibility burden.
 */
@Singleton
class AndroidPatternStore @Inject constructor(
    @ApplicationContext private val context: Context,
) : PatternStore {

    private val file: File
        get() = File(context.filesDir, FILE_NAME)

    override suspend fun read(): String? = withContext(Dispatchers.IO) {
        file.takeIf { it.exists() }?.readText()
    }

    override suspend fun write(json: String): Unit = withContext(Dispatchers.IO) {
        val target = file
        val tmp = File(target.parentFile, "$FILE_NAME.tmp")
        tmp.writeText(json)
        if (!tmp.renameTo(target)) {
            target.writeText(json)
            tmp.delete()
        }
    }

    private companion object {
        const val FILE_NAME = "sms_patterns_v1.json"
    }
}
