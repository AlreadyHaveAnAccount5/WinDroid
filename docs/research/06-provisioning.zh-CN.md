# 06 首次启动预配（M7）

[English](06-provisioning.md) · **简体中文**

范围：15254 ARM64 第一次启动时，Start、“设置”、内置应用和框架包怎样被登记，谁启动这些步骤，它们需要什么；
中断后怎样继续；进程数。原则：数据库只由微软自己的代码写，不手写任何一行，不改微软的文件，不加根证书。

标记：**【测】** 在 VM 上运行时看到；**【证】** 在二进制、注册表或清单里直接看到；**【推】** 由证据推断，没有验证。
十六进制数是 RVA。单次测量注明次数；没有注明的都是同一现象至少看到两次。

## 1. 结论

1. **全部由系统自己登记，不需要手写数据库。**【测】首次启动后 pacman 有 53 个应用（含 Start）；AppPreInstaller 处理完 47 个
   `MPAP_*.provxml` 后，StateRepository 有 133 个包、91 个应用、38 个默认磁贴，“设置”（`2a4e62d8-8809-4787-89f8-69d0f01654fb`）在内。
2. **登记框架包和 ARM32 应用包不需要执行 ARM32 代码。** 见 3.3。
3. **六个包没有登记**，都是 `0x800B010A`（证书链到不了受信任的根）：CloudExperienceHost、AAD.BrokerPlugin、MiracastView、DevicesFlow、
   MicrosoftEdge、PrintDialog。按决定保持原样，理由见第 5 节。这只在开发者模式关着时成立，所以它要等 AppPreInstaller 结束后才能打开（第 5 节末尾）。
4. **中断后能自己补完。**【测】安装中途全部进程被杀 8 次，第二次启动后每次都是 133 个包、91 个应用（6.3）。Windows 会从第一个文件重新开始。
5. **安装约 70–100 秒，不使用网络**，也不受内存占用影响（6.4–6.6）。
6. **商店应用没有许可证，不能启动**；登记不受影响（第 4 节）。
7. **正常启动的进程数达到目标**：峰值 24、稳定后 20（不含外壳的应用），当时没有合并任何 svchost 组。2026-12-27 起合并三组，见 7.4。

## 2. 流程

### 2.1 Start 和其它原生应用（pacman）

```
StorSvc 发布 WNF 41c61d22a3bc5075（关键服务就绪）
 └ TaskSchedulerSvc，计划 {0DBA98E3-25D0-4216-AE1C-453FF88A277D}
    └ LaunchAppSvc ─ 自己的 chamber（lowbox 令牌）─> PhoneProvisioner.exe
       └ mxipcold_*.provxml ─ configmanager2 的 CSP ─> pacmanserver（StartHostPackMan.xml 等）＋ tiledatamodelsvc
          └ 发布 WNF_DEVM_PROVISIONING_COMPLETE 0c900b29a3bc0875，写 ColdBootDone=1
```

- 【测】干净的盘上约 12–14 秒后完成。
- 【测】PhoneProvisioner 的退出码是 `0x80070002`，但预配已完成，完成状态也已发布。【推】原因是 provxml 提到的几个文件不在任何包里
  （`SoftAPPackMan.xml`、`SpeechCPL.xml`、`ZunePackMan.xml`、`NocenterSettingsPackMan.xml`）；没有逐个证实。
- 不需要我们自己启动 PhoneProvisioner，系统的计划会启动它。

### 2.2 “设置”和其它 AppX 包

```
oobe.exe（oobeeng.dll）─ CreateProcessInChamber ─> AppPreInstaller.exe
 └ 每个 MPAP_*_*.provxml：DMProcessConfigXML ─> AppInstallCSP.dll ─> AppXSvc（wsappx）
    ├ StateRepository（Machine、Deployment）
    ├ 磁贴：tiledatamodelsvc（vedatamodel.edb）
    ├ 许可证（第 4 节）
    └ 防火墙规则：MpsSvc ─> BFE ─> 内核的 WFP
```

**安装顺序**【证】【测】：按目录，目录内按文件名。顺序由 AppPreInstaller 决定，没有改动。
个数是 `core` 的，共 47 个；`full` 在最后一个目录多 6 个（Docking、WindowsFeedbackHub、OneDrive 和三个 MSN），共 53 个，还没有用 `full` 测过。

| 目录 | 个数 |
|---|---|
| `Programs\CommonFiles\Provisioning\Framework\Microsoft` | 1（VCLibs.120.Phone） |
| `Programs\CommonFiles\Provisioning\Microsoft`、`\OEM` | 5 + 2 |
| `Windows\System32\Provisioning\Microsoft` | 4 |
| `Windows\SysArm32\Provisioning\Microsoft` | 35 |

**“设置”是最后一个**（`SysArm32\…\MPAP_systemsettings_001.provxml`）。其它 .NET Native 和 VCLibs 框架包在它们之前已由系统登记。

**退出码**【证】【测】：某个文件失败时，AppPreInstaller 在这个文件停下（0x7728）并返回它的错误。单个包登记失败**不算**文件失败，
那六个包之后的文件照常处理。全部处理完时，本镜像上返回 `0x80070002`，因为循环之后要打开 `HKLM\Software\Microsoft\ADC`，而这个键不存在。

**结束标志**【证】：AppPreInstaller 结束时发布 WNF 状态 `11900b29a3bc5875`，数据是 4 字节结果码，成功和失败都会发布。
oobeeng 只等待进程结束，**不看退出码**（29d08）。

## 3. 登记结果

### 3.1 怎样核对的
两种方法，结果一致：

1. **微软自己的接口**【测】：客体程序 `provision/guest/apps.c` 在安装后的第二次启动里通过 COM 询问 pacmanserver（`IPMEnumerationManager`）。
   它列出 89 个产品，与数据库 `Xap` 表的 89 行逐个相同（按产品 ID 比较），Start 和“设置”都在内，状态 1；
   只有 Skype 的状态是 10，原因见 3.3。89 和 91 的差别：有的包有两个应用，产品按包计算。
