package com.oakstack.paymentsdk.promptpay

import com.oakstack.paymentsdk.Baht

/** Who receives the money. */
public sealed interface PromptPayTarget {
    /** Registered to a person or a company. Build one with [phone], [nationalId] or [eWallet]. */
    @ConsistentCopyVisibility
    public data class Account internal constructor(internal val kind: String, val number: String) : PromptPayTarget

    /**
     * A company that lets its customers pay bills: the references say which bill. Capital letters and
     * digits only, up to 20 each.
     */
    public data class Biller(val billerId: String, val reference1: String, val reference2: String? = null) :
        PromptPayTarget {
        init {
            require(billerId.length == 15 && billerId.all(::isDigit)) { "a biller ID has 15 digits" }
            for (reference in listOfNotNull(reference1, reference2)) {
                require(reference.length in 1..20 && reference.all { isDigit(it) || it in 'A'..'Z' }) {
                    "a reference has 1 to 20 capital letters or digits"
                }
            }
        }
    }

    public companion object {
        /** A Thai mobile number as people write it: `081-234-5678` or `+66 81 234 5678`. */
        public fun phone(number: String): PromptPayTarget {
            val digits = number.filterNot { it in " -()" }
            val national = if (digits.startsWith("+66")) "0" + digits.drop(3).removePrefix("0") else digits
            require(Regex("0[689][0-9]{8}").matches(national)) { "not a Thai mobile number" }
            return Account(KIND_PHONE, "0066" + national.drop(1))
        }

        /** National ID or tax ID. The last digit is a checksum, so a typing error is found here. */
        public fun nationalId(number: String): PromptPayTarget {
            val digits = number.filterNot { it in " -" }
            require(digits.length == 13 && digits.all(::isDigit)) { "a national or tax ID has 13 digits" }
            val sum = digits.take(12).mapIndexed { i, digit -> digit.digitToInt() * (13 - i) }.sum()
            require((11 - sum % 11) % 10 == digits.last().digitToInt()) { "the check digit of this ID is wrong" }
            return Account(KIND_NATIONAL_ID, digits)
        }

        public fun eWallet(number: String): PromptPayTarget {
            val digits = number.filterNot { it in " -" }
            require(digits.length == 15 && digits.all(::isDigit)) { "an e-wallet ID has 15 digits" }
            return Account(KIND_E_WALLET, digits)
        }

        internal const val KIND_PHONE = "01"
        internal const val KIND_NATIONAL_ID = "02"
        internal const val KIND_E_WALLET = "03"

        // Char.isDigit() also accepts Thai digits, which a bank app does not.
        internal fun isDigit(char: Char) = char in '0'..'9'
    }
}

public data class PromptPayRequest(
    val target: PromptPayTarget,
    /** Null: the payer types the amount. */
    val amount: Baht?,
)

public class InvalidPromptPayException(message: String) : IllegalArgumentException(message)

/**
 * The text inside a PromptPay QR code: EMVCo's "QR Code Specification for Payment Systems, Merchant-
 * Presented Mode" with the merchant account templates of the Bank of Thailand (tags 29 and 30).
 *
 * The code tells a bank app whom to pay and how much. It carries no answer: whether somebody has paid
 * is only known to the receiving bank.
 */
public object PromptPay {
    private const val TRANSFER = "A000000677010111"
    private const val BILL_PAYMENT = "A000000677010112"
    private const val BAHT = "764"

    /** EMVCo allows 13 characters for the amount. */
    private const val LONGEST_AMOUNT = 13

    public fun encode(request: PromptPayRequest): String {
        val amount = request.amount?.toString()
        require(amount == null || amount.length <= LONGEST_AMOUNT) { "the amount does not fit into a QR code" }
        val body = buildString {
            field("00", "01")
            field("01", if (amount == null) "11" else "12") // 11: may be used again and again, 12: for one payment
            when (val target = request.target) {
                is PromptPayTarget.Account -> field("29") {
                    field("00", TRANSFER)
                    field(target.kind, target.number)
                }
                is PromptPayTarget.Biller -> field("30") {
                    field("00", BILL_PAYMENT)
                    field("01", target.billerId)
                    field("02", target.reference1)
                    target.reference2?.let { field("03", it) }
                }
            }
            field("58", "TH")
            field("53", BAHT)
            amount?.let { field("54", it) }
            append("6304")
        }
        return body + checksum(body)
    }

