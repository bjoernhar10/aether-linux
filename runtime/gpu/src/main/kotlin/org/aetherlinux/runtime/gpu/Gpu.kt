package org.aetherlinux.runtime.gpu

import java.io.File
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.aetherlinux.runtime.api.LaunchSpec
import org.aetherlinux.runtime.api.ProcessEvent
import org.aetherlinux.runtime.api.ProcessRunner
import org.aetherlinux.storage.AppPaths

/**
 * Ergebnis von `libaethergpuinfo.so` (ADR-044): `KEY=value`-Zeilen, Listen (Erweiterungen,
 * Treiberdateien) als eingerückte Folgezeilen. [lines] ist die vollständige Ausgabe.
 */
data class GpuReport(val values: Map<String, String>, val lines: List<String>) {
    val complete: Boolean get() = values["AETHER_GPUINFO_DONE"] == "1"
    val glRenderer: String? get() = values["GL_RENDERER"]
    val glVendor: String? get() = values["GL_VENDOR"]
    val glVersion: String? get() = values["GL_VERSION"]
    val renderTestOk: Boolean get() = values["GLES_RENDER_TEST"]?.startsWith("ok") == true
    val vulkanDevice: String? get() = values["VULKAN_DEVICE_0"]
    val vulkanApi: String? get() = values["VULKAN_DEVICE_0_API"]

    /** Kurzfassung für Oberfläche und Diagnose. */
    fun summary(): List<String> = buildList {
        add("GPU (OpenGL ES): ${glRenderer ?: "unbekannt"} – ${glVendor ?: "?"}, ${glVersion ?: values["GLES"] ?: "kein Kontext"}")
        add("Rendertest (Android-GLES): ${values["GLES_RENDER_TEST"] ?: "nicht gelaufen"}, ${values["GLES_RENDER_MS_PER_FRAME"] ?: "-"} ms/Bild")
        add("Vulkan: " + (vulkanDevice?.let { "$it, API ${vulkanApi ?: "?"}" + (values["VULKAN_DEVICE_0_DRIVER"]?.let { d -> ", $d" } ?: "") } ?: values["VULKAN"] ?: "keine Angabe"))
        add("EGL: ${values["EGL_VERSION"] ?: values["EGL"] ?: "?"}, AHardwareBuffer: ${values["AHB_ALLOCATE"] ?: "?"}")
        add("SoC: ${values["PROP_ro.soc.manufacturer"].orEmpty()} ${values["PROP_ro.soc.model"].orEmpty()} (${values["PROP_ro.board.platform"].orEmpty()})".trim())
    }

    companion object {
        fun parse(stdout: List<String>): GpuReport? {
            if (stdout.none { it == "AETHER_GPUINFO=1" }) return null
            val values = LinkedHashMap<String, String>()
            for (line in stdout) {
                if (line.startsWith(" ")) continue
                val eq = line.indexOf('=')
                if (eq > 0) values[line.substring(0, eq)] = line.substring(eq + 1)
            }
            return GpuReport(values, stdout)
        }
    }
}

/** Startet die Geräteanalyse (eigener Prozess: ein Treiberabsturz trifft nicht die App). */
class GpuInfoRunner(private val paths: AppPaths, private val processRunner: ProcessRunner) {
    suspend fun run(): Pair<GpuReport?, List<String>> {
        val result = processRunner.run(
            LaunchSpec(paths.nativeExecutable(GPUINFO), inheritEnvironment = false, timeout = 60.seconds),
        )
        val raw = buildList {
            result.launchError?.let { add("Start fehlgeschlagen: $it") }
            if (result.timedOut) add("Zeitüberschreitung")
            if (result.exitCode != 0) add("Exit-Code ${result.exitCode}")
            addAll(result.stderr.takeLast(20))
        }
        return GpuReport.parse(result.stdout) to raw
    }

    companion object {
        const val GPUINFO = "libaethergpuinfo.so"
    }
}

/**
 * VirGL-Server (virglrenderer-vtest, ADR-044) als eigener Android-Prozess der App: Mesa im Gast
 * (`GALLIUM_DRIVER=virpipe`) schickt seine Befehle über [socket], der Server führt sie mit dem
 * Android-OpenGL-ES-Treiber auf der GPU aus. Je Client forkt der Server einen eigenen Prozess;
 * ein Treiberabsturz beendet nur diesen Client. Der Socket liegt im privaten Display-Verzeichnis
 * (0700), kein TCP.
 */
