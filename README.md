# The video engine of the Windows app

`libmpv-2.dll` of [mpv](https://mpv.io) with FFmpeg, built by [zhongfly/mpv-winbuild](https://github.com/zhongfly/mpv-winbuild)
(release 2027-01-01-d24e7fb002, unchanged). mpv is under the GPL 2 or later and FFmpeg under the GPL 3 or later in this build; both keep their
source code at [mpv-player/mpv](https://github.com/mpv-player/mpv) and [FFmpeg/FFmpeg](https://github.com/FFmpeg/FFmpeg).
`scripts/engine/fetch.sh` on the main branch fetches it and compares its checksum.

`vulkan-1.dll` is the [Vulkan loader](https://github.com/KhronosGroup/Vulkan-Loader) 1.4.372 (Apache 2.0), built from its unchanged source code.
The video engine needs it to start, and not every Windows PC has one.
