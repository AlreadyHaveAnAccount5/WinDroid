# 03 启动链、Start 与图形合成

[English](03-shell.md) · **简体中文**

范围：15254 ARM64 上，从 smss 到 Start 出现并能启动 SystemSettings，需要运行什么、按什么顺序，以及合成怎么做。
方法：第 1–10 节是静态分析（导入表、字符串、公开 PDB、反汇编、已解码的 875 份 manifest）；**第 11 节是 M0 实验，在测试 VM 上实际运行过**，
前面被实验改正的地方已直接改掉并注明“M0”。

标记：**【证】** 在二进制或注册表里直接看到；**【测】** M0 运行时观察到；**【推】** 由证据推断，还没验证。
路径简写：`MC` = `microsoft.mobilecore.prod.mainos`，`MO` = `Microsoft.MainOS.Production`，`PP` = `Microsoft.PRERELEASE_PROTECTED.MainOS`。
十六进制数是 RVA。有公开 PDB 的模块用函数名，没有的（win32kbase、dwmcore、usermgr、ShellChrome 等）只写 RVA。

## 1. 结论

1. **外壳在 dwm.exe 里面。** 状态栏、导航栏、任务切换、启动 Start 的代码都在 dwm.exe 加载的 MobileUI.dll、ShellChrome.dll、
   mobileshellcomponents.dll 中。没有 dwm.exe 就没有外壳，所以“不要 dwm、自己写合成器”不能作为主路径。
2. **Start 不是 XAML 应用。** starthost.exe 用的是 Splash/UIX 框架（UIXMobile、UIXRender），由旧的 Execution Manager 用
   `app://{ProductID}/Start` 启动，不是 AppX。XAML 和 AppX 到启动 SystemSettings 时才需要。
3. **推荐的图形方案**：原样运行 dwm.exe、dwmcore、MobileUI；DirectComposition 的内核半边**不重写**，
   把 win32kbase.sys 作为代码映射到用户态，**只调用其中的 DComp 部分**。静态闭包有 117 个 ntoskrnl/HAL 导入（要新写 74 个）；M0 实际用到 60 个（其中 37 个属于那 74 个）。
   窗口、消息、输入、D3DKMT 仍由 PocketNT 派生的内核实现。
4. **M0 已通过**：在普通 arm64 Linux 进程里映射未修改的 win32kbase.sys，手工提交的 DComp 命令能变成给 DWM 的批次；
   两个以上进程共享会话内存时也成立。没有给驱动打任何补丁。**新发现的限制**：应用进程在驱动调用中途被 SIGKILL，
   会损坏共享状态，只恢复锁不够（11.4）。详见第 11 节。后备方案（自己实现 84 种资源的编组）目前不需要。

## 2. 启动链

```
smss ─ csrss（会话 0）─ wininit ┬─ dwminit 工作线程（等 LSA，再等 SCM 第一阶段，再等 LaunchAppSvc）
                                ├─ services.exe ─ svchost…（约 53 个自动启动服务）
                                └─ lsass.exe
LaunchAppSvc ── CreateProcessInChamber ──> dwm.exe（DefApps 账户）= 合成器 + 外壳
UserManager  ──> sihost.exe（CoreUI NavigationServer）
dwm.exe 内 MobileUI ── app://…5602/Start ──> ExecManServer ──> StartHost.exe
```

| 步骤 | 事实 | 证据 |
|---|---|---|
| 会话数 | 手机只有**会话 0**，不启动 winlogon | 【证】`Session Manager\NumberOfInitialSessions=1`（MO，覆盖 MC 的 2）；smss `SmpConfigureNumberInitialSessions` 0x13590 把值限制在 1..2；`wininit.exe` 是会话 0 的命令，`winlogon.exe` 是 `SmscpDefaultCmd`。【推】因此 winlogon、userinit 都不会运行 |
| csrss | `ServerDll=basesrv,1 winsrv:UserServerDllInitialization,3 conkbd:ConServerDllInitialization,2` | 【证】`SubSystems\Windows`。最后一个是 conkbd，不是桌面版的 consrv/sxssrv |
| wininit | 先调用 `DwmpCreateSessionProcess`，再由 `ExecSystemProcesses` 0xe688 启动 services.exe 和 lsass.exe | 【证】反汇编 |
| dwm 的启动条件 | `DwmpCreateSessionProcessWorker` 0x46b0：`WaitForLsa`（`Global\LSA_SUBSYSTEM_INITIALIZED`）→ `IsMobileCore` → `StartLaunchAppService` 0x5760（等 `Global\SC_AutoStartPhase1Done`，启动 `LaunchAppSvc`）→ `CreateProcessInChamber("%SystemRoot%\system32\dwm.exe")` | 【证】dwminit.dll |
| 可用的开关 | `IsMobileCore` 只检查 API set 扩展 `ext-ms-onecore-appchromeapi` 是否存在。不存在时改走 `CreateProcessAsUserW`，不需要 chamber | 【证】dwminit 0x3138。【推】改 API set 就能在早期绕开整套账户和 chamber |
| sihost | 由 UserManager 服务启动，不由 winlogon 启动 | 【证】`Winlogon\ShellInfrastructure=sihost.exe`、`UserMgrLaunchShell=0`；usermgr 有 `LaunchShellInfrastructureHost`。`Shell=coreshellhost.exe` 指向的文件在包里**不存在**，且不会被启动 |

### 2.1 外壳启动的四道闸门

MobileUI `DwmInitializeEngine` 0x6ae40 新建线程，进入 `wWinMain` 0x31590：

