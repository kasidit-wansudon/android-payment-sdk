package com.oakstack.paymentsdk.sample

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.oakstack.paymentsdk.Baht
import com.oakstack.paymentsdk.Payment
import com.oakstack.paymentsdk.PaymentMethod
import com.oakstack.paymentsdk.PaymentRefusedException
import com.oakstack.paymentsdk.Payments
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException
import java.time.YearMonth
import java.util.UUID

data class CheckoutState(
    val current: Payment? = null,
    val history: List<Payment> = emptyList(),
    val busy: Boolean = false,
    val error: String? = null,
)

class Checkout(app: Application) : AndroidViewModel(app) {
    // With an account at Omise: Payments(app, OmiseClient("pkey_test_…"), YourServer())
    private val payments = Payments.sandbox(app)
    private val _state = MutableStateFlow(CheckoutState())
    private var watching: Job? = null

    /**
     * Another amount is another order here. An order keeps its reference until its charge exists, so that
     * trying again cannot pay twice, whatever was typed in between.
     */
    private val references = HashMap<Baht, String>()

    val state: StateFlow<CheckoutState> = _state.asStateFlow()

    init {
        // A real app also calls payments.unfinished() here and watches what it finds. The sandbox lives in
        // memory and has forgotten its charges after a restart, so there is nothing to wait for.
        viewModelScope.launch { refresh() }
    }

    fun pay(amount: String, method: SampleMethod) {
        val baht = Baht.parse(amount)
        if (baht == null) {
            _state.update { it.copy(error = "Enter an amount like 199.50") }
            return
        }
        watching?.cancel()
        _state.update { it.copy(current = null, busy = true, error = null) }
        val reference = references.getOrPut(baht) { "demo-" + UUID.randomUUID().toString().take(8) }
        viewModelScope.launch {
            val error = try {
                follow(payments.start(reference, baht, method.payment))
                references -= baht
                null
            } catch (e: PaymentRefusedException) {
                "Refused: ${e.message}"
            } catch (_: IOException) {
                "The answer got lost. Press Pay again; it will not be charged twice."
            } catch (e: IllegalArgumentException) {
                e.message
            }
            _state.update { it.copy(busy = false, error = error) }
            refresh()
        }
    }

    private fun follow(payment: Payment) {
        watching = viewModelScope.launch {
            payments.watch(payment.reference).collect { latest ->
                _state.update { it.copy(current = latest) }
                refresh()
            }
        }
    }

    private suspend fun refresh() {
        val latest = payments.history(limit = 20)
        _state.update { it.copy(history = latest) }
    }
}

enum class SampleMethod(val label: String) {
    PromptPay("PromptPay"),
    TrueMoney("TrueMoney"),
    TestCard("Test card");

    val payment: PaymentMethod
        get() = when (this) {
            PromptPay -> PaymentMethod.PromptPay
            TrueMoney -> PaymentMethod.TrueMoneyWallet("0812345678")
            TestCard -> PaymentMethod.Card("4242424242424242", "Test", YearMonth.now().plusYears(1), "123")
        }
}
