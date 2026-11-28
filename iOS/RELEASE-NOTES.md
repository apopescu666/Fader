# Fader for iPhone 2.0.78 (Stage 2)

Source milestone for the native iPhone companion to Fader 2.0.78.

## Included
- SwiftUI iOS 17 app and shared FaderCore package.
- Music library (Files/security-scoped folders), playback/crossfade, queue,
  playlists, global search, Now Playing and settings.
- Full Fader Radio experience with HTTPS-only streams, logos and metadata.
- Background audio, lock-screen controls and AirPlay.
- XcodeGen project, privacy manifest and verification/build scripts.

## NAS (WebDAV)
- NAS covers, embedded tags, duration, folder covers, multi-select, favorites
  and full large-folder lists.
- Full player back-to-list/favorite/source target; mini player previous,
  progress and target. Target resolves the playing folder and scrolls to it.
- Persistent NAS cover/duration cache; reopening a folder does not re-fetch.
- NAS songs added to playlists now resolve correctly instead of being reported
  as missing.
- Add an HTTPS WebDAV share with username/password and browse/stream it from
  anywhere. Credentials are persisted securely (Keychain, with a protected
  sandbox fallback on unsigned simulator builds). SMB/SFTP are not included.

## Verified
- Debug/Release builds for iOS Simulator and arm64 device with Xcode 27.2.
- 11 FaderCore tests, 4 app unit tests and 2 UI tests pass on iOS 27.2.
- Radio directory, ICY and HLS live playback, local WAV playback and the main
  iPhone screens were captured in the simulator.

## Not included / not verified
- No signed `.ipa` and no physical iPhone install: this machine has no code
  signing identity and no connected device.
- Fader Lite’s separate mini-window is adapted to temporary Files playback.
- OGG/WMA are not supported by AVFoundation.

The Windows Stage 1 release is a separate deliverable in `../Fader Windows`.
