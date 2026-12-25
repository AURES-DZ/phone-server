package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject

/**
 * ECOSYS-R1 curated inventory and security gates for MCP servers, skills, LSP servers and
 * plugins. Pure metadata + policy only: nothing is downloaded, installed, launched or claimed
 * verified here. Security rules: config must be secret-free (vault/file/env refs only), and
 * allow/deny is default-deny with explicit deny winning over allow.
 */
class EcosystemComponent(
    val id: String,
    val name: String,
    /** "MCP", "SKILL", "LSP" or "PLUGIN". */
    val kind: String,
    val source: String,
    val license: String,
    val secretRequired: Boolean,
    /** "low", "medium" or "high" review weight; no component is auto-enabled. */
    val risk: String,
    val note: String,
)

object EcosystemCore {
    val INVENTORY: List<EcosystemComponent> = listOf(
        EcosystemComponent("mcp-filesystem", "Filesystem MCP", "MCP",
            "modelcontextprotocol/servers (filesystem)", "MIT", secretRequired = false, risk = "medium",
            "Workspace file access: grant one project folder and allowlist explicitly."),
        EcosystemComponent("mcp-git", "Git MCP", "MCP",
            "modelcontextprotocol/servers (git)", "MIT", secretRequired = false, risk = "medium",
            "Repository read/history operations; review before allowing writes."),
        EcosystemComponent("mcp-fetch", "Fetch MCP", "MCP",
            "modelcontextprotocol/servers (fetch)", "MIT", secretRequired = false, risk = "medium",
            "Outbound HTTP fetch; network policy and allowlist required."),
        EcosystemComponent("mcp-playwright", "Playwright MCP", "MCP",
            "microsoft/playwright-mcp", "Apache-2.0", secretRequired = false, risk = "high",
            "Browser automation can click and type in pages; explicit allow only."),
        EcosystemComponent("mcp-memory", "Memory MCP", "MCP",
            "modelcontextprotocol/servers (memory)", "MIT", secretRequired = false, risk = "low",
            "Local note store for agent context; no credentials stored inside."),
        EcosystemComponent("skill-security-hardening", "Security and Hardening skill", "SKILL",
            "local skills catalogue", "see source", secretRequired = false, risk = "low",
            "Review checklist skill; text guidance only, no runtime."),
        EcosystemComponent("skill-test-driven-development", "Test-Driven Development skill", "SKILL",
            "local skills catalogue", "see source", secretRequired = false, risk = "low",
            "Red-green-refactor skill; text guidance only, no runtime."),
        EcosystemComponent("skill-frontend-ui-engineering", "Frontend UI Engineering skill", "SKILL",
            "local skills catalogue", "see source", secretRequired = false, risk = "low",
            "UI quality skill; text guidance only, no runtime."),
        EcosystemComponent("skill-debugging-error-recovery", "Debugging and Error Recovery skill", "SKILL",
            "local skills catalogue", "see source", secretRequired = false, risk = "low",
            "Root-cause debugging skill; text guidance only, no runtime."),
        EcosystemComponent("lsp-kotlin", "Kotlin Language Server", "LSP",
            "fwcd/kotlin-language-server", "MIT", secretRequired = false, risk = "low",
            "Kotlin diagnostics/completion; index stays on this device."),
        EcosystemComponent("lsp-typescript", "TypeScript Language Server", "LSP",
            "typescript-language-server", "Apache-2.0", secretRequired = false, risk = "low",
            "JS/TS diagnostics; index stays on this device."),
        EcosystemComponent("lsp-pyright", "BasedPyright", "LSP",
            "basedpyright", "MIT", secretRequired = false, risk = "low",
            "Python diagnostics/type checking; index stays on this device."),
        EcosystemComponent("lsp-rust", "rust-analyzer", "LSP",
            "rust-lang/rust-analyzer", "MIT OR Apache-2.0", secretRequired = false, risk = "low",
            "Rust diagnostics; index stays on this device."),
        EcosystemComponent("lsp-yaml", "YAML Language Server", "LSP",
            "redhat-developer/yaml-language-server", "MIT", secretRequired = false, risk = "low",
            "YAML schema validation; index stays on this device."),
        EcosystemComponent("plugin-opencode-template", "OpenCode plugin template", "PLUGIN",
            "opencode.ai/docs/plugins", "see source", secretRequired = false, risk = "high",
            "Plugins run code inside the OpenCode runtime: review source and allowlist explicitly; never enabled by default."),
    )

    private val SAFE_KEY = Regex("^[A-Za-z0-9_.-]{1,64}$")
    private val SECRET_KEY_WORD = Regex("(?i)(token|password|passwd|secret|api[_-]?key|private[_-]?key)")
    private val PLAINTEXT_SECRET = listOf(
        Regex("sk-[A-Za-z0-9_-]{20,}"),
        Regex("ghp_[A-Za-z0-9]{30,}"),
        Regex("github_pat_[A-Za-z0-9_]{40,}"),
        Regex("AKIA[0-9A-Z]{16}"),
        Regex("-----BEGIN [A-Z ]*PRIVATE KEY-----"),
    )
    private val REF_PREFIXES = listOf("vault:", "{file:", "env:")

    /** True when [value] is an allowed secret reference instead of a literal secret. */
    fun isSecretRef(value: String): Boolean {
        val v = value.trim()
        if (REF_PREFIXES.none { v.startsWith(it) }) return false
        return v.length <= 200 && v.none { it.isISOControl() || it == ' ' }
    }

    /**
     * Secret-free config gate: null when [entries] is safe, or a user-facing reason.
     * Keys must be simple names; literal secrets and plaintext secret-named values are
     * rejected, while vault:/{file:/env: references are accepted.
     */
    fun validateConfig(entries: Map<String, String>): String? {
        for ((k, v) in entries) {
            if (!SAFE_KEY.matches(k)) return "Invalid config key: $k"
            val value = v.trim()
            if (value.isEmpty()) continue
            if (value.any { it.isISOControl() }) return "Config value for $k contains control characters"
            if (isSecretRef(value)) continue
            if (SECRET_KEY_WORD.containsMatchIn(k) || PLAINTEXT_SECRET.any { it.containsMatchIn(value) })
                return "Secret-free config required: $k must reference vault:, {file: or env: instead of a literal secret"
        }
        return null
    }

    /** Default-deny allow/deny: deny always wins; unknown ids are refused. */
    fun allows(id: String, allowed: Collection<String>, denied: Collection<String>): Boolean =
        id in allowed && id !in denied && INVENTORY.any { it.id == id }

    /** Enabled ids in inventory order (only curated components explicitly allowed and not denied). */
    fun enabledIds(allowed: Collection<String>, denied: Collection<String>): List<String> =
        INVENTORY.map { it.id }.filter { allows(it, allowed, denied) }

    /** Inventory JSON for a read-only API/dashboard view; no secrets and defaultAllow=false. */
    fun inventoryJson(): JSONArray = JSONArray().apply {
        for (c in INVENTORY) put(JSONObject().put("id", c.id).put("name", c.name).put("kind", c.kind)
            .put("source", c.source).put("license", c.license).put("secretRequired", c.secretRequired)
            .put("risk", c.risk).put("note", c.note).put("defaultAllow", false))
    }
}
