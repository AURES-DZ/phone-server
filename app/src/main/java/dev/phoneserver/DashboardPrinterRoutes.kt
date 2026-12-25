package dev.phoneserver

import org.json.JSONObject

// PRINT-R1: printers and the USB/Bluetooth device inventory.
internal fun Dashboard.dashboardPrinterRoutes(
    r: Request,
    seg: List<String>,
    peer: Peer?,
    phoneControl: PhoneControl,
): Response? {
    if (seg.firstOrNull() != "printers") return null
    val printers = Printers(ctx)
    return when {
        r.method == "GET" && seg == listOf("printers") -> Response.json(printers.status())

        r.method == "POST" && seg == listOf("printers", "discover") -> {
            val found = printers.discover()
            val merged = PrinterCore.merge(printers.saved(), found)
            mcp.auditEvent(r.client, "dashboard", "printers.discover",
                JSONObject().put("found", found.size).put("hosts", printers.lanHosts().size))
            Response.json(JSONObject().put("ok", true)
                .put("found", PrinterCore.listJson(found))
                .put("saved", PrinterCore.listJson(merged))
                .put("hosts", printers.lanHosts().size))
        }

        r.method == "POST" && seg == listOf("printers", "add") -> {
            val b = r.json()
            val out = printers.add(
                b.optString("name"), b.optString("kind", "network"),
                b.optString("address"), b.optInt("port", PrinterCore.DEFAULT_PORT),
            )
            val ok = out.optBoolean("ok")
            mcp.auditEvent(r.client, "dashboard", "printers.add",
                JSONObject().put("kind", b.optString("kind", "network")).put("ok", ok),
                if (ok) null else out.optString("error"))
            if (ok) Response.json(out) else Response.error(400, out.optString("error", "Could not add the printer"))
        }

        r.method == "POST" && seg == listOf("printers", "remove") -> {
            val id = r.json().optString("id")
            mcp.auditEvent(r.client, "dashboard", "printers.remove", JSONObject().put("id", id))
            Response.json(printers.remove(id))
        }

        r.method == "POST" && seg == listOf("printers", "test") -> {
            val id = r.json().optString("id")
            val out = printers.test(id)
            mcp.auditEvent(r.client, "dashboard", "printers.test",
                JSONObject().put("id", id).put("ok", out.optBoolean("ok")),
                if (out.optBoolean("ok")) null else out.optString("error"))
            Response.json(out)
        }

        r.method == "POST" && seg == listOf("printers", "print") -> {
            val b = r.json()
            val id = b.optString("id")
            val text = b.optString("text")
            val out = printers.printText(id, text)
            mcp.auditEvent(r.client, "dashboard", "printers.print",
                JSONObject().put("id", id).put("bytes", out.optInt("bytes"))
                    .put("ok", out.optBoolean("ok")).put("truncated", out.optBoolean("truncated")),
                if (out.optBoolean("ok")) null else out.optString("error"))
            Response.json(out)
        }

        r.method == "POST" && seg == listOf("printers", "usb") -> {
            val name = r.json().optString("name")
            val out = printers.requestUsb(name)
            mcp.auditEvent(r.client, "dashboard", "printers.usb",
                JSONObject().put("name", name).put("ok", out.optBoolean("ok")),
                if (out.optBoolean("ok")) null else out.optString("error"))
            Response.json(out)
        }

        else -> Response.error(404, "No such printer endpoint")
    }
}
