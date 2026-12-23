package net.ankio.ledger.core

/**
 * Compares release labels such as "0.5.118-v1", "v0.5.119-v1" and "0.5.119-beta".
 * Standard comparison semantics: the result is positive when [a] is newer than [b].
 * Unknown labels compare as equal so a malformed tag can never announce a fake update.
 */
object UpdateVersion {
    data class Parsed(val numbers: List<Int>, val stable: Boolean, val build: Int)

    private val mainPattern = Regex("^[0-9]+(?:\\.[0-9]+)*$")
    private val buildPattern = Regex("^v[0-9]+$", RegexOption.IGNORE_CASE)

    fun parse(raw: String): Parsed? {
        val value = raw.trim().removePrefix("v").removePrefix("V")
        if (value.isEmpty()) return null
        val main = value.substringBefore('-', value)
        val suffix = value.substringAfter('-', "")
        if (!mainPattern.matches(main)) return null
        val parts = main.split('.')
        val numbers = parts.map { it.toIntOrNull() ?: return null }
        val stable = suffix.isEmpty() || buildPattern.matches(suffix)
        val build = when {
            suffix.isEmpty() -> 0
            buildPattern.matches(suffix) -> suffix.drop(1).toIntOrNull() ?: Int.MAX_VALUE
            else -> 1
        }
        return Parsed(numbers, stable, build)
    }

    /** >0 when [a] is newer than [b], 0 when equal/unknown, <0 when [a] is older than [b]. */
    fun compare(a: String, b: String): Int {
        val x = parse(a) ?: return 0
        val y = parse(b) ?: return 0
        val size = maxOf(x.numbers.size, y.numbers.size)
        for (i in 0 until size) {
            val left = x.numbers.getOrElse(i) { 0 }
            val right = y.numbers.getOrElse(i) { 0 }
            if (left != right) return left.compareTo(right)
        }
        if (x.stable != y.stable) return if (x.stable) 1 else -1
        return x.build.compareTo(y.build)
    }
}
