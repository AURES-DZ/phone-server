package dev.phoneserver

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/**
 * Schema reference: AdGuard Home v0.107.37 (schema 26) moved `protection_enabled` and
 * `filtering_enabled` out of `dns:` into a top-level `filtering:` block
 * (internal/configmigrate/v26.go). `filters:` stays a root-level list
 * (internal/home/config.go `Filters []filtering.FilterYAML yaml:"filters"`).
 */
class AdGuardFilteringCoreTest {

    private fun correctYaml() = """
        http:
          address: 0.0.0.0:3000
          session_ttl: 720h
        users:
          - name: admin
            password: 'hash'
        dns:
          bind_hosts:
            - 0.0.0.0
          port: 1053
          upstream_dns:
            - https://dns.quad9.net/dns-query
            - https://cloudflare-dns.com/dns-query
          bootstrap_dns:
            - 9.9.9.9
            - 1.1.1.1
          ratelimit: 0
        filtering:
          protection_enabled: true
          filtering_enabled: true
        filters:
          - enabled: true
            url: https://adguardteam.github.io/HostlistsRegistry/assets/filter_1.txt
            name: AdGuard DNS filter
            id: 1
          - enabled: true
            url: https://adguardteam.github.io/HostlistsRegistry/assets/filter_2.txt
            name: AdAway Default Blocklist
            id: 2
        tls:
          enabled: false
          port_https: 8443
          port_dns_over_tls: 8854
          port_dns_over_quic: 0
        dhcp:
          enabled: false
        schema_version: 29
    """.trimIndent() + "\n"

    @Test
    fun missingFilteringSectionAdded() {
        val yaml = """
            http:
              address: 0.0.0.0:3000
            dns:
              bind_hosts:
                - 0.0.0.0
              port: 1053
            schema_version: 29
        """.trimIndent() + "\n"

        val result = AdGuardFilteringCore.validateAndRepair(yaml)
        assertTrue(result.changed)
        assertTrue(result.changedKeys.contains("filtering"))
        assertTrue(result.changedKeys.contains("filters"))
        // Flags are nested inside the top-level filtering: block, never under dns:.
        assertTrue(result.text.contains("filtering:\n  protection_enabled: true\n  filtering_enabled: true"))
        assertTrue(result.text.contains("filters:"))
        assertTrue(result.text.contains("AdGuard DNS filter"))
        assertTrue(result.text.contains("AdAway Default Blocklist"))
        assertFalse(result.text.contains("dns:\n  protection_enabled"))
    }

    @Test
    fun protectionAndFilteringDisabledAreEnabled() {
        val yaml = """
            http:
              address: 0.0.0.0:3000
            dns:
              bind_hosts:
                - 0.0.0.0
              port: 1053
            filtering:
              protection_enabled: false
              filtering_enabled: false
            filters: []
            tls:
              port_dns_over_tls: 8853
              port_dns_over_quic: 8853
            schema_version: 29
        """.trimIndent() + "\n"

        val result = AdGuardFilteringCore.validateAndRepair(yaml)
        assertTrue(result.changed)
        assertTrue(result.changedKeys.contains("filtering.protection_enabled"))
        assertTrue(result.changedKeys.contains("filtering.filtering_enabled"))
        assertTrue(result.changedKeys.contains("filters"))
        assertTrue(result.changedKeys.contains("tls.port_dns_over_tls"))
        assertTrue(result.changedKeys.contains("tls.port_dns_over_quic"))
        assertTrue(result.text.contains("protection_enabled: true"))
        assertTrue(result.text.contains("filtering_enabled: true"))
        assertTrue(result.text.contains("port_dns_over_tls: 8854"))
        assertTrue(result.text.contains("port_dns_over_quic: 0"))
    }

    @Test
    fun correctConfigUnchanged() {
        val yaml = correctYaml()
        val result = AdGuardFilteringCore.validateAndRepair(yaml)
        assertFalse("Correct config should not be changed: ${result.changedKeys}", result.changed)
        assertEquals(yaml, result.text)
    }

