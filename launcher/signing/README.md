# Signing key for the forked TV launcher

`launcher.jks` signs every APK built by `tools/build_launcher.ps1` (and by the
APK shipped with this fork). Keep the file: an update installed over an existing
launcher must be signed with the SAME key, otherwise Android refuses the install.

```
alias:      launcher
store pass: tvcleanzer-dev
key pass:   tvcleanzer-dev
CN:         TVCleanzer Launcher
```

This is a **development key with a public password** — it is fine for a personal
fork on your own TVs, but it is not a secret and it is not the upstream author's
key. Two consequences:

1. Installing this APK over the official TVCleanzer Launcher fails with
   `INSTALL_FAILED_UPDATE_INCOMPATIBLE`. Uninstall the official launcher on the TV
   first (`adb uninstall com.tvcleanzer.launcher` or through the Windows app),
   then install this one. Launcher settings will be reset once.
2. If you publish the fork, generate your own key and delete this one:
   ```powershell
   keytool -genkeypair -keystore launcher\signing\launcher.jks -alias launcher `
     -keyalg RSA -keysize 2048 -validity 10000 -storepass YOURPASS -keypass YOURPASS `
     -dname "CN=Your Fork"
   ```
   Then pass `-StorePass YOURPASS` to `tools/build_launcher.ps1`.