| 顺序 | 等待 | 谁发布 | 证据 |
|---|---|---|---|
| 1 | `WNF_OS_CRITICAL_BOOT_SERVICES_READY` `41c61d22a3bc5075`，无限等待 | StorSvc，在 `Global\SC_AutoStartComplete` 触发后发布 1 | 【证】storsvc 0x4b370 → 0x4b288。**所有自动启动服务都要启动完或被禁用** |
| 2 | `WNF_UMGR_SIHOST_READY` `13810338a3bc0835`，无限等待；随后 `UMgrSetShellInformation` 失败会 FailFast | usermgr 0x953c0 | 【证】 |
| 3 | `WNF_DEVM_PROVISIONING_COMPLETE` `0c900b29a3bc0875` | PhoneProvisioner.exe 0xb670、provengine | 【证】 |
| 4 | OOBE 状态，`WNF_SHL_OOBE_PROCESS_COMPLETE` `418a063ea3bd4875`，`Software\Microsoft\Shell\Oobe` | oobeeng | 【证】读取的键；【推】预置“已完成”即可跳过 |

内核自己能发布 WNF，所以每一道都可以先人为放行，单独调试后面的部分。

之后：`SpSetCompositorMode` → `UIXMobile!RunApplication("res://MobileUIRes!Main.uix")` → `OnSystemUiLoaded` 0x31b40（COM/WinRT 激活、
CoreUI 会话、NavigationServer）→ `OnShellLoaded` 0x33970（AppChrome、ShellChrome 服务）→ `Mediator::LaunchStart` 0x3afb0。
`WNF_SHL_START_READY` `418a063ea3bc3875` 表示 Start 就绪，二十多个模块引用它。【证】

### 2.2 账户与令牌

- 应用和外壳都用账户 **DefApps**。【证】pacmanserver 中写死了它的 SID `S-1-5-21-2702878673-795188819-444038987-2781`，注册表的
  `SecurityManager\Capabilities` 等处也用这个域 SID。组装镜像时 SAM 的机器 SID 和 RID 必须与它一致。【推】
- 账户由 AccountProvSvc 在首次启动时创建（`CreateUserAccounts->NetUserAdd`、`CreateBuiltInChamberProfiles`），需要 SAM 和 LSA。【证】
- 每个原生程序对应一个 chamber（`SecurityManager\Applications\<名字>`）：DWM、START 的 `ApplicationAccount` 都是 DefApps。
  进程由 LaunchAppSvc 用 `NtCreateLowBoxToken` + `CreateProcessAsUserW` 创建。【证】
- PocketNT 保存但不检查受限令牌和安全描述符，AppContainer 尚不可用（其 roadmap）。【推】第一阶段令牌内容要正确，检查可以全部放行。

## 3. 服务

数据来自解码后的 manifest：175 个 Win32 服务，53 个自动启动。`LSM`、`EventLog`、`PlugPlay`、`Themes` 在 manifest 中没有服务定义。【证】
第三列是建议，属于【推】。

| 服务 | 作用 | 建议 |
|---|---|---|
| RpcEptMapper、RpcSs、DcomLaunch | COM/WinRT 激活；外壳 `OnSystemUiLoaded` 就要用 | 必须，原样运行 |
| SamSs（lsass）、ProfSvc、AccountProvSvc | 账户、登录、配置文件；AccountProvSvc 是十几个服务的依赖 | 必须 |
| UserManager | 会话用户，启动 sihost，闸门 2 | 必须 |
| StorageSvc | LaunchAppSvc 的依赖，闸门 1 | 必须；磁盘操作要能容忍失败 |
| LaunchAppSvc | 创建 chamber 进程，包括 dwm.exe | 必须 |
| CoreMessagingRegistrar | 每个 CoreMessaging 端点都要注册 | 必须 |
| TaskSchedulerSvc、pacmanservice、execmanservice | 应用数据库和启动器；execmanservice 依赖 pacmanservice、LaunchAppSvc、CoreMessagingRegistrar | 必须（启动 Start） |
| BrokerInfrastructure、SystemEventsBroker、TimeBrokerSvc | 后台任务、PLM | 启动 AppX 时需要 |
| StateRepository、AppXSvc、tiledatamodelsvc | 包数据库、部署、磁贴；按需启动 | 磁贴和 AppX 需要 |
| InputService、FontCache | 键盘与文字输入；字体缓存 | 可推迟 |
| LicenseManager、TokenBroker | 许可证、账号 | 到 Start 不需要；不改动，不替它们作答 |
| 电话、无线、蓝牙、音频、地图、推送、诊断、更新、测试类（PhoneSvc、RILAdaptation、WlanSvc、WwanSvc、bthserv、DiagTrack、WSearch、TrustedInstaller、Sysmain、TestSirepSvc、debugregsvc 等） | 与 Start 无直接关系 | 设 `Start=4`；ShellChrome 导入 PhoneOm、PhoneAudio，要确认它们缺席时不会 FailFast |

注意：Android 12 起，系统会清理子进程过多的应用（默认上限 32）。【推】应保持 svchost 按组合并
（把 `SvcHostSplitThresholdInKB` 设大），并在真机上尽早检查进程数。

manifest 的取值规则【证】：同名值有多个来源时看 `priority`，缺省为 0，MC 的默认值多为 `priority="-1"`，MO 用缺省值覆盖。
不按它处理就会得到错误的会话数、Shell 和服务组。`REG_MULTI_SZ` 另有 `operationHint="replace"`，没有这个标记时【推】是追加合并。

## 4. Start 如何画出来

