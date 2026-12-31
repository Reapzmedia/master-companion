package com.mastercompanion.data.battery

import java.io.BufferedReader
import java.io.Writer
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber

enum class RootState { UNKNOWN, GRANTED, UNAVAILABLE }

/**
 * One long-lived `su` session. Every command has a deadline, so an unanswered superuser prompt
 * can never stall the rest of the app, and a refusal is retried when the user asks again.
 */
@Singleton
open class RootShell @Inject constructor() {
    private val mutex = Mutex()
    private var process: Process? = null
    private var stdin: Writer? = null
    private var stdout: BufferedReader? = null

    private val _state = MutableStateFlow(RootState.UNKNOWN)
    val state: StateFlow<RootState> = _state.asStateFlow()

    /** Shows the superuser prompt if needed. Only call this for something the user asked for. */
    suspend fun request(): Boolean {
        val granted = run("id", timeoutMs = 30_000)?.contains("uid=0") == true
        _state.value = if (granted) RootState.GRANTED else RootState.UNAVAILABLE
        return granted
    }

    /** Output of [command], or null if there is no root, it failed or it timed out. */
    open suspend fun run(command: String, timeoutMs: Long = 4_000): String? = withContext(Dispatchers.IO) {
        mutex.withLock {
            var watchdog: Thread? = null
            try {
                val shell = openShell()
                watchdog = thread(isDaemon = true, name = "root-watchdog") {
                    try {
                        Thread.sleep(timeoutMs)
                        shell.destroyForcibly()
                    } catch (_: InterruptedException) {
                    }
                }
                val marker = "MC_${UUID.randomUUID()}"
                stdin!!.apply { write("$command\necho \"$marker $?\"\n"); flush() }
                val out = StringBuilder()
                while (true) {
                    val line = stdout!!.readLine() ?: throw IllegalStateException("root shell closed")
                    if (line.contains(marker)) {
                        val ok = line.substringAfter(marker).trim() == "0"
                        return@withLock if (ok) out.toString().trim() else null
                    }
                    out.appendLine(line)
                }
                @Suppress("UNREACHABLE_CODE") null
            } catch (e: Exception) {
                Timber.d("Root command unavailable: ${e.message}")
                closeShell()
                null
            } finally {
                watchdog?.interrupt()
            }
        }
    }

    /** Ends the session. The next command opens a new one. */
    suspend fun close() = withContext(Dispatchers.IO) { mutex.withLock { closeShell() } }

    private fun openShell(): Process {
        process?.takeIf { it.isAlive }?.let { return it }
        closeShell()
        return ProcessBuilder("su").redirectErrorStream(true).start().also {
            process = it
            stdin = it.outputStream.writer()
            stdout = it.inputStream.bufferedReader()
        }
    }

    private fun closeShell() {
        process?.let { p ->
            runCatching { p.destroy(); if (!p.waitFor(200, TimeUnit.MILLISECONDS)) p.destroyForcibly() }
        }
        process = null
        stdin = null
        stdout = null
    }
}
