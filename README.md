# Neon App Store 1.7.1

Android / Fire OS catalog shell using the supplied neon store branding. Includes TV launcher metadata, remote-focus navigation, Android catalog links, an APK file picker, and a per-app Install unknown apps settings shortcut.

## Platform limits
- Compatible Android APK files can be handed to Android's package installer. The user must select the APK and approve the system installation prompt.
- Not every Android app runs on Fire TV; compatibility depends on Android API level, ABI, required hardware features and publisher restrictions.
- iOS apps can be cataloged and linked to Apple's App Store, but IPA files cannot be installed on Android or Fire TV.
- The app does not silently grant permissions, bypass platform protections, or promise that every app is compatible.

## Build
GitHub Actions builds the debug APK and ZIP on pushes to main. This is a development/debug APK, not a signed production release.
 it works on android 1 or later
