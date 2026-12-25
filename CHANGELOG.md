# Changelog

## v2.2.0 — 2026-12-25

### 运行和界面

- 统一主界面、强光页与通知栏的停止流程。顶部可取消启动或快速停止，后台完成清理后再回到待机。避免重新打开应用时误恢复正在使用的 Root 配置。
- 启动和变更配置前检查有效负载、时限、电池温度与系统热状态。开启电池保护时，运行中连续三次超温或连续三次读数缺失会停止；系统热状态采样达到严重时立即停止。
- 待机温度定时刷新；高频采样只读仪表盘需要的热区。缓存仪表刻度和曲线渐变，降低装饰动画刷新频率。切换负载后保留本轮累计流量。

### 监控和跑分

- 移出主线程的设备探测与监控导出；使用有界队列保留最近 600 条记录，逐条写入 JSON/CSV。恢复采样后重新建立 CPU 差分和功率积分基线。
- 修复取消后的进度覆盖、GPU 渲染中断计分、存储临时文件并发清理及顺序写计时偏差。导出保留数值精度，输出流关闭成功后才报告完成。

### 工程和测试

- 清单统一维护版本号，隔离 APK 构建和 JVM 测试输出。增加温控、启停、跑分、监控和满容量导出回归测试。

## v2.1.2 — 2026-12-16

### Changed

- 网络负载改为**无总流量上限**：`NetworkBurner` 默认使用 `UNLIMITED_BYTES`（`TrafficBudget.UNLIMITED`），持续下载直到用户停止或自动停止，不再在 1 GiB 时自动停止。
- `TrafficBudget` 增加无上限模式（`isUnlimited()`，reserve/commit 不做上限截断与预留计数，避免大流量溢出）；显式上限仍保留用于测试与限速场景。
- 仪表盘模块摘要与网络模块 summary 对无上限显示「无上限」，不再显示巨大的 `Long.MAX_VALUE` 字节数。

### Testing

- JVM 测试新增 `testTrafficBudgetUnlimited` 与本地 HTTP 服务器无上限下载测试（超过 400 KB 仍持续下载、不触发上限状态）；121+ 项断言通过。
- APK 构建与签名验证通过；Android 17 真机安装验证。

## v2.1.1 — 2026-12-16

### Fixed

- 修复 Monitor Mode 在已授予 Root 权限时仍无法读取被 SELinux 限制节点的问题：
  - 新增 `RootFileReader`：通过一次只读 `su` 批处理读取 `/proc/stat`、`/proc/loadavg`、`/proc/meminfo`、KGSL `gpuclk` / `gpu_busy_percentage` / `temp` / `max_gpuclk`、电池 `current_now` / `voltage_now` / `temp` 等节点，不写入任何系统状态。
  - CPU 平均/每核利用率、GPU 频率/利用率/温度、电池电流/功率/能量、Load average 在 Root 可用时恢复真实读数，来源标注 `(root)`。
  - 顶部采样状态显示「Root 增强 N 项」或「非 Root 读取」；未授权时仍显示 N/A 与具体原因。
  - 设备未暴露 GPU governor 节点时明确显示「未发现 governor 节点」。
  - Monitor JSON/CSV 导出增加 `rootAssistAvailable` / `rootFilesRead` 字段。

### Testing

- Android 17 真机验证：`root=true files=11`，CPU 利用率 `/proc/stat delta (root)`、GPU 频率/利用率/温度 `(root)`、电池电流/功率、Load average 均恢复真实数值；无 governor 节点的 GPU Governor 保持 N/A 并注明原因。
- JVM 121 项断言、APK 构建/签名、Root 脚本 34 项安全检查保持通过。

## v2.1.0 — 2026-12-16

### Added

