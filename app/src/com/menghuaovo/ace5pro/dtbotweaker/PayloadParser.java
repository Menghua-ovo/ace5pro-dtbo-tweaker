package com.menghuaovo.ace5pro.dtbotweaker;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.List;

/**
 * Android OTA payload.bin 解析器（仅提取单个分区，用于从系统包取 dtbo）。
 *
 * <p>支持的操作：REPLACE、REPLACE_BZ、REPLACE_XZ、ZERO、DISCARD。
 * 增量包（delta）的差分操作不支持，遇到会明确报错。
 *
 * <p><b>格式说明</b>（实测于 PKR110，与部分 AOSP 文档不同）：
 * <pre>
 * 文件头（大端）:
 *   "CrAU" | version(u64) | manifest_size(u64) | sig_size(u32)
 *   manifest(protobuf) | signature | data blobs
 *
 * DeltaArchiveManifest:
 *   partitions = 13   (repeated PartitionUpdate)
 *
 * PartitionUpdate:
 *   partition_name     = 1  (string)
 *   new_partition_info = 2  (PartitionInfo{ size = 1 })
 *   operations         = 8  (repeated InstallOperation)
 *
 * InstallOperation:            ← 字段号是实测值，不是常见文档里的 4/8
 *   type          = 1  (varint)
 *   data_offset   = 2  (varint)  相对 data 区起点的字节偏移
 *   data_length   = 3  (varint)  压缩后长度
 *   dst_extents   = 6  (repeated Extent)
 *   data_sha256   = 8  (bytes)   仅校验用，此处忽略
 *
 * Extent:
 *   start_block = 1 (varint)
 *   num_blocks  = 2 (varint)
 * </pre>
 *
 * <p>数据是<b>流式</b>排列的：每个操作的压缩数据用 data_offset 定位，
 * 没有单独的 data_extent 字段。
 */
public class PayloadParser {

    public static final int BLOCK = 4096;

    public static final int OP_REPLACE = 0;
    public static final int OP_REPLACE_BZ = 1;
    public static final int OP_MOVE = 2;
    public static final int OP_BSDIFF = 3;
    public static final int OP_SOURCE_COPY = 4;
    public static final int OP_SOURCE_BSDIFF = 5;
    public static final int OP_ZERO = 6;
    public static final int OP_DISCARD = 7;
    public static final int OP_REPLACE_XZ = 8;
    public static final int OP_PUFFDIFF = 9;
    public static final int OP_BROTLI_BSDIFF = 10;

    public static String opName(int t) {
        switch (t) {
            case OP_REPLACE: return "REPLACE";
            case OP_REPLACE_BZ: return "REPLACE_BZ";
            case OP_MOVE: return "MOVE";
            case OP_BSDIFF: return "BSDIFF";
            case OP_SOURCE_COPY: return "SOURCE_COPY";
            case OP_SOURCE_BSDIFF: return "SOURCE_BSDIFF";
            case OP_ZERO: return "ZERO";
            case OP_DISCARD: return "DISCARD";
            case OP_REPLACE_XZ: return "REPLACE_XZ";
            case OP_PUFFDIFF: return "PUFFDIFF";
            case OP_BROTLI_BSDIFF: return "BROTLI_BSDIFF";
            default: return "OP" + t;
        }
    }

    // ------------------------------------------------------------------ 模型

    public static class Extent {
        public long startBlock;
        public long numBlocks;
    }

    public static class Operation {
        public int type;
        public long dataOffset;
        public long dataLength;
        public List<Extent> dstExtents = new ArrayList<>();
    }

    public static class Partition {
        public String name = "";
        public long size;
        /** new_partition_info 里的 hash（SHA-256），提取后强制校验 */
        public byte[] hash;
        public List<Operation> ops = new ArrayList<>();

        /** 输出镜像需要的总块数（取所有 extent 的最大结束块） */
        public long totalBlocks() {
            long n = 0;
            for (Operation o : ops)
                for (Extent e : o.dstExtents)
                    n = Math.max(n, e.startBlock + e.numBlocks);
            return n;
        }
    }

