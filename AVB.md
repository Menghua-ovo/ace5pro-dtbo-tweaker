# AVB 分析与免禁 AVB 原理

> 实测于 2026-12-09，设备 PKR110（一加 Ace 5 Pro），slot `_a`
> 结论：**免禁 AVB 的本质是 vbmeta 结构完整，不是 hash 匹配**
>
> ⚠️ **严禁回锁 Bootloader**：刷入修改版 DTBO 后回锁 Bootloader，会因 AVB hash 校验失败直接变砖。

---

## 一、设备分区结构

```
/dev/block/by-name/dtbo_a   -> sde16   25165824 B (24 MB)
/dev/block/by-name/vbmeta_a -> sde15      65536 B (64 KB)
```

**dtbo 和 vbmeta 是两个独立分区。**

### vbmeta_a 分区内容

```
magic  AVB0
签名算法 SHA256_RSA4096
rollback_index 0   flags 0x0
5 个 chain partition 描述符：
  boot            rollback_location=4   公钥 1032 B
  dtbo            rollback_location=3   公钥 1032 B   ← 链式引用
  recovery        rollback_location=1   公钥 1032 B
  vbmeta_system   rollback_location=2   公钥  520 B
  vbmeta_vendor   rollback_location=5   公钥  520 B
```

**关键**：`vbmeta_a` 里没有 dtbo 的 hash，只有 chain descriptor。
它不直接校验 dtbo 内容，只是把验证委托给 dtbo 分区自己的 vbmeta。

### dtbo_a 分区内部结构

```
[0 .. total)              DTBO 数据（header + entry table + 2 个 FDT）
[total .. align_up)       空隙
[align_up(total,4096)）   vbmeta（AVB0，2240 字节）
[...]                     空隙
[末尾 64 字节)            AVB footer（magic "AVBf"）
```

vbmeta 里有 1 个 HASH descriptor：

```
tag=2 (HASH)  num_bytes_following=168
image_size = 2286648
算法       = "sha256"（字符串，OPPO 变体格式）
分区名     = "dtbo"
digest     = 860db2c7e18957fe63d1f54bd9ed353c1c8c45ea527c865ede82cedbaf73ce4c
```

---

## 二、关键实测：hash 不匹配但能开机

当前设备刷的是「激进版」DTBO，实测：

```
vbmeta 记录 digest       860db2c7e18957fe63d1f54bd9ed353c1...
实际数据 hash(0..2286648) e5825333c3d820d57984db4678076327...
→ 不匹配
```

设备实际处于**解锁态 Bootloader**。在此状态下，`libavb` 允许 `ERROR_VERIFICATION`（hash 不匹配）但拒绝 `ERROR_INVALID_METADATA`（`AVB0` 损坏）。
用户态看到的 `verifiedbootstate=green` / `flash.locked=1` / `veritymode=enforcing` 是 Root 隐藏模块伪造的状态，不代表 Bootloader 真的锁定了。

**因此：解锁态下 hash 校验失败仍可正常启动；但严禁回锁 Bootloader，回锁后会因 hash 不匹配直接变砖。**

### 对比实验

| 镜像 | total | vbmeta 位置 | magic | 对齐 align_up(total,4096) | 开机 |
|---|---|---|---|---|---|
| `常55w+144hz_显示原样_充电激进` | 2287000 | 0x22F000 | `AVB0` | 0x22F000 ✔ | **能** |
| `102原版dtbo` | 2286648 | 0x22F000 | `AVB0` | 0x22F000 ✔ | 能 |
| `test_limits_only` | 2286880 | 0x22F000 | `AVB0` | 0x22F000 ✔ | 能 |
| `常55w+144hz_144hz_充电激进` | 2507248 | 0x22F000 | **`04ff5aa5`** | 应 0x265000 ✘ | **需禁 AVB** |

**结论：能不能开机，取决于 vbmeta 的 magic 是不是 `AVB0`、位置是否对齐，与 hash 无关。**

那个 144hz 版本 DTBO 数据涨到 2507248，越过原 vbmeta 位置 0x22F000 并把它覆盖掉，
所以 bootloader 解析不到 vbmeta → 卡启动。

---

## 三、"禁用 AVB 模块"到底改什么

用户提供的信息：**禁用 AVB 模块修改的是 vbmeta 分区**。

结合上面分析：

| 手段 | 作用对象 | 原理 |
|---|---|---|
| **禁用 AVB 模块** | `vbmeta_a` 分区 | 改顶层 vbmeta，让 bootloader 跳过验证 |
| **本工具的 fixAvb** | `dtbo_a` 分区内部 | 保证 chained vbmeta 结构完整 |

两者**作用在不同分区，互不干扰**。本工具不需要也不应该修改 `vbmeta_a`。

---

## 四、为什么 hash 修不好

AVB 的 hash 记录在 vbmeta 的 descriptor 里，而 vbmeta 整体被 RSA-4096 签名保护：

```
vbmeta 结构 = 头部 + auth block（hash + signature）+ aux block（descriptors）
signature 覆盖 = vbmeta 头 + aux block（含所有 descriptor）
```

