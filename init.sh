#!/bin/bash
# init.sh — Scaffold Android Payment SDK project
set -e
echo "Scaffolding android-payment-sdk..."
mkdir -p app/src/main/java/com/oakstack/paymentsdk/payment/promptpay
mkdir -p app/src/main/java/com/oakstack/paymentsdk/payment/truemoney
mkdir -p app/src/main/java/com/oakstack/paymentsdk/payment/omise
mkdir -p app/src/main/java/com/oakstack/paymentsdk/data/local
mkdir -p app/src/main/java/com/oakstack/paymentsdk/data/remote
mkdir -p app/src/main/java/com/oakstack/paymentsdk/di
mkdir -p app/src/test/java/com/oakstack/paymentsdk

cat > settings.gradle.kts << 'EOF'
rootProject.name = "android-payment-sdk"
include(":app")
EOF

cat > .gitignore << 'EOF'
.gradle/
build/
local.properties
*.iml
.idea/
*.apk
google-services.json
.env
EOF

echo "✅ android-payment-sdk scaffold complete!"
echo "Next: Open in Android Studio, add your Omise API keys in local.properties"