- `Programs/Start/starthost.exe`（32 KB）只导入 `UIXMobile!RunApplication`，再动态加载 StartMenu.dll 的 `StartMenuInitialize`。【证】
- UIXRender.dll 分两种角色。【证】有 `SpSetCompositorMode`/`SpInCompositorMode`，ETW 名称同时有 `Splash_*` 和 `SplashCompositor_*`，
  导入 ALPC，动态加载 d3d11、dxgi、dwrite。【推】客户端（starthost）经 ALPC 把视觉树交给 dwm.exe 里的 Splash 合成器绘制，自己不碰 GPU。
- Splash 合成器接在 dwmcore 上。【证】dwmmobile `InitializeDesktopCompositor(int, IDWMCoRenderEngine*)` 0x1bb0 依次调用：
  `DCompositionCreateDevice2` → `MilCompositionEngine_Initialize` → `MilConnection_CreateChannel` → `InitializeDesktopRenderTarget`
  （含 `GenerateDesktopBackground`、按显示器建目标的 `CDisjointTopology`）→ `DwmKernelStartup`。
  所以**第一个外壳像素就已经要用 DComp 通道**。
- XAML 应用。【证】Windows.UI.Xaml 动态加载 dcomp.dll 的 `DCompositionCreateDevice3`，并使用 `Windows.UI.Composition.Compositor`。
  与外壳走同一套 DComp 协议，不需要第二条路。
- 最终输出由 dwmcore 用 D3D11/DXGI/D2D 完成，WARP 分支存在（字符串 `UseHWDrawListEntriesOnWARP`）。【证】
- `mDWM.dll`（13 KB）导出与 MobileUI 相同的 DWM 接口，只调用 `MilCompositionEngine_Initialize`。【证】
  【推】把 API set `api-ms-win-composition-redirection-l1-1-0` 从 mobileui.dll 改到 mdwm.dll，就得到不带外壳的 dwm。

### 4.1 系统调用覆盖

win32u.dll 共 411 个调用。“已有”= PocketNT 中存在同名处理函数，**不代表语义或结构体适合 15254**。【证】

| 类别 | 总数 | 已有 | | 模块 | 用到 | 已有 |
|---|---|---|---|---|---|---|
| NtDComposition* | 44 | 8 | | minuser | 115 | 14 |
| NtGdiDdDDI* | 174 | 43 | | dcomp | 28 | 10 |
| NtGdi* | 34 | 15 | | dwmcore | 39 | 2 |
| NtUser* | 66 | 16 | | ism | 8 | 0 |
| NtMIT* | 27 | 0 | | dwmmobile / Windows.UI / ShellChrome | 2 / 2 / 2 | 0 |
| NtRIM* | 19 | 0 | | d3d11 / dxgi（不含 D3DKMT） | 2 / 4 | 2 / 2 |
| 其他（合成表面、输入 sink、Token、Moderncore） | 47 | 4 | | **上述模块合计** | **190** | **26** |

- **D3DKMT**：WARP 用到的 2 个和 dwmcore 用到的 1 个都已有。d3d11 缺 6 个（`CheckMultiPlaneOverlaySupport3`、`PresentMultiPlaneOverlay3`、
  `GetMultiPlaneOverlayCaps`、`GetPostCompositionCaps`、`CheckSharedResourceAccess`、`SetHwProtectionTeardownRecovery`），dxgi 缺 5 个，
  dwm.exe 缺 `SetProcessSchedulingPriorityClass`。大多可以回答“不支持”。【证】清单；【推】处理方式
- 窗口和消息在用户态的 MinUser.dll 中，没有 `NtUserCreateWindowEx`、`NtUserGetMessage`。跨线程消息走内核里的 CoreMessaging
  （`NtMITCoreMsgK*`）。PocketNT 现有的窗口代码大多用不上。【证】导入表；【推】后一句
- 没有 win32kfull、uDWM、dwmapi、ApplicationFrameHost。【证】

### 4.2 15254 的 DComp 协议（win32kbase.sys，无 PDB）

- `NtDCompositionProcessChannelBatchBuffer` 0x2f970 → 命令循环 0x31750，**20 个操作码**（跳转表 0x31e6c）。
  PocketNT 面向的 26100 有 24 个且**编号不同**，`dcomp.cpp` 不能直接用。【证】
- 操作码（M0 改正：之前 12、13、14 的名称是错的，16–19 当时未解）。名称来自 dcomp.dll 的公开 PDB 中发出该命令的函数【证】，标 * 的在 M0 中实际用过【测】：

  | 码 | 含义 | 大小 | 码 | 含义 | 大小 |
  |---|---|---|---|---|---|
  | 0* | 嵌套用户缓冲 {指针, 长度} | 0x18 | 0xa | 句柄属性 | 0x18 |
  | 1* | 创建资源 {id, 类型, 是否共享} | 0x10 | 0xb | 缓冲属性 | 0x10+对齐长度 |
  | 2* | 打开共享资源 {id, 句柄, 类型} | 0x18 | 0xc* | **引用属性** {id, 属性, 目标 id} | 0x10 |
  | 3* | 释放资源 | 8 | 0xd | 引用数组属性 | 0x10+4n |
  | 4 | 取动画时间 | 0x18 | 0xe | 动画属性 | 0x10 |
  | 5 | 交互捕获指针 | 0x20 | 0xf | 删除通知标记 | 0x10 |
  | 6* | 取共享句柄（驱动写回命令的 +8） | 0x10 | 0x10* | 插入子 visual {父, 子, 在上, 参照} | 0x14 |
  | 7 | 设置回调 id | 0xc | 0x11 | 鼠标重定向到窗口 | 0x48 |
  | 8* | 整数属性 | 0x18 | 0x12 | 设置输入 | 未用 |
  | 9* | 浮点属性 | 0x10 | 0x13* | 移除子 visual | 0xc |

