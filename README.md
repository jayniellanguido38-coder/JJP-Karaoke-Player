# JJP Karaoke Player (Android starter)

A personal-use Android karaoke player starter for Android phones and Android TV.

## Included in V1
- Black-and-red JJP Karaoke splash screen, score screen, collapsible Now Playing panel, ExoPlayer video playback, and reserve queue
- USB folder selection through Android's Storage Access Framework, with a persisted read grant and remembered folder
- Recursive SQLite indexing of MP4, MP3, MID, MIDI, and KAR files
- Incremental rescans that keep each file's assigned five-digit song number; removed files become unavailable while their numbers remain reserved
- Database search by song number, title, or artist
- A versioned UTF-8 `.idx` catalog beside the SQLite database, refreshed after scans and exportable through the system save dialog
- MP3/MP4 title and artist tags when available, with filename parsing as a fallback
- Phone and Android TV launcher categories

## Limitations
- Android USB access varies by device and TV firmware. Select the USB root or media folder in the system folder picker; the app cannot silently read all USB storage.
- On Android TV, use the remote's directional arrows to move through controls and songs, then press OK to select. The focused song row is highlighted and brought into view.
- MID, MIDI, and KAR files are indexed and searchable, but the current ExoPlayer setup plays MP3 and MP4 only.
- IDX v1 is tab-separated text with song number, title, artist, file type, source name, URI, file size, and modified time. Backslashes, tabs, and line breaks in text fields are escaped.
- Filename fallback treats names formatted as `Artist - Title.ext` as artist and title. Files without that pattern use the filename as the title.
- Other containers, unusual codecs, and separate lyrics/subtitle files are not indexed by this V1 library.
- This is source code, not a prebuilt APK. Build it with Android Studio and test it on the target phone or TV.

## Build
1. Install Android Studio with Android SDK 35 and JDK 17.
2. Open this folder as a project.
3. Allow Gradle sync to finish.
4. Build > Build APK(s).
5. Install the debug APK on the Android phone. For TV, enable developer options/ADB or install using the TV's supported method.

## USB setup
1. Connect the flash drive using OTG (phone) or the TV's USB port.
2. Open JJP Karaoke and tap **Choose USB**.
3. Select the USB root or the folder that contains the karaoke media.
4. Wait for the scan to finish, then search.

## Notes
- Personal use only; use media files you have the right to play.
- No songs or copyrighted media are bundled.
- ---

## 📥 Official Release

Download the official JJP Karaoke Player v1.0.0 here:

[JJP Karaoke Player v1.0.0 — Official GitHub Release](https://github.com/jayniellanguido38-coder/JJP-Karaoke-Player/releases/tag/v1.0.0)
