# MOTION HUB 0.1
1. Push this folder to a GitHub repository (keep the .github folder).
2. Open Actions, wait for "Build Windows installer", download the motion-hub-installer artifact.
3. In the app, enter each product's public repo as owner/name, then Check for update.
Releases need tags like v1.2.0 and a .exe or .msi asset.

## Android
The "Build Android APK" action produces the motion-hub-apk artifact. Install it, allow MOTION HUB to install apps,
then enter each repository and package name. APK updates must be signed with the same key as the installed app.
