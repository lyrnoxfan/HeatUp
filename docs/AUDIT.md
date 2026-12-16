# HeatUp 源码审计与修复报告

审计对象：`https://github.com/lyrnoxfan/HeatUp`，基线提交 `620cbdd`（v1.1.0）。
本报告按严重级别记录问题、原因、修复与验证；行号指基线版本（`git show 620cbdd:<file>`）。

## v2.1.2 调整：网络负载改为无上限

### 变更

- 问题：v2.1.1 网络负载使用 `NetworkBurner.MAX_BYTES = 1 GiB`，下载达到 1 GiB 后 `TrafficBudget` 耗尽并自动停止。
- 修复：`NetworkBurner` 默认上限改为 `UNLIMITED_BYTES = TrafficBudget.UNLIMITED = Long.MAX_VALUE`；`TrafficBudget` 增加 `isUnlimited()` 无上限分支，`reserve` 始终返回请求字节数，`commit` 只累计实际下载，不维护预留计数，`isExhausted()` 恒为 false，避免 `Long.MAX_VALUE` 下的溢出与负预留。
- `LoadSettings` 默认网络预算改为 `UNLIMITED_BYTES`；`NetworkBurner.isUnlimited()`、模块 summary 与 MainActivity 仪表盘摘要显示「无上限」；显式配置的上限仍可用于测试/限速。
- 无上限模式下网络线程在 URL 下载完一个文件后会继续轮换 URL 重新连接，直到用户停止或自动停止。

### 验证

- JVM：`TrafficBudget` 无上限 reserve/commit/release 测试通过；本地 HTTP 服务器无上限下载测试超过 400 KB 后仍持续、未触发 limit 状态；既有显式 500,000 字节上限精确测试仍通过；121+ 项断言全部通过。
- APK v2.1.2 构建与签名验证通过，真机安装验证。

## v2.1.1 修复：Root 授权后 Monitor 仍显示 N/A

### 问题

Android 17 / ColorOS 上普通应用（即使已获 KernelSU Root 授权）的进程仍运行在 untrusted_app SELinux 域，直接读取 `/proc/stat`、`/proc/loadavg`、KGSL `gpuclk` / `gpu_busy_percentage` / `temp`、`power_supply/battery/current_now` 等节点被拒绝，因此 v2.1.0 Monitor 显示 N/A。Root 权限不会改变应用自身 SELinux 域，必须通过 `su` 子进程读取。

### 修复

- 新增 `RootFileReader`：通过 `RootController.runReadOnly()` 执行单次只读 `su` 批处理（固定路径白名单、单引号转义、不写任何节点），解析 `@@BEGIN/@@END` 标记返回文件内容。
- `DeviceMonitor` 每轮采样前批量读取受限节点；CPU `/proc/stat`、`/proc/loadavg`、`/proc/meminfo`、GPU 频率/利用率/温度、电池电压/电流/温度优先直接读取，失败时回退 Root 数据，来源标注 `(root)`。
- `DeviceMonitor` 构造时重置 Root 探测缓存，用户授权后重新打开监控页即可生效；未授权/拒绝时回退 N/A 与原因。
- Monitor 顶部显示 Root 增强读取状态；GPU governor 节点不存在时明确显示“未发现 governor 节点”。
- Monitor JSON/CSV 导出增加 Root 增强字段。

### 真机验证

- Android 17 真机日志：`root=true files=11`；第一轮后 `cpuUtil=6.1965814 cpuSrc=/proc/stat delta (root)`；`gpuFreq=1225000000 gpuUtil=85.0 gpuTemp=65.6 gpuSrc=sysfs:/sys/class/kgsl/kgsl-3d0/temp (root)`；`battI=2.088 power=8.786304 load=7.97`；截图显示 GPU 频率 195 MHz / 1225 MHz、利用率 36.0%、温度 39.0°C，来源均标注 `(root)`。
- 本机无 GPU governor 节点（`/sys/class/kgsl/kgsl-3d0/devfreq/governor` 不存在），Governor 行保持 N/A 并显示“未发现 governor 节点”。
- JVM 121 项断言通过；Root 脚本 34 项安全检查通过；APK 构建/签名通过。

## v2.1.0 复审与修复（基线 bfa0849）

### High / Critical

