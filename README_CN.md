<div align="center">

<p>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/repo-hero-zh-dark.svg" />
    <img src="assets/repo-hero-zh-light.svg" width="100%" alt="萤律 DTBO · Ace 5 Pro DTBO Tweaker" />
  </picture>
</p>

<p><b><a href="README.md">English</a> · 简体中文</b></p>


<p>萤律管日常闭环调律，DTBO 管底层硬件破限 —— 在手机上离线解锁 5A PPS（约 55W）、公版 UFCS 7A、SuperVOOC 阶梯提速与双模式刷新率超频（标准 ≤144Hz 免守护 / 超限 AD296 真物理 218Hz）；解锁态免禁 AVB，支持 OTA 系统包直提与「梦华萤律」双向协同，全程纯本地不联网。</p>

<!-- 第一排：动态实时徽章 -->
<p>
  <a href="https://github.com/Menghua-ovo/ace5pro-dtbo-tweaker/releases/latest"><img height="20" src="https://img.shields.io/github/v/release/Menghua-ovo/ace5pro-dtbo-tweaker?style=flat-square&logo=github&label=Release&color=0969da&cacheSeconds=300" alt="Latest Release" /></a>
  <a href="https://github.com/Menghua-ovo/ace5pro-dtbo-tweaker/releases"><img height="20" src="https://img.shields.io/github/downloads/Menghua-ovo/ace5pro-dtbo-tweaker/total?style=flat-square&logo=github&label=Downloads&color=2ea44f&cacheSeconds=300" alt="Total Downloads" /></a>
  <a href="https://github.com/Menghua-ovo/ace5pro-dtbo-tweaker/stargazers"><img height="20" src="https://img.shields.io/github/stars/Menghua-ovo/ace5pro-dtbo-tweaker?style=flat-square&logo=github&label=Stars&color=e3b341&cacheSeconds=300" alt="GitHub Stars" /></a>
  <a href="https://github.com/Menghua-ovo/ace5pro-dtbo-tweaker/blob/main/LICENSE"><img height="20" src="https://img.shields.io/github/license/Menghua-ovo/ace5pro-dtbo-tweaker?style=flat-square&label=License&color=6e7681&cacheSeconds=300" alt="License" /></a>
</p>

<!-- 第二排：适配环境静态徽章 -->
<p>
  <img height="20" src="https://img.shields.io/badge/Device-OnePlus%20Ace%205%20Pro-eb0028?style=flat-square&logo=oneplus&logoColor=white" alt="Device" />
  <img height="20" src="https://img.shields.io/badge/Platform-Android%20Root-3ddc84?style=flat-square&logo=android&logoColor=white" alt="Platform" />
  <img height="20" src="https://img.shields.io/badge/ColorOS-15%E2%80%9317-0969da?style=flat-square" alt="ColorOS 15-17" />
  <img height="20" src="https://img.shields.io/badge/Network-Offline%20Only-6e7681?style=flat-square" alt="Offline Only" />
</p>

<!-- 第三排：社区交流 -->
<p>
  <a href="https://qm.qq.com/q/8QIkbbEARG"><img height="20" src="https://img.shields.io/badge/%E6%A2%A6%E5%8D%8E%E8%90%A4%E5%BE%8B%C2%B7%E7%8E%A9%E6%9C%BA%E4%BA%A4%E6%B5%81%E7%BE%A4-1139289736-12B7F5?style=flat-square&logo=qq&logoColor=white" alt="QQ 群：梦华萤律 · 玩机开源交流群（1139289736）" /></a>
</p>

<!-- 页内快速导航 -->
<p>
  <a href="#核心功能">核心功能</a> ·
  <a href="#搭配梦华萤律">搭配梦华萤律</a> ·
  <a href="#兼容性与环境要求">兼容性与环境要求</a> ·
  <a href="#安装与使用">安装与使用</a> ·
  <a href="#技术原理与构建">技术原理与构建</a> ·
  <a href="#关联项目与鸣谢">关联项目与鸣谢</a> ·
  <a href="https://github.com/Menghua-ovo/ace5pro-dtbo-tweaker/releases/latest">下载最新版本</a>
</p>

<p>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/wing-divider-dark.svg" />
    <img src="assets/wing-divider-light.svg" width="100%" alt="" />
  </picture>
</p>

</div>

> [!CAUTION]
> **红线警告：刷入修改版 DTBO 后严禁回锁 Bootloader**，否则会因 AVB hash 校验失败直接变砖。**本工具仅适配一加 Ace 5 Pro（`PKR110`）**，属于按需解锁硬件上限的进阶可选工具（日常使用主力模块并非必装），刷入与恢复前会强校验机型和分区大小；如需恢复官方状态，请先刷回原厂 DTBO / 系统包，再考虑回锁。

