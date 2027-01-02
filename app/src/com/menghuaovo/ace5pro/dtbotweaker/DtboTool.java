package com.menghuaovo.ace5pro.dtbotweaker;

import java.util.ArrayList;
import java.util.List;

/**
 * DTBO 解析 / 就地补丁 / vbmeta 重摆位
 *
 * 核心原则：只替换属性值里的整数，保持每个属性的字节长度完全不变，
 * 于是 FDT 结构块、字符串表、DTBO 头、条目表全部原封不动。
 *
 * vbmeta 重摆位：DTBO 数据之后必须留出 vbmeta，位置 = align_up(total, 4096)。
 * 若改动让 DTBO 变大并盖过原 vbmeta 位置，就必须把 vbmeta 搬过去并改 AVB footer，
 * 否则 bootloader 读不到 vbmeta 会卡开机（这正是「必须禁用 AVB 模块」的根因）。
 */
public final class DtboTool {

    public static final int DTBO_MAGIC = 0xD7B7AB1E;
    public static final int FDT_MAGIC  = 0xD00DFEED;
    public static final int PAGE       = 4096;

    public static final String PPS_PATH  = "fragment@79/__overlay__/oplus,pps_charge";
    public static final String UFCS_PATH = "fragment@75/__overlay__/oplus,ufcs_charge";
    public static final String CPA_PATH  = "fragment@75/__overlay__/oplus,cpa";
    public static final String SVC_PATH  = "fragment@74/__overlay__/sc8517-charger@69/svooc_charge_strategy";

    public static final String[] SEGS = {
            "range_min", "range_low", "range_mid_low", "range_mid", "range_mid_high", "range_high"
    };
    public static final String[] TEMP_PROPS = {
            "strategy_temp_normal_low", "strategy_temp_normal_high", "strategy_temp_little_cool_high"
    };

    // ---------------------------------------------------------------- 基础读写

    public static int rd32(byte[] b, int o) {
        return ((b[o] & 0xFF) << 24) | ((b[o + 1] & 0xFF) << 16)
                | ((b[o + 2] & 0xFF) << 8) | (b[o + 3] & 0xFF);
    }

    public static long rd64(byte[] b, int o) {
        long hi = rd32(b, o) & 0xFFFFFFFFL;
        long lo = rd32(b, o + 4) & 0xFFFFFFFFL;
        return (hi << 32) | lo;
    }

    public static void wr32(byte[] b, int o, int v) {
        b[o] = (byte) (v >>> 24);
        b[o + 1] = (byte) (v >>> 16);
        b[o + 2] = (byte) (v >>> 8);
        b[o + 3] = (byte) v;
    }

    public static void wr64(byte[] b, int o, long v) {
        wr32(b, o, (int) (v >>> 32));
        wr32(b, o + 4, (int) v);
    }

    static int alignUp(int x, int a) {
        return (int) (((long) x + a - 1) / a * a);
    }

    // ---------------------------------------------------------------- FDT 节点

    public static final class Prop {
        public String name;
        public byte[] data;
        public int absOff;      // 值在整幅镜像里的绝对偏移
        Prop(String n, byte[] d, int o) { name = n; data = d; absOff = o; }
    }

    public static final class Node {
        public String name;
        public final List<Prop> props = new ArrayList<>();
        public final List<Node> children = new ArrayList<>();
        Node(String n) { name = n; }
        public Node child(String n) {
            for (Node c : children) if (c.name.equals(n)) return c;
            return null;
        }
        public Prop prop(String n) {
            for (Prop p : props) if (p.name.equals(n)) return p;
            return null;
        }
    }

    /** 按 "a/b/c" 路径找节点 */
    public static Node nodeAt(Node root, String path) {
        Node n = root;
        for (String s : path.split("/")) {
            if (s.isEmpty()) continue;
            n = n.child(s);
            if (n == null) return null;
        }
        return n;
    }

    /**
     * 先按完整路径找；路径不匹配（例如 fragment 编号因系统版本变化而偏移）时，
     * 退回「按末级节点名全树搜索」。
     *
     * <p>实测 fragment 编号会随系统大版本漂移：
     * COS15 是 pps@85/ufcs@81/cpa@81/svc@80，COS16 和 COS17 是 79/75/75/74。
     * 写死路径会让 COS15 静默失效。
     *
     * <p>搜索时会跳过 {@code __local_fixups__}（DTC 生成的符号修正表，
     * 里面会有同名条目，不排除会被误判成"不唯一"）。
     * 只有全树唯一命中才采用，否则返回 null 由调用方安全跳过。
     */
    public static Node nodeAtOrSearch(Node root, String path) {
        Node n = nodeAt(root, path);
        if (n != null) return n;
        String[] seg = path.split("/");
        String target = seg[seg.length - 1];
        java.util.List<Node> hits = new ArrayList<>();
        collectByName(root, target, hits);
        return hits.size() == 1 ? hits.get(0) : null;
    }

    /** 按节点名全树搜索，跳过 __local_fixups__ 符号表 */
    private static void collectByName(Node nd, String target, java.util.List<Node> out) {
        if ("__local_fixups__".equals(nd.name)) return;
        if (target.equals(nd.name)) { out.add(nd); return; }
        for (Node c : nd.children) collectByName(c, target, out);
    }

    // ---------------------------------------------------------------- DTBO / FDT 解析

    public static final class Entry {
        public int size, off, id, rev;
        /** 原始 entsz 字节条目头（含 custom[0..3]），重建时只覆写 size/off */
        public byte[] raw;
    }

    public static final class Table {
        public int total, entsz, count;
        public int headerSize, entriesOff, pageSize, version;
        public Entry[] entries;
    }

    public static boolean looksLikeDtbo(byte[] b) {
        return b != null && b.length > 64 && rd32(b, 0) == DTBO_MAGIC;
    }

    public static Table parseTable(byte[] b) {
        if (b == null || b.length < 32) throw new RuntimeException("DTBO 镜像过小");
        Table t = new Table();
        t.total = rd32(b, 4);
        t.entsz = rd32(b, 12);
        if (t.entsz <= 0) t.entsz = 32;
        if (t.entsz < 16) throw new RuntimeException("dt_table_entry 过小: " + t.entsz);
        t.count = rd32(b, 16);
        if (t.count < 0) throw new RuntimeException("dt_table_entry 数量非法: " + t.count);
        t.headerSize = rd32(b, 8);
        if (t.headerSize <= 0) t.headerSize = 32;
        t.entriesOff = rd32(b, 20);
        if (t.entriesOff < 32) t.entriesOff = 32;
        long tableEnd = (long) t.entriesOff + (long) t.count * t.entsz;
        if (tableEnd > b.length) throw new RuntimeException("dt_table_entry 表越界");
        t.pageSize = rd32(b, 24);
        t.version = rd32(b, 28);
        t.entries = new Entry[t.count];
        for (int i = 0; i < t.count; i++) {
            int o = t.entriesOff + i * t.entsz;
            Entry e = new Entry();
            e.size = rd32(b, o);
            e.off = rd32(b, o + 4);
            e.id = rd32(b, o + 8);
            e.rev = rd32(b, o + 12);
            e.raw = new byte[t.entsz];
            System.arraycopy(b, o, e.raw, 0, t.entsz);
            t.entries[i] = e;
        }
        return t;
    }

    /** 解析一棵 FDT，保留每个属性值在镜像中的绝对偏移 */
    public static Node parseFdt(byte[] img, int base) {
        if (rd32(img, base) != FDT_MAGIC) throw new RuntimeException("DTB magic 不符 @" + base);
        int offStruct  = rd32(img, base + 8);
        int offStrings = rd32(img, base + 12);
        int sizeStr    = rd32(img, base + 32);
        int sizeStruct = rd32(img, base + 36);
        int strBase = base + offStrings;
        int r = offStruct, end = offStruct + sizeStruct;

        List<Node> stack = new ArrayList<>();
        Node root = null;
        while (r < end) {
            int t = rd32(img, base + r);
            if (t == 1) {                        // BEGIN_NODE
                int ns = base + r + 4;
                int e = ns;
                while (img[e] != 0) e++;
                String name = new String(img, ns, e - ns, java.nio.charset.StandardCharsets.UTF_8);
                Node nd = new Node(name);
                if (stack.isEmpty()) root = nd;
                else stack.get(stack.size() - 1).children.add(nd);
                stack.add(nd);
                r = alignUp(r + 4 + (e - ns) + 1, 4);
            } else if (t == 2) {                 // END_NODE
                if (!stack.isEmpty()) stack.remove(stack.size() - 1);
                r += 4;
            } else if (t == 3) {                 // PROP
                int pl = rd32(img, base + r + 4);
                int no = rd32(img, base + r + 8);
                if (!stack.isEmpty()) {
                    int se = strBase + no;
                    int ee = se;
                    while (img[ee] != 0) ee++;
                    String pn = new String(img, se, ee - se, java.nio.charset.StandardCharsets.UTF_8);
                    int voff = base + r + 12;
                    byte[] d = new byte[pl];
                    System.arraycopy(img, voff, d, 0, pl);
                    stack.get(stack.size() - 1).props.add(new Prop(pn, d, voff));
                }
                r = alignUp(r + 12 + pl, 4);
            } else if (t == 4) {                 // NOP
                r += 4;
            } else if (t == 9) {                 // END
                break;
            } else {
                throw new RuntimeException("FDT 令牌异常 0x" + Integer.toHexString(t) + " @" + r);
            }
        }
        if (root == null) throw new RuntimeException("FDT 空树");
        return root;
    }

    public static int[] u32s(byte[] d) {
        int n = d.length / 4;
        int[] a = new int[n];
        for (int i = 0; i < n; i++) a[i] = rd32(d, i * 4);
        return a;
    }

    public static byte[] packU32(int[] a) {
        byte[] b = new byte[a.length * 4];
        for (int i = 0; i < a.length; i++) wr32(b, i * 4, a[i]);
        return b;
    }

    public static final class Options {
        /** 策略档位：conservative / standard / aggressive / custom / keep */
        public String preset = "aggressive";
        public boolean pps5A   = true;      // 放开 PPS 到 5000mA
        public boolean ufcs7A  = true;      // 放开 UFCS 到 7000mA
        /** 自定义四段电流（仅 custom 用） */
        public int ppsA = 4500, ppsB = 3500, ppsC = 3000, ppsD = 2000;
        public int knee = 4470;             // 恒压转折点 mV
        public int term = 4500;             // 终止电压 mV
        /** SVC 自定义 */
        public boolean svcOn = false;
        public int svcA = 50, svcB = 38, svcC = 25;   // 单位 100mA
        /** 温控门槛偏移 -4..+4 ℃ */
        public int tempOffset = 0;
        /** 目标 DTB：{DTB0, DTB1} */
        public boolean dtb0 = true, dtb1 = true;
        /** 协议优先顺序，如 "4,1,2,3"；null 表示不动 */
        public String protocolOrder = null;
    }

