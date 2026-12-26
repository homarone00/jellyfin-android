# Jellyfin Dither

Personal build of the official Jellyfin Android app. Only change: 10-bit SDR video is drawn through a small
OpenGL view that scales it to the screen and dithers it to 8 bit, instead of being truncated (banding in dark
gradients). HDR and 8-bit video keep the stock path.

- `dither/apply.py` patches an upstream checkout (5 lines in 3 files + 2 new files)
- `.github/workflows/dither.yml` builds the latest upstream release daily and publishes the APK as a release
- Package `org.jellyfin.mobile.dither`: installs next to the official app. Updates via Obtainium.
