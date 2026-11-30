# OnConsent Android SDK

Approve or decline AI agent actions from your app, signed on the device with fingerprint or face unlock.

Requires Android 8.0 (API 26) or later. Kotlin.

## Use

See `examples/ApprovalsActivity.kt` for a complete approvals screen, and https://onconsent.com/developers/ for the full guide and install steps.

## Tests

`gradle :onconsent:testDebugUnitTest` runs the signing vectors, which check that the phone builds and signs exactly what the OnConsent gateway verifies. They also run on every push through GitHub Actions.