    // ---------------------------------------------------------------- 充电策略（树操作版）

    private static int[] P(int vbat, int curr, boolean term) {
        return new int[]{11000, vbat, curr, term ? 1 : 0, 0};
    }

    private static List<int[]> rowSet(int knee, int[] list, int termV, int termCurr) {
        List<int[]> rows = new ArrayList<>();
        for (int c : list) rows.add(P(knee, c, false));
        rows.add(P(termV, termCurr, true));
        return rows;
    }

    /** 从起手电流按固定步长生成阶梯（用于自定义与 UFCS） */
    private static List<int[]> ladderOf(int start, int knee, int termV, int floor) {
        List<Integer> seq = new ArrayList<>();
        seq.add(start);
        int c = start;
        while (c > floor && seq.size() < 12) {
            c = c > 3000 ? c - 1000 : (c > 2000 ? c - 500 : 500);
            if (c < floor) c = floor;
            seq.add(c);
        }
        List<int[]> rows = new ArrayList<>();
        for (int i = 0; i < seq.size() - 1; i++) rows.add(P(knee, seq.get(i), false));
        rows.add(P(termV, seq.get(seq.size() - 1), true));
        return rows;
    }

    /** 去重并按严格递减排列（自定义 PPS 阶梯用） */
    private static int[] uniqueDesc(int[] vals) {
        java.util.TreeSet<Integer> set =
                new java.util.TreeSet<>(java.util.Collections.reverseOrder());
        for (int v : vals) set.add(v);
        int[] out = new int[set.size()];
        int i = 0;
        for (Integer v : set) out[i++] = v;
        return out;
    }

    // 三档预设的 PPS 阶梯（按 SOC 段给不同起手）
    private static List<int[]> presetRows(String preset, int segIdx, int knee, int term) {
        List<int[]> A4000 = rowSet(4470, new int[]{4000, 3500, 3000, 2000}, 4490, 1500);
        List<int[]> A4500 = rowSet(4490, new int[]{4500, 4000, 3000, 2000}, 4500, 1500);
        List<int[]> A5000 = rowSet(4490, new int[]{5000, 4000, 3000, 2000}, 4500, 1500);
        List<int[]> M3500 = rowSet(4470, new int[]{3500, 3000, 2500, 2000}, 4490, 1500);
        List<int[]> M3000 = rowSet(4470, new int[]{3000, 2500, 2000, 1500}, 4500, 1500);
        List<int[]> H2500 = new ArrayList<>();
        H2500.add(P(4400, 2500, false)); H2500.add(P(4440, 2000, false)); H2500.add(P(4500, 1500, true));
        List<int[]> H2000 = new ArrayList<>();
        H2000.add(P(4400, 2000, false)); H2000.add(P(4440, 1500, true));

        if ("conservative".equals(preset)) {
            switch (segIdx) {
                case 0: case 1: case 2: return A4000;
                case 3: return M3500;
                case 4: return M3000;
                default: return H2000;
            }
        }
        if ("standard".equals(preset)) {
            switch (segIdx) {
                case 0: case 1: case 2: case 3: return A4500;
                case 4: return M3000;
                default: return H2500;
            }
        }
        switch (segIdx) {
            case 0: case 1: case 2: case 3: return A5000;
            case 4: return M3000;
            default: return H2500;
        }
    }

    /** SVC（sc8517 超级闪充）阶梯：起手 A，按固定步长下探 */
    private static List<int[]> svcLadder(int startA) {
        List<Integer> seq = new ArrayList<>();
        seq.add(startA);
        int c = startA;
        while (c > 15 && seq.size() < 12) {
            c = c > 40 ? c - 5 : (c > 24 ? c - 3 : c - 2);
            if (c < 15) c = 15;
            seq.add(c);
        }
        List<int[]> rows = new ArrayList<>();
        for (int i = 0; i < seq.size(); i++) {
            boolean last = (i == seq.size() - 1);
            rows.add(new int[]{last ? 4570 : 4560, seq.get(i), last ? 1 : 0, 0, 0});
        }
        return rows;
    }

    /** 激进档 SVC（SuperVOOC / sc8517）阶梯，取自实测 46W 镜像 */
    private static final String[][] SVC_ROWS = {
        {"strategy_soc_50_to_75", "strategy_temp_normal_low",
         "4470,60,0,0,0,4470,55,0,0,0,4520,50,0,0,0,4520,45,0,0,0,4560,35,0,0,0,4560,30,0,0,0,4560,25,0,0,0,4560,20,0,0,0,4560,15,1,0,0"},
        {"strategy_soc_50_to_75", "strategy_temp_normal_high",
         "4470,55,0,0,0,4470,50,0,0,0,4520,45,0,0,0,4520,40,0,0,0,4560,31,0,0,0,4560,30,0,0,0,4560,25,0,0,0,4570,23,1,0,0"},
        {"strategy_soc_50_to_75", "strategy_temp_little_cool_high",
         "4280,48,0,0,0,4280,42,0,0,0,4510,36,0,0,0,4510,32,0,0,0,4560,25,0,0,0,4560,20,0,0,0,4560,15,0,0,0,4560,10,0,0,0,4570,9,1,0,0"},
        {"strategy_soc_75_to_85", "strategy_temp_normal_low",
         "4520,45,0,0,0,4560,38,0,0,0,4560,35,0,0,0,4560,28,0,0,0,4560,24,0,0,0,4560,20,0,0,0,4560,15,1,0,0"},
        {"strategy_soc_75_to_85", "strategy_temp_normal_high",
         "4520,42,0,0,0,4560,36,0,0,0,4560,32,0,0,0,4560,26,0,0,0,4570,23,1,0,0"},
        {"strategy_soc_75_to_85", "strategy_temp_little_cool_high",
         "4510,38,0,0,0,4560,30,0,0,0,4560,26,0,0,0,4560,20,0,0,0,4560,15,0,0,0,4560,10,0,0,0,4570,9,1,0,0"},
        {"strategy_soc_85_to_90", "strategy_temp_normal_low",
         "4560,25,0,0,0,4560,20,0,0,0,4570,14,1,0,0"},
        {"strategy_soc_85_to_90", "strategy_temp_normal_high",
         "4570,26,1,0,0"},
    };

    private static int[] csvToInts(String s) {
        String[] p = s.split(",");
        int[] a = new int[p.length];
        for (int i = 0; i < p.length; i++) a[i] = Integer.parseInt(p[i].trim());
        return a;
    }

