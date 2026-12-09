# Menghua-ovo Ace 5 Pro DTBO Tweaker

一加 Ace 5 Pro (PKR110) 的 DTBO 修改工具：**刷新率超频**（自定义 30–200 Hz 档位）+ **解锁 PPS 55W / UFCS 7A / SuperVOOC 提速**，免禁用 AVB，支持从 OTA 系统包提取 dtbo。

在手机上直接生成并刷入改好的 DTBO，全程本地处理，不联网，不上传任何数据。

---

## 功能一览

| 分类 | 功能 | 支持 | 范围 / 说明 |
|---|---|---|---|
| **充电** | PPS 电流上限 | ✅ | 3000 → **5000 mA**（约 55W） |
| | UFCS 电流上限 | ✅ | 3000 → **7000 mA**（约 7A） |
| | SuperVOOC 阶梯 | ✅ | 4.5A → **6.0A**，8 项，三档温度全保留 |
| | 分段电流自定义 | ✅ | 6 个 SOC 段逐段填写 |
| | 恒压转折点 | ✅ | 4200–4520 mV |
| | 终止电压 | ✅ | 4400–4550 mV |
| | 温控门槛偏移 | ✅ | −4 ~ +4 ℃（只挪门槛不改电流） |
| | SVC 三段起手 | ✅ | 0.5–9.1 A |
| | 协议优先顺序 | ✅ | SVC / PD / PPS / UFCS 任意排列 |
| | 策略预设 | ✅ 4 档 | 保守 / 默认 / 激进 / 自定义 |
| **显示** | 刷新率档位 | ✅ | 30–200 Hz，任意组合 |
| | ADFR 切档命令 | ✅ 自动 | 最多 8 档，自动补齐 22 条索引命令 |
| | 重复档位消除 | ✅ 自动 | sdc/oplus 同频时只保留 oplus 系 |
| | 百分比快捷 | ✅ | 105% → 130%（120 Hz 基准） |
| | 常用组合 | ✅ 3 套 | 一键填入 |
| **数据源** | 本机分区 | ✅ | dtbo_a / dtbo_b 直接读 |
| | 本地镜像 | ✅ | dtbo.img |
| | OTA 系统包 | ✅ | payload.bin / 完整 zip（Zip64，>2 GB） |
| **系统** | 免禁 AVB | ✅ 自动 | vbmeta 重摆到 `align_up(total,4096)` + footer 同步 |
| | 刷入前备份 | ✅ 自动 | `Download/dtbo_backups/` |
| | 一键恢复 | ✅ | |
| | 缓存自动清理 | ✅ 自动 | 提取结束 + 启动时兜底 |
| | 重启提示 | ✅ | 生成后与刷入后各提示一次 |

---

### 📊 只刷 DTBO vs DTBO + 梦华工具箱

**DTBO 只负责「放开硬件上限」，本身不带运行时保护。**

| 能力 | 只刷 DTBO | DTBO + 梦华工具箱 |
|---|:---:|:---:|
| PPS 跑到 55W | ✅ | ✅ |
| UFCS 跑到 7A | ✅ | ✅ |
| SuperVOOC 提速 | ✅ | ✅ |
| 刷新率超频 / 免禁 AVB | ✅ | ✅ |
| **闭环温控**（按温度动态压流） | ⚠️ 仅原厂静态温度档 | ✅ 30.0–50.0 ℃ 可调 |
| **高温交还原厂** | ❌ | ✅ 带滞回恢复 |
| **过压三重保护** | ⚠️ 仅 DTBO 静态阈值 | ✅ `VOL_MAX` → `HARD_RED` → `FAILSAFE` 锁存 |
| **2.8V 关机截止** | ➖ DTBO 层可实现，本工具刻意不改 | ✅ 模块走 votable 动态下发 |
| 触控采样率 / 媒体音量 / ZRAM | ❌ | ✅ |
| 实时功率曲线 | ❌ | ✅ |

