package com.oakstack.paymentsdk.sample

import android.content.ActivityNotFoundException
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.oakstack.paymentsdk.Baht
import com.oakstack.paymentsdk.Payment
import com.oakstack.paymentsdk.PaymentQr
import com.oakstack.paymentsdk.PaymentStatus
import com.oakstack.paymentsdk.promptpay.PromptPay
import com.oakstack.paymentsdk.promptpay.PromptPayTarget
import com.oakstack.paymentsdk.promptpay.QrBitmap

private val COLORS = lightColorScheme(
    primary = Color(0xFF0B3D59),
    secondaryContainer = Color(0xFFCFE5F2),
    surfaceContainerHighest = Color(0xFFE6EEF3),
)

class SampleActivity : ComponentActivity() {
    private val checkout by viewModels<Checkout>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(COLORS) {
                Column(
                    Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text("Payment sandbox", style = MaterialTheme.typography.headlineSmall)
                    Text("No money moves. An amount ending in .01 fails, .02 expires, .03 loses the answer.")
                    val state by checkout.state.collectAsState()
                    PayForm(state, checkout::pay)
                    state.current?.let { CurrentPayment(it) }
                    HorizontalDivider()
                    OwnQr()
                    HorizontalDivider()
                    Text("History", style = MaterialTheme.typography.titleMedium)
                    state.history.forEach { Text("${it.reference}   ${it.amount} ฿   ${it.method}   ${it.status}") }
                }
            }
        }
    }
}

@Composable
private fun PayForm(state: CheckoutState, pay: (String, SampleMethod) -> Unit) {
    var amount by rememberSaveable { mutableStateOf("199.50") }
    var method by rememberSaveable { mutableStateOf(SampleMethod.PromptPay) }
    AmountField("Amount in baht", amount) { amount = it }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SampleMethod.entries.forEach { choice ->
            FilterChip(selected = method == choice, onClick = { method = choice }, label = { Text(choice.label) })
        }
    }
    Button(onClick = { pay(amount, method) }, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
        Text(if (state.busy) "Sending…" else "Pay")
    }
    state.error?.let {
        Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun CurrentPayment(payment: Payment) = Card(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val status = when (payment.status) {
            PaymentStatus.Started, PaymentStatus.Pending -> "Waiting for ${payment.amount} ฿"
            PaymentStatus.Successful -> "Paid ${payment.amount} ฿"
            PaymentStatus.Failed -> "Failed: ${payment.failure}"
            PaymentStatus.Expired -> "Expired, nothing was paid"
            PaymentStatus.Reversed -> "Reversed"
        }
        Text(status, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.titleLarge)
        if (payment.status == PaymentStatus.Pending) {
            (payment.qr as? PaymentQr.Payload)?.let { Qr(it.text, "QR code of this payment, sandbox") }
            val context = LocalContext.current
            payment.authorizationIntent()?.let { intent ->
                TextButton(onClick = {
                    try {
                        context.startActivity(intent)
                    } catch (_: ActivityNotFoundException) {
                    }
                }) { Text("Confirm in the browser") }
            }
        }
    }
}

/** The other half of the SDK: a real code for a real account. Nothing tells the app when it is paid. */
@Composable
private fun OwnQr() {
    var phone by rememberSaveable { mutableStateOf("") }
    var amount by rememberSaveable { mutableStateOf("") }
    Text("Your own PromptPay code", style = MaterialTheme.typography.titleMedium)
    Text("This one is real: whoever scans it pays this number.")
    OutlinedTextField(
        value = phone,
        onValueChange = { phone = it },
        label = { Text("Mobile number") },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    AmountField("Amount, or empty", amount) { amount = it }
    val target = remember(phone) { runCatching { PromptPayTarget.phone(phone) }.getOrNull() }
    val baht = Baht.parse(amount)
    when {
        phone.isBlank() -> Unit
        target == null -> Text("Not a Thai mobile number yet")
        amount.isNotBlank() && baht == null -> Text("Not an amount yet")
        else -> Qr(PromptPay.encode(target, baht), "PromptPay code for $phone")
    }
}

@Composable
private fun AmountField(label: String, value: String, onChange: (String) -> Unit) = OutlinedTextField(
    value = value,
    onValueChange = onChange,
    label = { Text(label) },
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
    singleLine = true,
    modifier = Modifier.fillMaxWidth(),
)

@Composable
private fun Qr(text: String, description: String) {
    val picture = remember(text) { QrBitmap.render(text, 600).asImageBitmap() }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Image(picture, description, Modifier.size(240.dp), filterQuality = FilterQuality.Medium)
    }
}
