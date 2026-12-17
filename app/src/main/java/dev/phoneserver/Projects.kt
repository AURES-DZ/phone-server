package dev.phoneserver

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets

/**
 * The developer workspace that MCP clients read, edit, search and run commands in.
 *
 * Projects live under the app's SSH home (`files/home/projects`), which Alpine already binds at
 * `/mnt/phoneserver`, so a toolchain installed in Alpine can build them. A second, optional shared
 * folder (for example `/sdcard/Projects`) can be set in Settings so OpenCode and other apps on the
 * phone can see the same files; the managed folder stays the safe default.
 *
 * Every path is resolved through [ProjectsCore.safeRelative]: nothing can escape its project.
 */
class Projects(private val ctx: Context, private val paths: Paths) {
    val root = File(paths.home, "projects").also { it.mkdirs() }

    /**
     * The optional shared folder, when the user set one that exists. A saved value that is a
     * whole-storage root (picked before the dedicated-folder rule, or cleared to the default)
     * resolves to the dedicated `<primary>/Projects` folder instead — never the storage itself.
     */
    fun shared(): File? = AgentFolderCore.bind(Config(ctx).sharedProjectsDir, Storage.primaryRoot(ctx)?.path)
        ?.let(::File)?.takeIf { it.isDirectory }

    /**
     * The on-disk folder for [id], preferring an existing project in the shared folder.
     *
     * A project folder is only accepted when it really lives under the base it was found in: a
     * symlink at `projects/<id>` pointing at `/data` would otherwise expose that whole tree to a
     * scoped MCP token (FINDING, security audit 12 December 2026).
     */
    fun dir(id: String): File {
        if (!ProjectsCore.safeProject(id)) throw IOException("bad project name: $id")
        for (base in listOfNotNull(shared(), root)) {
            val candidate = File(base, id)
            if (!candidate.isDirectory) continue
            val basePath = base.canonicalPath
            if (!ProjectsCore.within(basePath, candidate.canonicalPath))
                throw IOException("project $id escapes its workspace")
            return candidate
        }
        return File(root, id)
    }

    fun resolve(id: String, rel: String): File {
        val safe = ProjectsCore.safeRelative(rel) ?: throw IOException("path escapes the project")
        val base = dir(id).canonicalFile
        val f = if (safe.isEmpty()) base else File(base, safe).canonicalFile
        if (f != base && !f.path.startsWith(base.path + File.separator)) throw IOException("path escapes the project")
        return f
    }

    fun list(): JSONArray = JSONArray().apply {
        val seen = HashSet<String>()
        for (base in listOfNotNull(root, shared())) {
            if (!base.isDirectory) continue
            base.listFiles().orEmpty()
                .filter { it.isDirectory && ProjectsCore.safeProject(it.name) }
                .sortedBy { it.name }
                .forEach { if (seen.add(it.name)) put(JSONObject().put("name", it.name).put("shared", base != root)) }
        }
    }

    fun listDir(id: String, rel: String): JSONArray {
        val f = resolve(id, rel)
        if (!f.isDirectory) throw IOException("not a folder: $rel")
        val base = dir(id).canonicalFile
        return JSONArray().apply {
            f.listFiles().orEmpty()
                .sortedWith(compareBy({ !it.isDirectory }, { it.name }))
                .take(500)
                .forEach {
                    put(JSONObject().put("name", it.name).put("dir", it.isDirectory)
                        .put("bytes", if (it.isFile) it.length() else 0)
                        .put("path", base.toPath().relativize(it.toPath()).toString().replace('\\', '/')))
                }
        }
    }

    fun read(id: String, rel: String, offset: Long, maxBytes: Int): JSONObject {
        val f = resolve(id, rel)
        if (!f.isFile) throw IOException("not a file: $rel")
        val size = f.length()
        val start = offset.coerceIn(0, size)
        val len = minOf(maxBytes.toLong(), size - start).coerceAtLeast(0).toInt()
        val bytes = ByteArray(len)
        java.io.RandomAccessFile(f, "r").use { it.seek(start); it.readFully(bytes) }
        return JSONObject().put("path", rel).put("size", size).put("offset", start)
            .put("content", String(bytes, StandardCharsets.UTF_8)).put("truncated", start + len < size)
    }

    fun write(id: String, rel: String, content: String, append: Boolean): JSONObject {
        val f = resolve(id, rel)
        if (f == dir(id).canonicalFile) throw IOException("give a file path inside the project")
        f.parentFile?.mkdirs()
        if (append) f.appendText(content) else f.writeText(content)
        return JSONObject().put("path", rel).put("bytes", f.length())
    }

    fun patch(id: String, rel: String, oldText: String, newText: String): JSONObject {
        val f = resolve(id, rel)
        if (!f.isFile) throw IOException("not a file: $rel")
        if (oldText.isEmpty()) throw IOException("oldText must not be empty")
        val text = f.readText()
        val at = text.indexOf(oldText)
        if (at < 0) throw IOException("the text to replace was not found")
        if (text.indexOf(oldText, at + 1) >= 0) throw IOException("the text to replace appears more than once; include more context")
        f.writeText(text.substring(0, at) + newText + text.substring(at + oldText.length))
        return JSONObject().put("path", rel).put("bytes", f.length())
    }

