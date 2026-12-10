# Beamcheck DMX

[![Build APK](https://github.com/Der-Tino/Beamcheck-DMX/actions/workflows/build.yml/badge.svg)](https://github.com/Der-Tino/Beamcheck-DMX/actions/workflows/build.yml)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)

**A dead-simple Android app for testing DMX fixtures over Art-Net.**

Pick a universe, add channels, move faders. That's it.

No fixture library, no patching, no MIDI, no setup wizard. No ads, no tracking, no account. Built for that moment when you just need to know: *does this lamp, fog machine or Art-Net node actually respond?*

---

## Features

- **Any universe** – full 15-bit Art-Net port address (0–32767)
- **Any channels** – as many faders as you like, channels 1–512, values 0–255
- **Zero network setup** – broadcasts into your current Wi-Fi automatically, or sends to a fixed node IP
- **Works offline** – Wi-Fi without internet (stage routers, node hotspots) works even with mobile data switched on
- **Hotspot mode** – works when your phone itself is the hotspot
- **Sends only when you want it** – nothing goes out until you flip *Send*; stops automatically when the app goes to the background
- **Blackout button**
- **Remembers** your channels, values and settings
- **Dark theme** for dark stages
- English and German UI

## Install

Download the latest APK from the [Releases](https://github.com/Der-Tino/Beamcheck-DMX/releases) page and open it on your phone. Android will ask you to allow installing apps from this source once.

Requires Android 8.0 or newer.

## Quick start

1. Connect your phone to the same Wi-Fi as your Art-Net node.
2. Enter the **universe** your node listens to.
3. Set the **channel number** in the first row, add more rows with **+ Channel**.
4. Switch **Send** on and move the faders.

The line under the IP field shows where the app is sending to, e.g. `192.168.1.255 via wlan0`. Leave the IP field empty for broadcast, or enter a node's IP to send to it directly.

## Troubleshooting

| Problem | Check |
|---|---|
| Nothing lights up | **Universe numbering:** Art-Net counts from 0. Some software (e.g. QLC+) shows Art-Net universe 0 as "Universe 1". Try one lower or higher. |
| Nothing lights up | Is the fixture's DMX start address what you think it is? Channel 1 in the app = DMX address 1. |
| Values flicker or jump back | Another controller is sending the same universe at the same time. Stop it while testing. |
| "No Wi-Fi / local network found" | Your phone isn't connected to a Wi-Fi. Mobile data alone won't work. |
| Wi-Fi keeps disconnecting | Android may drop Wi-Fi without internet. When asked "Stay connected?", choose *Yes / always*. |
| Broadcast doesn't arrive | Some networks block broadcasts. Enter the node's IP address instead. |

## How it works

While *Send* is on, the app sends a full ArtDmx packet (512 channels) about 30 times per second via UDP port 6454. If the same channel appears in several rows, the highest value wins. The socket is bound to your Wi-Fi network explicitly, so packets never try to leave via mobile data.

Plain Android framework and Kotlin only. No third-party libraries, no Google services, no internet access beyond your local network.

## Build

Every push is built by GitHub Actions; the APK is available under *Actions → latest run → Artifacts*. Pushing a tag like `v1.0.0` attaches the APK to a GitHub release.

Local build (JDK 17 and Android SDK required):

```
./gradlew assembleDebug
```

## Contributing

Bug reports and pull requests are welcome. Please keep it simple: this app is meant to stay a quick test tool, not a lighting console.

## License

[GPL-3.0-or-later](LICENSE). Free to use, modify and share. Derivatives must stay open source under the same license.

---

Art-Net™ Designed by and Copyright Artistic Licence Holdings Ltd.
