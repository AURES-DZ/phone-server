package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject

/**
 * REQ-20261223-160 PHOTOREC-1: install-on-demand PhotoRec status + read-only dry-run plan.
 * No recovery execution happens here; validation is delegated to PhotoRecCore and raw block
 * mode stays privileged/deferred. Execution in this slice is explicitly dry-run.
 */
internal fun Dashboard.dashboardPhotoRecRoutes(r: Request, seg: List<String>, peer: Peer?, phoneControl: PhoneControl): Response? {
    if (seg.firstOrNull() != "photorec") return null
    val def = apps.catalog.firstOrNull { it.id == "photorec" }
    val installed = def != null && apps.isInstalled(def)
    return when {
        r.method == "GET" && seg.size == 1 -> Response.json(JSONObject()
            .put("installed", installed).put("package", "testdisk")
            .put("families", JSONArray(PhotoRecCore.FILE_FAMILIES))
            .put("defaultMode", PhotoRecCore.MODE_IMAGE)
            .put("privileged", false).put("blockSupported", false)
            .put("execution", "dry-run").put("running", Jobs.running))
        r.method == "POST" && seg == listOf("photorec", "scan") -> {
            if (!installed) return Response.error(409, "Install PhotoRec first (Modules -> PhotoRec)")
            val body = runCatching { r.json() }.getOrNull() ?: return Response.error(400, "Expected a JSON object")
            if (Jobs.running) return Response.error(409, "Wait for the current job to finish")
            val families = body.optJSONArray("fileFamilies")?.let { a ->
                (0 until a.length()).mapNotNull { i -> a.optString(i).takeIf { it.isNotBlank() } }
            } ?: PhotoRecCore.FILE_FAMILIES
            val req = PhotoRecCore.ScanRequest(
                mode = body.optString("mode", PhotoRecCore.MODE_IMAGE),
                source = body.optString("source", ""),
                outputDir = body.optString("outputDir", ""),
                fileFamilies = families,
                confirmed = body.optBoolean("confirmed", false),
                freeBytes = body.optLong("freeBytes", 0L),
                sourceBytes = body.optLong("sourceBytes", 0L),
            )
            if (req.mode == PhotoRecCore.MODE_BLOCK) {
                return Response.error(403, "Raw block mode needs privileged access and is not enabled in this slice; use an image file")
            }
            val d = PhotoRecCore.decide(req, privileged = false)
            if (!d.allowed) return Response.error(400, d.reason)
            val cmd = PhotoRecCore.command(req)
            mcp.auditEvent(r.client, "dashboard", "photorec.plan", JSONObject().put("dryRun", true).put("families", req.fileFamilies.size))
            Jobs.begin("Planning PhotoRec scan")
            try {
                Jobs.line("Read-only plan (dry-run; no recovery executed): " + cmd.joinToString(" "))
                Jobs.line("Output: ${req.outputDir} · free-space guard ${d.requiredFreeBytes} bytes · families ${req.fileFamilies.joinToString(",")}")
                Jobs.line("Execution is disabled until device-verified Phase 2; no files were recovered.")
            } finally {
                Jobs.finish(null)
            }
            Response.json(JSONObject().put("ok", true).put("dryRun", true).put("readOnly", true)
                .put("requiredFreeBytes", d.requiredFreeBytes).put("command", JSONArray(cmd)))
        }
        else -> null
    }
}
