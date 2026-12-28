# 09 Camera: the phone's cameras as video devices of Windows, and a camera app of our own

**English** · [简体中文](09-camera.zh-CN.md)

State (2026-12-27): Windows sees both cameras, front and back; MediaCapture, Media Foundation and the XAML preview all get
pictures; our own app "Camera+" can preview, take photos, switch cameras and show the last photo.
The privacy switches (those of Windows and that of Android) all work. All tests of the kernel pass (88). The kernel part has been
merged into `kernel/`.

Marks: [measured] run in the virtual machine; [static] from disassembly, import tables or scans; [inferred] no direct evidence.
**Scope**: an Android 16 virtual machine, whose two cameras are virtual (they give a colour gradient and a moving square). **Not
tried on a real phone**; SELinux is off in the virtual machine.

## 1. Conclusions

- The camera enters Windows as a media source DLL of our own (`pntcamera.dll`): with `CustomCaptureSourceClsid` written in the
  registry key of the device interface, Media Foundation loads it. None of Microsoft's files is changed. [measured]
- The pictures are obtained by Camera2 in the Android app's process and go through shared memory directly to the Windows program
  that uses them. The camera itself **adds no process**, and the FrameServer service does not run. [measured]
  Total number of processes (including the Android app itself and the two used for testing): 26 before opening "Camera+", 28
  after; Android's limit is 32 child processes.
- Android's camera is open only while a Windows program is taking pictures. If the program stops, is suspended or is ended, or the
  Android app goes to the background, the camera is closed (section 5). [measured]
- **Windows' switch "Privacy > Camera" is checked by the kernel**, not only by the DLL: the DLL is in the app's own process, and
  the app can get around it (section 4; this really happened). [measured]

## 2. The path

```
Camera2 (the Android app's process) → shared memory (4 slots, NV12) → \Device\PntCamera (kernel) → pntcamera.dll (media source, in the user's process) → Media Foundation / MediaCapture → app
```

| Part | Where | What it does |
|---|---|---|
| Android app | `Camera.kt`, crate `w10m-camera` | Lists the cameras; opens and closes them as the kernel asks; converts YUV to NV12 in the limited range of BT.601 and puts it into shared memory; asks for the CAMERA permission when it is needed for the first time |
| Shared memory | `driver/common/camera.hpp` | 4 slots of 4 MB each; woken by futex; the Windows side can only read, and `VirtualProtect` cannot make it writable either; only programs that have consent map it; when the stream ends the memory is given back to the system, and no picture remains |
| Kernel | `src/nt/camera.cpp` | The device `\\.\PntCamera`; only one stream at a time; permissions; announces two device interfaces (KSCATEGORY_VIDEO_CAMERA) |
| Media source | `driver/camera/main.cpp` | About 16 KB, ARM64. A copy for ARM32 can be built too, but **has not been run** |

Converting one 1920x1440 picture takes 150-194 µs on the Mac. The average latency for reading a picture is 1-9 ms (from Android's
timestamp until the program has it). [measured]

## 3. Making Media Foundation use the media source inside the process

- `EnableFrameServerMode` (`HKLM\SOFTWARE\Microsoft\Windows Media Foundation\Platform`): when it is missing or 0, the media source
  is in the program's own process; when it is 1, the way is through the FrameServer service. [static] mfcore.dll
- In a complete start of the phone, `LegacyCameraSecurity.exe` runs every time; if this value **does not exist**, it writes 1, and
  our source then fails with 80070003. It also writes it on a kernel without a camera: drives used with 0.6 and 0.6.1 all have a 1
  in their journal. [measured]
  So the kernel sets it to 0 at the beginning of every session, whatever it was before: our source cannot work in the FrameServer
  service, and nobody would have a reason to want 1.
- Also written anew at every start: the media source's `InprocServer32`, and each camera's `CustomCaptureSourceClsid` and name.
  The content of the registry is "image + our changes + journal", with the journal last, so this step has to be done once more
  after the journal has been read; if a value has not changed, nothing is written to the journal.
  The test `camera` first spoils these values and then begins a new session. [measured]
