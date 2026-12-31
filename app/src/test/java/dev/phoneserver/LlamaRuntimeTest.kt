package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class LlamaRuntimeTest {
    @Test fun devicesAreReadFromListDevicesOutput() {
        val out = """
            load_backend: loaded Vulkan backend from /data/user/0/dev.phoneserver/files/ai/runtime/libggml-vulkan.so
            load_backend: loaded CPU backend from /data/user/0/dev.phoneserver/files/ai/runtime/libggml-cpu-android_armv8.6_1.so
            Available devices:
              Vulkan0: Samsung Xclipse 940 (11010 MiB, 9000 MiB free)
              GPUOpenCL: QUALCOMM Adreno(TM) 750 (7365 MiB, 7365 MiB free)
        """.trimIndent()
        assertEquals(listOf("Vulkan0" to "Samsung Xclipse 940", "GPUOpenCL" to "QUALCOMM Adreno(TM) 750"), LlamaRuntime.parseDevices(out))
        assertEquals(emptyList<Pair<String, String>>(), LlamaRuntime.parseDevices("Available devices:\n"))
    }

    @Test fun adrenoOpenCLDevicesAreFilteredOutWhenVulkanPresent() {
        // Adreno 740 with both Vulkan and OpenCL - OpenCL should be filtered out
        val adrenoDevices = listOf(
            "Vulkan0" to "QUALCOMM Adreno(TM) 740",
            "GPUOpenCL" to "QUALCOMM Adreno(TM) 740"
        )
        val filtered = LlamaRuntime.filterAdrenoOpenCL(adrenoDevices)
        assertEquals(listOf("Vulkan0" to "QUALCOMM Adreno(TM) 740"), filtered)
    }

    @Test fun nonAdrenoDevicesAreNotFiltered() {
        // Mali GPU with both Vulkan and OpenCL - both should be kept
        val maliDevices = listOf(
            "Vulkan0" to "ARM Mali-G710",
            "GPUOpenCL" to "ARM Mali-G710"
        )
        val filtered = LlamaRuntime.filterAdrenoOpenCL(maliDevices)
        assertEquals(maliDevices, filtered)
    }

    @Test fun adrenoOpenCLOnlyNoVulkanIsKept() {
        // Adreno with only OpenCL (no Vulkan) - should be kept as fallback
        val adrenoOpenCLOnly = listOf(
            "GPUOpenCL" to "QUALCOMM Adreno(TM) 740"
        )
        val filtered = LlamaRuntime.filterAdrenoOpenCL(adrenoOpenCLOnly)
        assertEquals(adrenoOpenCLOnly, filtered)
    }

    @Test fun libraryPathIsSetByEnvRightBeforeTheLinker() {
        val dir = File("/data/user/0/dev.phoneserver/files/ai/runtime")
        val base = dir.path
        assertEquals(
            listOf(
                "/system/bin/env",
                "LD_LIBRARY_PATH=$base:/vendor/lib64:/system/lib64",
                "/system/bin/linker64",
                File(dir, "llama-server").path,
                "--port", "8091",
            ),
            LlamaRuntime.argv("arm64-v8a", dir, "llama-server", listOf("--port", "8091")),
        )
        assertEquals("/system/bin/linker64", LlamaRuntime.argv("x86_64", dir, "llama-server", emptyList())[2])
        assertEquals("/system/bin/linker", LlamaRuntime.argv("armeabi-v7a", dir, "llama-server", emptyList())[2])
    }
}