    @Test
    fun wrongTlsPortsFixed() {
        val yaml = """
            http:
              address: 0.0.0.0:3000
            dns:
              bind_hosts:
                - 0.0.0.0
              port: 1053
            filtering:
              protection_enabled: true
              filtering_enabled: true
            filters:
              - enabled: true
                url: https://adguardteam.github.io/HostlistsRegistry/assets/filter_1.txt
                name: AdGuard DNS filter
                id: 1
            tls:
              port_dns_over_tls: 8853
              port_dns_over_quic: 8853
            schema_version: 29
        """.trimIndent() + "\n"

        val result = AdGuardFilteringCore.validateAndRepair(yaml)
        assertTrue(result.changed)
        assertTrue(result.changedKeys.contains("tls.port_dns_over_tls"))
        assertTrue(result.changedKeys.contains("tls.port_dns_over_quic"))
        assertTrue(result.text.contains("port_dns_over_tls: 8854"))
        assertTrue(result.text.contains("port_dns_over_quic: 0"))
    }

    @Test
    fun schemaVersionNotModified() {
        val yaml = correctYaml().replace("schema_version: 29", "schema_version: 28")
        val result = AdGuardFilteringCore.validateAndRepair(yaml)
        assertTrue("schema_version must never be modified", result.text.contains("schema_version: 28"))
    }

    @Test
    fun missingFiltersAdded() {
        val yaml = """
            http:
              address: 0.0.0.0:3000
            dns:
              bind_hosts:
                - 0.0.0.0
              port: 1053
            filtering:
              protection_enabled: true
              filtering_enabled: true
            filters: []
            tls:
              port_dns_over_tls: 8854
              port_dns_over_quic: 0
            schema_version: 29
        """.trimIndent() + "\n"

        val result = AdGuardFilteringCore.validateAndRepair(yaml)
        assertTrue(result.changed)
        assertTrue(result.changedKeys.contains("filters"))
        assertTrue(result.text.contains("AdGuard DNS filter"))
        assertTrue(result.text.contains("AdAway Default Blocklist"))
    }

    @Test
    fun idempotentRepair() {
        val yaml = correctYaml()
        val result1 = AdGuardFilteringCore.validateAndRepair(yaml)
        val result2 = AdGuardFilteringCore.validateAndRepair(result1.text)
        assertFalse("Second repair should be idempotent", result2.changed)
        assertEquals(result1.text, result2.text)
    }

    @Test
    fun idempotentOnAllCases() {
        val testCases = listOf(
            // (أ) missing filtering block
            """
                http:
                  address: 0.0.0.0:3000
                dns:
                  bind_hosts:
                    - 0.0.0.0
                  port: 1053
                schema_version: 29
            """.trimIndent() + "\n",
            // (ب) filtering flags disabled
            """
                http:
                  address: 0.0.0.0:3000
                dns:
                  bind_hosts:
                    - 0.0.0.0
                  port: 1053
                filtering:
                  protection_enabled: false
                  filtering_enabled: false
                filters: []
                tls:
                  port_dns_over_tls: 8853
                  port_dns_over_quic: 8853
                schema_version: 29
            """.trimIndent() + "\n",
            // (ج) filters empty
            """
                http:
                  address: 0.0.0.0:3000
                dns:
                  bind_hosts:
                    - 0.0.0.0
                  port: 1053
                filtering:
                  protection_enabled: true
                  filtering_enabled: true
                filters: []
                tls:
                  port_dns_over_tls: 8854
                  port_dns_over_quic: 0
                schema_version: 29
            """.trimIndent() + "\n",
            // (د) wrong TLS ports
            """
                http:
                  address: 0.0.0.0:3000
                dns:
                  bind_hosts:
                    - 0.0.0.0
                  port: 1053
                filtering:
                  protection_enabled: true
                  filtering_enabled: true
                filters:
                  - enabled: true
                    url: https://adguardteam.github.io/HostlistsRegistry/assets/filter_1.txt
                    name: AdGuard DNS filter
                    id: 1
                tls:
                  port_dns_over_tls: 8853
                  port_dns_over_quic: 8853
                schema_version: 29
            """.trimIndent() + "\n",
            // (هـ) already valid
            correctYaml(),
        )

        for (yaml in testCases) {
            val result1 = AdGuardFilteringCore.validateAndRepair(yaml)
            val result2 = AdGuardFilteringCore.validateAndRepair(result1.text)
            assertFalse("Second repair should be idempotent for case: ${yaml.take(100)}", result2.changed)
            assertEquals(result1.text, result2.text)
        }
    }

