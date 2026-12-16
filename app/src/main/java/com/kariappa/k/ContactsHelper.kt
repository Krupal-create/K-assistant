package com.kariappa.k

import android.content.Context
import android.provider.ContactsContract.CommonDataKinds.Phone
import kotlin.math.max

data class Contact(val name: String, val number: String)

object ContactsHelper {

    /** Finds the best contact for a spoken name, or treats digits as a phone number. */
    fun find(context: Context, spoken: String): Contact? {
        val q = spoken.trim()
        if (q.isEmpty()) return null

        if (q.none { it.isLetter() }) {
            val number = q.filter { it.isDigit() || it == '+' }
            return if (number.count { it.isDigit() } >= 3) Contact(number, number) else null
        }

        val target = TextUtil.norm(q)
        var best: Contact? = null
        var bestScore = TextUtil.NO_MATCH

        context.contentResolver.query(
            Phone.CONTENT_URI,
            arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER, Phone.IS_SUPER_PRIMARY),
            null, null, null,
        )?.use { c ->
            val iName = c.getColumnIndexOrThrow(Phone.DISPLAY_NAME)
            val iNum = c.getColumnIndexOrThrow(Phone.NUMBER)
            val iPrimary = c.getColumnIndexOrThrow(Phone.IS_SUPER_PRIMARY)
            while (c.moveToNext()) {
                val name = c.getString(iName) ?: continue
                val number = c.getString(iNum) ?: continue
                // Prefer the default number if a contact has several
                val score = score(TextUtil.norm(name), target) * 2 - (if (c.getInt(iPrimary) == 1) 1 else 0)
                if (score < bestScore) {
                    bestScore = score
                    best = Contact(name, number)
                }
            }
        }
        return if (bestScore < TextUtil.NO_MATCH) best else null
    }

    private fun score(name: String, target: String): Int {
        if (name.isEmpty()) return TextUtil.NO_MATCH
        val words = name.split(" ")
        return when {
            name == target -> 0
            name.startsWith("$target ") -> 1
            words.any { it == target } -> 2
            name.replace(" ", "") == target.replace(" ", "") -> 2
            name.startsWith(target) -> 3
            name.contains(target) -> 4
            else -> {
                val d = (words + name).minOf { TextUtil.levenshtein(it, target) }
                if (d <= max(1, target.length / 4)) 10 + d else TextUtil.NO_MATCH
            }
        }
    }
}
