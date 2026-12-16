# HeatUp 源码审计与修复报告

审计对象：`https://github.com/lyrnoxfan/HeatUp`，基线提交 `620cbdd`（v1.1.0）。
本报告按严重级别记录问题、原因、修复与验证；行号指基线版本（`git show 620cbdd:<file>`）。

## Critical

### C1. 旧 Root 脚本主动关闭系统温控

- 位置：`tools/root_boost.sh:28-40`、`tools/root_heater.sh:35-40`、`tools/root_keeper.sh:34-39`、`tools/root_restore.sh:34-43`。
- 问题：停止 `thermal-engine` 与 `vendor.thermal-hal`；遍历所有 `thermal_zone*` 写 `mode=disabled`；把所有 `cooling_device*` 的 `cur_state` 写 0；关闭 KGSL `throttling` 并改 `min_pwrlevel/max_pwrlevel`。这些操作会让设备在过热时失去硬件/内核保护。
- 修复：重写为安全边界，只切换设备支持且存在的 governor；彻底移除所有 thermal-engine / thermal_zone / cooling_device / throttling / pwrlevel 写入。唯一权威脚本为 `tools/heatup_root.sh`，其余脚本为包装。
- 验证：`tests/device_root_test.sh` 在 Android 17 真机前后对比：thermal-engine/thermal-hal 始终 `running`，zone0/zone24 mode 始终 `enabled`，cooling_device0=0，kgsl throttling=0；CPU governor 从 `walt` → `performance` → `walt`。

### C2. Root 快照被覆盖、异常退出无法恢复

- 位置：`tools/root_boost.sh:3,20-24`（固定 `ORIG=/data/local/tmp/heatup_orig.txt`，每次 `>` 截断覆盖）、`tools/root_heater.sh:49`、`tools/root_keeper.sh:24`（`chmod 444 cgroup.freeze` 后不恢复权限）。
- 问题：第二次应用会覆盖第一次的原始值；脚本被 kill 或异常退出时不会恢复 governor/cgroup 权限，设备可能长期停留在 performance 或 444 权限。
- 修复：每次 apply 使用独立 `state_<ts>_<pid>.env`，原子更新 pointer；加锁并检测陈旧 PID；apply 前先 `recover_all`；提供 `restore` / `recover`；cgroup 保存 uid/gid/mode 并恢复。App 启动/服务启动调用 `RecoveryManager` 恢复遗留状态。
- 验证：连续 apply 两次后仅剩 1 个 state 文件；`restore` 与 `recover` 后 governor 恢复 `walt`，cgroup 从 `0:0:444` 恢复为 `1000:1000:775`，state/pointer 清空。

## High

### H1. HeatService 主线程执行阻塞操作，存在 ANR 风险

- 位置：`HeatService.java:36,69-119`（主 Handler 执行 `monitor.read()`、`engine.start/stop`，stop join 最长 1.5s/线程）；`MainActivity.java:493`（主线程 `previewMonitor.read()`）。
- 修复：HeatService 使用 `HandlerThread("HeatWorker")` + worker Handler 串行执行采样、模块启停、Root 操作与清理；主线程只做 `startForeground`/`stopSelf`/通知 UI。MainActivity 预览温度改为单线程 Executor 异步读取后回主线程更新。
- 验证：服务启动/停止期间主线程无阻塞；真机连续启停与 root apply/restore 均在 worker 执行。

### H2. NetworkBurner 多线程流量上限竞态

- 位置：`NetworkBurner.java:48,70-71`（`bytes.get() < MAX_BYTES` 检查后再 `addAndGet`，多线程可超 1 GiB）。
- 修复：引入 `TrafficBudget` 原子预留/提交/释放，所有线程共享同一预算；停止时关闭流与连接；共享令牌桶限速；新增速率与上限状态。
- 验证：JVM 并发测试 8 线程、上限 1,000,003 字节，最终 committed 精确等于上限；本地 HTTP 服务器测试 4 线程、500,000 字节上限精确达到且不超；测试过程中发现并修复了“其他线程预留未提交时提前判定上限”的 bug。

### H3. ThermalMonitor 误把任意热区当 CPU 温度、无法区分不可读

- 位置：`ThermalMonitor.java:94-122`（扫描全部 thermal_zone，fallback 取最高值，不区分类型/状态/来源）。
- 修复：新增 `ThermalClassifier` / `ThermalSensor`，按 type 分类，跳过 ignored/disabled/无效值；CPU 温度优先 CPU 类，其次 SoC；电池温度带来源；记录路径/type/mode/raw/tempC/source；API<29 热状态为 N/A；不可读显示 N/A。
- 验证：JVM 测试覆盖分类与单位归一化；真机 CPU 温度来自 CPU 热区（如 55.7°C），GPU 温度优先 KGSL，不可读时回退 `gpuss-6` 热区并标注来源。

