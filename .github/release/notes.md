### Android TV and phones
- **Safe after a power cut.** If the Live TV settings file was damaged while the device lost power, the app could close at every start. It now keeps a copy of these settings and puts it back.

- **Sports is visible from the start** on Android TV. You can still turn it off in Settings > Menu & Features.

### Windows
- **Search results stay.** Clicking a channel no longer clears the search, so you can try the next result right away.

### All apps
- **Updates keep working when GitHub is busy.** GitHub allows only 60 requests an hour per internet connection. When that is used up ("API error 403"), the apps now find the new version another way.

### Which file?
| Device | File |
|---|---|
| Windows 10 or 11 | `Archi-OS-Windows-x64.msi` |
| Android TV, Fire TV | `Archi-OS-TV-universal.apk` |
| Android phone or tablet | `Archi-OS-Mobile-arm64-v8a.apk` (very old devices: `armeabi-v7a`) |

Install it over the version you have; your settings stay.

**The app already closes right at the start?** Clear its data once in the Android settings (Apps > Archi OS > Clear data) and sign in again. If you use sync, your sources and favorites come back from your account.

Archi OS is an unofficial fork of Nuvio One. It contains no channels, films or playlists.
