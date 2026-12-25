<div align="center">

<img src="docs/brand/banner.svg" width="100%" alt="Archi OS: movies, series, Live TV, sports and music. One app. Every screen.">

<br><br>

<a href="../../releases/latest"><img src="https://img.shields.io/github/v/release/4rch00/Archi-OS?label=beta&color=2a2a2c&labelColor=111112&style=for-the-badge" alt="Latest version"></a>
<a href="../../releases"><img src="https://img.shields.io/github/downloads/4rch00/Archi-OS/total?color=2a2a2c&labelColor=111112&style=for-the-badge" alt="Downloads"></a>
<a href="LICENSE"><img src="https://img.shields.io/badge/licence-GPL--3.0-2a2a2c?labelColor=111112&style=for-the-badge" alt="Licence: GPL-3.0"></a>

<br>

### A hobby project, made just for fun

I build Archi OS in my free time, for myself and my friends.<br>
I'm open to ideas: if something is missing or could be nicer, [tell me](../../issues).

<br>

## Download

<a href="../../releases/latest/download/Archi-OS-Windows-x64.msi"><img src="docs/brand/get-windows.svg" width="262" alt="Download for Windows 10 and 11 (.msi)"></a>
<a href="../../releases/latest/download/Archi-OS-TV-universal.apk"><img src="docs/brand/get-tv.svg" width="262" alt="Download for Android TV, Google TV and Fire TV (.apk)"></a>
<a href="../../releases/latest/download/Archi-OS-Mobile-arm64-v8a.apk"><img src="docs/brand/get-phone.svg" width="262" alt="Download for Android phones and tablets (.apk)"></a>

Beta. All three apps find new versions themselves.<br>
Archi OS installs next to Nuvio One, so you can keep both.

<details>
<summary><b>How to install</b></summary>
<br>

| | |
|:---:|:---:|
| **Windows** | Run the `.msi` file. The installer is not signed, so Windows may show "Unknown publisher". Choose **More info > Run anyway** if you downloaded it here. |
| **Android TV** | Open the `.apk` on the TV, for example with a downloader app or from a USB stick, and allow installing from that app when Android asks. |
| **Android** | Open the `.apk` and allow installing from your browser. For very old devices there is an `armeabi-v7a` file in the [release](../../releases/latest). |
| **Had a test build?** | Uninstall it once before you install the release. |

</details>

<br>

## Features

<img src="docs/brand/card-film.svg" width="262" alt="Movies and series: your add-ons, collections and watch progress">
<img src="docs/brand/card-live.svg" width="262" alt="Live TV: guide, catch-up, recording and multiview">
<img src="docs/brand/card-sport.svg" width="262" alt="Sports: scores, tables, your teams and where to watch">
<img src="docs/brand/card-music.svg" width="262" alt="Music: lyrics and playlists, streamed or your own">
<img src="docs/brand/card-star.svg" width="262" alt="Favorites: your channels first, in your own order">
<img src="docs/brand/card-sync.svg" width="262" alt="One account: your Nuvio sign-in on every screen, or none">

<details>
<summary><b>What Archi OS adds to Nuvio One</b></summary>
<br>

| | |
|:---:|:---:|
| **Fast channel lists** | Add-on lists need far fewer requests. On Windows they appear while they load and are there right away at the next start. |
| **Favorites editor** (Windows) | Pick many channels at once, search all groups, drag them into order. Every channel has a star. |
| **Spotify playlists** (Windows) | Can be imported from their link again. |
| **One look** | The same quiet black and grey on all three, with a start-up animation on TV and phones. |

</details>

<br>

## Questions

**Does it come with channels or films?**<br>
No. Archi OS is a player. It does not include, host or provide any media. You are responsible<br>
for the sources you add and for having the right to use them.

**Is this an official Nuvio app?**<br>
No. It is an unofficial, personal fork, not affiliated with or endorsed by Nuvio One or Nuvio.<br>
Accounts and sync are run by [Nuvio](https://nuvio.tv).

**Where do I report a problem or share an idea?**<br>
[Here](../../issues), not at the original projects.

<details>
<summary><b>For developers</b></summary>
<br>

The apps have separate code bases, so each has its own branch.<br>
[`release.yml`](.github/workflows/release.yml) builds all three under one version and publishes them.

| App | Source code | Test builds | Based on |
|:---:|:---:|:---:|:---:|
| Windows | [`my-nuvio`](../../tree/my-nuvio) | [builds](../../actions/workflows/build-custom-windows.yml) | [Nuvio One Desktop](https://github.com/zoga2o3-ops/Nuvio-One-Desktop) |
| Android TV | [`android-tv`](../../tree/android-tv) | [builds](../../actions/workflows/build-android-tv.yml) | [Nuvio One](https://github.com/zoga2o3-ops/Nuvio-One) |
| Android | [`android-mobile`](../../tree/android-mobile) | [builds](../../actions/workflows/build-android-mobile.yml) | [Nuvio One M](https://github.com/zoga2o3-ops/Nuvio-One-M) |

</details>

<br>

## Credits

Archi OS exists thanks to the work of others.

[Nuvio One Desktop](https://github.com/zoga2o3-ops/Nuvio-One-Desktop), [Nuvio One](https://github.com/zoga2o3-ops/Nuvio-One) and [Nuvio One M](https://github.com/zoga2o3-ops/Nuvio-One-M) by zoga2o3-ops, the apps this fork is based on<br>
[Nuvio](https://github.com/NuvioMedia) by NuvioMedia, the foundation of all of them<br>
[NuvioPlusIPTV](https://github.com/homelessbrian/NuvioPlusIPTV) by homelessbrian, the origin of Live TV and Sports in Nuvio One

<br>

<sub>[GNU General Public License v3.0](./LICENSE), like the original projects. Modified since December 2026; the commit history lists every change.</sub>

</div>
