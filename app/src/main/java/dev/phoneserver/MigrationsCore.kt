package dev.phoneserver

/**
 * The homedroid → phoneserver rename of persisted paths inside the Alpine rootfs. Pure list of
 * moves so it is unit-tested; [Migrations] applies them on the phone.
 */
object MigrationsCore {
    /** Module data folders: `/var/lib/homedroid-<app>` → `/var/lib/phoneserver-<app>`. */
    val VAR_LIB = listOf(
        "forgejo", "gitea", "gonic", "grafana", "memos", "minio", "mosquitto",
        "navidrome", "ntfy", "prometheus", "radicale",
    ).map { "var/lib/homedroid-$it" to "var/lib/phoneserver-$it" }

    /** Helper binaries written by module install scripts. */
    val USR_LOCAL_BIN = listOf("aria2", "qbittorrent", "stalwart")
        .map { "usr/local/bin/homedroid-$it" to "usr/local/bin/phoneserver-$it" }

    /** The shared media-stack/ffmpeg library folder (rewritten from assets on every start anyway). */
    val USR_LOCAL_LIB = listOf("usr/local/lib/homedroid" to "usr/local/lib/phoneserver")

    /** All moves, relative to the Alpine rootfs root. */
    fun renames(): List<Pair<String, String>> = VAR_LIB + USR_LOCAL_BIN + USR_LOCAL_LIB
}
