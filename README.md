# APRS Text

**This isn't your typical APRS app.** It leaves out most of what APRS can do, on purpose.

Say you somehow got your wife to get her Technician license. With this app she can send you an APRS message without
knowing how to use APRS. Set up her call sign, her radio and you as a contact once. After that she taps your name and
sends a text. No maps, no beacons, no weather, no paths to set up.

**The app never touches the internet, with one exception: texts to ordinary phones (SMS).** Those go out over the radio like
everything else, and a volunteer gateway passes them on.

> **Early version.** It has only been tested with a pretend radio so far, not on the air. There is no APK to download yet,
> so you have to build it yourself. You need an amateur radio license to transmit.

It's an Android app (12 or later) that works with a BTECH UV-Pro over Bluetooth, a standard DigiRig, a DigiRig Lite, or a
radio with its own USB sound card. Hamlib sets the frequency where the radio has CAT.

Questions and ideas are welcome in Discussions, and bugs in Issues.

## How it works

- **Radio only.** The app has no internet permission. Messages and confirmations between radios carry NOGATE, which asks
  internet gateways to leave them alone. Gateways are run by other people and can ignore that.
- **Texts to phones** go through the volunteer gateway at https://aprs.wiki, the one thing that uses the internet (the
  gateway's, not the phone's). The person you text has to opt in there first. "Accepted by the SMS gateway" doesn't mean
  the phone got it. Don't rely on it in an emergency.
- **Your number.** Type your call sign and the app adds -15, the same for everyone, so other users only need your call
  sign. A message from another user of this app is confirmed whichever of your numbers they typed.
- **Public chat.** Messages to the APRS groups ALL, CQ and QST. Posts go out once and nobody confirms them. Any chat can be
  muted. Blocking covers every number of a call sign.
- **RF or internet.** Tap a message to see how it, or its confirmation, came. "RF" means no sign of the internet was
  found. It isn't proof.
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
