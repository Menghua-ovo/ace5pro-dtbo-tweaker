# AGENTS.md

本文件写给在 `ace5pro-dtbo-tweaker` 仓库里工作的 AI 代理。先读这里，再读具体文档。

## 项目一句话

**萤律 DTBO（Menghua-ovo Ace 5 Pro DTBO Tweaker v2.0.1）**：一加 Ace 5 Pro（`PKR110` / ColorOS 15–17）的离线 DTBO 硬件破限工具，与主力模块 **梦华萤律（`Menghua-ovo/menghua-tempo`）** 双向协同。
提供双模式刷新率超频（标准模式 30–144/200 Hz ADFR 补齐 + 超限 AD296 模式最高 218/223 Hz 真物理高刷与 SM8750 D-PHY v4 实时计算）、5A PPS / 公版 7A UFCS / SuperVOOC 阶梯修改、OTA 系统包（`payload.bin` / Zip64 `.zip`）提取、免禁 AVB 的 `vbmeta` 重摆位，以及轻漫画原稿墨线 × 暗夜负片双态 UI。

## 硬约束（红线，不要破）

1. **防砖优先（Fail-Closed）**：
   - 任何分区读取、FDT 解析、AVB 校验、OTA 提取或 `dd` 刷写异常必须立即中止并报错，绝不静默继续或返回成功。
   - 刷写前必须校验机型（`PKR110`）、分区大小与自动备份完整性；刷写后必须回读目标分区并比对 SHA-256。
2. **AVB 与二进制结构红线**：
   - 重建 DTBO 时必须保留原始 `dt_table_header` 字段及 `dt_table_entry` 的 `custom[0..3]`，所有 FDT 起始偏移与长度必须 8 字节对齐。
   - 只要 DTBO `total` 变化或旧 `vbmeta` 受损，必须校验 `"AVBf"` 与 `"AVB0"` 后将 `vbmeta` 重摆到 `align_up(total, 4096)` 并同步 footer（绝不覆盖末尾 64 字节 footer）。
   - **严禁诱导用户回锁 Bootloader**：刷入修改版 DTBO 后回锁 BL 会因 AVB hash 校验失败直接变砖。
3. **充电路径边界**：
   - UFCS 仅修改公版/第三方路径（`ufcs_charge_third_strategy`），不碰官方 100W 私有路径（`ufcs_charge_oplus_strategy`）。
   - 所有充电、温控偏移（`-4..+4℃`）、刷新率（标准 `30..200 Hz` / 超限 AD296 硬锁安全分频下限 `A4 >= 0x4D` 即 `218/224 Hz` 且首槽固定 `120Hz`）与协议顺序参数必须在 Java 后端做最终强制校验与钳位。
4. **安全红线**：
   - 严禁裸拼 root shell 命令：`slot` 仅允许 `_a` / `_b`，备份文件名严格校验正则白名单。
   - 前端严禁将外部文件名拼进 `innerHTML`；WebView 必须拦截所有外部导航，禁止远程网页访问 `window.AB`。
   - 全程离线：不申请 `INTERNET` 权限，`android:usesCleartextTraffic="false"`。
5. **构建与签名红线**：
   - Java 使用 `javac -source 8 -target 8 -bootclasspath android.jar` 编译，无 `LambdaMetafactory`，**严禁使用 Lambda 表达式**（必须用匿名内部类）。
   - 禁止在脚本中硬编码签名口令，禁止 keystore 缺失时静默重新生成；口令强制通过环境变量 `KS_PASS` 传入（`--ks-pass env:KS_PASS`）。
   - 版本号以 `app/AndroidManifest.xml` 为单一事实源，禁止在构建脚本中硬编码覆写。

## 目录地图

```text
app/
  AndroidManifest.xml          应用清单（versionCode / versionName 单一事实源）
  src/com/menghuaovo/ace5pro/dtbotweaker/
    DtboTool.java              DTBO/FDT 解析与重建、充电策略、刷新率超频、fixAvb
    MainActivity.java          WebView 外壳、Root 分区读写、备份恢复、JS Bridge (window.AB)
    PayloadParser.java         OTA payload.bin 解析与分区提取（含 SHA-256 校验）
    ZipLocator.java            手工 Zip64 解析与 STORED 零拷贝切片
  assets/
    index.html                 前端界面
  res/                         黑白漫画风萤翼自适应图标与主题资源
assets/
  icon-manga-squircle.png      README 顶部黑白漫画风萤翼圆角徽标（512x512）
libs/                          第三方解压库（如 xz-1.9.jar）
prep.py                        复制 app 到构建目录并检查变体标记残留
build.ps1                      无 Gradle 构建脚本（aapt2 -> javac -> d8 -> zipalign -> apksigner）
AVB.md                         AVB 结构分析与免禁 AVB 原理
COMPAT.md                      与梦华萤律（menghua-tempo）的充电与高刷协同分析
README.md                      功能说明、兼容性矩阵与使用教程
```

## 常用命令

```powershell
# 1. 复制源码并检查标记残留
python prep.py app build/app_full

# 2. 编译并签名（需先设置 $env:KS_PASS 与 SDK/JDK 环境）
powershell -File build.ps1
```

## 踩坑清单

- **ColorOS 15 fragment 编号偏移 +6**：ColorOS 15 为 `pps@85 / ufcs@81 / cpa@81 / svc@80`，16/17 为 `79 / 75 / 75 / 74`。定位节点必须用 `DtboTool.nodeAtOrSearch()`（跳过 `__local_fixups__`），禁止写死 `nodeAt()`。
- **`aapt2` 不认非 ASCII 路径**：含中文路径时必须在纯 ASCII 临时目录执行编译。
- **Zip64 > 2 GB 不能用 JDK `ZipFile`**：部分 Android 版本读大 entry 会提前 EOF，必须走 `ZipLocator`。
- **Raw DEFLATE 内存泄漏**：`new Inflater(true)` 传给 `InflaterInputStream` 时，流关闭不会自动释放 native 内存，必须在 `finally` 中显式调用 `inf.end()`。
- **Android 键盘限制**：`inputmode="numeric"` 在常见输入法下无法输入负号 `-` 和逗号 `,`，温控偏移与刷新率输入避免使用。
- **源码中不应残留变体标记**：`prep.py` 会检查标记残留。

## 文档索引

| 文档 | 内容 |
|---|---|
| `README.md` / `README_CN.md` | 双语功能说明（默认英文 `README.md` + 简体中文 `README_CN.md`；今后 Release Notes / 更新日志统一采用英文在前 + 中文双语格式） |
| `AVB.md` | 分区结构、免禁 AVB 原理、严禁回锁 BL 说明 |
| `COMPAT.md` | 与 `menghua-tempo`（梦华萤律）的三协议充电协同与双模式高刷联动边界 |
