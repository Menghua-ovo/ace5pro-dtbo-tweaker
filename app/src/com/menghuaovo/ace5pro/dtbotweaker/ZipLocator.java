package com.menghuaovo.ace5pro.dtbotweaker;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * OTA zip 内的 payload.bin 定位器。
 *
 * <p>为什么不直接用 {@link java.util.zip.ZipFile}：
 * 它对超过 2GB 的 entry（以及 Zip64）在不同 Android 版本上表现不一致，
 * 实测一个 8.4 GB 的 OTA 包只能读出 1.6 GB 就 EOF，因此这里手工解析 zip 结构。
 *
 * <p>解析流程：
 * <pre>
 * 1. 从文件尾部找 EOCD（"PK\x05\x06"，最长回溯 64KB+22）
 * 2. EOCD 给出中央目录（CD）的位置和条目数
 * 3. 遍历 CD 条目（"PK\x01\x02"，每条 46 字节固定头）
 * 4. 匹配文件名 "payload.bin"，取出压缩方法、大小、local header 偏移
 * 5. 若字段为 0xFFFFFFFF，则从 extra field 的 0x0001（Zip64）读取真实值
 * 6. 用 local header（"PK\x03\x04"）算出数据区起点
 * </pre>
 *
 * <p>对于 STORED（未压缩）的 payload.bin，直接返回一个「切片视图」，
 * 不复制、不解压，零额外磁盘占用。
 */
public final class ZipLocator {

    /** 找到的 payload.bin 信息 */
    public static class Entry {
        public String name = "";
        public int method;          // 0 = STORED, 8 = DEFLATE
        public long compressedSize;
        public long uncompressedSize;
        public long dataStart;      // zip 文件内的绝对偏移
        public long localHeader;    // local file header 位置
    }

    private static final int SIG_EOCD = 0x06054b50;
    private static final int SIG_EOCD64 = 0x06064b50;
    private static final int SIG_EOCD64_LOC = 0x07064b50;
    private static final int SIG_CD = 0x02014b50;
    private static final int SIG_LOCAL = 0x04034b50;

