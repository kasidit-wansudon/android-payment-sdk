package com.oakstack.paymentsdk

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.time.Instant

/** The table of payments. Card and phone numbers never get here, only the kind of method. */
internal class PaymentHistory(context: Context, name: String?) : SQLiteOpenHelper(context.applicationContext, name, null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE transactions (
              id           INTEGER PRIMARY KEY AUTOINCREMENT,
              reference_no TEXT NOT NULL UNIQUE,
              amount       INTEGER NOT NULL CHECK (amount > 0), -- satang
              method       TEXT NOT NULL,
              status       TEXT NOT NULL,
              gateway_ref  TEXT,
              qr_data      TEXT,
              authorize_url TEXT,
              failure      TEXT,
              created_at   INTEGER NOT NULL,
              updated_at   INTEGER NOT NULL
            )
            """.trimIndent(),
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    /** Writes a new payment, or returns the one that has this reference already. */
    fun begin(payment: Payment): Payment {
        val values = ContentValues().apply {
            put("reference_no", payment.reference)
            put("amount", payment.amount.satang)
            put("method", payment.method)
            put("status", payment.status.key())
            put("created_at", payment.createdAt.toEpochMilli())
            put("updated_at", payment.updatedAt.toEpochMilli())
        }
        writableDatabase.insertWithOnConflict("transactions", null, values, SQLiteDatabase.CONFLICT_IGNORE)
        return checkNotNull(find(payment.reference))
    }

    /** Without a charge the customer may still choose another method. */
    fun changeMethod(reference: String, method: String) {
        val values = ContentValues().apply { put("method", method) }
        writableDatabase.update("transactions", values, "reference_no = ? AND status = 'started'", arrayOf(reference))
    }

    /** A decision is final: an answer that was under way for longer cannot turn "paid" back into "pending". */
    fun update(reference: String, charge: Charge, now: Instant): Payment {
        val before = checkNotNull(find(reference))
        val after = before.copy(
            status = charge.status,
            chargeId = charge.id,
            qr = charge.qr ?: before.qr,
            authorizeUrl = charge.authorizeUrl ?: before.authorizeUrl,
            failure = charge.failure,
        )
        if (after == before) return before
        val values = ContentValues().apply {
            put("status", after.status.key())
            put("gateway_ref", after.chargeId)
            put("qr_data", after.qr.toColumn())
            put("authorize_url", after.authorizeUrl)
            put("failure", after.failure)
            put("updated_at", now.toEpochMilli())
        }
        writableDatabase.update("transactions", values, "reference_no = ? AND $OPEN", arrayOf(reference))
        return checkNotNull(find(reference))
    }

    fun find(reference: String): Payment? = query("WHERE reference_no = ?", reference).firstOrNull()

    fun unfinished(): List<Payment> = query("WHERE $OPEN ORDER BY id")

    fun page(limit: Int, after: String?): List<Payment> {
        require(limit in 1..500) { "limit must be between 1 and 500" }
        // The id, not the time: two payments can have the same millisecond, and clocks are set back.
        return if (after == null) {
            query("ORDER BY id DESC LIMIT $limit")
        } else {
            query("WHERE id < (SELECT id FROM transactions WHERE reference_no = ?) ORDER BY id DESC LIMIT $limit", after)
        }
    }

    private fun query(tail: String, vararg args: String): List<Payment> =
        readableDatabase.rawQuery("SELECT * FROM transactions $tail", args).use { rows ->
            generateSequence { if (rows.moveToNext()) rows.toPayment() else null }.toList()
        }

    private fun Cursor.toPayment() = Payment(
        reference = text("reference_no")!!,
        amount = Baht.ofSatang(getLong(getColumnIndexOrThrow("amount"))),
        method = text("method")!!,
        status = PaymentStatus.entries.first { it.key() == text("status") },
        chargeId = text("gateway_ref"),
        qr = text("qr_data")?.let { if (it.startsWith("https://")) PaymentQr.Image(it) else PaymentQr.Payload(it) },
        authorizeUrl = text("authorize_url"),
        failure = text("failure"),
        createdAt = Instant.ofEpochMilli(getLong(getColumnIndexOrThrow("created_at"))),
        updatedAt = Instant.ofEpochMilli(getLong(getColumnIndexOrThrow("updated_at"))),
    )

    private fun Cursor.text(column: String): String? = getString(getColumnIndexOrThrow(column))

    private fun PaymentQr?.toColumn(): String? = when (this) {
        is PaymentQr.Payload -> text
        is PaymentQr.Image -> url
        null -> null
    }

    private companion object {
        const val OPEN = "status IN ('started', 'pending')"

        /** Written out, because R8 may rename the constants. */
        fun PaymentStatus.key() = when (this) {
            PaymentStatus.Started -> "started"
            PaymentStatus.Pending -> "pending"
            PaymentStatus.Successful -> "successful"
            PaymentStatus.Failed -> "failed"
            PaymentStatus.Expired -> "expired"
            PaymentStatus.Reversed -> "reversed"
        }
    }
}
