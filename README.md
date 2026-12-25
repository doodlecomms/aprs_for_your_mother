# APRS for Your Mother

<p align="center"><img alt="" src="docs/icon.svg" width="112"></p>

<p align="center">
  <a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/doodlecomms/aprs_for_your_mother"><img alt="Add to Obtainium" src="https://raw.githubusercontent.com/ImranR98/Obtainium/main/assets/graphics/badge_obtainium.png" height="56"></a><br>
  Don't have Obtainium yet? <a href="https://obtainium.imranr.dev">Install it first</a>, then come back and tap the badge.
</p>
<p align="center">
  <a href="https://github.com/doodlecomms/aprs_for_your_mother/releases/latest/download/APRSforYourMother.apk"><img alt="Download the latest APK" src="https://img.shields.io/badge/%E2%AC%87%20Download-Latest%20APK-orange?style=for-the-badge&logo=android&logoColor=white" height="56"></a>
</p>
<p align="center">
  <b>On your phone?</b> Tap a button above. <b>On a computer?</b> Scan this with your phone:<br>
  <a href="https://github.com/doodlecomms/aprs_for_your_mother/releases/latest/download/APRSforYourMother.apk"><img alt="QR code: download the latest APK" src="docs/download-qr.png" width="180"></a>
</p>

**This isn't your typical APRS app.** It leaves out most of what APRS can do, on purpose.

Say you somehow got your mother to get her Technician license. With this app she can send you an APRS message without
knowing how to use APRS. Set up her call sign, her radio and you as a contact once. After that she taps your name and
sends a text. No maps, no beacons, no weather, no paths to set up.

**The app never touches the internet, with one exception: texts to ordinary phones (SMS).** Those go out over the radio like
everything else, and a volunteer gateway passes them on.

> **Early version.** Tried on the air with a real UV-Pro: texting a cell phone, getting its reply, and posting to the Public
> chat. Not tried yet: texts from one radio to another, the digipeater, and the DigiRigs. You need an amateur radio license to
> transmit.

It's an Android app (12 or later) that works with a BTECH UV-Pro over Bluetooth, a standard DigiRig, a DigiRig Lite, or a
radio with its own USB sound card. Hamlib sets the frequency where the radio has CAT.
It's made for North America and starts on 144.390 MHz.

Questions and ideas are welcome in Discussions, and bugs in Issues.

## The idea behind it

**Think of it less as an APRS app and more as a messaging app that happens to use the APRS digipeater network as its
backbone.** The radio part should stay out of the way.

- **It should feel familiar.** The model is iMessage or WhatsApp: a list of chats, message bubbles, and a line under each
  message saying whether it was delivered. If you can text, you can use it.
- **You type your call sign and that's it.** No WIDE1-1, no WIDE2-1, no choosing between -7 and -15. The app fills in the
  path and the number itself.
- **Everyone gets the same number.** Two people using the app only need each other's call signs.
- **It tells you what happened in plain words.** "Delivered", "Not delivered", and whether it came by RF or the internet.
  Not packets, paths and hop counts.
- **Missing features are a choice.** If something doesn't help one person text another, it probably doesn't belong here.
  For maps, tracking, weather or an IGate, use one of the many good APRS apps that already do them.

A ham may still need to do the first setup: pick the radio, connect it and check the frequency. The point is that the
person texting doesn't have to think about it afterwards.

## Install

### With Obtainium (best, preferred)