class VirglServer(private val paths: AppPaths, private val processRunner: ProcessRunner, private val scope: CoroutineScope) {
    private val lock = Mutex()
    private var job: Job? = null
    private val output = ArrayDeque<String>()

    /** Letzte Ausgabezeilen des Servers (Diagnose). */
    val log: List<String> get() = synchronized(output) { output.toList() }

    /** Startet den Server (falls nicht schon für [socket] laufend); true, sobald der Socket bereit ist. */
    suspend fun start(socket: File, readyTimeout: Duration = 10.seconds): Boolean = lock.withLock {
        if (job?.isActive == true && socket.exists()) return@withLock true
        job?.cancel()
        socket.delete()
        val spec = LaunchSpec(
            paths.nativeExecutable(EXECUTABLE),
            listOf("--socket-path", socket.path),
            inheritEnvironment = false,
            timeout = Duration.INFINITE,
        )
        val running = scope.launch {
            processRunner.stream(spec).collect { e ->
                when (e) {
                    is ProcessEvent.Stdout -> append(e.line)
                    is ProcessEvent.Stderr -> append(e.line)
                    is ProcessEvent.Finished -> append(
                        "VirGL-Server beendet: " + (e.result.launchError ?: "Exit ${e.result.exitCode}"),
                    )
                    else -> Unit
                }
            }
        }
        job = running
        val ready = withTimeoutOrNull(readyTimeout) {
            while (!socket.exists() && running.isActive) delay(50.milliseconds)
            socket.exists()
        } == true
        if (!ready) {
            running.cancel()
            job = null
        }
        ready
    }

    suspend fun stop(socket: File) = lock.withLock {
        job?.cancel()
        job?.join()
        job = null
        socket.delete()
    }

    private fun append(line: String) = synchronized(output) {
        if (output.size >= MAX_LOG) output.removeFirst()
        output.addLast(line)
    }

    companion object {
        const val EXECUTABLE = "libaethervirgl.so"
        const val SOCKET = "vtest.sock"
        private const val MAX_LOG = 100
    }
}

/** Ein Lauf von `aether-gltest` im Gast mit einem Mesa-Treiber. */
data class GlTestRun(val renderer: String?, val msPerFrame: Double?, val result: String?) {
    val ok: Boolean get() = result?.startsWith("ok") == true
}

/**
 * Ergebnis von `aether-desktop gltest` (Zeilen mit Präfix `VIRGL ` bzw. `LLVMPIPE `). Ein
 * Renderer-Name allein belegt nichts: verlangt werden ein korrekt gerendertes Prüfbild über
 * VirGL und ein Host-Treiber, der kein Software-Renderer ist.
 */
data class GlSelfTest(val virgl: GlTestRun, val llvmpipe: GlTestRun, val lines: List<String>) {
    val hardwareWorks: Boolean
        get() = virgl.ok && virgl.renderer?.startsWith("virgl") == true &&
            SOFTWARE_RENDERERS.none { virgl.renderer.contains(it, ignoreCase = true) }

    /** Automatik: VirGL nur, wenn es funktioniert und schneller rendert als llvmpipe. */
    val hardwareFaster: Boolean
        get() = hardwareWorks && virgl.msPerFrame != null &&
            (!llvmpipe.ok || llvmpipe.msPerFrame == null || virgl.msPerFrame < llvmpipe.msPerFrame)

    companion object {
        private val SOFTWARE_RENDERERS = listOf("llvmpipe", "softpipe", "swiftshader", "swrast")

        fun parse(lines: List<String>): GlSelfTest {
            fun run(prefix: String): GlTestRun {
                val v = lines.filter { it.startsWith("$prefix ") }.map { it.removePrefix("$prefix ") }
                fun value(key: String) = v.lastOrNull { it.startsWith("$key=") }?.substringAfter('=')
                return GlTestRun(value("GLTEST_RENDERER"), value("GLTEST_MS_PER_FRAME")?.toDoubleOrNull(), value("GLTEST"))
            }
            return GlSelfTest(run("VIRGL"), run("LLVMPIPE"), lines)
        }
    }
}
