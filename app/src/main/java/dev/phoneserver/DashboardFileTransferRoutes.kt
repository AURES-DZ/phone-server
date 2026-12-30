package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject

// File Transfer hub API (REQ-20261230-011, T3): status, settings, users and audit.
// Reached only through Dashboard.handle()'s authorized(r) gate. Never returns a
// password, a PBKDF2 verifier or a TLS private key; a generated password is sent
// once with `Cache-Control: no-store`.

internal fun Dashboard.dashboardFileTransferRoutes(
    r: Request,
    seg: List<String>,
    peer: Peer?,
    phoneControl: PhoneControl,
): Response? {
    if (seg.firstOrNull() != "filetransfer") return null
    return when {
        r.method == "GET" && seg == listOf("filetransfer", "status") -> Response.json(fileTransferStatus())
        r.method == "POST" && seg == listOf("filetransfer", "settings") -> fileTransferSettingsSave(r)
        r.method == "POST" && seg == listOf("filetransfer", "users") -> fileTransferCreateUser(r)
        r.method == "POST" && seg.size == 4 && seg[1] == "users" && seg[3] == "rotate" -> fileTransferRotateUser(r, seg[2])
        r.method == "DELETE" && seg.size == 3 && seg[1] == "users" -> fileTransferDeleteUser(r, seg[2])
        r.method == "GET" && seg == listOf("filetransfer", "audit") -> Response.json(fileTransferAudit())
        else -> null
    }
}

// GET /api/filetransfer/status: settings, users (verifier metadata only), liveness,
// SFTP, TLS fingerprint and ready-to-copy endpoints.
internal fun Dashboard.fileTransferStatus(): JSONObject {
    val s = cfg.fileTransferSettings()
    val users = FileTransferCore.readUsersFile(paths.fileTransferUsers)
    val lanHost = Device.localIps().firstOrNull()
    val tsHost = if (cfg.tailscaleEnabled) cfg.tailscaleHostname else null
    val certText = runCatching { paths.fileTransferCert.readText() }.getOrDefault("")
    val userItems = JSONArray()
    for (u in users) {
        userItems.put(JSONObject().put("name", u.name).put("readOnly", u.readOnly).put("createdAt", u.createdAt))
    }
    return JSONObject()
        .put("enabled", s.enabled)
        .put("ftpEnabled", s.ftpEnabled)
        .put("ftpPlainEnabled", s.ftpPlainEnabled)
        .put("webdavEnabled", s.webdavEnabled)
        .put("ftpPort", s.ftpPort)
        .put("webdavPort", s.webdavPort)
        .put("bindHost", s.bindHost)
        .put("passiveMin", s.passiveMin)
        .put("passiveMax", s.passiveMax)
        .put("readOnly", s.readOnly)
        .put("roots", JSONArray(s.roots))
        .put("running", daemon("filetransfer") != null)
        .put("userCount", users.size)
        .put("users", userItems)
        .put("sftp", JSONObject().put("enabled", cfg.sshEnabled).put("port", cfg.sshPort))
        .put("tlsFingerprint", FileTransferCore.certFingerprint(certText) ?: JSONObject.NULL)
        .put("endpoints", FileTransferCore.endpointsJson(FileTransferCore.endpoints(s, lanHost, tsHost, cfg.sshPort)))
        .put("security", JSONObject()
            .put("anonymousLoginAllowed", false)
            .put("plaintextFtpRequiresAcknowledgement", s.ftpPlainEnabled))
}

// POST /api/filetransfer/settings: merge the body over current, validate, persist, restart.
internal fun Dashboard.fileTransferSettingsSave(r: Request): Response {
    val body = r.json()
    val next = FileTransferCore.settingsFrom(cfg.fileTransferSettings(), body)
    val check = FileTransferCore.validate(next, acknowledgePlaintext = body.optBoolean("acknowledgePlaintext", false))
    if (!check.ok) return Response.error(400, check.error ?: "invalid file transfer settings")
    cfg.saveFileTransferSettings(next)
    mcp.auditEvent(r.client, "dashboard", "filetransfer.settings",
        JSONObject().put("enabled", next.enabled).put("running", daemon("filetransfer") != null), null)
    // The daemon's config is rewritten from Config at start; a settings change needs a restart.
    ServerService.restart(ctx)
    return Response.json(JSONObject().put("saved", true))
}

