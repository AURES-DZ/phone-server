package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The smart cleanup tool: scans Phone Server's own leftovers (dead daemons, rotated and oversized
 * logs, temp files in the app cache, Alpine /tmp leftovers), reports them grouped with sizes, and
 * reclaims exactly what was scanned when asked. User data is never listed: the scan only looks at
 * [Paths] locations and the supervisor, never at projects, phone storage or module data.
 */
object Cleanup {
    private const val TEMP_MIN_AGE_MS = 60 * 60_000L       // 1 h: no update/backup can still be writing
    private const val LOG_MIN_AGE_MS = 60 * 60_000L        // 1 h
    private const val BIG_LOG_CAP = 2L * 1024 * 1024      // 2 MB
    private const val ALPINE_TMP_MIN_AGE_MS = 6L * 60 * 60_000 // 6 h

    private fun itemsJson(items: List<CleanupCore.Item>): JSONArray = JSONArray().also { a ->
        for (it in items) a.put(JSONObject()
            .put("id", it.id).put("category", it.category).put("label", it.label)
            .put("path", it.path).put("size", it.size).put("kind", it.kind))
    }

    /** Scans and returns {categories: [{id, items, reclaimable}], totalReclaimable, daemons}. Never throws. */
    fun scan(paths: Paths, now: Long = System.currentTimeMillis()): JSONObject {
        val byCat = linkedMapOf<String, MutableList<CleanupCore.Item>>()
        fun add(category: String, item: CleanupCore.Item) = byCat.getOrPut(category) { mutableListOf() }.add(item)

        // Dead daemons: reclaim memory/CPU by restarting them (the supervisor retries anyway).
        // wireState, not state.name: current main surfaces degraded/failed/sleeping there, and
        // a sleeping daemon must never be listed as dead (isDeadDaemon excludes "sleeping").
        for (d in ServerService.supervisor?.daemons ?: emptyList()) {
            if (CleanupCore.isDeadDaemon(d.wireState)) {
                add("processes", CleanupCore.Item(
                    CleanupCore.itemId("processes", d.spec.name), "processes",
                    "${d.spec.name} (${d.wireState}, ${d.restarts} restarts)",
                    d.spec.name, 0L, "daemon"))
            }
        }

        // Rotated logs and oversized uncapped logs.
        paths.logs.takeIf { it.isDirectory }?.listFiles()?.orEmpty()?.forEach { f ->
            if (!f.isFile) return@forEach
            val age = now - f.lastModified()
            when {
                CleanupCore.isRotatedLog(f.name) ->
                    add("logs", CleanupCore.Item(CleanupCore.itemId("logs", f.path), "logs", f.name, f.path, f.length(), "file"))
                CleanupCore.isOversizedLog(f.name, f.length(), age, BIG_LOG_CAP, LOG_MIN_AGE_MS) ->
                    add("logs", CleanupCore.Item(CleanupCore.itemId("logs", f.path), "logs", f.name, f.path, f.length(), "file"))
            }
        }

        // Temp leftovers in the app cache (crashed imports, finished updates, old backups).
        paths.tmp.takeIf { it.isDirectory }?.listFiles()?.orEmpty()?.forEach { f ->
            if (!f.isFile) return@forEach
            if (CleanupCore.isTempLeftover(f.name, now - f.lastModified(), TEMP_MIN_AGE_MS))
                add("temp", CleanupCore.Item(CleanupCore.itemId("temp", f.path), "temp", f.name, f.path, f.length(), "file"))
        }

        // Alpine /tmp leftovers from killed proot runs.
        File(paths.root, "alpine/tmp").takeIf { it.isDirectory }?.listFiles()?.orEmpty()?.forEach { f ->
            if (!f.isFile) return@forEach
            if (CleanupCore.isAlpineTmpLeftover(now - f.lastModified(), ALPINE_TMP_MIN_AGE_MS))
                add("alpineTmp", CleanupCore.Item(CleanupCore.itemId("alpineTmp", f.path), "alpineTmp", f.name, f.path, f.length(), "file"))
        }

        val categories = JSONArray()
        var total = 0L
        for (cat in CleanupCore.CATEGORIES) {
            val items = byCat[cat] ?: continue
            val rec = CleanupCore.reclaimable(items)
            total += rec
            categories.put(JSONObject().put("id", cat).put("items", itemsJson(items)).put("reclaimable", rec))
        }
        return JSONObject()
            .put("categories", categories)
            .put("totalReclaimable", total)
            .put("scannedAt", now)
    }

    /**
     * Applies a plan: re-scans, acts only on ids that are still present ([CleanupCore.applicable]),
     * deletes files and restarts daemons. Returns what was reclaimed; never throws.
     */
    fun apply(paths: Paths, requested: List<String>, now: Long = System.currentTimeMillis()): JSONObject {
        val scanned = scan(paths, now)
        val all = CleanupCore.CATEGORIES.flatMap { cat ->
            val c = (0 until scanned.getJSONArray("categories").length())
                .map { scanned.getJSONArray("categories").getJSONObject(it) }
                .firstOrNull { it.getString("id") == cat } ?: return@flatMap emptyList<CleanupCore.Item>()
            val a = c.getJSONArray("items")
            (0 until a.length()).map { i -> a.getJSONObject(i) }.map {
                CleanupCore.Item(it.getString("id"), cat, it.getString("label"), it.getString("path"), it.getLong("size"), it.getString("kind"))
            }
        }
        val todo = CleanupCore.applicable(requested, all)
        val deleted = JSONArray()
        var bytes = 0L
        val restarted = JSONArray()
        for (item in todo) {
            if (item.kind == "file") {
                val f = File(item.path)
                // Re-check the id still matches this exact path, then delete.
                if (CleanupCore.itemId(item.category, f.path) == item.id && f.isFile && f.delete()) {
                    deleted.put(item.label); bytes += item.size
                }
            } else {
                ServerService.supervisor?.daemons?.firstOrNull { it.spec.name == item.path }?.let {
                    it.restart(); restarted.put(item.label)
                }
            }
        }
        return JSONObject()
            .put("deleted", deleted).put("restarted", restarted)
            .put("bytes", bytes).put("count", deleted.length() + restarted.length())
    }
}