- 资源工厂 0x33200：编号 7..133，**84 种有效类型**，每种一个编组类。【证】M0 逐个创建并释放，正好 84 种成功。【测】
- dwmcore 端：0xc3db8 是最多 384 个分支的分派函数，0xc0100 有 132 个分支。前者是 MIL 命令分派：每条命令为 {u32 大小, u32 命令 1..0x180, 数据}，并逐条检查大小。【证】后者【推】是资源工厂。

## 5. 三个方案

### 5.1 数字

| | 代码 | 需要的导入 |
|---|---|---|
| win32kbase.sys 全部 | 1.84 MB，.text 1.31 MB | ntoskrnl 416、HAL 2、watchdog 30、msrpc 11 等，另有约 1350 个来自 win32kmin 的扩展名 |
| win32kmin.sys 全部 | 164 KB | ntoskrnl 83、win32kbase 250 |
| win32k* 三个文件合计 | | ntoskrnl+HAL 去重 429 个：111 个 ntdll 有同名函数，64 个是 PocketNT 已有的 Zw/Nt，**254 个要写** |
| 再加 watchdog、dxgkrnl、dxgmms2、BasicRender、BasicDisplay | | 651 个，423 个要写 |
| **只取 DComp**（48 个入口的调用闭包） | 175 KB，1277 段函数 | 137 个；其中 ntoskrnl+HAL 117：ntdll 同名 30，Zw/Nt 13（PocketNT 都有），**74 个要写** |
| DComp + 合成表面 + 输入 sink（78 个入口） | 226 KB | 167 个；ntoskrnl+HAL 132，**82 个要写** |
| NtMIT + NtRIM（33 个入口） | 293 KB | 408 个，其中 205 个来自 win32kmin |

闭包按直接调用、取地址和虚表计算；经注册回调的间接调用可能漏掉（M0 中有 19 段函数在闭包之外，但没有多出一个导入）。运行时实际用到的数字见 11.3。

### 5.2 在用户态运行内核代码的障碍

| 问题 | 结论 | 证据 |
|---|---|---|
| 特权指令 | win32kbase、win32kmin、dxgkrnl、dxgmms2、watchdog、BasicRender、BasicDisplay 的代码中都没有 EL1 寄存器访问、tlbi、at、ic/dc、hvc、smc；只有 win32kbase 用到 FPCR/FPSR | 【证】全量反汇编 |
| x18（内核态是 KPCR） | 函数内没有真正使用；匹配项都是数据被误解码 | 【证】逐个对照 .pdata；【测】x18 指向不可访问页，未触发 |
| `svc #3` | win32kbase 75 处，win32kmin 55 处，全部紧跟在 `ret` 之后，不会顺序执行到；seccomp 仍应捕获并报告 | 【证】扫描全部代码 |
| EPROCESS/ETHREAD 布局 | 不需要。对象都经 `Ps*`、`Ke*` 函数访问，未见对 `KeGetCurrentThread`（289 处）、`PsGetCurrentProcess`（94 处）返回值的直接字段访问 | 【证】检查了每个调用点之后的几条指令；【测】M0 把这些地址放在不可访问页上，跑过的代码没有一次直接访问 |
| W32PROCESS/W32THREAD | 微软自己的结构，直接读写字段（+0xc、+0x118、+0x300）。DComp 闭包中 13 个函数取当前 W32PROCESS | 【证】需按其大小分配并调用 `DCompositionProcessCallout` |
| 会话空间 | `MmMapViewInSessionSpace` 在 DComp 闭包中只有 2 个调用函数；PocketNT 的会话内存在各进程映射到同一地址 | 【证】`session.cpp` `map_session`，`MAP_FIXED_NOREPLACE` |
| 多个 Linux 进程共享 | 映像的 .data 和内核池必须放进共享内存且地址相同；ERESOURCE、推锁、FastMutex 要用跨进程 futex | 【测】共享和锁成立；**进程在调用中途被杀时，锁能恢复，驱动数据不能**（11.4） |
| 附加到别的进程 | 整个 win32kbase 有 8 处 `KeStackAttachProcess`；DComp 闭包中 3 个函数：0x1f7d8、0x2d488、`NtDCompositionDuplicateSwapchainHandleToDwm`。`GetConnectionBatch` 在 dwm 自己的进程里映射视图，不需要附加。**但会替别的进程解除映射**（`MmUnmapViewOfSection` 传入对方的 EPROCESS），只能请对方自己执行 | 【证】调用点；【测】0x2d488 的附加和跨进程解除映射都走到了 |
| 异常 | 用 `__try` 读用户内存，静态链接处理函数，导入 `RtlUnwindEx`、`RtlRaiseException` | 【证】导入；【测】为这个映像分派 SIGSEGV 并按 .pdata 展开即可，不需要那两个导入 |

### 5.3 比较

