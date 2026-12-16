# 速热 HeatUp v2.0.0

原生 Android 快速升温 / 压力测试工具：统一负载引擎驱动 CPU、GPU、网络、振动、扬声器、闪光灯与高亮屏幕，让手机快速发热；同时提供只读设备监控与不生成综合评分的原始性能跑分。

![速热主界面](docs/screenshots/dashboard.png)

## 功能

- **三档强度 + 自定义强度**：温和（半核 + 轻载）、极速（全核 + GPU 中载）、烤机（双倍线程 + GPU 满载）；负载强度 30%–100% 可调，CPU 以占空比调节，GPU 以 shader 循环数调节。
- **统一负载引擎**：CPU / GPU / 网络 / 振动 / 扬声器 / 闪光灯全部实现同一 `LoadModule` 状态机（requested → active / error / stopped），单个模块失败不影响其他模块；停止按逆序执行并带超时。
- **独立模块开关**：CPU、GPU 可单独关闭；网络、振动、强光屏幕、扬声器、闪光灯各自开关。
- **实时监控**：电池温度仪表盘、温度趋势、CPU/SoC 温度、系统热状态、运行时长、网络流量与限速；新增只读「设备监控」页，展示每核频率/利用率、cluster、GPU、电池电压/电流/功率/能量积分、内存、系统负载、热区列表及每项数据来源，读不到的一律显示 N/A。
- **性能跑分**：CPU 单核 / 多核 / 持续（固定 `cpu-int-fp-mix-v1` 整数 + 浮点混合负载，逐秒曲线）、GPU 三组 EGL 离屏渲染配置（256²/64、512²/128、1024²/256）、内存顺序读写与随机访问、应用 cacheDir 存储顺序/随机 IO。只输出原始指标与测试条件，不生成综合评分。
- **自动停止**：最长运行 5 / 10 / 20 分钟或不限；电池温度保护 40–50°C 或关闭；系统热状态达到「严重」自动停止。
- **后台运行**：前台服务（Android 14+ 声明 `specialUse` 类型）+ WakeLock + 通知栏停止按钮；强光模式运行时会显示全屏白屏加热页。
- **安全的 Root 性能模式**：仅把设备支持且存在的 CPU/GPU governor 切换为 `performance`，并可解除 ColorOS 对应用 cgroup 的冻结；**不停止 thermal-engine / thermal-hal、不禁用 thermal zone / cooling device、不关闭 GPU throttling、不修改热保护阈值与 min/max 频率限制**。每次运行保存独立状态文件，停止/异常/下次启动时自动恢复。

## 截图

| 仪表盘 | 负载模块 | 强光加热 |
| --- | --- | --- |
| ![仪表盘](docs/screenshots/dashboard.png) | ![负载模块](docs/screenshots/modules.png) | ![强光加热](docs/screenshots/heating.png) |

## 安装

从 [Releases](../../releases) 下载 `HeatUp-v2.0.0.apk` 安装即可。

- 包名：`com.lyrnox.heatup`
- 最低系统：Android 7.0（API 24）
- 目标系统：Android 16（API 36），已在 Android 17（API 37）真机验证
- 签名：APK Signature Scheme v2 + v3

## 使用

1. 打开「速热」，选择强度模式（默认「极速」），按需调整「负载强度」。
2. 在「负载模块」中开关 CPU、GPU、网络、振动、强光屏幕、扬声器、闪光灯、Root 性能模式。
3. 设置最长运行时间和温度保护，点击「开始升温」。
4. 运行时通知栏显示电池温度、运行时长、网络流量与「停止升温」按钮。
5. 顶部「监控 / 跑分」可进入只读设备监控和性能跑分；跑分在后台线程执行，可随时取消。

## Root 性能模式与安全边界

Root 脚本的唯一权威实现位于 [`tools/heatup_root.sh`](tools/heatup_root.sh)，App 构建时复制到 `assets/`，由 `RootController` 通过 `su -c sh ...` 在后台线程执行。其他脚本只是安全包装：

| 脚本 | 作用 |
| --- | --- |
| `heatup_root.sh apply [app_pid]` | 先恢复遗留状态；动态发现 `policy*/scaling_governor` 与受支持的 GPU devfreq governor，仅保存并切换到 `performance`；可选保存 cgroup.freeze 权限并解除冻结 |
| `heatup_root.sh restore` | 恢复当前状态文件中的 governor 与 cgroup 权限/属主，删除状态文件与指针 |
| `heatup_root.sh recover` | 恢复所有遗留 `state_*.env` 状态文件（异常退出、进程被杀后的兜底） |
| `root_boost.sh [pid]` / `root_restore.sh` | 上述 `apply` / `restore` 的包装 |
| `root_heater.sh [秒数] [pid]` | 安全独立 CPU 压力辅助：仅应用安全 governor + CPU 工作线程，到时/收到停止标记后恢复，**不关闭温控** |
| `root_keeper.sh` | 跟随应用引擎：应用安全 profile 并解除冻结，应用停止后恢复；**不关闭温控** |

状态目录为 `/data/local/tmp/heatup_root_states/`，指针为 `/data/local/tmp/heatup_root_current`；每次 apply 使用独立 `state_<时间>_<pid>.env` 文件，原子写入指针，并在加锁后先恢复旧状态，避免快照被截断覆盖。锁带 PID 陈旧检测。

