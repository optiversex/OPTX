# Vantyr (native Android, offline)

Build the APK (pick one):
1. Android Studio: File > Open this folder > Build > Build APK(s).
2. GitHub: push this folder to a repo > Actions > "Build APK" > Run workflow > download `Vantyr-debug-apk`.

Needs Android 10+ (API 29). No internet permission is used.
Output is saved in Movies/Vantyr as "Vantyr Optimized - <name>.mp4".

Rules (same as the web engine): HEVC is re-encoded on the GPU only when the target is below the source
(Auto 15.5-20 Mbps); H.264 and already-low HEVC are copied; HDR videos are kept untouched.
Tags: Title, Description, Copyright, Artist.