> ### 🔗 配对项目：梦华 Ace 5 Pro 工具箱
>
> **刷完 DTBO 后建议配合该模块使用 —— 运行时控流与温度保护都在模块里。**
>
> 👉 **<https://github.com/Menghua-ovo/ace5pro-menghua-tool>**
>
> DTBO 只负责「放开硬件上限」，模块负责「运行时控流」：
> 闭环温控、过压三重保护、高温交还原厂、2.8V 关机截止、触控/音量/ZRAM 都由模块完成。
>
> **两个项目配合使用效果最佳。**

> 只刷 DTBO 也能让充电变快、刷新率解锁，但只有原厂的静态温度档保护；
> 夏天、边充边玩或长时间满功率的场景，建议加上模块做动态控流。

---

## 功能

### 充电

| 协议 | 改动 | 触发条件 |
|---|---|---|
| **PPS** | 阶梯 3000 → 5000 mA 起手；`curr_max_ma` 5000；过流阈值 4400 → 6400 | 插 PPS 头（`chgtype=8`） |
| **UFCS** | 阶梯 3000 → 7000 mA 起手；过流阈值 5400 → 7500 | 插 UFCS 头（`chgtype=15`） |
| **SuperVOOC** | 阶梯 4.5A → 6.0A（8 项，三档温度全保留） | 插官方超级闪充头（`chgtype=14`） |

四档策略：**保守 / 默认 / 激进 / 自定义**。自定义可以逐段填电流、恒压转折点、终止电压、温控门槛偏移，以及 SVC 三段起手电流。

### 刷新率超频

支持任意 30–200 Hz 档位，逗号分隔填写（如 `60,90,120,124,130,141,144`）。

- 自动补齐 ADFR 切档命令（high-precision 3..7 / min-fps 2..7）——不补的话新档位根本切不过去
- 自动消除重复档位：原厂 `timing@sdc_fhd_120` 与 `timing@oplus_fhd_120` 同为 120 Hz，保留带 ADFR 表的 oplus 系
- 按原生档百分比给快捷值（105% → 130%）
- 三套常用组合一键填入
- 同一模式样式下自动重排节点顺序，与实测可用镜像一致

实测 144 / 141 / 130 / 124 均可平稳切换，**144 Hz 是这块屏的实用上限**，再高面板不一定支持。

### 免禁 AVB

每次生成都会把 vbmeta 重新摆到 `align_up(total, 4096)` 并同步 AVB footer。

只要 `AVB0` magic 完好，bootloader 就能解析，不需要安装任何「禁用 AVB」模块。

> 实测：即使 vbmeta 里记录的 hash 与实际数据不匹配，设备仍然 `verifiedbootstate=green` 正常开机。
> 卡启动的真正原因是 vbmeta 结构被 DTBO 数据覆盖。详见 [AVB.md](AVB.md)。

### 从系统包提取（已合并 Payload Dumper）

可以直接选 **完整 OTA 包的 `payload.bin`** 或 **OTA 整包 `.zip`**，程序会解析清单并取出 `dtbo` 分区。

支持的操作：`REPLACE`、`REPLACE_XZ`、`REPLACE_BZ`、`ZERO`。
增量包（delta）的差分操作不支持，会明确提示改用全量包。

### 其他

- 本机提取：直接读 A / B 槽的 dtbo 分区
- 目标选择：双改 / 只改 DTB0 / 只改 DTB1
- 协议优先顺序可调（SVC / PD / PPS / UFCS）
- 刷入前自动备份，可一键恢复
- 生成后可直接刷入指定槽位，或另存为镜像

---


## 兼容性

| 功能 | ColorOS 15 | ColorOS 16 | ColorOS 17 |
|---|---|---|---|
| 充电策略 | ✅ | ✅ | ✅ |
| 刷新率超频 | ✅ | ✅ | ✅ |
| 免禁 AVB | ✅ | ✅ | ✅ |
| OTA 系统包提取 | ✅ | ✅ | ✅ |