    /**
     * 在一个 DTB 树上应用充电改动（直接改 Prop，之后由 packImage 重建）。
     * @return 改动条数
     */
    public static int applyCharge(Node root, Options opt, List<String> log) {
        // Java 侧最终强校验与钳位（前端传入值不可信）
        int ppsA = clamp(opt.ppsA, 1000, 5000);
        int ppsB = clamp(opt.ppsB, 1000, 5000);
        int ppsC = clamp(opt.ppsC, 1000, 5000);
        int ppsD = clamp(opt.ppsD, 1000, 5000);
        int knee = clamp(opt.knee, 4200, 4520);
        int term = clamp(opt.term, 4400, 4550);
        if (knee > term) knee = term;
        int tempOffset = clamp(opt.tempOffset, -4, 4);
        int svcA = clamp(opt.svcA, 5, 91);
        int svcB = clamp(opt.svcB, 5, 91);
        int svcC = clamp(opt.svcC, 5, 91);
        int[] proto = parseProtocolOrder(opt.protocolOrder);
        if (opt.protocolOrder != null && proto == null)
            throw new IllegalArgumentException("协议顺序必须为 1,2,3,4 的合法全排列");

        int n = 0;
        boolean keep = "keep".equals(opt.preset);
        boolean custom = "custom".equals(opt.preset);

        // ---- 协议表：PPS 声明功率 33W → 55W；可选重排顺序 ----
        Node cpa = nodeAtOrSearch(root, CPA_PATH);
        if (opt.pps5A) {
            Prop pl = cpa == null ? null : cpa.prop("oplus,protocol_list");
            if (pl != null && pl.data.length >= 8) {
                int[] v = u32s(pl.data);
                for (int i = 0; i + 1 < v.length; i += 2)
                    if (v[i] == 2 && v[i + 1] != 55) { v[i + 1] = 55; n++; }
                setU32(cpa, "oplus,protocol_list", v);
            }
        }
        // 协议顺序独立于 pps5A 开关，允许单独调整
        if (cpa != null && proto != null) {
            setU32(cpa, "oplus,default_protocol_list", proto);
            n++;
            if (log != null) log.add("协议顺序 " + proto[0] + "-" + proto[1] + "-" + proto[2] + "-" + proto[3]);
        }

        // ---- PPS 节点上限 ----
        Node pps = nodeAtOrSearch(root, PPS_PATH);
        if (pps != null && opt.pps5A) {
            if (setScalar(pps, "oplus,curr_max_ma", 5000)) n++;
            if (setScalar(pps, "oplus,pps_strategy_normal_current", 5000)) n++;
            if (setScalar(pps, "oplus,pps_over_high_or_low_current", 5000)) n++;
            if (setScalar(pps, "oplus,pps_ibat_over_third", 6400)) n++;
            if (setScalar(pps, "oplus,pps_ibat_over_oplus", 6400)) n++;
            Prop hc = pps.prop("oplus,pps_strategy_high_current");
            if (hc != null && hc.data.length == 24) {
                setU32(pps, "oplus,pps_strategy_high_current",
                        new int[]{5000, 4000, 3000, 5000, 5000, 4000});
                n++;
            }
        }

        // ---- PPS 第三方阶梯 ----
        if (pps != null && opt.pps5A && !keep) {
            Node tbl = pps.child("pps_charge_third_strategy");
            if (tbl != null) {
                for (int si = 0; si < SEGS.length; si++) {
                    Node nd = tbl.child("strategy_soc_" + SEGS[si]);
                    if (nd == null) continue;
                    List<int[]> rows;
                    if (custom) {
                        int[] cur = {ppsA, ppsB, ppsC, ppsD};
                        int start = (si <= 2) ? cur[0] : (si == 3 ? cur[1] : (si == 4 ? cur[2] : cur[3]));
                        int[] ladder = uniqueDesc(new int[]{start, Math.max(1500, start - 1000),
                                Math.max(1500, start - 2000), 1500});
                        rows = rowSet(knee, ladder, term,
                                Math.max(1000, start / 3));
                    } else {
                        rows = presetRows(opt.preset, si, knee, term);
                    }
                    for (String tp : TEMP_PROPS) {
                        Prop pr = nd.prop(tp);
                        if (pr == null) continue;
                        List<int[]> use = rows;
                        if ("strategy_temp_normal_high".equals(tp)) {
                            use = new ArrayList<>();
                            for (int[] r : rows) {
                                int[] c2 = r.clone();
                                c2[1] = (c2[3] == 1) ? Math.min(c2[1], 4475) : Math.min(c2[1], 4465);
                                use.add(c2);
                            }
                        }
                        byte[] nb = rowsToBytes(use);
                        if (!java.util.Arrays.equals(nb, pr.data)) { setProp(nd, tp, nb); n++; }
                    }
                }
            }
        }

        // ---- UFCS 上限 + 第三方阶梯 ----
        Node ufcs = nodeAtOrSearch(root, UFCS_PATH);
        if (ufcs != null && opt.ufcs7A) {
            if (setScalar(ufcs, "oplus,ufcs_ibat_over_third", 7500)) n++;
            if (!keep) {
                Node tbl = ufcs.child("ufcs_charge_third_strategy");
                if (tbl != null) {
                    for (int si = 0; si < SEGS.length; si++) {
                        Node nd = tbl.child("strategy_soc_" + SEGS[si]);
                        if (nd == null) continue;
                        List<int[]> rows = ladderOf(7000, 4490, 4500, 1500);
                        if (si >= 4) rows = ladderOf(si == 4 ? 3500 : 2000, 4490, 4500, 1000);
                        for (String tp : TEMP_PROPS) {
                            Prop pr = nd.prop(tp);
                            if (pr == null) continue;
                            List<int[]> use = rows;
                            if ("strategy_temp_normal_high".equals(tp)) {
                                use = new ArrayList<>();
                                for (int[] r : rows) {
                                    int[] c2 = r.clone();
                                    c2[1] = (c2[3] == 1) ? Math.min(c2[1], 4475) : Math.min(c2[1], 4465);
                                    use.add(c2);
                                }
                            }
                            byte[] nb = rowsToBytes(use);
                            if (!java.util.Arrays.equals(nb, pr.data)) { setProp(nd, tp, nb); n++; }
                        }
                    }
                }
            }
        }

        // ---- SVC（SuperVOOC）阶梯：激进档自动提速；custom+svcOn 时用自定义值覆盖 ----
        if (!keep && "aggressive".equals(opt.preset)) {
            Node svc = nodeAtOrSearch(root, SVC_PATH);
            if (svc != null) {
                for (String[] r : SVC_ROWS) {
                    Node nd = svc.child(r[0]);
                    if (nd == null) continue;
                    byte[] nb = packU32(csvToInts(r[2]));
                    Prop pr = nd.prop(r[1]);
                    if (pr == null || !java.util.Arrays.equals(nb, pr.data)) {
                        setProp(nd, r[1], nb);
                        n++;
                    }
                }
                if (log != null) log.add("SVC 阶梯提速");
            }
        }

        // ---- SVC 自定义（覆盖上面的预设）----
        if (opt.svcOn) {
            Node svc = nodeAtOrSearch(root, SVC_PATH);
            if (svc != null) {
                String[][] map = {
                        {"strategy_soc_50_to_75", String.valueOf(svcA)},
                        {"strategy_soc_75_to_85", String.valueOf(svcB)},
                        {"strategy_soc_85_to_90", String.valueOf(svcC)},
                };
                for (String[] m : map) {
                    Node nd = svc.child(m[0]);
                    if (nd == null) continue;
                    int a = Integer.parseInt(m[1]);
                    setProp(nd, "strategy_temp_normal_low", rowsToBytes(svcLadder(a)));
                    setProp(nd, "strategy_temp_normal_high",
                            rowsToBytes(svcLadder(Math.max(15, a - 3))));
                    setProp(nd, "strategy_temp_little_cool_high",
                            rowsToBytes(svcLadder(Math.max(15, a - 5))));
                    n += 3;
                }
            }
        }

        // ---- 温控门槛偏移 ----
        if (tempOffset != 0 && !keep) {
            n += shiftTemp(root, pps, tempOffset);
        }
        return n;
    }

    private static int clamp(int v, int min, int max) {
        return v < min ? min : (v > max ? max : v);
    }

    private static int[] parseProtocolOrder(String s) {
        if (s == null) return null;
        String[] parts = s.split(",");
        if (parts.length != 4) return null;
        int[] a = new int[4];
        boolean[] seen = new boolean[5];
        for (int i = 0; i < 4; i++) {
            int v;
            try { v = Integer.parseInt(parts[i].trim()); } catch (Exception e) { return null; }
            if (v < 1 || v > 4 || seen[v]) return null;
            seen[v] = true;
            a[i] = v;
        }
        return a;
    }

    private static int shiftTemp(Node root, Node pps, int offset) {
        int n = 0;
        int dd = offset * 10;
        n += shiftProp(pps, "oplus,pps_charge_strategy_temp", 1, dd);
        Node tbl = pps == null ? null : pps.child("pps_charge_third_strategy");
        if (tbl != null) n += shiftProp(tbl, "oplus,temp_range", 5, dd);
        Node svc = nodeAtOrSearch(root, SVC_PATH);
        if (svc != null) n += shiftProp(svc, "oplus,temp_range", 5, dd);
        return n;
    }

    private static int shiftProp(Node nd, String name, int fromIdx, int dd) {
        if (nd == null) return 0;
        Prop p = nd.prop(name);
        if (p == null) return 0;
        int[] a = u32s(p.data);
        if (a.length <= fromIdx) return 0;
        for (int k = fromIdx; k < a.length; k++) a[k] += dd;
        for (int k = fromIdx; k < a.length; k++)
            if (a[k] <= a[k - 1]) a[k] = a[k - 1] + 10;
        setU32(nd, name, a);
        return 1;
    }

    private static boolean setScalar(Node nd, String name, int val) {
        Prop p = nd.prop(name);
        if (p == null || p.data.length != 4) return false;
        if (rd32(p.data, 0) == val) return false;
        setU32(nd, name, new int[]{val});
        return true;
    }

    private static byte[] rowsToBytes(List<int[]> rows) {
        List<Integer> flat = new ArrayList<>();
        for (int[] r : rows) for (int v : r) flat.add(v);
        int[] a = new int[flat.size()];
        for (int i = 0; i < a.length; i++) a[i] = flat.get(i);
        return packU32(a);
    }

    // ---------------------------------------------------------------- vbmeta 重摆位

    public static final class AvbInfo {
        public int total, oldOff, newOff, vbsz;
        public boolean oldValid, moved;
        public String oldMagic;
    }

    private static boolean isAvb0(byte[] b, int o) {
        return b != null && o >= 0 && o + 4 <= b.length
                && b[o] == 'A' && b[o + 1] == 'V' && b[o + 2] == 'B' && b[o + 3] == '0';
    }

    private static boolean hasAvbFooter(byte[] b, int foot) {
        return b != null && foot >= 0 && foot + 4 <= b.length
                && b[foot] == 'A' && b[foot + 1] == 'V'
                && b[foot + 2] == 'B' && b[foot + 3] == 'f';
    }

    public static AvbInfo inspectAvb(byte[] img) {
        if (img == null || img.length < 64)
            throw new RuntimeException("镜像过小，缺少 AVB footer");
        int foot = img.length - 64;
        if (!hasAvbFooter(img, foot))
            throw new RuntimeException("AVB footer magic 不符 @" + foot);
        AvbInfo i = new AvbInfo();
        i.total  = rd32(img, 4);
        if (i.total <= 0 || i.total > foot)
            throw new RuntimeException("DTBO total 非法: " + i.total);
        long vbsz = rd64(img, foot + 28);
        long oldOff = rd64(img, foot + 20);
        if (vbsz < 4 || vbsz > Integer.MAX_VALUE)
            throw new RuntimeException("vbmeta_size 非法: " + vbsz);
        if (oldOff < 0 || oldOff > foot || vbsz > foot - oldOff)
            throw new RuntimeException("vbmeta 偏移/大小越界: off=" + oldOff + " size=" + vbsz);
        i.vbsz = (int) vbsz;
        i.oldOff = (int) oldOff;
        i.newOff = alignUp(i.total, PAGE);
        if ((long) i.newOff + i.vbsz > foot)
            throw new RuntimeException("vbmeta 重摆位空间不足：需要到 "
                    + ((long) i.newOff + i.vbsz) + "，footer 在 " + foot);
        i.oldMagic = String.format("%02X%02X%02X%02X",
                img[i.oldOff] & 0xFF, img[i.oldOff + 1] & 0xFF,
                img[i.oldOff + 2] & 0xFF, img[i.oldOff + 3] & 0xFF);
        i.oldValid = isAvb0(img, i.oldOff);
        i.moved = (i.newOff != i.oldOff);
        return i;
    }

    /**
     * 把 vbmeta 摆到 align_up(total,4096) 并同步 AVB footer。
     * srcVbMeta：当前镜像里 vbmeta 已被 DTBO 数据覆盖时，用来提供的同机型原版 vbmeta。
     */
    public static void fixAvb(byte[] img, byte[] srcVbMeta) {
        if (img == null || img.length < 64)
            throw new RuntimeException("镜像过小，缺少 AVB footer");
        int foot = img.length - 64;
        if (!hasAvbFooter(img, foot))
            throw new RuntimeException("AVB footer magic 不符 @" + foot);
        int total = rd32(img, 4);
        if (total <= 0 || total > foot)
            throw new RuntimeException("DTBO total 非法: " + total);
        long vbszL = rd64(img, foot + 28);
        long oldOffL = rd64(img, foot + 20);
        if (vbszL < 4 || vbszL > Integer.MAX_VALUE)
            throw new RuntimeException("vbmeta_size 非法: " + vbszL);
        if (oldOffL < 0 || oldOffL > foot || vbszL > foot - oldOffL)
            throw new RuntimeException("vbmeta 偏移/大小越界: off=" + oldOffL + " size=" + vbszL);
        int vbsz = (int) vbszL;
        int oldOff = (int) oldOffL;
        int newOff = alignUp(total, PAGE);
        if (newOff < 0 || (long) newOff + vbsz > foot)
            throw new RuntimeException("空间不足：vbmeta 需要到 "
                    + ((long) newOff + vbsz) + "，footer 在 " + foot);

        boolean okMagic = isAvb0(img, oldOff);

        byte[] vb;
        if (okMagic) {
            vb = new byte[vbsz];
            System.arraycopy(img, oldOff, vb, 0, vbsz);
        } else {
            if (srcVbMeta == null || srcVbMeta.length != vbsz || !isAvb0(srcVbMeta, 0))
                throw new RuntimeException("原 vbmeta 已被覆盖，且没有可用的同机型 vbmeta 源");
            vb = srcVbMeta;
        }

        // 只有旧位置落在 DTBO 数据区之外时才可以清零（否则那是 FDT 数据）
        if (oldOff != newOff && oldOff >= total) {
            java.util.Arrays.fill(img, oldOff, oldOff + vbsz, (byte) 0);
        }
        java.util.Arrays.fill(img, newOff, newOff + vbsz, (byte) 0);
        System.arraycopy(vb, 0, img, newOff, vbsz);

        // 更新 footer：original_image_size / vbmeta_offset
        wr64(img, foot + 12, total);
        wr64(img, foot + 20, newOff);
    }

