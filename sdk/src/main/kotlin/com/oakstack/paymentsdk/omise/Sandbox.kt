package com.oakstack.paymentsdk.omise

import com.oakstack.paymentsdk.Baht
import com.oakstack.paymentsdk.Charge
import com.oakstack.paymentsdk.ChargeRequest
import com.oakstack.paymentsdk.MerchantServer
import com.oakstack.paymentsdk.PaymentGateway
import com.oakstack.paymentsdk.PaymentMethod
import com.oakstack.paymentsdk.PaymentQr
import com.oakstack.paymentsdk.PaymentRefusedException
import com.oakstack.paymentsdk.PaymentStatus
import java.io.IOException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * Omise and the merchant's server in memory. The satang decide what happens, so every case can be
 * tried by hand:
 *
 * | Amount ends in | Result |
 * |---|---|
 * | .01 | the payment fails: `insufficient_fund` |
 * | .02 | nobody pays and the charge expires |
 * | .03 | the charge is created, but the answer gets lost once |
 * | anything else | paid after [decidesAfter] |
 */
public class Sandbox(
    private val decidesAfter: Duration = 5.seconds,
    private val clock: TimeSource = TimeSource.Monotonic,
) : PaymentGateway, MerchantServer {
    private class Entry(val charge: Charge, val since: TimeMark)

    private val charges = HashMap<String, Entry>()
    private val credentials = HashMap<String, PaymentMethod>()

    override suspend fun credentialFor(method: PaymentMethod, amount: Baht): String = synchronized(this) {
        val prefix = if (method is PaymentMethod.Card) "tokn_test_" else "src_test_"
        "$prefix${credentials.size + 1}".also { credentials[it] = method }
    }

    override suspend fun createCharge(request: ChargeRequest): Charge = synchronized(this) {
        charges[request.reference]?.let { return it.current() }
        val method = credentials[request.credential]
            ?: throw PaymentRefusedException("not_found", "${request.credential} was not found")
        if (charges.values.any { it.charge.id.endsWith(request.credential) }) {
            throw PaymentRefusedException("used_token", "${request.credential} was used already")
        }
        val charge = Charge(
            id = "chrg_test_${request.credential}",
            amount = request.amount,
            status = PaymentStatus.Pending,
            // Says itself what it is, so that nobody can pay by scanning it.
            qr = if (method == PaymentMethod.PromptPay) PaymentQr.Payload("SANDBOX - NOT PAYABLE - ${request.reference}") else null,
        )
        charges[request.reference] = Entry(charge, clock.markNow())
        if (request.amount.satang % 100 == 3L) throw IOException("sandbox: the answer was lost")
        charge
    }

    override suspend fun findCharge(reference: String): Charge? = synchronized(this) { charges[reference]?.current() }

    private fun Entry.current(): Charge = when {
        since.elapsedNow() < decidesAfter -> charge
        charge.amount.satang % 100 == 1L -> charge.copy(status = PaymentStatus.Failed, failure = "insufficient_fund")
        charge.amount.satang % 100 == 2L -> charge.copy(status = PaymentStatus.Expired)
        else -> charge.copy(status = PaymentStatus.Successful)
    }
}