2. **数据库的副本**：`provision/report.py` 和按表比较，用于下面的包、应用和磁贴的个数。

### 3.2 已登记
【测】一次完整安装后的 StateRepository（多次运行相同）：

| 种类 | 个数 | 由谁登记 |
|---|---|---|
| 原生应用（PackageType 16），含 Start | 53 | PhoneProvisioner ─> pacmanserver |
| 主包（1） | 36 | AppPreInstaller ─> AppXSvc |
| 框架包（2） | 7 | 同上 |
| 资源包（4）、捆绑包（8） | 12、25 | 同上，随主包 |

共 133 个包、91 个应用（43 个包族）、38 个默认磁贴。所有包的 `DeploymentState` 是 2，`PackageStatus` 是 0。

| “设置”和框架包 | 状态 | 签名来源 |
|---|---|---|
| `2a4e62d8-8809-4787-89f8-69d0f01654fb` 10.0.15254.0（“设置”） | 2 / 0，1 个应用，1 个磁贴 | 3（系统） |
| `Microsoft.VCLibs.120.00.Phone` 12.0.30113.0 arm | 2 / 0 | 2（商店） |
| `Microsoft.VCLibs.140.00` 14.0.24123.0 arm | 2 / 0 | 2 |
| `Microsoft.NET.Native.Framework.1.1` 1.0.23115.0、`1.3` 1.3.24201.0 arm | 2 / 0 | 2 |
| `Microsoft.NET.Native.Runtime.1.1` 1.1.23118.0、`1.3` 1.3.23901.0、`1.4` 1.4.24201.0 arm | 2 / 0 | 2 |

完整的表由 `python3 -I provision/report.py C盘 StateRepository-Machine.srd` 打印。

### 3.3 ARM32 包
【测】7 个框架包和多数主包是 ARM32（`arm`）。登记它们时启动的进程全部是 ARM64 的系统程序（svchost、ByteCodeGenerator、
DllHost 等，都在 `System32` 或 `Programs`），日志里没有 WOW64，也没有任何 ARM32 映像。**所以登记不需要执行 ARM32 代码。**

例外是登记**之后**的一步，只涉及 Windows Phone 8 的包（本镜像里是 Skype）：DeploymentExt.dll 要运行 ARM32 的 `mdilbinder.exe`。
早先的内核没有报告支持 ARM32（系统信息类 0xB5），所以它去 `SysWOW64` 找这个程序而失败，Skype 在列表里一直是 “Pending”【测】。
内核报告支持 ARM32 之后，`SysArm32\mdilbinder.exe` 能运行，以 0 结束，Skype 不再是 “Pending”【测】。但那是在 oobe 已标为完成的调试盘上，
由脚本以 SYSTEM 启动 AppPreInstaller。**用户的首次启动里它不运行**：oobe 启动安装程序的 35 次记录里一次也没有，`AppRepository\Packages\…Skype…\TempNI` 建好后是空的【测】。
原因是微软的规则（AppInstallCSP.dll 9fef8，`CheckDeferMdilBind`）【证】：首次设置没有完成时（WNF 状态 `418a063ea3bc3875` 没有值），只有固定在 Start 上的应用当时就绑定，其余的推迟；
推迟的由 pacmanserver.dll 的 `BindDeferredMdilBinaries` 补做。【推】手机上也是这样。补做的时候在许可页之后，那一页留给用户，所以没有看过。
Skype 是商店应用，没有许可证，【推】仍然启动不了，没有单独试过。

## 4. 商店应用的许可证

从商店来的应用启动时需要许可证，许可证只有微软的商店能给。WinDroid 不绕过这一点：不改微软的文件，不提取密钥，不伪造许可证，内核对 `NtQuerySystemInformation` 的 0x86 类回答“不支持”。
所以 26 个商店应用能登记、不能启动（`0xC03F6508`）；系统自带的应用（“设置”、Cortana、LockApp 等 10 个）和框架包不需要许可证。微软随应用带来的许可证文件原样留在镜像里，不作修改。

### 4.1 安装时的控制台程序
- `ByteCodeGenerator.exe`（每次安装 11 次）、`hubtilerestorehost.exe` 等是控制台程序。【测】以前它们都以 `0xC0000142` 结束，登记照常继续。那是我们内核的错误，不是手机的行为：
  手机没有 conhost.exe，控制台在 csrss 里（[02-kernel.md](02-kernel.zh-CN.md) 第 20 节）。改正后都以 0 结束。
- 以前看到的 `0x8000FFFF` 是另一个原因，见 6.4。ByteCodeGenerator 只预先编译 JavaScript，【推】失败时应用第一次启动会慢一些。

### 4.2 `signed.tsv` 必须随镜像发布
有的系统服务只在受保护的进程里工作（DESIGN.md 3.7b）。【测】`signed.tsv` 不在盘的旁边时，内核以无保护方式启动进程，这样的服务启动后就停止，登记应用的 AppXSvc 一直等它
（等了 290 秒仍没有结束），PhoneProvisioner 也就一直等待，**第一次启动永远不会完成**。

## 5. 六个包与代码完整性选项（0x67）

**决定：内核对 `NtQuerySystemInformation` 0x67 继续回答 0，`MS_CODEINTEGRITY_TEST` 不进镜像，六个包保持未登记。**
规则是看启动配置，而启动配置没有打开测试签名或飞行签名。理由：

- 【证】EFIESP 的 BCD 没有 `16000049`（testsigning）、`1600007e`（flightsigning）、`16000048`（nointegritychecks）；875 份清单也都不设置。
- 【证】整个构建里的 ci.dll 只在 `Microsoft.MS_CODEINTEGRITY_TEST.MSN.{MainOS,UpdateOS}` 里有，是测试版：它不看启动项就报告飞行签名，还会让 wintrust 接受微软的测试根证书。我们不要这个结果，所以镜像不含它，内核也不照它回答。

