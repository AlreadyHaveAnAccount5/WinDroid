<p align="center">
  <img src="assets/icon.svg" alt="The WinDroid icon: four white tiles on blue" width="96" height="96">
</p>

<h1 align="center">WinDroid</h1>

<p align="center">
  Run unmodified Windows 10 Mobile natively on Android, inside an ordinary app.<br>
  No root. No virtual machine. ARM64 code runs natively.
</p>

<p align="center">
  <b>English</b> ·
  <a href="README.zh-CN.md">简体中文</a> ·
  <a href="docs/building.md">Build</a> ·
  <a href="KNOWN-ISSUES.md">Known issues</a> ·
  <a href="CHANGELOG.md">Changelog</a>
</p>

---

> **Thanks to [PocketNT](https://github.com/everettjf/PocketNT) by Everett.** WinDroid's kernel is a modified version of it.
> Without PocketNT there would be no WinDroid.

WinDroid starts the ARM64 edition of Windows 10 Mobile (build 10.0.15254) on an Android phone: from the first service to
Start, Settings and apps. Microsoft's programs run unchanged and directly on the phone's processor. What is replaced is the
part below them: a user-mode NT kernel, derived from [PocketNT](https://github.com/everettjf/PocketNT), answers their system
calls from inside the app's sandbox.

> **Work in progress, for study.** Expect rough edges. This repository and the APKs built from it contain **no Microsoft
> software**: you need the files of Windows 10 Mobile yourself, see [The Windows image](docs/windows-image.md).

## Demo

<p align="center">
  <a href="https://www.youtube.com/watch?v=oISihAvO2KA">
    <img src="assets/demo.jpg" alt="Video: Windows 10 Mobile starts inside an Android app, then Start, Settings and apps" width="600">
  </a>
</p>

<p align="center">
  <a href="https://www.youtube.com/watch?v=oISihAvO2KA">Watch the video on YouTube</a> · recorded on an Android 16 virtual machine
</p>

| Start | All apps | Settings |
| --- | --- | --- |
| <img src="assets/start.jpg" alt="Start with its tiles" width="240"> | <img src="assets/apps.jpg" alt="The list of all apps" width="240"> | <img src="assets/settings.jpg" alt="Windows' Settings" width="240"> |

| File Explorer | Photos+ | Calculator+ |
| --- | --- | --- |
| <img src="assets/explorer.jpg" alt="File Explorer" width="240"> | <img src="assets/photos.jpg" alt="The photo app of this project" width="240"> | <img src="assets/calculator.jpg" alt="The calculator of this project" width="240"> |

## What works

| Area | State |
| --- | --- |
| **System** | Services, accounts, `lsass`, COM and RPC, the setup wizard, Microsoft's own shell with Start, the app list, the task switcher and the touch keyboard, in English and Simplified Chinese |
| **Built-in ARM64 apps** | Settings, File Explorer, Storage, Cortana's search page, Get Help |
| **Apps of this project** | Calculator+, Photos+, Notes+, Clock+, Camera+ and Browser+: small native ARM64 apps in [`apps/`](apps), because Microsoft's own versions come from the Store |
| **Your own apps** | Packages (`.appx`) for ARM64 and ARM32, installed in File Explorer after turning on Windows' developer mode |
| **ARM32 programs** | Run with instruction translation ([dynarmic](kernel/third_party/dynarmic)), the only case where code is translated |
| **Graphics** | Microsoft's compositor and Direct3D on its software renderer (WARP); Start can be drawn by the phone's GPU through Vulkan, off by default |
| **Phone** | Touch, keys, network, sound, camera, battery, time zone; the folders of Windows appear in Android's Files app |
| **Life cycle** | Runs on in the background, shuts down cleanly from its notification, updates keep files and settings |

**What does not work:** apps from Microsoft's Store, and the preinstalled apps that belong to it (Alarms & Clock, Calculator,
Excel, Photos, Word and others). Windows asks for their licence, only the Store hands it out, and WinDroid does not get around
that. Telephony, SMS and Bluetooth are not goals. [KNOWN-ISSUES.md](KNOWN-ISSUES.md) has the whole list.

**Where it was tested:** Android 12 and 16 in virtual machines, regularly. On real phones hardly at all yet: a Galaxy S26 with
Android 17 reaches Start. Reports are welcome.

## How it works

Windows 10 Mobile and Android phones share the arm64 architecture, so only the kernel has to be replaced.

```
 Windows' own files, unchanged     services · lsass · svchost · dwm with the shell · Start · apps
 ──────────────────────────────────────────────────────────────────────────────────────────────
 system calls (svc), caught with seccomp
 ──────────────────────────────────────────────────────────────────────────────────────────────
 WinDroid's kernel (C++)           memory · objects · files · registry · ALPC · processes · tokens
                                   windows and input · DirectComposition · ARM32 translation
 The app (Kotlin, Rust)            unpacking · screen · touch · sound · camera · notification
 ──────────────────────────────────────────────────────────────────────────────────────────────
 Android                           Linux · Vulkan · AAudio · Camera2
```

- **Real processes.** Every Windows process is a Linux process in the app's sandbox. State of the kernel that they share lives in
  shared memory.
- **System calls.** Each `svc` in Windows code raises a signal, and the kernel answers it in the same process. The call numbers are
  read from Windows' own DLLs.
- **Microsoft's shell.** The status bar, the navigation bar and Start belong to `dwm.exe` in this Windows, so that runs as it is.
- **Devices.** Screen, touch, speaker, camera and battery of the phone are described to Windows as its own devices.

[docs/architecture.md](docs/architecture.md) goes through the parts. The research behind it is in Chinese:
[docs/DESIGN.md](docs/DESIGN.md) and [docs/research](docs/research).

## Requirements

| | |
| --- | --- |
| **Phone** | arm64, Android 12 or later |
| **Memory pages** | 4 KB. Phones with pages of 16 KB cannot run Windows; the app says so when it starts |
| **Free storage** | about 4 GB: Windows takes 2 GB, and its pack 0.5 GB more while it is being unpacked |
| **A setting of Android** | *Disable child process restrictions* in the developer options. The app leads there, and can do without it, with fewer apps open |
| **Windows** | a pack of the files of Windows 10 Mobile 10.0.15254 for ARM64 ([how it is made](docs/windows-image.md)) |

## Getting started

1. Build the app ([docs/building.md](docs/building.md)), or take the APK from a run of the
   [APK workflow](../../actions/workflows/apk.yml) or from the [releases](../../releases). It has no Windows in it.
2. Make a pack of the Windows files on a computer ([docs/windows-image.md](docs/windows-image.md)) and copy it to the phone.
   Whoever builds the app can also put the pack into the APK.
3. Open WinDroid, follow the guide for Android's child process limit, and choose the pack.
4. Windows starts and sets itself up, in one to three minutes. Its first pages ask for language, region and Microsoft's licence
   terms; those are for you to read and answer.

Swipe and tap as on any phone. Back, Start and Search are at the bottom of the screen; a long press on Back shows the open apps.
*Turn off* in Android's notification shuts Windows down.

## Safety

Windows 10 Mobile has had no security updates for years. Its programs have the rights of the app and nothing more, but inside
Windows its own boundaries are only partly enforced. Do not use it for accounts, passwords or pages that you do not trust.
See [SECURITY.md](SECURITY.md).

## Repository

| Folder | What | Language |
| --- | --- | --- |
| [`kernel/`](kernel) | the user-mode NT kernel, its drivers for graphics, sound, camera and Wi-Fi, and their tests | C++, C |
| [`app/`](app) | the Android app | Kotlin |
| [`crates/`](crates) | `w10m-image` puts a drive together, `w10m-pack` packs and unpacks it, and the native parts of screen, sound and camera | Rust |
| [`apps/`](apps) | the programs of this project that run inside Windows | C++ |
| [`provision/`](provision) | tools that record a first start | C, shell |
| [`scripts/`](scripts) | signing, checks | shell |

Names such as `w10m` and `run.w10m.app` are from the time before the project was called WinDroid.

## Documentation

- [Building](docs/building.md): the kernel, the app, signing, GitHub Actions
- [The Windows image](docs/windows-image.md): what is needed, and how the pack is made
- [Architecture](docs/architecture.md): how the parts work together
- [Known issues](KNOWN-ISSUES.md) · [Changelog](CHANGELOG.md) · [Contributing](CONTRIBUTING.md) · [Security](SECURITY.md)
- [Design](docs/DESIGN.md) and [research notes](docs/research) (in Chinese)

## Thanks

- [PocketNT](https://github.com/everettjf/PocketNT) by Everett: `kernel/` is a modified version of it. Without it there would be no
  WinDroid.
- [iDroid](https://github.com/tiann/iDroid), which runs iOS on Android the same way, for the idea and for how the project is set up.
- [dynarmic](https://github.com/Vita3K/dynarmic) and the libraries it uses, for ARM32 code; [zlib](https://zlib.net) and
  [liblzma](https://tukaani.org/xz/), for the packs. [THIRD-PARTY.md](THIRD-PARTY.md) has their licences.

## Legal

WinDroid contains no code and no files of Microsoft. It changes none of Microsoft's files, forges no licences and gets around no
copy protection. Windows is Microsoft's software under Microsoft's licence: having the right to use the files, and complying with
that licence, is up to you.

WinDroid is an independent project, not affiliated with or endorsed by Microsoft or Google. Windows is a trademark of Microsoft
Corporation, Android of Google LLC.

## License

[GNU General Public License, version 3](LICENSE), as PocketNT, from which the kernel derives. What you distribute that is built on
WinDroid has to be under the same licence, with its source. Third-party code keeps its own licence ([THIRD-PARTY.md](THIRD-PARTY.md)).
