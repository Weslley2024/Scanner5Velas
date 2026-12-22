import os

pastas = [
    ".github/workflows",
    "app/src/main/java/com/scanner/velas",
    "app/src/main/res/layout",
    "app/src/main/res/values"
]
for p in pastas:
    os.makedirs(p, exist_ok=True)

with open(".github/workflows/build.yml", "w") as f:
    f.write("""name: Build Android APK
on:
  push:
    branches: [ main ]
  workflow_dispatch:
jobs:
  build:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - name: Set up JDK 17
        uses: actions/setup-java@v4
        with:
          java-version: '17'
          distribution: 'temurin'
      - name: Setup Android SDK
        uses: android-actions/setup-android@v3
      - name: Build APK
        run: |
          gradle wrapper
          ./gradlew assembleDebug
      - name: Upload APK
        uses: actions/upload-artifact@v4
        with:
          name: Scanner5Velas-APK
          path: app/build/outputs/apk/debug/app-debug.apk
""")

with open("settings.gradle", "w") as f:
    f.write('rootProject.name = "Scanner5Velas"\ninclude ":app"\n')

with open("build.gradle", "w") as f:
    f.write("""buildscript {
    repositories { google(); mavenCentral() }
    dependencies { classpath 'com.android.tools.build:gradle:8.1.4' }
}
allprojects { repositories { google(); mavenCentral() } }
""")

with open("app/build.gradle", "w") as f:
    f.write("""plugins { id 'com.android.application' }
android {
    namespace 'com.scanner.velas'
    compileSdk 34
    defaultConfig {
        applicationId "com.scanner.velas"
        minSdk 24
        targetSdk 34
        versionCode 1
        versionName "1.0"
    }
}
""")

with open("app/src/main/AndroidManifest.xml", "w") as f:
    f.write("""<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://android.com">
    <uses-permission android:name="android.permission.SYSTEM_ALERT_WINDOW" />
    <uses-permission android:name="android.permission.FOREGROUND_SERVICE" />
    <uses-permission android:name="android.permission.FOREGROUND_SERVICE_MEDIA_PROJECTION" />
    <application android:label="Scanner 5 Velas" android:theme="@android:style/Theme.Material.NoActionBar">
        <activity android:name=".MainActivity" android:exported="true">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>
        <service android:name=".ScannerService" android:foregroundServiceType="mediaProjection" android:exported="false" />
    </application>
</manifest>
""")

print("PASSO 1 CONCLUIDO!")
