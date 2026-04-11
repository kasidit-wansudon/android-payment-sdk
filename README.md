# android-payment-sdk

Android payment SDK wrapper supporting multiple Thai and international payment methods: PromptPay QR, TrueMoney Wallet, and Omise gateway.

## Features
- PromptPay QR code generation and display
- TrueMoney Wallet deep link integration
- Omise credit/debit card tokenization
- Payment status polling
- Transaction history
- Webhook receiver (server-side)
- Sandbox mode for testing

## Tech Stack
- Kotlin 1.9+
- Android API 26+
- Retrofit 2.11
- OkHttp 4.12
- Omise Android SDK
- QRCode generator (zxing)
- Coroutines + Flow

## Database Schema

```sql
CREATE TABLE transactions (
  id             INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
  reference_no   TEXT NOT NULL UNIQUE,
  amount         REAL NOT NULL,
  currency       TEXT NOT NULL DEFAULT 'THB',
  method         TEXT NOT NULL,
  status         TEXT NOT NULL DEFAULT 'pending',
  gateway_ref    TEXT,
  qr_data        TEXT,
  created_at     INTEGER NOT NULL,
  updated_at     INTEGER NOT NULL
);

CREATE TABLE payment_methods (
  id          INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
  user_id     TEXT NOT NULL,
  type        TEXT NOT NULL,
  masked_info TEXT,
  is_default  INTEGER DEFAULT 0,
  created_at  INTEGER NOT NULL
);
```

## API Reference

| Method | Endpoint | Description |
|--------|----------|-------------|
| POST | /api/v1/payments/create | Create payment intent |
| GET  | /api/v1/payments/:ref/status | Poll payment status |
| POST | /api/v1/payments/promptpay/qr | Generate PromptPay QR |
| POST | /api/v1/payments/omise/token | Tokenize card via Omise |
| GET  | /api/v1/payments/history | List transaction history |

## Quick Start
```bash
./init.sh
# Open in Android Studio
```
