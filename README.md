# ManishFood Admin

A minimal Android WebView app for `https://manishfastfoodcorner.netlify.app/`.
Pages on that host stay in the app; other HTTP(S) links open in the browser.
The page can call `AndroidApp.speak("नमस्ते")` to speak through the device's
Hindi TextToSpeech engine. Speech runs in a foreground service with an ongoing
notification and a partial wake lock; the notification includes a stop action.
Android 13+ requests notification permission at launch. Hindi voice data must
be installed and supported by the device's selected TextToSpeech engine.
Each call accepts up to 5,000 characters; longer text is truncated.

## Build a debug APK

Open this directory in Android Studio and allow it to sync Gradle. Use JDK 17
and install Android SDK Platform 35, then select **Build > Build APK(s)**.

Alternatively, with Gradle 8.7 and the Android SDK installed:

```sh
gradle assembleDebug
```

The APK is written to
`app/build/outputs/apk/debug/app-debug.apk`.