    // ================================================================
    // FDT 序列化 + DTBO 重打包（改刷新率必须重建结构，不能就地补丁）
    // ================================================================

    private static void putU32(java.io.ByteArrayOutputStream o, int v) {
        o.write((v >>> 24) & 0xFF);
        o.write((v >>> 16) & 0xFF);
        o.write((v >>> 8) & 0xFF);
        o.write(v & 0xFF);
    }

    private static void pad4(java.io.ByteArrayOutputStream o) {
        while (o.size() % 4 != 0) o.write(0);
    }

    /** 把节点树序列化成 FDT blob */
    public static byte[] serializeFdt(Node root) {
        // 1) 收集属性名，构成字符串表（按首次出现顺序）
        final java.util.LinkedHashMap<String, Integer> offsets = new java.util.LinkedHashMap<>();
        java.io.ByteArrayOutputStream strBuf = new java.io.ByteArrayOutputStream();

        final java.io.ByteArrayOutputStream strAcc = strBuf;

        java.util.List<Node> order = new java.util.ArrayList<>();
        collectNodes(root, order);
        for (Node nd : order) {
            for (Prop p : nd.props) {
                if (!offsets.containsKey(p.name)) {
                    offsets.put(p.name, strAcc.size());
                    byte[] nb = p.name.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                    strAcc.write(nb, 0, nb.length);
                    strAcc.write(0);
                }
            }
        }

        // 2) 结构块
        java.io.ByteArrayOutputStream body = new java.io.ByteArrayOutputStream();
        emitNode(root, body, offsets);
        putU32(body, 9);   // END

        int szst = body.size();
        int szs = strBuf.size();
        int total = alignUp(56 + szst + szs, 8);

        byte[] out = new byte[total];
        wr32(out, 0, FDT_MAGIC);
        wr32(out, 4, total);
        wr32(out, 8, 56);          // off_struct
        wr32(out, 12, 56 + szst);  // off_strings
        wr32(out, 16, 40);         // off_rsvmap
        wr32(out, 20, 17);         // version
        wr32(out, 24, 16);         // last_comp_version
        wr32(out, 28, 0);          // boot_cpuid
        wr32(out, 32, szs);
        wr32(out, 36, szst);
        byte[] bb = body.toByteArray();
        byte[] sb = strBuf.toByteArray();
        System.arraycopy(bb, 0, out, 56, bb.length);
        System.arraycopy(sb, 0, out, 56 + szst, sb.length);
        return out;
    }

    private static void collectNodes(Node nd, java.util.List<Node> out) {
        out.add(nd);
        for (Node c : nd.children) collectNodes(c, out);
    }

    private static void emitNode(Node nd, java.io.ByteArrayOutputStream o,
                                 java.util.Map<String, Integer> offsets) {
        putU32(o, 1);                                  // BEGIN_NODE
        byte[] nb = nd.name.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        o.write(nb, 0, nb.length);
        o.write(0);
        pad4(o);
        for (Prop p : nd.props) {
            putU32(o, 3);                              // PROP
            putU32(o, p.data.length);
            putU32(o, offsets.get(p.name));
            o.write(p.data, 0, p.data.length);
            pad4(o);
        }
        for (Node c : nd.children) emitNode(c, o, offsets);
        putU32(o, 2);                                  // END_NODE
    }

    /** 用重建后的树重新打包整个 DTBO（保留 vbmeta 与 AVB footer 区域不动） */
    public static byte[] packImage(byte[] img, Node[] trees, Table t) {
        byte[][] dtbs = new byte[trees.length][];
        for (int i = 0; i < trees.length; i++) dtbs[i] = serializeFdt(trees[i]);

        int entsz = t.entsz > 0 ? t.entsz : 32;
        if (entsz < 16) throw new RuntimeException("dt_table_entry 过小: " + entsz);
        int entriesOff = t.entriesOff >= 32 ? t.entriesOff : 32;
        int n = dtbs.length;
        int p = entriesOff + n * entsz;
        int[] offs = new int[n];
        for (int i = 0; i < n; i++) {
            p = alignUp(p, 8);
            offs[i] = p;
            p += dtbs[i].length;
        }

        if (p > img.length - 64)
            throw new RuntimeException("重建后超出镜像容量（" + p + " > " + (img.length - 64) + "）");

        byte[] out = img.clone();
        int clearTo = Math.min(img.length - 64, Math.max(t.total, p));
        java.util.Arrays.fill(out, 0, clearTo, (byte) 0);

        wr32(out, 0, DTBO_MAGIC);
        wr32(out, 4, p);
        wr32(out, 8, t.headerSize >= 32 ? t.headerSize : 32);
        wr32(out, 12, entsz);
        wr32(out, 16, n);
        wr32(out, 20, entriesOff);
        wr32(out, 24, t.pageSize != 0 ? t.pageSize : 4096);
        wr32(out, 28, t.version);
        for (int i = 0; i < n; i++) {
            int o = entriesOff + i * entsz;
            if (i < t.entries.length && t.entries[i].raw != null
                    && t.entries[i].raw.length == entsz) {
                // 完整保留原始条目头（id / rev / custom[0..3]）
                System.arraycopy(t.entries[i].raw, 0, out, o, entsz);
            } else if (i < t.entries.length) {
                wr32(out, o + 8, t.entries[i].id);
                wr32(out, o + 12, t.entries[i].rev);
            }
            wr32(out, o, dtbs[i].length);
            wr32(out, o + 4, offs[i]);
            System.arraycopy(dtbs[i], 0, out, offs[i], dtbs[i].length);
        }
        return out;
    }

    // ---------------------------------------------------------------- 刷新率超频

    /** 时钟率换算：hz * 25300000 / 3，整数除法截断（与官方样本逐项一致） */
    public static int clockrateOf(int hz) {
        return (int) (hz * 25300000L / 3L);
    }

    private static final byte[] PHY_TIMINGS = {
            0x00, 0x23, 0x09, 0x09, 0x1a, 0x24, 0x09, 0x09, 0x09, 0x02, 0x04, 0x00, 0x1d, 0x0e
    };

    /** 动态找面板 timing 父节点（不同系统版本 fragment 号会变） */
    public static Node findTimings(Node root) {
        java.util.List<Node> all = new java.util.ArrayList<>();
        collectNodes(root, all);
        for (Node nd : all) {
            if (!"qcom,mdss-dsi-display-timings".equals(nd.name)) continue;
            for (Node c : nd.children) {
                if (c.name.endsWith("_120")) return nd;
            }
        }
        return null;
    }

    /** 写入/覆盖属性 */
    public static Prop setProp(Node nd, String name, byte[] data) {
        Prop p = nd.prop(name);
        if (p != null) { p.data = data; return p; }
        p = new Prop(name, data, 0);
        nd.props.add(p);
        return p;
    }

    public static void setU32(Node nd, String name, int[] arr) {
        setProp(nd, name, packU32(arr));
    }

    /**
     * ADFR 切档索引命令。
     * 原厂 120 档只有 high-precision 0..2 / min-fps 0..1，
     * 要支持 8 个档位必须补齐 3..7 / 2..7，否则系统切不到高索引档位
     * （表现为新加的档位不生效）。
     *
     * 注意：这些是 DSI 原始帧（53/57 字节），不是 u32 数组，
     * 必须按字节写入，用 packU32 会截掉尾部并按 4 字节对齐。
     */
    private static final byte[] ADFR_HP_CMD = hexToBytes(
            "39000040000004ff5aa52d39000040000018ef000000000000000000000000000000090000000202000039000000000004ff5aa500");
    private static final byte[] ADFR_MIN_CMD = hexToBytes(
            "39000040000004ff5aa52d39000040000004ec01ae0039000040000011ef0000000000000000000000000000000039000000000004ff5aa500");
    private static final byte[] ADFR_CMD_STATE = hexToBytes("6473695f68735f6d6f646500");