- When `DeviceCensus.exe` starts for the first time it opens every camera, only to read the formats. Desktop programs therefore
  ask for the user's consent only when they really start taking pictures (Start); programs in an app container ask at
  initialisation. [measured]

## 4. Permissions: who may use the camera

| Check | Where | Explanation |
|---|---|---|
| The `webcam` capability in the manifest | Kernel | Refused without it; checked at every call |
| Windows' master switch and the switch of each app | Kernel; the DLL also asks `DeviceAccessInformation` | The master switch is Allow **and** this app is Allow. Everything else counts as not allowed: not asked yet (Prompt), no value, a value that cannot be read. The Allow of the master switch is written by Windows at the first start [measured] |
| The management policy `AllowCamera` | Kernel, for all programs | Windows itself checks it only on the way through MediaCapture (`MFCaptureEngine.dll`) [static]; programs that use Media Foundation directly get around it, so the kernel also looks at `PolicyManager\current\device\Camera` |
| Android's CAMERA permission | Android app | Android's question appears when pictures are taken for the first time; after a refusal, Windows gets 80070005; it asks again at the next use |

Desktop programs (not in an app container) are not subject to Windows' switches, the same as on a PC; `AllowCamera` and Android's
permission apply to them as well.
With `AllowCamera` = 0, a desktop program gets 80070005 when it reads pictures, and Android's camera is not opened; after the
value is removed, it can read again. [measured]

What the kernel reads is the value that the Settings app writes: `Value` in
`HKCU\Software\Microsoft\Windows\CurrentVersion\DeviceAccess\{Global or the package's SID}\{E5323777-F976-4F5B-9B55-B94699C46E44}`.
It is checked when use is requested and when taking pictures begins, and once more every second while pictures are taken; a
program that no longer asks gets no pictures either after 1.5 seconds. When it is changed to not allowed, the program loses that
memory at the same moment; otherwise it would see the pictures of the next program.

An app cannot write Allow into this value itself: the kernel does not let app containers change the keys that DeviceAccess and
`AllowCamera` are in (02-kernel.md, section 21, test `consent`). [measured]
**What cannot be stopped yet**: programs that go around the kernel and change the session's shared memory directly (02-kernel.md,
section 25). So this switch governs apps that keep to the rules and those that just give it a try; it is not protection against
malicious apps.

**Two mistakes that were found only in an app, both corrected:**

1. The DLL used to call `DeviceAccessInformation.CreateFromDeviceClass(VideoCapture)`. For VideoCapture this version of Windows
   looks up `{E6327CAD-DCEC-4949-AE8A-991E976A79D2}` (the class of audio output devices),
   not the camera. [static] The result was always "nothing has been said", so choosing "No" in Windows had **no effect** on our
   source. [measured] Now it queries by the camera's own class (`CreateFromDeviceClassId`), and only "allowed" counts as consent.
2. An app that has the `webcam` capability, but not yet the user's consent, could open `\\.\PntCamera` directly, without the DLL,
   and start taking pictures. [measured] Now the kernel checks this.

Three ways were tried with two test packages that differ only in one capability - using the device directly, Media Foundation,
MediaCapture: [measured]

| Case | Device used directly | Media Foundation | MediaCapture |
|---|---|---|---|
| No `webcam` capability | Error 5 | 80070005 | 80070005 |
| Has the capability, user not asked yet | Error 5 | 80070005 | Windows shows its question |
| User chose "No" | Error 5 | 80070005 | 80070005 |
| Turned on in Settings | -- | -- | Pictures (`CaptureElement` in XAML) |
| Changed to not allowed during the preview | -- | -- | `Failed` event 80070005, Android's camera closes |

