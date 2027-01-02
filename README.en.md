# NAS Manager

[Español](README.md)

Android app to manage TrueNAS from your phone, with an SSH console. It talks directly to the NAS through its JSON-RPC API
over WebSocket: there is no server in between and no account.

It needs **TrueNAS 25.04 or later** and **Android 8 or later**. It is not affiliated with TrueNAS or iXsystems.

<p>
<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1.png" width="23%" alt="Dashboard">
<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2.png" width="23%" alt="Apps">
<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/4.png" width="23%" alt="Pools">
<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/11.png" width="23%" alt="Disks and their periodic test">
<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/8.png" width="23%" alt="Health of a disk">
<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/6.png" width="23%" alt="Files">
<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3.png" width="23%" alt="Console">
<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/12.png" width="23%" alt="Network and Wake-on-LAN">
</p>

## What it does

**See how it is doing**

- Live dashboard, detailed or compact: CPU, temperature, memory, network and disks. Graphs of up to a month.
- Pools and disks: status, space, when each pool will be full, health, temperatures and self-tests, now or periodically.
- UPS battery, alerts and tasks under way. All your NAS in one screen.
- Notifications of new alerts, apps that stop, hot or failing disks, pools filling up, late backups and a NAS that does not
  answer, with quiet hours and, if you want it, a weekly summary.
- Who is using the SMB shares, also before shutting down or restarting.
- Widgets for the home screen, and a button in the quick settings to turn on the NAS (Wake-on-LAN).

**Manage**

- Apps: install from the catalog or with Docker Compose, configure, update one or several, go back to an earlier version,
  see their logs and what each one uses.
- Virtual machines and Linux containers: create, change, delete, start and stop.
- Create and expand pools, replace a failed disk, and unlock encrypted datasets.
- Datasets and snapshots, recovering single files from a snapshot, and what takes up the space.
- SMB and NFS shares, users, groups and folder permissions.
- Backups, scheduled tasks, startup commands, services and network.
- Update TrueNAS, saving its configuration first.
- Advanced mode with everything else the API of your TrueNAS offers.

**Console and files**

- SSH console with several sessions, and the console of each app, machine or container.
- Files over SSH: open, download, upload, copy, move, rename, sort, delete, and search in all the folders. Text editor.

It is in English and Spanish, has a read-only mode for each NAS, and can be locked with your fingerprint.

## Install

1. From your phone, go to the [latest version](https://github.com/vgege86/TrueNASManager/releases/latest) and download the
   `.apk` file.
2. Open it and, if Android asks, allow installing apps from there.

To update, install the new one over it: the saved NAS are kept.

## Connect to your NAS

- **API key:** in the TrueNAS web interface, menu of your user → *My API Keys* → *Add*. The app always uses `https`, as
  TrueNAS revokes the API keys used without encryption.
- **Certificate:** TrueNAS makes its own. The first time, the app shows its fingerprint and, once you accept it, always
  requires that same one.
- **SSH:** enable the service in *System → Services*. If you use a key, copy the public key of the app to *Credentials →
  Users → your user → Authorized Keys*. Files, the health of the disks and the state of Wake-on-LAN also use it.
- **Commands that need root:** if your SSH user is not `root`, it has to be able to use sudo: with its password or, if you log
  in with a key, by adding `/usr/sbin/smartctl` and `/usr/sbin/ethtool` to *Allowed sudo commands with no password*.
- **Turning on the NAS:** Wake-on-LAN has to be enabled in the BIOS and in the network card (More → Network), and you have
  to be in the same network.
- **Notifications:** they are turned on in More → Alerts, for each NAS. The app looks at it about every 15 minutes, without
  any server in between.
- **Away from home:** use a VPN (Tailscale, WireGuard). Do not open the NAS to the internet. You can give each NAS a second
  address, that of the VPN.

## Security

Keys and passwords are stored encrypted with a key of the Android Keystore and are left out of backups. The file of
*Export the NAS* contains them encrypted with AES-256 and a key derived from your password (PBKDF2).

The app can delete data and shut down the NAS: always keep a backup.

## Development

`core` is the API client and SSH, in pure Kotlin; `mock-nas`, a simulated NAS for the tests; and `app`, the application
(Jetpack Compose).

```sh
./gradlew :core:test :app:testDebugUnitTest   # tests; leaves screenshots in app/build/screenshots
./gradlew :app:assembleDebug
./gradlew :mock-nas:run                       # simulated NAS on port 8443
```

To translate it, copy `app/src/main/res/values/strings.xml` to `values-<code>/` and add the code to `res/xml/languages.xml`
and to `LANGUAGES`, in `Texts.kt`. The rest of the notes for developers are in the [Spanish README](README.md#desarrollo).

## Privacy and licence

The app collects no data: see [PRIVACY.en.md](PRIVACY.en.md).

Copyright © 2026 vgege86. Free software under the [GPL-3.0](LICENSE) licence, without any warranty. The libraries it includes
and their licences are in [THIRD_PARTY.md](THIRD_PARTY.md).
