package dev.phoneserver

/** Pure helpers for showing each Tailscale device as its own client in AdGuard Home. */
object AdGuardClientsCore {
    /**
     * Maps a device's Tailscale IPv4 to the stable loopback address AdGuard Home sees.
     *
     * Phone Server's patched tailscaled dials local services from a per-client loopback address
     * (see native/patches/tailscale-local-port-map.patch), so a device at 100.a.b.c reaches
     * AdGuard as 127.a.b.c. Tailnet IPv4s live in 100.64.0.0/10, so the last three octets are
     * unique per device. Returns null when [ip] isn't a plain IPv4 address.
     */
    /**
     * True when a registered client must be switched to AdGuard's global settings. AdGuard's
     * client-add API defaults a new client to `use_global_settings: false` and
     * `filtering_enabled: false`, which would exempt that device from every blocklist.
     */
    fun needsGlobalSettings(useGlobalSettings: Boolean, useGlobalBlockedServices: Boolean): Boolean =
        !useGlobalSettings || !useGlobalBlockedServices

    fun synthetic(ip: String): String? {
        val parts = ip.trim().split('.')
        if (parts.size != 4) return null
        val n = parts.map { it.toIntOrNull() ?: return null }
        if (n.any { it !in 0..255 }) return null
        return "127.${n[1]}.${n[2]}.${n[3]}"
    }

    /**
     * A stable, DNS-safe name for a tailnet device: lowercase letters/digits with single dashes,
     * under [suffix] (home.arpa by default). Null when nothing usable is left.
     */
    fun domain(name: String, suffix: String = "home.arpa"): String? {
        val label = sanitize(name, max = 63)
        return if (label.isEmpty()) null else "$label.$suffix"
    }

    /**
     * A safe, non-empty AdGuard client name for a peer. AdGuard Home rejects an empty name with
     * HTTP 400, so a name with nothing usable left falls back to the loopback id's last octets.
     */
    fun clientName(rawName: String, synthetic: String): String {
        val label = sanitize(rawName)
        if (label.isNotEmpty()) return label
        val tail = synthetic.split('.').takeLast(3).joinToString("-")
        return "device-$tail"
    }

    /** Lowercase letters/digits, single dashes, at most [max] chars, trimmed. */
    private fun sanitize(name: String, max: Int = 48): String = buildString {
        for (c in name.trim().lowercase()) append(if (c in 'a'..'z' || c in '0'..'9') c else '-')
    }.trim('-').replace(Regex("-{2,}"), "-").take(max).trim('-')

    /** What to do for one peer, given the persistent clients AdGuard already has. */
    sealed class ClientAction {
        /** The id is already registered; nothing to write. */
        data class Skip(val id: String) : ClientAction()

        /** No client uses this name or id yet: POST /control/clients/add. */
        data class Add(val name: String, val id: String) : ClientAction()

        /**
         * A client with this name already exists (its id moved, e.g. the device rejoined the
         * tailnet with a new address): POST /control/clients/update with the merged ids, because
         * AdGuard Home answers an add with HTTP 400 "another client uses the same name/IP".
         */
        data class Update(val name: String, val ids: List<String>) : ClientAction()
    }

    /**
     * Plans the /control/clients writes for [peers] ((name, tailnet ip)) against [existing]
     * persistent clients ((name, ids)) as AdGuard Home reports them. A known id is skipped, a
     * known name is updated in place with the merged ids, everything else is added. The plan is
     * idempotent: running it twice produces only skips the second time.
     */
    fun planClientActions(
        existing: List<Pair<String, List<String>>>,
        peers: List<Pair<String, String>>,
    ): List<ClientAction> {
        val byId = HashSet<String>()
        val byName = HashMap<String, MutableList<String>>()
        for ((name, ids) in existing) {
            if (name.isEmpty()) continue
            byName.getOrPut(name) { mutableListOf() }.addAll(ids)
            byId.addAll(ids)
        }
        val seen = HashSet<String>()
        val out = ArrayList<ClientAction>()
        for ((rawName, ip) in peers) {
            val synthetic = synthetic(ip) ?: continue
            if (!seen.add(synthetic)) continue
            val name = clientName(rawName, synthetic)
            val current = byName[name]
            when {
                synthetic in byId -> out += ClientAction.Skip(synthetic)
                current != null -> {
                    // Merge the ids this client already has with the new one, so the update
                    // itself cannot clash on an id another client owns.
                    val merged = (current + synthetic).distinct()
                    byName[name] = merged.toMutableList()
                    byId.addAll(merged)
                    out += ClientAction.Update(name, merged)
                }
                else -> {
                    out += ClientAction.Add(name, synthetic)
                    byName[name] = mutableListOf(synthetic)
                    byId += synthetic
                }
            }
        }
        return out
    }
}
