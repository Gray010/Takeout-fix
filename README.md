# Takeout Fix

Android app that copies an unzipped Google Photos Takeout and writes each JSON sidecar's
date, GPS and description back into the photos.

- JPG / PNG / WebP: date, GPS, description written into EXIF.
- HEIC and videos: file date only (Android's ExifInterface can't write them).
- Unmatched files are listed in `unmatched.txt` in the output folder.

Get the APK: Actions tab → latest "Build APK" run → Artifacts → TakeoutFix-apk.
