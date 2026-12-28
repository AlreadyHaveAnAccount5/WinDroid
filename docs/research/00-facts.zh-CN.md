# 00 已验证的事实与环境

[English](00-facts.md) · **简体中文**

## 目标
WinDroid 是一个普通 Android App（无 root、无虚拟机、ARM64 代码不经过 CPU 模拟），启动未修改的 Windows 10 Mobile ARM64 10.0.15254，
进入 Start 并运行内置 UWP。仅供个人学习研究。内核层基于 PocketNT（用户态 NT 内核 + win32k）改造，适配 15254。

## 目录
- 代码：`kernel/`（C++，由 PocketNT 派生）、`crates/`（Rust）、`app/`（Kotlin）、`apps/`（自己写的 Windows 应用）、`provision/`（预先完成第一次启动，见 06）。文档：`docs/`。
- `work/`：构建时的输入和输出，不在仓库里。`work/features/` 是功能清单（`DeviceImaging` 里的 `*FM.xml`）；`work/cabs/<包名>/` 是解开的系统包，每个 cab 一个目录（10904 个文件，2.9 GB）；
  `work/rootfs`、`work/build`、`work/pack`、`work/symbols` 见各篇。

## 系统包（15254.0）
- 不是可直接启动的镜像，而是 347 个 CBS/SPKG cab；rootfs 与注册表 hive 要自己组装。
- `update.mum` 的 `<file name= cabpath= hash=>` 给出每个文件的目标路径。875 个 `.manifest` 全部是 `DCM\x01`+PA30 差分压缩，
  基准文件在 wcp.dll 的资源里；注册表键在这些 manifest 里。
- 核心包：`microsoft.mobilecore.prod.mainos`（1.58 GB，ARM64 System32 + ARM32 SysArm32）、`Microsoft.MainOS.Production`。
- ARM64 原生：`Programs/Start/starthost.exe`、SystemSettings、SearchUI（Cortana）、LockApp、FileExplorer、FilePicker、
  dwm、sihost、csrss、services、lsass、svchost、RuntimeBroker、WWAHost、CloudExperienceHost、oobe。
- 只有 ARM32（Thumb-2）：所有 `*.guest` 包：计算器、闹钟、Edge、Store、照片、地图、Office、XNA、Silverlight，以及若干 CPL 设置页。
- 屏幕资源：Res_1440x2560；语言 en-US。

## 测试环境（Android 16 虚拟机，内核 6.12，宿主 Apple M4）
- 实测：页 4K；VA 39 位（mmap 到 2^38 可用，2^39 起失败）；低地址 0x10000 起与 0x7ffe0000 可映射；RWX 匿名映射可用；
  seccomp TRAP 正常，`x18` 在陷入时保留；`mrs pmccntr_el0` → SIGILL（可接管）；`cntvct_el0` 可读（24 MHz）；`brk` → SIGTRAP。
- **无 AArch32**：ID_AA64PFR0.EL0=1，32 位 ELF 报 not executable。ARM32 代码无法在这个虚拟机里原生执行。
- SELinux 为 Disabled，adb shell 的权限比 App 宽：凡依赖权限的结论，都注明是否在 App 沙盒内验证过。
- 虚拟机的 GPU 是 angle（软件或转译），所以先用 WARP。

## 决策
- **ARM32 应用用指令翻译运行**，因为测试环境和新手机的 CPU 都没有 AArch32。Start 与全部 ARM64 代码必须原生执行。方案见 `04-arm32.md`。