1. **Root 锁误删（Critical）** — `tools/heatup_root.sh` 的 `release_lock` 无条件 `rm -rf "$LOCK"`，未持有锁的进程失败退出时也会删除其他进程的锁，导致并发 apply/restore 互相覆盖。修复：`LOCK_HELD` 标记 + 校验锁内 PID 等于当前 `$$` 才释放；获取锁失败不触发删除。
2. **恢复失败仍删除状态文件（Critical）** — `restore_file` 忽略写入失败并总是 `rm -f "$state"`，可能丢失唯一恢复依据。修复：逐行校验路径/值，写入后回读校验，cgroup 校验 owner/group/mode/freeze，失败返回非零并保留状态文件；`restore`/`recover` 有失败时退出码 3，`apply` 遇到遗留恢复失败时拒绝覆盖。
3. **pointer 非原子写入与损坏状态（High）** — pointer 直接覆盖写，状态文件缺少格式/路径校验，损坏文件被当作正常删除。修复：状态与 pointer 均通过临时文件原子改名；pointer 仅允许 `STATE_DIR/state_*.env`；损坏行报错并保留文件；清理遗留 `.tmp`。
4. **PID 复用/陈旧锁（High）** — 仅 `kill -0` 判断存活，PID 被其他进程复用时锁永远不释放。修复：校验 `/proc/<pid>/cmdline` 包含 `heatup_root.sh`、锁时间戳（>180s 视为陈旧），并通过原子移动旧锁再检查 PID 归属避免误移新锁。
5. **cgroup 修改未记录/部分失败（High）** — 先解冻再 chown/chmod，失败时没有状态记录。修复：修改前先把原始 uid/gid/mode 写入状态文件；失败时保留记录供恢复。
6. **崩溃/强杀后未恢复（High）** — `RecoveryManager` 仅在 `isActive` 时恢复，且 `RootStateManager` 使用异步 `apply()`；崩溃窗口可能没有 active 标记。修复：`RootStateManager` 使用同步 `commit()` 并增加 pending 标记（apply 前写入、成功后保持、恢复成功才清除）；`needsRecovery = active || pending`；MainActivity 与服务启动均调用恢复；恢复失败保留 pending 与错误。
7. **Root 锁竞争失败（High）** — 快速停止旧服务、启动新服务时，旧 cleanup 持有锁导致新服务 recover/apply 立即失败。修复：`RootController.runSuWithLockRetry` 对“another root operation is running”短暂重试（250ms × 4）；真机验证快速 stop/start 最终 apply 成功。

### Load engine / Service

8. **CpuBurner / NetworkBurner 快速重启旧线程复活（High）** — 共享 `running` 标志在 stop 后立即 start 会被旧线程重新看到，导致线程泄漏/双倍负载；旧网络线程还会引用新 budget。修复：引入 `generation` AtomicLong，每线程绑定自己的 generation 与 TrafficBudget；stop 递增 generation；JVM 测试快速重启后线程数回到基线。
9. **状态不准确（Medium）** — CPU 启动即 running；网络未区分连接中/运行/错误；GPU 停止后仍显示旧错误；Torch/Vibe 停止后 summary 仍显示不可用。修复：统一 requested/active/error/stopped/starting 状态；GPU 增加 EGL/eglSwapBuffers 错误检查；Torch 注册 `TorchCallback` 跟踪系统关闭/不可用；停止清理 error。
10. **SpeakerBurner 异常不恢复资源（High）** — pump 写错误只设置状态，未释放 AudioTrack 或恢复音量。修复：resourceLock 保护 track/volume，pump 失败与 stop 均 cleanupTrack + restoreVolumeLocked。
11. **HeatService 快速 stop/start 竞态（High）** — `cleanupDone` 在 main 重置导致旧 cleanup 与新 start 交错：旧 cleanup 可能误释放新 WakeLock、覆盖新状态，`stopUiRunnable` 可能误停新会话；实测发现新服务 start 时旧 cleanup 仍在跑。修复：cleanup 仅在 `!running` 时释放 WakeLock/写 stopped/发 stopUi；start worker 重置 cleanupDone；stopUi 检查 running/cleanupDone；Root 锁重试；真机验证快速 stop/start 后服务、线程、状态与 governor 正常。
12. **模块失败不重试（Medium）** — `StressEngine` 对 requested 但 error/unavailable 的模块在配置变化时不再重试。修复：`needsRestart` 对 ERROR/UNAVAILABLE 状态重试；safeStart/safeStop 记录日志。

### Monitor

13. **失败原因缺失（Medium）** — 只显示 N/A 不说明原因；GPU 状态固定“可读取”；cluster governor 使用启动时缓存值；热区只扫描一次。修复：DeviceInspector 增加带 error 的读取结果；CPU/GPU/电池/系统/热区均显示文件不存在/无权限/解析失败/无效值等具体原因；cluster governor 每次读取；热区每 30 秒重扫；历史记录最多 600 条与导出。
14. **数据有效性（Medium）** — 电池能量在无有效功率时显示 0；GPU 部分可读仍显示可读取。修复：无功率样本时 energyWh=NaN 显示 N/A；GPU 按实际可读项显示 可读取/部分可读/不可读（原因）；保留每个热区独立传感器数据。