| 方案 | 工作量 | 风险 | 判断 |
|---|---|---|---|
| a1：运行 dwm，内核半边自己写 | 大：84 种资源的编组、20 个操作码、批次与帧管理；MIL 命令格式要从 win32kbase 和 dwmcore 两边反推 | 高：没有 PDB，错一个字段 dwmcore 就可能 FailFast，难定位 | 后备 |
| **a2：运行 dwm，内核半边用 win32kbase 的 DComp 代码** | 小到中：映像加载、约 74–82 个内核函数、异常分派（M0 已有可用的原型） | 中：初始化顺序和跨进程锁已由 M0 排除；剩下进程在调用中途被杀（11.4），以及 dwmcore/dcomp 真实使用时才走到的路径 | **推荐** |
| b：整个 win32kbase+win32kmin 放到用户态 | 大：254 个内核函数，加对象类型、PnP、电源、会话、回调 | 高：输入、PnP、GDI 驱动都要到位才能起步 | 先不做。若 MinUser/MIT 自己写不动，再逐块扩大 a2 |
| b+：连 dxgkrnl 一起 | 很大：423 个内核函数，且需要显示驱动 | 很高 | 不做，用 PocketNT 的 D3DKMT + WARP |
| c：不要 dwm，自己的合成器解释批次 | 中 | **不成立**：外壳在 dwm.exe 内，UIX 直接接 dwmcore 的 MIL 通道 | 只留作单个 XAML 应用的调试手段 |

推荐 a2 的理由：dwm.exe 不能省；协议两端都用微软同一版本的代码，不必知道 MIL 命令格式；障碍检查没有发现硬性阻挡；
接口小，而且可以逐块替换或扩大。

wine-uwp 可以作旁证：它也判断原生 dcomp.dll 需要一整套内核合成调用，所以改为在 Wine 里重写 `Windows.UI.Composition`。
那条路对本项目不够，因为 UIX 外壳绕过 `Windows.UI.Composition`。

### 5.4 能推翻推荐的第一个实验（已做，未被推翻，见第 11 节）

一个独立的 arm64 可执行文件，在测试 VM 上运行，不需要 NT：

1. 按 PE 规则映射 win32kbase.sys，填 137 个导入；没写的一律打印名字后退出。
2. 调用 `DCompositionSessionInitialize` 0x1241a8（其闭包只有 53 个导入）和 `DCompositionProcessCallout`。
3. `NtDCompositionCreateConnection` → `CreateDwmChannel`、`CreateChannel` → 提交手工编码的“创建资源 + 设属性 + 释放” → `CommitChannel` → `BeginFrame` → `GetConnectionBatch`。

- **成立**：各步返回成功，取出的批次非空，内容随输入的属性变化。
- **推翻**：初始化要求先跑完整的 `DriverEntry`/`NtUserInitialize`；或实际导入远超 137 个；或代码直接读 KPCR、EPROCESS。
- 随后用两个进程、共享内存重做一次，验证最大的风险（跨进程数据和锁）。

第二个实验：dwm.exe + mDWM + dwmcore + WARP，画出一帧纯色。它检验另一半假设：dwmcore 能在我们的内核上输出画面。

## 6. 启动 SystemSettings

1. **注册（首次启动）**。【证】
   - PhoneProvisioner 处理 `mxipcold_*.provxml`（61 个）。Start 由 `mxipcold_start_03.provxml` 的 `AppMetadata` 注册，指向 `StartHostPackMan.xml`（ProductID `{5B04B775-356B-4AA0-AAF8-6491FFEA5602}`）。
   - AppPreInstaller 处理 `MPAP_*.provxml`（57 个）。SystemSettings 由 `MPAP_systemsettings_001.provxml` 的 `AppInstall/InboxPackage` 注册，指向 `C:\Windows\SystemApps\Microsoft.Windows.SystemSettings_cw5n1h2txyewy\AppxManifest.xml`。
   - 结果写入 `PackageManager\pacman.edb`（ESE）和 StateRepository。
   - 【推】应在构建期或首次运行时做一次并保存数据库，不要每次启动都做。
2. **点击磁贴**：Start 经 EmClient → ExecManServer 发出导航请求；modernexecserver.dll 处理现代应用。【推】由导入表得出，调用路径没有逐步追踪。
3. **建进程**：ExecManServer 导入 `CreateProcessInChamberAsUser/Ex`，LaunchAppSvc 用 `NtCreateLowBoxToken` 创建 AppContainer 令牌。【证】导入
4. **应用**：`SystemSettings.Phone.exe` 是 5 MB 的 ARM64 原生 XAML 程序（导入 wincorlib，不用 .NET），唯一声明的能力是 `internetClient`。【证】
   需要 combase/RPCSS 激活、RuntimeBroker.exe（ExecManServer 中有其路径）、MrmCoreR 读 resources.pri、CoreMessaging。
5. **窗口**：CoreWindow 由 Windows.UI.dll 建在 MinUser 上；没有 ApplicationFrameHost，状态栏和导航栏由 dwm 内的外壳画。【证】模块存在性；【推】分工
6. **不能照搬**：wine-uwp 在 Win11 上用的激活登记 CLSID（`dea794e0-…`）在 15254 的 twinapi.appcore 中找不到。【证】

## 7. 可复用的已有知识

- **PocketNT**：ALPC、WNF、作业、命名管道、会话共享内存、WARP 已有；services、lsass、svchost 可原样运行；csrss 被就地替代，没有 dwm，
  跨进程 D3D11 纹理共享在 GPU 路径不支持。目标是 26100，TEB/PEB/系统调用结构要按 15254 重新核对。
