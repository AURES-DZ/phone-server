package dev.phoneserver

import org.json.JSONObject
import java.io.File

/**
 * The dashboard's layout and look (overview widgets, sidebar order, theme, density, custom
 * links), kept on the phone so they follow the user to every browser. The dashboard owns the
 * format; the phone only checks it is a JSON object of reasonable size.
 */
class UiPrefs(private val file: File, private val onSaved: ((String) -> Unit)? = null) {
    fun handle(r: Request, seg: List<String>): Response = when {
        seg.isEmpty() && r.method == "GET" -> Response.json(read())
        seg.isEmpty() && r.method == "PUT" -> {
            val text = String(r.body, Charsets.UTF_8)
            if (text.length > MAX) Response.error(413, "Layout is too large")
            else try {
                val o = JSONObject(text).put("updated", System.currentTimeMillis())
                write(o)
                Response.json(o)
            } catch (_: org.json.JSONException) {
                Response.error(400, "Expected a JSON object")
            }
        }
        seg.isEmpty() && r.method == "DELETE" -> { file.delete(); Response.ok() }
        else -> Response.error(404, "No such endpoint")
    }

    private fun read(): JSONObject = synchronized(FILE_LOCK) {
        try {
            if (file.isFile) JSONObject(file.readText()) else JSONObject()
        } catch (_: Exception) {
            JSONObject()
        }
    }

    private fun write(o: JSONObject) {
        val text = o.toString()
        synchronized(FILE_LOCK) {
            val tmp = File(file.path + ".tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(file)) throw java.io.IOException("could not save the layout")
        }
        onSaved?.invoke(text)
    }

    /**
     * Native appearance choice writes the canonical dashboard theme (AppearanceCore contract),
     * keeping the other layout/font/widget preferences intact. Malformed input starts fresh.
     */
    fun syncThemeFromConfig(appearance: String) {
        synchronized(FILE_LOCK) {
            val existing = try {
                if (file.isFile) file.readText() else null
            } catch (_: Exception) {
                null
            }
            val tmp = File(file.path + ".tmp")
            tmp.writeText(AppearanceCore.prefsFromConfig(appearance, existing))
            if (!tmp.renameTo(file)) throw java.io.IOException("could not save the layout")
        }
    }

    companion object {
        const val MAX = 256 * 1024
        private val FILE_LOCK = Any()
    }
}

