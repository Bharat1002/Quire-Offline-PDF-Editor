package com.quire.pdf.core.database

import java.io.File

/**
 * Resolves relative asset keys strictly as direct children of a managed directory,
 * rejecting path traversal, separators, and symlinks escaping the base directory.
 */
internal object SafeAssetPath {
    fun resolveChildFile(baseDir: File, assetKey: String): File? {
        if (assetKey.isBlank()) return null
        if (assetKey == "." || assetKey == "..") return null
        if (assetKey.contains('/') || assetKey.contains('\\') || assetKey.contains('\u0000')) {
            return null
        }
        if (assetKey.contains("..")) return null

        val canonicalBase = runCatching { baseDir.canonicalFile }.getOrNull() ?: return null
        val candidate = runCatching { File(canonicalBase, assetKey).canonicalFile }.getOrNull()
            ?: return null

        if (candidate.parentFile != canonicalBase) return null
        if (candidate.name != assetKey) return null
        return candidate
    }
}
