# 速热 HeatUp v2.2.0

原生 Android 快速升温 / 压力测试工具：统一负载引擎驱动 CPU、GPU、网络、振动、扬声器、闪光灯与高亮屏幕，让手机快速发热；同时提供带来源与失败原因的只读设备监控、多轮中位数性能跑分，以及 JSON / CSV 数据导出。

![速热主界面](docs/screenshots/dashboard.png)

## 功能

- **三档强度 + 自定义强度**：温和（半核 + 轻载）、极速（全核 + GPU 中载）、烤机（双倍线程 + GPU 满载）；负载强度 30%–100% 可调，CPU 以占空比调节，GPU 以 shader 循环数调节。
- **统一负载引擎**：CPU / GPU / 网络 / 振动 / 扬声器 / 闪光灯全部实现同一 `LoadModule` 状态机（requested / active / error / stopped），单个模块失败不影响其他模块；停止按逆序执行；每次启动使用独立 generation，快速重启不会让旧线程复活或泄漏。
- **独立模块开关**：CPU、GPU 可单独关闭；网络、振动、强光屏幕、扬声器、闪光灯各自开关。
- **实时监控**：电池温度仪表盘、温度趋势、CPU/SoC 温度、系统热状态、运行时长、网络流量与限速；新增只读「设备监控」页，展示每核频率/利用率、cluster、GPU、电池电压/电流/功率/能量积分、内存、系统负载、热区列表及每项数据来源，读不到的项显示 N/A 并给出具体原因（如 `/proc/stat 无读取权限`）。已授予 Root 时自动启用只读 Root 增强读取，读取被 SELinux 限制的 `/proc/stat`、`/proc/loadavg`、`/proc/meminfo`、KGSL 频率/利用率/温度、电池电流/电压/温度，并在来源中标注 `(root)`。
- **性能跑分**：CPU 单核 / 多核 / 持续、GPU 三组 EGL 离屏渲染配置（256²/64、512²/128、1024²/256）、内存顺序读写与随机访问、应用私有 cacheDir 存储顺序/随机 IO。支持 1 / 3 / 5 轮测试，输出中位数、最小值、最大值、波动率，并区分初始化耗时与正式测试耗时；不生成综合评分。
- **数据导出**：跑分结果支持 JSON / CSV 导出；监控历史（最多 600 条）支持 JSON / CSV 导出；通过 Android Storage Access Framework（`ACTION_CREATE_DOCUMENT`）由用户选择保存位置，导出内容包含设备、系统版本、测试时间、单位与数据来源。
- **启动预检与自动停止**：最长运行 5 / 10 / 20 分钟或不限；电池温度保护 40–50°C 或关闭。启用保护时，启动或应用配置前若已达阈值或读不到温度，则不启动负载；运行中连续 3 次超温或连续 3 次缺失读数即停止。系统热状态一旦采样达到「严重」或更高，无论是否启用电池温度保护都会停止。
- **后台运行**：前台服务（Android 14+ 声明 `specialUse` 类型）+ WakeLock + 通知栏停止按钮；强光模式运行时会显示全屏白屏加热页。
- **安全的 Root 性能模式**：仅把设备支持且存在的 CPU/GPU governor 切换为 `performance`，并可解除 ColorOS 对应用 cgroup 的冻结；**不停止 thermal-engine / thermal-hal、不禁用 thermal zone / cooling device、不关闭 GPU throttling、不修改热保护阈值与 min/max 频率限制**。每次运行保存独立状态文件，停止/异常/下次启动时自动恢复。

## 截图

| 仪表盘 | 负载模块 | 强光加热 |
| --- | --- | --- |
| ![仪表盘](docs/screenshots/dashboard.png) | ![负载模块](docs/screenshots/modules.png) | ![强光加热](docs/screenshots/heating.png) |

![设备监控 v2.1](docs/screenshots/monitor_v21.png)

## 安装

从 [Releases](../../releases) 下载已发布的 APK。若要体验当前分支的改动，可按下方步骤自行构建。

