# Changelog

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
