tvcleanzer-launcher.apk is the Android TV launcher bundled into the Windows app.

Windows fork: it is built from launcher/src by tools/build_launcher.ps1
(no Gradle, no bash). That script copies the signed APK here, and
`flutter build windows --release` embeds it into the Windows exe.

Boot screen: a ring (or a dashed ring) that fills with the REAL loading progress
reported by HomeActivity. No logo, no "Загрузка…" text, no percentage, no fake
timer-driven progress. Appearance (black / theme / accent background, accent or
white ring, solid or dashed) is configurable on the TV in
⚙ → Внешний вид → Экран загрузки and in the Windows app's "Экран загрузки" group.

See launcher/src/com/tvcleanzer/launcher/SplashView.java.
