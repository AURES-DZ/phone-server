package dev.phoneserver

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class AppsTest {
    @Test fun parsesRealCatalogWithValidUpdateSpecs() {
        val file = listOf(File("src/main/assets/apps.json"), File("app/src/main/assets/apps.json")).first(File::isFile)
        val catalog = Apps.parse(file.readText())
        assertEquals(31, catalog.size)

        val byId = catalog.associateBy { it.id }
        assertEquals("apk", byId.getValue("jellyfin").update.kind)
        assertEquals(listOf("jellyfin", "jellyfin-web", "jellyfin-ffmpeg"), byId.getValue("jellyfin").update.packages)
        assertEquals("apk", byId.getValue("qbittorrent").update.kind)
        assertEquals("apk", byId.getValue("adguard").update.kind)

        val mosquitto = byId.getValue("mosquitto")
        assertEquals(18830, mosquitto.port)
        assertFalse(mosquitto.openable)
        assertEquals("apk", mosquitto.update.kind)
        assertEquals(listOf("mosquitto", "mosquitto-clients"), mosquitto.update.packages)
        assertEquals("phoneserver", mosquitto.connection?.username)

        val syncthing = byId.getValue("syncthing")
        assertEquals("apk", syncthing.update.kind)
        assertEquals(listOf("syncthing"), syncthing.update.packages)
        assertEquals("/sync", syncthing.storagePath)
        assertNull(syncthing.storageShared)
        assertEquals("s3cret", syncthing.noticePattern!!.find("Syncthing login: admin / s3cret")!!.groupValues[1])

        for (id in listOf("prowlarr", "radarr", "sonarr")) {
            val u = byId.getValue(id).update
            assertEquals("stamp", u.kind)
            assertEquals("media-stack", u.source)
            assertTrue(u.file!!.startsWith("/opt/"))
        }

        val stalwart = byId.getValue("stalwart").update
        assertEquals("stamp", stalwart.kind)
        assertEquals("/usr/local/share/stalwart.version", stalwart.file)
        assertFalse(stalwart.target.isNullOrEmpty())

        assertEquals("oci", byId.getValue("seerr").update.kind)
        assertEquals("oci", byId.getValue("immich").update.kind)
        assertEquals("oci", byId.getValue("immich-ml").update.kind)
        assertEquals("ghcr.io/immich-app/immich-machine-learning:v3.2.4", byId.getValue("immich-ml").images["server"])
        assertFalse(byId.getValue("immich-ml").openable)
        val photorec = byId.getValue("photorec")
        assertEquals("apk", photorec.update.kind)
        assertEquals(listOf("testdisk"), photorec.update.packages)
        assertTrue(photorec.toolOnly)
        assertFalse(photorec.openable)
        assertEquals(3004, photorec.port)

        for (id in listOf("gitea", "forgejo", "navidrome", "minio")) {
            assertEquals("apk", byId.getValue(id).update.kind)
            assertEquals(listOf(id), byId.getValue(id).update.packages)
        }
        assertEquals("dev", byId.getValue("gitea").category)
        assertEquals("media", byId.getValue("navidrome").category)
        assertEquals("files", byId.getValue("minio").category)
        assertTrue(catalog.all { it.category != "other" })

        for (id in listOf("prometheus", "grafana")) {
            assertEquals("apk", byId.getValue(id).update.kind)
            assertEquals(listOf(id), byId.getValue(id).update.packages)
        }

        for (id in listOf("ntfy", "radicale", "gonic", "vnstat")) {
            assertEquals("apk", byId.getValue(id).update.kind)
            assertEquals(listOf(id), byId.getValue(id).update.packages)
        }

        val memos = byId.getValue("memos")
        assertEquals("stamp", memos.update.kind)
        assertEquals("/usr/local/share/memos.version", memos.update.file)
        assertEquals("26.11.3", memos.update.target)
        assertEquals(listOf("arm64"), memos.arches)
        assertEquals(5230, memos.port)

        assertEquals(8085, byId.getValue("ntfy").port)
        assertFalse(byId.getValue("radicale").openable)
        assertEquals("Media", byId.getValue("gonic").storageShared)
        assertEquals(0, byId.getValue("vnstat").port)

        val ha = byId.getValue("homeassistant").update
        assertEquals("pypi", ha.kind)
        assertEquals("homeassistant", ha.packageName)
        assertEquals("/opt/homeassistant", ha.venv)

        val opencode = byId.getValue("opencode")
        assertEquals("ai", opencode.category)
        assertEquals(4096, opencode.port)
        assertEquals(listOf("arm64", "amd64"), opencode.arches)
        assertEquals("npm", opencode.update.kind)
        assertEquals("opencode-ai", opencode.update.packageName)
        assertEquals("/opt/opencode/version", opencode.update.file)
        assertEquals("opencode", opencode.connection?.username)
        assertEquals("basic", opencode.open?.auth)
        assertTrue(opencode.install.contains("sha512"))
        assertTrue(opencode.install.contains("/var/lib/opencode-credentials/password"))
        assertTrue(opencode.install.contains("cp /var/lib/opencode/password"))
        assertTrue(opencode.run.any { "P=/var/lib/opencode-credentials/password" in it })
        assertTrue(opencode.run.any { "OPENCODE_SERVER_PASSWORD=\$(cat \"\$P\")" in it })
        assertTrue(opencode.run.any { "/mnt/phoneserver/projects" in it })

        val vw = byId.getValue("vaultwarden")
        assertEquals(8000, vw.port)
        assertFalse(vw.openable)
        assertTrue(byId.getValue("jellyfin").openable)
        assertEquals(listOf("/var/lib/vaultwarden"), vw.data)
        assertEquals("/var/lib/vaultwarden", vw.env["DATA_FOLDER"])
        assertEquals("true", vw.env["WEB_VAULT_ENABLED"])
        assertEquals("/usr/share/webapps/vaultwarden-web", vw.env["WEB_VAULT_FOLDER"])
        assertEquals("127.0.0.1", vw.env["ROCKET_ADDRESS"])
        assertEquals("8000", vw.env["ROCKET_PORT"])
        assertEquals("apk", vw.update.kind)
        assertEquals(listOf("vaultwarden", "vaultwarden-web-vault"), vw.update.packages)
        assertNotNull(vw.noticePattern!!.find("[2026-12-02][start][INFO] Rocket has launched from http://127.0.0.1:8000"))
        assertFalse(vw.run.any { ".admin-token" in it })
    }

    @Test fun everyCatalogAppHasAnArabicDescriptionAndKeepsItsProductName() {
        val file = listOf(File("src/main/assets/apps.json"), File("app/src/main/assets/apps.json")).first(File::isFile)
        val catalog = Apps.parse(file.readText())
        for (app in catalog) {
            val ar = app.i18n["ar"] ?: emptyMap()
            assertTrue("${app.id} has an Arabic description", ar["description"]?.isNotBlank() == true)
            // Upstream product names stay in Latin: only the description is translated.
            assertNull(app.id, ar["name"])
        }
    }

    @Test fun parsesTranslationBlocksAndIgnoresUnknownLocales() {
        val json = """
            [
              {"id": "custom", "name": "Custom", "description": "d", "port": 8000,
               "install": "true", "run": [],
               "i18n": {"ar": {"description": "وصف عربي"}, "xx": {"description": "other"}}}
            ]
        """.trimIndent()
        val app = Apps.parse(json).single()
        assertEquals("وصف عربي", app.i18n["ar"]!!["description"])
        assertEquals("other", app.i18n["xx"]!!["description"])
        assertEquals("d", app.description)
    }

    @Test fun omitsUpdateFallsBackToOciOrManual() {        val json = """
            [
              {
                "id": "custom-oci", "name": "OCI App", "description": "d", "port": 8000,
                "install": "true", "run": [], "images": {"server": "ghcr.io/example/app:v1.0.0"}
              },
              {
                "id": "custom-plain", "name": "Plain App", "description": "d", "port": 8001,
                "install": "true", "run": ["/usr/bin/plain"]
              }
            ]
        """.trimIndent()
        val apps = Apps.parse(json)
        assertEquals("oci", apps[0].update.kind)
        assertEquals("manual", apps[1].update.kind)
    }

    @Test fun liteEditionKeepsCoreAppsAndDropsFullOnlyOnes() {
        val json = """
            [
              {"id": "core", "name": "Core", "description": "d", "port": 8000, "install": "true", "run": []},
              {"id": "heavy", "category": "media", "edition": "full", "name": "Heavy", "description": "d",
               "port": 8001, "install": "true", "run": []}
            ]
        """.trimIndent()
        assertEquals(setOf("core", "heavy"), Apps.parse(json).map { it.id }.toSet())
        assertEquals(listOf("core"), Apps.parse(json, lite = true).map { it.id })
    }
}