### H4. GPU 请求与真实运行状态混淆

- 位置：`GpuBurner.java:54-69,157-159`（仅设置 running/active，无帧计数、fps、GL 错误校验，EGL/GL 清理不完整）。
- 修复：实现 `LoadModule` 状态机 requested/running/active/error；首帧成功且无 GL 错误后才 active；校验 attrib/uniform/GL error；统计真实帧数与 fps；支持 fpsLimit；完整 EGL/GL 清理；错误信息上报 UI。
- 验证：真机 Benchmark GPU 三组配置均真实出帧（256²/64 ≈1069.8 fps，512²/128 ≈288.9 fps，1024²/256 ≈129.5 fps，持续曲线 122.76–135.79 fps）；HeatService 运行时 `HeatGpu` 线程与帧计数正常。

### H5. MainActivity 暴露 `auto_start` 外部 Intent 后门

- 位置：`MainActivity.java:108-116`（exported launcher Activity 读取 `auto_start` extra 并直接启动加热）。
- 修复：移除该逻辑与 `configFromIntent`；仅允许用户在界面内点击开始，或由本应用服务接收配置。
- 验证：`AndroidManifest.xml` 中 MainActivity 仍为 launcher（exported=true），但不再响应 `auto_start`。

### H6. targetSdk 33 缺少 Android 14+ 前台服务类型声明

- 位置：`AndroidManifest.xml:9,41`（targetSdk 33，`HeatService` 未声明 foregroundServiceType），Android 14+ 启动会抛 `MissingForegroundServiceTypeException`。
- 修复：升级 `targetSdkVersion=36`、`versionCode=3`、`versionName=2.0.0`；manifest 增加 `FOREGROUND_SERVICE_SPECIAL_USE` 权限、`android:foregroundServiceType="specialUse"` 与 `PROPERTY_SPECIAL_USE_FGS_SUBTYPE` 属性；API 34+ 使用三参 `startForeground(id, notification, FOREGROUND_SERVICE_TYPE_SPECIAL_USE)`。
- 验证：Android 17 真机 `dumpsys activity services` 显示 `isForeground=true foregroundId=1201 types=0x40000000`，通知正常，无异常。

## Medium

### M1. CPU 负载只有线程数、无占空比与统一接口

- 位置：`CpuBurner.java`（基线仅有固定忙循环线程）。
- 修复：实现 `LoadModule`，支持线程数 + 占空比（8ms 工作 burst + idle sleep）、线程本地累加、`AtomicLong` workUnits、快速停止；`LoadSettings` 按模式与强度推导参数。
- 验证：JVM 测试 5 轮启停，停止耗时 <1.2s，停止后 workUnits 不再增长；真机服务运行 16 个 `HeatCpu-*` 线程。

### M2. NetworkBurner 无速率限制/精确统计/快速取消

- 位置：`NetworkBurner.java:106-131`（stop 依赖连接读超时，可能等待较久）。
- 修复：共享令牌桶限速、全局预算精确统计、关闭输入流与连接、状态 LIMIT/STOPPED、速率统计。
- 验证：JVM 测试 100 KB/s 限速 1.2s 内流量显著低于无限制（<450KB）；连接失败场景 stop <2s；真机网络负载正常统计并在通知/仪表盘显示（测试时 00:09 已下载 121.5 MB）。

### M3. Speaker 异常退出音量不恢复

- 位置：`SpeakerBurner.java:63,106-108`（仅 stop 时恢复音量，异常路径不保证）。
- 修复：实现 `LoadModule` 状态与错误上报，跟踪 pump 存活，stop/异常时恢复音量并释放 AudioTrack。
- 验证：代码审查 + 真机服务启停未出现异常残留。

### M4. 缺少设备监控与性能跑分

- 修复：新增 `DeviceInspector`、`DeviceMonitor`、`MonitorActivity`（只读、后台采样、来源标注、N/A）、`BenchmarkEngine`、`BenchmarkActivity`（CPU/GPU/内存/存储、时长与存储大小可选、可取消、无综合评分、结果附带条件）。
- 验证：Android 17 真机 Monitor 正常展示 CPU/GPU/电池/系统/热区，读不到的项显示 N/A；Benchmark 全部项目实测成功（见“真机验证记录”）。

### M5. 构建脚本版本/平台与 manifest 不同步、未打包 assets

