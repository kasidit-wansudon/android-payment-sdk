package com.oakstack.paymentsdk.sample

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SampleTest {
    @get:Rule
    val screen = createAndroidComposeRule<SampleActivity>()

    private fun waitFor(text: String) =
        screen.waitUntil(20_000) { screen.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun `pay by PromptPay, see the code and then that it is paid`() {
        screen.onNodeWithText("Pay").performClick()
        waitFor("Waiting for 199.50")
        screen.onNodeWithContentDescription("QR code of this payment, sandbox").assertExists()
        waitFor("Paid 199.50")
        waitFor("promptpay   Successful")
    }

    @Test
    fun `a lost answer is explained and paying again works`() {
        screen.onNode(hasText("Amount in baht") and hasSetTextAction()).performTextReplacement("100.03")
        screen.onNodeWithText("Test card").performClick()
        screen.onNodeWithText("Pay").performClick()
        waitFor("will not be charged twice")
        screen.onNodeWithText("Pay").performClick()
        waitFor("Paid 100.03")

        screen.onNode(hasText("Amount in baht") and hasSetTextAction()).performTextReplacement("50.03")
        screen.onNodeWithText("Pay").performClick()
        waitFor("will not be charged twice")
        screen.onNodeWithText("Paid 100.03 ฿").assertDoesNotExist()
    }

    @Test
    fun `a lost payment is not made twice when another amount was tried in between`() {
        fun payWith(amount: String) {
            screen.onNode(hasText("Amount in baht") and hasSetTextAction()).performTextReplacement(amount)
            screen.onNodeWithText("Pay").performClick()
        }
        payWith("70.03")
        waitFor("will not be charged twice")
        payWith("5")
        waitFor("20 to")
        payWith("70.03")
        waitFor("Waiting for 70.03")
        screen.onAllNodes(hasText("70.03 ฿   promptpay", substring = true)).assertCountEquals(1)
    }

    @Test
    fun `the own code appears once the number is complete`() {
        val phone = screen.onNode(hasText("Mobile number") and hasSetTextAction())
        phone.performScrollTo().performTextInput("081234567")
        screen.onNodeWithText("Not a Thai mobile number yet").assertExists()
        phone.performTextInput("8")
        screen.onNodeWithContentDescription("PromptPay code for 0812345678").assertExists()
    }
}