    private static byte[] hexToBytes(String s) {
        int n = s.length() / 2;
        byte[] b = new byte[n];
        for (int i = 0; i < n; i++)
            b[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
        return b;
    }

    private static byte[] clonePropData(Node nd, String name, byte[] fallback) {
        Prop p = nd.prop(name);
        return (p != null && p.data != null && p.data.length > 0)
                ? p.data.clone()
                : (fallback == null ? null : fallback.clone());
    }

    /**
     * 把节点的 ADFR 切档命令补齐到 count 档，并修正 min-fps 映射错位与高频底边绿条：
     * 1) high-precision 3..last 同步补齐 adfr / hpwm / bigdc 三路命令；
     * 2) adfrMin8 仅末位 (minCount - 1) 为 30Hz，中间项 1..(minCount - 2) 均为高刷档，
     *    旧逻辑保留原厂 index=1 的 30Hz 命令（hpwm P2D:83=03 00 / bigdc P2D:84=03 00），
     *    会导致锁屏触发 index=1 时在超频时钟下驻留 3 帧产生底边绿条；
     * 3) >120Hz 超频节点将全部 min-fps 1..last 钳位至 index=0 零插帧命令（83/84=00 00），
     *    <=120Hz 原厂节点将原 30Hz 命令准确迁移到末位 (minCount - 1)。
     */
    private static void ensureAdfrCommands(Node nd, int count, int minCount, boolean isOcNode) {
        int last = Math.max(0, count - 1);
        byte[] hpwmHp0 = clonePropData(nd, "qcom,mdss-dsi-hpwm-adfr-high-precision-fps-0-command", null);
        byte[] bigdcHp0 = clonePropData(nd, "qcom,mdss-dsi-bigdc-adfr-high-precision-fps-0-command", null);

        for (int i = 3; i <= last; i++) {
            setProp(nd, "qcom,mdss-dsi-adfr-high-precision-fps-" + i + "-command", ADFR_HP_CMD.clone());
            setProp(nd, "qcom,mdss-dsi-adfr-high-precision-fps-" + i + "-command-state", ADFR_CMD_STATE.clone());
            if (hpwmHp0 != null) {
                setProp(nd, "qcom,mdss-dsi-hpwm-adfr-high-precision-fps-" + i + "-command", hpwmHp0.clone());
                setProp(nd, "qcom,mdss-dsi-hpwm-adfr-high-precision-fps-" + i + "-command-state", ADFR_CMD_STATE.clone());
            }
            if (bigdcHp0 != null) {
                setProp(nd, "qcom,mdss-dsi-bigdc-adfr-high-precision-fps-" + i + "-command", bigdcHp0.clone());
                setProp(nd, "qcom,mdss-dsi-bigdc-adfr-high-precision-fps-" + i + "-command-state", ADFR_CMD_STATE.clone());
            }
        }

        int oldMin30Idx = 1;
        Prop oldMinTbl = nd.prop("oplus,adfr-min-fps-mapping-table");
        if (oldMinTbl != null && oldMinTbl.data != null && oldMinTbl.data.length >= 8) {
            int oldLen = oldMinTbl.data.length / 4;
            for (int k = 0; k < oldLen; k++) {
                if (rd32(oldMinTbl.data, k * 4) == 30) { oldMin30Idx = k; break; }
            }
        }

        byte[] adfrMin0 = clonePropData(nd, "qcom,mdss-dsi-adfr-min-fps-0-command", ADFR_MIN_CMD);
        byte[] hpwmMin0 = clonePropData(nd, "qcom,mdss-dsi-hpwm-adfr-min-fps-0-command", null);
        byte[] bigdcMin0 = clonePropData(nd, "qcom,mdss-dsi-bigdc-adfr-min-fps-0-command", null);

        byte[] adfrMin30 = clonePropData(nd, "qcom,mdss-dsi-adfr-min-fps-" + oldMin30Idx + "-command", adfrMin0);
        byte[] hpwmMin30 = clonePropData(nd, "qcom,mdss-dsi-hpwm-adfr-min-fps-" + oldMin30Idx + "-command", hpwmMin0);
        byte[] bigdcMin30 = clonePropData(nd, "qcom,mdss-dsi-bigdc-adfr-min-fps-" + oldMin30Idx + "-command", bigdcMin0);

        int min30Idx = Math.max(0, minCount - 1);
        int lastMin = Math.max(last, min30Idx);
        for (int i = 1; i <= lastMin; i++) {
            boolean use30 = (!isOcNode) && (min30Idx >= 1) && (i == min30Idx);
            byte[] aCmd = use30 ? adfrMin30 : adfrMin0;
            byte[] hCmd = use30 ? hpwmMin30 : hpwmMin0;
            byte[] bCmd = use30 ? bigdcMin30 : bigdcMin0;
            if (aCmd != null) {
                setProp(nd, "qcom,mdss-dsi-adfr-min-fps-" + i + "-command", aCmd.clone());
                setProp(nd, "qcom,mdss-dsi-adfr-min-fps-" + i + "-command-state", ADFR_CMD_STATE.clone());
            }
            if (hCmd != null) {
                setProp(nd, "qcom,mdss-dsi-hpwm-adfr-min-fps-" + i + "-command", hCmd.clone());
                setProp(nd, "qcom,mdss-dsi-hpwm-adfr-min-fps-" + i + "-command-state", ADFR_CMD_STATE.clone());
            }
            if (bCmd != null) {
                setProp(nd, "qcom,mdss-dsi-bigdc-adfr-min-fps-" + i + "-command", bCmd.clone());
                setProp(nd, "qcom,mdss-dsi-bigdc-adfr-min-fps-" + i + "-command-state", ADFR_CMD_STATE.clone());
            }
        }
    }

    /** 从 timing 节点名里取出刷新率，如 timing@oplus_fhd_144 → 144 */
    public static int hzFromNodeName(String name) {
        int i = name.lastIndexOf('_');
        if (i < 0 || i + 1 >= name.length()) return 0;
        String tail = name.substring(i + 1);
        try {
            int v = Integer.parseInt(tail);
            return (v >= 20 && v <= 300) ? v : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** 列出镜像里现有的刷新率档位（优先读节点 framerate 属性，回退节点名，升序去重） */
    public static java.util.List<Integer> listRefreshRates(Node root) {
        java.util.List<Integer> out = new ArrayList<>();
        Node tim = findTimings(root);
        if (tim == null) return out;
        for (Node c : tim.children) {
            int hz = framerateOf(c);
            if (hz <= 0) hz = hzFromNodeName(c.name);
            if (hz > 0 && !out.contains(hz)) out.add(hz);
        }
        java.util.Collections.sort(out);
        return out;
    }

    /** 识别当前镜像里的超频方案类型：ad296 / standard / stock */
    public static String detectOcScheme(Node root) {
        Node tim = findTimings(root);
        if (tim == null) return "stock";
        boolean hasStandardOc = false;
        for (Node c : tim.children) {
            if (c.prop("menghua-ad296-oc") != null || c.prop("fy-oc-mark") != null
                    || c.name.startsWith("timing@mht_ad296_") || c.name.startsWith("timing@fy_oc_")) {
                return "ad296";
            }
            int hz = framerateOf(c);
            if (hz > 120 && c.name.startsWith("timing@oplus_fhd_")) {
                hasStandardOc = true;
            }
        }
        return hasStandardOc ? "standard" : "stock";
    }

    public static final class OcResult {
        public int added, updated, skipped, deduped;
        public String timingsNode;
        public String templateNode;
        public java.util.List<String> warnings = new java.util.ArrayList<>();
    }

    /**
     * 添加/更新刷新率档位。
     * @param hzList 目标刷新率（升序或降序均可），如 {144,135,130,125,123}
     */
    public static OcResult addRefreshRates(Node root, int[] hzList) {
        OcResult r = new OcResult();
        Node tim = findTimings(root);
        if (tim == null) {
            r.warnings.add("找不到 qcom,mdss-dsi-display-timings 节点");
            return r;
        }
        r.timingsNode = tim.name;

        // 模板：必须是 oplus_fhd_120
        // 原厂还有 sdc_fhd_120，但它 h-sync-skew=0 且没有 ADFR 表，
        // 拿它当模板会让新档位继承错误参数（表现为新档位不生效）。
        Node tpl = tim.child("timing@oplus_fhd_120");
        if (tpl == null) {
            for (Node c : tim.children)
                if (c.name.endsWith("_120") && c.name.contains("oplus")) { tpl = c; break; }
        }
        if (tpl == null) {
            for (Node c : tim.children) if (c.name.endsWith("_120")) { tpl = c; break; }
            if (tpl != null) r.warnings.add("未找到 oplus_fhd_120，退用 " + tpl.name);
        }
        if (tpl == null) {
            r.warnings.add("缺少 120 档模板节点");
            return r;
        }
        r.templateNode = tpl.name;

        // ---- 1. 收集已存在的刷新率（跨所有 timing 节点，含 sdc 系）----
        java.util.TreeSet<Integer> existing = new java.util.TreeSet<>();
        for (Node c : tim.children) {
            int hz = framerateOf(c);
            if (hz > 0) existing.add(hz);
        }

        // ---- 2. 过滤：已存在的档位直接跳过，不重复建节点 ----
        java.util.List<Integer> toCreate = new ArrayList<>();
        for (int hz : hzList) {
            if (hz < 30 || hz > 200) { r.warnings.add("跳过非法档位 " + hz); continue; }
            if (existing.contains(hz)) {
                r.warnings.add("跳过 " + hz + "Hz（已存在）");
                r.skipped++;
                continue;
            }
            if (!toCreate.contains(hz)) toCreate.add(hz);
        }
        if (toCreate.isEmpty()) {
            r.warnings.add("没有需要新增的档位");
            return r;
        }

        // ---- 3. 建节点（属性从模板复制），并立即写入 framerate/clockrate/phy ----
        // 必须先写好 framerate，后面按实际节点收集 ADFR 表时才能读到新档位
        for (int hz : toCreate) {
            Node nd = new Node("timing@oplus_fhd_" + hz);
            for (Prop p : tpl.props) {
                nd.props.add(new Prop(p.name, p.data.clone(), 0));
            }
            tim.children.add(nd);
            setU32(nd, "qcom,mdss-dsi-panel-framerate", new int[]{hz});
            setU32(nd, "qcom,mdss-dsi-panel-clockrate", new int[]{clockrateOf(hz)});
            setProp(nd, "qcom,mdss-dsi-panel-phy-timings", PHY_TIMINGS.clone());
            r.added++;
        }

        // ---- 4. 先消除重复 framerate ----
        // 原厂同时有 timing@sdc_fhd_120 和 timing@oplus_fhd_120，两者 framerate 都是 120，
        // 系统会识别成两个 120 档。这里同 framerate 时保留 oplus 系（带 ADFR 表），
        // 删掉 sdc 系里重复的那个；90/60 不受影响（oplus 系没有这两个节点）。
        java.util.Set<Integer> oplusHz = new java.util.HashSet<>();
        for (Node c : tim.children)
            if (c.name.contains("oplus")) {
                int hz = framerateOf(c);
                if (hz > 0) oplusHz.add(hz);
            }
        java.util.List<Node> dedup = new ArrayList<>();
        for (Node c : tim.children) {
            int hz = framerateOf(c);
            if (c.name.contains("sdc") && hz > 0 && oplusHz.contains(hz)) {
                r.warnings.add("删除重复档位 " + c.name + "（" + hz + "Hz 已由 oplus 系提供）");
                r.deduped++;
                continue;
            }
            dedup.add(c);
        }
        tim.children.clear();
        tim.children.addAll(dedup);

        // ---- 5. ADFR 表按最终实际存在的档位只生成一次，保证表里每一项都有对应节点 ----
        java.util.TreeSet<Integer> tblSet =
                new java.util.TreeSet<>(java.util.Collections.reverseOrder());
        for (Node c : tim.children) {
            int hz = framerateOf(c);
            if (hz > 0) tblSet.add(hz);
        }
        java.util.List<Integer> adfrList = new ArrayList<>(tblSet);
        if (adfrList.size() > 8) adfrList = adfrList.subList(0, 8);
        int n = adfrList.size();
        int[] adfr8 = new int[n];
        for (int i = 0; i < n; i++) adfr8[i] = adfrList.get(i);
        // min-fps 表：osync 表去掉最后两项、末位放 30，长度 = n-1
        int mn = Math.max(1, n - 1);
        int[] adfrMin8 = new int[mn];
        for (int i = 0; i < mn - 1 && i < n; i++) adfrMin8[i] = adfr8[i];
        adfrMin8[mn - 1] = 30;
        for (Node c : tim.children) {
            if (!c.name.startsWith("timing@oplus_fhd_")) continue;
            ensureAdfrCommands(c, n, mn, framerateOf(c) > 120);
            setU32(c, "oplus,adfr-osync-hw-stabilize-frame-config-table", adfr8);
            setU32(c, "oplus,adfr-high-precision-fps-mapping-table", adfr8);
            setU32(c, "oplus,adfr-min-fps-mapping-table", adfrMin8);
        }

        // ---- 7. 重排：新档位降序在前，原厂节点在后 ----
        java.util.List<Node> front = new ArrayList<>();
        java.util.List<Node> rest = new ArrayList<>();
        Integer[] sorted = new Integer[toCreate.size()];
        for (int i = 0; i < toCreate.size(); i++) sorted[i] = toCreate.get(i);
        java.util.Arrays.sort(sorted, java.util.Collections.reverseOrder());
        for (Integer v : sorted) {
            Node nd = tim.child("timing@oplus_fhd_" + v);
            if (nd != null && !front.contains(nd)) front.add(nd);
        }
        for (Node c : tim.children) if (!front.contains(c)) rest.add(c);
        tim.children.clear();
        tim.children.addAll(front);
        tim.children.addAll(rest);
        return r;
    }

    /** 读节点的 framerate */
    private static int framerateOf(Node nd) {
        Prop p = nd.prop("qcom,mdss-dsi-panel-framerate");
        return (p == null || p.data.length < 4) ? 0 : rd32(p.data, 0);
    }

    // ================================================================
    // 超限模式（AD296 真物理 144–218/223Hz 超频引擎）
    // - 首槽锁定原厂 timing@sdc_fhd_120（100% 杜绝开机动画冷启动花屏）
    // - 60/90Hz 直通原厂原生 timing@sdc_fhd_60/90（零花屏，且满足 Scene 显隐条件）
    // - >170Hz 自动补齐 165/170Hz 物理 MIPI 时钟 FLL 锁相桥接档
    // - SM8750 D-PHY v4 20-bit 定点实时计算 14B PHY 时序
    // - 双槽同步写入 P1F:A4[0..1] / P1F:A5[0..1] 并覆盖全部 PWM Mode 1/2 切频替换命令集
    // - 清零 18 组 adfr/hpwm/bigdc min-fps P2D:83/84 消除高频底边横亮线
    // - 硬锁安全分频下限 A4 >= 0x4D，封死 <=0x4C 像素电容欠放延迟残影区
    // ================================================================

    private static final byte[] AD296_HEAD_SIG  = hexToBytes("39000040000004ff5aa51f");
    private static final byte[] AD296_TAIL_SIG  = hexToBytes("39000000000004ff5aa500");
    private static final byte[] AD296_TAIL_BATCHED_SIG = hexToBytes("39000040000004ff5aa500");
    private static final byte[] LP_STATE_BYTES  = "dsi_lp_mode\0".getBytes(java.nio.charset.StandardCharsets.UTF_8);
    private static final byte[] AD296_MARK_VAL  = "menghua-dtbo-ad296-v2\0".getBytes(java.nio.charset.StandardCharsets.UTF_8);

    /** 扫描 DSI 命令字节流定位末尾 0x29 (Display On) 数据包的起始偏移（兼容 ColorOS 15–17 任意 wait/short-write 编码） */
    private static int findDisplayOnTailOffset(byte[] cmd) {
        if (cmd == null || cmd.length < 8) return -1;
        int pos = 0;
        int lastPktOff = -1;
        int lastPktCmd = -1;
        while (pos + 7 <= cmd.length) {
            int plen = ((cmd[pos + 5] & 0xFF) << 8) | (cmd[pos + 6] & 0xFF);
            if (plen <= 0 || pos + 7 + plen > cmd.length) return -1;
            lastPktOff = pos;
            lastPktCmd = cmd[pos + 7] & 0xFF;
            pos += 7 + plen;
        }
        return (pos == cmd.length && lastPktCmd == 0x29) ? lastPktOff : -1;
    }

    private static final String[] LP_ENTER_CMD_PROPS = {
            "qcom,mdss-dsi-lp1-command",
            "qcom,mdss-dsi-lp2-command"
    };

    private static final String[] PWM_REPLACE_CMD_PROPS = {
            "qcom,mdss-dsi-nolp-hpwm-command",
            "qcom,mdss-dsi-ultra-low-power-aod-off-command",
            "qcom,mdss-dsi-aod-off-pwm-mode1-command",
            "qcom,mdss-dsi-aod-off-pwm-mode2-command",
            "qcom,mdss-dsi-aod-off-compensation-command",
            "qcom,mdss-dsi-aod-off-compensation-onepulse-command",
            "qcom,mdss-dsi-pwm-timing-switch-l1-command",
            "qcom,mdss-dsi-pwm-timing-switch-l2-command",
            "qcom,mdss-dsi-pwm-timing-switch-l3-command",
            "qcom,mdss-dsi-timming-switch-pwm-mode1-command",
            "qcom,mdss-dsi-timming-switch-pwm-mode2-command"
    };

    /** 64 位四舍五入线性时钟，锚定原厂 120Hz = 1,012,000,000 Hz */
    public static int clockrateOfAd296(int hz) {
        return (int) ((hz * 25300000L + 1L) / 3L);
    }

    private static long divRoundUp64(long n, long d) {
        return (n + d - 1L) / d;
    }

    private static long roundup64(long x, long y) {
        if (x <= 0L) return 0L;
        return ((x + y - 1L) / y) * y;
    }

    private static long rounddown64(long x, long y) {
        if (x <= 0L) return 0L;
        return (x / y) * y;
    }

    private static long calClkPulse(long inp1, long inp2, long bitclkMbps) {
        long mult = 1L << 20;
        long clkMultiple = (inp1 * mult * 1000L) / bitclkMbps;
        long frac = clkMultiple % mult;
        long temp = (inp2 * mult) + (clkMultiple + frac);
        return temp / mult;
    }

    /** SM8750 D-PHY v4 (AA590 面板实测标定参数集) 14 字节物理层时序定点计算器 */
    public static byte[] calcAa590DphyTimings(long clkHz) {
        if (clkHz < 100000000L || clkHz > 5000000000L)
            throw new IllegalArgumentException("DSI bitclk 超出 D-PHY v4 计算范围: " + clkHz);

        long mult = 1L << 20;
        long tlpx = 1000L;
        long treot = 20L;
        long bitclkMbps = divRoundUp64(clkHz, 1000000L);

        // AA590 vendor-calibrated buffer profile (14/14 byte-exact across 144..224Hz)
        long clkPrepBuf = 50L;
        long clkZeroBuf = 3L;
        long clkTrailBuf = 30L;
        long hsPrepBuf = 50L;
        long hsZeroBuf = 11L;
        long hsTrailBuf = 30L;
        long hsExitBuf = 6L;
        long clkPreBufX100 = 2L;
        long clkPostBuf = 1L;

        // 1. clk_prepare
        long recMin = divRoundUp64(38L * bitclkMbps, 8L * tlpx);
        long recMax = (95L * bitclkMbps) / (8L * tlpx);
        long dividend = (recMax - recMin) * clkPrepBuf * mult;
        long temp = roundup64(dividend / 100L, mult) + recMin * mult;
        long clkPrepare = temp / mult;

        long tempMultiple = 8L * clkPrepare * tlpx * mult;
        long intermediate = tempMultiple / bitclkMbps;
        long frac = tempMultiple % bitclkMbps;

        // 2. clk_zero
        long mipiMin = (300L * mult) - (intermediate + frac);
        long recTemp1 = (mipiMin * bitclkMbps) / tlpx;
        long recTemp3 = roundup64(recTemp1 / 8L, mult);
        recMin = (recTemp3 / mult) - 1L;
        recMax = (recMin > 255L) ? 511L : 255L;
        long clkZero = divRoundUp64((recMax - recMin) * clkZeroBuf + recMin * 100L, 100L);

        // 3. clk_trail
        tempMultiple = (12L * mult * tlpx) / bitclkMbps;
        frac = tempMultiple % mult;
        recTemp1 = (105L * mult) + (tempMultiple + frac);
        long teotClkLane = recTemp1 / mult;
        long mipiMax = recTemp1 - (treot * mult);

        tempMultiple = (60L * mult * bitclkMbps) / tlpx;
        recTemp3 = roundup64(tempMultiple / 8L, mult);
        recMin = (recTemp3 / mult) - 1L;

        recTemp1 = (mipiMax * bitclkMbps) / tlpx;
        recMax = ((recTemp1 / 8L) / mult) - 1L;
        long clkTrail = divRoundUp64((recMax - recMin) * clkTrailBuf + recMin * 100L, 100L);

        // 4. hs_prepare
        long lowClkMul = (bitclkMbps <= 120L) ? 2L : 0L;
        tempMultiple = (4L * mult * tlpx) / bitclkMbps;
        frac = tempMultiple % mult;
        mipiMin = (40L * mult) + (tempMultiple + frac);

        tempMultiple = (6L * mult * tlpx) / bitclkMbps;
        mipiMax = (85L * mult) + tempMultiple;

        tempMultiple = (mipiMin * bitclkMbps) / tlpx - lowClkMul * mult;
        frac = tempMultiple % mult;
        recTemp1 = roundup64((tempMultiple + frac) / 8L, mult);

        tempMultiple = (mipiMax * bitclkMbps) / tlpx - lowClkMul * mult;
        long recTemp2 = rounddown64(tempMultiple / 8L, mult);

        dividend = (recTemp2 - recTemp1) * hsPrepBuf;
        temp = roundup64(dividend / 100L, mult);
        long hsPrepare = (temp + recTemp1) / mult;
        tempMultiple = (8L * (temp + recTemp1) * tlpx) / bitclkMbps;

        // 5. hs_zero
        mipiMin = (10L * tlpx * mult) / bitclkMbps;
        recTemp1 = (145L * mult) + mipiMin - tempMultiple;
        recTemp1 = (recTemp1 * bitclkMbps) / tlpx;
        recTemp2 = roundup64(recTemp1 / 8L, mult);
        recMin = (recTemp2 - mult) / mult;
        recMax = (recMin > 255L) ? 511L : 255L;
        long hsZero = divRoundUp64((recMax - recMin) * hsZeroBuf + recMin * 100L, 100L);

        // 6. hs_trail
        long hsTrailMin = 60L + (tlpx * 4L) / bitclkMbps;
        long hsTrailMax = teotClkLane - treot;
        recMin = divRoundUp64(hsTrailMin * bitclkMbps, 8L * tlpx) - 1L;
        recMax = (hsTrailMax * bitclkMbps) / (8L * tlpx) - 1L;
        long hsTrail = divRoundUp64((recMax - recMin) * hsTrailBuf, 100L) + recMin;

        // 7. hs_rqst (50ns + 16*UI)
        long hsRqst = divRoundUp64(50L * bitclkMbps + 16L * tlpx, 8L * tlpx);

        // 8. hs_exit
        recMin = divRoundUp64(100L * bitclkMbps, 8L * tlpx) - 1L;
        long hsExit = divRoundUp64((255L - recMin) * hsExitBuf + recMin * 100L, 100L);

        // 9. clk_post
        long postMin = calClkPulse(52L, 60L, bitclkMbps);
        long recCal1 = calClkPulse(16L, 0L, bitclkMbps);
        long recCal2 = calClkPulse((hsTrail + 1L) * 8L, 0L, bitclkMbps) + postMin;
        recMin = recCal2 / recCal1 - 1L;
        long clkPost = divRoundUp64((255L - recMin) * clkPostBuf + recMin * 100L, 100L);

        // 10. clk_pre (denominator 10000, +106ns)
        long cp = calClkPulse(clkPrepare * 8L, 0L, bitclkMbps);
        long cz = calClkPulse((clkZero + 1L) * 8L, 0L, bitclkMbps);
        long c16 = calClkPulse(16L, 0L, bitclkMbps);
        recMin = (106L + cp + cz) / c16 - 1L;
        long clkPre = divRoundUp64((255L - recMin) * clkPreBufX100 + recMin * 10000L, 10000L);

        long[] vals = {
                0x00L, clkZero, clkPrepare, clkTrail, hsExit, hsZero, hsPrepare,
                hsTrail, hsRqst, 0x02L, 0x04L, 0x00L, clkPre, clkPost
        };
        byte[] out = new byte[14];
        for (int i = 0; i < 14; i++) {
            if (vals[i] < 0L || vals[i] > 255L)
                throw new IllegalArgumentException("D-PHY byte[" + i + "] 溢出: " + vals[i]);
            out[i] = (byte) vals[i];
        }
        return out;
    }

    private static byte[] dsiLongPkt(byte[] payload, boolean batch) {
        byte[] b = new byte[7 + payload.length];
        b[0] = 0x39;
        b[1] = 0x00;
        b[2] = 0x00;
        b[3] = (byte) (batch ? 0x40 : 0x00);
        b[4] = 0x00;
        b[5] = (byte) ((payload.length >>> 8) & 0xFF);
        b[6] = (byte) (payload.length & 0xFF);
        System.arraycopy(payload, 0, b, 7, payload.length);
        return b;
    }

    /** 构造 109 字节 AD296 / 原厂还原 6 包指令（双槽同步覆盖 P00:60=0x00 高频PWM 与 0x01 类DC） */
    private static byte[] buildAd296SixPackets(int a4, int a5, int e1Hi, int e1Lo) {
        if (a5 == 0x00)
            throw new IllegalArgumentException("安全门禁拦截：禁止写入 P1F:A5=0x00");
        if (a4 != 0x5C && (a4 < 0x4D || a4 > 0x90))
            throw new IllegalArgumentException("安全门禁拦截：P1F:A4=0x"
                    + Integer.toHexString(a4) + " 超出无残影安全区间 [0x4D..0x90]");

        byte[] p0 = dsiLongPkt(new byte[]{(byte) 0xFF, 0x5A, (byte) 0xA5, 0x1F}, true);
        byte[] p1 = dsiLongPkt(new byte[]{
                (byte) 0xA4, 0x00, (byte) a4, 0x00, (byte) a4, 0x00, 0x4C, 0x01, 0x71,
                0x00, 0x5C, 0x00, 0x5C, 0x00, 0x5C, 0x00, 0x5C, 0x00, 0x00
        }, true);
        byte[] p2 = dsiLongPkt(new byte[]{
                (byte) 0xA5, 0x00, 0x00, (byte) a5, 0x00, 0x00, (byte) a5, 0x00, 0x00, 0x3A,
                0x00, 0x00, 0x3A, 0x00, 0x03, (byte) 0xFA, 0x00, 0x03, (byte) 0xFA, 0x00,
                0x07, (byte) 0xBA, 0x00, 0x0B, 0x7A, 0x00, 0x00, 0x00
        }, true);
        byte[] p3 = dsiLongPkt(new byte[]{(byte) 0xFF, 0x5A, (byte) 0xA5, 0x22}, true);
        byte[] p4 = dsiLongPkt(new byte[]{
                (byte) 0xE1, 0x00, 0x00, 0x00, 0x1D, 0x00, (byte) e1Hi, (byte) e1Lo
        }, true);
        byte[] p5 = dsiLongPkt(new byte[]{(byte) 0xFF, 0x5A, (byte) 0xA5, 0x00}, false);

        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream(109);
        bos.write(p0, 0, p0.length);
        bos.write(p1, 0, p1.length);
        bos.write(p2, 0, p2.length);
        bos.write(p3, 0, p3.length);
        bos.write(p4, 0, p4.length);
        bos.write(p5, 0, p5.length);
        byte[] out = bos.toByteArray();
        if (out.length != 109)
            throw new IllegalStateException("AD296 指令包长度异常: " + out.length);
        return out;
    }

    private static byte[] buildZeroMinFpsCmd(int regAddr) {
        byte[] p0 = dsiLongPkt(new byte[]{(byte) 0xFF, 0x5A, (byte) 0xA5, 0x2D}, true);
        byte[] p1 = dsiLongPkt(new byte[]{(byte) regAddr, 0x00, 0x00}, true);
        byte[] p2 = dsiLongPkt(new byte[]{(byte) 0xFF, 0x5A, (byte) 0xA5, 0x00}, false);
        byte[] out = new byte[p0.length + p1.length + p2.length];
        System.arraycopy(p0, 0, out, 0, p0.length);
        System.arraycopy(p1, 0, out, p0.length, p1.length);
        System.arraycopy(p2, 0, out, p0.length + p1.length, p2.length);
        return out;
    }

    private static boolean endsWithBytes(byte[] data, byte[] suffix) {
        if (data == null || suffix == null || data.length < suffix.length) return false;
        int base = data.length - suffix.length;
        for (int i = 0; i < suffix.length; i++) {
            if (data[base + i] != suffix[i]) return false;
        }
        return true;
    }

    private static boolean startsAt(byte[] data, int off, byte[] prefix) {
        if (data == null || off < 0 || off + prefix.length > data.length) return false;
        for (int i = 0; i < prefix.length; i++) {
            if (data[off + i] != prefix[i]) return false;
        }
        return true;
    }

    private static byte[] stripAd296Tail(byte[] cmd) {
        byte[] cur = cmd;
        while (cur != null && cur.length >= 109) {
            int pos = cur.length - 109;
            if (startsAt(cur, pos, AD296_HEAD_SIG) && endsWithBytes(cur, AD296_TAIL_SIG)) {
                byte[] next = new byte[pos];
                System.arraycopy(cur, 0, next, 0, pos);
                cur = next;
            } else {
                break;
            }
        }
        return cur;
    }

    private static byte[] stripAd296Head(byte[] cmd) {
        byte[] cur = cmd;
        while (cur != null && cur.length >= 109) {
            if (startsAt(cur, 0, AD296_HEAD_SIG)
                    && (startsAt(cur, 98, AD296_TAIL_SIG) || startsAt(cur, 98, AD296_TAIL_BATCHED_SIG))) {
                byte[] next = new byte[cur.length - 109];
                System.arraycopy(cur, 109, next, 0, next.length);
                cur = next;
            } else {
                break;
            }
        }
        return cur;
    }

    private static byte[] concatBytes(byte[] a, byte[] b) {
        byte[] out = new byte[a.length + b.length];
        System.arraycopy(a, 0, out, 0, a.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }

    private static void removeProp(Node nd, String name) {
        for (int i = nd.props.size() - 1; i >= 0; i--) {
            if (name.equals(nd.props.get(i).name)) nd.props.remove(i);
        }
    }

    private static Node cloneCleanSdcNode(Node raw, String newName) {
        Node nd = new Node(newName);
        for (Prop p : raw.props) {
            nd.props.add(new Prop(p.name, p.data.clone(), 0));
        }
        removeProp(nd, "qcom,mdss-dsi-post-panel-on-command");
        removeProp(nd, "qcom,mdss-dsi-post-panel-on-command-state");
        removeProp(nd, "menghua-ad296-oc");
        removeProp(nd, "fy-oc-mark");

        for (String k : LP_ENTER_CMD_PROPS) {
            Prop p = nd.prop(k);
            if (p != null) p.data = stripAd296Head(p.data);
        }

        String[] tailProps = new String[2 + PWM_REPLACE_CMD_PROPS.length];
        tailProps[0] = "qcom,mdss-dsi-nolp-command";
        tailProps[1] = "qcom,mdss-dsi-timing-switch-command";
        System.arraycopy(PWM_REPLACE_CMD_PROPS, 0, tailProps, 2, PWM_REPLACE_CMD_PROPS.length);
        for (String k : tailProps) {
            Prop p = nd.prop(k);
            if (p != null) p.data = stripAd296Tail(p.data);
        }

        Prop onProp = nd.prop("qcom,mdss-dsi-on-command");
        if (onProp != null) {
            int tailOff = findDisplayOnTailOffset(onProp.data);
            if (tailOff > 0) {
                byte[] body = new byte[tailOff];
                byte[] tail = new byte[onProp.data.length - tailOff];
                System.arraycopy(onProp.data, 0, body, 0, tailOff);
                System.arraycopy(onProp.data, tailOff, tail, 0, tail.length);
                body = stripAd296Tail(body);
                onProp.data = concatBytes(body, tail);
            }
        }
        return nd;
    }

    /**
     * 在 >120Hz 超频节点的 LP1 / LP2（进入息屏指纹 / AOD）命令头部前置单突发批处理原厂时序还原包
     * （0x5C / 0x3A / 1D80，第 6 包置 batch=0x40 融入同一 dsi_hs_sync1_mode 突发），
     * 确保在写入 P53:85=CCE1 / P51:C2=4646464600 与 DCS 0x39 前先行退回原厂 120Hz 行时序，
     * 消除超频态进入息屏指纹时的底边绿线与 AOD 补偿错位（绝不触碰 DCS 0x39 之后的 aod-high/low）。
     */
    private static void prependLpStockRestoreBatched(Node nd, byte[] restoreBlob) {
        byte[] batchedRestore = restoreBlob.clone();
        batchedRestore[101] = 0x40; // p5 batch=true，与后续 lp1/lp2 命令保持同一 HS 突发
        for (String k : LP_ENTER_CMD_PROPS) {
            Prop p = nd.prop(k);
            if (p != null && p.data != null && p.data.length > 0) {
                setProp(nd, k, concatBytes(batchedRestore, p.data));
            }
        }
    }

    /**
     * 注入切档与 AOD 唤醒命令集。
     * 注意：原厂 AA590 无 post-panel-on-command；ColorOS 点亮息屏指纹（OFF -> ON -> LP1）时，
     * dsi_panel_post_enable 会在 SDE_MODE_DPMS_LP1 之后约 1.15ms 异步触发！
     * 故 >120Hz 超频节点严禁注入 post-panel-on-command（亮屏已由 on-command 在 0x29 前注入，
     * AOD 退出已由 nolp / aod-off-compensation[-onepulse] / aod-off-pwm-mode2 全量覆盖），
     * 仅原厂 120/90/60 节点保留 post-panel-on 原厂时序兜底还原。
     */
    private static void injectSwitchAndWakeAd296(Node nd, byte[] ad296Blob, boolean injectPostPanelOn) {
        String[] baseKeys = {"qcom,mdss-dsi-nolp-command", "qcom,mdss-dsi-timing-switch-command"};
        for (String k : baseKeys) {
            Prop p = nd.prop(k);
            if (p == null) throw new IllegalStateException("节点 " + nd.name + " 缺少关键属性 " + k);
            setProp(nd, k, concatBytes(p.data, ad296Blob));
        }
        for (String k : PWM_REPLACE_CMD_PROPS) {
            Prop p = nd.prop(k);
            if (p != null && p.data != null && p.data.length > 0) {
                setProp(nd, k, concatBytes(p.data, ad296Blob));
            }
        }
        if (injectPostPanelOn) {
            setProp(nd, "qcom,mdss-dsi-post-panel-on-command-state", LP_STATE_BYTES.clone());
            setProp(nd, "qcom,mdss-dsi-post-panel-on-command", ad296Blob.clone());
        }
    }

    private static void zeroAllAdfrMinFpsCmds(Node nd) {
        byte[] z83 = buildZeroMinFpsCmd(0x83);
        byte[] z84 = buildZeroMinFpsCmd(0x84);
        String[] p83 = {"qcom,mdss-dsi-adfr-min-fps-", "qcom,mdss-dsi-hpwm-adfr-min-fps-"};
        for (int idx = 0; idx < 6; idx++) {
            for (String pre : p83) {
                String k = pre + idx + "-command";
                if (nd.prop(k) != null) setProp(nd, k, z83.clone());
            }
            String k84 = "qcom,mdss-dsi-bigdc-adfr-min-fps-" + idx + "-command";
            if (nd.prop(k84) != null) setProp(nd, k84, z84.clone());
        }
    }

    public static int autoA4ForFps(int fps, int oscConst) {
        int oc = (oscConst >= 16000 && oscConst <= 18000) ? oscConst : 16770;
        if (fps == 165) return 0x5F;
        if (fps == 170) return 0x5E;
        int code = (oc + (fps / 2)) / fps;
        if (code < 0x4D) code = 0x4D;
        if (code > 0x90) code = 0x90;
        return code;
    }

    /** 查找 AA590 面板下的 display-timings 节点 */
    private static Node findAa590Timings(Node root) {
        java.util.List<Node> all = new ArrayList<>();
        collectNodes(root, all);
        for (Node nd : all) {
            if (nd.name != null && nd.name.contains("AA590") && nd.props.size() > 0) {
                Node tim = nd.child("qcom,mdss-dsi-display-timings");
                if (tim != null) return tim;
            }
        }
        return findTimings(root);
    }

    /**
     * 应用超限模式（AD296 真物理 144–218/223Hz 超频）。
     * @param root     单棵 FDT 根节点
     * @param hzList   用户期望档位列表（如 60,90,120,144,165,170,185,218）
     * @param oscConst 面板晶振行频常数（默认标准体质 16770 → 上限 218Hz；高频体质 17250 → 上限 223Hz）
     */
    public static OcResult applyAd296Overclock(Node root, int[] hzList, int oscConst) {
        OcResult r = new OcResult();
        int oc = (oscConst >= 16000 && oscConst <= 18000) ? oscConst : 16770;
        int maxSafeHz = (oc + 38) / 0x4D; // 0x4D = 77: 16770→218Hz, 17250→224Hz

        Node tim = findAa590Timings(root);
        if (tim == null) {
            throw new IllegalStateException("找不到 AA590 面板的 qcom,mdss-dsi-display-timings 节点");
        }
        r.timingsNode = tim.name;

        Node raw120 = tim.child("timing@sdc_fhd_120");
        if (raw120 == null) {
            throw new IllegalStateException("未找到原厂 timing@sdc_fhd_120 基准节点（当前镜像可能已被旧版标准模式删去 sdc_120，请重新提取原厂备份或从 OTA 包载入原版 DTBO）");
        }
        r.templateNode = raw120.name;
        Node raw90 = tim.child("timing@sdc_fhd_90");
        Node raw60 = tim.child("timing@sdc_fhd_60");

        boolean want60 = false;
        boolean want90 = false;
        java.util.TreeSet<Integer> ocSet = new java.util.TreeSet<>();
        int maxReqOc = 0;

        for (int hz : hzList) {
            if (hz == 120) continue; // 120Hz 永远锁死首槽
            if (hz == 60) { want60 = true; continue; }
            if (hz == 90) { want90 = true; continue; }
            if (hz < 125 || hz > maxSafeHz) {
                throw new IllegalArgumentException("AD296 超频档位 " + hz + "Hz 超出当前晶振安全范围（支持原生 60/90/120 及超频 125–" + maxSafeHz + "Hz）");
            }
            ocSet.add(hz);
            if (hz > maxReqOc) maxReqOc = hz;
        }

        if (ocSet.isEmpty()) {
            throw new IllegalArgumentException("超限模式请至少填写一个 >120Hz 的超频档位（如 144,165,185,218）");
        }

        // >170Hz 时强制自动补齐 165Hz 与 170Hz 物理 MIPI 时钟锁相桥接档
        if (maxReqOc > 170) {
            boolean auto165 = ocSet.add(165);
            boolean auto170 = ocSet.add(170);
            if (auto165 || auto170) {
                r.warnings.add("含 >170Hz 超高频档，已自动补齐 "
                        + (auto165 && auto170 ? "165/170Hz" : (auto165 ? "165Hz" : "170Hz"))
                        + " 硬件 FLL 锁相桥接档");
            }
        }

        if (1 + (want60 ? 1 : 0) + (want90 ? 1 : 0) + ocSet.size() > 16) {
            throw new IllegalArgumentException("总档位数量不能超过 16 个");
        }

        byte[] restoreBlob = buildAd296SixPackets(0x5C, 0x3A, 0x1D, 0x80);
        java.util.List<Node> outChildren = new ArrayList<>();

        // 1. 首槽 child[0] 硬锁原厂 120Hz（防开机动画冷启花屏 + 显式写入还原包）
        Node nd120 = cloneCleanSdcNode(raw120, "timing@sdc_fhd_120");
        injectSwitchAndWakeAd296(nd120, restoreBlob, true);
        setProp(nd120, "menghua-ad296-oc", AD296_MARK_VAL.clone());
        outChildren.add(nd120);
        r.updated++;

        // 2. 可选原生 60Hz 直通（保留原厂 60.0Hz 时序零花屏 + 满足 Scene 悬浮窗显隐条件）
        if (want60) {
            if (raw60 != null) {
                Node nd60 = cloneCleanSdcNode(raw60, "timing@sdc_fhd_60");
                injectSwitchAndWakeAd296(nd60, restoreBlob, true);
                setProp(nd60, "menghua-ad296-oc", AD296_MARK_VAL.clone());
                outChildren.add(nd60);
                r.updated++;
            } else {
                r.warnings.add("当前基座缺少原厂 timing@sdc_fhd_60，已跳过 60Hz（建议用原厂 DTBO 作基座）");
                r.skipped++;
            }
        }

        // 3. 可选原生 90Hz 直通
        if (want90) {
            if (raw90 != null) {
                Node nd90 = cloneCleanSdcNode(raw90, "timing@sdc_fhd_90");
                injectSwitchAndWakeAd296(nd90, restoreBlob, true);
                setProp(nd90, "menghua-ad296-oc", AD296_MARK_VAL.clone());
                outChildren.add(nd90);
                r.updated++;
            } else {
                r.warnings.add("当前基座缺少原厂 timing@sdc_fhd_90，已跳过 90Hz（建议用原厂 DTBO 作基座）");
                r.skipped++;
            }
        }

        // 4. 逐档构建 AD296 超频节点（升序排在首槽 120 与原生 60/90 之后）
        for (Integer fpsObj : ocSet) {
            int fps = fpsObj.intValue();
            int a4 = autoA4ForFps(fps, oc);
            int clk = clockrateOfAd296(fps);
            byte[] phy = calcAa590DphyTimings(clk & 0xFFFFFFFFL);
            byte[] ad296Blob = buildAd296SixPackets(a4, 0x04, 0x2B, 0x8F);

            Node nd = cloneCleanSdcNode(raw120, "timing@mht_ad296_" + fps + "hz");
            setU32(nd, "qcom,mdss-dsi-panel-framerate", new int[]{fps});
            setU32(nd, "qcom,mdss-dsi-panel-clockrate", new int[]{clk});
            setU32(nd, "qcom,mdss-mdp-transfer-time-us", new int[]{0});
            setProp(nd, "qcom,mdss-dsi-panel-phy-timings", phy);

            Prop onProp = nd.prop("qcom,mdss-dsi-on-command");
            int tailOff = (onProp == null) ? -1 : findDisplayOnTailOffset(onProp.data);
            if (tailOff <= 0) {
                throw new IllegalStateException("timing@sdc_fhd_120 的 on-command 尾部不是标准 0x29 序列");
            }
            byte[] body = new byte[tailOff];
            byte[] tail = new byte[onProp.data.length - tailOff];
            System.arraycopy(onProp.data, 0, body, 0, tailOff);
            System.arraycopy(onProp.data, tailOff, tail, 0, tail.length);
            setProp(nd, "qcom,mdss-dsi-on-command", concatBytes(concatBytes(body, ad296Blob), tail));

            prependLpStockRestoreBatched(nd, restoreBlob);
            injectSwitchAndWakeAd296(nd, ad296Blob, false);
            zeroAllAdfrMinFpsCmds(nd);
            setProp(nd, "menghua-ad296-oc", AD296_MARK_VAL.clone());
            outChildren.add(nd);
            r.added++;
        }

        tim.children.clear();
        tim.children.addAll(outChildren);
        return r;
    }

} // class
