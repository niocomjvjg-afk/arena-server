package com.apktrial.app.ai

import android.content.Context


object ApkPricing {

    const val APK_TOKEN_USD = 0.005


    data class Price(val cacheMissPerM: Double, val cacheHitPerM: Double, val outputPerM: Double, val source: String)

    private val verified: Map<String, Price> = mapOf(
        "deepseek-v4-flash" to Price(
            cacheMissPerM = 0.14,
            cacheHitPerM = 0.0028,
            outputPerM = 0.28,
            source = "api-docs.deepseek.com/quick_start/pricing"
        )
    )

    fun price(model: String): Price? = verified[model]

    fun isVerified(model: String): Boolean = verified.containsKey(model)
}

object ApkTokens {

    fun cost(model: String, promptTokens: Long, completionTokens: Long, cacheHitTokens: Long): Double {
        val price = ApkPricing.price(model) ?: return 0.0
        val hit = cacheHitTokens.coerceIn(0L, promptTokens)
        val miss = promptTokens - hit
        val usd = (miss * price.cacheMissPerM + hit * price.cacheHitPerM + completionTokens * price.outputPerM) / 1_000_000.0
        return usd / ApkPricing.APK_TOKEN_USD
    }
}


object AiUsageTracker {
    @Volatile var model: String = ""
    @Volatile var prompt: Long = 0L
    @Volatile var completion: Long = 0L
    @Volatile var hit: Long = 0L

    fun reset() { model = ""; prompt = 0L; completion = 0L; hit = 0L }

    fun record(model: String, prompt: Long, completion: Long, hit: Long) {
        this.model = model
        this.prompt = prompt
        this.completion = completion
        this.hit = hit
    }
}


data class ApkUsageEntry(val timeMillis: Long, val model: String, val prompt: Long, val completion: Long, val apk: Double)


object ApkUsageLog {
    private const val FILE = "apk_usage.log"

    private fun file(context: Context) = java.io.File(context.filesDir, FILE)

    fun append(context: Context, model: String, prompt: Long, completion: Long, apk: Double) {
        val safeModel = model.replace('|', '/')
        val apkText = java.lang.String.format(java.util.Locale.US, "%.6f", apk)
        file(context).appendText("${System.currentTimeMillis()}|$safeModel|$prompt|$completion|$apkText\n")
    }

    fun entries(context: Context): List<ApkUsageEntry> {
        val f = file(context)
        if (!f.exists()) return emptyList()
        return f.readLines().mapNotNull { line ->
            val parts = line.split('|')
            if (parts.size != 5) return@mapNotNull null
            ApkUsageEntry(
                timeMillis = parts[0].toLongOrNull() ?: return@mapNotNull null,
                model = parts[1],
                prompt = parts[2].toLongOrNull() ?: 0L,
                completion = parts[3].toLongOrNull() ?: 0L,
                apk = parts[4].toDoubleOrNull() ?: 0.0
            )
        }
    }
}


object ApkTokenStore {

    const val TRIAL_LIMIT = 0.0

    fun used(context: Context): Double = ApkUsageLog.entries(context).sumOf { it.apk }

    fun remaining(context: Context): Double = (TRIAL_LIMIT - used(context)).coerceAtLeast(0.0)
}


object ApkNumberFormat {
    fun format(value: Double): String {
        val v = kotlin.math.abs(value)
        val (scaled, unit) = when {
            v >= 1e12 -> value / 1e12 to "T"
            v >= 1e9 -> value / 1e9 to "B"
            v >= 1e6 -> value / 1e6 to "M"
            v >= 1e3 -> value / 1e3 to "k"
            else -> value to ""
        }
        val text = java.lang.String.format(java.util.Locale.US, "%.2f", scaled)
            .trimEnd('0').trimEnd('.')
        return text + unit
    }
}


data class PriceQuote(val model: String, val usdPerMillion: Double, val source: String, val trusted: Boolean)

object PriceConsensus {
    fun accept(quotes: List<PriceQuote>, minSources: Int = 2, tolerance: Double = 0.01): Double? {
        val trusted = quotes.filter { it.trusted }.distinctBy { it.source }
        if (trusted.size < minSources) return null
        val base = trusted.first().usdPerMillion
        val agree = trusted.filter { kotlin.math.abs(it.usdPerMillion - base) <= base * tolerance }
        return if (agree.size >= minSources) base else null
    }
}