- Benchmark 多轮测试（1 / 3 / 5 轮）与中位数、最小值、最大值、波动率统计；初始化耗时与正式测试耗时分离。
- Benchmark / Monitor 历史 JSON、CSV 导出，使用 Android Storage Access Framework 由用户选择保存位置；导出内容包含设备、系统版本、时间、单位与来源。
- Monitor 历史记录（最多 600 条）、导出按钮、每项读取失败的具体原因（文件不存在、无读取权限、解析失败、无效值等）。
- `BenchmarkStats`、`BenchmarkResult`、`BenchmarkExport`、`MonitorExporter` 与对应 JVM 导出校验。
- Root 状态：pending/active 持久化（同步 commit）、最后错误与操作记录、`tvRootStatus` 状态行、Root 命令锁重试、恢复失败保留状态文件。
- 设备 Root 测试扩展为 34 项检查：状态文件权限、重复 apply、幂等 restore、recover、陈旧锁/PID 复用、活跃锁并发、损坏状态文件保留、非法 PID、临时文件清理、温控快照不变。

### Changed

- `heatup_root.sh` v2.1.0：锁归属校验（不再误删他人锁）、PID+命令+时间陈旧检测、状态/pointer 原子写入、状态行路径/值校验、恢复失败保留状态、apply 前恢复失败拒绝覆盖、cgroup 修改前记录状态。
- `RootStateManager` 全部使用同步 `commit()`；`RecoveryManager` 根据 pending/active 恢复；`PerformanceController` 失败时保持重试标记。
- `HeatService` 修复快速停止/启动竞态：cleanup 不误停新会话、不误释放新会话 WakeLock、不误覆盖状态；Root 锁竞争时短暂重试。
- `CpuBurner`、`NetworkBurner` 使用 generation 隔离旧线程，快速重启不复活旧线程、不泄漏；状态区分 starting / running / error / stopped。
- `SpeakerBurner` 资源锁保护、pump 失败自动释放 AudioTrack 并恢复音量；`TorchBurner` 使用 TorchCallback 跟踪真实状态；`VibeBurner` 停止清理错误状态。
- `DeviceMonitor` 每项指标保留来源与错误原因；cluster governor 每次采样重新读取；Thermal Zone 每 30 秒重新扫描；无效/NaN 数据过滤。
- `BenchmarkEngine` CPU 每秒曲线修复为实时累积；存储测试使用私有 `cacheDir/heatup_bench`，运行前清理旧文件、结束自动删除；GPU EGL 错误检查与资源释放增强。
- 版本号升级至 versionCode 4 / versionName 2.1.0，目标 API 36。

### Fixed

- 修复 Root 脚本未持有锁时仍删除锁目录、导致并发操作互相覆盖的问题。
- 修复恢复失败仍删除状态文件、导致恢复依据丢失的问题；损坏状态文件现在保留并返回非零。
- 修复 pointer 非原子写入、状态文件路径缺少校验、cgroup 部分修改未记录的问题。
- 修复 `RecoveryManager` 在 prefs 未标记 active 时跳过遗留状态恢复的问题；崩溃/强杀后重启服务可恢复 governor。
- 修复 `CpuBurner` / `NetworkBurner` 快速 stop/start 时旧线程因共享 running 标志复活的问题。
- 修复 `SpeakerBurner` pump 异常后音量与 AudioTrack 未恢复的问题。
- 修复 `HeatService` 快速 stop/start 时 cleanupDone 竞态导致新会话无法清理、stopUi 误停新会话、旧 cleanup 释放新 WakeLock 的问题。
- 修复 CPU Benchmark 每秒曲线在轮次结束前一直为 0 的问题（真机测试发现）。
- 修复 Benchmark 初始化耗时显示精度不足、结果文本重复字段、存储测试变量作用域问题。
- 修复 Monitor 首次/失败时缺少原因、GPU 部分可读状态不准确、过期 governor、电池能量无有效功率时显示 0 的问题。

### Testing

- JVM 自动化测试扩展至 121 项断言，全部通过；JSON/CSV 导出通过 Python 解析校验。
- Android 17 真机验证：CPU 3 轮、内存 3 轮、存储 3 轮、GPU 1 轮与 3 轮；Monitor 来源/原因/历史；Root 脚本 34 项检查；服务 Root apply/restore、快速 stop/start、强杀后恢复、前台服务类型。

