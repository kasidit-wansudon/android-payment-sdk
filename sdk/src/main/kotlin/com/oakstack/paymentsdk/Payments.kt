package com.oakstack.paymentsdk

import android.content.Context
import com.oakstack.paymentsdk.omise.Sandbox
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.Clock
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * Starts payments and follows them until they are decided. Every payment is written to the database
 * before anything is sent, so that one that was interrupted (no network, app killed) can be taken up
 * again with [unfinished] and [watch].
 *
 * Keep one instance per process: it is what makes two taps on "Pay" wait for each other.
 */
public class Payments internal constructor(
    private val gateway: PaymentGateway,
    private val server: MerchantServer,
    private val history: PaymentHistory,
    private val clock: Clock,
    private val ticker: TimeSource,
    private val io: CoroutineDispatcher,
) {
    public constructor(context: Context, gateway: PaymentGateway, server: MerchantServer) :
        this(gateway, server, PaymentHistory(context, "payments.db"), Clock.systemUTC(), TimeSource.Monotonic, Dispatchers.IO)

    private val locks = ConcurrentHashMap<String, Mutex>()

    /**
     * Safe to call again with the same [reference], after an error or a double tap: a payment that
     * already has a charge is returned as it is, also a failed one: a new attempt after `Failed` or
     * `Expired` needs a new reference.
     *
     * @throws PaymentRefusedException nothing was charged; correct the input and call again
     * @throws IOException the outcome is not known; call again, or [watch] the reference
     */
    public suspend fun start(reference: String, amount: Baht, method: PaymentMethod): Payment = withContext(io) {
        require(Regex("[A-Za-z0-9_-]{1,64}").matches(reference)) { "a reference has 1 to 64 letters, digits, - or _" }
        method.requireWithinLimits(amount)
        if (method is PaymentMethod.Card) {
            val problems = method.problems()
            require(problems.isEmpty()) { "the card cannot be used: ${problems.joinToString()}" }
        }
        locks.computeIfAbsent(reference) { Mutex() }.withLock {
            val now = clock.instant()
            val payment = history.begin(Payment(reference, amount, method.id, PaymentStatus.Started, createdAt = now, updatedAt = now))
            require(payment.amount == amount) { "$reference was started with ${payment.amount} baht" }
            if (payment.status != PaymentStatus.Started) return@withLock payment

            // Perhaps the last try reached the server and only its answer was lost.
            server.findCharge(reference)?.let { return@withLock accept(payment, it) }

            if (payment.method != method.id) history.changeMethod(reference, method.id)
            val credential = gateway.credentialFor(method, amount)
            accept(payment, server.createCharge(ChargeRequest(reference, amount, credential)))
        }
    }

    /**
     * Asks the server until the payment is decided, less and less often. A lost connection is waited
     * out. If there is no decision within [giveUpAfter] the flow ends with the payment still open: that
     * means "not known yet", never "failed".
     */
    public fun watch(reference: String, giveUpAfter: Duration = 15.minutes): Flow<Payment> = flow {
        var payment = history.find(reference) ?: throw NoSuchElementException("no payment $reference")
        emit(payment)
        val begin = ticker.markNow()
        var pause = 2.seconds
        while (!payment.status.isFinal && begin.elapsedNow() < giveUpAfter) {
            delay(pause)
            pause = (pause * 1.5).coerceAtMost(15.seconds)
            val charge = try {
                server.findCharge(reference)
            } catch (_: IOException) {
                null
            } ?: continue
            val next = accept(payment, charge)
            if (next != payment) emit(next)
            payment = next
        }
    }.flowOn(io)

    /** Payments without a decision, for the start of the app. */
    public suspend fun unfinished(): List<Payment> = withContext(io) { history.unfinished() }

    /** Newest first. For the next page pass the last payment of the one before. */
    public suspend fun history(limit: Int = 50, after: Payment? = null): List<Payment> =
        withContext(io) { history.page(limit, after?.reference) }

    private fun accept(payment: Payment, charge: Charge): Payment {
        if (charge.amount != payment.amount) {
            throw UntrustedChargeException("${payment.reference} is ${payment.amount} baht, the charge ${charge.amount}")
        }
        if (charge.status == PaymentStatus.Started) throw UntrustedChargeException("a charge cannot be 'Started'")
        val image = (charge.qr as? PaymentQr.Image)?.url
        // An address of another kind (intent:, file:) could open something else on the phone.
        for (url in listOfNotNull(charge.authorizeUrl, image)) {
            if (!url.startsWith("https://")) throw UntrustedChargeException("not an https address")
        }
        return history.update(payment.reference, charge, clock.instant())
    }

    public companion object {
        /** Everything runs on the phone and no money moves. Has its own database. See [Sandbox]. */
        public fun sandbox(context: Context): Payments = Sandbox().let { sandbox ->
            Payments(sandbox, sandbox, PaymentHistory(context, "payments_sandbox.db"), Clock.systemUTC(), TimeSource.Monotonic, Dispatchers.IO)
        }
    }
}
