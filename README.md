# Beamcheck DMX

[![Build APK](https://github.com/Der-Tino/Beamcheck-DMX/actions/workflows/build.yml/badge.svg)](https://github.com/Der-Tino/Beamcheck-DMX/actions/workflows/build.yml)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)

**A dead-simple Android app for testing DMX fixtures over Art-Net.**

Pick a universe, add channels, move faders. That's it.

No fixture library, no patching, no MIDI, no setup wizard. No ads, no tracking, no account. Built for that moment when you just need to know: *does this lamp, fog machine or Art-Net node actually respond?*

---

## Features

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
- **Live grid of all 512 channels** of any universe, with level bars and changed values lighting up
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

**Pads tab – sampler grid**
- **4×4 pad grid** – 16 programmable light presets, each with its own colour, dimmer and choice of lamps
- **Toggle**, **Flash** (only while held) or **Scene** (switches the other scenes off; toggle pads stay on top), multi-touch; pads are only programmed in program mode, so a stray tap during the show does nothing
- **Master** dimmer for all lamps
- **STROBE** (hold, 1–20 Hz) – in program mode you choose which lamps strobe, and per lamp whether its own `S` channel is used or the app blinks it
- **BLINDER** (hold) – the chosen lamps go to full on the colour channels you pick per lamp (e.g. only W), ignoring the master

**Tinotronix tab – phosphor scope**
- A DMX scope after the Tektronix 475, ported from the MIDI ArtNet Bridge plugin: aluminium frame, CRT with graticule, knurled knobs
- **DISPLAY**: values as DEC, % or HEX – or **TRACE**: all channels as one beam curve with afterglow
- **MEMORY** marks every channel that has been above 0 since **CLEAR**
- **INTENSITY**, **FOCUS**, **SCALE ILLUM**, **CH/DIV** zoom (512 … 16 channels), **POSITION**, **SOURCE** (every universe on the network), **CHANNEL** with CH / VALUE readout, **POWER**
- Shows the sender you tap in the Monitor's sender list; runs full screen in landscape, EXIT or the back gesture lead out
- The monitor keeps running in the background by default, so MEMORY keeps collecting (can be switched off in the settings)

**General:** dark theme for dark stages, English and German (Tinotronix is labelled in English)

## Install

Download the latest APK from the [Releases](https://github.com/Der-Tino/Beamcheck-DMX/releases) page and open it on your phone. Android will ask you to allow installing apps from this source once.

Requires Android 8.0 or newer.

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

## Credits

The Tinotronix scope uses **Share Tech Mono** by Carrois Type Design (Ralph du Carrois), licensed under the SIL Open Font License 1.1 (`app/src/main/assets/fonts/ShareTechMono-OFL.txt`).

## License

[GPL-3.0-or-later](LICENSE). Free to use, modify and share. Derivatives must stay open source under the same license.

---

Art-Net™ Designed by and Copyright Artistic Licence Holdings Ltd.
