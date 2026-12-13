# FPP Zettle Terminal (Android)

An Android app that turns a phone or tablet into an always-ready payment point for a
**Zettle Card Reader 2** (or PayPal Reader). It uses the Zettle / PayPal POS Android SDK and
talks to the reader over Bluetooth.

- One text field sets the amount to charge (default £3.00).
- **Start taking payments** opens a card payment for that amount on the reader.
- When a payment finishes, the next one opens automatically:
  - approved: after 3 seconds (the payment count goes up)
  - declined or errored: after 5s, 10s, 20s, then every 30s while it keeps failing quickly
  - cancelled (on the phone or with the reader's ✕ button): after 10 seconds, which gives the
    operator time to tap **Stop** or change the amount. Typing in the amount field during the
    countdown pauses the loop.
- A payment that has been waiting for a card for **60 minutes** is closed and reopened, in case
  the reader has crashed or timed out without reporting it. After a forced restart the app asks
  Zettle whether that payment went through anyway, so a card tapped at the last moment is still
  counted.
- The screen stays on, and if the app restarts while the loop was running, it starts again by itself.
- Status changes and approved payments can be sent to an MQTT broker (see below).

The timings are constants at the bottom of `MainActivity.kt`.

## What you need

1. **A Zettle Client ID.** In the [Zettle Developer Portal](https://developer.zettle.com/)
   create an app of type **Android SDK**. Give it a redirect URL, such as `fppzettle://login`,
   and note the Client ID.
2. **A GitHub personal access token** with the `read:packages` scope. The SDK is published on
   GitHub Packages (`maven.pkg.github.com/iZettle/sdk-android`), which needs a token even
   though the SDK is public.
3. Android Studio (or JDK 17+ and the Android SDK with platform 36).

## Build

```sh
cd android
cp local.properties.example local.properties
# edit local.properties: zettle.githubToken, zettle.clientId, zettle.redirectScheme/Host
./gradlew assembleDebug
./gradlew installDebug   # with the phone connected over USB
```

The settings can also be passed as `-Pzettle.clientId=...` or as the environment variables
`ZETTLE_GITHUB_TOKEN`, `ZETTLE_CLIENT_ID`, `ZETTLE_REDIRECT_SCHEME`, `ZETTLE_REDIRECT_HOST`,
`ZETTLE_DEV_MODE`. Keep `local.properties` out of git (it is already ignored).

`zettle.devMode=true` turns on the SDK's developer mode for testing. Don't ship a build with
it turned on.

## First run

1. Tap **Log in to Zettle** and sign in to your Zettle account.
2. Open the menu, then **Card reader settings**, and pair the Card Reader 2. The SDK asks for
   the Bluetooth and location permissions it needs.
3. Optionally set up MQTT (menu, then **MQTT settings**).
4. Check the amount (default `3.00`, in your Zettle account's currency) and tap
   **Start taking payments**.

To stop, cancel the payment on the phone and tap **Stop** within 10 seconds.

## MQTT

Open the menu, then **MQTT settings**. Enter the broker host, port, TLS on or off, an optional
username and password, a client ID and a topic prefix, then tap **Save and connect**. The
settings are saved on the phone in the app's private storage. The password is stored there as
plain text. The connection state is shown on that screen and on the main screen.

The app reconnects by itself if the broker goes away. Payment events that happen while it is
disconnected are queued (up to 100) and sent once it reconnects.

### `<prefix>/status` (retained, QoS 1)

Published whenever anything in it changes. Example:

```json
{
  "state": "idle",
  "detail": "Waiting for a card: 3.00",
  "loop": "payment_open",
  "amount": 300,
  "amountFormatted": "3.00",
  "currency": "GBP",
  "bluetoothEnabled": true,
  "readerConnected": true,
  "readerName": "…",
  "sdkScreen": "PaymentActivity",
  "paymentsTaken": 12,
  "timestamp": "2026-12-13T18:29:30.142Z"
}
```

| `state` | Meaning |
| --- | --- |
| `idle` | A payment is open on the reader, waiting for a card |
| `processing` | A card is being processed (best effort, see below) |
| `starting` | Between payments; the next one opens within a few seconds |
| `reader_disconnected` | The reader's Bluetooth link dropped |
| `bluetooth_off` | Bluetooth is turned off on the phone |
| `stopped` | The operator stopped taking payments |
| `logged_out` | Not logged in to Zettle |
| `not_configured` | The app was built without a Zettle client ID |
| `offline` | The app is not connected: it was closed, crashed or lost its network (sent as the MQTT last will) |

When the loop is running, `bluetooth_off` and `reader_disconnected` take priority over the
normal states. `readerConnected` and `bluetoothEnabled` are `null` when unknown.

### `<prefix>/payment` (QoS 1, not retained)

One message per approved payment:

```json
{
  "event": "payment",
  "amount": 300,
  "amountFormatted": "3.00",
  "currency": "GBP",
  "reference": "6f1c…",
  "transactionId": "…",
  "referenceNumber": "…",
  "cardType": "…",
  "entryMode": "…",
  "gratuityAmount": null,
  "source": "payment",
  "paymentsTaken": 12,
  "timestamp": "2026-12-13T18:29:30.142Z"
}
```

`amount` is in pence. `source` is `recovered` for a payment that went through just as the
60-minute restart closed its screen. `currency` is a fixed setting (`Amounts.CURRENCY_CODE`,
default `GBP`), because the SDK does not report it.

### How the status is worked out, and what is guessed

- **Payment loop states** (`idle`, `starting`, `stopped`, …) come straight from the app and
  are reliable.
- **Bluetooth off** comes from Android and is reliable.
- **Reader disconnected**: the Zettle SDK does not report the reader's connection, so the app
  watches Android's Bluetooth connect and disconnect events for a device whose name contains
  "Zettle" or "PayPal", and then remembers that device. On Android 12 and later this needs the
  "Nearby devices" permission, which the app asks for at start-up. Without it, the reader link
  is reported as unknown.
- **Processing**: the SDK runs its own payment screens and does not say what stage they are at.
  The app reports the name of the SDK screen currently showing (`sdkScreen`). It calls it
  `processing` when that name looks like card processing (contains "process", "authoris",
  "pin", "approv" or "verif"). Check which `sdkScreen` values appear during a real payment;
  the pattern is in `SdkScreenTracker.kt` and can be tuned to match.

## How the 60-minute restart works

The SDK's payment screen is an activity, and the SDK has no "cancel payment" call. So the app
opens it with `startActivityForResult(…, REQUEST_PAYMENT)`. A watchdog checks every 15 seconds,
and after 60 minutes it calls `finishActivity(REQUEST_PAYMENT)`. If the screen does not close,
the watchdog brings the app's own screen back to the top, which finishes everything above it.
Either way, a fresh payment is opened straight after.

## Status and limitations

- This is a first version. It has not yet been built against the SDK or tried on a real reader:
  that needs the GitHub token, the Client ID and the hardware. The MQTT publisher has been run
  against a real broker: it retries until connected, queues events while disconnected, sends
  the retained status, and the `offline` last will fires.
- SDK version 2.66.3 and the API calls come from the official example app in
  [iZettle/sdk-android](https://github.com/iZettle/sdk-android). Check the
  [SDK docs](https://developer.zettle.com/docs/payment-integrations/android-sdk) for anything
  newer.
- If a customer is part-way through a payment at the exact moment the 60-minute restart fires,
  that payment is interrupted. The app then checks whether it completed.
- Tipping and instalments are turned off.
