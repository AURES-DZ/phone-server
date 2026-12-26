package dev.phoneserver

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * One process of a multi-service app. It runs in the pulled [image] (a key of
 * [AppDef.images]) or, without one, in Alpine. [run] replaces the image's own command;
 * [args] are appended to it. [binds] map "@data/<dir>" (kept in files/appdata/<app>/<dir>) or
 * "@storage" (the app's data location) onto guest paths. Env values may use {{secret}}, a
 * random per-app password.
 */
class ServiceDef(
    val name: String,
    val image: String?,
    val run: List<String>?,
    val args: List<String>,
    val env: Map<String, String>,
    val binds: List<Pair<String, String>>,
    val sysvipc: Boolean,
)

/** How an app's updates are detected: "apk", "oci", "stamp", "pypi", or "manual". */
class UpdateSpec(
    val kind: String,
    val packages: List<String> = emptyList(),
    val file: String? = null,
    val target: String? = null,
    val source: String? = null,
    val packageName: String? = null,
    val venv: String? = null,
)

/**
 * An installable app from assets/apps.json. Scripts and [run] execute inside Alpine.
 * [storagePath] is the directory in Alpine holding the app's bulk data, which the user can move
 * to another volume; it is described to them as [storageLabel].
 */
class AppDef(
    val id: String,
    val name: String,
    val description: String,
    val port: Int,
    val size: String,
    val install: String,
    val uninstall: String,
    /** Paths in Alpine with the app's settings and database, wiped by "clear data". */
    val data: List<String>,
    val run: List<String>,
    val env: Map<String, String>,
    val storagePath: String?,
    val storageLabel: String?,
    /** Apps with the same value share one data folder, e.g. Jellyfin and qBittorrent. */
    val storageShared: String?,
    /** A log line worth surfacing as a non-secret notice: regex plus text with $1. */
    val noticePattern: Regex?,
    val noticeText: String?,
    /** Container images to pull, by key, for [services]. */
    val images: Map<String, String>,
    /** Processes to run; empty means one process: [run] in Alpine. */
    val services: List<ServiceDef>,
    /** Registry architectures the app supports; empty means all. */
    val arches: List<String>,
    val update: UpdateSpec = UpdateSpec(if (images.isNotEmpty()) "oci" else "manual"),
    /** Whether the app can be opened directly via http://<host>:<port>. */
    val openable: Boolean = true,
    /** How its web UI is reached when plain http/<port> is wrong (AdGuard's HTTPS 8443). */
    val open: ModuleOpenCore.Open? = null,
    /** Connection credentials for services without their own web UI. */
    val connection: ModuleConnection? = null,
    /** Catalog category used to group and filter modules ("media", "files", "dev", ...). */
    val category: String = "other",
    /** Catalog edition: apps marked "full" are hidden in Lite (build-time and runtime). */
    val edition: String = "any",
    /**
     * Translations of the user-facing text by dashboard locale, e.g.
     * `{"ar": {"description": "…"}}`. Product names stay untranslated.
     */
    val i18n: Map<String, Map<String, String>> = emptyMap(),
    /** Declared phone-storage access (StorageCore.Grant); undeclared keeps today's wide binds. */
    val storageGrant: StorageCore.Grant = StorageCore.Grant.PHONE_RW,
    /**
     * Declared requirement fields for ModuleReadinessCore (wave 17), raw canonical values
     * as parsed tolerantly from apps.json: [minPrivilege] is "root"/"shizuku" or null,
     * [prerequisites] holds catalog ids that must be installed first, and
     * [needsPhoneStorage] is the raw declared need ("true" when declared) or null.
     * Dashboard maps them through the core parsers; unknown/garbage values parse to
     * absent here and never block.
     */
    val minPrivilege: String? = null,
    val prerequisites: List<String> = emptyList(),
    val needsPhoneStorage: String? = null,
    /** Declared database descriptor (DbRegistryCore): engine `connection` fields or a linked `database` block; null when the app is no database candidate. */
    val database: DbRegistryCore.Descriptor? = null,
    /** Tool-only modules (e.g. PhotoRec) install files into Alpine but never run a daemon. */
    val toolOnly: Boolean = false,
) {
    /** Supervisor names of this app's processes. */
    val serviceNames get() = if (services.isEmpty()) listOf(id) else services.map { "$id-${it.name}" }

    /** Settings key and folder name for this app's data location. */
    val storageKey get() = storageShared ?: id
    val storageFolder get() = storageShared ?: name
}

/** The app directory: what can be installed, and what is. */
class Apps(ctx: Context, private val paths: Paths) {
    val catalog: List<AppDef> = ctx.assets.open("apps.json").bufferedReader().use { parse(it.readText(), BuildConfig.LITE) }

    /**
     * The catalog for a runtime edition [mode] ("full"/"lite"): Lite hides the heavy "full"
     * modules exactly like the build-time Lite flavor, without stopping anything installed.
     */
    fun catalogFor(mode: String): List<AppDef> =
        if (EditionCore.isLite(mode)) catalog.filter { EditionCore.isCoreApp(it.edition) } else catalog

    private val dir = File(paths.root, "apps").also { it.mkdirs() }

    /** Where [app]'s image [key] is unpacked. */
    fun imageDir(app: AppDef, key: String) = File(paths.root, "images/${app.id}-$key")

    /** Persistent data of [app] that lives outside Alpine and its images. */
    fun dataDir(app: AppDef) = File(paths.root, "appdata/${app.id}")

    /** A random password for [app], created on first use. */
    fun secret(app: AppDef): String {
        val f = File(dataDir(app).also { it.mkdirs() }, ".secret")
        if (!f.exists()) {
            val rnd = java.security.SecureRandom()
            val alphabet = "abcdefghijkmnopqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789"
            f.writeText((1..24).map { alphabet[rnd.nextInt(alphabet.length)] }.joinToString(""))
        }
        return f.readText().trim()
    }

    /** The folder with [app]'s library (media, photos), wherever the user put it; null if it has none. */
    fun libraryDir(app: AppDef, cfg: Config, alpine: Alpine): File? {
        val path = app.storagePath ?: return null
        return cfg.storageDir(app)?.let(::File)
            ?: if (app.services.isEmpty()) File(alpine.root, path.trimStart('/')) else File(dataDir(app), "storage")
    }

    /**
     * What moves with [app] to another phone: its settings and database folders and, with
     * [library], its library. The parts are named by position, so both phones must run the same
     * catalog (the cluster requires the same Phone Server version).
     */
    fun archiveRoots(app: AppDef, cfg: Config, alpine: Alpine, library: Boolean): List<AppArchive.Root> {
        val lib = libraryDir(app, cfg, alpine)
        return buildList {
            app.data.forEachIndexed { i, p -> add(AppArchive.Root("data$i", File(alpine.root, p.trim('/')), lib)) }
            add(AppArchive.Root("appdata", dataDir(app), lib))
            if (library && lib != null) add(AppArchive.Root("library", lib))
        }
    }

    /** Other installed apps using the same library as [app]. */
    fun sharing(app: AppDef) = installed().filter { it.id != app.id && app.storageShared != null && it.storageKey == app.storageKey }

    fun isInstalled(app: AppDef) = File(dir, app.id).exists()

    fun installed() = catalog.filter(::isInstalled)

    fun markInstalled(app: AppDef, on: Boolean) {
        val marker = File(dir, app.id)
        if (on) marker.writeText("") else marker.delete()
    }

    companion object {
        fun parse(json: String, lite: Boolean = false): List<AppDef> {
            val arr = JSONArray(json)
            return (0 until arr.length()).mapNotNull { i ->
                val o = arr.getJSONObject(i)
                // The Lite edition ships the core (dashboard, files/NAS, SSH, Direct Share, MCP,
                // cloud AI); apps marked "full" need the Full edition's heavier modules.
                if (lite && o.optString("edition", "any") == "full") return@mapNotNull null
                val images = o.optJSONObject("images")?.toMap().orEmpty()
                AppDef(
                    id = o.getString("id"),
                    name = o.getString("name"),
                    description = o.getString("description"),
                    port = o.getInt("port"),
                    size = o.optString("size"),
                    install = o.getString("install"),
                    uninstall = o.optString("uninstall", "true"),
                    data = o.optJSONArray("data")?.strings().orEmpty(),
                    run = o.getJSONArray("run").let { a -> (0 until a.length()).map(a::getString) },
                    env = o.optJSONObject("env")?.toMap().orEmpty(),
                    storagePath = o.optJSONObject("storage")?.getString("path"),
                    storageLabel = o.optJSONObject("storage")?.optString("label"),
                    storageShared = o.optJSONObject("storage")?.optString("shared")?.ifEmpty { null },
                    noticePattern = o.optJSONObject("notice")?.getString("pattern")?.let(::Regex),
                    noticeText = o.optJSONObject("notice")?.getString("text"),
                    images = images,
                    services = o.optJSONArray("services")?.let { a -> (0 until a.length()).map { service(a.getJSONObject(it)) } }.orEmpty(),
                    arches = o.optJSONArray("arches")?.strings().orEmpty(),
                    update = updateSpec(o.optJSONObject("update"), images),
                    openable = o.optBoolean("openable", true),
                    toolOnly = o.optBoolean("toolOnly", false),
                    open = o.optJSONObject("open")?.let { spec ->
                        ModuleOpenCore.Open(
                            scheme = spec.optString("scheme", "http"),
                            port = spec.optInt("port", 0).takeIf { it in 1..65535 },
                            host = spec.optString("host").takeIf { it.isNotBlank() },
                            config = spec.optString("config").takeIf { it.isNotBlank() },
                            auth = spec.optString("auth").takeIf { it.isNotBlank() },
                        )
                    },
                    connection = o.optJSONObject("connection")?.let { connection ->
                        ModuleConnection(connection.optString("username"), connection.getString("passwordFile"),
                            connection.optString("label", "Default password"), connection.optString("usernameFile").ifEmpty { null },
                            connection.optString("legacyPasswordFile").ifEmpty { null })
                    },
                    category = o.optString("category", "other"),
                    edition = o.optString("edition", "any"),
                    i18n = o.optJSONObject("i18n")?.let { t ->
                        t.keys().asSequence().associateWith { lang ->
                            t.optJSONObject(lang)?.let { v -> v.keys().asSequence().associateWith { key -> v.optString(key) } }.orEmpty()
                        }
                    }.orEmpty(),
                    storageGrant = StorageCore.parseGrant(o.optString("storageGrant").ifEmpty { null }),
                    minPrivilege = declaredPrivilege(o.opt("minPrivilege") as? String),
                    prerequisites = ModuleReadinessCore.parsePrerequisites(
                        o.optJSONArray("prerequisites")?.let { a ->
                            (0 until a.length()).mapNotNull { a.opt(it) as? String }
                        }.orEmpty(),
                    ),
                    needsPhoneStorage = declaredPhoneStorage(o.opt("needsPhoneStorage")),
                    database = DbRegistryCore.descriptorFor(o),
                )
            }
        }

        /** Canonical declared privilege tier ("root"/"shizuku"), or null when undeclared/unknown. */
        private fun declaredPrivilege(raw: String?): String? = when (ModuleReadinessCore.parsePrivilege(raw)) {
            ModuleReadinessCore.Privilege.ROOT -> "root"
            ModuleReadinessCore.Privilege.SHIZUKU -> "shizuku"
            ModuleReadinessCore.Privilege.NONE -> null
        }

        /** Canonical declared phone-storage need ("true"), or null when undeclared/unknown. */
        private fun declaredPhoneStorage(raw: Any?): String? {
            val text = when (raw) {
                is Boolean -> raw.toString()
                is String -> raw
                else -> null
            }
            return if (ModuleReadinessCore.parseNeedsPhoneStorage(text)) "true" else null
        }

        private fun updateSpec(o: JSONObject?, images: Map<String, String>): UpdateSpec {
            if (o == null) return UpdateSpec(if (images.isNotEmpty()) "oci" else "manual")
            return UpdateSpec(
                kind = o.optString("kind").ifEmpty { if (images.isNotEmpty()) "oci" else "manual" },
                packages = o.optJSONArray("packages")?.strings().orEmpty(),
                file = o.optString("file").ifEmpty { null },
                target = o.optString("target").ifEmpty { null },
                source = o.optString("source").ifEmpty { null },
                packageName = o.optString("package").ifEmpty { null },
                venv = o.optString("venv").ifEmpty { null },
            )
        }

        private fun service(o: JSONObject) = ServiceDef(
            name = o.getString("name"),
            image = o.optString("image").ifEmpty { null },
            run = o.optJSONArray("run")?.strings(),
            args = o.optJSONArray("args")?.strings().orEmpty(),
            env = o.optJSONObject("env")?.toMap().orEmpty(),
            binds = o.optJSONArray("binds")?.let { a ->
                (0 until a.length()).map { a.getJSONArray(it).let { b -> b.getString(0) to b.getString(1) } }
            }.orEmpty(),
            sysvipc = o.optBoolean("sysvipc"),
        )

        private fun JSONArray.strings() = (0 until length()).map(::getString)

        private fun JSONObject.toMap(): Map<String, String> = keys().asSequence().associateWith(::getString)
    }
}

