# 与梦华模块的兼容性分析

> 实测于 2026-12-09
> 结论：**三个充电协议全部无冲突，且效果叠加增益**
>
> ⚠️ **刷入修改版 DTBO 后严禁回锁 Bootloader**：回锁后会因 AVB hash 校验失败直接变砖。

> [!NOTE]
> **版本演进对齐说明（2026-12-30）**：
> - 下文保留 2026-12-09 针对梦华工具箱 **V2.x Shell 版** 的完整实测记录与原始证据链，作为历史实证归档。
> - 自 **`V3.0.0+`** 起，[`ace5pro-menghua-tool`](https://github.com/Menghua-ovo/ace5pro-menghua-tool) 主控已迁移至纯 `std` Rust 静态二进制 `menghua_core`，并通过内核钩子正式接管 **SuperVOOC（`SVOOC_CV_ENABLE=1`，AP 侧温控 PI + 49.5℃ WARM 温区，保留原厂电压曲线）**，仅 PD 让渡原厂；与本工具箱修改的 DTBO（含 PPS / 公版 UFCS 7A / SuperVOOC 阶梯）依然保持叠加增益、零冲突。
> - 自 **`V3.0.1+`** 引入、**`V3.2.0+`** 起默认开启**免改 DTBO 的内核 5A PPS 自动适配（Hook G）**；已刷入本工具箱 5A DTBO 的设备会自动识别并跳过该内核补丁，保持零干扰。

---

## 一、模块的接管边界（源码依据）

```
menghua_ace5pro_common.sh:1277
# 模块只接管 UFCS(15) 与 PPS(8)；SVOOC(14) 激活时交还原厂。

menghua_ace5pro_common.sh:21
# Legacy/stock SVOOC & wired votables: NEVER controlled or activated by this module;

menghua_ace5pro_power_policy.sh:4
# 接管协议：UFCS(15) / PPS(8) 恒压控流 + 滑动窗口闭环温控；SVOOC(14) 旁路交还原厂。
```

---

## 二、逐协议核对

| 协议 | 模块行为 | 本工具改的内容 | 冲突 | 说明 |
|---|---|---|---|---|
| **PPS (8)** | 接管：写 `force_val` + 温控压流 | 阶梯 18 项 + 上限 6 项 + `protocol_list` | **无** | 模块优先，DTBO 提供能力上限 |
| **UFCS (15)** | 接管：同上 | 阶梯 18 项 + `ibat_over_third` | **无** | 同上 |
| **SuperVOOC (14)** | **完全交还原厂，从不控制** | 阶梯 8 项 | **无，零干预** | 模块明确声明 NEVER controlled |

SuperVOOC 这条最干净：模块明确不碰，本工具改的 SVC 阶梯直接交给原厂驱动执行。

---

## 三、实测证明叠加有效

控制变量测试（同为 PPS 协议、SOC 57% 起、充 3 分钟、同充电器、温度接近）：

| 镜像 | target 峰值 | 功率峰值 | 稳态功率 |
|---|---|---|---|
| 激进版（阶梯也改） | **4875 mA** | **44.0 W** | 41.3 W |
| test_limits_only（阶梯原厂） | **4557 mA** | **41.0 W** | 39.3 W |
| **差** | +318 mA | **+3.0 W** | +2.0 W |

### 关键机制：不是靠顶撞模块生效的

`test_limits_only` 那次的模块日志：

```
[02:30:51] ENGAGE type=8 soc=57 cap=5000 sp=4550
[02:30:51] FULL_HOOK on type=8 (kernel full-vote suppressed)
[02:30:51] LADDER_HOOK on type=8
[02:30:51] CAP proto=8 power=55000 mW -> 5000 mA
```

**钩子全开、`cap_current` 同样是 5000、`adapter_power` 同样是 55000**，实际功率却差 3W。

说明阶梯改动不是走 `cap_current` 这条路，而是改变了**驱动真正愿意输出的量**——
正好绕开模块的 cap 引擎，形成叠加而非对抗。

---

## 四、温控不会被绕过

| 层 | 谁管 | 改动后的状态 |
|---|---|---|
| PPS 温控 | 模块 `pps_cap_limit`，41/42/43℃ → 3000/2000 mA | **照旧生效**，模块压流优先 |
| UFCS 温控 | 模块闭环 PI 温控（默认 50℃） | **照旧生效**，由模块统一闭环控温 |
| SuperVOOC 温控 | 原厂 `svooc_charge_strategy` 三档温度 | **保留**，只提高电流值不动分档逻辑 |

> 配合梦华 Ace 5 Pro 工具箱使用时，建议 DTBO 温控偏移保持 `0℃`，由模块统一做闭环温控。

SVC 那 8 项里 `normal_low` / `normal_high` / `little_cool_high` 三档结构完整保留，
温度上来后原厂仍会自动降档。

---

## 五、需要注意的过流阈值

`ibat_over_third` 是**过流保护兜底**，不是请求值。6100mAh 双电芯 = 3050mAh × 2：

| 项 | 原厂 | 现状 | 单芯电流 | 倍率 | 评价 |
|---|---|---|---|---|---|
| PPS `ibat_over_third` | 4400 | **6400** | 3200 mA | 1.05C | 安全 |
| PPS `ibat_over_oplus` | 4400 | **6400** | 3200 mA | 1.05C | 安全 |
| UFCS `ibat_over_third` | 5400 | **7500** | 3750 mA | 1.23C | 略高，可控 |

正常充电跑不到这个值，只在异常情况兜底。若求保守，UFCS 可降到 7000（1.15C）。

---

## 六、关于 `force_val` 能否越过驱动上限

实测（临时测试后已恢复原状）：

```
写入 force_active=1, force_val=6000（MAX_VOTER=5000）
→ effective=DEBUG_FORCE_CLIENT type=Min v=6000
```

`force_val` **可以越过 `MAX_VOTER`**，不被夹。

但这不代表模块能完全取代 DTBO——见本文件第三节的实测对比，
阶梯仍带来 3W 的额外收益，因为限制发生在驱动输出侧而非 votable 层。

---

## 七、结论

| 关注点 | 结论 |
|---|---|
| 与模块冲突 | **无**，三协议逐个核对；SVC 模块从不碰 |
| 效果是否更好 | **是**，实测 +3W 峰值 / +2W 稳态，且是叠加不是对抗 |
| 温控是否被破坏 | **否**，模块压流优先，原厂 SVC 三档保留 |
| 需要额外模块吗 | **不需要**，AVB 方案不碰 `vbmeta_a` |