**基本功能是否需要这六个包**【证】（在全部程序里搜索包名和 `ms-cxh:` 地址；没有逐个操作验证）：

| 程序 | 用到的地方 |
|---|---|
| oobe（oobeeng.dll） | CloudExperienceHost 只用于测试页（`ms-cxh://test`）和零售演示（`ms-cxh://FRXRDXMOB`） |
| Start（SharedStartModel、startuiwinrthelpers） | 六个包只出现在按应用 ID 列出的名单里，没有打开它们的地址 |
| “设置” | 工作账户的连接和 PIN（SignInOptions_Mobile、UserAccount、WorkAccess）；微软账户的 `MOSETMSALOCAL` 和重置 PIN 的 `MSAPINRESET`；“关于”页的零售演示 |
| 外壳 | DevicesFlow：连接设备的浮出界面（ShellChrome）；PrintDialog：打印；MicrosoftEdge：打开网页链接 |

所以 oobe、Start 和“设置”的基本功能不需要 CloudExperienceHost 或 AAD.BrokerPlugin；缺少的是工作（AAD）账户、微软账户的上述两个步骤、浏览器、打印和投屏。

没有验证：零售版 ci.dll 会报告什么（这里没有）。

**开发者模式会改变这个结果**【测，2026-12-27】：同一个 0.7 试验镜像的首次启动，只改 `AllowDevelopmentWithoutDevLicense`。

| 值 | 结果 |
|---|---|
| 1（当时的试验镜像里就有） | 没有一个 `0x800B010A`；AAD.BrokerPlugin 登记成功，另外五个后来以 `0x800413A0` 失败（windows.repositoryExtension 扩展登记不了） |
| 0 | `0x800B010A` 又出现，133 个包与正常安装完全相同 |

所以镜像不能带这个值，写 0 也不行（0 表示用户关掉了）；由 `setup.exe` 在 Windows 自己的部分装完以后打开，`w10m-image verify` 见到镜像里有值就失败。
用这样的镜像（0.7，`setup.exe` 1.3.2）测过一次，安装在“设置”的磁贴处被中断【测】：中断后 133 个包、12 次 `0x800B010A`；下一次启动先在模式关着时补上“设置”，再打开模式，再登记我们的六个应用，共 139 个包，被拒绝的六个都不在内。
还不知道：完整安装之后，模式已经打开，如果安装程序再运行一次，六个包里会不会有一个登记进去（AAD.BrokerPlugin 很可能会，这是推论）。上面那次没有出现这种顺序：oobe 在打开模式之前已经记下安装结束，之后的两次启动都没有再启动安装程序。

## 6. 中断与第二次启动

### 6.1 Windows 的做法
【证】AppPreInstaller 自己不记录做到哪里，记录在 oobe（oobeeng.dll 2a860，`ConnectToAppInstallerThread`）：
1. `HKLM\SOFTWARE\Microsoft\Shell\OOBE` 的 `AppInstallerCompleted` 不为 0：什么也不启动。
2. 否则，如果它正在运行（互斥体 `PACMAN_PREINSTALLER_NAMED_MUTEX`）就等它；结束状态（2.2）是 0 就算完成；其它情况启动它。
3. 它结束后 oobe 写 `AppInstallerCompleted`=1，**不看退出码**。【测】两块运行过外壳的盘上都有这个值。

【测】oobe 在区域页按“下一步”之后约 11～14 秒启动安装程序（两次），在欢迎页上从不启动。中断后 oobe 回到许可页，在自己启动 2 秒后就再次启动安装程序（只测过一次）。

所以**只有第一次安装被中断时才会再运行**，从第一个文件重新开始，已登记的包很快通过。oobe 还没有完成但安装已结束的手机不会重复安装。

### 6.2 `0x86000005`：注册表链接（已修正）
- 【测】现象：第二次启动时，AppPreInstaller 在第一个文件就返回 `0x86000005`。**与中断无关**，第一次完整安装之后也一样。
- 原因：`HKU\<SID>\Software\Classes` 是指向 `HKU\<SID>_Classes` 的链接。内核的日志没有记下“这个键是链接”，
  所以只有创建它的进程知道。其它进程把子键建在链接本身下面，成了易失键，关机后消失，其中有 70 个 `AppContainer\Mappings` 键。
  之后 profapi（序号 104）返回 `0x80070002`，configmanager2 把它变成 `0x86000005`（“某个命令失败”）。
- 【测】修正后（`registry.cpp`，测试 `link`）：第二次运行处理完全部文件，91 个应用。
- 用旧内核第一次启动过的盘，丢失的键不会自己回来【推】，要用新盘测试。

### 6.3 安装中途全部进程被杀
【测】每次用新盘，在 AppPreInstaller 启动若干秒后对全部进程发 SIGKILL，再启动一次并让它装完，共 8 次：

| 被杀时刻（秒） | 当时的应用数 | 第二次启动之后 |
|---|---|---|
| 3、8、14、20 | 59、64、67、68 | 91 |
| 27、35、45、58 | 71、80、87、88 | 91 |

- 8 次的 133 个包、91 个应用的名称和状态都与一次完整安装相同，38 个默认磁贴；没有崩溃，数据库没有坏页
  （只有 ESE 的临时文件 `tmp.edb` 有，它每次重建）。
- 以前的内核有两个错误会在这里丢失应用，都已修正：ESE 数据库页的写时复制（丢过 Wallet），ALPC 消息没有编号（DcomLaunch 崩溃）。
- 8 次不能证明永远不会丢失。Windows 没有逐个应用的完成标记，唯一的检查是完整的清单（`report.py`）。

