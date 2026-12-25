package com.oakstack.paymentsdk

import android.content.Intent
import android.net.Uri
import java.time.Instant

public data class Payment(
    /** Your order number. One reference is one payment, however often the customer taps "Pay". */
    val reference: String,
    val amount: Baht,
    val method: String,
    val status: PaymentStatus,
    val chargeId: String? = null,
    val qr: PaymentQr? = null,
    val authorizeUrl: String? = null,
    val failure: String? = null,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    /** Opens the page where the customer confirms (TrueMoney, 3-D Secure). Null if there is none. */
    public fun authorizationIntent(): Intent? =
        authorizeUrl?.let { Intent(Intent.ACTION_VIEW, Uri.parse(it)).addCategory(Intent.CATEGORY_BROWSABLE) }
}

public enum class PaymentStatus(public val isFinal: Boolean) {
    /** Written down, and perhaps sent. After a lost answer nobody but the server knows if a charge exists. */
    Started(false),

    /** The charge exists and waits for the customer. */
    Pending(false),
    Successful(true),
    Failed(true),
    Expired(true),
    Reversed(true),
}

public sealed interface PaymentQr {
    /** Text to draw with `QrBitmap`. */
    public data class Payload(val text: String) : PaymentQr

    /** A picture at Omise, `source.scannable_code.image.download_uri` of the charge. */
    public data class Image(val url: String) : PaymentQr
}

/**
 * Your own server. It holds the secret key of Omise; an app cannot keep one, because everybody who has
 * the APK can read it.
 *
 * Throw [PaymentRefusedException] for a definite no and `IOException` when the outcome is not known.
 */
public interface MerchantServer {
    /**
     * Creates the charge at Omise. **For a reference it has seen before it must return the existing
     * charge**: the app asks again when an answer got lost, and that must not take the money twice.
     */
    public suspend fun createCharge(request: ChargeRequest): Charge

    /** The charge of this reference as Omise reports it now, or null if there is none. */
    public suspend fun findCharge(reference: String): Charge?
}

public data class ChargeRequest(
    val reference: String,
    val amount: Baht,
    /** The `tokn_…` of a card or the `src_…` of another method. Can be used once. */
    val credential: String,
)

public data class Charge(
    val id: String,
    val amount: Baht,
    val status: PaymentStatus,
    val qr: PaymentQr? = null,
    val authorizeUrl: String? = null,
    val failure: String? = null,
)

/** Turns a [PaymentMethod] into something the server can charge. */
public interface PaymentGateway {
    public suspend fun credentialFor(method: PaymentMethod, amount: Baht): String
}

/** Definitely not paid, for example because of a wrong card number. */
public class PaymentRefusedException(public val code: String, message: String) : Exception(message)

/** The server answered with something that must not be shown to the customer as this payment. */
public class UntrustedChargeException(message: String) : Exception(message)
