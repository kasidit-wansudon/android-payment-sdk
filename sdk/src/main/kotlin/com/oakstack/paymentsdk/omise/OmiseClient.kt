package com.oakstack.paymentsdk.omise

import com.oakstack.paymentsdk.Baht
import com.oakstack.paymentsdk.PaymentGateway
import com.oakstack.paymentsdk.PaymentMethod
import com.oakstack.paymentsdk.PaymentRefusedException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Credentials
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * The part of the API of Omise that is meant for apps: card tokens and payment sources, both with the
 * public key. Card data goes straight to `vault.omise.co` and never to the merchant's server.
 */
public class OmiseClient internal constructor(
    publicKey: String,
    private val vault: HttpUrl,
    private val api: HttpUrl,
) : PaymentGateway {
    public constructor(publicKey: String) :
        this(publicKey, "https://vault.omise.co/tokens".toHttpUrl(), "https://api.omise.co/sources".toHttpUrl())

    init {
        // The message must not repeat the key: it ends up in crash reports.
        require(!publicKey.startsWith("skey_")) { "this is a secret key; it belongs on the server and must be replaced now" }
        require(Regex("pkey_[0-9a-z_]+").matches(publicKey)) { "a public key starts with pkey_" }
    }

    /** With a test key Omise moves no money. */
    public val isTestMode: Boolean = publicKey.startsWith("pkey_test_")

    private val authorization = Credentials.basic(publicKey, "")

    // Not configurable from outside, so that no logging interceptor ever sees a card number.
    private val http = OkHttpClient.Builder()
        .callTimeout(30, TimeUnit.SECONDS)
        .followRedirects(false)
        .retryOnConnectionFailure(false)
        .build()

    override suspend fun credentialFor(method: PaymentMethod, amount: Baht): String {
        if (method is PaymentMethod.Card) return post(vault, method.form(), TOKEN_ID)
        val form = mutableMapOf("type" to method.id, "amount" to amount.satang.toString(), "currency" to "THB")
        if (method is PaymentMethod.TrueMoneyWallet) form["phone_number"] = method.phoneNumber
        return post(api, form, SOURCE_ID)
    }

    private suspend fun post(url: HttpUrl, form: Map<String, String>, expectedId: Regex): String {
        val body = FormBody.Builder().apply { form.forEach { (name, value) -> add(name, value) } }.build()
        val request = Request.Builder().url(url).post(body)
            .header("Authorization", authorization)
            .header("Omise-Version", "2019-05-29")
            .build()
        val (status, text) = http.newCall(request).await()
        val json = try {
            JSONObject(text)
        } catch (_: JSONException) {
            throw IOException("Omise answered with HTTP $status and no JSON")
        }
        if (status in 400..499 && status != 429 && json.optString("object") == "error") {
            throw PaymentRefusedException(json.optString("code"), json.optString("message"))
        }
        val id = json.optString("id")
        if (status != 200 || !expectedId.matches(id)) throw IOException("Omise answered with HTTP $status")
        return id
    }

    private suspend fun Call.await(): Pair<Int, String> = suspendCancellableCoroutine { waiting ->
        waiting.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = waiting.resumeWithException(e)

            override fun onResponse(call: Call, response: Response) {
                try {
                    waiting.resume(response.use { it.code to it.peekBody(MAX_ANSWER).string() })
                } catch (e: IOException) {
                    waiting.resumeWithException(e)
                }
            }
        })
    }

    private companion object {
        const val MAX_ANSWER = 256L * 1024
        val TOKEN_ID = Regex("tokn_(test_)?[0-9a-z]+")
        val SOURCE_ID = Regex("src_(test_)?[0-9a-z]+")
    }
}
