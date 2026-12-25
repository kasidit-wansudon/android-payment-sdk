package com.oakstack.paymentsdk.promptpay

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

public object QrBitmap {
    /**
     * Black on white in light and dark theme, because many bank apps cannot read an inverted code. The
     * white margin of four modules belongs to the code; without it scanners do not find the corners.
     */
    public fun render(text: String, sizePx: Int): Bitmap {
        require(sizePx in 100..2000) { "sizePx must be between 100 and 2000" }
        val hints = mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to 4)
        val code = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
        val pixels = IntArray(code.width * code.height) { i ->
            if (code[i % code.width, i / code.width]) Color.BLACK else Color.WHITE
        }
        return Bitmap.createBitmap(pixels, code.width, code.height, Bitmap.Config.ARGB_8888)
    }
}
