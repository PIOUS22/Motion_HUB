# MOTION HUB

## One-time setup (publisher)
1. Create a PUBLIC GitHub repository.
2. Make a signing key and keep a backup of it and its password:
   keytool -genkeypair -v -keystore release.jks -alias motionhub -keyalg RSA -keysize 2048 -validity 10000
3. Add repository secrets KEYSTORE_PASSWORD and KEYSTORE_BASE64 (output of: base64 -w0 release.jks). Never commit release.jks.
4. Push this folder to the main branch. The release with an .exe and .apk appears under Releases.

## Adding an app (once per app)
Add a line to catalog.json, for example:
{ "name": "Motion PDF", "repo": "owner/motion-pdf", "windowsName": "Motion PDF", "androidPackage": "com.example.motionpdf" }
Omit windowsName or androidPackage if the app has no such version.
That app's releases need a tag like v1.2.0, matching the installed version, with an .exe and/or .apk attached.