    public static class Header {
        public long version;
        public long manifestSize;
        public long metadataSigSize;
        public long manifestOffset = 24;
        public long dataOffset;
    }

    // --------------------------------------------------------------- 数据源

    public interface Source {
        void readFully(long pos, byte[] buf, int off, int len) throws IOException;
        long length() throws IOException;
        void close();
    }

    public static final class FileSource implements Source {
        private final RandomAccessFile raf;

        public FileSource(File f) throws IOException {
            raf = new RandomAccessFile(f, "r");
        }

        public void readFully(long pos, byte[] buf, int off, int len) throws IOException {
            raf.seek(pos);
            raf.readFully(buf, off, len);
        }

        public long length() throws IOException { return raf.length(); }

        public void close() {
            try { raf.close(); } catch (Exception ignored) {}
        }
    }

    public static final class ChannelSource implements Source {
        private final java.io.FileInputStream fis;
        private final java.nio.channels.FileChannel ch;
        private final java.io.Closeable[] keep;

        /**
         * @param keep 必须保持强引用的对象（如 ParcelFileDescriptor）。
         *             不持有的话 GC 会回收并关闭 fd，后续读取报 Bad file descriptor。
         */
        public ChannelSource(java.io.FileDescriptor fd, java.io.Closeable... keep) {
            fis = new java.io.FileInputStream(fd);
            ch = fis.getChannel();
            this.keep = keep;
        }

        public void readFully(long pos, byte[] buf, int off, int len) throws IOException {
            java.nio.ByteBuffer bb = java.nio.ByteBuffer.wrap(buf, off, len);
            long p = pos;
            int zeroReads = 0;
            while (bb.hasRemaining()) {
                int n = ch.read(bb, p);
                if (n < 0) throw new IOException("读取超出文件末尾");
                if (n == 0) {
                    // FileChannel 偶尔返回 0，不能静默截断；有限重试后明确报错
                    if (++zeroReads > 1024) throw new IOException("读取通道无进展 @" + p);
                    Thread.yield();
                    continue;
                }
                zeroReads = 0;
                p += n;
            }
        }

        public long length() throws IOException { return ch.size(); }

        public void close() {
            try { ch.close(); } catch (Exception ignored) {}
            try { fis.close(); } catch (Exception ignored) {}
            if (keep != null)
                for (java.io.Closeable c : keep)
                    if (c != null) try { c.close(); } catch (Exception ignored) {}
        }
    }

    // ----------------------------------------------------------------- 头部

    public static Header readHeader(Source src) throws IOException {
        byte[] b = new byte[24];
        src.readFully(0, b, 0, 24);
        if (b[0] != 'C' || b[1] != 'r' || b[2] != 'A' || b[3] != 'U')
            throw new IOException("不是 payload.bin（magic 不是 CrAU）");
        Header h = new Header();
        h.version = rdU64BE(b, 4);
        h.manifestSize = rdU64BE(b, 12);
        h.metadataSigSize = rdU32BE(b, 20);
        h.manifestOffset = 24;
        h.dataOffset = 24 + h.manifestSize + h.metadataSigSize;
        if (h.manifestSize <= 0 || h.manifestSize > 64L * 1024 * 1024)
            throw new IOException("manifest 大小异常: " + h.manifestSize);
        return h;
    }

    // ------------------------------------------------------------ protobuf

    /** 极简 protobuf 读取器；越界一律抛 IOException 而不是 AIOOBE */
    private static final class Pb {
        final byte[] b;
        int p;
        final int end;

        Pb(byte[] b, int off, int len) {
            this.b = b;
            this.p = off;
            this.end = off + len;
        }

        boolean hasMore() { return p < end; }

        long varint() throws IOException {
            long v = 0;
            int shift = 0;
            while (p < end && shift < 64) {
                int x = b[p++] & 0xFF;
                v |= ((long) (x & 0x7F)) << shift;
                if ((x & 0x80) == 0) return v;
                shift += 7;
            }
            throw new IOException("varint 越界/过长 @" + p);
        }