[Obtainium](https://obtainium.imranr.dev) is a free, open-source Android app that installs apps straight from their GitHub
releases and tells you when there's a new version.

1. Install Obtainium from [obtainium.imranr.dev](https://obtainium.imranr.dev).
2. On your phone, tap the Obtainium badge at the top of this page, then tap **Add**. If the badge doesn't open Obtainium, tap
   **Add App** in Obtainium and paste `https://github.com/doodlecomms/aprs_for_your_mother`.
3. Tap **Install**, and allow Obtainium to install apps when Android asks.

### Direct download

Download **[APRSforYourMother.apk](https://github.com/doodlecomms/aprs_for_your_mother/releases/latest/download/APRSforYourMother.apk)** (always the latest version), allow your browser to install apps when Android asks, and open it.

Needs Android 12 or later.

## First use with a UV-Pro

1. Open **Settings** and enter your call sign. Just the call sign: the app adds the number.
2. On the radio, turn the **KISS TNC** off (Menu > General Settings) and put it in pairing mode. Close other apps that use it.
3. Tap the bar at the top of the app, then **UV-Pro (Bluetooth)** and **Choose**. Pick the radio and tap **Connect**.
4. When the bar says **UV-Pro · APRS North America · 144.390**, tap **New message** and type the other person's call sign.

## How it works

- **Radio only.** The app has no internet permission. Messages and confirmations between radios carry NOGATE, which asks
  internet gateways to leave them alone. Gateways are run by other people and can ignore that.
- **Texts to phones** go through the volunteer gateway at https://aprs.wiki, the one thing that uses the internet (the
  gateway's, not the phone's). The person you text has to opt in there first. These texts are public: sites that
  archive APRS show the phone number and the words. "Accepted by the SMS gateway" doesn't mean
  the phone got it. Don't rely on it in an emergency.
- **Your number.** Type your call sign and the app adds -15, the same for everyone, so other users only need your call
  sign. A message from another user of this app is confirmed whichever of your numbers they typed.
- **Public chat.** Messages to the APRS groups ALL, CQ and QST. Posts go out once and nobody confirms them. Any chat can be
  muted. Blocking covers every number of a call sign.
- **Repeaters, if you want them.** Turn on **Settings > Advanced > Show repeaters**, then tap a message to see the stations
  it went through, such as "You → N0DIG", with "internet" wherever that was used, and the town each one is near. The places
  come from what the stations announce by radio and a US town list inside the app (US Census Bureau, public domain).
- **Third repeat, off by default.** Texts ask for two repeats (WIDE1-1,WIDE2-1). A switch in Advanced asks for three.
- **RF or internet.** Tap a message to see how it, or its confirmation, came. "RF" means no sign of the internet was
  found. It isn't proof.
- **UV-Pro channel.** The app saves 144.390 on the radio as "APRS", in group 6, channel 30, and asks first if that
  channel is in use. You can pick another under Advanced settings. Keep the radio's KISS TNC off.
- **Digipeater.** Off, fill-in (WIDE1-1) or wide-area (WIDE2). While it's on, the radio transmits by itself.

## Building

    ./gradlew :core:test :app:testDebugUnitTest
    ./gradlew :app:assembleDebug

The build stops if anything adds a permission that isn't on the list in `app/build.gradle.kts`. Debug builds include a
pretend radio that transmits nothing.

## Where things are

- `core`: packets, messages, retries, confirmations, digipeater rules, modem and UV-Pro protocol. No Android code.
- `hamlib`: CAT control and DigiRig keying.
- `app`: radio links, storage and screens.

## Licence and credits

GPL-3.0-or-later (`LICENSE`), with the App Store permission in `LICENSE-EXCEPTION.md` for the APRS++ code.

- Based on [APRS++](https://aprs.linology.tech/source.html) 1.0.13, Copyright (C) 2026 Michael Howard, N4MAH. Changed in
  December 2026: internet, maps, position and group features removed; messaging, storage and screens rewritten.
- `hamlib` and the UV-Pro tuning come from FieldMail (MIT, `hamlib/LICENSE-FieldMail`). `libhamlib.so` is
  [Hamlib](https://github.com/Hamlib/Hamlib) (LGPL-2.1-or-later), built by doodlecomms/hamlib-android.
- Packet-origin and phone-text rules follow [HTCommander](https://github.com/Ylianst/HTCommander) (Apache-2.0).
- [usb-serial-for-android](https://github.com/mik3y/usb-serial-for-android) (MIT).