    public fun encode(target: PromptPayTarget, amount: Baht? = null): String =
        encode(PromptPayRequest(target, amount))

    /**
     * Reads a scanned code. The checksum is verified first, so a damaged or edited code is never shown
     * as a payment to somebody else.
     */
    public fun decode(payload: String): PromptPayRequest {
        val text = payload.trim()
        val body = text.dropLast(4)
        if (!body.endsWith("6304")) invalid("this is not a payment QR code")
        if (!checksum(body).equals(text.takeLast(4), ignoreCase = true)) invalid("the checksum is wrong")

        val fields = parse(body.dropLast(4))
        if (fields["00"] != "01") invalid("this is not a payment QR code")
        if (fields["53"] != BAHT) invalid("the currency is not baht")
        // Two receivers in one code: which one a bank app takes is anybody's guess.
        if ("29" in fields && "30" in fields) invalid("the code names two receivers")
        val target = fields["29"]?.let(::readAccount) ?: fields["30"]?.let(::readBiller)
            ?: invalid("this code is not for PromptPay")
        val amount = fields["54"]?.let { Baht.parse(it) ?: invalid("the amount cannot be read") }
        return PromptPayRequest(target, amount)
    }

    private fun readAccount(template: String): PromptPayTarget {
        val fields = parse(template)
        if (fields["00"] != TRANSFER) invalid("this code is not for PromptPay")
        if (fields.keys.count { it in "01".."04" } > 1) invalid("the code names two receivers")
        return checked {
            val phone = fields[PromptPayTarget.KIND_PHONE]
            val nationalId = fields[PromptPayTarget.KIND_NATIONAL_ID]
            val eWallet = fields[PromptPayTarget.KIND_E_WALLET]
            when {
                phone != null -> {
                    if (!phone.startsWith("0066")) invalid("the receiver is not in Thailand")
                    PromptPayTarget.phone("+66" + phone.drop(4))
                }
                nationalId != null -> PromptPayTarget.nationalId(nationalId)
                eWallet != null -> PromptPayTarget.eWallet(eWallet)
                else -> invalid("the code names no receiver")
            }
        }
    }

    private fun readBiller(template: String): PromptPayTarget {
        val fields = parse(template)
        if (fields["00"] != BILL_PAYMENT) invalid("this code is not for PromptPay")
        return checked { PromptPayTarget.Biller(fields["01"].orEmpty(), fields["02"].orEmpty(), fields["03"]) }
    }

    private inline fun <T> checked(build: () -> T): T = try {
        build()
    } catch (e: InvalidPromptPayException) {
        throw e
    } catch (e: IllegalArgumentException) {
        invalid(e.message ?: "the receiver cannot be read")
    }

    /** Fields are written as two digits tag, two digits length, value. */
    private fun parse(text: String): Map<String, String> {
        val fields = LinkedHashMap<String, String>()
        var at = 0
        while (at < text.length) {
            val head = text.drop(at).take(4)
            if (head.length < 4 || !head.all(PromptPayTarget::isDigit)) invalid("the code is damaged")
            val end = at + 4 + head.drop(2).toInt()
            if (end > text.length) invalid("the code is damaged")
            if (fields.put(head.take(2), text.substring(at + 4, end)) != null) invalid("the code names a field twice")
            at = end
        }
        return fields
    }

    private fun StringBuilder.field(tag: String, value: String) {
        append(tag).append(value.length.toString().padStart(2, '0')).append(value)
    }

    private inline fun StringBuilder.field(tag: String, content: StringBuilder.() -> Unit) =
        field(tag, StringBuilder().apply(content).toString())

    /** CRC-16/CCITT-FALSE over everything including the tag and length of the checksum itself. */
    internal fun checksum(text: String): String {
        var crc = 0xFFFF
        for (byte in text.toByteArray(Charsets.UTF_8)) {
            crc = crc xor ((byte.toInt() and 0xFF) shl 8)
            repeat(8) { crc = if (crc and 0x8000 != 0) (crc shl 1) xor 0x1021 else crc shl 1 }
            crc = crc and 0xFFFF
        }
        return "%04X".format(crc)
    }

    private fun invalid(message: String): Nothing = throw InvalidPromptPayException(message)
}
