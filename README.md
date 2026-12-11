# Lightbell Alarm

Lightbell Alarm is an offline, silent Android alarm for Android 10 and later. It stores a single one-time alarm and the brightness setting on the phone. It uses the alarm activity's window to control brightness and keep the screen on. On dismissal or timeout, the window releases those overrides and Android resumes its normal display behavior.

## Build and install

Use JDK 17 and the locally installed Android SDK with Platform 35 and Build Tools 34.0.0. Set JAVA_HOME and ANDROID_HOME or configure sdk.dir in an untracked local.properties. The Gradle wrapper uses Gradle 8.9. The initial build downloads dependencies from Google Maven and Maven Central. The installed app runs offline.

From PowerShell in the repository:

```powershell
.\gradlew.bat :app:assembleDebug :app:lintDebug
adb devices -l
adb install -r .\app\build\outputs\apk\debug\app-debug.apk
```

Enable USB debugging on the phone and accept the computer authorization prompt if using ADB. You can also transfer the APK and open it on the phone to install.

## Test on a securely locked phone

1. Set a PIN, pattern or password. Make sure pressing the power button locks immediately, and temporarily disable trusted unlock or Extend Unlock for the duration of the test. If USB is connected, turn off the developer setting **Stay awake**.
2. Open Lightbell Alarm and set **Maximum brightness**. Use the permission buttons to allow **Alarms & reminders**, **Notifications**, and **Full-screen alarms** as prompted. Keep the **Visual alarms** notification channel enabled at high importance. Leave its sound and vibration off. Return to the app after each system setting.
3. Tap **Preview**. When **Lock your phone now** appears, press the power button promptly and leave the phone alone. About 15 seconds after scheduling, the screen should turn on above the lock screen and run the same sequence as the scheduled alarm. From the moment the display wakes, expect a five-minute sunrise, gentle pulses at minute 5, stronger pulses at minute 8, the rear flashlight at minute 9, and automatic dismissal at minute 15.
4. Run the preview again and tap anywhere on the lit screen. The alarm should disappear, normal brightness should return, and accessing the phone should still require unlocking. In a separate run, leave the phone awake after tapping **Preview** and check for the retry message after 15 seconds.
5. For the actual alarm, set a wake time at least seven minutes ahead and tap **Enable alarm**. Confirm the date and time shown, go to the Home screen, then switch the display off. The sunrise should start five minutes before the selected time. Gentle pulses begin at the selected time. Three minutes later, the pulses dim further and peak more sharply at the chosen brightness limit, still once every eight seconds. At four minutes, the rear flashlight lights for about one second at each screen pulse peak. Tap while the flashlight is lit to check that it turns off immediately. The alarm ends ten minutes after the selected time. Test **Cancel alarm** by arming another alarm and confirming it stays silent and dark past its scheduled start after cancellation.

The screen pulses continue if the rear flashlight is unavailable. Lightbell controls the torch without opening the camera. [Android CameraManager reference](https://developer.android.com/reference/android/hardware/camera2/CameraManager#setTorchMode(java.lang.String,%20boolean))

Keep a backup wake-up alarm while testing whether light wakes you reliably.

Optional ADB evidence:

```powershell
adb logcat -s LightbellAlarm:I
adb shell dumpsys alarm | Select-String 'com.pasimi.daybreak'
```

For a successful secure-lock test, capture delivery with interactive=false and deviceLocked=true, followed by the activity showing and dismissing while deviceLocked=true. Confirm visually that the display woke and the keyguard still protects the phone. Android can show a notification instead of opening the full-screen activity while the phone is in use. If a locked-screen test fails, recheck the full-screen and channel settings, Do Not Disturb, and any manufacturer-specific battery or background restrictions.

## Scheduling behavior

Each enabled alarm fires once at the next occurrence of the chosen time in the current time zone. If enabled within the five-minute sunrise window, the sunrise starts promptly at the appropriate point in the ramp. The app restores a future armed alarm after boot completion, which may require the first device unlock. Android cancels alarms on app force-stop or when exact-alarm access is revoked. Reopen the app and confirm scheduling after changes to permissions or a force-stop. Preview uses a separate system alarm and checks that the phone is both non-interactive and securely locked at delivery. A real alarm takes priority if the two overlap.
