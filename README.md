# Menghua-ovo Ace 5 Pro DTBO Tweaker

一加 Ace 5 Pro (PKR110) 的 DTBO 修改工具：**刷新率超频**（自定义 30–200 Hz 档位）+ **解锁 PPS 55W / UFCS 7A / SuperVOOC 提速**，解锁态免禁用 AVB，支持从 OTA 系统包提取 dtbo。

在手机上直接生成并刷入改好的 DTBO，全程本地处理，不联网，不上传任何数据。

> ⚠️ **红线警告：刷入修改版 DTBO 后严禁回锁 Bootloader**，否则会因 AVB hash 校验失败直接变砖。

---

## 功能一览

| 分类 | 功能 | 支持 | 范围 / 说明 |
|---|---|---|---|
| **充电** | PPS 电流上限 | ✅ | 3000 → **5000 mA**（约 55W），可独立开关 |
| | UFCS 电流上限 | ✅ | 3000 → **7000 mA**（约 7A），可独立开关 |
| | SuperVOOC 阶梯 | ✅ | 4.5A → **6.0A**，8 项，三档温度全保留 |
| | 分段电流自定义 | ✅ | **4 段电流自定义**（0–75% / 75–85% / 85–90% / 90%+） |
| | 恒压转折点 | ✅ | 4200–4520 mV |
| | 终止电压 | ✅ | 4400–4550 mV |
| | 温控门槛偏移 | ✅ | −4 ~ +4 ℃（步进调节，只挪门槛不改电流） |
| | SVC 三段起手 | ✅ | 0.5–9.1 A |
| | 协议优先顺序 | ✅ | SVC / PD / PPS / UFCS 任意排列（独立于 PPS 开关） |
| | 策略预设 | ✅ 4 档 | 保守 / 默认 / 激进 / 自定义 |
| **显示** | 刷新率档位 | ✅ | 30–200 Hz，任意组合 |
| | ADFR 切档命令 | ✅ 自动 | 最多 8 档，自动补齐索引命令 |
| | 重复档位消除 | ✅ 自动 | sdc/oplus 同频时只保留 oplus 系 |
| | 百分比快捷 | ✅ | 105% → 130%（固定 120 Hz 为基准） |
| | 常用组合 | ✅ 3 套 | 一键填入 |
| **数据源** | 本机分区 | ✅ | dtbo_a / dtbo_b 直接读 |
| | 本地镜像 | ✅ | dtbo.img（上限 64 MB 防 OOM） |
| | OTA 系统包 | ✅ | payload.bin / 完整 zip（Zip64 >2 GB，含 SHA-256 校验） |
| **防砖与系统** | 免禁 AVB | ✅ 自动 | vbmeta 重摆到 `align_up(total,4096)` + footer 同步 |
| | 机型与大小校验 | ✅ 自动 | 刷入/恢复前强校验 `PKR110` 与分区大小一致 |
| | 刷入前备份 | ✅ 自动 | `Download/dtbo_backups/`，校验写入字节数 |
| | 刷入后回读校验 | ✅ 自动 | 写完立即回读目标分区比对完整 SHA-256 |
| | A/B 槽位切换与恢复 | ✅ | 支持选择 A/B 目标槽位刷入或一键恢复 |
| | 缓存自动清理 | ✅ 自动 | 提取结束 + 启动时兜底 |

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
> 配合梦华工具箱使用时，建议 DTBO 温控门槛偏移保持 `0℃`，由模块统一做闭环温控。

---

## 版本

本工具提供完整功能版本：充电 + 刷新率超频 + 免禁 AVB，约 505 KB。

---

## 功能说明

### 充电

| 协议 | 改动 | 触发条件 |
|---|---|---|
| **PPS** | 阶梯 3000 → 5000 mA 起手；`curr_max_ma` 5000；过流阈值 4400 → 6400 | 插 PPS 头（`chgtype=8`） |
| **UFCS** | 阶梯 3000 → 7000 mA 起手；过流阈值 5400 → 7500（仅改公版第三方路径） | 插 UFCS 头（`chgtype=15`） |
| **SuperVOOC** | 阶梯 4.5A → 6.0A（8 项，三档温度全保留） | 插官方超级闪充头（`chgtype=14`） |

四档策略：**保守 / 默认 / 激进 / 自定义**。自定义提供 **4 段电流自定义**（0–75% / 75–85% / 85–90% / 90%+）、恒压转折点、终止电压、温控门槛偏移及 SVC 三段起手电流；PPS 5A 与 UFCS 7A 支持独立开关，所有参数在前后端均有安全范围校验。

### 刷新率超频

支持任意 30–200 Hz 档位，逗号分隔填写（如 `60,90,120,124,130,141,144`）。

- 自动补齐 ADFR 切档命令（high-precision 3..7 / min-fps 2..7）——不补的话新档位无法切过去
- 自动消除重复档位：原厂 `timing@sdc_fhd_120` 与 `timing@oplus_fhd_120` 同为 120 Hz，保留带 ADFR 表的 oplus 系
- 按原生档百分比给快捷值（105% → 130%，固定以 120 Hz 为基准）
- 三套常用组合一键填入