        int lenDelimited() throws IOException {
            long n = varint();
            if (n < 0 || n > end - p)
                throw new IOException("长度非法 " + n + " @" + p);
            return (int) n;
        }

        byte[] bytes() throws IOException {
            int n = lenDelimited();
            byte[] r = new byte[n];
            System.arraycopy(b, p, r, 0, n);
            p += n;
            return r;
        }

        void skip(int wire) throws IOException {
            switch (wire) {
                case 0: varint(); break;
                case 1: if (p + 8 > end) throw new IOException("skip 越界"); p += 8; break;
                case 2: { int n = lenDelimited(); p += n; break; }
                case 5: if (p + 4 > end) throw new IOException("skip 越界"); p += 4; break;
                default: throw new IOException("未知 wire type " + wire);
            }
        }
    }

    // -------------------------------------------------------------- 解析

    public static List<Partition> parseManifest(Source src, Header h) throws IOException {
        byte[] m = new byte[(int) h.manifestSize];
        src.readFully(h.manifestOffset, m, 0, m.length);
        return parseManifest(m);
    }

    /** manifest 里 partitions = 13 */
    public static List<Partition> parseManifest(byte[] m) throws IOException {
        List<Partition> out = new ArrayList<>();
        long blockSize = 0;
        Pb pb = new Pb(m, 0, m.length);
        while (pb.hasMore()) {
            long tag = pb.varint();
            int field = (int) (tag >>> 3);
            int wire = (int) (tag & 7);
            if (field == 13 && wire == 2) out.add(parsePartition(pb.bytes()));
            else if (field == 3 && wire == 0) blockSize = pb.varint();
            else pb.skip(wire);
        }
        if (blockSize != 0 && blockSize != BLOCK)
            throw new IOException("manifest block_size 非法: " + blockSize + "（仅支持 4096）");
        return out;
    }

    /** PartitionUpdate: name=1, new_partition_info=2, operations=8 */
    private static Partition parsePartition(byte[] b) throws IOException {
        Partition p = new Partition();
        Pb pb = new Pb(b, 0, b.length);
        while (pb.hasMore()) {
            long tag = pb.varint();
            int field = (int) (tag >>> 3);
            int wire = (int) (tag & 7);
            if (field == 1 && wire == 2) {
                p.name = new String(pb.bytes(), java.nio.charset.StandardCharsets.UTF_8);
            } else if (field == 2 && wire == 2) {
                parsePartitionInfo(pb.bytes(), p);
            } else if (field == 8 && wire == 2) {
                p.ops.add(parseOperation(pb.bytes()));
            } else {
                pb.skip(wire);
            }
        }
        return p;
    }

    /** PartitionInfo: size = 1, hash = 2 */
    private static void parsePartitionInfo(byte[] b, Partition p) throws IOException {
        Pb pb = new Pb(b, 0, b.length);
        while (pb.hasMore()) {
            long tag = pb.varint();
            int field = (int) (tag >>> 3);
            int wire = (int) (tag & 7);
            if (field == 1 && wire == 0) p.size = pb.varint();
            else if (field == 2 && wire == 2) p.hash = pb.bytes();
            else pb.skip(wire);
        }
    }

    /** InstallOperation: type=1, data_offset=2, data_length=3, dst_extents=6 */
    private static Operation parseOperation(byte[] b) throws IOException {
        Operation o = new Operation();
        Pb pb = new Pb(b, 0, b.length);
        while (pb.hasMore()) {
            long tag = pb.varint();
            int field = (int) (tag >>> 3);
            int wire = (int) (tag & 7);
            if (field == 1 && wire == 0) o.type = (int) pb.varint();
            else if (field == 2 && wire == 0) o.dataOffset = pb.varint();
            else if (field == 3 && wire == 0) o.dataLength = pb.varint();
            else if (field == 6 && wire == 2) o.dstExtents.add(parseExtent(pb.bytes()));
            else pb.skip(wire);
        }
        return o;
    }