- **wine-uwp**（26200，但机制相通）：
  - ALPC：`REPLY_MESSAGE`=0x1、`RELEASE_MESSAGE`=0x10000、`SYNC_REQUEST`=0x20000；发往任一服务端通信端口的消息都进**连接端口**的队列；
    CoreMessagingRegistrar 要求 `NtAlpcImpersonateClientOfPort` 留下真实的模拟令牌，否则拒绝连接。
  - UI 线程需要等待完成包（`Nt*WaitCompletionPacket`）与消息队列挂钩。
  - `IActivatableApplication::Activate` 要从另一个线程调用，主线程阻塞在 `CoreApplication::Run`。
  - 令牌属性 `WIN://SYSAPPID` 的值顺序是：包全名、PRAID、包系列名。
  - `.winmd` 的 .text VirtualSize 会超出 `SizeOfImage`，映射时要截断而不是拒绝。
- **megler-w10m**（15254.603 真机）：内核在每次返回用户态时把 x18 设为 TEB，用户自己写入 x18 的值不会保留；
  TPIDR_EL0 按线程保存，15254 的 ntdll 不碰它。Android 侧的 TLS 因此可以与 Windows 代码共存。

## 8. 到 Start 的里程碑

| # | 内容 | 可观察的检查 |
|---|---|---|
| M0 **已通过** | win32kbase DComp 离线实验（5.4），单进程后双进程 | `GetConnectionBatch` 返回非空批次，内容随输入变化（第 11 节） |
| M1 | 15254 的 smss、csrss、wininit、services、lsass 在会话 0 运行 | `Global\LSA_SUBSYSTEM_INITIALIZED` 和 `Global\SC_AutoStartComplete` 都被置位 |
| M2 | RPCSS、DcomLaunch、CoreMessagingRegistrar；MinUser 可用 | 一个测试程序完成 `CoCreateInstance`；另一个用 MinUser 建窗口并收到自己投递的消息 |
| M3 | dwm.exe + mDWM + dwmcore + WARP | 帧缓冲出现 dwmcore 的纯色帧，dwm 连续运行 60 秒 |
| M4 | dcomp.dll 客户端：另一个进程提交一个带纯色内容的 visual | 帧缓冲指定位置是预期颜色；改偏移后颜色跟着移动 |
| M5 | AccountProvSvc、UserManager、StorageSvc、LaunchAppSvc、sihost | SAM 中有 DefApps；三个 WNF 状态按序发布；sihost 记录 `NavigationServer Started` |
| M6 | 换回 MobileUI（真实外壳） | `OnSystemUiLoaded`、`OnShellLoaded` 被调用；屏幕出现状态栏和导航栏 |
| M7 | 预配：pacman 与 StateRepository 数据库 | pacman.edb 中能查到 `…5602`，StateRepository 中能查到 SystemSettings |
| M8 | **Start** | StartHost.exe 运行，`WNF_SHL_START_READY` 被发布，磁贴可见 |
| M9 | 触摸输入（NtMIT/NtRIM） | 滑动 Start 会滚动，按住磁贴有反馈 |
| M10 | 启动 SystemSettings | 进程带 lowbox 令牌，设置首页首帧出现，返回键回到 Start |

M0 与 M1–M2 可以并行；M7 的数据库可以提前准备。M5 之前可用 2 节的 API set 开关直接启动 dwm。

## 9. 最大的未知

1. ~~DComp 代码的隐藏初始化~~：M0 已回答，只需设 3 个全局变量。剩下的问题是 dwmcore 和 dcomp.dll 真实运行时会不会走到没覆盖的代码（11.6）。
2. **dwmcore 的显示输出**：桌面目标在 WARP 上用哪种交换链，如何到达显示器（VidPn 主表面，还是 `PresentMultiPlaneOverlay3`），没有追踪。M3 回答。
3. **MinUser 与内核 CoreMessaging**：115 个调用只有 14 个同名实现；`NtMITCoreMsgK*` 协议未公开。这可能是 a2 之外最大的一块工作。
   后备办法是把 a2 扩大到 MIT/RIM，代价是 408 个导入，并要带上 win32kmin。
4. **进程死亡**：M0 证明调用之外被杀可以完全清理，调用中途被杀会损坏共享状态（11.4）。这对内核里所有跨进程共享的结构都适用，不只是合成。
   dwm 自己被杀、合成会话重启没有测。
5. **chamber 与能力检查**：SecRuntime、KSecExt.sys、LaunchAppSvc 对令牌内容的要求只看了导入和字符串。
6. **预配在用户态内核上能否跑通**：ESE、PhoneProvisioner、AppXSvc 的依赖面没有量化。
7. **ShellChrome 对电话、音频、传感器服务的依赖**：导入很多，缺席时是降级还是 FailFast 未知。

## 10. 工具与数据

- 分析用的一次性脚本（反向导入、调用闭包、WNF 名与模块对照、系统调用缺口）没有放进仓库；常用的工具在 `kernel/tools`。
- 数据来源：875 份解码后的 manifest，和按 `priority` 合并后的注册表（216 983 个键值，不含 updateos）；用 `crates/w10m-image` 可以重新得到。
- msdl 上没有公开 PDB：win32kbase、dwmcore、CoreMessaging、CoreUIComponents、ntoskrnl、ShellChrome、StartMenu、MinUser、usermgr、
  ExecManServer、ISM、Windows.UI、twinapi.appcore。有的：dwm、dcomp、mDWM、dwminit、dwmmobile、MobileUI、UIXMobile、UIXRender、sihost、
  wininit、win32k、win32kmin、win32u。

## 11. M0 实验：在用户态运行 win32kbase 的 DComp 代码

实验是一个独立的程序（C++ 加少量汇编，约 1140 行，用 NDK 编译的普通 arm64 程序），不在仓库里；其中可用的部分已移入内核（`kernel/src/dcomp/`）。**结果：通过。驱动没有打任何补丁。**

