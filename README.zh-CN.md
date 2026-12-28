<p align="center">
  <img src="assets/icon.svg" alt="WinDroid 图标：蓝底上的四块白色方格" width="96" height="96">
</p>

<h1 align="center">WinDroid</h1>

<p align="center">
  在普通的安卓应用里，直接运行未经改动的 Windows 10 Mobile。<br>
  不需要 root，不用虚拟机，ARM64 代码直接在处理器上运行。
</p>

<p align="center">
  <a href="README.md">English</a> ·
  <b>简体中文</b> ·
  <a href="docs/building.md">构建</a> ·
  <a href="KNOWN-ISSUES.md">已知问题</a> ·
  <a href="CHANGELOG.md">更新记录</a>
</p>

---

> **感谢 Everett 的 [PocketNT](https://github.com/everettjf/PocketNT)。** WinDroid 的内核是它的修改版，没有 PocketNT 就没有 WinDroid。

WinDroid 在安卓手机上启动 ARM64 版的 Windows 10 Mobile（版本 10.0.15254）：从第一个系统服务，到“开始”屏幕、设置和应用。
微软的程序原样运行，直接跑在手机的处理器上。被替换的只有它们下面的那一层：一个用户态的 NT 内核，
由 [PocketNT](https://github.com/everettjf/PocketNT) 派生而来，在应用的沙盒里回答它们的系统调用。

> **开发中，供学习研究。** 还有不少毛病。本仓库和由它构建的 APK **不含任何微软的软件**：Windows 10 Mobile 的文件要由你自己准备，
> 见 [Windows 镜像](docs/windows-image.md)（英文）。

## 演示

<p align="center">
  <a href="https://www.youtube.com/watch?v=oISihAvO2KA">
    <img src="assets/demo.jpg" alt="视频：Windows 10 Mobile 在安卓应用里启动，然后是开始屏幕、设置和应用" width="600">
  </a>
</p>

<p align="center">
  <a href="https://www.youtube.com/watch?v=oISihAvO2KA">在 YouTube 上观看视频</a> · 在 Android 16 虚拟机上录制
</p>

| 开始屏幕 | 所有应用 | 设置 |
| --- | --- | --- |
| <img src="assets/start.jpg" alt="带磁贴的开始屏幕" width="240"> | <img src="assets/apps.jpg" alt="所有应用的列表" width="240"> | <img src="assets/settings.jpg" alt="Windows 的设置" width="240"> |

| 文件资源管理器 | 照片+ | 计算器+ |
| --- | --- | --- |
| <img src="assets/explorer.jpg" alt="文件资源管理器" width="240"> | <img src="assets/photos.jpg" alt="本项目的照片应用" width="240"> | <img src="assets/calculator.jpg" alt="本项目的计算器" width="240"> |

## 能用什么

| 方面 | 现状 |
| --- | --- |
| **系统** | 系统服务、账户、`lsass`、COM 与 RPC、首次设置向导；微软自己的外壳：开始屏幕、应用列表、任务切换器、触摸键盘；英文和简体中文 |
| **内置 ARM64 应用** | 设置、文件资源管理器、存储、Cortana 的搜索页、获取帮助 |
| **本项目的应用** | 计算器+、照片+、记事本+、时钟+、相机+、浏览器+：[`apps/`](apps) 里的小型 ARM64 应用，因为微软自己的版本来自应用商店 |
| **你自己的应用** | ARM64 和 ARM32 的安装包（`.appx`）：在 Windows 里打开开发者模式后，从文件资源管理器安装 |
| **ARM32 程序** | 通过指令翻译运行（[dynarmic](kernel/third_party/dynarmic)），只有这一种情况会翻译指令 |
| **图形** | 微软的合成器和 Direct3D，用它自带的软件渲染（WARP）；开始屏幕可以改由手机显卡经 Vulkan 绘制，默认关闭 |
| **手机功能** | 触摸、按键、网络、声音、相机、电量、时区；Windows 的文件夹会出现在安卓的“文件”应用里 |
| **运行** | 切到后台继续运行，从通知里正常关机，更新后文件和设置都在 |

**不能用的：** 微软应用商店里的应用，以及预装的商店应用（闹钟和时钟、计算器、Excel、照片、Word 等）。Windows 启动它们时要核对许可证，
而许可证只有商店发放，WinDroid 不绕过这项检查。电话、短信和蓝牙不在目标之内。完整列表见 [KNOWN-ISSUES.md](KNOWN-ISSUES.md)（英文）。

**在哪里测试过：** 经常在 Android 12 和 16 的虚拟机上测试。真机还很少：一部 Android 17 的 Galaxy S26 能到开始屏幕。欢迎反馈。

## 原理

Windows 10 Mobile 和安卓手机同为 arm64 架构，所以只需要替换内核。

- **真实的进程。** 每个 Windows 进程都是应用沙盒里的一个 Linux 进程，它们共用的内核状态放在共享内存里。
- **系统调用。** Windows 代码里的每条 `svc` 指令会触发一个信号，由同一进程内的内核回答。调用号从 Windows 自己的 DLL 里读取。
- **微软的外壳。** 这个系统的状态栏、导航栏和开始屏幕都属于 `dwm.exe`，所以它原样运行。
- **设备。** 手机的屏幕、触摸、扬声器、相机和电池，以 Windows 自己的设备的形式交给它。

详细设计见 [docs/DESIGN.md](docs/DESIGN.md) 和 [docs/research](docs/research)（中文），概览见 [docs/architecture.md](docs/architecture.md)（英文）。

## 要求

| | |
| --- | --- |
| **手机** | arm64，Android 12 或更高 |
| **内存页** | 4 KB。16 KB 内存页的手机不能运行 Windows，应用启动时会说明 |
| **剩余空间** | 约 4 GB：Windows 占 2 GB，解包期间安装包另占 0.5 GB |
| **安卓的一项设置** | 开发者选项里的“停止限制子进程”。应用会带你过去；不打开也能用，只是同时能开的应用少一些 |
| **Windows** | 用 Windows 10 Mobile 10.0.15254 ARM64 的文件做成的包（[制作方法](docs/windows-image.md)） |

## 开始使用

1. 构建应用（[docs/building.md](docs/building.md)），或者从 [APK 工作流](../../actions/workflows/apk.yml)的运行结果、[发布页](../../releases)下载 APK。里面没有 Windows。
2. 在电脑上把 Windows 文件做成包（[docs/windows-image.md](docs/windows-image.md)），复制到手机。自己构建应用时，也可以把包直接放进 APK。
3. 打开 WinDroid，按引导解除安卓的子进程限制，然后选择这个包。
4. Windows 启动并完成自身的设置，需要一到三分钟。最初几页会询问语言、地区和微软的许可条款，请你自己阅读并决定。

操作和普通手机一样。屏幕底部是返回、开始、搜索三个键，长按返回键显示打开的应用。安卓通知里的“关机”会正常关闭 Windows。

## 安全

Windows 10 Mobile 已经多年没有安全更新。它的程序只有这个安卓应用的权限，但在 Windows 内部，它自己的权限边界只实现了一部分。
不要用它登录账号、输入密码，或打开不信任的网页。见 [SECURITY.md](SECURITY.md)（英文）。

## 仓库结构

| 目录 | 内容 | 语言 |
| --- | --- | --- |
| [`kernel/`](kernel) | 用户态 NT 内核，图形、声音、相机、Wi-Fi 的驱动，以及测试 | C++、C |
| [`app/`](app) | 安卓应用 | Kotlin |
| [`crates/`](crates) | `w10m-image` 组装系统盘，`w10m-pack` 打包和解包，以及屏幕、声音、相机的本机部分 | Rust |
| [`apps/`](apps) | 本项目运行在 Windows 里的程序 | C++ |
| [`provision/`](provision) | 记录首次启动的工具 | C、shell |
| [`scripts/`](scripts) | 签名、检查 | shell |

`w10m`、`run.w10m.app` 这些名字来自项目改名之前。

## 致谢

- [PocketNT](https://github.com/everettjf/PocketNT)（作者 Everett）：`kernel/` 是它的修改版。没有它就没有 WinDroid。
- [iDroid](https://github.com/tiann/iDroid)：用同样的办法在安卓上运行 iOS，本项目的思路和工程配置都参考了它。
- [dynarmic](https://github.com/Vita3K/dynarmic) 及其依赖（ARM32 代码），[zlib](https://zlib.net) 和 [liblzma](https://tukaani.org/xz/)（打包）。各自的协议见 [THIRD-PARTY.md](THIRD-PARTY.md)。

## 法律说明

WinDroid 不含微软的代码和文件，不修改微软的文件，不伪造许可证，不绕过版权保护。Windows 是微软的软件，适用微软的许可条款：
你是否有权使用这些文件、是否遵守这些条款，由你自己负责。

WinDroid 是独立项目，与微软、谷歌没有关系，也没有得到它们的认可。Windows 是微软公司的商标，Android 是 Google LLC 的商标。

## 开源协议

[GNU 通用公共许可证第 3 版](LICENSE)，与内核所派生的 PocketNT 相同。发布基于 WinDroid 的作品时，必须使用同一协议并提供源代码。
第三方代码保留各自的协议（[THIRD-PARTY.md](THIRD-PARTY.md)）。