实测 144 / 141 / 130 / 124 均可平稳切换，**144 Hz 是这块屏的实用上限**，再高面板不一定支持。

### 免禁 AVB

每次生成都会检查并在必要时把 vbmeta 重新摆到 `align_up(total, 4096)` 并同步 AVB footer。

> 实测（解锁态 Bootloader）：即使 vbmeta 里记录的 hash 与实际数据不匹配，`libavb` 也允许 `ERROR_VERIFICATION` 并正常开机；用户态看到的 `verifiedbootstate=green` / `flash.locked=1` 是 Root 隐藏模块伪造的。
> 卡启动的真正原因是 vbmeta 结构被 DTBO 数据覆盖（`ERROR_INVALID_METADATA`）。详见 [AVB.md](AVB.md)。
>
> ⚠️ **刷入修改版 DTBO 后严禁回锁 Bootloader，否则会因 AVB hash 校验失败直接变砖。**

### 从系统包提取（已合并 Payload Dumper）

可以直接选 **完整 OTA 包的 `payload.bin`** 或 **OTA 整包 `.zip`**，程序会解析清单、校验分区 SHA-256 并取出 `dtbo` 分区。

支持的操作：`REPLACE`、`REPLACE_BZ`、`REPLACE_XZ`、`ZERO`、`DISCARD`。
增量包（delta）的差分操作不支持，会明确提示改用全量包。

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
> 工具会自动按节点名定位，无需手动适配。
>
> 本表仅针对一加 Ace 5 Pro (PKR110) 实测，其他机型请勿直接套用（刷入前会强校验机型）。

---

## 使用方法

1. 安装 APK，按提示授予 root（**只用于读写 dtbo 分区**）
2. 选择基座镜像
   - **本机提取**：读当前 dtbo 分区，或
   - **本地文件**：选 dtbo.img，或
   - **从系统包提取**：选 payload.bin / OTA zip
3. 选择目标 DTB、充电档位及可选的超频档位
4. 点底栏「生成镜像」，查看日志确认改动条数与 `AVB 有效=true`
5. 在「备份与恢复」中确认目标槽位（A/B），点「刷入」，等待备份与回读 SHA-256 校验通过后重启生效

刷入前会自动备份到 `Download/dtbo_backups/`，出问题可一键恢复到指定槽位（A/B）。

---

## 技术说明

- [AVB.md](AVB.md) —— AVB 结构分析、免禁 AVB 原理与实测证据
- [COMPAT.md](COMPAT.md) —— 与梦华充电模块的兼容性分析

### 关键结论

修改 DTBO 后只要保证这四条，就能在解锁态下免禁 AVB 开机：

1. `vbmeta` 块（含 `AVB0` magic）位于 `align_up(total, 4096)`
2. AVB footer 的 `original_image_size` = 新的 total
3. AVB footer 的 `vbmeta_offset` = 新的 vbmeta 位置
4. 旧 vbmeta 位置只有在 `>= total` 时才清零

解锁态下 hash 不必匹配 —— AVB 的 hash 由原厂私钥签名保护，改不了，也不影响启动；但严禁回锁 Bootloader。

---

## 构建

不需要 Gradle，用 SDK 自带工具直接打包（需设置环境变量 `$env:KS_PASS`，可选 `$env:KS_PATH`、`ANDROID_HOME`、`JAVA_HOME`）：

```powershell
powershell -File build.ps1
```

产物在 `dist/`。脚本不内置任何默认签名口令，keystore 缺失时直接报错退出（仅显式传 `-InitKeystore` 才允许初始化新密钥）。

---

## 鸣谢与第三方许可证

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

- **Apache Commons Compress & Commons IO**（Apache-2.0）
  - `libs/commons-compress-bzip2-lite-1.26.2.jar`：Apache Commons Compress 1.26.2 中 BZip2 解压所需的类。
  - `libs/commons-io-lite-2.16.1.jar`：Apache Commons IO 2.16.1 中上述类依赖的输入流/IOUtils 类。
  - 许可证与 NOTICE 声明见 `libs/LICENSE-APACHE-2.0.txt`、`libs/NOTICE-commons.txt`，以及 JAR 内 `META-INF/LICENSE.txt` / `META-INF/NOTICE.txt`。

---

## 开发与维护

由 **酷安 [@使一颗心免于哀伤_](https://www.coolapk.com/u/使一颗心免于哀伤_) / GitHub [@Menghua-ovo](https://github.com/Menghua-ovo)** 开发与维护。

---

## 免责声明

- 刷写 DTBO 有风险，可能导致无法开机。请务必确认有 fastboot 环境可回退，且**刷入修改版 DTBO 后严禁回锁 Bootloader**。
- 本工具仅供个人学习与研究使用，请勿用于商业用途。
- 修改充电策略可能加速电池老化，请自行评估风险。
- Payload Dumper 相关实现为参考其公开思路的独立实现，如原作者认为存在授权问题，请联系删除。