环境：测试 VM（Android 16，内核 6.12，4 KB 页，6 核，SELinux 关闭，adb shell 权限）。**没有在 App 沙盒内跑过。**

### 11.1 做法

- 映像映射在首选基址 0x1c0000000；代码和只读段（含导入表）每个进程私有，可写段（.data 等）来自会话 memfd，各进程共享。
- 会话内存 256 MB 固定在 0x1d0000000，放内核池、对象、句柄表、锁和每线程记录。
- EPROCESS、KTHREAD 用不可访问页上的假地址，执行驱动代码时 x18 指向不可访问页：任何直接访问都会触发 SIGSEGV 并报告位置。
- 1824 个导入全部绑定，没写的那些一调用就打印名字和调用栈并停止。新分配的池内存填 0xA5，释放后填 0xDD。

### 11.2 观察到的结果【测】

**单进程（25 项检查全部通过）**

- 输入：创建 visual 1、2；2 的宽 = 320；2 的相对偏移 X = 0.25；把 2 插到 1 下。取出的命令批次共 0x74 字节：

  ```
  10 | 017 | 2, 1f              创建 2，类型 0x1f
  10 | 017 | 1, 1f              创建 1
  14 | 03a | 1, 2, 0            把 2 插入 1，位置 0
  1c | 02e | 2, 320.0, 0        大小：两个 double
  24 | 02d | 2, 0.25, 0, …      相对偏移：double
  ```
  每行依次是大小、命令号、数据。大小与 dwmcore 分派函数检查的值全部一致。
- 外层是 0x28 字节的链表节点 {类型, 大小, 下一个, 通道号, …}：5 打开通道，6 关闭通道，7 命令，8 同步；与 dwmcore 循环处理的 5..8 一致。
- 内容随输入变化：只改宽度，下一批就只有一条 02e；整数属性不变时不发；不透明度 7.0 被截成 1.0；隐藏变成“移除子节点”，显示变成“插入”；
  50 次提交按顺序到达；第二个通道互不干扰。应用的资源 id 与 DWM 看到的 id 不同（5→3、40→3），由驱动映射。
- 84 种资源类型逐一创建、释放，每条命令的大小都能通过 dwmcore 的检查。
- 错误处理：不存在的资源 c0000022，无效类型或操作码 c000000d，坏句柄 c0000008，类型不符 c0000024。
- 异常：5 种坏用户指针（不可访问或只读，含在 memcpy 内部出错）都由驱动自己的 `__try` 变成 c0000005，没有遗留的锁。
- 收尾后没有遗留的池块（多出的 3 个属于实验程序自己）。

**多进程（10 项检查全部通过；每个应用都是 fork+exec，地址布局不同）**

- 一个应用提交 500 次，DWM 进程按顺序全部收到。
- 应用 1 创建共享目标并取得句柄，复制给应用 2，应用 2 打开后放进自己的树，两半的命令都到达 DWM。
- 应用创建共享内存段（类型 0x64），驱动附加到 DWM 进程，为它生成一个自己的句柄；DWM 用命令 0x180 里的句柄读到了应用写入的内容。
- 应用调用 `CreateDwmChannel` 被拒绝（c0000022）；84 种资源应用都可以创建。
- 4 个进程共 8 个线程同时提交、DWM 同时取帧：24000 次提交约 0.04–0.11 秒，不丢不乱。锁获取约 15 万次，跨线程争用约 800–2200 次。

### 11.3 数字

| | 静态统计 | 运行时【测】 |
|---|---|---|
| 导入总数 | 137 | **66**（会话初始化 22，最小路径 36，单进程全部 63） |
| 其中 ntoskrnl+HAL | 117 | **60** |
| 其中“要新写”的 | 74 | **37** |
| 闭包之外多出来的 | – | **0** |
| 函数段 | 1277 段，175 KB | 单进程跑到 341 段，其中 322 段在闭包内（约 55 KB，三分之一） |

实验里写了 109 个导入（闭包中 108 个）。闭包中没写的有 29 个：3 个 DWM 缩略图扩展、FastMutex 一对、6 个 Rtl 字符串/原子表/位图函数、
5 个注册表相关、2 个栈回溯、`ZwOpenProcess`、`ZwQueryInformationProcess`、`KeAddSystemServiceTable`、`SeExports` 等。

**需要预先设置的全局变量只有 3 个**（其余由 `DCompositionSessionInitialize` 自己设置）：

| 地址 | 内容 | 正常由谁设置 | 实验中的值 |
|---|---|---|---|
| 0x162010 | 会话号 gSessionId | DriverEntry 一侧 | 1 |
| 0x166af0 | W32UserProbeAddress | DriverEntry 一侧 | 0x7fffffff0000；不设时 CommitChannel 在 0x370fc 出错 |
| 0x167b78 | DWM 的 EPROCESS | `NtUserRegisterSessionPort`（0x71320） | DWM 进程的假地址 |

另外要为每个进程分配 W32PROCESS（大小取导出变量 `W32ProcessSize`，首字段是 EPROCESS），再调用 `DCompositionProcessCallout`；
composition 对象的打开、关闭、删除要转给 `W32CalloutDispatch` 的 19、20、21 号。手机上会话号应为 0，实验用的是 1【推】不影响。

**直接访问和特权指令**：KPCR（x18）0 次，EPROCESS 0 次，KTHREAD 0 次，EL1 或特权指令 0 次。会话空间只经 `MmMapViewInSessionSpace` 等函数使用。

### 11.4 进程被杀

