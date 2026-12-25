# android-payment-sdk

PromptPay QR codes, TrueMoney and cards (through Omise) for Android apps in Thailand.

> **A demonstration, not a product.** The requests to Omise follow its public documentation and are
> tested against a local server that plays Omise. They have never been sent to the real service, and no
> real money has moved through this code. It has had no security audit.

There are two halves, and they answer different questions.

## 1. A PromptPay code for your own number

Needs no account and no network. The payer's bank app reads receiver and amount from the picture.

```kotlin
val target = PromptPayTarget.phone("081-234-5678")      // or nationalId(…), eWallet(…), Biller(…)
val payload = PromptPay.encode(target, Baht.parse("199.50"))
imageView.setImageBitmap(QrBitmap.render(payload, sizePx = 600))
```

**The code cannot tell you whether somebody paid.** Only the receiving bank knows that.

`PromptPay.decode(text)` reads a scanned code. It checks the CRC, the currency, the check digit of
national IDs, and refuses codes that name two receivers.

## 2. A payment that reports its result

```kotlin
val payments = Payments(context, OmiseClient("pkey_test_…"), myServer)

val payment = payments.start("order-1041", Baht.parse("199.50")!!, PaymentMethod.PromptPay)
payments.watch(payment.reference).collect { show(it) }   // Pending … Successful, Failed, Expired, Reversed
```

`PaymentMethod` is `PromptPay`, `TrueMoneyWallet(phone)`, `TrueMoneyApp` or `Card(…)`. For TrueMoney and
3-D Secure, `payment.authorizationIntent()` opens the page where the customer confirms.

```
app ── card / method ──> Omise (public key)      gives a token or a source, used once
app ── reference, token ──> your server ──> Omise (secret key)      creates the charge
app <── status of the reference ── your server
```

You write the server part and implement the two functions of
[`MerchantServer`](sdk/src/main/kotlin/com/oakstack/paymentsdk/Payment.kt). It exists because an app
cannot keep a secret key; `OmiseClient` refuses one. **For a reference it already knows, the server must
return the existing charge.**

What the SDK takes care of:

- **Nobody pays twice.** A payment is written to SQLite before anything is sent. Ten taps on "Pay" or a
  new try after a lost answer lead to one charge. Keep one `Payments` per process, and use a new reference
  for a new attempt after `Failed` or `Expired`.
- **No answer is not a failure.** Without network the payment stays open. After the app was killed,
  `payments.unfinished()` lists what still has to be watched.
- **A decision is final.** A late "pending" does not overwrite "successful".
- **A wrong charge is not shown.** Another amount, or a link that is not `https`, is an error.
- **Card data goes to `vault.omise.co` and nowhere else.** It is not stored, has no getter, is hidden in
  `toString()`, and does not follow a redirect.
- Money is counted in satang. `Baht` cannot be made from a `Double`.

## Try it

Needs JDK 17 or newer, the Android SDK with platform 36 (`ANDROID_HOME` set) and an emulator or phone
with Android 8 or newer.

```bash
./gradlew :sample:installDebug
adb shell am start -n com.oakstack.paymentsdk.sample/.SampleActivity
```

The sample uses `Payments.sandbox(context)`: Omise and the server are played by the phone. The amount
decides what happens. Ending in `.01` the payment fails, `.02` expires, `.03` loses the answer once so
that you can press "Pay" again; everything else is paid after five seconds. The lower half of the screen
draws a **real** PromptPay code for the number you type.

<img src="docs/sample.png" width="280" alt="Sample app: a sandbox payment waits for the customer">

## Tests

```bash
./gradlew build
```

The PromptPay texts are compared with the output of the JavaScript package
[promptpay-qr](https://www.npmjs.com/package/promptpay-qr), the pictures are read back with a QR
decoder. Polling runs on virtual time with Android's real SQLite (Robolectric). The sample was used on an
emulator with Android 17. The codes have not been scanned with a bank app.

## Limits

- No webhooks: they belong to your server, and are better than polling there.
- No refunds, no saved cards, no currency besides baht.
- The amounts per method (20 baht up to 50,000, 100,000 or 150,000) are those in the documentation of
  Omise in December 2026.
- No certificate pinning; the app trusts the certificate authorities of Android.
- Not published to a repository: copy `sdk` into your project or build it with `./gradlew :sdk:assemble`.

## License

MIT, see [LICENSE](LICENSE). Not connected to Omise, TrueMoney or the Bank of Thailand.
