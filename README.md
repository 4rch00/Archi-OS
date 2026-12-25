<p align="center">
  <img src="docs/brand/archi-os.svg" alt="Archi OS" width="420">
</p>

<p align="center">A personal media app for Windows, Android TV and Android phones: movies and series, Live TV, sports and music in one place.</p>

Archi OS is an **unofficial, personal fork** of [Nuvio One Desktop](https://github.com/zoga2o3-ops/Nuvio-One-Desktop). It is not affiliated with or endorsed by Nuvio One or Nuvio. Please report problems with this fork [here](../../issues), not to the original projects.

> **Status:** early test version. Settings and stored data can change between builds.

## The three apps

| App | Source code | Test builds | Based on |
|---|---|---|---|
| Windows | [`my-nuvio`](../../tree/my-nuvio) (this page) | [Windows](../../actions/workflows/build-custom-windows.yml) | [Nuvio One Desktop](https://github.com/zoga2o3-ops/Nuvio-One-Desktop) |
| Android TV, Fire TV | [`android-tv`](../../tree/android-tv) | [TV](../../actions/workflows/build-android-tv.yml) | [Nuvio One](https://github.com/zoga2o3-ops/Nuvio-One) |
| Android phones, tablets | [`android-mobile`](../../tree/android-mobile) | [Phone](../../actions/workflows/build-android-mobile.yml) | [Nuvio One M](https://github.com/zoga2o3-ops/Nuvio-One-M) |

## What is different on Windows

- **Live TV:** channels appear while a list is still loading and are kept for the next start.
- **Live TV:** Home and Sports follow the "Update channels and guide" setting instead of reloading all playlists after two hours.
- **Music:** importing a Spotify playlist from its link works again.
- **Own app:** its own name, look, installer and data folder, so it installs next to Nuvio One.
- **Nuvio account:** sign in with your own Nuvio account to sync, or continue without one. Accounts and sync are run by [Nuvio](https://nuvio.tv), not by this project.

## Install (Windows 10/11, x64)

1. Open [Actions](../../actions/workflows/build-custom-windows.yml) and select the newest successful run. You need to be signed in to GitHub.
2. Download **Archi-OS-Windows** under "Artifacts" and unzip it.
3. Run the `.msi` file. The installer is not signed, so Windows may show a warning.

## Build it yourself

You need JDK 21, the Visual Studio C++ tools, Git LFS and the WebView2 SDK. Create a `local.properties` file. It can be empty; for account sign-in, add `NUVIO_SUPABASE_URL` and `NUVIO_SUPABASE_ANON_KEY`. Then run:

```powershell
.\gradlew.bat :composeApp:packageReleaseMsi "-Pnuvio.webview2.dir=C:\path\to\microsoft.web.webview2\version"
```

[`build-custom-windows.yml`](.github/workflows/build-custom-windows.yml) shows every step.

## Content

Archi OS is a player. It does not include, host or provide any media. You are responsible for the sources you add and for having the right to use them.

## Credits

Archi OS exists thanks to the work of others:

- [Nuvio One Desktop](https://github.com/zoga2o3-ops/Nuvio-One-Desktop) by zoga2o3-ops, the app this fork is based on
- [Nuvio Desktop](https://github.com/NuvioMedia/NuvioDesktop) by NuvioMedia, the foundation of Nuvio One Desktop
- [NuvioPlusIPTV](https://github.com/homelessbrian/NuvioPlusIPTV) by homelessbrian, the origin of the Live TV and Sports sections in Nuvio One

## License

[GNU General Public License v3.0](./LICENSE), like the original projects. Modified since December 2026; the commit history lists every change.
