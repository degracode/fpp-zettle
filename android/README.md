# FPP Zettle Terminal (Android)

An Android app that turns a phone or tablet into an always-ready payment point for a
**Zettle Card Reader 2** (or PayPal Reader). It uses the Zettle / PayPal POS Android SDK and
talks to the reader over Bluetooth.

- One text field sets the amount to charge.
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
3. Enter the amount (for example `5.00`, in your Zettle account's currency) and tap
   **Start taking payments**.

To stop, cancel the payment on the phone and tap **Stop** within 10 seconds.

## How the 60-minute restart works

The SDK's payment screen is an activity, and the SDK has no "cancel payment" call. So the app
opens it with `startActivityForResult(…, REQUEST_PAYMENT)`. A watchdog checks every 15 seconds,
and after 60 minutes it calls `finishActivity(REQUEST_PAYMENT)`. If the screen does not close,
the watchdog brings the app's own screen back to the top, which finishes everything above it.
Either way, a fresh payment is opened straight after.

## Status and limitations

- This is a first version. It has not yet been built against the SDK or tried on a real reader:
  that needs the GitHub token, the Client ID and the hardware.
- SDK version 2.66.3 and the API calls come from the official example app in
  [iZettle/sdk-android](https://github.com/iZettle/sdk-android). Check the
  [SDK docs](https://developer.zettle.com/docs/payment-integrations/android-sdk) for anything
  newer.
- If a customer is part-way through a payment at the exact moment the 60-minute restart fires,
  that payment is interrupted. The app then checks whether it completed.
- Tipping and instalments are turned off.