- 包名：`com.lyrnox.heatup`
- 最低系统：Android 7.0（API 24）
- 目标系统：Android 16（API 36）；历史版本真机记录见 [测试记录](docs/AUDIT.md)
- 签名：APK Signature Scheme v2 + v3

## 使用

1. 打开「速热」，选择强度模式（默认「极速」），按需调整「负载强度」。
2. 在「负载模块」中开关 CPU、GPU、网络、振动、强光屏幕、扬声器、闪光灯、Root 性能模式；Root 状态会显示「未启用 / 授权中 / 生效 / 恢复待处理 / 失败原因」。
3. 至少选择一个有效负载（温和模式不启用 GPU，Root 性能模式本身不算负载）。设置时限和温度保护，点击「开始升温」。待机时主界面每 5 秒刷新温度，离开页面后暂停预览。
4. 可在页面顶部取消启动或停止升温，也可使用强光页或通知栏的停止按钮。切换 Root 模式会先暂停负载，完成后重新预检；同一轮内切换网络模块或模式会保留累计下载量。
5. 顶部「监控 / 跑分」进入只读设备监控和性能跑分。离开监控页时暂停采样，返回后重新建立 CPU 和功率基线，暂停期间不计入累计能量。两页均可后台导出 JSON / CSV。

## Root 性能模式与安全边界

Root 脚本的唯一权威实现位于 [`tools/heatup_root.sh`](tools/heatup_root.sh)，App 构建时复制到 `assets/`，由 `RootController` 通过 `su -c sh ...` 在后台线程执行。其他脚本只是安全包装：

| 脚本 | 作用 |
| --- | --- |
| `heatup_root.sh apply [app_pid]` | 加锁并先恢复遗留状态；动态发现 `policy*/scaling_governor` 与受支持的 GPU devfreq governor，仅保存并切换到 `performance`；可选保存 cgroup.freeze 权限并解除冻结；状态文件与 pointer 原子写入 |
| `heatup_root.sh restore` / `recover` | 恢复当前与所有遗留状态；恢复失败时保留状态文件并返回非零；恢复成功后清理状态与 pointer |
| `root_boost.sh [pid]` / `root_restore.sh` | 上述 `apply` / `restore` 的包装 |
| `root_heater.sh [秒数] [pid]` | 安全独立 CPU 压力辅助：仅应用安全 governor + CPU 工作线程，到时/收到停止标记后恢复，**不关闭温控** |
| `root_keeper.sh` | 跟随应用引擎：应用安全 profile 并解除冻结，应用停止后恢复；**不关闭温控** |

状态目录为 `/data/local/tmp/heatup_root_states/`（700，状态文件 600），指针为 `/data/local/tmp/heatup_root_current`。每次 apply 使用独立 `state_<时间>_<pid>.env` 文件，先写临时文件再原子改名，pointer 同样通过临时文件原子替换；锁带 PID、启动时间和命令校验，避免 PID 复用误判，且释放锁前校验归属，不会删除其他进程的锁。

恢复逻辑逐行校验状态路径、governor、uid/gid/mode，损坏文件或写入校验失败时保留状态文件并返回非零；`RootStateManager` 使用同步 `commit()` 记录 pending/active 与最后错误，App 启动或服务启动时 `RecoveryManager` 会恢复遗留状态（包括进程被杀、系统重启后遗留的 state 文件）。Root 命令遇到其他 Root 操作占用锁时会短暂重试；Root 不可用或拒绝时自动回退非 Root 运行，UI 明确显示失败原因。

**明确不做的事**：不执行 `stop thermal-engine` / `stop vendor.thermal-hal`，不写 `thermal_zone*/mode`，不写 `cooling_device*/cur_state`，不写 `min_pwrlevel` / `max_pwrlevel` / `throttling`，不修改任何热保护阈值。系统温控始终有效。

