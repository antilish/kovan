package com.kovan.worker

/**
 * Sunucudaki izinli görevlerin Kotlin karşılıkları.
 * Sonuçlar tarayıcı (JS) sürümüyle aynı tohumda aynı çıkar.
 */
object Compute {
    const val MAX_MC_SAMPLES = 50_000_000L
    const val MAX_PRIME_STOP = 50_000_000L
    const val MAX_PRIME_WIDTH = 5_000_000L

    val SUPPORTED_TYPES: List<String> = listOf("pi_monte_carlo", "prime_count")

    fun run(taskType: String, payload: Map<String, Any?>): Map<String, Any?> {
        val started = System.nanoTime()
        return when (taskType) {
            "pi_monte_carlo" -> {
                val samples = longField(payload, "samples", 1, MAX_MC_SAMPLES)
                val seed = longField(payload, "seed", 0, 2_147_483_647L)
                val inside = piMonteCarlo(samples, seed)
                mapOf(
                    "inside" to inside,
                    "samples" to samples,
                    "elapsed_seconds" to elapsedSeconds(started),
                )
            }
            "prime_count" -> {
                val start = longField(payload, "start", 0, MAX_PRIME_STOP - 1)
                val stop = longField(payload, "stop", start + 1, MAX_PRIME_STOP)
                require(stop - start <= MAX_PRIME_WIDTH) {
                    "Aralık en fazla $MAX_PRIME_WIDTH olabilir"
                }
                mapOf(
                    "count" to primeCount(start, stop),
                    "start" to start,
                    "stop" to stop,
                    "elapsed_seconds" to elapsedSeconds(started),
                )
            }
            else -> throw IllegalArgumentException("Desteklenmeyen görev: $taskType")
        }
    }

    private fun elapsedSeconds(startedNanos: Long): Double {
        val millis = (System.nanoTime() - startedNanos) / 1_000_000L
        return millis / 1000.0
    }

    private fun longField(
        payload: Map<String, Any?>,
        key: String,
        low: Long,
        high: Long,
    ): Long {
        val number = when (val value = payload[key]) {
            is Long -> value
            is Int -> value.toLong()
            else -> throw IllegalArgumentException("'$key' tam sayı olmalı")
        }
        require(number in low..high) { "'$key' $low ile $high arasında olmalı" }
        return number
    }

    /** mulberry32 ile çeyrek daire içine düşen nokta sayısı. */
    fun piMonteCarlo(samples: Long, seed: Long): Long {
        var a = seed.toInt()
        var inside = 0L
        var i = 0L
        while (i < samples) {
            a += 0x6D2B79F5
            var t = (a xor (a ushr 15)) * (1 or a)
            t = (t + (t xor (t ushr 7)) * (61 or t)) xor t
            val x = ((t xor (t ushr 14)).toLong() and 0xFFFFFFFFL).toDouble() / 4294967296.0

            a += 0x6D2B79F5
            var u = (a xor (a ushr 15)) * (1 or a)
            u = (u + (u xor (u ushr 7)) * (61 or u)) xor u
            val y = ((u xor (u ushr 14)).toLong() and 0xFFFFFFFFL).toDouble() / 4294967296.0

            if (x * x + y * y <= 1.0) inside++
            i++
        }
        return inside
    }

    /** [start, stop) aralığındaki asal sayı adedi (parçalı elek). */
    fun primeCount(start: Long, stop: Long): Long {
        val limit = Math.sqrt(stop.toDouble()).toInt() + 1
        val small = BooleanArray(limit + 1) { true }
        small[0] = false
        if (limit >= 1) small[1] = false
        var i = 2
        while (i.toLong() * i <= limit) {
            if (small[i]) {
                var j = i * i
                while (j <= limit) {
                    small[j] = false
                    j += i
                }
            }
            i++
        }

        val size = (stop - start).toInt()
        val segment = BooleanArray(size) { true }
        for (p in 2..limit) {
            if (!small[p]) continue
            val square = p.toLong() * p
            val firstMultiple = ((start + p - 1) / p) * p
            var m = if (square > firstMultiple) square else firstMultiple
            while (m < stop) {
                segment[(m - start).toInt()] = false
                m += p
            }
        }
        for (n in 0L..1L) {
            if (n >= start && n < stop) segment[(n - start).toInt()] = false
        }

        var count = 0L
        for (flag in segment) if (flag) count++
        return count
    }
}
