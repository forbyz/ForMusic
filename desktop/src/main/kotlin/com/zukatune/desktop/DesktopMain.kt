package com.zukatune.desktop

import java.awt.Desktop
import java.awt.GraphicsEnvironment
import java.awt.MenuItem
import java.awt.PopupMenu
import java.awt.SystemTray
import java.awt.TrayIcon
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    val noBrowser = args.any { it == "--no-browser" }
    val printUrl = args.any { it == "--print-url" }
    val requestedPort = args.firstOrNull { it.startsWith("--port=") }
        ?.substringAfter("--port=")
        ?.toIntOrNull()
        ?: 0

    val paths = PortablePaths.resolve(args)

    // Single-instance check: if an active ZukaTune backend already runs for this data folder, focus/open it.
    readExistingRunningUrl(paths.lockFile)?.let { existingUrl ->
        if (!noBrowser) {
            launchDesktopWindow(existingUrl, paths.uiProfileDir)
        }
        if (printUrl) {
            println("ZUKATUNE_URL=$existingUrl")
            System.out.flush()
        }
        return
    }

    val container = DesktopContainer(paths)
    val shutdownLatch = CountDownLatch(1)
    val shuttingDown = AtomicBoolean(false)

    lateinit var apiServer: DesktopApiServer
    var trayIcon: TrayIcon? = null

    val triggerShutdown: () -> Unit = {
        if (shuttingDown.compareAndSet(false, true)) {
            runCatching {
                trayIcon?.let { icon ->
                    if (SystemTray.isSupported()) SystemTray.getSystemTray().remove(icon)
                }
            }
            runCatching { apiServer.close() }
            runCatching { container.close() }
            runCatching { paths.lockFile.delete() }
            shutdownLatch.countDown()
        }
    }

    apiServer = DesktopApiServer(
        container = container,
        preferredPort = requestedPort,
        enableAutoShutdown = !noBrowser,
        onShutdownRequested = triggerShutdown
    )
    apiServer.start()

    val appUrl = apiServer.baseUrl
    writeLockFile(paths.lockFile, appUrl)

    Runtime.getRuntime().addShutdownHook(Thread {
        triggerShutdown()
    })

    if (printUrl) {
        println("ZUKATUNE_URL=$appUrl")
        System.out.flush()
    }

    if (!noBrowser) {
        trayIcon = installSystemTray(appUrl, paths, triggerShutdown)
        launchDesktopWindow(appUrl, paths.uiProfileDir)
    }

    shutdownLatch.await()
    exitProcess(0)
}

private fun writeLockFile(lockFile: File, url: String) {
    runCatching {
        lockFile.parentFile?.mkdirs()
        lockFile.writeText(url, Charsets.UTF_8)
    }
}

private fun readExistingRunningUrl(lockFile: File): String? {
    if (!lockFile.isFile) return null
    val url = runCatching { lockFile.readText(Charsets.UTF_8).trim() }.getOrNull()
        ?.takeIf { it.startsWith("http://127.0.0.1:") }
        ?: return null
    return try {
        val conn = URL("$url/api/health").openConnection() as HttpURLConnection
        conn.connectTimeout = 500
        conn.readTimeout = 500
        conn.requestMethod = "GET"
        val ok = conn.responseCode == 200
        conn.disconnect()
        if (ok) url else null
    } catch (_: Exception) {
        null
    }
}

private fun installSystemTray(
    appUrl: String,
    paths: PortablePaths,
    onExit: () -> Unit
): TrayIcon? {
    if (GraphicsEnvironment.isHeadless() || !SystemTray.isSupported()) return null
    return runCatching {
        val tray = SystemTray.getSystemTray()
        val dim = tray.trayIconSize
        val img = DesktopIconGenerator.renderIcon(dim.width.coerceAtLeast(16))

        val popup = PopupMenu().apply {
            val openApp = MenuItem("Buka ZukaTune").apply {
                addActionListener { launchDesktopWindow(appUrl, paths.uiProfileDir) }
            }
            val openBrowser = MenuItem("Buka di Browser").apply {
                addActionListener { openDefaultBrowser(appUrl) }
            }
            val openData = MenuItem("Buka Folder Data").apply {
                addActionListener { runCatching { Desktop.getDesktop().open(paths.dataDir) } }
            }
            val exitItem = MenuItem("Keluar").apply {
                addActionListener { onExit() }
            }
            add(openApp)
            add(openBrowser)
            add(openData)
            addSeparator()
            add(exitItem)
        }

        val icon = TrayIcon(img, "ZukaTune Portable v${DesktopContainer.APP_VERSION}", popup).apply {
            isImageAutoSize = true
            addActionListener { launchDesktopWindow(appUrl, paths.uiProfileDir) }
        }
        tray.add(icon)
        icon
    }.getOrNull()
}

internal fun findChromiumExecutable(): String? {
    val candidates = listOf(
        // Microsoft Edge (built into Windows 10/11)
        """C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe""",
        """C:\Program Files\Microsoft\Edge\Application\msedge.exe""",
        "${System.getenv("LOCALAPPDATA") ?: ""}\\Microsoft\\Edge\\Application\\msedge.exe",
        // Google Chrome
        """C:\Program Files\Google\Chrome\Application\chrome.exe""",
        """C:\Program Files (x86)\Google\Chrome\Application\chrome.exe""",
        "${System.getenv("LOCALAPPDATA") ?: ""}\\Google\\Chrome\\Application\\chrome.exe",
        // Brave
        """C:\Program Files\BraveSoftware\Brave-Browser\Application\brave.exe""",
        "${System.getenv("LOCALAPPDATA") ?: ""}\\BraveSoftware\\Brave-Browser\\Application\\brave.exe"
    )
    return candidates.firstOrNull { it.isNotBlank() && File(it).isFile }
}

internal fun launchDesktopWindow(url: String, profileDir: File) {
    profileDir.mkdirs()
    val exe = findChromiumExecutable()
    if (exe != null) {
        val started = runCatching {
            ProcessBuilder(
                exe,
                "--app=$url",
                "--user-data-dir=${profileDir.absolutePath}",
                "--window-size=1280,840",
                "--no-first-run",
                "--no-default-browser-check",
                "--disable-features=TranslateUI"
            ).start()
            true
        }.getOrDefault(false)
        if (started) return
    }

    openDefaultBrowser(url)
}

private fun openDefaultBrowser(url: String) {
    runCatching {
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
            Desktop.getDesktop().browse(URI(url))
        }
    }
}