    fun search(id: String, query: String, maxResults: Int): JSONArray {
        val rx = try { Regex(query) } catch (_: Exception) { Regex(Regex.escape(query)) }
        val base = dir(id).canonicalFile
        if (!base.isDirectory) throw IOException("no project $id")
        val out = JSONArray()
        val skip = setOf(".git", "node_modules", "build", ".gradle", "target", "dist")
        val basePath = base.path
        base.walkTopDown()
            // A symlinked folder is not descended, and a file that resolves outside the project
            // (symlink or hard-link target) is never read: the walk must stay inside [base].
            .onEnter { it.name !in skip && ProjectsCore.within(basePath, runCatching { it.canonicalPath }.getOrDefault("/")) }
            .filter { it.isFile && it.length() <= 512_000 && ProjectsCore.within(basePath, runCatching { it.canonicalPath }.getOrDefault("/")) }
            .forEach { f ->
                if (out.length() >= maxResults) return@forEach
                val rel = base.toPath().relativize(f.toPath()).toString().replace('\\', '/')
                runCatching {
                    f.useLines { lines ->
                        lines.forEachIndexed { i, line ->
                            if (out.length() < maxResults && rx.containsMatchIn(line))
                                out.put(JSONObject().put("path", rel).put("line", i + 1).put("text", line.take(300)))
                        }
                    }
                }
            }
        return out
    }

    /**
     * Runs [command] in the project inside Alpine, streaming nothing but returning the output.
     * [confined] (project-scoped MCP tokens) binds ONLY this project folder: the wide home and
     * storage binds are skipped, so a scoped command cannot reach other projects or phone files.
     */
    fun exec(id: String, command: String, timeoutSec: Long, confined: Boolean = false): JSONObject {
        val alpine = Alpine(ctx, paths)
        if (!alpine.installed) throw IOException("Alpine isn't set up yet; install a module that uses it first")
        val project = dir(id).canonicalFile
        if (!project.isDirectory) throw IOException("no project $id")
        // Managed projects sit under paths.home, bound at /mnt/phoneserver; a shared project keeps its path.
        val workdir = if (project.path.startsWith(root.canonicalPath + File.separator)) "/mnt/phoneserver/projects/$id" else project.path
        // Workspace guard: a recursive-force delete may only hit paths strictly below this
        // project. Refusing the project root, the phone-storage binds and absolute escapes here
        // is the last line of defense if an agent command goes wrong (2026-12-17 incident).
        ProjectsCore.refusedRmTarget(
            command,
            projectRoots = listOf(workdir, project.path),
            protectedRoots = listOf("/", "/mnt/phone", "/mnt/phoneserver", "/mnt/homedroid", "/sdcard", "/storage/emulated/0", "/storage/emulated"),
        )?.let { throw IOException("refused: rm -rf target $it is outside a project subfolder (workspace guard)") }
        val argv = if (confined) {
            alpine.command(listOf("/bin/sh", "-c", command), binds = listOf(project.path to workdir), workdir = workdir, confined = true)
        } else {
            alpine.command(listOf("/bin/sh", "-c", command), workdir = workdir)
        }
        val pb = ProcessBuilder(argv).redirectErrorStream(true)
        pb.environment().putAll(alpine.processEnv())
        val p = pb.start()
        p.outputStream.close()
        val out = StringBuilder()
        val reader = Thread {
            try {
                p.inputStream.bufferedReader().forEachLine { line ->
                    synchronized(out) { if (out.length < 200_000) out.append(line).append('\n') }
                }
            } catch (_: java.io.InterruptedIOException) {
                Thread.currentThread().interrupt()
            } catch (_: java.io.IOException) {
                // The child closed its stream; the exit code below still reports the result.
            }
        }.apply { isDaemon = true; start() }
        val done = p.waitFor(timeoutSec.coerceIn(1, 1800), java.util.concurrent.TimeUnit.SECONDS)
        if (!done) p.destroyForcibly()
        reader.join(1500)
        return JSONObject().put("exit", if (done) p.exitValue() else -1).put("timedOut", !done)
            .put("output", synchronized(out) { out.toString() })
    }

    /** A few ready-made git actions; arguments are shell-quoted. */
    fun git(id: String, action: String, args: String, timeoutSec: Long = 300, confined: Boolean = false): JSONObject {
        val allowed = setOf("status", "diff", "log", "add", "commit", "checkout", "branch", "switch", "push", "pull", "fetch", "init", "show", "rev-parse", "stash")
        if (action !in allowed) throw IOException("unsupported git action: $action")
        val extra = args.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ") { ProjectsCore.shellQuote(it) }
        return exec(id, "git $action $extra".trim(), timeoutSec, confined)
    }
}