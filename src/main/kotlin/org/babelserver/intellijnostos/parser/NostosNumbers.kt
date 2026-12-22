package org.babelserver.intellijnostos.parser

import java.math.BigInteger

/** The forms and ranges of number literals. */
internal object NostosNumbers {

    val DECIMAL_INTEGER = Regex("[0-9][0-9_]*")
    val UNTYPED_INTEGER = Regex("[0-9][0-9_]*|0[xX][0-9a-fA-F_]+|0[bB][01_]+")
    val NEGATABLE = Regex("[0-9][0-9_]*(i8|i16|i32)?")
    val TUPLE_INDEX = Regex("[0-9][0-9_]*|[0-9]+\\.[0-9]+")

    private val TYPED_INTEGER = Regex("([0-9][0-9_]*)([iu])(8|16|32|64)")

    /**
     * Describes what is wrong with [text] if it is an integer that is out of
     * range. [negated] tells whether a minus sign precedes it: `-128i8` is valid
     * although `128i8` is not. That goes for typed integers only, as in Nostos.
     */
    fun rangeError(text: String, negated: Boolean): String? {
        val typed = TYPED_INTEGER.matchEntire(text)
        if (typed != null) {
            val (digits, kind, size) = typed.destructured
            val signed = kind == "i"
            val limit = BigInteger.TWO.pow(if (signed) size.toInt() - 1 else size.toInt())
            val value = digits.toInteger(10)
            if (value < limit || (signed && negated && value == limit)) return null
            val type = (if (signed) "Int" else "UInt") + size
            return "Integer literal '$text' is out of range for $type"
        }
        val value = when {
            DECIMAL_INTEGER.matches(text) -> text.toInteger(10)
            text.startsWith("0x", ignoreCase = true) -> text.drop(2).toInteger(16)
            text.startsWith("0b", ignoreCase = true) -> text.drop(2).toInteger(2)
            else -> return null
        }
        if (value.bitLength() < Long.SIZE_BITS) return null
        return "Integer literal '$text' is out of range for Int. Use the suffix 'n' for a BigInt"
    }

    private fun String.toInteger(radix: Int): BigInteger =
        replace("_", "").ifEmpty { "0" }.toBigInteger(radix)
}
