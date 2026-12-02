package com.xingheyuzhuan.shiguangschedule.windows

import java.nio.file.Path
import java.util.concurrent.TimeUnit

internal object WindowsRuntime {
    fun invoke(operation: String, input: String = ""): String {
        val script = requireNotNull(javaClass.getResource("/winrt.ps1")).readText()
        val exe = Path.of(System.getenv("SystemRoot"),"System32","WindowsPowerShell","v1.0","powershell.exe")
        val encodedScript = java.util.Base64.getEncoder().encodeToString(script.toByteArray(Charsets.UTF_16LE))
        val process = ProcessBuilder(exe.toString(),"-NoProfile","-NonInteractive","-WindowStyle","Hidden","-EncodedCommand",encodedScript)
            .redirectErrorStream(true).apply { environment()["CHICKENDAY_OPERATION"] = operation }.start()
        val output = java.util.concurrent.CompletableFuture.supplyAsync { process.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() } }
        try {
            process.outputStream.use { it.write(input.toByteArray()) }
            check(process.waitFor(35,TimeUnit.SECONDS)) { "Windows 服务超时" }
            val result = output.get(5,TimeUnit.SECONDS).trim()
            check(process.exitValue() == 0) { result.lineSequence().firstOrNull().orEmpty().take(160) }
            return result
        } finally { if (process.isAlive) process.destroyForcibly() }
    }
}
