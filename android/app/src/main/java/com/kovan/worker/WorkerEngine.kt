package com.kovan.worker

import java.io.IOException

/** Motorun dış dünyayla konuştuğu arayüz (Android'e bağlı değildir). */
interface EngineHost {
    fun report(): Map<String, Any?>
    /** null: çalışabilir. Aksi halde duraklatma nedeni. */
    fun pauseReason(): String?
    fun onState(text: String)
    fun onTaskDone(done: Int, failed: Int)
    fun onUnauthorized()
}

class WorkerEngine(
    private val client: KovanClient,
    private val host: EngineHost,
    private val heartbeatMillis: Long = 5_000,
    private val idleMillis: Long = 1_000,
    private val retryMillis: Long = 3_000,
) {
    @Volatile
    private var running = false
    private var workThread: Thread? = null
    private var beatThread: Thread? = null
    private var done = 0
    private var failed = 0

    val isRunning: Boolean get() = running

    @Synchronized
    fun start() {
        if (running) return
        running = true
        beatThread = Thread({ heartbeatLoop() }, "kovan-heartbeat").also {
            it.isDaemon = true
            it.start()
        }
        workThread = Thread({ workLoop() }, "kovan-work").also {
            it.isDaemon = true
            it.start()
        }
    }

    @Synchronized
    fun stop() {
        running = false
        beatThread?.interrupt()
        workThread?.interrupt()
    }

    private fun pause(millis: Long): Boolean {
        return try {
            Thread.sleep(millis)
            running
        } catch (e: InterruptedException) {
            false
        }
    }

    private fun unauthorized() {
        running = false
        host.onUnauthorized()
    }

    private fun heartbeatLoop() {
        while (running) {
            try {
                client.heartbeat(host.report())
            } catch (e: ApiException) {
                if (e.status == 401) {
                    unauthorized()
                    return
                }
            } catch (e: IOException) {
                // Ağ kesintisi: sonraki turda yeniden denenir.
            } catch (e: RuntimeException) {
                // Rapor üretilemedi: görev almayı engellemesin.
            }
            if (!pause(heartbeatMillis)) return
        }
    }

    private fun workLoop() {
        while (running) {
            try {
                val reason = host.pauseReason()
                if (reason != null) {
                    host.onState("Duraklatıldı: $reason")
                    if (!pause(retryMillis)) return
                    continue
                }

                val task = client.claim()
                if (task == null) {
                    host.onState("Görev bekleniyor")
                    if (!pause(idleMillis)) return
                    continue
                }

                host.onState("Görev #${task.id} çalışıyor")
                var result: Map<String, Any?>? = null
                var error: String? = null
                try {
                    result = Compute.run(task.type, task.payload)
                } catch (e: IllegalArgumentException) {
                    error = e.message ?: "Geçersiz görev"
                } catch (e: Throwable) {
                    error = "${e.javaClass.simpleName}: ${e.message}"
                }

                submitWithRetry(task, result, error)
                if (result != null) done++ else failed++
                host.onTaskDone(done, failed)
            } catch (e: ApiException) {
                if (e.status == 401) {
                    unauthorized()
                    return
                }
                host.onState("Sunucu hatası ${e.status}")
                if (!pause(retryMillis)) return
            } catch (e: IOException) {
                host.onState("Bilgisayara ulaşılamıyor")
                if (!pause(retryMillis)) return
            }
        }
    }

    private fun submitWithRetry(
        task: Task,
        result: Map<String, Any?>?,
        error: String?,
    ) {
        var lastError: IOException? = null
        for (attempt in 0 until 3) {
            try {
                client.submit(task, result != null, result, error)
                return
            } catch (e: IOException) {
                lastError = e
                if (!pause(1_000L shl attempt)) return
            }
        }
        throw lastError ?: IOException("Sonuç gönderilemedi")
    }
}
