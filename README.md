<p align="center"><img src="docs/brand/banner.svg" alt="Archi OS: movies, series, Live TV, sports and music in one app, for Windows, Android TV and Android" width="100%"></p>

<p align="center">
  <a href="../../releases/latest"><img src="https://img.shields.io/github/v/release/4rch00/Archis-OS?label=beta&color=3a3a3c&labelColor=111112&style=flat-square" alt="Latest version"></a>
  <a href="../../releases"><img src="https://img.shields.io/github/downloads/4rch00/Archis-OS/total?color=3a3a3c&labelColor=111112&style=flat-square" alt="Downloads"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/licence-GPL--3.0-3a3a3c?labelColor=111112&style=flat-square" alt="GPL-3.0"></a>
</p>

<p align="center"><a href="#download">Download</a> · <a href="#features">Features</a> · <a href="#updates">Updates</a> · <a href="#questions">Questions</a> · <a href="#credits">Credits</a></p>

## Download

| <img src="docs/brand/icon-windows.svg" width="40" alt=""><br>Windows 10 / 11 | <img src="docs/brand/icon-tv.svg" width="40" alt=""><br>Android TV, Google TV, Fire TV | <img src="docs/brand/icon-phone.svg" width="40" alt=""><br>Android phones, tablets |
|:---:|:---:|:---:|
| [**Download .msi**](../../releases/latest/download/Archi-OS-Windows-x64.msi) | [**Test build**](../../actions/workflows/build-android-tv.yml) | [**Test build**](../../actions/workflows/build-android-mobile.yml) |
| Beta, updates itself | Release follows shortly | Release follows shortly |

Archi OS installs next to Nuvio One; you can keep both.

<details>
<summary><b>How to install</b></summary>

- **Windows:** run the `.msi` file. The installer is not signed, so Windows may show "Unknown publisher". Choose **More info > Run anyway** if you downloaded it here.
- **Android TV and phones:** until the first release there are only test builds. Sign in to GitHub, open the newest successful run, download the ZIP file at the bottom and open the `.apk` in it. Uninstall the test build before you install the first release.

</details>

## Features

| | |
|---|---|
| **Movies and series** | Your add-ons, collections, library and watch progress |
| **Live TV** | M3U, Xtream and Stalker sources and add-on channels, with a guide, catch-up, recording and multiview |
| **Sports** | Scores, tables and your teams, and which of your channels shows the game |
| **Music** | YouTube Music, your own server or local files, with lyrics and playlists |
| **Sync** | Sign in with your own Nuvio account, or use the app without one |

**What Archi OS adds**

- **Fast channel lists.** Add-on lists need far fewer requests. On Windows they appear while they load and are there right away at the next start.
- **Favorites editor** (Windows). Pick many channels at once, search all groups, drag them into order. Every channel has a star.
- **Spotify playlists** (Windows) can be imported from their link again.
- **One look** on all three, with a quiet start-up animation on TV and phones.

## Updates

Archi OS looks for new versions on this page and offers to install them. Every version is listed under [Releases](../../releases) with what changed.

## Questions

**Does it come with channels or films?** No. Archi OS is a player. It does not include, host or provide any media, and you are responsible for the sources you add and for having the right to use them.

**Is this an official Nuvio app?** No. It is an unofficial, personal fork, not affiliated with or endorsed by Nuvio One or Nuvio. Accounts and sync are run by [Nuvio](https://nuvio.tv).

**Where do I report a problem?** [Here](../../issues), not at the original projects.

<details>
<summary><b>For developers</b></summary>

The apps have separate code bases, so each has its own branch.

| App | Source code | Test builds | Based on |
|---|---|---|---|
| Windows | [`my-nuvio`](../../tree/my-nuvio) | [builds](../../actions/workflows/build-custom-windows.yml) | [Nuvio One Desktop](https://github.com/zoga2o3-ops/Nuvio-One-Desktop) |
| Android TV | [`android-tv`](../../tree/android-tv) | [builds](../../actions/workflows/build-android-tv.yml) | [Nuvio One](https://github.com/zoga2o3-ops/Nuvio-One) |
| Android phones | [`android-mobile`](../../tree/android-mobile) | [builds](../../actions/workflows/build-android-mobile.yml) | [Nuvio One M](https://github.com/zoga2o3-ops/Nuvio-One-M) |

[`release.yml`](.github/workflows/release.yml) builds all three under one version and publishes them.

</details>

## Credits

Archi OS exists thanks to the work of others:

- [Nuvio One Desktop](https://github.com/zoga2o3-ops/Nuvio-One-Desktop), [Nuvio One](https://github.com/zoga2o3-ops/Nuvio-One) and [Nuvio One M](https://github.com/zoga2o3-ops/Nuvio-One-M) by zoga2o3-ops, the apps this fork is based on
- [Nuvio](https://github.com/NuvioMedia) by NuvioMedia, the foundation of all of them
- [NuvioPlusIPTV](https://github.com/homelessbrian/NuvioPlusIPTV) by homelessbrian, the origin of the Live TV and Sports sections in Nuvio One

## License

[GNU General Public License v3.0](./LICENSE), like the original projects. Modified since December 2026; the commit history lists every change.