    /** Extent: start_block=1, num_blocks=2 */
    private static Extent parseExtent(byte[] b) throws IOException {
        Extent e = new Extent();
        Pb pb = new Pb(b, 0, b.length);
        while (pb.hasMore()) {
            long tag = pb.varint();
            int field = (int) (tag >>> 3);
            int wire = (int) (tag & 7);
            if (field == 1 && wire == 0) e.startBlock = pb.varint();
            else if (field == 2 && wire == 0) e.numBlocks = pb.varint();
            else pb.skip(wire);
        }
        return e;
    }

    // -------------------------------------------------------------- 提取

    public static Partition find(List<Partition> ps, String name) {
        for (Partition p : ps) if (name.equals(p.name)) return p;
        return null;
    }

    /**
     * 提取一个分区的完整镜像。
     *
     * @param log 可为 null
     */
    public static byte[] extract(Source src, Header h, Partition part, List<String> log)
            throws IOException {
        long blocks = part.totalBlocks();
        if (blocks <= 0) throw new IOException("分区 " + part.name + " 没有目标区域");
        long capacity = blocks * BLOCK;
        if (capacity > 512L * 1024 * 1024) throw new IOException("分区过大: " + capacity);

        byte[] img = new byte[(int) capacity];
        long payloadLen = src.length();

        int done = 0;
        for (Operation op : part.ops) {
            // 该操作目标 extent 的总字节数（REPLACE / REPLACE_XZ 的解压后长度）
            long need = 0;
            for (Extent e : op.dstExtents) {
                if (e.numBlocks < 0 || e.startBlock < 0)
                    throw new IOException("dst_extent 非法: start=" + e.startBlock
                            + " num=" + e.numBlocks);
                long bytes = e.numBlocks * BLOCK;
                if (bytes < 0 || need > Long.MAX_VALUE - bytes)
                    throw new IOException("dst_extent 长度溢出");
                need += bytes;
            }
            if (need > capacity)
                throw new IOException("dst_extents 超过分区容量: " + need + " > " + capacity);

            // 取操作数据
            byte[] raw = null;
            if (op.dataLength > 0) {
                long off = h.dataOffset + op.dataOffset;
                if (op.dataOffset < 0 || off < h.dataOffset || off + op.dataLength > payloadLen)
                    throw new IOException("数据偏移越界: op#" + done
                            + " offset=" + op.dataOffset + " len=" + op.dataLength);
                if (op.dataLength > 256L * 1024 * 1024)
                    throw new IOException("操作数据过大: " + op.dataLength);
                raw = new byte[(int) op.dataLength];
                src.readFully(off, raw, 0, raw.length);
            } else {
                raw = new byte[0];
            }

            byte[] plain;
            switch (op.type) {
                case OP_REPLACE:
                    plain = raw;
                    break;
                case OP_REPLACE_XZ:
                    plain = Xz.decompress(raw, need);
                    break;
                case OP_REPLACE_BZ:
                    plain = Bz2.decompress(raw, need);
                    break;
                case OP_ZERO:
                case OP_DISCARD:
                    plain = new byte[0];
                    break;
                default:
                    throw new IOException("不支持的操作 " + opName(op.type)
                            + "（这是增量包，请用全量 OTA 包）");
            }
            if ((op.type == OP_REPLACE || op.type == OP_REPLACE_XZ || op.type == OP_REPLACE_BZ)
                    && plain.length < need)
                throw new IOException("操作数据长度不足: " + opName(op.type)
                        + " 需要 " + need + " B，实际 " + plain.length + " B");

            // 按 dst_extents 写入输出
            int srcPos = 0;
            for (Extent e : op.dstExtents) {
                long off = e.startBlock * BLOCK;
                long len = e.numBlocks * BLOCK;
                if (off < 0 || off >= img.length) continue;
                if (off + len > img.length) len = img.length - off;
                int n = (int) Math.min(len, Math.max(0, plain.length - srcPos));
                if (n > 0) {
                    System.arraycopy(plain, srcPos, img, (int) off, n);
                    srcPos += n;
                }
                // 不足部分保持 0
            }

            done++;
            if (log != null && done % 50 == 0)
                log.add("已处理 " + done + "/" + part.ops.size() + " 个操作");
        }

        // 按 manifest 声明的精确大小返回
        byte[] result;
        if (part.size > 0 && part.size <= img.length) {
            result = new byte[(int) part.size];
            System.arraycopy(img, 0, result, 0, (int) part.size);
        } else {
            result = img;
        }
        if (part.hash != null && part.hash.length > 0) {
            byte[] got = sha256(result);
            if (part.hash.length != got.length || !java.util.Arrays.equals(part.hash, got))
                throw new IOException("分区 " + part.name + " SHA-256 校验失败（manifest hash 不匹配）");
        }
        return result;
    }