### Known issues

- SAF 系统文件选择器在真机自动化环境受前台切换干扰，未完成端到端点选验证；导出序列化已由 JVM 测试校验，SAF 代码路径已编译并在真机安装运行。
- 不同 OEM 的 Root governor/cgroup 节点差异、长时间（数十分钟）热稳定性未做多设备/长时测试。
- 非 Root 应用在部分系统上无法读取 `/proc/stat`、KGSL 频率/利用率/温度、sysfs 电池电流，页面如实显示 N/A 与原因。

## v2.0.0 — 2026-12-16

### Added

- 统一 `LoadModule` 状态机与 `LoadSettings`，CPU 支持线程数 + 占空比，GPU 支持真实帧计数/fps/错误状态。
- `TrafficBudget` 原子流量预算、共享令牌桶限速、网络上限状态与快速取消。
- `ThermalClassifier` / `ThermalSensor` / `ThermalMonitor` 重写：热区分类、单位归一化、状态过滤、来源记录、不可读显示 N/A。
- 只读「设备监控」页：CPU 每核频率/利用率、cluster、GPU、电池电压/电流/功率/能量积分、内存、系统负载、热区列表与来源。
- 性能跑分页：CPU 单核/多核/持续、GPU 三组离屏渲染配置、内存带宽/随机访问、cacheDir 存储顺序/随机 IO；无综合评分，结果附带测试条件。
- 安全 Root Controller：`tools/heatup_root.sh` 为唯一权威脚本，独立状态文件、原子 pointer、锁与陈旧 PID 检测、restore/recover、cgroup 权限恢复；`RootController` / `PerformanceController` / `RootStateManager` / `RecoveryManager`。
- `tests/run_tests.sh` 与 `tests/HeatUpCoreTest.java`（82 项断言），`tests/device_root_test.sh` 真机安全测试脚本。
- `docs/AUDIT.md` 审计报告、`CHANGELOG.md`。

### Changed

- HeatService 使用 `HandlerThread` 串行执行采样、模块启停、Root 与清理，主线程只做前台服务/通知 UI。
- 前台服务声明 `specialUse` 类型与属性，targetSdk 升级至 36，支持 Android 14–17。
- MainActivity 增加顶部加热/监控/跑分切换、CPU/GPU 开关、Root 开关、负载强度 30–100%、模块摘要显示真实状态/错误。
- 构建脚本版本 2.0.0，优先 android-36 平台与可用现代 aapt2，打包 `assets/heatup_root.sh`。
- README 重写，补充架构、Root 安全边界、传感器规则、测试与已知限制。

### Fixed

- 移除旧 Root 脚本停止 thermal-engine/thermal-hal、禁用 thermal zone、清零 cooling device、关闭 GPU throttling、修改 pwrlevel 的行为。
- 修复 Root 快照被覆盖、异常退出无法恢复、cgroup 权限不恢复的问题。
- 修复 NetworkBurner 多线程上限竞态，以及预留未提交时提前判定上限的 bug（JVM 并发测试发现）。
- 修复 GPU 请求状态与真实运行状态混淆、缺少帧计数/错误上报的问题。
- 修复 MainActivity 主线程读取热区与 `auto_start` 外部 Intent 后门。
- 修复温度 NaN/无效值显示异常与不可读数据缺少 N/A 的问题。

### Removed

- `MainActivity` 的 `auto_start` 外部 Intent 启动逻辑。
- 所有关闭系统温控、修改热保护阈值与频率上下限的 Root 操作。

### Known issues

- 普通应用在部分系统上无法读取 `/proc/stat`、KGSL `gpuclk` / `gpu_busy_percentage` / `temp`，监控页显示 N/A。
- 存储随机 IOPS 受文件系统缓存/压缩影响，仅用于相同条件横向比较。