### Benchmark

15. **CPU 每秒曲线为 0（High，真机发现）** — worker 只在轮次结束才把 units 写入共享计数，主线程每秒采样始终看到 0。修复：worker 每累计 65536 units 写入一次；真机 3 轮测试曲线恢复为 5 个真实每秒吞吐点。
16. **缺少多轮统计与初始化耗时（Medium）** — 增加 1/3/5 轮、中位数、min/max、波动率、每轮值；初始化耗时（预热/线程建立/EGL 首帧/数组分配/临时目录准备）与正式测试耗时分离；结果文本以 ms/s 清晰显示。
17. **存储测试清理与空间（Medium）** — 使用应用私有 `cacheDir/heatup_bench`，运行前清理旧文件，检查可用空间（文件大小 + 64MB 预留），大小限制 16–512MB，finally 删除临时文件并移除空目录；真机验证测试后目录不存在。
18. **取消与资源释放（Medium）** — CPU/GPU/内存/存储均检查取消，GPU 每轮 finally stop，存储流/RandomAccessFile 全部 finally 关闭；EGL 增加错误检查；BenchmarkActivity 支持取消并保持 UI 状态一致。
19. **导出（Medium）** — 新增 BenchmarkExport JSON/CSV（设备、版本、时间、参数、指标、轮次值、曲线、条件、说明）与 SAF 保存；JVM 测试用 Python `json.load` 与 `csv.reader` 校验。

### 自动化与真机验证（v2.1.0）

- JVM：`./tests/run_tests.sh` 通过 121 项断言；包含 TrafficBudget 并发、ThermalClassifier、LoadSettings、CpuBurner/NetworkBurner 快速重启无泄漏、BenchmarkStats/Result/Export JSON/CSV 校验。
- 真机 Root：`tests/device_root_test.sh` 34/34 通过；验证状态文件 700/600、重复 apply 仅 1 个状态文件、幂等 restore、recover、陈旧锁与 PID 复用、活跃锁拒绝并发且不删除锁、损坏状态文件保留并返回 3、pointer 清理、非法 PID、tmp 清理、温控快照完全不变。
- 真机服务：Android 17 前台服务 `types=0x40000000`；Root 模式 `apply ok` / `restore ok`；快速 stop/start 重试后 Root 生效并最终完整清理（svc=0、threads=0、gov=walt、state 空）；强杀进程后遗留 performance governor，重新启动服务自动 recover 回 walt。
- 真机 Benchmark（v2.1）：CPU 单核 3 轮 5s → 中位 38,045,011 units/s，波动 1.82%，初始化 16ms，正式 15.05s，逐秒曲线正常；内存 3 轮 → 中位写 1.06 GB/s、读 1.16 GB/s、随机 36.74M ops/s；存储 3 轮 64MB → 中位写 914.0 MB/s、读 5901.5 MB/s、随机写 112504 IOPS、读 392666 IOPS，测试后私有目录已删除；GPU 1 轮 5s → 1128.3 / 408.1 / 129.3 fps，初始化 80ms；GPU 3 轮 5s → 持续配置中位 128.2 fps，波动 0.66%，初始化 285ms，正式 45.19s。
- 真机 Monitor：CPU cluster/频率正常；`/proc/stat` 无权限显示 `N/A (/proc/stat 无读取权限)`；KGSL 频率/利用率无权限显示 N/A 与原因，GPU 状态“部分可读”，温度回退热区并注明“KGSL 无读取权限；回退热区”；电池温度/电压来自 BatteryManager，电流 sysfs 无权限显示 N/A 与原因；历史计数与导出按钮正常显示。

### 未验证项（v2.1.0）

- SAF 系统文件选择器端到端点选/保存：真机自动化期间前台多次被其他应用抢占，未能完成 DocumentsUI 点选；JSON/CSV 序列化由 JVM 测试验证，SAF 调用代码已编译并在真机页面显示导出按钮。需要在人工操作下点选保存位置确认文件落地。
- 不同 OEM（无 KGSL devfreq governor、无 cgroup v2 freeze、不同 governor 列表）的 Root 行为：脚本动态发现并跳过缺失节点，未在多台设备实测。
- 长时间（数十分钟）热稳定性、电池温度阈值/系统严重热状态自动停止的实际触发：逻辑保留并已审查，未做长时老化测试。
- 非 Root 与 Root 下 Monitor 全量指标在不同 Android 版本（14/15/16）的差异：Android 17 真机已验证，旧版本仅构建兼容性检查。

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
