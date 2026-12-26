#!/usr/bin/env python3
"""Applies the dither changes to an upstream jellyfin-android checkout: python3 apply.py <src-dir>.
Anchors are asserted, so an upstream change that breaks them fails the build loudly instead of silently."""
import pathlib, re, shutil, sys

src = pathlib.Path(sys.argv[1])
here = pathlib.Path(__file__).parent
ui = src / "app/src/main/java/org/jellyfin/mobile/player/ui"
for f in ("DitherVideoView.kt", "DitherController.kt"):
    shutil.copy(here / f, ui / f)

def patch(path, old, new, count=1):
    p = src / path
    s = p.read_text()
    n = s.count(old)
    assert n == count, f"{path}: expected {count} x {old!r}, found {n}"
    p.write_text(s.replace(old, new))

frag = "app/src/main/java/org/jellyfin/mobile/player/ui/PlayerFragment.kt"
patch(frag, "    private val playerView: PlayerView get() = playerBinding.playerView\n",
      "    private val playerView: PlayerView get() = playerBinding.playerView\n"
      "    private val ditherController = DitherController({ _playerBinding?.playerView }, { currentVideoStream })\n")
patch(frag, "            playerView.player = player\n",
      "            playerView.player = player\n            ditherController.setPlayer(player)\n")
patch(frag, "        playerView.player = null\n",
      "        ditherController.setPlayer(null)\n        playerView.player = null\n")
# the binding backing field name must exist for the null-safe provider above
assert "_playerBinding" in (src / frag).read_text().split("ditherController")[0], "PlayerFragment: _playerBinding not found"

# own package id + name, so it installs next to the official app
patch("app/build.gradle.kts", "    defaultConfig {\n",
      "    defaultConfig {\n        applicationId = \"org.jellyfin.mobile.dither\"\n")
names = src / "app/src/main/res/values/strings_donottranslate.xml"
s = names.read_text()
s2, n = re.subn(r'(<string name="app_name"[^>]*>)[^<]*(</string>)', r'\1Jellyfin Dither\2', s)
assert n == 1, "app_name not found"
names.write_text(s2)
print("dither applied")