    /**
     * 在 zip 里找 payload.bin。
     * @return null 表示这不是 zip 或里面没有 payload.bin
     */
    public static Entry findPayload(PayloadParser.Source src, List<String> log) throws IOException {
        long fileLen = src.length();
        if (fileLen < 22) return null;

        // ---- 1. 找 EOCD ----
        int tailLen = (int) Math.min(fileLen, 64 * 1024 + 22);
        byte[] tail = new byte[tailLen];
        src.readFully(fileLen - tailLen, tail, 0, tailLen);

        int eocd = -1;
        for (int i = tailLen - 22; i >= 0; i--) {
            if (u32(tail, i) != SIG_EOCD) continue;
            // EOCD 的 comment 必须正好延伸到文件末尾，避免误命中文件内的伪签名
            int commentLen = u16(tail, i + 20);
            if (i + 22 + commentLen != tailLen) continue;
            eocd = i;
            break;
        }
        if (eocd < 0) return null;
        long eocdAbs = fileLen - tailLen + eocd;

        long cdSize = u32(tail, eocd + 12);
        long cdOffset = u32(tail, eocd + 16);
        int entryCount = u16(tail, eocd + 10);
        if (log != null) log.add("zip: EOCD 条目数=" + entryCount);

        // ---- 2. Zip64 处理 ----
        boolean zip64 = (cdSize == 0xFFFFFFFFL || cdOffset == 0xFFFFFFFFL || entryCount == 0xFFFF);
        if (zip64) {
            // Zip64 EOCD locator 在 EOCD 之前 20 字节
            long locPos = eocdAbs - 20;
            if (locPos >= 0) {
                byte[] loc = new byte[20];
                src.readFully(locPos, loc, 0, 20);
                if (u32(loc, 0) == SIG_EOCD64_LOC) {
                    long eocd64Abs = u64(loc, 8);
                    if (eocd64Abs >= 0 && eocd64Abs + 56 <= fileLen) {
                        byte[] e64 = new byte[56];
                        src.readFully(eocd64Abs, e64, 0, 56);
                        if (u32(e64, 0) == SIG_EOCD64) {
                            entryCount = (int) u64(e64, 32);
                            cdSize = u64(e64, 40);
                            cdOffset = u64(e64, 48);
                            if (log != null) log.add("zip: Zip64 条目数=" + entryCount);
                        }
                    }
                }
            }
        }

        if (cdOffset <= 0 || cdSize <= 0 || cdOffset + cdSize > fileLen) {
            if (log != null) log.add("zip: CD 范围异常 off=" + cdOffset + " size=" + cdSize);
            return null;
        }

        // ---- 3. 读中央目录 ----
        // CD 可能很大（8.4G 包里条目多），限制 32MB 足够
        int readLen = (int) Math.min(cdSize, 32L * 1024 * 1024);
        byte[] cd = new byte[readLen];
        src.readFully(cdOffset, cd, 0, readLen);

        // ---- 4. 遍历条目 ----
        int p = 0;
        Entry found = null;
        while (p + 46 <= readLen) {
            if (u32(cd, p) != SIG_CD) break;
            int method = u16(cd, p + 10);
            long csize = u32(cd, p + 20);
            long usize = u32(cd, p + 24);
            int nameLen = u16(cd, p + 28);
            int extraLen = u16(cd, p + 30);
            int commentLen = u16(cd, p + 32);
            long lhOffset = u32(cd, p + 42);

            if (p + 46 + nameLen > readLen) break;
            String name = new String(cd, p + 46, nameLen, java.nio.charset.StandardCharsets.UTF_8);

            // Zip64 extra（0x0001）：按缺失字段顺序依次为 usize / csize / lhOffset
            if (usize == 0xFFFFFFFFL || csize == 0xFFFFFFFFL || lhOffset == 0xFFFFFFFFL) {
                int ex = p + 46 + nameLen;
                int exEnd = ex + extraLen;
                int q = ex;
                while (q + 4 <= exEnd && q + 4 <= readLen) {
                    int id = u16(cd, q);
                    int sz = u16(cd, q + 2);
                    int body = q + 4;
                    // extra 数据必须完整落在已读入的 CD 缓冲区内
                    if (body + sz > readLen || body + sz > exEnd) break;
                    if (id == 0x0001) {
                        int r = body;
                        if (usize == 0xFFFFFFFFL && r + 8 <= body + sz) { usize = u64(cd, r); r += 8; }
                        if (csize == 0xFFFFFFFFL && r + 8 <= body + sz) { csize = u64(cd, r); r += 8; }
                        if (lhOffset == 0xFFFFFFFFL && r + 8 <= body + sz) { lhOffset = u64(cd, r); }
                        break;
                    }
                    q = body + sz;
                }
            }

            if ("payload.bin".equals(name)) {
                Entry e = new Entry();
                e.name = name;
                e.method = method;
                e.compressedSize = csize;
                e.uncompressedSize = usize;
                e.localHeader = lhOffset;
                found = e;
                break;
            }
            p += 46 + nameLen + extraLen + commentLen;
        }

        if (found == null) {
            if (log != null) log.add("zip: CD 里没有 payload.bin");
            return null;
        }

        // ---- 5. local header 算数据起点 ----
        byte[] lh = new byte[30];
        if (found.localHeader < 0 || found.localHeader + 30 > fileLen)
            throw new IOException("local header 越界: " + found.localHeader);
        src.readFully(found.localHeader, lh, 0, 30);
        if (u32(lh, 0) != SIG_LOCAL)
            throw new IOException("local header 签名不对: 0x"
                    + Integer.toHexString((int) u32(lh, 0)));
        int lNameLen = u16(lh, 26);
        int lExtraLen = u16(lh, 28);
        found.dataStart = found.localHeader + 30 + lNameLen + lExtraLen;

        if (found.dataStart + found.compressedSize > fileLen)
            throw new IOException("payload.bin 数据越界: start=" + found.dataStart
                    + " size=" + found.compressedSize + " 文件=" + fileLen);

        if (log != null) {
            log.add("zip: payload.bin method=" + found.method
                    + " 压缩=" + (found.compressedSize / 1048576) + "MB"
                    + " 原始=" + (found.uncompressedSize / 1048576) + "MB");
        }
        return found;
    }

    /**
     * 把 zip 里的一段包装成独立 Source（用于 STORED 的 payload.bin，零拷贝）。
     * 关闭这个 Source 不会关闭底层 Source。
     */
    public static final class SliceSource implements PayloadParser.Source {
        private final PayloadParser.Source base;
        private final long off;
        private final long len;

        public SliceSource(PayloadParser.Source base, long off, long len) {
            this.base = base;
            this.off = off;
            this.len = len;
        }

        public void readFully(long pos, byte[] buf, int o, int l) throws IOException {
            if (pos < 0 || pos + l > len)
                throw new IOException("切片内越界 pos=" + pos + " len=" + l + " 上限=" + len);
            base.readFully(off + pos, buf, o, l);
        }

        public long length() { return len; }

        public void close() { /* 底层由调用方负责 */ }
    }

    // ---- 小端读取（zip 用 LE） ----
    static int u16(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8);
    }

    static long u32(byte[] b, int o) {
        return ((long) (b[o] & 0xFF)) | ((long) (b[o + 1] & 0xFF) << 8)
                | ((long) (b[o + 2] & 0xFF) << 16) | ((long) (b[o + 3] & 0xFF) << 24);
    }

    static long u64(byte[] b, int o) {
        return u32(b, o) | (u32(b, o + 4) << 32);
    }
}
