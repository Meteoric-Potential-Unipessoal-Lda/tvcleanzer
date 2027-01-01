import java.io.FileInputStream
import java.util.Base64
import java.util.Properties

// 1.3.328: a store build (--dart-define=STORE=true); Flutter hands the defines to Gradle in base64
val dartDefineList: List<String> = (project.findProperty("dart-defines") as String?)
    ?.split(",")
    ?.mapNotNull { d: String ->
        try { String(Base64.getDecoder().decode(d), Charsets.UTF_8) } catch (e: Exception) { null }
    }
    ?: emptyList<String>()
val storeBuild: Boolean = dartDefineList.contains("STORE=true")
// 1.3.376: the paid "TVCleanzer Pro" build (--dart-define=PRO=true) — a separate package/listing, same code
val proBuild: Boolean = dartDefineList.contains("PRO=true")

// Release signing: android/key.properties (not in git), made by tools/make_release_key.sh.
// Without it, release builds fall back to the debug key.
val keystorePropertiesFile = rootProject.file("key.properties")
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.exists()) load(FileInputStream(keystorePropertiesFile))
}

plugins {
    id("com.android.application")
    // The Flutter Gradle Plugin must be applied after the Android and Kotlin Gradle plugins.
    id("dev.flutter.flutter-gradle-plugin")
}

android {
    namespace = "com.tvcleanzer.tvcleanzer"
    compileSdk = maxOf(flutter.compileSdkVersion, 36)
    ndkVersion = flutter.ndkVersion

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    defaultConfig {
        applicationId = if (proBuild) "com.tvcleanzer.pro" else "com.tvcleanzer.app"
        manifestPlaceholders["appLabel"] = if (proBuild) "TVCleanzer Pro" else "TVCleanzer"
        // You can update the following values to match your application needs.
        // For more information, see: https://flutter.dev/to/review-gradle-config.
        minSdk = flutter.minSdkVersion
        // Google Play: new apps must target a recent API level
        targetSdk = maxOf(flutter.targetSdkVersion, 36)
        // Uses the version code from pubspec.yaml. When using split APKs, 1000 * ABI_VERSION
        // is added automatically by Flutter. (https://developer.android.com/studio/build/configure-apk-splits#configure-APK-versions)
        // You can force using the value of versionCode by specifying the `-P force-version-code-ignoring-abi=true`
        // flag during build.
        versionCode = flutter.versionCode
        versionName = flutter.versionName
    }

    signingConfigs {
        create("release") {
            if (keystorePropertiesFile.exists()) {
                keyAlias = keystoreProperties["keyAlias"] as String
                keyPassword = keystoreProperties["keyPassword"] as String
                storeFile = file(keystoreProperties["storeFile"] as String)
                storePassword = keystoreProperties["storePassword"] as String
            }
        }
    }

    // 1.3.328: only the Telegram / GitHub APK may install its own update (REQUEST_INSTALL_PACKAGES,
    // src/side). The store builds (--dart-define=STORE=true) never declare it: Google Play allows
    // it only with a declaration, and the stores update the app themselves.
    if (!storeBuild) {
        sourceSets.getByName("release").manifest.srcFile("src/side/AndroidManifest.xml")
    }

    // TVCleanzer Pro: its own icon and start screen (src/pro/res over src/main/res)
    if (proBuild) {
        sourceSets.getByName("release").res.srcDir("src/pro/res")
    }

    buildTypes {
        release {
            signingConfig = if (keystorePropertiesFile.exists())
                signingConfigs.getByName("release")
            else
                signingConfigs.getByName("debug")
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    }
}

flutter {
    source = "../.."
}
