package com.oakstack.paymentsdk

import java.time.YearMonth

/** How the customer pays. The database keeps only [id]. */
public sealed interface PaymentMethod {
    /** The name Omise uses for this kind of source; `card` for cards. */
    public val id: String

    /** A QR code made by Omise for this one payment. For your own PromptPay number, see `PromptPay`. */
    public data object PromptPay : PaymentMethod {
        override val id: String get() = "promptpay"
    }

    /** The customer confirms on a web page of TrueMoney with a one-time password. */
    public class TrueMoneyWallet(phoneNumber: String) : PaymentMethod {
        override val id: String get() = "truemoney"
        internal val phoneNumber: String = phoneNumber.filterNot { it in " -" }

        init {
            require(Regex("0[0-9]{9}").matches(this.phoneNumber)) { "a TrueMoney number has 10 digits and starts with 0" }
        }

        override fun toString(): String = "TrueMoneyWallet(••••${phoneNumber.takeLast(4)})"
    }

    /** Opens the TrueMoney app, if it is installed. */
    public data object TrueMoneyApp : PaymentMethod {
        override val id: String get() = "truemoney_jumpapp"
    }

    /**
     * A card as typed. It lives only until Omise has turned it into a token: no getter gives the number
     * back, and [toString] hides it, so it cannot reach a log by accident.
     */
    public class Card(
        number: String,
        private val holder: String,
        private val expiry: YearMonth,
        private val securityCode: String,
    ) : PaymentMethod {
        override val id: String get() = "card"
        private val number = number.filterNot { it in " -" }

        /** Everything wrong with the card, so that a form can mark all fields at once. */
        public fun problems(today: YearMonth = YearMonth.now()): Set<Problem> = buildSet {
            if (number.length !in 12..19 || !number.all { it in '0'..'9' } || !passesLuhn(number)) add(Problem.Number)
            if (holder.isBlank()) add(Problem.Holder)
            if (expiry < today || expiry > today.plusYears(20)) add(Problem.Expiry)
            if (!Regex("[0-9]{3,4}").matches(securityCode)) add(Problem.SecurityCode)
        }

        internal fun form(): Map<String, String> = mapOf(
            "card[name]" to holder.trim(),
            "card[number]" to number,
            "card[expiration_month]" to expiry.monthValue.toString(),
            "card[expiration_year]" to expiry.year.toString(),
            "card[security_code]" to securityCode,
        )

        override fun toString(): String = "Card(••••${number.takeLast(4)})"

        public enum class Problem { Number, Holder, Expiry, SecurityCode }

        private companion object {
            fun passesLuhn(digits: String): Boolean = digits.reversed().mapIndexed { i, char ->
                val digit = char.digitToInt()
                if (i % 2 == 0) digit else (digit * 2).let { if (it > 9) it - 9 else it }
            }.sum() % 10 == 0
        }
    }
}

/** Limits of one payment, from the pages of the payment methods in the documentation of Omise. */
internal fun PaymentMethod.requireWithinLimits(amount: Baht) {
    val highest = when (this) {
        PaymentMethod.PromptPay -> 150_000
        is PaymentMethod.TrueMoneyWallet -> 100_000
        PaymentMethod.TrueMoneyApp -> 50_000
        is PaymentMethod.Card -> 150_000
    }
    require(amount.satang in 20_00L..highest * 100L) { "this method takes 20 to $highest baht, not $amount" }
}