"Camera+" was also tried: with the master switch off, and with only its own switch off, it is 80070005 in both cases, and the
camera was not opened.
"--" marks a cell that was not tried separately. For "device used directly" the kernel test `camera` also covers: no capability,
not asked, about to ask, No, master switch off, allowed, changed to not allowed while pictures are taken, and `AllowCamera`.

## 5. When the camera closes [measured]

| Event | Result |
|---|---|
| The program stops taking pictures | Closes at once |
| Leaving the app with Home (during the preview) | Closed when checked 3 seconds later |
| The Android app goes to the background | Closes within 2 seconds; continues after returning to the foreground |
| The program is killed | Closes within 1 second |
| The program still has the stream open but no longer takes pictures | Closes after 1.5 seconds, opens again when it next takes one |

Pictures are not written to the log or to any file; there are only the photos that the app itself saves.

## 6. The speed of the pictures

| Frame rate range (Camera2) | Per second |
|---|---|
| 7-30 | About 4 (31 pictures in 8 seconds) |
| 15-30 (used now) | About 20 |

"Camera+" drew 299 pictures / 15.1 seconds on the screen, that is 19.8 per second; read directly with Media Foundation, without
the app, it is also about 19.7. [measured] So the app loses no pictures.
**Where the limit of 20 per second comes from is not known yet**: it may be the virtual camera itself. Asking for a fixed 30 when
there is enough light is a later step.

## 7. "Camera+" (`apps/camera`)

The camera app that comes with the system is a Store app; it has no licence and does not open. So we wrote one of our own, with
the toolkit in `apps/common`: the program is 75 KB.

- It gets the pictures with `MediaFrameReader`, turns them itself, reduces them to half size and draws them into a
  `WriteableBitmap`. A photo is simply the next complete picture, so the preview does not stop while a photo is taken.
- Photos are saved as JPEG in `C:\Data\Users\Public\Pictures\Camera Roll` (given by `KnownFolders.CameraRoll`, checked on the
  drive). [measured]
- **The size of a photo is the size of the video stream** (1920x1440 at most), not the full size of the sensor.
- Orientation: photos of the back camera are turned by sensor angle + holding angle, those of the front camera by sensor angle -
  holding angle; the preview is turned by the sensor angle, mirrored for the front camera; photos are not mirrored.
  Of the two cameras with four ways of holding the phone, 7 combinations were checked by the colours in the four corners of the
  photo, and all are correct (the front camera held upright was checked separately, by a screenshot). [measured] The virtual
  machine has no gravity sensor, and the holding angle was written in by the test package; **the part with Android's sensor has
  not been tried**.
- Leaving the page gives the camera back; there is a separate message for a refusal, for use by another program and for no camera;
  after a refusal the last picture is not kept.

Two lessons: in an app, `CreateFile2` cannot open any device (error 4252), `CreateFileW` has to be used; without attention to this
the program silently uses the default angle, which in the virtual machine happens to look right.

## 8. One thing corrected in the kernel along the way

When an app requests the camera, `RuntimeBroker.exe` queries a device object **without a name**. The kernel used to treat this as
"a query without conditions" and returned all devices; RuntimeBroker then accessed a null pointer in deviceaccess.dll and ended,
and the app got 800706BA. Now it returns INVALID_PARAMETER (`src/nt/pnp.cpp`), and the test `camera` has a line for it. [measured]

## 9. Not done yet

| Item | Explanation |
|---|---|
| Real phone | The results in sections 1 to 8 all come from the virtual machine |
| Default settings of MediaCapture | The default is sound and pictures; without a microphone device it fails, and `StreamingCaptureMode.Video` has to be written explicitly. To be looked at again when the sound part has a microphone |
| ARM32 apps | The DLL can be built, it has not been run |
| CameraCaptureUI, using MFCaptureEngine directly | Not tried |
| Video recording, full-size photos, a fixed 30 pictures | Later |
| One irregularity of the test package | After a direct use of Media Foundation had failed, the test package went to the background and was ended by the system 5 seconds later (it did not complete its suspension in time). When left after a preview, it was suspended normally. [inferred] The test package itself did not clean up; this was not cleared up |