被杀的应用由 DWM 进程里的另一个线程清理：恢复锁，再调用 `DCompositionProcessCallout(w, 0)`，关闭句柄。【测】

| 被杀的位置 | 应用在做什么 | 次数 | 结果 |
|---|---|---|---|
| 系统调用返回处（NT 的做法） | 反复提交 | 91 500 | 0 次失败，通道和进程对象全部释放 |
| 同上 | 反复创建、共享、释放资源和通道 | 34 000 | 0 次失败；约每 20 次多出一个 0x90 字节的批次对象，来源未查 |
| 任意一条指令 | 反复提交 | 162 000 | 全部继续运行（锁都恢复了），有泄漏；另有 1 次崩溃，见下 |
| 任意一条指令 | 反复创建、共享、释放 | 约 33 000（49 轮） | **29 轮以 DWM 进程崩溃告终**，约每 1150 次一次 |

- 最后一行的崩溃包括：批次节点指向已解除映射的内存，内容是 0xA5 或 0xDD（未初始化或已释放），以及驱动自己在 0x3bc08 读空指针。
  没有崩溃的那些轮次也留下了从未关闭的通道（DWM 会一直显示死掉的应用）和未释放的进程对象。
- 类型 0x27 同一时间只允许一个进程拥有（0x8b0c8 记录拥有者）。拥有者在调用中途被杀后，其他进程创建 0x27 和 0x2a 一直得到 c0000022。
- “任意指令、反复提交”中的 1 次崩溃：实验程序先增加队列计数、后写内容，被杀在两者之间就会解除错误的映射。故意在那里杀死，得到同样的崩溃；
  改正顺序后 34 500 次没有再出现。【推】原因就是它，因为改正之前也很少出现。

**结论**【推】：在每个线程的记录里登记所持的锁，足以让锁恢复，但驱动的链表和计数可能只改了一半，这从外面修不好。可行的做法：

1. 每个线程记录“是否正在内核调用中”（实验里的 `in_drv`）。进程死亡时该标记为 0，就按正常流程清理，表中前两行说明这是可靠的。
2. 标记不为 0，就恢复锁，然后重启图形会话（dwm 和应用）。Android 通常杀后台空闲进程，这时标记几乎总是 0；
   一次“改属性、处理、提交”约 1 微秒，前台应用每秒 60 帧时，处在调用中的时间也远小于 1%。
3. 若以后发现不够，再把这些调用转到不会单独被杀的会话宿主进程中执行，代价是每次调用一次进程切换，并要复制用户指针指向的数据。

### 11.5 实验中查清的问题

实验程序自己的错误，移植到内核时要避免：

- 内核句柄表是全局的，却用了各进程自己的锁，4 个进程同时创建通道时偶发失败。加专用锁后，同一压力测试由 3 轮中 2 轮失败变为 0。
- 清理线程不能是合成线程本身：它可能正等着死者持有的锁。清理线程也必须事先加入会话。
- 跨进程解除映射的队列要能容纳对方的全部映射，64 项会溢出。对方长时间不进入内核时，这些映射一直不释放，正式实现要能唤醒它。
- 更新共享结构时要按“被杀只会泄漏、不会多释放”的顺序写：先加引用再登记，先写内容再加计数。

驱动本身的行为：

- `NtDCompositionCreateConnection` **不检查调用者**。应用调用它之后，DWM 取帧时在 0x20d08 崩溃。内核应在外面拦住非 DWM 进程。【测】崩溃；【推】原因是连接被重新初始化
- 应用不等待就连续提交时，批次会一直堆积，直到会话内存（256 MB）用完。正式实现需要每进程配额。

### 11.6 没有覆盖的部分

- 真实的 dwmcore.dll 和 dcomp.dll 没有参与，两端都是手写的；命令只按大小核对，没有检验 dwmcore 是否接受其内容。
- 48 个入口用了 14 个。没用到的包括同步对象、等待通道、丢弃帧、帧统计、指针捕获、DWM 批次提交。
- 动画、合成表面和交换链、输入 sink、Token、缩略图没有测；84 种资源只测了创建和释放，属性只测了 0x1f、0x84、0x64。
- 打开共享对象时的安全检查：驱动生成了安全描述符，实验没有执行检查。
- dwm 被杀后重新连接、图形会话重启（11.4 的做法 2 依赖它）、App 沙盒和 SELinux、`__finally` 和多层展开、把映射放进别的进程（从未被请求）。

### 11.7 判断

- 推荐不变：**采用 a2**。最可能推翻它的两件事（隐藏初始化、跨进程数据和锁）都没有发生。a1 只作为单个资源类型出问题时的局部替换。
  进程中途被杀的问题换成 a1 也存在：只要共享状态由应用进程直接修改就会有。
- 移入内核时可直接用的：映像加载（`pe.cpp`）、异常分派（`seh.cpp`）、导入跳板（`thunk.S`、`drv.cpp`）、锁和恢复（`ntos.cpp`、`session.cpp`）。
  要换掉的：对象、句柄、事件、区段、令牌，改接内核已有的实现；池可以沿用。
- 剩余工作：① 上述对接；② 29 个未写的导入，按走到的先后补；③ 合成表面和输入 sink 的 30 个入口（静态上再加 8 个要写的函数）；
  ④ 进程死亡通知接到内核的进程管理，加上 11.4 的标记和图形会话重启；⑤ 打开共享对象的安全检查（可先放行）；
  ⑥ 非 DWM 进程的入口检查和每进程内存配额；⑦ `__finally` 的展开。
- 下一个能推翻推荐的实验是 M3：真实的 dwmcore 用这套代码取批次并画出一帧。
