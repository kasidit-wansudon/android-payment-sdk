package com.oakstack.paymentsdk

import com.oakstack.paymentsdk.PaymentMethod.Card
import com.oakstack.paymentsdk.PaymentMethod.Card.Problem
import com.oakstack.paymentsdk.omise.OmiseClient
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import okhttp3.Credentials
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import java.net.URLDecoder
import java.time.YearMonth

private const val KEY = "pkey_test_notarealkey"

@RunWith(RobolectricTestRunner::class)
class OmiseClientTest {
    private val server = MockWebServer()
    private val card = Card("4242 4242 4242 4242", "Somchai Prasert", YearMonth.of(2099, 7), "123")
    private val price = Baht.parse("4000")!!

    @Before
    fun start() = server.start()

    @After
    fun stop() = server.close()

    private fun client() = OmiseClient(KEY, vault = server.url("/tokens"), api = server.url("/sources"))

    private fun answer(status: Int, body: String) = server.enqueue(MockResponse.Builder().code(status).body(body).build())

    private fun credential(method: PaymentMethod) = runBlocking { client().credentialFor(method, price) }

    private fun sentForm() = server.takeRequest().let { request ->
        assertEquals("POST", request.method)
        assertEquals(Credentials.basic(KEY, ""), request.headers["Authorization"])
        assertEquals("2019-05-29", request.headers["Omise-Version"])
        request.url.encodedPath to request.body!!.utf8().split("&").associate { pair ->
            pair.split("=").map { URLDecoder.decode(it, "UTF-8") }.let { it[0] to it[1] }
        }
    }

    @Test
    fun `a card becomes a token at the vault`() {
        answer(200, """{"object":"token","id":"tokn_test_no1t4tnemucod0e51mo","livemode":false}""")
        assertEquals("tokn_test_no1t4tnemucod0e51mo", credential(card))
        val (path, form) = sentForm()
        assertEquals("/tokens", path)
        assertEquals(
            mapOf(
                "card[name]" to "Somchai Prasert",
                "card[number]" to "4242424242424242",
                "card[expiration_month]" to "7",
                "card[expiration_year]" to "2099",
                "card[security_code]" to "123",
            ),
            form,
        )
    }

    @Test
    fun `other methods become a source with the amount in satang`() {
        repeat(3) { answer(200, """{"object":"source","id":"src_test_5ywrj0ypizx53cmfow7"}""") }
        val common = mapOf("amount" to "400000", "currency" to "THB")
        assertEquals("src_test_5ywrj0ypizx53cmfow7", credential(PaymentMethod.PromptPay))
        assertEquals("/sources" to common + ("type" to "promptpay"), sentForm())
        credential(PaymentMethod.TrueMoneyWallet("081-234-5678"))
        assertEquals("/sources" to common + mapOf("type" to "truemoney", "phone_number" to "0812345678"), sentForm())
        credential(PaymentMethod.TrueMoneyApp)
        assertEquals("/sources" to common + ("type" to "truemoney_jumpapp"), sentForm())
    }

    @Test
    fun `a definite no is told apart from an unknown outcome`() {
        answer(400, """{"object":"error","code":"invalid_card","message":"number is invalid"}""")
        assertEquals("invalid_card", assertThrows(PaymentRefusedException::class.java) { credential(card) }.code)

        answer(503, """{"object":"error","code":"service_unavailable","message":"later"}""")
        answer(429, """{"object":"error","code":"too_many_requests","message":"later"}""")
        answer(200, "<html>login to the hotel wifi</html>")
        answer(200, """{"object":"token","id":"../charges"}""")
        repeat(4) { assertThrows(IOException::class.java) { credential(card) } }
        assertEquals("no request is repeated", 5, server.requestCount)
    }

    @Test
    fun `card data is sent once, also when the connection breaks before the answer`() {
        val client = client()
        val good = """{"object":"token","id":"tokn_test_1"}"""
        answer(200, good)
        runBlocking { client.credentialFor(card, price) } // Leaves a connection that OkHttp would use again.
        server.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build())
        answer(200, good)
        assertThrows(IOException::class.java) { runBlocking { client.credentialFor(card, price) } }
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `card data does not follow a redirect`() {
        val elsewhere = MockWebServer().apply { start() }
        server.enqueue(
            MockResponse.Builder().code(307).setHeader("Location", elsewhere.url("/tokens").toString()).body("{}").build(),
        )
        assertThrows(IOException::class.java) { credential(card) }
        assertEquals(0, elsewhere.requestCount)
        elsewhere.close()
    }

    @Test
    fun `a secret key is refused and not repeated in the error`() {
        val error = assertThrows(IllegalArgumentException::class.java) { OmiseClient("skey_test_notarealkey") }
        assertFalse(error.message!!.contains("notarealkey"))
        assertTrue(error.message!!.contains("must be replaced"))
        assertThrows(IllegalArgumentException::class.java) { OmiseClient("") }
        assertTrue(OmiseClient(KEY).isTestMode)
        assertFalse(OmiseClient("pkey_notarealkey").isTestMode)
    }

    @Test
    fun `a card hides itself and lists every mistake`() {
        val today = YearMonth.of(2026, 12)
        assertEquals("Card(••••4242)", card.toString())
        assertEquals("TrueMoneyWallet(••••5678)", PaymentMethod.TrueMoneyWallet("0812345678").toString())
        assertEquals(emptySet<Problem>(), Card("378282246310005", "A", today, "1234").problems(today))
        assertEquals(setOf(Problem.Expiry), Card("4242424242424242", "A", today.minusMonths(1), "123").problems(today))
        assertEquals(Problem.entries.toSet(), Card("4242424242424241", " ", today.plusYears(21), "12").problems(today))
        assertEquals(setOf(Problem.Number), Card("0000", "A", today, "123").problems(today))
        assertEquals(setOf(Problem.Number), Card("", "A", today, "123").problems(today))
    }
}