**明确不做的事**：不执行 `stop thermal-engine` / `stop vendor.thermal-hal`，不写 `thermal_zone*/mode`，不写 `cooling_device*/cur_state`，不写 `min_pwrlevel` / `max_pwrlevel` / `throttling`，不修改任何热保护阈值。系统温控始终有效；Root 模式只影响 governor 与可选 cgroup 解冻。Root 不可用或拒绝时自动回退非 Root 运行，UI 明确显示「Root 不可用」。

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
- 不可读数据：显示 N/A，不填占位或伪造数据。Android 17 / ColorOS 上普通应用可能被 SELinux 拒绝读取 `/proc/stat` 与 KGSL `gpuclk` / `gpu_busy_percentage` / `temp`，此时监控页对应项显示 N/A，GPU 温度回退到可读的热区并标注来源。
- GPU 状态：`requested` 与 `active` 分离，只有首帧成功渲染且无 GL 错误后才标记 active；帧计数与 fps 来自真实渲染循环。
- 网络：`TrafficBudget` 统一预留/提交，多线程下总流量精确不超过 1 GiB 上限；限速使用共享令牌桶；停止会关闭流与连接。

## 架构

```text
MainActivity ── Intent ──> HeatService (前台服务)
   │                         ├── HandlerThread "HeatWorker"：采样 / 启停 / Root / 通知更新
   │                         ├── StressEngine ──> CpuBurner / GpuBurner / NetworkBurner /
   │                         │                    VibeBurner / SpeakerBurner / TorchBurner
   │                         ├── ThermalMonitor ──> ThermalClassifier / ThermalSensor
   │                         └── PerformanceController ──> RootController ──> assets/heatup_root.sh
   ├── MonitorActivity ──> DeviceMonitor（只读采样，独立后台线程）
   └── BenchmarkActivity ──> BenchmarkEngine（单线程 Executor，可取消）
```

核心类：

- `HeatConfig` / `LoadSettings`：配置与模块参数推导（强度、模式、CPU 占空比、GPU 参数、网络线程/上限/限速）。
- `StressEngine`：按模块差异启停/重启，单个模块失败不影响其他模块；`getModuleInfos()` 输出真实模块状态。
- `ThermalMonitor` / `ThermalClassifier` / `ThermalSensor`：热区发现、分类、单位归一化与来源记录。
- `DeviceInspector` / `DeviceMonitor`：动态发现 CPU policy、GPU 节点、电池与系统信息，只读采样并保留来源。
- `BenchmarkEngine`：CPU / GPU / 内存 / 存储原始指标，参数校验与取消检查，结果附带设备与热状态条件。
- `RootController` / `PerformanceController` / `RootStateManager` / `RecoveryManager`：安全 Root 脚本执行、状态持久化与异常恢复。
- `HeatGaugeView` / `SparklineView`：自定义仪表盘、趋势曲线与跑分曲线。

## 构建

依赖：

- JDK 17
- Android SDK Platform 36（`android.jar`；脚本会优先选择 36，其次 35/34）
- Android build-tools（`aapt2`、`dx`、`zipalign`、`apksigner`）
- Python 3 + Pillow（仅重新生成图标时需要）

```sh
export ANDROID_SDK_ROOT=/path/to/android-sdk
./build.sh
```

脚本会优先读取环境变量 `ANDROID_SDK_ROOT` / `ANDROID_HOME`、`BUILD_TOOLS`、`ANDROID_JAR`、`AAPT2`、`JAVA_HOME`；若存在 `/opt/aapt2-new/aapt2-run` 则优先使用它（用于在旧 build-tools 环境中编译 API 36 资源）。构建前会把 `tools/heatup_root.sh` 复制到 `assets/` 并打入 APK。输出文件为 `dist/HeatUp-v2.0.0.apk`。

重新生成桌面图标：

```sh
python3 tools/make_icons.py
```

## 测试

```sh
# JVM 核心测试：TrafficBudget 并发上限、ThermalClassifier、LoadSettings、
# CpuBurner 启停/占空比、NetworkBurner 精确上限/限速/断网取消
./tests/run_tests.sh

# 真机 Root 脚本安全测试（需 uid 0；设备上复制 tools/ 与 tests/device_root_test.sh 到同一目录）
su -c 'sh /path/to/device_root_test.sh'
```

测试覆盖与真机验证记录见 [`docs/AUDIT.md`](docs/AUDIT.md)。

## 已知限制

- 非 Root 应用在部分系统上无法读取 `/proc/stat`、KGSL 频率/利用率/温度，监控页显示 N/A；不伪造替代值。
- 强光屏幕、扬声器和闪光灯会明显增加耗电与发热；扬声器负载会以最大音量播放低频噪声。
- 网络负载每次启动最多下载 1 GiB；请确认流量充足。
- 存储跑分受文件系统缓存、压缩与剩余空间影响，随机 IOPS 可能明显高于真实闪存持续性能，结果仅用于相同条件下横向比较。
- Root 模式依赖 KernelSU / Magisk 等 su 授权；首次开启可能弹出授权提示。应用进程被系统强制停止后，下次打开 App 或启动服务会自动恢复遗留 governor/cgroup 状态。
- 极端高温会加速电池老化；请保持通风并设置温度保护。

## License

[MIT](LICENSE)
