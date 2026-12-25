package com.oakstack.paymentsdk

import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.oakstack.paymentsdk.promptpay.InvalidPromptPayException
import com.oakstack.paymentsdk.promptpay.PromptPay
import com.oakstack.paymentsdk.promptpay.PromptPayRequest
import com.oakstack.paymentsdk.promptpay.PromptPayTarget
import com.oakstack.paymentsdk.promptpay.QrBitmap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PromptPayTest {
    private val phone = PromptPayTarget.phone("080-123-4567")

    /** Expected texts come from the JavaScript package promptpay-qr 0.5.0, not from this code. */
    @Test
    fun `the text is the one other generators make`() {
        assertEquals(
            "00020101021129370016A000000677010111011300668012345675802TH530376463046197",
            PromptPay.encode(phone),
        )
        assertEquals(
            "00020101021229370016A000000677010111011300668012345675802TH530376454044.22630444FE",
            PromptPay.encode(phone, Baht.parse("4.22")),
        )
        assertEquals(
            "00020101021229370016A000000677010111021312345678901215802TH53037645409150000.0063041C7D",
            PromptPay.encode(PromptPayTarget.nationalId("1234567890121"), Baht.parse("150000")),
        )
        assertEquals(
            "00020101021229390016A00000067701011103150049990002885055802TH53037645406100.256304369A",
            PromptPay.encode(PromptPayTarget.eWallet("004999000288505"), Baht.parse("100.25")),
        )
    }

    @Test
    fun `the checksum is the published test value of CRC-16 CCITT-FALSE`() {
        assertEquals("29B1", PromptPay.checksum("123456789"))
    }

    @Test
    fun `phone numbers are understood however they are written`() {
        for (written in listOf("0801234567", "+66 80 123 4567", "+660801234567", "(080) 123-4567")) {
            assertEquals(phone, PromptPayTarget.phone(written))
        }
        for (wrong in listOf("", "080123456", "08012345678", "0212345678", "+85580123456", "08012345๖7")) {
            assertThrows(IllegalArgumentException::class.java) { PromptPayTarget.phone(wrong) }
        }
    }

    @Test
    fun `a typing error in a national ID is found`() {
        PromptPayTarget.nationalId("1-2345-67890-12-1")
        val typos = listOf(
            "1234567890122" to "last digit",
            "2134567890121" to "first two swapped",
            "1234567809121" to "swapped in the middle",
            "1234567890021" to "one digit wrong",
            "123456789012" to "too short",
        )
        for ((typo, what) in typos) {
            assertThrows(what, IllegalArgumentException::class.java) { PromptPayTarget.nationalId(typo) }
        }
    }

    @Test
    fun `what was written can be read`() {
        val requests = listOf(
            PromptPayRequest(phone, null),
            PromptPayRequest(phone, Baht.ofSatang(1)),
            PromptPayRequest(PromptPayTarget.nationalId("1234567890121"), Baht.parse("150,000")),
            PromptPayRequest(PromptPayTarget.eWallet("004999000288505"), Baht.parse("100.25")),
            PromptPayRequest(PromptPayTarget.Biller("099400016550100", "123456789012", "REF2"), Baht.parse("300")),
            PromptPayRequest(PromptPayTarget.Biller("099400016550100", "A"), null),
        )
        for (request in requests) assertEquals(request, PromptPay.decode(PromptPay.encode(request)))
    }

    @Test
    fun `a code with any changed character is refused`() {
        val payload = PromptPay.encode(phone, Baht.parse("100.00"))
        for (i in payload.indices) {
            val changed = payload.replaceRange(i, i + 1, if (payload[i] == '9') "8" else "9")
            assertThrows("position $i", InvalidPromptPayException::class.java) { PromptPay.decode(changed) }
        }
        for (length in payload.indices) {
            assertThrows(InvalidPromptPayException::class.java) { PromptPay.decode(payload.take(length)) }
        }
    }

    @Test
    fun `codes with a valid checksum but the wrong meaning are refused`() {
        fun sealed(body: String) = "${body}6304".let { it + PromptPay.checksum(it) }
        val receiver = "29370016A00000067701011101130066801234567"
        PromptPay.decode(sealed("000201010211${receiver}5802TH5303764"))
        val wrong = mapOf(
            "US dollar" to "000201010211${receiver}5802TH5303840",
            "two receivers" to "000201010211$receiver${receiver}5802TH5303764",
            "a person and a biller" to "000201010211${receiver}30450016A000000677010112011509940001655010002021A5802TH5303764",
            "a phone and a national ID" to
                "00020101021129540016A000000677010111011300668012345670213123456789012" + "15802TH5303764",
            "another scheme" to "00020101021129370016A00000000000000001130066801234567" + "5802TH5303764",
            "length beyond the end" to "000201010211${receiver}5802TH53037645499100.00",
            "negative amount" to "000201010211${receiver}5802TH53037645405-1.00",
            "receiver abroad" to "00020101021129370016A000000677010111011300658012345675802TH5303764",
        )
        for ((name, body) in wrong) {
            assertThrows(name, InvalidPromptPayException::class.java) { PromptPay.decode(sealed(body)) }
        }
        assertThrows(InvalidPromptPayException::class.java) { PromptPay.decode("https://example.com") }
    }

    @Test
    fun `the picture can be scanned`() {
        val payload = PromptPay.encode(phone, Baht.parse("4.22"))
        val picture = QrBitmap.render(payload, 480)
        val pixels = IntArray(480 * 480).also { picture.getPixels(it, 0, 480, 0, 0, 480, 480) }
        val scanned = MultiFormatReader().decode(
            BinaryBitmap(HybridBinarizer(RGBLuminanceSource(480, 480, pixels))),
            mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE)),
        )
        assertEquals(payload, scanned.text)

        // The corner square is 7 modules wide, the white margin has to have 4.
        fun black(x: Int, y: Int) = pixels[y * 480 + x] == Color.BLACK
        val margin = (0 until 480).first { black(it, it) }
        val corner = (margin until 480).takeWhile { black(it, margin) }.size
        assertTrue("$margin pixels beside $corner", margin >= corner * 4 / 7)
    }

    @Test
    fun `amounts are exact and never guessed`() {
        assertEquals(19950L, Baht.parse("199.5")?.satang)
        assertEquals("1234.05", Baht.parse(" 1,234.05 ").toString())
        assertEquals("0.07", Baht.ofSatang(7).toString())
        for (wrong in listOf("", "0", "0.00", "-5", "1.005", "1,23", "12,34.00", "1.", ".5", "1e3", "๑๐", "99999999999999")) {
            assertNull(wrong, Baht.parse(wrong))
        }
    }
}