```sh
# 手动应用 / 恢复（KernelSU / uid 0）
su -c 'sh tools/heatup_root.sh apply'
su -c 'sh tools/heatup_root.sh restore'

# 安全独立加热辅助（默认 600 秒）
su -c 'sh tools/root_heater.sh 600'
```

> ColorOS / OPPO / 一加可能在应用切后台后冻结应用 cgroup。Root 模式会保存 `cgroup.freeze` 的属主与权限，临时改为 `0:0 444` 并写 0 解冻；恢复时还原属主与权限（保持解冻状态，避免把应用重新冻结）。非 Root 时仍可能被系统冻结，这是系统行为。

## 传感器与数据规则

- 温度：按 `ThermalClassifier` 对 `/sys/class/thermal/thermal_zone*` 的 type 分类（CPU / GPU / SoC / Skin / PMIC / Battery / Unknown / Ignored），跳过 disabled / ignored / 无效值；CPU 温度优先 CPU 类，其次 SoC，不拿任意最高 zone；电池温度优先 BatteryManager sticky intent，其次 sysfs。
- 单位：热区温度自动识别 m°C / 0.1°C / °C；电池温度按 0.1°C 或 m°C；电流根据量级推断 mA / µA 并换算为 A；电压 µV/mV 换算为 V。
- 不可读数据：显示 N/A 并给出具体原因，不填占位或伪造数据。Android 17 / ColorOS 上普通应用可能被 SELinux 拒绝读取 `/proc/stat` 与 KGSL `gpuclk` / `gpu_busy_percentage` / `temp`；已授予 Root 时监控页通过一次只读 `su` 批处理读取这些节点并在来源标注 `(root)`，未授权时显示 N/A 与原因，GPU 温度回退到可读的热区并标注来源。
- 独立传感器：热区列表保留每个 zone 的类型、分类、mode、状态、原因、原始值、归一化温度与路径；不合并不同传感器。
- GPU 状态：`requested` 与 `active` 分离，只有首帧成功渲染且无 GL/EGL 错误后才标记 active；帧计数与 fps 来自真实渲染循环。
- 网络：默认不设总流量上限，会持续下载直到用户停止或触发自动停止；`TrafficBudget` 仍支持显式上限（用于并发测试/限速场景），限速使用共享令牌桶；停止会关闭流与连接。

## 架构

```text
MainActivity ── Intent ──> HeatService (前台服务)
   │                         ├── HandlerThread "HeatWorker"：采样 / 启停 / Root / 通知更新
   │                         ├── StressEngine ──> CpuBurner / GpuBurner / NetworkBurner /
   │                         │                    VibeBurner / SpeakerBurner / TorchBurner
   │                         ├── ThermalMonitor ──> ThermalClassifier / ThermalSensor
   │                         └── PerformanceController ──> RootController ──> assets/heatup_root.sh
   ├── MonitorActivity ──> DeviceMonitor（只读采样） + MonitorExporter（JSON/CSV + SAF）
   └── BenchmarkActivity ──> BenchmarkEngine（多轮统计） + BenchmarkExport（JSON/CSV + SAF）
```

核心类：

- `HeatConfig` / `LoadSettings`：配置与模块参数推导（强度、模式、CPU 占空比、GPU 参数、网络线程/上限（默认无上限）/限速）。
- `StressEngine`：按模块差异启停/重启，单个模块失败不影响其他模块，失败模块在下次配置更新时可重试。
- `ThermalMonitor` / `ThermalClassifier` / `ThermalSensor`：热区发现、分类、单位归一化、来源与失败原因记录。
- `DeviceInspector` / `DeviceMonitor`：动态发现 CPU policy、GPU 节点、电池与系统信息，只读采样并保留来源与错误原因。
- `BenchmarkEngine` / `BenchmarkStats` / `BenchmarkResult` / `BenchmarkExport`：CPU / GPU / 内存 / 存储多轮测试、中位数统计、条件记录与导出。
- `RootController` / `PerformanceController` / `RootStateManager` / `RecoveryManager`：安全 Root 脚本执行、锁重试、状态持久化与异常恢复。
- `MonitorExporter`：监控历史 JSON / CSV 导出。
- `HeatGaugeView` / `SparklineView`：自定义仪表盘、趋势曲线与跑分曲线。

