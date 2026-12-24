package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject

/**
 * The one normalized shape behind the Communications section (MSC-R1 P1).
 *
 * Pure and Android-free: it projects the three real sources (call log, SMS,
 * notification inbox) into [Item], merges them across cluster devices without
 * duplicates, marks stale device data honestly and redacts for shared views.
 * No provider is read here - callers supply rows they already fetched.
 */
object CommsCore {
    enum class Kind {
        CALL, MESSAGE, NOTIFICATION, ALERT;

        val wire: String get() = name.lowercase()
    }

    enum class State {
        LIVE, STALE, UNAVAILABLE;

        val wire: String get() = name.lowercase()
    }

    /** How long a device's data may be shown as live after its last heartbeat. */
    const val LIVE_WINDOW_MS: Long = 90_000L

    data class Item(
        val id: String,
        val kind: Kind,
        val deviceId: String,
        val deviceName: String,
        val direction: String,
        val appOrContact: String,
        val address: String,
        val title: String,
        val body: String,
        val timestamp: Long,
        val read: Boolean,
        val state: State,
        val actions: List<String>,
        val sourceRef: String,
    ) {
        fun json(): JSONObject = JSONObject()
            .put("id", id).put("kind", kind.wire)
            .put("deviceId", deviceId).put("deviceName", deviceName)
            .put("direction", direction).put("appOrContact", appOrContact)
            .put("address", address).put("title", title).put("body", body)
            .put("timestamp", timestamp).put("read", read).put("state", state.wire)
            .put("actions", JSONArray(actions)).put("sourceRef", sourceRef)

        /** The same item as another cluster view may see it: no digits, no content. */
        fun redacted(): Item = copy(
            address = CallLogCore.maskNumber(address),
            appOrContact = if (kind == Kind.NOTIFICATION || kind == Kind.ALERT) appOrContact else CallLogCore.maskNumber(appOrContact),
            body = "",
        )
    }

    fun listJson(items: List<Item>): JSONArray = JSONArray().apply { items.forEach { put(it.json()) } }

    /** Parses one item from another phone's comms reply; null when a required field is absent. */
    fun fromJson(o: JSONObject?): Item? {
        o ?: return null
        val kind = Kind.entries.firstOrNull { it.wire == o.optString("kind").trim().lowercase() } ?: return null
        val id = o.optString("id").trim()
        if (id.isEmpty()) return null
        val state = State.entries.firstOrNull { it.wire == o.optString("state").trim().lowercase() } ?: State.STALE
        val actions = mutableListOf<String>()
        val arr = o.optJSONArray("actions")
        if (arr != null) for (i in 0 until arr.length()) actions += arr.optString(i)
        return Item(
            id = id, kind = kind,
            deviceId = o.optString("deviceId"), deviceName = o.optString("deviceName"),
            direction = o.optString("direction", "none"), appOrContact = o.optString("appOrContact"),
            address = o.optString("address"), title = o.optString("title"), body = o.optString("body"),
            timestamp = o.optLong("timestamp", 0), read = o.optBoolean("read", true),
            state = state, actions = actions, sourceRef = o.optString("sourceRef"),
        )
    }

    /** Live only while the device is online and its heartbeat is inside the window. */
    fun stateFor(online: Boolean, lastSeenAgeMs: Long?, windowMs: Long = LIVE_WINDOW_MS): State =
        if (online && (lastSeenAgeMs ?: 0L) <= windowMs) State.LIVE else State.STALE

    fun withState(item: Item, state: State): Item = item.copy(state = state)

    private fun callDirection(type: Int): String = when (type) {
        1 -> "in"
        2 -> "out"
        3 -> "missed"
        else -> "none"
    }

    fun fromCall(e: CallLogCore.Entry, deviceId: String, deviceName: String, state: State): Item {
        val who = e.cachedName.ifBlank { if (e.restricted) CallLogCore.maskNumber(e.number) else e.number }
        return Item(
            id = "call:$deviceId:${e.id}", kind = Kind.CALL,
            deviceId = deviceId, deviceName = deviceName,
            direction = callDirection(e.type),
            appOrContact = who,
            address = if (e.restricted) CallLogCore.maskNumber(e.number) else e.number,
            title = who, body = "",
            timestamp = e.time, read = e.type != 3,
            state = state, actions = listOf("open", "call"),
            sourceRef = e.id.toString(),
        )
    }

    fun fromMessage(m: SmsCore.Message, deviceId: String, deviceName: String, state: State): Item = Item(
        id = "message:$deviceId:${m.id}", kind = Kind.MESSAGE,
        deviceId = deviceId, deviceName = deviceName,
        direction = if (m.type == 1) "in" else if (m.type == 2) "out" else "none",
        appOrContact = m.address, address = m.address,
        title = m.address, body = m.body,
        timestamp = m.time, read = m.read, state = state,
        actions = listOf("open", "reply", "delete", "call"),
        sourceRef = m.id.toString(),
    )

    fun fromNotification(e: NotificationInboxCore.Entry, deviceId: String, deviceName: String, state: State): Item = Item(
        id = "notification:$deviceId:${SmsCore.hash(e.key)}", kind = Kind.NOTIFICATION,
        deviceId = deviceId, deviceName = deviceName,
        direction = "none",
        appOrContact = e.packageName, address = e.packageName,
        title = e.title, body = e.text,
        timestamp = e.time, read = false, state = state,
        actions = listOf("open"),
        sourceRef = e.key,
    )

    /**
     * Merge across devices: one item per id (a reconnect re-sending the same row keeps
     * the newest copy), newest first, id as the deterministic tie-break.
     */
    fun merge(items: List<Item>): List<Item> {
        val byId = LinkedHashMap<String, Item>()
        for (item in items) {
            val old = byId[item.id]
            if (old == null || item.timestamp > old.timestamp) byId[item.id] = item
        }
        return byId.values.sortedWith(compareByDescending<Item> { it.timestamp }.thenBy { it.id })
    }

    /** Counts for the aggregate header: per kind, unread and missed. */
    fun counts(items: List<Item>): JSONObject = JSONObject()
        .put("total", items.size)
        .put("calls", items.count { it.kind == Kind.CALL })
        .put("missed", items.count { it.kind == Kind.CALL && it.direction == "missed" })
        .put("messages", items.count { it.kind == Kind.MESSAGE })
        .put("notifications", items.count { it.kind == Kind.NOTIFICATION })
        .put("unread", items.count { !it.read })
}