**有一种情况会丢失应用**【测，2026-12-27 的内核，core】：
Windows 先写应用的磁贴，之后才结束 StateRepository 里的登记。“设置”的磁贴在轮到它之后 0.10～0.23 秒写下；写下后 150 毫秒以内被杀就丢，300 毫秒时不丢。
- 下一次登记碰到旧磁贴而失败：`0x80070127` “Adding a tile failed”，包的结果是 `0x80073CF6`。再试一次就成功，在同一次启动里也可以。
- 从 `C:\Windows\SystemApps` 登记的系统应用，安装程序每次运行只试一次。`POCKETNT.SETUP` 之后登记的 9 个，在写磁贴时被杀都会这样失败（LockApp 在它之前）。
  这时最后一个应用缺少，而安装程序仍以平常的 `0x80070002` 结束。
- 从安装包来的应用会自己回来：Windows 先接着装被中断的那一个，失败一次，随后安装程序再装成功。6 个都是：CommsPhone、ZuneMusic、Word、照片、相机、商店。
- 10 个系统应用都不能卸载（`IsUninstallable` 都是 0；另外 15 个是 1），所以缺少就一定是丢失。
- 修复由服务 W10MApps 做，见 DESIGN.md 3.9 和 02-kernel.md 第 5 节。

**已知现象：第二次运行会丢失系统应用的旧式链接登记。**【测】`XapExtension` 表完整安装后是 87 行；中断后再装是 84 或 85 行，少
`ms-cortana:`、`ms-contact-support:` 和文件资源管理器的一个文件类型。完整安装之后（没有 oobe 的标记）再运行一次则是 71 行，“设置”的 13 个 `ms-settings…` 也没有了。
- 【证】原因在 pacmanserver.dll 的 `CPMProtocolDEHExt`（e3690、e3470）：协议现在的处理者是系统自带应用时就跳过登记。重复登记时处理者正是这个应用的旧记录，
  而旧记录随后被删除。没有看到内核的影响；【推】手机在同样的时刻断电也一样。没有手机可以对照。
- 【测】**没有发现影响**。在一块缺少这些行的盘上（调试盘的副本）：操作中心的“所有设置”、长按 Wi-Fi、应用列表里的“存储”都打开了正确的页面；
  “设置”里的“获取帮助”启动了 ContactSupport.exe（它是 32 位 .NET 程序；从 12 月 26 日下午的内核起能画出自己的页面，见 04 文档 §5.1）。【证】启动器（Windows.System.Launcher.dll）也查询 StateRepository 的 `Protocol` 表，这个表没有变化。
  没有试过：用那个文件类型打开文件夹（`LaunchFolderAsync`），以及 `ms-cortana:`。
- 决定：保持 Windows 的做法，App 不因此重置盘，因为那样会丢掉用户在 oobe 里已经做的回答。

**“全部装完”的判断**：AppPreInstaller 自己结束（不是被信号结束），并且
`Data\ProgramData\Microsoft\Windows\AppRepository\PACKAGES\2a4e62d8-…`（“设置”，清单的最后一个）存在。
【测】8 块中断的盘上都没有这个目录，11 块完整的盘上都有。退出码不能用：正常结束和失败都可能是 `0x80070002`。
它只表示清单处理到了末尾，不表示每个包都在：最后一个应用自己丢失时也是如此。2026-12-27 起由服务 W10MApps 检查，全部都在才写 `AppsComplete`。

### 6.4 有时每一步都停 15 秒（已修正）

【测】有些启动里安装要 5 分钟以上，另一些只要约 70 秒，配置完全相同。原因有两层，都已在代码中看到并用测试证实：

1. **为什么停**【证】【测】：psmserviceexthost.dll 的 `RmpEnforcementApplyLimitsProcessHost`（e880）对策略为 `EmCreateProcess` 的后台进程依次调用
   `NtSetInformationProcess` 0x12（优先级）、0x27（页优先级）、0x21（I/O 优先级），第一个错误就放弃。我们的内核没有 0x27，
   进程因此在第一条指令之前以 `0x8000FFFF` 结束，execmanserver 之后的请求最多等 15 秒（4535c）。
2. **为什么只是有时**【证】【测】：rmclient.dll 里“策略表已加载”的标志（对象偏移 0x18，对象在 e130 建立）从不初始化，留下堆里原来的内容。
   碰巧不为 0 时策略表是空的，第 1 点的调用就不会发生。这是微软代码的行为，没有修改；手机上【推】通常是 0，即策略已加载。

内核现在有这两个类（0x21、0x27）。验证（两种情况都由私有测试选项强制为“策略已加载”，这个选项不在产品里）：

| | 五次完整安装的时间（秒） | 停 13 秒以上的次数 | 应用 |
|---|---|---|---|
| 有这两个类 | 71、74、70、75、99 | 0；第五次有一处 14 秒，由几段 4–7 秒的停顿组成，不是这种等待，原因没有查 | 每次 91 |
| 没有这两个类 | 357、355、339、332、337 | 每次 18 或 19，都有 7 个进程以 `0x8000FFFF` 结束 | 每次 91 |

日志里区分两种启动：`execmanserver` 请求资源集时策略类型是 `0xF`（已加载）还是 `0xFFFFFFFF`（空）。

### 6.5 内存和设备等级
【测】**对安装没有影响**：私有测试选项把物理内存占用报告为 80 % 和 96 %，安装用 77 秒和 76 秒，都是 91 个应用。
另一次 96 % 的运行在资源管理器里设了断点（psmserviceexthost.dll 35dc8）：它确实每秒得到最高的级别 4，安装仍然完整。
没有测试：这种占用下的 Start 和前台应用。

- 【证】资源管理器的阈值（默认值，注册表里没有覆盖）：物理内存 75 / 90 / 95 %（高 / 很高 / 临界），提交量 50 / 70 / 90 %。
  数值来自 `GlobalMemoryStatusEx` 和 `NtManagePartition`。
- 【证】按总内存分的设备等级有两张表。旧表（`System\ResourceManager\TierThresholds`，界限 644 / 1413 / 2245 MB）有 4 级，
  新表（`System\ResourcePolicyStore`，界限 644 / 1413 / 2245 / 3076 / 6460 / 13162 MB）更细。

