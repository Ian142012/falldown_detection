package com.example.barofall.data.pattern

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Lists and loads pre-collected CSV patterns from `assets/patterns/`.
 */
class AssetPatternLoader(private val context: Context) {

    suspend fun listPatternFiles(): List<String> = withContext(Dispatchers.IO) {
        context.assets.list(PATTERNS_DIR)
            ?.filter { it.endsWith(".csv", ignoreCase = true) }
            ?.sorted()
            ?: emptyList()
    }

    suspend fun loadPattern(fileName: String): CsvPatternSequence = withContext(Dispatchers.IO) {
        context.assets.open("$PATTERNS_DIR/$fileName").bufferedReader().use { reader ->
            CsvPatternParser.parse(fileName, reader.lineSequence())
        }
    }

    companion object {
        private const val PATTERNS_DIR = "patterns"
    }
}
