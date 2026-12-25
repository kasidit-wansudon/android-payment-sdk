package com.oakstack.paymentsdk

import android.app.Application
import com.oakstack.paymentsdk.omise.Sandbox
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.IOException
import java.time.Clock
import java.time.YearMonth
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** Virtual time, but the real SQLite of Android. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class PaymentsTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val card = PaymentMethod.Card("4242424242424242", "A", YearMonth.of(2030, 1), "123")

    private class Shop(test: TestScope, private val app: Application) : MerchantServer {
        val sandbox = Sandbox(clock = test.testScheduler.timeSource)
        private val history = PaymentHistory(app, "test.db")
        val payments = payments(history, test)
        var online = true
        var refusal: PaymentRefusedException? = null
        var created = 0
        var asked = mutableListOf<Long>()
        var disguise: (Charge) -> Charge = { it }
        private val now = { test.currentTime }

        fun payments(history: PaymentHistory, test: TestScope) = Payments(
            sandbox, this, history, Clock.systemUTC(), test.testScheduler.timeSource, StandardTestDispatcher(test.testScheduler),
        )

        override suspend fun createCharge(request: ChargeRequest): Charge {
            delay(1.seconds)
            if (!online) throw IOException("offline")
            refusal?.let { throw it }
            created++
            return disguise(sandbox.createCharge(request))
        }

        override suspend fun findCharge(reference: String): Charge? {
            asked += now()
            if (!online) throw IOException("offline")
            return sandbox.findCharge(reference)?.let(disguise)
        }
    }

    private fun shop(body: suspend Shop.(TestScope) -> Unit) = runTest { Shop(this, app).body(this) }

    private fun baht(text: String) = Baht.parse(text)!!

    private suspend inline fun <reified E : Throwable> refuses(block: () -> Unit): E {
        try {
            block()
        } catch (e: Throwable) {
            return e as? E ?: throw e
        }
        fail("expected ${E::class.simpleName}")
        throw IllegalStateException()
    }

    @Test
    fun `a payment goes from pending to paid and stays in the history`() = shop {
        val started = payments.start("order-1", baht("199.50"), PaymentMethod.PromptPay)
        assertEquals(PaymentStatus.Pending, started.status)
        assertEquals(PaymentQr.Payload("SANDBOX - NOT PAYABLE - order-1"), started.qr)
        val seen = payments.watch("order-1").toList().map { it.status }
        assertEquals(listOf(PaymentStatus.Pending, PaymentStatus.Successful), seen)
        val written = payments.history().single()
        assertEquals(baht("199.50") to PaymentStatus.Successful, written.amount to written.status)
        assertTrue(payments.unfinished().isEmpty())
    }

    @Test
    fun `ten taps on Pay are one charge`() = shop { test ->
        val taps = List(10) { test.async { payments.start("order-1", baht("20"), card) } }.awaitAll()
        assertEquals(1, created)
        assertEquals(1, taps.map { it.chargeId }.distinct().size)
        online = false
        assertEquals("known already, needs no network", taps.first(), payments.start("order-1", baht("20"), card))
    }

    @Test
    fun `a lost answer does not lead to a second charge`() = shop {
        refuses<IOException> { payments.start("order-1", baht("100.03"), card) }
        assertEquals(PaymentStatus.Started, payments.unfinished().single().status)
        val again = payments.start("order-1", baht("100.03"), card)
        assertEquals(PaymentStatus.Pending, again.status)
        assertEquals(1, created)
    }

    @Test
    fun `an interrupted payment is taken up after the app was killed`() = shop { test ->
        refuses<IOException> { payments.start("order-1", baht("100.03"), card) }
        val nextProcess = payments(PaymentHistory(app, "test.db"), test)
        val open = nextProcess.unfinished().single()
        assertEquals(PaymentStatus.Successful, nextProcess.watch(open.reference).toList().last().status)
    }

    @Test
    fun `failure and expiry are reported with their reason`() = shop {
        payments.start("bad", baht("50.01"), card)
        payments.start("late", baht("50.02"), PaymentMethod.PromptPay)
        assertEquals("insufficient_fund", payments.watch("bad").toList().last().failure)
        assertEquals(PaymentStatus.Expired, payments.watch("late").toList().last().status)
    }

    @Test
    fun `no network is waited out and never becomes a failure`() = shop { test ->
        payments.start("order-1", baht("100"), PaymentMethod.PromptPay)
        online = false
        val watching = test.async { payments.watch("order-1", giveUpAfter = 5.minutes).toList() }
        delay(2.minutes)
        online = true
        assertEquals(PaymentStatus.Successful, watching.await().last().status)

        payments.start("order-2", baht("100"), PaymentMethod.PromptPay)
        online = false
        assertEquals(listOf(PaymentStatus.Pending), payments.watch("order-2", giveUpAfter = 5.minutes).toList().map { it.status })
        assertEquals("order-2", payments.unfinished().single().reference)
    }

    @Test
    fun `the server is asked less and less often`() = shop {
        payments.start("order-1", baht("100"), PaymentMethod.PromptPay)
        online = false
        asked.clear()
        payments.watch("order-1", giveUpAfter = 2.minutes).toList()
        val pauses = asked.zipWithNext { a, b -> b - a }
        assertEquals(listOf(3000L, 4500L, 6750L, 10125L, 15000L, 15000L), pauses.take(6))
        assertTrue("asked ${asked.size} times", asked.size in 8..12)
    }

    @Test
    fun `a decision is final, a late answer does not change it`() = shop {
        payments.start("order-1", baht("100"), PaymentMethod.PromptPay)
        val old = sandbox.findCharge("order-1")!!
        payments.watch("order-1").toList()
        val history = PaymentHistory(app, "test.db")
        assertEquals(PaymentStatus.Successful, history.update("order-1", old, Clock.systemUTC().instant()).status)
        assertEquals(1, payments.watch("order-1").toList().size)
    }

    @Test
    fun `a charge that does not belong to the payment is not accepted`() = shop {
        disguise = { it.copy(amount = baht("1")) }
        refuses<UntrustedChargeException> { payments.start("a", baht("100"), card) }
        disguise = { it.copy(authorizeUrl = "intent://steal#Intent;end") }
        refuses<UntrustedChargeException> { payments.start("b", baht("100"), card) }
        disguise = { it.copy(qr = PaymentQr.Image("http://example.com/qr.png")) }
        refuses<UntrustedChargeException> { payments.start("c", baht("100"), card) }
        disguise = { it.copy(status = PaymentStatus.Started) }
        refuses<UntrustedChargeException> { payments.start("c", baht("100"), card) }
        disguise = { it.copy(authorizeUrl = "https://pay.omise.co/payments/x/authorize") }
        val intent = payments.start("d", baht("100"), card).authorizationIntent()!!
        assertEquals("pay.omise.co", intent.data!!.host)
        assertNull(payments.history().first { it.reference == "a" }.chargeId)
    }

    @Test
    fun `wrong input is refused before anything is written or sent`() = shop {
        refuses<IllegalArgumentException> { payments.start("a", baht("19.99"), card) }
        refuses<IllegalArgumentException> { payments.start("a", baht("50000.01"), PaymentMethod.TrueMoneyApp) }
        refuses<IllegalArgumentException> { payments.start("a", baht("100000.01"), PaymentMethod.TrueMoneyWallet("0812345678")) }
        for (method in listOf(PaymentMethod.PromptPay, card)) {
            refuses<IllegalArgumentException> { payments.start("a", baht("150000.01"), method) }
        }
        refuses<IllegalArgumentException> { payments.start("a b", baht("100"), card) }
        val wrongCard = PaymentMethod.Card("4242424242424241", "A", YearMonth.of(2030, 1), "123")
        val error = refuses<IllegalArgumentException> { payments.start("a", baht("100"), wrongCard) }
        assertEquals("the card cannot be used: Number", error.message)
        assertTrue(payments.history().isEmpty())
        assertEquals(0, created)

        payments.start("a", baht("100"), card)
        refuses<IllegalArgumentException> { payments.start("a", baht("200"), card) }
    }

    @Test
    fun `after a refusal the customer can choose another method for the same order`() = shop {
        refusal = PaymentRefusedException("invalid_card", "number is invalid")
        assertEquals("invalid_card", refuses<PaymentRefusedException> { payments.start("order-1", baht("100"), card) }.code)
        assertEquals(PaymentStatus.Started, payments.unfinished().single().status)
        refusal = null
        online = false
        refuses<IOException> { payments.start("order-1", baht("100"), card) }
        online = true
        val second = payments.start("order-1", baht("100"), PaymentMethod.PromptPay)
        assertEquals("promptpay" to PaymentStatus.Pending, second.method to second.status)
    }

    @Test
    fun `pages of the history neither repeat nor skip`() = shop {
        for (n in 1..7) payments.start("order-$n", baht("20"), PaymentMethod.PromptPay)
        val first = payments.history(limit = 3)
        payments.start("order-8", baht("20"), PaymentMethod.PromptPay)
        val second = payments.history(limit = 3, after = first.last())
        val third = payments.history(limit = 3, after = second.last())
        assertEquals((7 downTo 1).map { "order-$it" }, (first + second + third).map { it.reference })
    }

    @Test
    fun `the database holds no card and no phone number`() = shop {
        payments.start("card", baht("100"), card)
        payments.start("wallet", baht("100"), PaymentMethod.TrueMoneyWallet("0812345678"))
        payments.watch("wallet").first()
        val bytes = app.getDatabasePath("test.db").parentFile!!.listFiles()!!.joinToString("") { it.readText(Charsets.ISO_8859_1) }
        assertTrue(bytes.contains("order") || bytes.contains("wallet"))
        for (secret in listOf("4242424242", "0812345678")) assertTrue(secret, !bytes.contains(secret))
    }
}