| 设备 | 旧表 | 新表 |
|---|---|---|
| 我们的虚拟机，5988 MB | 4 级 | 5 级 |
| 950 XL，3 GB | 4 级 | 4 级 |

新表中这两级有 10 个值不同，例如前台应用的 `CommitTarget` 是 2048 MB 而不是 1536 MB，`InitialCommitEstimate` 是 1024 而不是 768 MB。

### 6.6 网络
【测】安装过程**不使用网络**：274 份运行日志（多数是完整或中断的安装）里没有一次域名查询，也没有一次连接。
没有任何网络接口、所有连接都被拒绝时，一次完整安装用 59 秒，133 个包、91 个应用，与有网络时相同。

### 6.7 用户的更改在被强行结束后还在不在（2026-12-27）
Android 随时会用 SIGKILL 结束全部进程，所以只有已经写进文件的东西才留得下来。以下用调试盘（已过 oobe）。

**会丢的只有一种：卸载应用时从应用列表里删掉的那一行。**

| 数据库 | 更改 | 被杀之后 |
|---|---|---|
| 磁贴和应用列表（`TileDataLayer\Database\vedatamodel.edb`，tiledatamodelsvc） | 从 Start 取消固定、改变磁贴大小 | 还在【测】 |
| 同上 | 卸载应用 | **丢失**，等 60 秒、2 分钟也一样【测】（Excel、Clock+、电影和电视） |
| 应用包（pacman.edb） | 全部 | 每次提交都立即写盘【证】；卸载一次时测过【测】 |
| StateRepository、通知（SQLite） | 卸载应用 | 2 秒内写进文件【测】 |
| 联系人、日历（Unistore，`store.vol`） | | 延迟提交，最多 120 秒【证】，在日志文件的时间上见过一次【测】：**最后 2 分钟的更改可能丢失**。没有用真的联系人试过，“人脉”在那块盘上打不开 |
| WebCache | | 代码里是没有时限的延迟提交【证】，没有测 |
| SettingSync | | 没有测；没有登录账户，第一次启动以后没有写过 |

**原因**【证】【测】：tileobjserver.dll 的提交都是立即写盘的，只有 `CDBManager::DeleteTile` 例外：它在事务之外调用 `EdbTable::Delete`，
后者用 `JET_bitCommitLazyFlush`，也不给时限。记录只在进程的内存里，直到下一次有磁贴被更改（之后改了一个磁贴的大小，删除就留下来了【测】），或者数据库关闭。
数据库在 Start 结束 30 秒后关闭【测】，或者在服务停止时关闭。
- 没有可以改的设置：esent 只替自己指定了键的程序读注册表里的参数，这个服务没有指定；明确要求延迟的提交不受任何参数影响【证】。
- 也不是少了什么事件：服务不登记任何电源事件和 WNF 状态，只接受“停止”和“关机前”【证】，所以报告“屏幕已关闭”没有用。
  esent 只问一件事，有没有接电源（`GetSystemPowerStatus`）：接着电源、安静 60 秒、缓存里改过的页超过 1 % 时才在空闲时写【证】。接着电源等了 6 分钟，也没有写下这一行【测】。

**后果**【测】：重新启动后，应用回到列表里，图标是空的，而包已经没有了。这个条目用户去不掉：再卸载一次没有作用，点它是几秒黑屏，然后回到列表。

**办法**【测】：用微软自己的“停止”。`sc stop tiledatamodelsvc` 后约 1 秒数据库就完整关闭，Word 的卸载在强行结束后仍然有效；下次有程序用到时服务自己启动。
- StartHost.exe 跟着正常退出，由 Windows 重新启动。Start 在前台时约 1 秒后回来，但应用列表会跳回 Start 的第一页；别的应用在前台时（用“设置”试过）看不出来。
- 不需要常驻进程：每次卸载时服务发布 WNF_SHEL_TILEUNINSTALL（`0D83063EA3BD9075`）。一个带类型 7 触发器的试验服务（`Data0` = `7590BDA33E06830D`）当场就启动了，3 秒后停掉磁贴服务，数据库随即写好。
- 决定：由我们自己的服务 W10MApps（`apps/setup`）来做，等最后一次卸载过去几秒再停；`setup.exe update` 或 AppPreInstaller.exe 运行时不停。它随镜像一起发布，没有我们自己的应用时也在；开发者模式只有在盘上有我们的应用时才由它打开。盘上已经有的空条目不会因此消失。
- 已经做好，现在是 `setup.exe` 1.3.2（1.3.0 起它还检查系统应用是否齐全，1.3.2 起由它打开开发者模式，见 11-apps.md），规则在 `full.toml` 里，从 0.7 起在正式镜像里。在只有这个服务、没有开发者模式的盘上测过【测】：
  1.2.1：天气和 View 3D 卸载后约 23 秒杀掉全部进程，重启后两个都不在。1.2.0：OneDrive 和 OneNote 相隔 11 秒卸载，第二次之后 12 秒数据库写完，一分钟后杀掉全部进程，重启后两个都不在；用 `RemovePackageAsync` 卸载也会发出同一个事件。
  Windows 重新启动磁贴服务很快，可能永远看不到“已停止”，所以要等的是它不再是“正在停止”。

**写到一半被杀**【测】：20 次，停止磁贴服务后的 0～2.2 秒内（正在写 `EDB.log`、`EDB.chk`、`vedatamodel.edb`、`.jfm`）杀掉全部进程，再启动。20 次都是同一个文件，Start 的磁贴全部相同。
Unistore 没有这样测成：UserDataSvc 一直停在“正在停止”，Unistore 没有写。

## 7. 进程数

第二次启动，完整安装之后，PhoneSvc 运行，没有操作，9 分钟，**一次测量**。
`vm.sh` 里我们自己的内核进程有 4 个，App 里 1 个，所以减 3。“外壳”指 oobe.exe 和它的 RuntimeBroker。

