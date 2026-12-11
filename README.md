# Lightbell Alarm

Lightbell Alarm is an offline, silent Android alarm for Android 10 and later. It stores one wake time, optional repeat days, and the brightness setting on the phone. It uses the alarm activity's window to control brightness and keep the screen on. On dismissal or timeout, the window releases those overrides and Android resumes its normal display behavior.

## Build and install

Use JDK 17 and the locally installed Android SDK with Platform 35 and Build Tools 34.0.0. Set JAVA_HOME and ANDROID_HOME or configure sdk.dir in an untracked local.properties. The Gradle wrapper uses Gradle 8.9. The initial build downloads dependencies from Google Maven and Maven Central. The installed app runs offline.

From PowerShell in the repository:

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
adb devices -l
adb install -r .\app\build\outputs\apk\debug\app-debug.apk
```

Enable USB debugging on the phone and accept the computer authorization prompt if using ADB. You can also transfer the APK and open it on the phone to install.

## Test on a securely locked phone

1. Set a PIN, pattern or password. Make sure pressing the power button locks immediately, and temporarily disable trusted unlock or Extend Unlock for the duration of the test. If USB is connected, turn off the developer setting **Stay awake**.
2. Open Lightbell Alarm and set **Maximum brightness**. Use the permission buttons to allow **Alarms & reminders**, **Notifications**, and **Full-screen alarms** as prompted. Keep the **Visual alarms** notification channel enabled at high importance. Leave its sound and vibration off. Return to the app after each system setting.
3. Select a **Light effect** and tap **Preview**. When **Lock your phone now** appears, press the power button promptly. About 15 seconds after scheduling, the screen should turn on above the lock screen. Preview uses the same renderer and eight-second pulse cadence as the scheduled alarm, with a 12-second sunrise and three pulses. The first pulse is gentle, the second is stronger, and the third adds the rear flashlight. Expect automatic dismissal about 36 seconds after delivery.
4. Run the preview again and tap anywhere on the lit screen. The alarm should disappear, normal brightness should return, and accessing the phone should still require unlocking. In a separate run, leave the phone awake after tapping **Preview** and check for the retry message after 15 seconds.
5. For the actual alarm, set a wake time at least seven minutes ahead and tap **Enable alarm**. Confirm the date and time shown, go to the Home screen, then switch the display off. The sunrise should start five minutes before the selected time. Gentle pulses begin at the selected time. Three minutes later, the pulses dim further and peak more sharply at the chosen brightness limit, still once every eight seconds. At four minutes, the rear flashlight lights for about one second at each screen pulse peak. Tap while the flashlight is lit to check that it turns off immediately. The alarm ends ten minutes after the selected time. Test **Cancel alarm** by arming another alarm and confirming it stays silent and dark past its scheduled start after cancellation.

The screen pulses continue if the rear flashlight is unavailable. Lightbell controls the torch without opening the camera. [Android CameraManager reference](https://developer.android.com/reference/android/hardware/camera2/CameraManager#setTorchMode(java.lang.String,%20boolean))

## Visual identity

The settings screen uses charcoal, cream text, apricot controls, and a small luminous indicator beside maximum brightness. The **Light effect** setting applies to both Preview and scheduled alarms. The alarm activity controls display brightness independently of the artwork, so every effect respects the selected screen brightness cap.

- **Radial Bloom** uses overlapping fields to create a soft center that breathes with the pulse. It is the default because its broad, even light makes the alarm easy to read at a glance.
- **Aurora Glow** uses two slowly drifting bands for a soft atmospheric sunrise.
- **Liquid Glass** bends a procedural light field inside a broad oval lens and adds a soft rim.

Android 13 and later (API 33+) use AGSL `RuntimeShader` on hardware-accelerated canvases. Android 10–12 and software canvases use animated Compose gradients. Shader initialization failures also use the gradient version. The gradient version approximates the shape and motion of each effect. [Android AGSL documentation](https://developer.android.com/develop/ui/views/graphics/agsl)

The launcher uses the bell-and-sunrise direction as an adaptive vector. Its two main shapes read at launcher scale and suggest both a wake-up alarm and light. See the [icon exploration](icons/README.md) for all three concepts. The Kotlin package and namespace are `com.pasimi.lightbell`. The APK keeps the installed application ID `com.pasimi.daybreak` so it can update the existing app with its settings and grants.

Keep a backup wake-up alarm while testing whether light wakes you reliably.

Optional ADB evidence:

```powershell
adb logcat -s LightbellAlarm:I
adb shell dumpsys alarm | Select-String 'com.pasimi.daybreak'
```

For a successful secure-lock test, capture delivery with interactive=false and deviceLocked=true, followed by the activity showing and dismissing while deviceLocked=true. Confirm visually that the display woke and the keyguard still protects the phone. Android can show a notification instead of opening the full-screen activity while the phone is in use. If a locked-screen test fails, recheck the full-screen and channel settings, Do Not Disturb, and any manufacturer-specific battery or background restrictions.

## Scheduling behavior

Leave all repeat days unselected to run the alarm once at the next occurrence of the chosen time. To repeat weekly, select the desired days and tap **Enable schedule**. The app displays the next wake-up date and time. Each sunrise schedules the next selected day, so tapping to dismiss the current run leaves the schedule armed. Use **Turn off schedule** before changing the time or days. It cancels the upcoming alarm and stops any current run.

Weekly alarms follow the phone's local time zone. If a daylight-saving change skips the chosen time, that occurrence moves forward by the length of the gap. If the local time occurs twice, the first occurrence is used. If enabled within the five-minute sunrise window, the sunrise starts promptly at the appropriate point in the ramp.

The app restores alarms after boot completion, which may require the first device unlock. Android cancels alarms on app force-stop or when exact-alarm access is revoked. Reopen the app and confirm scheduling after changes to permissions or a force-stop. Preview uses a separate system alarm and checks that the phone is both non-interactive and securely locked at delivery. A real alarm takes priority if the two overlap.

To test weekly repeat on a phone, select today and another day, choose a wake time at least seven minutes ahead, and lock the phone after enabling the schedule. After the alarm begins, dismiss it and check that Lightbell shows the next selected day. Turn off the schedule and check that no Lightbell alarm remains scheduled in Android.
