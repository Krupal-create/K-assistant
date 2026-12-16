package com.kariappa.k

import java.util.Locale
import kotlin.math.max
import kotlin.math.min

object TextUtil {
    const val NO_MATCH = 100

    fun norm(s: String): String = s.lowercase(Locale.ROOT)
        .replace(Regex("[^\\p{L}\\p{N} ]"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()

    fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = min(min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost)
            }
            val t = prev; prev = cur; cur = t
        }
        return prev[b.length]
    }

    /** Lower is better. [NO_MATCH] means "not this one". Inputs should be normalized, no spaces. */
    fun matchScore(candidate: String, target: String): Int {
        if (candidate.isEmpty() || target.isEmpty()) return NO_MATCH
        return when {
            candidate == target -> 0
            candidate.startsWith(target) -> 1
            candidate.length >= 3 && target.startsWith(candidate) -> 2
            candidate.contains(target) -> 3
            else -> {
                val d = levenshtein(candidate, target)
                if (d <= max(1, target.length / 4)) 10 + d else NO_MATCH
            }
        }
    }
}