    @Test
    fun userSettingsAndCommentsPreserved() {
        val yaml = """
            # user header comment
            http:
              address: 0.0.0.0:3000
            dns:
              bind_hosts:
                - 0.0.0.0
              port: 1053
              upstream_dns:
                - https://dns.quad9.net/dns-query
                - https://cloudflare-dns.com/dns-query
              bootstrap_dns:
                - 9.9.9.9
                - 1.1.1.1
              ratelimit: 0 # no rate limit
            filtering:
              protection_enabled: false # user turned it off
              filtering_enabled: false
            filters:
              - enabled: true
                url: https://custom.example.com/filter.txt
                name: Custom Filter
                id: 3
            tls:
              enabled: false
              port_https: 8443
              port_dns_over_tls: 8853
              port_dns_over_quic: 8853
            dhcp:
              enabled: false
            schema_version: 29
        """.trimIndent() + "\n"

        val result = AdGuardFilteringCore.validateAndRepair(yaml)
        assertTrue(result.changed)
        val repaired = result.text
        // User settings preserved verbatim
        assertTrue(repaired.contains("# user header comment"))
        assertTrue(repaired.contains("upstream_dns:"))
        assertTrue(repaired.contains("dns.quad9.net"))
        assertTrue(repaired.contains("cloudflare-dns.com"))
        assertTrue(repaired.contains("bootstrap_dns"))
        assertTrue(repaired.contains("9.9.9.9"))
        assertTrue(repaired.contains("1.1.1.1"))
        assertTrue(repaired.contains("ratelimit: 0 # no rate limit"))
        // Custom filter preserved
        assertTrue(repaired.contains("Custom Filter"))
        assertTrue(repaired.contains("custom.example.com"))
        // Required fixes applied
        assertTrue(repaired.contains("protection_enabled: true # user turned it off"))
        assertTrue(repaired.contains("filtering_enabled: true"))
        assertTrue(repaired.contains("port_dns_over_tls: 8854"))
        assertTrue(repaired.contains("port_dns_over_quic: 0"))
    }

    @Test
    fun legacyDnsFlagsDoNotSatisfyTheSchema() {
        // Old template put the flags under dns:. The repair must add a filtering: block.
        val yaml = """
            dns:
              bind_hosts:
                - 0.0.0.0
              port: 1053
              protection_enabled: true
              filtering_enabled: true
            filters:
              - enabled: true
                url: https://adguardteam.github.io/HostlistsRegistry/assets/filter_1.txt
                name: AdGuard DNS filter
                id: 1
            schema_version: 29
        """.trimIndent() + "\n"

        val result = AdGuardFilteringCore.validateAndRepair(yaml)
        assertTrue(result.changed)
        assertTrue(result.changedKeys.contains("filtering"))
        assertTrue(result.text.contains("filtering:\n  protection_enabled: true\n  filtering_enabled: true"))
        // Status now reports healthy flags from the filtering block.
        val status = AdGuardFilteringCore.status(result.text)
        assertTrue(status.filteringBlock)
        assertTrue(status.protectionEnabled)
        assertTrue(status.filteringEnabled)
        assertTrue(status.enabledFilters > 0)
        assertTrue(status.healthy)
    }

    @Test
    fun tlsBlockNotCreatedWhenAbsent() {
        val yaml = """
            dns:
              port: 1053
            schema_version: 29
        """.trimIndent() + "\n"
        val result = AdGuardFilteringCore.validateAndRepair(yaml)
        assertFalse(result.text.contains("tls:"))
        assertFalse(result.changedKeys.any { it.startsWith("tls.") })
    }