实测版本：ColorOS 15 (15.0.0.403) / 16 (16.0.0.204) / 17 (17.0.0.102)，机型 PKR110。

> **关于版本差异**：ColorOS 15 的 DTBO fragment 编号与 16/17 不同（整体偏移 +6），
> 工具会自动按节点名定位，无需手动适配。从 v1.0.1 起三版行为一致。
>
> 本表仅针对一加 Ace 5 Pro (PKR110) 实测，其他机型请勿直接套用。

---

## 使用方法

1. 安装 APK，按提示授予 root（**只用于读写 dtbo 分区**）
2. 选择基座镜像
   - **本机提取**：读当前 dtbo 分区，或
   - **本地文件**：选 dtbo.img，或
   - **从系统包提取**：选 payload.bin / OTA zip
3. 选择目标 DTB、充电档位、刷新率档位
4. 点底栏「生成镜像」，查看日志确认改动条数
5. 读取确认无误后「刷入」，重启生效

刷入前会自动备份到 `Download/dtbo_backups/`，出问题可一键恢复。

---

## 技术说明

- [AVB.md](AVB.md) —— AVB 结构分析、免禁 AVB 原理与实测证据
- [COMPAT.md](COMPAT.md) —— 与梦华充电模块的兼容性分析

### 关键结论

修改 DTBO 后只要保证这四条，就能免禁 AVB 开机：

1. `vbmeta` 块（含 `AVB0` magic）位于 `align_up(total, 4096)`
2. AVB footer 的 `original_image_size` = 新的 total
3. AVB footer 的 `vbmeta_offset` = 新的 vbmeta 位置
4. 旧 vbmeta 位置只有在 `>= total` 时才清零

hash 不必匹配 —— AVB 的 hash 由原厂私钥签名保护，改不了，但也不影响启动。

---

## 构建

不需要 Gradle，用 SDK 自带工具直接打包：

```powershell
powershell -File build.ps1
```

产物在 `dist/menghua-ovo-ace5pro-dtbo-tweaker-v1.0.1.apk`。

---

## 鸣谢

本项目站在这些工作的肩膀上：

- **酷安 [@方丶黎](https://www.coolapk.com/u/方丶黎)**
  原始 DTBO 修改工具的作者，验证了 55W PPS 与 144Hz 在这台机器上可行。
  原贴：<https://www.coolapk.com/feed/75460794>

- **[@Zeroedx](https://github.com/zeroedx) 的 Payload Dumper 项目**
  本工具的「从系统包提取」功能参考了该项目的实现思路。
  项目地址：<https://github.com/zeroedx/Payload-Dumper-Compose>
  上游：[rcmiku/Payload-Dumper-Compose](https://github.com/rcmiku/Payload-Dumper-Compose)、
  [5ec1cff/payload-dumper](https://github.com/5ec1cff/payload-dumper)

- **Android Open Source Project**
  payload 格式与 AVB 规范来自 AOSP `update_engine` 与 `avbtool`。

- **XZ for Java**（`org.tukaani:xz`，公有领域）
  用于解压 payload 里的 `REPLACE_XZ` 操作。

---

## 开发与维护

由 **酷安 [@使一颗心免于哀伤_](https://www.coolapk.com/u/使一颗心免于哀伤_) / GitHub [@Menghua-ovo](https://github.com/Menghua-ovo)** 开发与维护。

---

## 免责声明

- 刷写 DTBO 有风险，可能导致无法开机。请务必确认有 fastboot 环境可回退。
- 本工具仅供个人学习与研究使用，请勿用于商业用途。
- 修改充电策略可能加速电池老化，请自行评估风险。
- Payload Dumper 相关实现为参考其公开思路的独立实现，如原作者认为存在授权问题，请联系删除。