要更新 digest 就必须重新签名，而签名需要**原厂 RSA-4096 私钥**。
`vbmeta_a` 里存的是原厂公钥，用其他 key 签会被拒绝。

**所以工程上只能保证结构完整，无法让 hash 匹配。**

对本机（解锁态 Bootloader）而言这样已经足够——hash 不匹配不影响启动；但严禁回锁 Bootloader。

---

## 五、工程准则

> 修改 dtbo 后，只要满足以下四条，就能免禁 AVB 开机：

1. **`vbmeta` 块（含 `AVB0` magic）位于 `align_up(total, 4096)`**
2. **AVB footer 的 `original_image_size` = 新的 total**
3. **AVB footer 的 `vbmeta_offset` = 新的 vbmeta 位置**
4. **旧 vbmeta 位置只有在 `>= total` 时才清零**（否则那段是 FDT 数据，清零会破坏镜像）

### AVB footer 布局（分区末尾 64 字节）

| 偏移 | 字段 | 说明 |
|---|---|---|
| +0 | magic | `"AVBf"` |
| +4 | version_major | |
| +8 | version_minor | |
| +12 | original_image_size | 新的 total |
| +20 | vbmeta_offset | align_up(total, 4096) |
| +28 | vbmeta_size | 通常 2240 |

---

## 六、本工具的实现

`DtboTool.fixAvb()` 做的事：

```java
int total   = rd32(img, 4);                    // DTBO 头里的 total
int foot    = img.length - 64;
int vbsz    = (int) rd64(img, foot + 28);
int oldOff  = (int) rd64(img, foot + 20);
int newOff  = alignUp(total, PAGE);            // 目标位置

// vbmeta 有效就直接搬，被覆盖了就从原图取
if (magic(oldOff) == "AVB0") vb = img[oldOff..oldOff+vbsz];
else                          vb = 从原图取;

// 旧位置只有在数据区之外才清零
if (oldOff != newOff && oldOff >= total) zero(oldOff, vbsz);

copy(vb -> img[newOff]);
wr64(img, foot + 12, total);      // original_image_size
wr64(img, foot + 20, newOff);     // vbmeta_offset
```

**改动不改变 FDT 大小时**，total 不变、vbmeta 不动，`fixAvb` 不会触发。
**改动让 FDT 变大时**（例如阶梯行数变化），会自动重摆 vbmeta。

---

## 七、与「禁用 AVB 模块」方案的本质区别

社区里常见的做法是刷一个 `avbctl disable-verification` 模块（例如酷安 @v神里绫华v 的
`自动禁用avb2.0校检`），它在开机后执行：

```sh
avbctl disable-verity --force
avbctl disable-verification --force
```

这两个命令修改的是 **`vbmeta` 分区的 flags 字段**，让 bootloader 跳过全部校验。

### 为什么别人需要它，本工具不需要

实测对比（同样加了 144 档，DTBO 数据都涨到约 2.5 MB）：

| 镜像 | total | vbmeta 偏移 | 有效性 | magic |
|---|---|---|---|---|
| **本工具生成** | 2507128 | 0x265000 | ✅ 有效 | `41564230`（"AVB0"） |
| 不做重摆的实现 | 2507248 | 0x265000 | ❌ 无效 | `04FF5AA5`（被覆盖） |

原因：原厂 vbmeta 在 `0x22F000`。加超频档后 DTBO 数据涨到 2.5 MB，
**越过了这个位置并把 vbmeta 覆盖成 FDT 数据**，magic 变成 `04FF5AA5`。

- 不重摆 → vbmeta 永远是坏的 → bootloader 解析不到 → 卡启动 → 只能禁用 AVB
- 本工具 `fixAvb()` 检测到覆盖后，把原厂 vbmeta 搬到 `align_up(total, 4096) = 0x265000`
  并同步 footer → magic 恢复 `AVB0` → **不需要任何模块**

### 本机验证条件

```
/data/adb/modules/  里没有 autodisableavb，没有 avbctl
vbmeta_a 分区 flags = 00 00 00 00   ← AVB 完全开启
Bootloader 处于解锁态（不是靠用户态伪造的 green/locked=1）
```

在此前提下刷入本工具生成的镜像可以正常开机，说明解锁态下 `libavb` 允许
`ERROR_VERIFICATION`、只拒绝 `ERROR_INVALID_METADATA`，而不是被某个禁用模块掩盖。
注意：用户态显示的 `verifiedbootstate=green` / `flash.locked=1` 为 Root 隐藏模块伪造。

### 局限

如果目标机型的 bootloader 真的比对 dtbo 的 hash（而非只看 vbmeta 结构），
本方案不够用，只能走禁用模块那条路。PKR110 实测不需要。

---

## 八、遗留风险


如果将来遇到**严格校验 dtbo hash 的机型**（bootloader 真的比对 digest），
本方案不够用，届时只有两条路：

1. 安装「禁用 AVB 模块」（修改 `vbmeta_a`）
2. 用该机型的泄露/自编译 key 重新签整个 AVB 链（不现实）

目前 PKR110 不需要，实测已证明。
