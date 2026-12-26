package dev.phoneserver

/**
 * REQ-20261223-160 PhotoRec skeleton guard: pure scan request validation and PhotoRec argv
 * planning. No process execution here; callers must run the returned read-only command through
 * the existing Jobs scheduler. Default mode is image-file (no root); raw block requires an
 * explicit privileged signal and confirmation, and free space must cover a 1.2x recovery margin.
 */
object PhotoRecCore {
    const val MODE_IMAGE = "image"
    const val MODE_BLOCK = "block"
    val MODES = listOf(MODE_IMAGE, MODE_BLOCK)
    val FILE_FAMILIES = listOf("jpg", "png", "mp4", "pdf", "zip", "doc", "audio", "other")

    data class ScanRequest(
        val mode: String = MODE_IMAGE,
        val source: String = "",
        val outputDir: String = "",
        val fileFamilies: List<String> = FILE_FAMILIES,
        val confirmed: Boolean = false,
        val freeBytes: Long = 0L,
        val sourceBytes: Long = 0L,
    )

    data class Decision(
        val allowed: Boolean,
        val reason: String,
        val requiredFreeBytes: Long,
        val readOnly: Boolean = true,
    )

    fun requiredFreeBytes(sourceBytes: Long): Long =
        if (sourceBytes <= 0L) 0L else (sourceBytes / 5L) * 6L + if ((sourceBytes / 5L) * 6L < sourceBytes + sourceBytes / 5L) 1L else 0L

    fun decide(req: ScanRequest, privileged: Boolean = false): Decision {
        val need = requiredFreeBytes(req.sourceBytes.coerceAtLeast(0L))
        val blocked = { reason: String -> Decision(false, reason, need, readOnly = true) }
        if (req.mode !in MODES) return blocked("invalid-mode")
        if (req.source.isBlank()) return blocked("missing-source")
        if (req.outputDir.isBlank()) return blocked("missing-output")
        if (req.mode == MODE_BLOCK && !privileged) return blocked("privilege-required")
        if (!req.confirmed) return blocked("confirmation-required")
        if (req.source.trimEnd('/') == req.outputDir.trimEnd('/')) return blocked("same-path")
        val fam = req.fileFamilies.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct()
        if (fam.isEmpty() || fam.any { it !in FILE_FAMILIES }) return blocked("invalid-families")
        if (req.freeBytes < need) return blocked("insufficient-space")
        return Decision(true, "ok", need, readOnly = true)
    }

    /** PhotoRec argv for an allowed read-only scan; never adds repair/write options. */
    fun command(req: ScanRequest): List<String> {
        val fam = req.fileFamilies.map { it.trim().lowercase() }.filter { it in FILE_FAMILIES }.distinct()
        return listOf("/d", req.outputDir, "/cmd", req.source, "fileopt," + fam.joinToString(","))
    }
}