// POST /api/filetransfer/users: create a user; a generated password is returned once with no-store.
internal fun Dashboard.fileTransferCreateUser(r: Request): Response {
    val body = r.json()
    val name = body.optString("name").trim()
    val nameErr = FileTransferCore.usernameError(name)
    if (nameErr != null) return Response.error(400, nameErr)
    if (name.equals("anonymous", true) || name.equals("ftp", true)) {
        return Response.error(400, "reserved username")
    }
    val provided = body.has("password") && body.optString("password").isNotEmpty()
    val password = if (provided) body.optString("password") else FileTransferCore.generatePassword()
    val passErr = FileTransferCore.passwordError(password)
    if (passErr != null) return Response.error(400, passErr)
    val readOnly = if (body.has("readOnly")) body.optBoolean("readOnly") else false
    val users = FileTransferCore.readUsersFile(paths.fileTransferUsers)
    if (users.any { it.name.equals(name, true) }) return Response.error(409, "user exists")
    val user = FileTransferCore.makeUser(name, password, readOnly, System.currentTimeMillis() / 1000)
    val next = users + user
    FileTransferCore.writeUsersFile(paths.fileTransferUsers, next)
    mcp.auditEvent(r.client, "dashboard", "filetransfer.user.create", JSONObject().put("name", name), null)
    val resp = JSONObject()
        .put("ok", true)
        .put("user", JSONObject().put("name", user.name).put("readOnly", user.readOnly).put("createdAt", user.createdAt))
    if (!provided) resp.put("password", password)
    val headers = if (!provided) mapOf("Cache-Control" to "no-store") else emptyMap()
    return Response.json(resp, 200, headers)
}

// POST /api/filetransfer/users/{name}/rotate: replace the verifier; generated password returned once.
internal fun Dashboard.fileTransferRotateUser(r: Request, name: String): Response {
    val body = r.json()
    val users = FileTransferCore.readUsersFile(paths.fileTransferUsers)
    val idx = users.indexOfFirst { it.name.equals(name, true) }
    if (idx < 0) return Response.error(404, "no such user")
    val old = users[idx]
    val provided = body.has("password") && body.optString("password").isNotEmpty()
    val password = if (provided) body.optString("password") else FileTransferCore.generatePassword()
    val passErr = FileTransferCore.passwordError(password)
    if (passErr != null) return Response.error(400, passErr)
    val readOnly = if (body.has("readOnly")) body.optBoolean("readOnly") else old.readOnly
    val user = FileTransferCore.makeUser(name, password, readOnly, old.createdAt)
    val next = users.toMutableList()
    next[idx] = user
    FileTransferCore.writeUsersFile(paths.fileTransferUsers, next)
    mcp.auditEvent(r.client, "dashboard", "filetransfer.user.rotate", JSONObject().put("name", name), null)
    val resp = JSONObject()
        .put("ok", true)
        .put("user", JSONObject().put("name", user.name).put("readOnly", user.readOnly))
    val headers = if (!provided) mapOf("Cache-Control" to "no-store") else emptyMap()
    if (!provided) resp.put("password", password)
    return Response.json(resp, 200, headers)
}

// DELETE /api/filetransfer/users/{name}: remove the stored verifier.
internal fun Dashboard.fileTransferDeleteUser(r: Request, name: String): Response {
    val users = FileTransferCore.readUsersFile(paths.fileTransferUsers)
    val next = users.filter { !it.name.equals(name, true) }
    if (next.size == users.size) return Response.error(404, "no such user")
    FileTransferCore.writeUsersFile(paths.fileTransferUsers, next)
    mcp.auditEvent(r.client, "dashboard", "filetransfer.user.delete", JSONObject().put("name", name), null)
    return Response.json(JSONObject().put("ok", true))
}

// GET /api/filetransfer/audit: bounded, projected audit events (no secrets, no file contents).
internal fun Dashboard.fileTransferAudit(): JSONObject {
    val text = FileTransferCore.readAuditText(paths.fileTransferAudit)
    return JSONObject().put("events", FileTransferCore.auditEvents(text))
}