| 时间 | 测得 | App 中 | 不含外壳 |
|---|---|---|---|
| 6.4 秒（峰值） | 29 | 26 | 24 |
| 7.5 – 约 125 秒 | 28 | 25 | 23 |
| 126 秒后 | 26 | 23 | 21 |
| 303 秒后 | 25 | 22 | 20 |

Windows 自己结束的：NgcSvc（124 秒）、AntiTheftSvc（126 秒）、AppXSvc（303 秒）。

| 稳定后的进程 | 服务 | 谁启动 |
|---|---|---|
| host、wininit、services、lsass、sihost、dwm | | |
| DcomLaunch | BrokerInfrastructure DcomLaunch Power SystemEventsBroker | 自动 |
| RPCSS | RpcEptMapper RpcSs | 自动 |
| netsvcs | BITS ProfSvc UserManager；TokenBroker | 自动；COM |
| WPTCBCritical | AccountProvSvc execmanservice pacmanservice TaskSchedulerSvc；StateRepository | 自动；COM |
| WPTCBNoNetwork | LaunchAppSvc StorageSvc；tiledatamodelsvc | 自动；COM |
| LocalService | FontCache nsi | 自动 |
| LocalServiceNoNetwork | BFE CoreMessagingRegistrar MpsSvc | 自动 |
| WPNetwork | InputService | 自动 |
| NetworkService | CryptSvc Dnscache | 自动 |
| LocalServiceNetworkRestricted | Dhcp；TimeBrokerSvc | 依赖；RPC 触发器 |
| UnistackSvcGroup | UserDataSvc PimIndexMaintenanceSvc UnistoreSvc；WpnUserService CDPUserSvc | InputService；COM |
| WPCritical | PhoneSvc | 自动 |
| AppAccountGroup | WininetCacheSvc | 按需 |
| DllHost `{7966B4D8-…}` | WebPlatStorageBroker，见 7.3 | COM |

**合并 svchost 组**：起初一组也没有合并；2026-12-27 起合并三组，规则、数字和不能合并的原因见 7.4。上面的表是合并以前的。

**“设置”和文件资源管理器都打开时**【测】（调试盘的副本，一次会话）：操作期间 31，静止 3 分钟后 29。
其中 `cmd.exe` 和 `ping.exe` 只属于测试，内核自己的进程在 App 里少 2 个，所以 App 中约 25；
这块盘还没有自动启动的 powernotif（多一个 WPNoNetwork 组），现在的镜像约 26【推】。

**第一次启动的峰值**【测】（安装在进行，每 0.2 秒数一次，一次运行）：32，共约 9 秒；其余安装时间 30–31。
其中 `settle.exe` 和 `chamber.exe` 属于测试，内核自己的进程在 App 里少 2 个，所以 App 中约 28【推】。

### 7.1 PhoneSvc
oobe 的许可页等待 PhoneSvc 发布的 `1188063da3bc3875`，所以它恢复为自动启动。每次第一次启动时它都会让会话结束：
`GetUserGeoID` 返回 -1，PhoneUtil.dll 3c0e4 访问空指针。没有任何包设置地区，oobe 几秒后才写入 `Nation=244`。
配置里现在预先写入同一个值。【测】`SetUserGeoID(45)` 会替换它，重启后仍是 45；oobe 的地区页面本身没有测试。

### 7.2 WNF 触发器（类型 7）
37 个服务有这种触发器。其中 16 个等同一个状态 `418a063ea3bc3875`；【推】从使用它的程序看，意思是“首次设置已完成”。
它们是 bssvc、btconnmgr、cdpusersvc、commsmessageservice、dssvc、entappsvc、lfsvc、msgsmstransportsvc、onesyncsvc、
pimindexmaintenancesvc、powernotif、proximitysvc、semgrsvc、srumsvc、wininetcachesvc、wpnuserservice。
到目前为止没有任何步骤需要这些触发器，所以一个也没有加。类型 7 本身在我们的内核上能用【测】（6.7 的试验服务）；我们自己的服务 W10MApps 靠它启动。

### 7.3 DllHost `{7966B4D8-4FDC-4126-A10B-39A3209AD251}`
【测】它在启动后约 10 秒由 COM 启动，没有加载自己的 `webplatstorageserver.dll`，之后一直留着。原因是第一个激活请求被 COM 拒绝：
- 【证】这个 AppID 的 `AccessPermission` 只允许 INTERACTIVE（S-1-5-4）、SYSTEM、应用容器和一个能力 SID。
- 【测】请求带的令牌不在其中任何一个里（访问检查的结果是 0）。
- 【推】请求来自 WininetCacheSvc：它在同一时刻建立 `webplatstorage_…` 端口，并以 `.\DefApps` 作为**服务**登录，
  lsass 给服务登录的令牌里没有 INTERACTIVE。手机上应当同样被拒绝；没有在手机上看过。

所以没有发现我们这边的缺口，也没有改动任何东西。代价是一个空闲进程。

### 7.4 合并 svchost 组（2026-12-27）

Android 在全部应用的子进程合计超过 32 个时结束会话的宿主，整个 Windows 随之结束。所以空闲时的进程越少，能打开的应用越多。
规则是配置里的 `[[group]]`（`01-image.md` 第 7 节）；没有改动任何微软文件。

| 从 | 服务 | 到 | 省下 | 多得到的特权（进程取全体的并集） |
|---|---|---|---|---|
| LocalServiceNetworkRestricted | Dhcp、TimeBrokerSvc、NgcCtnrSvc、Audiosrv | LocalService | 一直少 1 个 | `SeIncreaseWorkingSetPrivilege` |
| LocalSystemNetworkRestricted | NgcSvc、AudioEndpointBuilder | WPTCBNoNetwork | 前 2 分钟少 1 个；有声音时一直少 1 个 | `SeSystemProfilePrivilege` |
| WPTCBNetwork | AntiTheftSvc | netsvcs | oobe 和安装应用期间少 1 个 | Audit、LockMemory、ManageVolume、Security、Shutdown |
| LocalSystemNetworkRestricted | NcbService | netsvcs | 一直少 1 个，只对以后的内核：`NtAlpcCancelMessage` 改正以后它不再自己结束（见 10-wifi.md 第 6 节） | 没有。【证】构建工具比较的；这一行还没有单独运行过 |

