package com.zukatune.desktop

import java.util.Base64
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Encrypts sensitive desktop auth payloads at rest using Windows DPAPI
 * (`ProtectedData` scoped to `CurrentUser`) via stdin/stdout Base64 piping so
 * secrets never appear on process command lines.
 */
object DesktopSecretCrypto {

    private const val DPAPI_PREFIX = "dpapi:v1:"

    private const val PROTECT_PS =
        "Add-Type -AssemblyName System.Security; " +
            "\$b64 = [Console]::In.ReadToEnd().Trim(); " +
            "if ([string]::IsNullOrEmpty(\$b64)) { exit 1 }; " +
            "\$bytes = [Convert]::FromBase64String(\$b64); " +
            "\$enc = [System.Security.Cryptography.ProtectedData]::Protect(" +
            "\$bytes, \$null, [System.Security.Cryptography.DataProtectionScope]::CurrentUser); " +
            "[Console]::Out.Write([Convert]::ToBase64String(\$enc))"

    private const val UNPROTECT_PS =
        "Add-Type -AssemblyName System.Security; " +
            "\$b64 = [Console]::In.ReadToEnd().Trim(); " +
            "if ([string]::IsNullOrEmpty(\$b64)) { exit 1 }; " +
            "\$bytes = [Convert]::FromBase64String(\$b64); " +
            "\$dec = [System.Security.Cryptography.ProtectedData]::Unprotect(" +
            "\$bytes, \$null, [System.Security.Cryptography.DataProtectionScope]::CurrentUser); " +
            "[Console]::Out.Write([Convert]::ToBase64String(\$dec))"

    fun isWindows(): Boolean =
        System.getProperty("os.name").orEmpty().lowercase(Locale.US).contains("win")

    fun isEncrypted(stored: String): Boolean = stored.startsWith(DPAPI_PREFIX)

    fun encrypt(plaintext: String): String {
        if (!isWindows() || plaintext.isEmpty()) return plaintext
        val inputB64 = Base64.getEncoder().encodeToString(plaintext.toByteArray(Charsets.UTF_8))
        val protectedB64 = runDpapiPowerShell(PROTECT_PS, inputB64) ?: return plaintext
        return "$DPAPI_PREFIX$protectedB64"
    }

    fun decrypt(stored: String): String? {
        if (!stored.startsWith(DPAPI_PREFIX)) return stored
        if (!isWindows()) return null
        val payloadB64 = stored.removePrefix(DPAPI_PREFIX).trim()
        if (payloadB64.isEmpty()) return null
        val plainB64 = runDpapiPowerShell(UNPROTECT_PS, payloadB64) ?: return null
        return runCatching {
            String(Base64.getDecoder().decode(plainB64), Charsets.UTF_8)
        }.getOrNull()
    }

    private fun runDpapiPowerShell(script: String, stdinBase64: String): String? {
        return runCatching {
            val proc = ProcessBuilder(
                "powershell.exe",
                "-NoProfile",
                "-NonInteractive",
                "-Command",
                script
            )
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()

            proc.outputStream.use { out ->
                out.write(stdinBase64.toByteArray(Charsets.US_ASCII))
                out.flush()
            }

            val output = proc.inputStream.use { it.readBytes().toString(Charsets.US_ASCII).trim() }
            val exited = proc.waitFor(8, TimeUnit.SECONDS)
            if (!exited) {
                proc.destroyForcibly()
                return null
            }
            if (proc.exitValue() != 0 || output.isEmpty()) return null
            output
        }.getOrNull()
    }
}
