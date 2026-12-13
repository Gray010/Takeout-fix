# Takeout Fix

Android app that copies an unzipped Google Photos Takeout and writes each JSON sidecar's
date, GPS and description back into the photos.

- Folder picker, dark mode, live log, copy or in-place, Year/Month sorting, choose date/GPS/description.
- Joins split motion photos (JPG + short MP4) back into one Google Motion Photo.
- JPG / PNG / WebP: date, GPS, description written into EXIF.
- HEIC and videos: file date only (Android's ExifInterface can't write them).
- Unmatched files are listed in `unmatched.txt` in the output folder.

Get the APK: Releases → "Takeout Fix (latest build)" → TakeoutFix.apk.
