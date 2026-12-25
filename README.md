<p align="center"><img src="docs/logo/tinodmx-256.png" width="160" alt="TinoDMX logo"></p>

# TinoDMX

[![Build APK](https://github.com/Der-Tino/TinoDMX/actions/workflows/build.yml/badge.svg)](https://github.com/Der-Tino/TinoDMX/actions/workflows/build.yml)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)

**A live light show controller and DMX test tool for Android – over Art-Net.**

Patch your fixtures from a library of 1781 devices, then play the show from big scene pads – colour, dimmer and movement effects in time with the music, plus blackout, smoke, strobe and blinder keys. Inspired by the Wolfmix: quick to learn, nothing technical in the way.

Patches and fixtures are the same files as in the [DMX Bridge plugin](https://github.com/Der-Tino/MIDI-ArtNet-Bridge-Plugin) for Reaper, and QLC+ projects can be imported. The test tools are all there too: faders, Art-Net monitor and the Tinotronix scope.

No ads, no tracking, no account.

---

## Features

**Show tab – play the light**
- **Scene pads** – 4×4 on phones, 5×5 / 6×6 on tablets (selectable); *● Capture as scene* and tap a pad to store the current look, tap to recall it (with a fade time), *✎* to rename or delete
- **Show keys** – BLACKOUT, SMOKE (fog channels while held), STROBE, BLINDER, **TAP** tempo (hold to type the BPM)
- **Fixture groups** – every patch line and every group from the patch; pick several, *All* by default
- **Colour page** – 16 colours incl. warm white and UV, plus 8 colour effects (rainbow, chase, alternate, fade, random, wave, split, flash) with colours A/B
- **Dimmer page** – intensity plus 8 beam effects (chase, wave, pulse, sparkle, bounce, odd/even, ramp, beat strobe)
- **Move page** – X/Y pad for pan/tilt plus 8 movement effects (circle, figure 8, pan sweep, tilt nod, square, ellipse, random, fan)
- **Beam page** – gobo, prism, zoom, focus, iris, frost … with the slots from the fixture definitions
- **Stage view** – every fixture glows in the colour it outputs right now (strobe included); tap fixtures to select them, *Arrange* to drag them to where they hang
- **Effects follow the tempo** – speed in beats (¼ … 32), size and fan (spread across the fixtures)
- **Master** dimmer, strobe rate, scene fade time; choose which fixtures take part in blinder and strobe
- Fixtures with a strobe channel strobe by themselves, colour wheels pick the nearest colour, RGBW fixtures use their white LED for white
- Several universes at once, all at the steady output rate

**Always clear what is sending**
- One **Send** switch in the tab bar, the same on every page; next to it the app shows who is on the wire (“● Show · Fader”) and the packet rate
- Fader **Test** mode (sends only while the Fader tab is open) or **Hold** (keeps sending everywhere)

**Share & back up**
- Everything – patches, own fixtures, scenes, lamps, presets – as one ZIP: share it via WhatsApp, mail, Drive … or save it to Downloads; importing it restores everything
- The ZIP is laid out like the DMX Bridge plugin's folder, so patches and fixtures can go straight into it

**Patch tab – what hangs where**
- **Fixture library** with 1781 QLC+ fixtures (searchable), the generic templates and your own fixtures
- Modes, number of identical devices, universe and start address (the next free one is suggested)
- **Import** via *Import …*, Android's *Share* or *Open with*: `.dmxpatch` and `.fixture` from the DMX Bridge plugin, the **whole plugin folder as `.zip`**, QLC+ projects (`.qxw`) and QLC+ fixtures (`.qxf`)
- Several named patches; each patch keeps its own scenes
- **Outputs per universe** – its own Art-Net IP or off (no entry: the target from the settings); taken over from the plugin's `config.txt` when importing the folder

**Fader tab – send DMX**
- **Any universe** – full 15-bit Art-Net port address (0–32767)
- **Any channels** – as many faders as you like, channels 1–512, values 0–255
- **Zero network setup** – broadcasts to 255.255.255.255 on your current Wi-Fi (reaches every device on it, any IP range), or to the subnet / a fixed node IP
- **Steady output like a desk** – full 512-channel frames at 44 Hz (adjustable); a check mode sends only on change plus keep-alive, to go easy on the network
- **Works offline** – Wi-Fi without internet (stage routers, node hotspots) works even with mobile data switched on
- **Hotspot mode** – works when your phone itself is the hotspot
- **Stops by itself** – sending stops when the app leaves the foreground (can be switched off in the settings)
- **Blackout button**, remembers your channels, values and settings

**Monitor tab – see what's on the network**
- **Live grid of all 512 channels** on one screen – 8, 16 or 32 columns (auto by width), level bars, changed values light up, greyed out when the signal is gone
- **Universe stepper and slider** to flick through universes quickly
- **DEC / HEX / %** display
- **Active universes** – every universe currently on the network, tap to view it
- **Senders** – who is sending which universe, with packets per second. Spots a second controller fighting over your universe instantly
- **Node discovery** – *Find nodes* sends an ArtPoll and lists every Art-Net device that answers (IP, name, firmware)
- Shows this phone's own packets too, so you see your own faders (can be hidden in the settings)

**Fader tab – lamps and presets**
- **Lamps** – group a fixture's channels with a layout string (`D` dimmer, `R G B W`, `A` amber, `U` UV, `S` strobe (driven by the STROBE button), `F` full, `0` off – e.g. `DRGBWS00`) and set its colour with one tap
- **Quick colours** (red, amber, blue, warm white …) plus R/G/B/W/A/UV sliders, applied live
- **All colour** – one colour for every ticked lamp at once
- **Presets** – save the current channels and lamps under a name and recall them with one tap

**Tinotronix tab – phosphor scope**
- A DMX scope after the Tektronix 475, ported from the MIDI ArtNet Bridge plugin: aluminium frame, CRT with graticule, knurled knobs
- **DISPLAY**: values as DEC, % or HEX – or **TRACE**: all channels as one beam curve with afterglow
- **MEMORY** marks every channel that has been above 0 since **CLEAR**
- **INTENSITY**, **FOCUS**, **SCALE ILLUM**, **CH/DIV** zoom (512 … 16 channels), **POSITION**, **SOURCE** (every universe on the network), **CHANNEL** with CH / VALUE readout, **POWER**
- Shows the sender you tap in the Monitor's sender list; runs full screen in landscape, EXIT or the back gesture lead out
- The monitor keeps running in the background by default, so MEMORY keeps collecting (can be switched off in the settings)

**General:** dark theme for dark stages, English and German (Tinotronix is labelled in English)

## Install

Download the latest APK from the [Releases](https://github.com/Der-Tino/TinoDMX/releases) page and open it on your phone. Android will ask you to allow installing apps from this source once.

### Android versions

| Android | |
| --- | --- |
| 10 and newer | **Recommended.** Everything works, incl. Wi-Fi low-latency mode for steady Art-Net receiving. |
| 9 | Works fully. Wi-Fi uses the older high-performance mode, so the monitor can be a little less steady on some phones. |
| 8.0 / 8.1 | Works. Without the glow around the playing scene and without notch handling in fullscreen; Wi-Fi as on Android 9. |
| 7 and older | Not supported, the app won't install. |

Tested so far in BlueStacks (Android emulator); reports from real devices are welcome.

## Quick start

1. Connect your phone to the same Wi-Fi as your Art-Net node.
2. Enter the **universe** your node listens to.
3. Set the **channel number** in the first row, add more rows with **+ Channel**.
4. Switch **Send** on and move the faders.

The line under the IP field shows where the app is sending to, e.g. `255.255.255.255 via wlan0 – 44 packets/s`. Leave the IP field empty for broadcast, or enter a node's IP to send to it directly.

## Troubleshooting

| Problem | Check |
|---|---|
| Nothing lights up | **Universe numbering:** Art-Net counts from 0. Some software (e.g. QLC+) shows Art-Net universe 0 as "Universe 1". Try one lower or higher. |
| Nothing lights up | Is the fixture's DMX start address what you think it is? Channel 1 in the app = DMX address 1. |
| Values flicker or jump back | Another controller is sending the same universe at the same time. Check the *Senders* list in the Monitor tab and stop it while testing. |
| "No Wi-Fi / local network found" | Your phone isn't connected to a Wi-Fi. Mobile data alone won't work. |
| Wi-Fi keeps disconnecting | Android may drop Wi-Fi without internet. When asked "Stay connected?", choose *Yes / always*. |
| Broadcast doesn't arrive | Some networks block broadcasts. Enter the node's IP address instead. |

## How it works

While *Send* is on, the app sends a full ArtDmx packet (512 channels) via UDP port 6454 at the max rate (default 44 Hz). In check mode (settings) it only sends when a value changes and repeats it at the keep-alive interval. If the same channel appears in several rows, the highest value wins. The socket is bound to your Wi-Fi network explicitly, so packets never try to leave via mobile data.

Plain Android framework and Kotlin only. No third-party libraries, no Google services, no internet access beyond your local network.

## Build

Every push is built by GitHub Actions; the APK is available under *Actions → latest run → Artifacts*.

**Releasing:** bump `versionCode` and `versionName` in `app/build.gradle.kts`, add `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt` and push to `main`. The workflow creates the release `v<versionName>` with the APK attached by itself.

Local build (JDK 17 and Android SDK required):

```
./gradlew assembleDebug
```

## Contributing

Bug reports and pull requests are welcome. Please keep it simple: this app is meant to stay a quick test tool, not a lighting console.

## Support

TinoDMX is free and stays free. If it helps you, you can support it via [Ko-fi](https://ko-fi.com/dertino) or [GitHub Sponsors](https://github.com/sponsors/Der-Tino).

## Credits

- Fixture library: [QLC+ fixture definitions](https://github.com/mcallegari/qlcplus) (Apache License 2.0, see `app/src/main/assets/library/QLCPLUS-LICENSE.txt`)

The Tinotronix scope uses **Share Tech Mono** by Carrois Type Design (Ralph du Carrois), licensed under the SIL Open Font License 1.1 (`app/src/main/assets/fonts/ShareTechMono-OFL.txt`).

## License

[GPL-3.0-or-later](LICENSE). Free to use, modify and share. Derivatives must stay open source under the same license.

---

Art-Net™ Designed by and Copyright Artistic Licence Holdings Ltd.