- 位置：`build.sh:20-34,50`（硬编码 `1.1.0`、android-34、无 `-A assets`）。
- 修复：版本 2.0.0；优先 android-36/35/34；优先 `/opt/aapt2-new/aapt2-run`（可用 `AAPT2` 覆盖）；构建前复制 `tools/heatup_root.sh` 到 `assets/` 并 `-A assets` 打包。
- 验证：`./build.sh` 成功，APK manifest 为 versionCode=3/versionName=2.0.0/targetSdk=36，包含 `assets/heatup_root.sh`，apksigner 验证通过。

### M6. MainActivity 职责集中、配置项扩展后需同步 UI/prefs/Intent

- 修复：新增 CPU/GPU/Root 开关与强度 SeekBar，保存/恢复 prefs，比较与传参覆盖新字段；选择模式时同步 CPU/GPU 默认值；顶部三段切换（加热/监控/跑分）；模块摘要按真实模块状态与错误显示；Root 状态（请求中/生效/不可用）明确显示。
- 验证：真机截图与操作验证 UI；模式切换、开关、强度滑条正常。

## Low

- 温度占位与 N/A：所有温度格式统一处理 NaN / ≤0，显示 `--` 或 `N/A`（`MainActivity.formatTemp`、`HeatService.formatTemp`、`HeatGaugeView`）。
- prefs 校验：模式 clamp、强度 30–100、guardProgress 0–11、存储大小 64/128 校验。
- 文档/变更记录：新增本审计报告、`CHANGELOG.md`，重写 README（安全边界、架构、测试、已知限制）。
- 构建产物：`assets/` 为构建生成目录并加入 `.gitignore`。

## 真机验证记录（Android 17 / API 37，Realme RMX8899，arm64）

| 项目 | 结果 |
| --- | --- |
| APK 构建/签名 | 成功，v2/v3 签名验证通过，targetSdk 36，含 assets |
| 主界面 | 顶部加热/监控/跑分切换、强度滑条、CPU/GPU/Root 开关显示正常 |
| 前台服务（targetSdk 36） | `isForeground=true types=0x40000000`，通知与 16 个 CPU 线程正常 |
| 监控页 | CPU cluster 频率、GPU 型号、GPU 温度（热区回退）、电池温度正常；`/proc/stat` 与 KGSL `gpuclk`/利用率因 SELinux 不可读显示 N/A（未伪造） |
| CPU 跑分 | 单核 5.01s ≈3.81M units/s；多核 5.03s ≈325M units/s；持续 5.03s ≈311.8M units/s，末秒/首秒 95–97% |
| GPU 跑分 | 256²/64 1069.8 fps；512²/128 288.9 fps；1024²/256 129.5 fps；持续曲线 122.76–135.79 fps |
| 内存跑分 | 64MB 顺序写 0.77 GB/s、读 0.95 GB/s、随机 37.58 M ops/s |
| 存储跑分 | 64MB 顺序写（含 fsync）936.5 MB/s、读 4249.8 MB/s、随机 4KB 写 113973 IOPS、读 398109 IOPS（cacheDir，结果受缓存/压缩影响） |
| Root 脚本安全测试 | thermal-engine/thermal-hal 始终 running；zone mode enabled；cooling/throttling 未变；CPU governor walt→performance→walt；cgroup 权限 1000:1000:775→0:0:444→1000:1000:775；state/pointer 清理 |
| Root App 集成 | 开启 Root 性能模式启动服务后 `HeatUpRoot: apply ok APPLIED cpu=2 gpu=0 cgroup=1`，policy0/policy6=performance，thermal-engine=running |
| 断网/取消 | JVM 本地服务器覆盖限速、精确上限、连接失败快速停止；Benchmark 取消按钮与 Executor 关闭逻辑已实现 |

## 未完全自动化验证项

- 不同厂商/内核（非 ColorOS、无 KGSL devfreq governor、无 cgroup v2 freeze 文件）的 Root 行为：脚本动态发现并跳过不存在的节点，已在代码层处理，但未在多台设备实测。
- App 首次 Root 授权的 KernelSU 弹窗交互：真机已验证授权后 apply 成功；授权拒绝路径会回退非 Root 并在 UI 显示 Root 不可用（逻辑与脚本 `is_root` 检查已覆盖）。
- 长时间（数十分钟）热稳定性与电池保护阈值触发：自动停止逻辑按 3 次采样确认，已做代码审查；未做长时老化测试。
- 服务被系统强杀后的下次启动恢复：`RecoveryManager` 在 MainActivity 与服务启动时调用，脚本 `recover` 已实测；未在所有厂商后台策略下逐一验证。

## 测试命令

```sh
./tests/run_tests.sh            # 82 项核心断言（JVM）
sh -n tools/*.sh tests/*.sh     # shell 语法检查
./build.sh                      # 构建 + 签名验证
```
