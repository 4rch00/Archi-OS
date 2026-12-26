<div align="center">

<img src="docs/brand/banner.svg" width="100%" alt="4RCHI0S by Archi: movies, series, Live TV, sports and music. One app. Every screen.">

<br><br>

<a href="../../releases/latest"><img src="https://img.shields.io/github/v/release/4rch00/Archi-OS?label=beta&color=2a2a2c&labelColor=111112&style=for-the-badge" alt="Latest version"></a>
<a href="../../releases"><img src="https://img.shields.io/github/downloads/4rch00/Archi-OS/total?color=2a2a2c&labelColor=111112&style=for-the-badge" alt="Downloads"></a>
<a href="LICENSE"><img src="https://img.shields.io/badge/licence-GPL--3.0-2a2a2c?labelColor=111112&style=for-the-badge" alt="Licence: GPL-3.0"></a>

<br>

### Movies, Live TV, sports, music and game night. Made for being together.

**4RCHI0S** (say "Archi OS") is for the sofa: with friends, with your partner, with the family.<br>
It is a hobby project, made just for fun. I build it in my free time, and I'm open to ideas:<br>
if something is missing or could be nicer, [tell me](../../issues).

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

## Game night

<img src="docs/brand/quiz-question.jpg" width="800" alt="Archi's Quiz Time: a question with four answers, the clock and the scores">

**Archi’s Quiz Time.** The big screen runs the show, your phones are the buzzers.<br>
Scan the code and play. Nobody has to install anything, and iPhones can join too.

Up to 16 people, everyone for themselves or in two teams<br>
Over 1,000 questions in 10 categories and three levels, with bonus points for speed and for a streak<br>
Play a set number of questions, or 10, 20 or 45 minutes with a **board of the best ten**<br>
Numbers to guess, and a **bomb** that goes round if you dare<br>
24 faces to choose from, from Count Alucard to Chicken Norris<br>
One of you is the host and sets everything up on the phone<br>
If a phone drops out, the game waits, and everyone keeps their place and points

<img src="docs/brand/quiz-lobby.jpg" width="396" alt="The lobby with the code to scan and four players">
<img src="docs/brand/quiz-winner.jpg" width="396" alt="The winners' podium with confetti">

<sub>**The quiz is in German only for now.** More languages and more games are coming, next up: **Stadt, Land, Fluss**.</sub>

<br>

## Features

<img src="docs/brand/card-games.svg" width="262" alt="Games: party games on the big screen, your phones are the buzzers">
<img src="docs/brand/card-film.svg" width="262" alt="Movies and series: your add-ons, collections and watch progress">
<img src="docs/brand/card-live.svg" width="262" alt="Live TV: guide, catch-up, recording and multiview">
<img src="docs/brand/card-sport.svg" width="262" alt="Sports: scores, tables, your teams and where to watch">
<img src="docs/brand/card-music.svg" width="262" alt="Music: lyrics and playlists, streamed or your own">
<img src="docs/brand/card-sync.svg" width="262" alt="One account: your Nuvio sign-in on every screen, or none">

<br>

## What is different here?

Archi OS is built on [Nuvio One](https://github.com/zoga2o3-ops/Nuvio-One-Desktop), a great app that already does a lot.<br>
This is what I changed or added on top.

| | Archi OS | Since |
|:---:|:---:|:---:|
| **Games** | Party games for everyone in the room, played with the phones | 0.3.0 |
| **The game you want to watch** | Channels sorted by language, German first. On Windows they are checked in the background, and a channel that breaks off is replaced by the next one. | 0.3.0 |
| **Changing channels** (Windows, phones) | The picture stays where it is, only the channel changes | 0.3.0 |
| **Live TV on Windows** | Rebuilt: sources, groups and channels in one column, the same in the guide | 0.3.0 |
| **Your sources** (Windows) | A new source loads alone, the others stay as they are. Each has its own refresh button. | 0.3.0 |
| **Favorites** (Windows) | Add whole groups or many channels at once, drag them into order, with own lists for each profile | 0.3.0 |
| **My TV** (Android TV) | The TV's own inputs and apps on one page | 0.3.0 |
| **Your menu** | Hold a section in the menu to move or hide it (Windows, Android TV) | 0.3.0 |
| **Fast channel lists** | Add-on lists need far fewer requests | 0.2 |
| **Safe after a power cut** (Android) | Live TV settings keep a copy and repair themselves | 0.2.3 |
| **One look** | The same quiet black and grey on every screen | 0.2 |

<br>

## Questions

**Does it come with channels or films?**<br>
No. Archi OS is a player. It does not include, host or provide any media. You are responsible<br>
for the sources you add and for having the right to use them.

**Do my friends need the app to play along?**<br>
No. They scan the code, and the game opens in the browser. All phones have to be in the same Wi-Fi.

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
[NuvioPlusIPTV](https://github.com/homelessbrian/NuvioPlusIPTV) by homelessbrian, the origin of Live TV and Sports in Nuvio One<br>
[Major Mono](https://github.com/googlefonts/majormono), the letters of the logo (SIL Open Font License)

<br>

<sub>[GNU General Public License v3.0](./LICENSE), like the original projects. Modified since December 2026; the commit history lists every change.<br>
Built with a little help from Claude.</sub>

</div>