    @Test
    fun shippedTemplateHasFilteringBlockAndResolvedTlsPorts() {
        val file = listOf(File("src/main/assets/apps.json"), File("app/src/main/assets/apps.json")).first(File::isFile)
        val catalog = Apps.parse(file.readText())
        val install = catalog.first { it.id == "adguard" }.install
        assertTrue(install.contains("filtering:\n  protection_enabled: true\n  filtering_enabled: true"))
        assertTrue(install.contains("filters:"))
        assertTrue(install.contains("port_dns_over_tls: 8854"))
        assertTrue(install.contains("port_dns_over_quic: 0"))
        assertFalse("DoT must not share port 8853 with the app's DoH", install.contains("port_dns_over_tls: 8853"))
        // The YAML embedded in the install script itself must be healthy as shipped.
        val yaml = install.substringAfter("<<YAML\n").substringBefore("\nYAML")
        val status = AdGuardFilteringCore.status(yaml)
        assertTrue(status.healthy)
        assertEquals(8854, status.dotPort)
        assertEquals(0, status.doqPort)
        assertEquals(2, status.enabledFilters)
        val endpoint = AdGuardEndpointCore.resolve(yaml)
        assertEquals("http", endpoint.scheme)
        assertEquals(3000, endpoint.port)
    }

    @Test
    fun migratedInstallRepairsLegacyConfigToHealthy() {
        val legacy = """
            http:
              address: 0.0.0.0:3000
            dns:
              bind_hosts:
                - 0.0.0.0
              port: 1053
              protection_enabled: false
              filtering_enabled: false
            filters:
              - enabled: false
                url: https://adguardteam.github.io/HostlistsRegistry/assets/filter_1.txt
                name: AdGuard DNS filter
                id: 1
            tls:
              enabled: true
              port_https: 8443
              port_dns_over_tls: 8853
              port_dns_over_quic: 8853
            schema_version: 23
        """.trimIndent() + "\n"
        val repaired = AdGuardFilteringCore.validateAndRepair(legacy)
        assertTrue(repaired.changed)
        val status = AdGuardFilteringCore.status(repaired.text)
        assertTrue("migrated config must be healthy", status.healthy)
        assertEquals(8854, status.dotPort)
        assertEquals(0, status.doqPort)
        assertEquals(23, Regex("schema_version: (\\d+)").find(repaired.text)!!.groupValues[1].toInt())
        // The live self-check in AdGuardTls follows the resolved admin endpoint; after migration
        // the TLS listener on 8443 is used instead of the plain 3000 port.
        val endpoint = AdGuardEndpointCore.resolve(repaired.text)
        assertEquals("https", endpoint.scheme)
        assertEquals(8443, endpoint.port)
    }

    @Test
    fun parsesControlFilteringStatusApiPayload() {
        // Trimmed copy of GET /control/filtering/status (FilterStatus schema).
        val json = """
            {
              "enabled": true,
              "interval": 24,
              "filters": [
                {"enabled": true, "id": 1, "name": "AdGuard DNS filter", "rules_count": 204147, "url": "https://adguardteam.github.io/HostlistsRegistry/assets/filter_1.txt"},
                {"enabled": true, "id": 2, "name": "AdAway Default Blocklist", "rules_count": 6540, "url": "https://adguardteam.github.io/HostlistsRegistry/assets/filter_2.txt"},
                {"enabled": false, "id": 3, "name": "Off filter", "rules_count": 999999, "url": "https://example.com/f.txt"}
              ],
              "whitelist_filters": [],
              "user_rules": ["@@||example.org^"]
            }
        """.trimIndent()
        val status = AdGuardFilteringCore.parseFilteringStatus(json)
        assertNotNull(status)
        assertTrue(status!!.enabled)
        assertEquals(2, status.enabledFilters)
        assertEquals(210687L, status.rulesTotal)
        assertTrue(status.healthy)
    }

    @Test
    fun disabledOrMalformedFilteringApiStatusIsNotHealthy() {
        val disabled = """{"enabled": false, "interval": 24, "filters": [{"enabled": true, "rules_count": 100}], "whitelist_filters": []}"""
        val off = AdGuardFilteringCore.parseFilteringStatus(disabled)!!
        assertFalse(off.enabled)
        assertFalse(off.healthy)

        val noRules = """{"enabled": true, "filters": [{"enabled": true, "rules_count": 0}], "whitelist_filters": []}"""
        assertFalse(AdGuardFilteringCore.parseFilteringStatus(noRules)!!.healthy)

        assertNull(AdGuardFilteringCore.parseFilteringStatus("<html>login</html>"))
        assertNull(AdGuardFilteringCore.parseFilteringStatus("{}"))
        assertNull(AdGuardFilteringCore.parseFilteringStatus(""))
        assertNull(AdGuardFilteringCore.parseFilteringStatus("""{"enabled": "true", "filters": []}"""))
    }
}
