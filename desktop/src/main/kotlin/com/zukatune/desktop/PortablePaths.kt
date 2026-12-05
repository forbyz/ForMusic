package com.zukatune.desktop

import java.io.File

/**
 * Resolves the portable data folder and prepares required subdirectories.
 *
 * Precedence:
 * 1. `--data-dir=<path>` CLI flag
 * 2. `ZUKATUNE_DATA_DIR` environment variable
 * 3. Next to the packaged executable (`jpackage.app-path` parent + `data`)
 * 4. Working directory fallback (`desktop-data`) for dev runs
 */
data class PortablePaths(
    val dataDir: File,
    val dbFile: File,
    val audioCacheDir: File,
    val uiProfileDir: File,
    val tmpDir: File,
    val lockFile: File
) {
    companion object {
        fun resolve(args: Array<String> = emptyArray()): PortablePaths {
            val argDir = args.firstOrNull { it.startsWith("--data-dir=") }
                ?.substringAfter("--data-dir=")
                ?.trim()
                ?.takeIf { it.isNotEmpty() }

            val envDir = System.getenv("ZUKATUNE_DATA_DIR")
                ?.trim()
                ?.takeIf { it.isNotEmpty() }

            val appPath = System.getProperty("jpackage.app-path")
                ?.trim()
                ?.takeIf { it.isNotEmpty() }

            val resolvedDataDir = when {
                argDir != null -> File(argDir)
                envDir != null -> File(envDir)
                appPath != null -> {
                    val exeParent = File(appPath).absoluteFile.parentFile ?: File(".")
                    File(exeParent, "data")
                }
                else -> File(System.getProperty("user.dir"), "desktop-data")
            }.absoluteFile

            return forDataDir(resolvedDataDir)
        }

        fun forDataDir(dataDir: File): PortablePaths {
            val abs = dataDir.absoluteFile
            val audioCacheDir = File(abs, "audio_cache")
            val uiProfileDir = File(abs, "ui-profile")
            val tmpDir = File(abs, "tmp")

            abs.mkdirs()
            audioCacheDir.mkdirs()
            uiProfileDir.mkdirs()
            tmpDir.mkdirs()

            // Keep sqlite-jdbc native library extraction inside the portable folder
            System.setProperty("org.sqlite.tmpdir", tmpDir.absolutePath)

            return PortablePaths(
                dataDir = abs,
                dbFile = File(abs, "zukatune.db"),
                audioCacheDir = audioCacheDir,
                uiProfileDir = uiProfileDir,
                tmpDir = tmpDir,
                lockFile = File(abs, "instance.lock")
            )
        }
    }
}
