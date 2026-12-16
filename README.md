# 速热 HeatUp

一个原生 Android 快速升温 / 压力测试工具：通过 CPU、GPU、网络、振动、扬声器、闪光灯和高亮屏幕制造负载，让手机快速发热。

![速热主界面](docs/screenshots/dashboard.png)

## 功能

- **三档强度**：温和（半核 + 轻载）、极速（全核 + GPU 中载）、烤机（双倍线程 + GPU 满载）。
- **五种扩展负载模块**：网络下载（单次约 1 GB 上限）、振动马达、强光屏幕（全屏白屏 + 最高亮度）、扬声器低频噪声（最大音量）、闪光灯常亮。
- **实时监控**：电池温度仪表盘、温度趋势曲线、CPU/SoC 温度、系统热状态、运行时长、网络流量。
- **自动停止**：最长运行 5 / 10 / 20 分钟或不限；电池温度保护 40–50°C 或关闭；系统热状态达到“严重”自动停止。
- **后台运行**：前台服务 + WakeLock + 通知栏停止按钮；强光模式运行时会显示全屏白屏加热页。
- **Root 满血脚本**：可选地锁定 CPU/GPU 最高频、关闭系统温控、解除 ColorOS 后台冻结，并在结束时恢复原始设置。

## 截图

| 仪表盘 | 负载模块 | 强光加热 |
| --- | --- | --- |
| ![仪表盘](docs/screenshots/dashboard.png) | ![负载模块](docs/screenshots/modules.png) | ![强光加热](docs/screenshots/heating.png) |

## 安装

从 [Releases](../../releases) 下载 `HeatUp-v1.1.0.apk` 安装即可。

- 包名：`com.lyrnox.heatup`
- 最低系统：Android 7.0（API 24）
- 目标系统：Android 13（API 33）
- 签名：APK Signature Scheme v2 + v3

## 使用

1. 打开「速热」，选择强度模式（默认「极速」）。
2. 按需开启负载模块；「强光屏幕」默认开启，运行后会进入白屏加热页，可点「收起强光」回到仪表盘。
3. 设置最长运行时间和温度保护，点击「开始升温」。
4. 运行时通知栏会显示当前电池温度、运行时长和「停止升温」按钮。

## Root 满血模式

脚本位于 [`tools/`](tools/)：

| 脚本 | 作用 |
| --- | --- |
| `root_heater.sh [秒数]` | 独立 root 加热器：停止系统温控、锁定 CPU/GPU 最高频、12 个 root 压力进程、屏幕最高亮度，并在应用运行时解除 ColorOS 后台冻结；默认 600 秒后自动恢复温控 |
| `root_keeper.sh` | 跟随应用引擎运行：持续解冻应用 cgroup、锁频、关闭温控；应用引擎停止后自动恢复 |
| `root_boost.sh` | 一次性应用 root 满血设置，并把原始值保存到 `/data/local/tmp/heatup_orig.txt` |
| `root_restore.sh` | 恢复 CPU/GPU 调度、温控服务与屏幕亮度 |

```sh
# 启动 10 分钟满血加热（KernelSU / uid 0）
su -c 'setsid sh /path/to/tools/root_heater.sh 600 >/dev/null 2>&1 < /dev/null &'

# 提前停止并恢复系统温控
su -c 'touch /data/local/tmp/heatup_heater_stop'
```

> 部分 ColorOS / OPPO / 一加设备会在应用切到后台后冻结应用 cgroup，导致 CPU/GPU 压力线程停止。`root_heater.sh` 和 `root_keeper.sh` 会解除该冻结，并在结束时恢复温控。

## 构建

依赖：

- JDK 17
- Android SDK Platform 34（`android.jar`）
- Android build-tools（`aapt2`、`dx` 或 `d8`、`zipalign`、`apksigner`）
- Python 3 + Pillow（仅重新生成图标时需要）

```sh
export ANDROID_SDK_ROOT=/path/to/android-sdk
./build.sh
```

脚本会优先读取环境变量 `ANDROID_SDK_ROOT` / `ANDROID_HOME`、`BUILD_TOOLS`、`ANDROID_JAR`、`JAVA_HOME`，自动选择可用的 build-tools 与 `android-34` 平台。输出文件为 `dist/HeatUp-v1.1.0.apk`。

重新生成桌面图标：

```sh
python3 tools/make_icons.py
```

## 项目结构

```text
.
├── AndroidManifest.xml
├── build.sh
├── res/                     # 布局、主题、图标与 drawable
├── src/com/lyrnox/heatup/   # Activity、Service、负载引擎、自定义 View
├── tools/                   # Root 脚本与图标生成脚本
└── docs/screenshots/        # README 截图
```

核心类：

- `HeatService`：前台服务、通知、定时采样、自动停止与温控保护
- `StressEngine`：统一调度 CPU / GPU / 网络 / 振动 / 扬声器 / 闪光灯
- `CpuBurner`、`GpuBurner`（EGL + GLSL 离屏渲染）、`NetworkBurner`、`VibeBurner`、`SpeakerBurner`、`TorchBurner`
- `ThermalMonitor`：电池温度、SoC 温度与系统热状态
- `HeatGaugeView`、`SparklineView`：自定义仪表盘与温度曲线

## 说明

- 强光屏幕、扬声器和闪光灯会明显增加耗电与发热；扬声器负载会以最大音量播放低频噪声。
- 网络负载每次启动最多下载约 1 GB 数据。
- 高温会加速电池老化；Root 满血脚本默认 600 秒后自动恢复系统温控。
- 本项目仅供学习、设备压力测试与本地实验使用，请确保你对设备拥有完整控制权。

## License

[MIT](LICENSE)