【测】App 中的个数（测得的减去 `cmd`、`ping` 和内核自己多出的 2 个；调试盘，进入 Start，没有操作）：

| | 以前 | 现在 |
|---|---|---|
| 启动后 20 秒，交替启动各 5 次 | 24（svchost 16） | 22（svchost 14） |
| 5 分钟以后（两个 wsappx 已自己结束），各 1 次 | 22 | 21（svchost 13） |
| 第一次启动的峰值，含测试程序：以前 1 次，现在 3 次 | 31 | 28、28、29 |
| StartHost 启动的时刻，5 次平均 | 7.7 秒 | 7.3 秒（在误差之内） |

合并放弃了什么：

- 一个服务崩溃，同一进程里的都跟着结束。【测】合并以前分别结束 netsvcs 和 WPTCBNoNetwork 的宿主，会话都继续，服务在 12 秒和 3 秒后回来，Start 的磁贴还在。
  LocalService 里的 nsi、Dhcp、TimeBrokerSvc 要 120 秒后才由服务管理器重新启动【证】。
- 进程的令牌里有全体服务的 SID，所以 Dhcp 等能打开只给 NgcCtnrSvc 的文件。这个文件夹的所有者本来就是 LocalService，它一直能改访问权限，所以没有多少损失【证】。
- svchost.exe 按组的设置决定谁能连到这个进程的 COM 对象。LocalService 和 WPTCBNoNetwork 允许应用容器，原来的两组不允许【证】。所以移过去的服务如果有 COM 对象，应用也能连到；各接口自己的检查不变。
- WPTCBNoNetwork 的 `RpcExceptionFilterMode` 是 0：RPC 调用里出错时进程结束，不再把错误吞掉【证】。
- NgcCtnrSvc 是唯一没有特权清单的（等于账户的全部特权），配置给它写了三项：ChangeNotify、CreateGlobal、Impersonate。
  它的两个 DLL 没有导入启用特权、用别的令牌启动进程或写审计的函数【证】。所以整个 LocalService 进程的特权比原来的 LocalServiceNetworkRestricted 少。
- 第二、三行两边都是带 Tcb 和 Debug 的 SYSTEM，多出的特权没有实际意义【推】。NgcSvc 保管密钥，所以放进没有网络服务的组。

**不能合并的，以及为什么**：

- **两个使用 `esent.dll` 的服务不能在同一进程里**，除非逐个查过。它的一部分设置（页大小、配置、实例上限等）对整个进程有效，只能在第一个实例之前设置。没有崩溃，也没有错误提示：
  - 【测】tiledatamodelsvc（WPTCBNoNetwork）和 BITS（netsvcs）放在一起：磁贴数据库打不开，系统运行 `tdlrecover.exe -reregister -resetlayout -resetcache`，**Start 的布局丢失**。
  - 【测】WininetCacheSvc（AppAccountGroup）和 UnistoreSvc（UnistackSvcGroup）放在一起：网页缓存能用，但按 4 KB 的页建立，而不是 wininet 要的 32 KB。已有的 32 KB 缓存预计打不开【推】。
  - pacmanserver 也设置这些参数【证】，所以 WPTCBCritical 不接收别的数据库服务。
- BITS 单独成一组没有用【测】：它在登录后几秒内启动，8 分钟里没有自己结束，省下的又补回来了。启动它的大概是推送平台 wpncore【推】。
- 没有哪一组只装着用不上的服务，所以停掉服务不会少一个进程：例如 BFE、MpsSvc（登记应用要用）和 CoreMessagingRegistrar 在一组；powernotif 供给电池图标；PhoneSvc 发布 oobe 等待的状态。
- WPTCBCritical 里的服务崩溃时，失败操作是重新启动系统【证】。并进去的任何服务崩溃都会变成会话重启。
- InputService、PhoneSvc、powernotif 各用一个账户（WPNETWORK、WPCRITICAL、WPNONETWORK），三个账户的组成员互不包含。换账户就是给它别的权限。
- LocalServiceNoNetwork 的 `ServiceSidType` 是 3（受限的令牌）。NetworkService 是另一个账户。DcomLaunch、RPCSS、wsappx 不动。

所以只靠配置，空闲时到不了 17 个；21 是安全的下限。

**Wcmsvc 从下一个镜像开始自动启动**（微软原来的 Start = 2；以前禁用，理由是没有 Wi-Fi 设备）。没有它，64 位的 WinHTTP 和所有 WebView 都打不开网页；按需启动也不行，因为没有人启动它（【测】4 页中 0 页，自动时 4 页中 4 页）。
它依赖的 RpcSs、AccountProvSvc、NSI 都在。旧内核没有它要的 WMI 事件，它会以 4200 结束。它在 WPNoNetwork 组，那个进程一直在运行，不多一个。

**打开 Wi-Fi 时**【证】：WlanSvc 在 LocalSystemNetworkRestricted，会多一个进程；它不使用 `esent.dll`，账户与 netsvcs 相同，可以并进去。【测】这样运行过：长驻 21 个进程，最多 27 个。内核的部分已经并入，规则在 `profiles/wifi.toml` 里，服务 `pntwifi` 也在 netsvcs；现在的 profile 没有加进它，原因见 `01-image.md`。

### 7.5 时限和内存：四个微软自己的开关（2026-12-27，下一个镜像开始）

