<p align="center">
  <img src="docs/brand/archi-os.svg" alt="Archi OS" width="420">
</p>

<p align="center">Movies and series, Live TV, sports and music in one app.<br>For Windows, Android TV and Android phones.</p>

## Download

| Windows 10/11 | Android TV, Google TV, Fire TV | Android phones, tablets |
|:---:|:---:|:---:|
| [**Download**](../../actions/runs/51802198086/artifacts/17855129259) | [**Download**](../../actions/runs/51792278246/artifacts/17851469993) | [**Download**](../../actions/runs/51795234607/artifacts/17853466131) |
| Version 0.1.367 | Version 0.1.2 | Version 0.1.3 |

These are early test versions. You need to be signed in to GitHub, and each download is a ZIP file: unzip it first.

- **Windows:** run the `.msi` file. The installer is not signed, so Windows may show a warning.
- **Android TV and phones:** open the `.apk` file. Uninstall an older Archi OS test version first.

All apps install next to Nuvio One. On Windows, both apps currently share the same Nuvio sign-in.

## What is it

Archi OS is an **unofficial, personal fork** of the Nuvio One apps. It is not affiliated with or endorsed by Nuvio One or Nuvio. Please report problems with this fork [here](../../issues), not to the original projects.

- **Same look everywhere:** own name, logo and icon on all three, and an own start-up animation on TV and phones.
- **Your own account:** sign in with your own Nuvio account to sync, or continue without one. Accounts and sync are run by [Nuvio](https://nuvio.tv), not by this project.
- **Live TV on Windows:** add-on channel lists are read with far fewer requests, appear while they load, and are kept for the next start.
- **Favorites on Windows:** an editor to pick many channels at once and drag them into order, and a star on every channel.
- **Music on Windows:** importing a Spotify playlist from its link works again.

Archi OS is a player. It does not include, host or provide any media. You are responsible for the sources you add and for having the right to use them.

<details>
<summary><b>For developers: source code and builds</b></summary>

The apps have separate code bases, so each one has its own branch.

| App | Source code | Builds | Based on |
|---|---|---|---|
| Windows | [`my-nuvio`](../../tree/my-nuvio) | [builds](../../actions/workflows/build-custom-windows.yml) | [Nuvio One Desktop](https://github.com/zoga2o3-ops/Nuvio-One-Desktop) |
| Android TV | [`android-tv`](../../tree/android-tv) | [builds](../../actions/workflows/build-android-tv.yml) | [Nuvio One](https://github.com/zoga2o3-ops/Nuvio-One) |
| Android phones | [`android-mobile`](../../tree/android-mobile) | [builds](../../actions/workflows/build-android-mobile.yml) | [Nuvio One M](https://github.com/zoga2o3-ops/Nuvio-One-M) |

The build files in `.github/workflows` of each branch show every step.

</details>

## Credits

Archi OS exists thanks to the work of others:

- [Nuvio One Desktop](https://github.com/zoga2o3-ops/Nuvio-One-Desktop), [Nuvio One](https://github.com/zoga2o3-ops/Nuvio-One) and [Nuvio One M](https://github.com/zoga2o3-ops/Nuvio-One-M) by zoga2o3-ops, the apps this fork is based on
- [Nuvio](https://github.com/NuvioMedia) by NuvioMedia, the foundation of all of them
- [NuvioPlusIPTV](https://github.com/homelessbrian/NuvioPlusIPTV) by homelessbrian, the origin of the Live TV and Sports sections in Nuvio One

## License

[GNU General Public License v3.0](./LICENSE), like the original projects. Modified since December 2026; the commit history lists every change.