    private static byte[] sha256(byte[] data) throws IOException {
        try {
            return java.security.MessageDigest.getInstance("SHA-256").digest(data);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException("系统不支持 SHA-256");
        }
    }

    // ------------------------------------------------------------ 字节工具

    /** payload 头部按大端（network order） */
    static long rdU64BE(byte[] b, int o) {
        return ((long) (b[o] & 0xFF) << 56) | ((long) (b[o + 1] & 0xFF) << 48)
                | ((long) (b[o + 2] & 0xFF) << 40) | ((long) (b[o + 3] & 0xFF) << 32)
                | ((long) (b[o + 4] & 0xFF) << 24) | ((long) (b[o + 5] & 0xFF) << 16)
                | ((long) (b[o + 6] & 0xFF) << 8) | ((long) (b[o + 7] & 0xFF));
    }

    static long rdU32BE(byte[] b, int o) {
        return ((long) (b[o] & 0xFF) << 24) | ((long) (b[o + 1] & 0xFF) << 16)
                | ((long) (b[o + 2] & 0xFF) << 8) | ((long) (b[o + 3] & 0xFF));
    }

    // -------------------------------------------------------------- 解压

    static final class Xz {
        static byte[] decompress(byte[] in, long maxBytes) throws IOException {
            if (in.length == 0) return new byte[0];
            try {
                Class<?> c = Class.forName("org.tukaani.xz.XZInputStream");
                java.io.ByteArrayInputStream bin = new java.io.ByteArrayInputStream(in);
                java.io.InputStream xz = (java.io.InputStream) c
                        .getConstructor(java.io.InputStream.class).newInstance(bin);
                try {
                    return drain(xz, maxBytes);
                } finally {
                    try { xz.close(); } catch (Exception ignored) {}
                }
            } catch (ClassNotFoundException e) {
                throw new IOException("缺少 XZ 解压库（xz.jar），无法解压 REPLACE_XZ");
            } catch (IOException e) {
                throw e;
            } catch (Exception e) {
                throw new IOException("XZ 解压失败: " + e.getMessage());
            }
        }
    }

    static final class Bz2 {
        static byte[] decompress(byte[] in, long maxBytes) throws IOException {
            if (in.length == 0) return new byte[0];
            try {
                Class<?> c = Class.forName(
                        "org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream");
                java.io.ByteArrayInputStream bin = new java.io.ByteArrayInputStream(in);
                java.io.InputStream bz = (java.io.InputStream) c
                        .getConstructor(java.io.InputStream.class, boolean.class)
                        .newInstance(bin, true);
                try {
                    return drain(bz, maxBytes);
                } finally {
                    try { bz.close(); } catch (Exception ignored) {}
                }
            } catch (ClassNotFoundException e) {
                throw new IOException("缺少 BZ2 解压库（commons-compress-bzip2-lite）");
            } catch (IOException e) {
                throw e;
            } catch (Exception e) {
                throw new IOException("BZ2 解压失败: " + e.getMessage());
            }
        }
    }

    private static byte[] drain(java.io.InputStream in, long maxBytes) throws IOException {
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream(1 << 20);
        byte[] buf = new byte[1 << 16];
        long total = 0;
        int n;
        while ((n = in.read(buf)) > 0) {
            total += n;
            if (total > maxBytes)
                throw new IOException("解压数据超过上限 " + maxBytes + " B（疑似解压炸弹）");
            bos.write(buf, 0, n);
        }
        return bos.toByteArray();
    }
}