| 值 | 镜像里 | 没有它时 | 为什么 |
|---|---|---|---|
| `HKLM\SYSTEM\WatchdogTimers`，`EmAckTimout`（就是这样拼写），DWORD，毫秒 | 30000 | 10000；这个键原来不存在 | 32 位应用第一次启动要翻译代码，可能超过 10 秒。`ExecManServer.dll` 启动时读一次，不在 `CurrentControlSet` 下 |
| `HKLM\SOFTWARE\Microsoft\Windows\CurrentVersion\Explorer\ActivateTimeout`，未命名的值，DWORD，毫秒 | 40000 | 微软的值是 20000 | 同上，UWP 应用。`ActivationManager.dll` 和 `modernexecserver.dll` 读它；同一个键里另外两个值不动 |
| `HKLM\SYSTEM\ControlSet001\Services\CoreUI\Navigation\Timeouts`，`FirstPartyAnimation`，DWORD，毫秒 | 30000 | 微软的值是 5000 | 外壳等应用显示出来的时间；32 位应用慢的第一次启动碰到的就是这个时限。名称在 `CoreUIComponents.dll` 里。同一个键里其它的值不动 |
| `HKLM\SYSTEM\ResourceManager`，`RebootOnLowCommit`，DWORD | 0 | 算作“是” | 提交的内存到了上限、又没有应用可以结束时，`PsmServiceExtHost.dll` 会让关键的 DcomLaunch 失败，整个会话重新启动。内核只在有这个值的盘上才报告这种情况（0.7 以后的版本） |

名称、类型和单位从微软的 DLL 里读出【证】。前两个在 VM 里试过，都生效【测】：`EmAckTimout` 30000 时，启动后 30.0 秒才被结束（原来 10.0 秒）；`ActivateTimeout` 40000 时是 41.0 秒（原来 21.0 秒）。`FirstPartyAnimation` 也以 30000 试过。

等待变长以后用户能不能离开【测】：应用还没有显示时，Windows 键和任务切换马上有效。返回键要等 Windows 自己的一段时间：系统应用约 5 秒，然后 Windows 结束它；
安装的应用等了 6.5 秒还没有反应，更久没有试。把安装的 32 位应用停在启动的六个时刻，`ThirdPartyTargetState`（12000）都没有起作用，所以不改。

## 8. 已知差异：防火墙

MpsSvc 和 BFE 原样运行，规则写进内核的 WFP 部分（`nt/wfp.cpp`）。它保存并如实读回这些规则，做不到的请求会拒绝，
但**规则不作用于套接字**；遇到第一条阻止规则时记录一次。
入站保护由我们的套接字层负责，比手机的规则更严；出站保持开放。

## 9. 已预配的镜像

目的：手机第一次启动时不必重复安装。`provision/provision.sh 设备目录 [构建 [输出]]` 从 `work/rootfs/core` 出发：在设备上启动一块新盘，
让 Windows 自己安装，然后取回变化；`w10m-image build --provisioned 输出` 把它合并进镜像。不带这个参数就得到未预配的镜像，两种都能构建。
结果记有原盘的 SHA-256，换了别的盘就会拒绝。注册表日志由工具按内核的规则合并进 hive，没有手写的值。

**不带进镜像的**（`crates/w10m-image/src/own.rs`；`verify` 对每个镜像检查同样的内容）：

| | 做法 |
|---|---|
| SAM、SECURITY（DPAPI 密钥、`NL$KM`、服务账户的密码） | 恢复成原盘的 |
| `MachineGuid`、`AuditPolicySD`（用本机密钥加密）、`RNGAuxiliarySeed`、`LsaPid` | 恢复成原盘的 |
| oobe 自己的键（它不经用户也会写 `NextSection`=0、`BMRState` 等） | 恢复成原盘的 |
| 主密钥（`Microsoft\Protect`）、密钥和密码库、许可证服务的整个目录 | 不取，保持原盘的 |
| 用户的回答：`EulaAccepted`、`Done`、`AcceptedPrivacyPolicy`、`PrivacySettingsPageAccepted`、`OobeCompleteTime`、遥测、语音、广告 | 出现就**报错停止** |
| 其它用本机密钥加密的数据（按 DPAPI 的头识别） | 出现就**报错停止** |

- 清单的依据【测】：比较两次独立的首次启动，2930 个共同的值里有 220 个不同，几乎都是上面这些和时间。
- 商店应用没有许可证时 `provision.sh` 停止，所以现在不会产生正式的已预配镜像。
- 引导密钥、机器 SID 和账户在构建镜像时生成一次（01 第 6 节），**同一镜像的所有安装都相同**；第一次启动时生成的秘密则每次安装都不同。
- 文件的安全描述符记在 `descriptors.tsv`，打包程序还不处理它。

**现状：还产生不了结果。**【测】用真实的首次启动跑过：复制盘、启动、安装完 91 个应用、取回变化都正常，
但 `w10m-image provisioned` 在应用的 `Settings\settings.dat` 处停止：它是 1.3 版的 hive（模板是 `System32\settings.dat`），工具只读写较新的版本。
核对清单、合并进镜像和 `verify` 因此都没有执行过，只有单元测试。

**决定：暂不用于产品**，保留为慢手机的一个选项。第一次安装只要 70–120 秒，正好在用户做首次设置时进行。再启用之前要做的事：
0. 让 `regf.rs` 能读写 1.3 版的 hive（见上面的现状）。
1. `provision.sh` 遇到没有许可证的商店应用就停止（见上），要先决定怎样对待它们。
2. 工具要在安装程序自己结束并且清单完整之后写入 `AppInstallerCompleted`=1，并在报告中写明；否则 oobe 会再装一次（6.1）。现在 `own.rs` 会拒绝这个值。
3. `w10m-pack` 要能保存 `descriptors.tsv`，解包时写成 `user.nt.security`。
4. 盘上要有 `POCKETNT.SETUP` 和 `POCKETNT.APPS`，但没有 `POCKETNT.JOURNAL`；App 的状态判断要接受这种盘。
5. 从合并后的盘启动，并检查进程数和应用。还没有做过。

## 10. 未完成
- 商店应用不能启动（第 4 节），这一点不会改变。
- 没有用 `full` 做过安装。
- 6.3 的两个没有试过的链接；高内存占用下的 Start。