## 构建

依赖：

- JDK 17
- Android SDK Platform 36（`android.jar`；脚本会优先选择 36，其次 35/34）
- Android build-tools（`aapt2`、`dx` 或 `d8`、`zipalign`、`apksigner`）
- Bash 4.4+、GNU coreutils、Python 3（生成版本信息；仅重新生成图标时需要 Pillow）

```sh
export ANDROID_SDK_ROOT=/path/to/android-sdk
./build.sh
```

脚本支持 `ANDROID_SDK_ROOT` / `ANDROID_HOME`、`BUILD_TOOLS`、`ANDROID_JAR`、`AAPT2`、`JAVA_HOME`；未指定 `AAPT2` 时优先使用 `/opt/aapt2-new/aapt2-run`（如存在）。构建前会把 `tools/heatup_root.sh` 复制到 `assets/` 并打入 APK。`tools/version.py` 从 `AndroidManifest.xml` 生成导出版本和 APK 文件名，当前输出 `dist/HeatUp-v2.2.0.apk`。

签名沿用本地 `keystore/heatup.p12`。可用 `HEATUP_KEY_PASS` 传入对应口令，未设置时兼容旧版开发口令。新建发布密钥前请设置独立口令并妥善备份；修改环境变量不会修改已有密钥库的密码。

重新生成桌面图标：

```sh
python3 tools/make_icons.py
```

## 测试

```sh
# JVM 核心测试：TrafficBudget 并发上限与无上限、ThermalClassifier、LoadSettings、
# CpuBurner 启停/占空比、NetworkBurner 精确上限/限速/断网取消、
# 快速重启线程泄漏、温度保护与启停、监控连续性、跑分精度与 JSON/CSV 导出
# 找到 API 36 android.jar 或显式设置 ANDROID_JAR 时，额外校验 600 条模拟记录和写入失败
./tests/run_tests.sh

# 真机 Root 脚本安全/恢复测试（需 uid 0；设备上复制 tools/ 与 tests/device_root_test.sh 到同一目录）
su -c 'sh /path/to/device_root_test.sh'
```

测试覆盖与真机验证记录见 [`docs/AUDIT.md`](docs/AUDIT.md)。

## 已知限制

- 非 Root 应用在部分系统上无法读取 `/proc/stat`、KGSL 频率/利用率/温度、sysfs 电池电流，监控页显示 N/A 与具体原因；授予 Root 后自动使用只读 Root 增强读取（来源标注 `(root)`），不伪造替代值。
- 部分设备内核未暴露 GPU governor 节点（例如本机 `/sys/class/kgsl/kgsl-3d0/devfreq/governor` 不存在），该行仍显示 N/A 并标注“未发现 governor 节点”；这是硬件/内核节点缺失，不是权限问题。
- 存储跑分使用应用私有 `cacheDir/heatup_bench`，测试结束删除临时文件并清理旧临时文件；随机 IOPS 受文件系统缓存/压缩影响，结果仅用于相同条件下横向比较。
- 网络负载默认无上限，会持续下载直到手动停止或自动停止，请留意流量套餐；界面显示已下载流量与“无上限”。
- Root 模式依赖 KernelSU / Magisk 等 su 授权；首次开启可能弹出授权提示。应用进程被系统强制停止后，下次打开 App 或启动服务会自动恢复遗留 governor/cgroup 状态；若 Root 权限被撤销，恢复会保持 pending 并显示错误，待 Root 恢复后重试。
- 强光屏幕、扬声器和闪光灯会明显增加耗电与发热；扬声器负载会以最大音量播放低频噪声。
- 极端高温会加速电池老化；请保持通风并设置温度保护。

## License

[MIT](LICENSE)