## Measured in the merged Android app (2026-12-27, virtual machine)
- On a drive that had been started with 0.6, `EnableFrameServerMode` was 1 (a kernel without a camera lets Windows write it too),
  and the camera reported 80070003; the kernel was changed to write 0 in every session after reading the journal, and since then
  it works. [measured]
- Refusing Android's permission: the program gets 80070005, and the camera was not opened. After two refusals Android no longer
  asks, and the Android app shows an explanation from which the settings page can be opened; after allowing it there, come back
  and try again; Windows does not have to be restarted. [measured]
- Pressing the Windows key, pressing Android's home key, turning off the screen: the camera closes; after returning to the Android
  app the preview continues. [measured]
- "Camera+" with `POCKETNT_CAMERA=pattern` (a picture for tests), started from the shell, shows "The camera does not work:
  80004005" after "Yes" is answered, every time; the kernel received no request to start taking pictures, and did not refuse
  anything. [measured]
  With the same picture, two test programs that are not in an app container (Media Foundation, 1280x960, 1280x720, 640x480;
  MediaCapture taking a photo) both work, so it is not a matter of the size or of the source of the pictures. In the app, with
  Android's camera, it works. For the cause see section 10: FrameServer had run on that drive, and not on this one.
- Opening the camera app from the shell with `launch.exe app://…` returns 0 but does not start it; touching it in the app list
  works; the cause was not looked into. [measured]

## 10. 80004005: Windows had not registered the camera's picture sources (a fault of 0.7, repaired in 0.7.1)

With 0.7 installed on a real phone (Android 17), "Camera+" shows `The camera does not work: 80004005`. It has nothing to do with
the phone, the camera or the version of Android; in the virtual machine the same screen was reproduced in two ways. [measured,
2026-12-27] The repair has not been confirmed on that phone yet.

- To get a preview, an app has to use `MediaCapture.FrameSources`. It lists only cameras that are in
  `HKLM\SOFTWARE\Microsoft\Windows Media Foundation\FrameServer\SensorGroups`; if there are none, the collection is empty, and
  "Camera+" reports this as E_FAIL. [measured]
- This registration is written only by the service FrameServer when it starts (`MFInitializeSensorGroupStore` and others,
  mfsensorgroup.dll). It is a service on demand, triggered through RPC by the first program that uses the camera through it;
  but we make the camera bypass it (`EnableFrameServerMode` = 0, section 3), so on a new drive, or on one updated from 0.6, it had
  never run at all. On the drives used for testing before, it happened to have run, so this was not noticed. [measured + static]
- The identifier of a registration is computed from the device name; the two cameras are always `C1A4EA30…` (back) and `7DC37F0F…`
  (front), the same from one virtual machine to another. The registration stays in the registry and has to be done only once.
  [measured]

The repair:
- `setup.exe` 1.3.3 (the service W10MApps, which runs every time "Start is ready") compares "the cameras present" with this
  registration, and starts FrameServer once if any is missing. Measured: both cameras were registered in 0.2 seconds, and the
  service then stopped by itself, so it does not take up one of the processes for long. If it could not be started (for example
  because the number of processes was used up), it is tried six more times a little later, and again at the next boot.
- "Camera+" 1.0.5: while the registration is not there yet, it shows "Windows is setting up the camera...", and tries again every
  second, for 25 seconds at most; once it is registered, the picture appears by itself. For other errors, it writes after the
  error code which step it was (1 MediaCapture, 2 reader, 3 start, 4 later), and the log has it too.
- `Camera.kt`: at the moment when Android's camera service restarts, `openCamera` throws IllegalArgumentException, and the whole
  Android app exited; now it tries again a little later, as with other failures.
- To reproduce it: delete the two registrations above and the value `SGCH`, then open "Camera+".