> [!IMPORTANT]
> **DTBO 只负责「放开硬件上限」，本身不带运行时闭环温控与动态过压保护。** 刷完后建议配合 [**梦华萤律（`Menghua-ovo/menghua-tempo`）**](https://github.com/Menghua-ovo/menghua-tempo)（原「梦华 Ace 5 Pro 工具箱」）使用；联用时建议 DTBO 温控门槛偏移保持 `0℃`，由梦华萤律统一做闭环控流与温度保护。

## 核心功能

<table>
  <thead>
    <tr>
      <th align="left">分类</th>
      <th align="left">功能</th>
      <th align="left">范围 / 说明</th>
      <th align="left">状态</th>
    </tr>
  </thead>
  <tbody>
    <tr>
      <td>⚡ 充电</td>
      <td>PPS 电流上限</td>
      <td>3000 → <strong>5000 mA</strong>（约 55W），过流阈值 4400 → 6400</td>
      <td>可独立开关</td>
    </tr>
  </tbody>
  <tbody>
    <tr>
      <td></td>
      <td>UFCS 电流上限</td>
      <td>3000 → <strong>7000 mA</strong>（约 7A），过流阈值 5400 → 7500（仅改公版 <code>third</code> 路径）</td>
      <td>可独立开关</td>
    </tr>
  </tbody>
  <tbody>
    <tr>
      <td></td>
      <td>SuperVOOC 阶梯</td>
      <td>4.5A → <strong>6.0A</strong>（8 项，保留原厂三档温度结构）</td>
      <td>激进档自动 / 支持自定义</td>
    </tr>
  </tbody>
  <tbody>
    <tr>
      <td></td>
      <td>分段电流与电压</td>
      <td><strong>4 段 SOC 电流</strong>（0–75% / 75–85% / 85–90% / 90%+）；恒压点 4200–4520 mV；终止电压 4400–4550 mV；SVC 三段起手 0.5–9.1A</td>
      <td>自定义档，前后端强制钳位</td>
    </tr>
  </tbody>
  <tbody>
    <tr>
      <td></td>
      <td>温控门槛偏移</td>
      <td>−4 ~ +4℃（步进调节，只挪降流门槛不改电流）</td>
      <td>自定义档</td>
    </tr>
  </tbody>
  <tbody>
    <tr>
      <td></td>
      <td>协议优先顺序</td>
      <td><code>SVC / PD / PPS / UFCS</code> 任意重排（默认 <code>SVC → PD → PPS → UFCS</code>）</td>
      <td>独立于 PPS 开关</td>
    </tr>
  </tbody>
  <tbody>
    <tr>
      <td></td>
      <td>策略预设</td>
      <td><strong>保守 / 默认 / 激进 / 自定义</strong> 4 档</td>
      <td>默认激进档</td>
    </tr>
  </tbody>
  <tbody>
    <tr>
      <td>🖥️ 显示</td>
      <td>双模式刷新率超频</td>
      <td><strong>标准模式（≤144 Hz 免守护）</strong> + <strong>超限 AD296 模式（最高真物理 218/223 Hz，硬锁 <code>A4≥0x4D</code> 防残影）</strong></td>
      <td>可选开关</td>
    </tr>
  </tbody>
  <tbody>
    <tr>
      <td></td>
      <td>AD296 硬件时序引擎</td>
      <td>首槽锁定 <code>120Hz</code> 杜绝冷启花屏、原生 <code>60/90Hz</code> 直通、自动补齐 <code>165/170Hz</code> 锁相桥接、SM8750 D-PHY v4 实时计算、双槽 <code>A4/A5</code> + 全亮度 <code>PWM Mode 2</code> 命令覆盖 + 18 组 <code>min-fps</code> 清零</td>
      <td>超限模式自动</td>
    </tr>
  </tbody>
  <tbody>
    <tr>
      <td></td>
      <td>ADFR 切档命令</td>
      <td>标准模式最多 8 档，自动补齐 <code>high-precision 3..7</code> / <code>min-fps 2..7</code> 索引命令与重复 <code>120Hz</code> 消除</td>
      <td>标准模式自动</td>
    </tr>
  </tbody>
  <tbody>
    <tr>
      <td></td>
      <td>快捷填入</td>
      <td>标准模式 105%–130% 百分比 + 常用组合；超限模式内置 8 档全能 / 7 档精简 / 185Hz 甜点 / 165Hz 均衡一键填入</td>
      <td>内置</td>
    </tr>
  </tbody>
  <tbody>
    <tr>
      <td>📦 数据源</td>
      <td>本机分区</td>
      <td>直接读取 <code>dtbo_a</code> / <code>dtbo_b</code></td>
      <td>需 Root</td>
    </tr>
  </tbody>
  <tbody>
    <tr>
      <td></td>
      <td>本地镜像</td>
      <td>读取本地 <code>dtbo.img</code>（上限 64 MB 防 OOM）</td>
      <td>免 Root 可离线生成</td>
    </tr>
  </tbody>
  <tbody>
    <tr>
      <td></td>
      <td>OTA 系统包</td>
      <td>解析完整 OTA <code>payload.bin</code> 或 Zip64 <code>.zip</code>（&gt;2 GB），强制校验分区 SHA-256</td>
      <td>已内置提取器</td>
    </tr>
  </tbody>
  <tbody>
    <tr>
      <td>🛡️ 防砖</td>
      <td>免禁 AVB</td>
      <td>重建后将 <code>vbmeta</code> 重摆到 <code>align_up(total, 4096)</code> 并同步 AVB footer</td>
      <td>自动</td>
    </tr>
  </tbody>
  <tbody>
    <tr>
      <td></td>
      <td>刷前强校验与备份</td>
      <td>强校验 <code>PKR110</code> 与分区大小；自动备份至 <code>Download/dtbo_backups/</code> 并校验写入字节数</td>
      <td>自动</td>
    </tr>
  </tbody>
  <tbody>
    <tr>
      <td></td>
      <td>刷后回读校验</td>
      <td>写入完成后立即回读目标分区比对完整 SHA-256</td>
      <td>自动</td>
    </tr>
  </tbody>
  <tbody>
    <tr>
      <td></td>
      <td>A/B 槽位管理</td>
      <td>支持指定 A / B 目标槽位刷入或一键恢复；提取结束及启动时自动清理缓存</td>
      <td>内置</td>
    </tr>
  </tbody>
</table>

## 搭配梦华萤律

DTBO 层放开硬件能力边界，模块层负责运行时控流与保护（详细协同实测见 [COMPAT.md](COMPAT.md)）。若只想**免改系统分区体验 5A PPS**，可直接使用 [**梦华萤律（`Menghua-ovo/menghua-tempo`）**](https://github.com/Menghua-ovo/menghua-tempo)（原「梦华 Ace 5 Pro 工具箱」，已默认开启免 DTBO 55W PPS Hook G 自动适配，无需安装本工具）；需要**满血 5A 阶梯、公版 UFCS 7A 或屏幕刷新率超频**的一加 Ace 5 Pro 进阶用户，推荐搭配本工具箱使用：

<table>
  <thead>
    <tr>
      <th align="left">能力</th>
      <th align="center">只刷 DTBO</th>
      <th align="center">DTBO + 梦华萤律</th>
    </tr>
  </thead>
  <tbody>
    <tr>
      <td>PPS 跑到 55W</td>
      <td align="center">✅</td>
      <td align="center">✅</td>
    </tr>
  </tbody>
  <tbody>
    <tr>
      <td>公版 UFCS 跑到 7A</td>
      <td align="center">✅</td>
      <td align="center">✅</td>
    </tr>
  </tbody>
  <tbody>
    <tr>
      <td>SuperVOOC 提速</td>
      <td align="center">✅</td>
      <td align="center">✅</td>
    </tr>
  </tbody>
  <tbody>
    <tr>
      <td>刷新率超频 / 免禁 AVB</td>
      <td align="center">✅</td>
      <td align="center">✅</td>
    </tr>
  </tbody>
  <tbody>
    <tr>
      <td><strong>息屏重亮/解锁防掉 120Hz 自动恢复</strong></td>
      <td align="center">⚠️ 部分场景息屏可能回落 120/170Hz</td>
      <td align="center">✅ 开启高刷恢复（跳板档设 <code>170Hz</code>）自动牵引回满帧</td>
    </tr>
  </tbody>
  <tbody>
    <tr>
      <td><strong>OTA 更新掉 DTBO 自检与一键互跳</strong></td>
      <td align="center">❌ 需手动记着重刷</td>
      <td align="center">✅ 萤律开机自检告警一键拉起「萤律 DTBO」，应用内支持双向互跳与 <code>.ko</code> 超频模块冲突检测</td>
    </tr>
  </tbody>
  <tbody>
    <tr>
      <td><strong>闭环温控</strong>（按温度动态压流）</td>
      <td align="center">⚠️ 仅原厂静态温度档</td>
      <td align="center">✅ 目标控温 30.0–49.5℃ 可调（高温交还原厂上限 49.5℃）</td>
    </tr>
  </tbody>
  <tbody>
    <tr>
      <td><strong>高温交还原厂</strong></td>
      <td align="center">❌</td>
      <td align="center">✅ 带滞回恢复</td>
    </tr>
  </tbody>
  <tbody>
    <tr>
      <td><strong>过压三重保护</strong></td>
      <td align="center">⚠️ 仅 DTBO 静态阈值</td>
      <td align="center">✅ <code>VOLT_MAX</code> → <code>HARD_RED</code> → <code>FAILSAFE</code> 锁存</td>
    </tr>
  </tbody>
  <tbody>
    <tr>
      <td><strong>2.8V 关机截止（解容）</strong></td>
      <td align="center">➖ DTBO 层可实现，本工具刻意不改</td>
      <td align="center">✅ 模块走 votable 动态下发（含低压保护）</td>
    </tr>
  </tbody>
  <tbody>
    <tr>
      <td>停充 / 夜间慢充 / 前台联动 / 真健康透视 / 选票抽屉 / 触控 / 音量 / 内置 <code>lz4kds</code> ZRAM / 五页 WebUI</td>
      <td align="center">❌</td>
      <td align="center">✅</td>
    </tr>
  </tbody>
</table>

## 兼容性与环境要求

### 环境要求

<table>
  <thead>
    <tr>
      <th align="left">项目</th>
      <th align="left">实际要求 / 实测状态</th>
    </tr>
  </thead>
  <tbody>
    <tr>
      <td><strong>适配机型</strong></td>
      <td>一加 Ace 5 Pro（<code>PKR110</code>），刷入与恢复前会强制校验设备型号</td>
    </tr>
  </tbody>
  <tbody>
    <tr>
      <td><strong>系统版本</strong></td>
      <td>Android 10+（<code>minSdk 29</code>）；实测 ColorOS 15 (<code>15.0.0.403</code>) / 16 (<code>16.0.0.204</code>) / 17 (<code>17.0.0.102</code>)</td>
    </tr>
  </tbody>
  <tbody>
    <tr>
      <td><strong>Root 权限</strong></td>
      <td>仅用于读写 <code>dtbo_a</code> / <code>dtbo_b</code> 分区及执行备份恢复；未授权 Root 时仍可离线处理本地 <code>dtbo.img</code> / OTA 包</td>
    </tr>
  </tbody>
  <tbody>
    <tr>
      <td><strong>网络与隐私</strong></td>
      <td>纯离线应用：不申请 <code>INTERNET</code> 权限，<code>usesCleartextTraffic="false"</code>，全程本地处理不上传任何数据</td>
    </tr>
  </tbody>
  <tbody>
    <tr>
      <td><strong>安全状态</strong></td>
      <td>解锁态 Bootloader 下无需安装「禁用 AVB」模块；刷入修改版 DTBO 后严禁回锁 Bootloader</td>
    </tr>
  </tbody>
</table>

### ColorOS 版本兼容矩阵

<table>
  <thead>
    <tr>
      <th align="left">功能</th>
      <th align="center">ColorOS 15</th>
      <th align="center">ColorOS 16</th>
      <th align="center">ColorOS 17</th>
    </tr>
  </thead>
  <tbody>
    <tr>
      <td>充电策略</td>
      <td align="center">✅</td>
      <td align="center">✅</td>
      <td align="center">✅</td>
    </tr>
  </tbody>
  <tbody>
    <tr>
      <td>刷新率超频</td>
      <td align="center">✅</td>
      <td align="center">✅</td>
      <td align="center">✅</td>
    </tr>
  </tbody>
  <tbody>
    <tr>
      <td>免禁 AVB</td>
      <td align="center">✅</td>
      <td align="center">✅</td>
      <td align="center">✅</td>
    </tr>
  </tbody>
  <tbody>
    <tr>
      <td>OTA 系统包提取</td>
      <td align="center">✅</td>
      <td align="center">✅</td>
      <td align="center">✅</td>
    </tr>
  </tbody>
</table>

> [!NOTE]
> ColorOS 15 的 DTBO fragment 编号相对 16 / 17 整体偏移 `+6`（`85 / 81 / 81 / 80` vs `79 / 75 / 75 / 74`），工具内置 `nodeAtOrSearch()` 会按节点名自动定位，无需手动适配。

## 安装与使用

本工具提供完整功能单版本（充电 + 双模式刷新率超频 + 免禁 AVB + 梦华萤律生态联动），桌面名称为 **「萤律 DTBO」**。

1. 前往 [Releases](https://github.com/Menghua-ovo/ace5pro-dtbo-tweaker/releases/latest) 下载正式安装包 `menghua-ovo-ace5pro-dtbo-tweaker-v<版本>.apk`（不要下载自动生成的 `Source code` 源码包；`v1.x` 老用户可直接覆盖安装，Root 授权自动继承）。
2. 安装 APK 并按提示授予 Root 权限（仅用于读写 `dtbo` 分区）。
3. 在「① 基座镜像」选择数据源：
   - **本机提取**：直接读取当前槽位 `dtbo` 分区；
   - **本地文件**：载入本地 `dtbo.img`；
   - **从系统包提取**：载入完整 OTA 的 `payload.bin` 或 `.zip` 整包。
4. 依次选择「② 目标 DTB（建议双改）」、「③ 充电策略」及可选的「④ 刷新率超频」档位。
5. 点底栏 **「生成镜像」**，在「⑥ 运行日志」确认改动条数与 `AVB 有效=true`。
6. 在「⑤ 备份与恢复」核对目标槽位（A / B），点击底栏 **「刷入」**，等待自动备份与回读 SHA-256 校验全部通过后，点右上角 `⏻` 重启生效。

> [!TIP]
> 刷入前会自动备份当前分区到 `/sdcard/Download/dtbo_backups/`（命名格式 `a5p_dtbo_backup_<时间戳>.img`）。**`v1.x` 老用户升级提醒**：若本机当前刷过旧版「标准模式」超频 DTBO（曾去重移除原厂 `sdc_fhd_120` 节点），改用「超限 AD296」前请先从「⑤ 备份与恢复」还原原厂备份，或用「从系统包提取」载入原版 DTBO 作基座。

### 刷新率超频切档提示（超限 AD296 模式必看）

> **为什么公开高刷方案采用静态 DTBO？** —— 静态 DTBO 由高通 Bootloader 与 `msm_drm` 原生解析，不绑定特定内核二进制结构体偏移，通吃 ColorOS 15 / 16 / 17 全系统版本与第三方内核，零后台常驻开销、OTA 提取即刷，是最适合长期稳定使用的开源方案。

由于静态 `DTBO` 只负责写入分区时序表、不带后台常驻守护进程，单刷 **超限 AD296 模式** 时遇到以下两种现象均属 `AA590` 面板与 ColorOS 的正常硬件/框架机制，按对应方式操作即可：

1. **第三方悬浮窗切档偶尔不跟手 / 慢半拍**：
   - 多数工具默认通过修改系统 `Settings` 软开关切档，需经过 ColorOS `OplusRefreshRateService` 的触控与动画防抖仲裁（约 `0.5–2s`），点快了容易等下一次滑动或窗口切换才生效。
   - **解决**：在 Scene 等高刷工具中将切档方式改为底层 **`SurfaceFlinger`（按 `Mode ID` 强制指定）模式** 即可点按秒切；同时若装有其他纯 `.ko` 屏幕超频模块请务必停用（应用顶部会自动检测并提醒），避免双端抢 `Mode ID`。
2. **跨档直点时实际帧率与档位不一致（如切 `144` 跑 `130`、切 `185` 跑 `170`、从高刷切回 `60` 跑 `70`）**：
   - **物理原因**：`AA590` 面板真实扫描率 = `分频器基频(P1F:A4) × 内部锁相环倍率(P22:E9)`。所有超频档分频码均按满幅锁相态 `E9 = 0x7f`（`+17.1%`）标定，而 `P22:E9` 是屏幕芯片内部自动跟踪的只读状态寄存器，静态 DTBO 无法强行赋值。
   - **往上切超频档跑不满（`144 → 130 Hz` / `185 → 170 Hz`）**：从刚开机或刚亮屏的低刷冷态（`E9 = 0x0a`）跨大步直点时，超出锁相环单步捕获带宽导致 `E9` 卡在半程。**只需先按顺序点一下 `165 → 170 Hz` 把锁相环拉满到 `0x7f`，再切 `185 / 218`（或回切 `144`）即可全档精准跑满**；搭配 [**梦华萤律**](https://github.com/Menghua-ovo/menghua-tempo) 开启「亮屏恢复超频高刷（跳板中间档设为 `170 Hz`）」即可自动代劳。
   - **从高刷切回低刷偏高（`60 → 70 Hz` / `120 → 140.7 Hz`）**：亮屏热切回原生 `60 / 120 Hz` 时分频器已还原，但芯片锁相环仍保持 `+17.1%`（`60 × 1.171 ≈ 70.2 Hz`、`120 × 1.171 ≈ 140.7 Hz`），**息屏再亮屏一次**触发面板硬件复位即可回到标准 `60.0 / 120.1 Hz`。
3. **锁屏 / 息屏指纹下方细绿线与首次亮屏发绿（`v2.0.1` 底层修复 + 静态 DTBO 边界说明）**：
   - **底层成因与 `v2.0.1` 修复**：一加 Ace 5 Pro 采用紧贴底边的短焦光学指纹。旧版 `v2.0.0` 在 `144–170 Hz` 下锁屏进入 `LP1`（息屏指纹 / AOD）时仍保持 `AD296` 短消隐时序（`A5=0x04, E1=2B8F`），且 `OFF → ON → LP1` 点亮息屏指纹约 `1.15 ms` 后被 `post-panel-on` 异步覆写回 `AD296`、单脉冲类 DC 亮度区唤醒缺少 `aod-off-compensation-onepulse-command` 同步，会导致**息屏指纹下方出现细绿线、随后首次亮屏发绿（再锁屏点亮一次即恢复）**。**`v2.0.1` 已完整修复上述三处命令链路**（并同步为标准模式 `>120 Hz` 节点清零 `hpwm/bigdc-min-fps` 驻留帧），遇到该现象的 `v2.0.0` 用户请升级 `v2.0.1` 并**载入原厂备份或 OTA 原版 DTBO 重新生成刷入**。
   - **静态 DTBO 锁屏指纹就绪层（`UIR`）说明**：该现象纯属时序与 Gamma LUT 状态叠加，**绝不会伤屏或烧屏**。由于静态 DTBO 不带后台内核守护，若在超频档直接锁屏后重亮停留在锁屏界面，面板光学指纹就绪层 `UIR`（按原厂 `120 Hz` 标定）与 `AD296` 叠加仍可能出现轻微暗场泛绿，解锁进桌面、切回 `120 Hz` 或在系统设置中关闭「息屏指纹图标」即可消除。

### 恢复与救砖

- **能进系统**：在应用内「⑤ 备份与恢复」点击「读取备份列表」，选定目标槽位（A / B）后一键恢复（写入后自动回读校验 SHA-256）。
- **进不去系统**：在电脑端进入 fastboot，刷回之前备份的原厂镜像：
  ```bash
  fastboot flash dtbo_a a5p_dtbo_backup_<时间戳>.img
  ```
  （若刷入的是 B 槽则改为 `dtbo_b`。）
- **回锁 Bootloader 前**：务必先刷回官方原厂 DTBO 或完整官方系统包并验证正常开机，严禁带着修改版 DTBO 回锁。

## 技术原理与构建

<details>
<summary><b>点击展开：充电协议改动与四档策略详解</b></summary>

<table>
  <thead>
    <tr>
      <th align="left">协议</th>
      <th align="left">改动内容</th>
      <th align="left">触发条件</th>
    </tr>
  </thead>
  <tbody>
    <tr>
      <td><strong>PPS</strong></td>
      <td>阶梯 3000 → 5000 mA 起手；<code>curr_max_ma</code> 5000；过流阈值 4400 → 6400</td>
      <td>插 PPS 充电头（<code>chgtype=8</code>）</td>
    </tr>
  </tbody>
  <tbody>
    <tr>
      <td><strong>UFCS</strong></td>
      <td>阶梯 3000 → 7000 mA 起手；过流阈值 5400 → 7500（<strong>仅改公版 <code>ufcs_charge_third_strategy</code></strong>，不碰官方 100W <code>oplus</code> 路径）</td>
      <td>插公版 UFCS 充电头（<code>chgtype=15</code>）</td>
    </tr>
  </tbody>
  <tbody>
    <tr>
      <td><strong>SuperVOOC</strong></td>
      <td>阶梯 4.5A → 6.0A（8 项，保留原厂三档温度结构）</td>
      <td>插官方超级闪充头（<code>chgtype=14</code>）</td>
    </tr>
  </tbody>
</table>

四档内置策略：
- **保守**：PPS 0–75% 约 40W、75–85% 33W、85% 后 22W，发热最小。
- **默认**：仅调整 PPS（0–75% 约 49.5W、75–85% 33W、85% 后 27W），SuperVOOC 保持原厂不动。
- **激进**（默认选中）：PPS 0–75% 满 55W、75–85% 33W、85% 后 27W，同时温和提速 SuperVOOC。
- **自定义**：开放 4 段 SOC 电流（0–75% / 75–85% / 85–90% / 90%+）、恒压转折点（4200–4520 mV）、终止电压（4400–4550 mV）、温控门槛偏移（−4 ~ +4℃）与 SVC 三段起手电流（0.5–9.1A）；所有参数在前端与 Java 后端均有强制范围钳位。

</details>

<details>
<summary><b>点击展开：双模式刷新率超频（标准 ADFR ≤144Hz & 超限 AD296 218Hz）</b></summary>

- **标准 ADFR 模式（推荐 ≤144 Hz · 单刷免守护）**：
  - 以原厂 `timing@oplus_fhd_120` 为模板派生新档位，自动补齐 `adfr / hpwm / bigdc` 三路 `high-precision-fps 3..7`、将 `>120 Hz` 超频节点的 `min-fps` 全量钳位至零插帧（`83/84=00 00`，消除锁屏底边驻留绿条）并消除重复 `120 Hz` 节点；单刷 DTBO 无需任何后台守护进程即可开箱使用（受原厂 DDIC 主分频限制，物理硬件 TE 上限约 `141 Hz`）。
- **超限 AD296 模式（144–218 / 223 Hz 真物理高刷）**：
  - 解锁 `AA590` 面板 `Page 0x1F` 主分频器（双槽同步写入 `A4[0..1] / A5[0..1]` 兼容高频 PWM 与中高亮单脉冲类 DC）与 `Page 0x22:E1=2B8F` 高频行时序包络，同步注入 `on / nolp / timing-switch` 及 `timming-switch-pwm-mode1/2`、`aod-off-pwm-mode1/2`、`aod-off-compensation[-onepulse]`、`ultra-low-power-aod-off` 全量替换命令集；同时在超频档 `LP1/LP2` 头部前置单突发批处理原厂 `120 Hz` 时序还原包（`0x5C/0x3A/1D80`）并规避 `post-panel-on` 异步覆写息屏指纹（仅原厂 `60/90/120 Hz` 节点保留 `post-panel-on` 兜底还原）。
  - 内置 SM8750 D-PHY v4 20-bit 定点计算器实时生成逐档 14 字节物理层时序，归零 `mdp-transfer-time-us` 触发内核精确重算传输窗口，并清零 18 组 `adfr/hpwm/bigdc-min-fps` 的 `P2D:83/84` 消除高频底边横亮线。
  - **三大硬件安全防呆**：① 首槽 `child[0]` 硬锁原厂 `timing@sdc_fhd_120` 彻底杜绝冷启动开机动画花屏；② `60/90 Hz` 直通原厂原生 `sdc_fhd_60/90` 节点（零花屏且兼容 Scene 悬浮窗显隐条件），`>170 Hz` 自动补齐 `165/170 Hz` 物理 MIPI 时钟 FLL 锁相桥接档；③ 支持标准晶振体质（`16770` → `218 Hz`）与高频晶振体质（`17250` → `223 Hz`），Java 后端硬锁 `A4 >= 0x4D` 封死 `<=0x4C` 像素电容欠放延迟残影区。
  - **FLL 锁相环（`P22:E9`）切档规律**：单刷静态 DTBO 无后台守护时，从低刷冷态直跳高频若出现 `144→130 Hz` 或 `185→170 Hz`，先顺点 `165 → 170 Hz` 将 `P22:E9` 牵引至满幅 `0x7f (+17.1%)` 后再切目标档即可精准跑满；从高刷热切回 `60/120 Hz` 时因 `E9=0x7f` 保持会暂跑 `70.2 / 140.7 Hz`，息屏重亮一次即复位归零。

</details>

<details>
<summary><b>点击展开：免禁 AVB 四条准则与 OTA 提取说明</b></summary>

#### 免禁 AVB 原理（详见 [AVB.md](AVB.md)）

解锁态 Bootloader 下，`libavb` 允许 hash 不匹配（`ERROR_VERIFICATION`），但会因 `vbmeta` 结构被覆盖损坏（`ERROR_INVALID_METADATA`）导致卡启动。`DtboTool.fixAvb()` 每次生成均保证以下四条工程准则：

1. `vbmeta` 块（含 `AVB0` magic）位于 `align_up(total, 4096)`；
2. AVB footer 的 `original_image_size` = 新的 `total`；
3. AVB footer 的 `vbmeta_offset` = 新的 `vbmeta` 偏移；
4. 旧 `vbmeta` 位置仅在 `>= total` 时才清零，避免误擦新 FDT 数据。

> 注：用户态看到的 `verifiedbootstate=green` / `flash.locked=1` 属于 Root 隐藏模块伪造状态，不代表 Bootloader 已锁定；严禁在刷入修改版 DTBO 后回锁 Bootloader。

#### OTA 系统包提取（内置 Payload Dumper）

- 支持直接载入完整 OTA 包的 `payload.bin` 或 Zip64 完整 `.zip`（>2 GB 走手工 `ZipLocator` 解析），提取 `dtbo` 分区后强制比对 manifest 中的 SHA-256。
- 支持的操作：`REPLACE`、`REPLACE_BZ`、`REPLACE_XZ`、`ZERO`、`DISCARD`。
- 不支持增量包（delta）的差分操作，遇到时会明确报错提示改用全量包。

</details>

<details>
<summary><b>点击展开：本地无 Gradle 构建指南</b></summary>

不依赖 Gradle，使用 Android SDK 自带工具链（`aapt2 → javac → d8 → zipalign → apksigner`）直接编译打包。需配置环境变量 `$env:KS_PASS`（必需），可选 `$env:KS_PATH`、`$env:ANDROID_SDK_ROOT` / `$env:ANDROID_HOME`、`$env:JAVA_HOME`、`$env:PYTHON`：

```powershell
# 已有 keystore（默认根目录 keystore.jks，或通过 $env:KS_PATH 指定）
$env:KS_PASS = "你的签名口令"
powershell -File build.ps1

# 首次构建初始化新 keystore（需显式传入开关，脚本绝不静默生成或内置默认口令）
powershell -File build.ps1 -InitKeystore
```

- 版本号以 `app/AndroidManifest.xml` 为单一事实源，产物输出至 `dist/menghua-ovo-ace5pro-dtbo-tweaker-v<版本>.apk`。
- 脚本会自动挑选纯 ASCII 临时目录执行编译（规避 `aapt2` 不支持中文路径问题），并先运行 `prep.py` 检查源码无变体标记残留。

</details>

<div align="center">
<p>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/wing-divider-dark.svg" />
    <img src="assets/wing-divider-light.svg" width="100%" alt="" />
  </picture>
</p>
<p>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/tempo-eco-badge-dark.svg" />
    <img src="assets/tempo-eco-badge-light.svg" height="28" alt="梦华萤律生态 · 硬件破限工坊" />
  </picture>
</p>
</div>

## 关联项目与鸣谢

### 关联项目

生态开源仓库分工一览（选谁不踩坑）：

<table>
  <thead>
    <tr>
      <th align="left">仓库</th>
      <th align="left">定位与适用范围</th>
      <th align="left">说明 / 协作与互斥规则</th>
    </tr>
  </thead>
  <tbody>
    <tr>
      <td><a href="https://github.com/Menghua-ovo/menghua-tempo"><strong><code>menghua-tempo</code></strong></a></td>
      <td><strong>综合主力入口</strong> · 梦华萤律</td>
      <td><strong>配套主力模块（梦华萤律，原梦华 Ace 5 Pro 工具箱）</strong>：欧加系充电管理与系统调校模块（<strong>一加 Ace 5 Pro 深度定制</strong>）；Rust 静态主控 + 5-KMI <code>cvchg.ko</code> + 五页分级 WebUI 与「萤律」APK；闭环控充、亮屏 8A、免 DTBO 55W PPS、真健康透视、亮屏自动恢复高刷、解容、触控/音量与 <code>PKR110</code> 专属单开关内置 <code>lz4kds</code></td>
    </tr>
  </tbody>
  <tbody>
    <tr>
      <td><a href="https://github.com/Menghua-ovo/ace5pro-dtbo-tweaker"><strong><code>ace5pro-dtbo-tweaker</code></strong></a>（本仓）</td>
      <td><strong>离线分区工具</strong> · 萤律 DTBO <code>v2.0.1</code>（仅 <code>PKR110</code>）</td>
      <td>硬件级修改 Ace 5 Pro DTBO：解锁满血 5A PPS、公版 UFCS 7A、SuperVOOC 阶梯与双模式刷新率超频（标准 ≤144Hz / 超限 AD296 真物理 218Hz）；解锁态免禁 AVB。<strong>进阶可选，与梦华萤律双向协同</strong>；<strong>刷后严禁回锁 BL</strong></td>
    </tr>
  </tbody>
  <tbody>
    <tr>
      <td><a href="https://github.com/Menghua-ovo/ace5pro-lz4kds-zram"><strong><code>ace5pro-lz4kds-zram</code></strong></a></td>
      <td><strong>独立 ZRAM 侧载仓</strong> · <code>v1.1.2</code>（仅 <code>PKR110</code>）</td>
      <td>纯源码 CI 编译 GPL-2.0 <code>LZ4KDS + SDDC</code> KSU <code>preinit</code> 模块（ColorOS 15/16/17 双变体 CRC 自动选包）；面向<strong>只需独立 ZRAM 内存压缩、不装整套梦华萤律</strong>的 Ace 5 Pro 用户，与梦华萤律内置单开关 <strong>二选一（<code>rc=7</code> 自动让渡）</strong></td>
    </tr>
  </tbody>
  <tbody>
    <tr>
      <td><a href="https://github.com/Menghua-ovo/ace5pro-pps5a-ko"><strong><code>ace5pro-pps5a-ko</code></strong></a></td>
      <td><strong>研究归档</strong>（停更 · <code>v0.4</code>）</td>
      <td>原厂 3A DTBO 免改分区 5A PPS 早期 25 项可逆写入 PoC 实证归档（日常请直接用本工具箱或梦华萤律）；<strong>严禁与梦华萤律 <code>cvchg.ko</code> 或上游 <code>op13-cvchg</code> 同时加载</strong></td>
    </tr>
  </tbody>
  <tbody>
    <tr>
      <td><a href="https://github.com/Menghua-ovo/ace5pro-dtbo-charging-tweaker"><code>ace5pro-dtbo-charging-tweaker</code></a></td>
      <td><strong>历史归档</strong>（停更 · <code>v1.0.0</code>）</td>
      <td>早期仅充电 DTBO 修改工具，已由本仓取代</td>
    </tr>
  </tbody>
  <tbody>
    <tr>
      <td><a href="https://github.com/Menghua-ovo/Ace5Pro-Touch-Module"><code>Ace5Pro-Touch-Module</code></a></td>
      <td><strong>历史归档</strong>（停更 · <code>V1.1.1</code>）</td>
      <td>早期独立触控采样率模块，功能已并入 <code>menghua-tempo</code></td>
    </tr>
  </tbody>
</table>

更多文档：[AVB.md](AVB.md)（AVB 分区结构分析与实测证据）· [COMPAT.md](COMPAT.md)（与梦华萤律的三协议协同实测）· [AGENTS.md](AGENTS.md)（架构地图、红线与开发踩坑清单）

### 开源协议与鸣谢

本项目主体基于 [GNU GPL-2.0](./LICENSE) 开源；仓库内随附的第三方解压依赖分别遵循其各自声明的开源协议：

- **酷安 [@方丶黎](https://www.coolapk.com/u/方丶黎)**：原始 DTBO 修改工具作者，验证了 55W PPS 与 144 Hz 在一加 Ace 5 Pro 上可行（[原贴](https://www.coolapk.com/feed/75460794)）。
- **[@Zeroedx](https://github.com/zeroedx) · [Payload-Dumper-Compose](https://github.com/zeroedx/Payload-Dumper-Compose)**：本工具「从系统包提取」功能参考了其公开实现思路（上游：[rcmiku/Payload-Dumper-Compose](https://github.com/rcmiku/Payload-Dumper-Compose)、[5ec1cff/payload-dumper](https://github.com/5ec1cff/payload-dumper)）。
- **Android Open Source Project**：OTA `payload` 格式与 AVB 规范参考自 AOSP `update_engine` 与 `avbtool`。
- **XZ for Java**（`org.tukaani:xz`，Public Domain）：用于解压 payload 中的 `REPLACE_XZ` 操作。
- **Apache Commons Compress & Commons IO**（Apache-2.0）：`libs/commons-compress-bzip2-lite-1.26.2.jar` 与 `libs/commons-io-lite-2.16.1.jar` 用于 BZip2 解压；许可证与声明见 [libs/LICENSE-APACHE-2.0.txt](libs/LICENSE-APACHE-2.0.txt)、[libs/NOTICE-commons.txt](libs/NOTICE-commons.txt) 及 JAR 内 `META-INF/`。

### 开发与维护

由 **酷安 [@使一颗心免于哀伤_](https://www.coolapk.com/u/2890594) / GitHub [@Menghua-ovo](https://github.com/Menghua-ovo)** 开发与维护。

## 反馈与交流

- **提 Issue**：请附带机型与 ColorOS 版本、所用 APK 版本、DTBO 改动项（充电策略 / 刷新率档位），以及应用内「⑥ 运行日志」里的报错信息。
- **开源玩机交流群**：QQ 群 [**梦华萤律 · 玩机开源交流群（Project MHT）**](https://qm.qq.com/q/8QIkbbEARG)（群号 `1139289736`）— 梦华个人多项目综合交流群，群文件已按机型独立分区（含梦华萤律 / 欧加系、小新平板 Pro GT `TB710FU` 等），欢迎反馈问题、交流使用经验。

## 免责声明

- 刷写 DTBO 存在变砖风险，操作前请务必确认具备 fastboot 救砖条件，且**刷入修改版 DTBO 后严禁回锁 Bootloader**。
- 本项目完全免费并基于 [GNU GPL-2.0](./LICENSE) 协议按「原样（AS-IS）」开源，不附带任何明示或暗示担保；请勿在任何第三方渠道付费购买谨防受骗，任何修改、分发或刷机使用所产生的风险与责任均由使用者自行承担。
- 修改充电策略可能加速电池老化，请结合自身使用场景自行评估风险。
- Payload Dumper 相关代码为参考公开思路的独立实现，如原作者认为存在授权问题，请联系删除。
