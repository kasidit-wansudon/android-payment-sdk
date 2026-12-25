package com.oakstack.paymentsdk

/** An amount of money in satang. There is no way in from `Double`: 0.1 + 0.2 baht is not 0.30 there. */
@JvmInline
public value class Baht private constructor(public val satang: Long) : Comparable<Baht> {
    override fun compareTo(other: Baht): Int = satang.compareTo(other.satang)

    /** `1234.50`, the form a PromptPay QR and Thai banks use. */
    override fun toString(): String = "${satang / 100}.${(satang % 100).toString().padStart(2, '0')}"

    public companion object {
        private val WRITTEN = Regex("""(\d{1,3}(?:,\d{3})+|\d{1,13})(?:\.(\d{1,2}))?""")

        public fun ofSatang(satang: Long): Baht {
            require(satang > 0) { "an amount must be positive" }
            return Baht(satang)
        }

        /** Reads what a person types: `199`, `199.5`, `1,234.50`. Returns null for everything else. */
        public fun parse(text: String): Baht? {
            val (whole, fraction) = WRITTEN.matchEntire(text.trim())?.destructured ?: return null
            val satang = whole.replace(",", "").toLong() * 100 + fraction.padEnd(2, '0').toLong()
            return if (satang > 0) Baht(satang) else null
        }
    }
}
