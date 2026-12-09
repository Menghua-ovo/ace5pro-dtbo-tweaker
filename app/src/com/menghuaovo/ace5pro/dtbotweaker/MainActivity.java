package com.menghuaovo.ace5pro.dtbotweaker;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.os.Looper;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.List;
import java.util.ArrayList;

/**
 * 主界面：WebView 承载 UI，Java 侧负责 DTBO 读写。
 *
 * 设计要点：镜像全程在内存中经 `su` 管道进出，不落地中间文件。
 * 这样绕开了 /data/local/tmp 权限 771、SELinux 上下文等一系列麻烦，
 * 也不需要申请任何存储权限。
 */
public class MainActivity extends Activity {

    private static final int REQ_PICK = 4001;
    private static final int REQ_SAVE = 4002;
    private static final int REQ_PICK_PAYLOAD = 4003;

    private WebView web;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private boolean picking = false;

    /** 当前选中的镜像 */
    private byte[] curImg = null;
    /** 本机原版镜像（用于给被覆盖的 vbmeta 提供来源） */
    private byte[] origImg = null;
    /** 当前镜像来自哪个槽 */
    private String curSlot = null;
    /** 生成结果 */
    private byte[] outImg = null;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        getWindow().addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        if (Build.VERSION.SDK_INT >= 23) {
            // 亮色主题：状态栏白底 + 深色图标
            getWindow().getDecorView().setSystemUiVisibility(
                    android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        }
        if (Build.VERSION.SDK_INT >= 21) {
            getWindow().setStatusBarColor(0xFFFFFFFF);
            getWindow().setNavigationBarColor(0xFFF7F7F7);
        }

        // 启动时清掉上次提取遗留的临时文件（可能有几个 GB）
        new Thread(new Runnable() {
            public void run() { cleanTempFiles(null); }
        }).start();

        FrameLayout root = new FrameLayout(this);
        web = new WebView(this);
        root.addView(web, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        setContentView(root);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setSupportZoom(false);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);

        web.setBackgroundColor(0xFFF7F7F7);
        web.setWebViewClient(new WebViewClient(){
            @Override
            public void onPageFinished(WebView v, String url) {
                android.util.Log.i("A5P", "page finished: " + url);
            }
        });
        web.setWebChromeClient(new WebChromeClient(){
            @Override
            public boolean onConsoleMessage(android.webkit.ConsoleMessage cm) {
                android.util.Log.i("A5P", "JS: " + cm.message() + " @" + cm.lineNumber());
                return true;
            }
        });
        web.addJavascriptInterface(new Bridge(), "AB");
        web.loadUrl("file:///android_asset/index.html");
    }

    // ------------------------------------------------------------ 底层

    /** su 路径缓存：App 进程的 PATH 里没有 /system/bin，
     *  直接用 "su" 会报 ENOENT，必须用绝对路径并逐个探测。 */
    private String suPath = null;
    /** 探测失败的时间戳，避免短时间内反复探测刷屏 */
    private long suFailAt = 0;
    private static final long SU_CACHE_MS = 2000;

    private static final String[] SU_CANDIDATES = {
            "/system/bin/su",
            "/debug_ramdisk/su",
            "/sbin/su",
            "/system/xbin/su",
            "/vendor/bin/su",
            "/data/adb/ksu/bin/su",
            "/data/adb/magisk/su",
            "su",
    };

    /** 清掉缓存，强制重新探测（用户授权后点「重新检测」时用） */
    private void resetSu() {
        suPath = null;
        suFailAt = 0;
    }

    /** 探测可用的 su 并缓存 */
    private String su() {
        if (suPath != null) return suPath;
        if (suFailAt != 0 && System.currentTimeMillis() - suFailAt < SU_CACHE_MS) return null;
        for (String c : SU_CANDIDATES) {
            try {
                Process p = new ProcessBuilder(c, "-c", "id")
                        .redirectErrorStream(true).start();
                StringBuilder sb = new StringBuilder();
                BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
                String line;
                while ((line = r.readLine()) != null) sb.append(line);
                r.close();
                int code = p.waitFor();
                if (code == 0 && sb.toString().contains("uid=0")) {
                    suPath = c;
                    android.util.Log.i("A5P", "找到 su: " + c);
                    return c;
                }
            } catch (Exception e) {
                android.util.Log.d("A5P", "probe " + c + " 不可用: " + e.getMessage());
            }
        }
        suFailAt = System.currentTimeMillis();
        android.util.Log.e("A5P", "未找到可用的 su（应用未获得 root 授权）");
        return null;
    }

    /** 执行 root 命令，返回 {code, output} */
    private String[] sh(String cmd) {
        String su = su();
        if (su == null) return new String[]{"-1", "ERR: 找不到可用的 su"};
        StringBuilder sb = new StringBuilder();
        int code = -1;
        try {
            Process p = new ProcessBuilder(su, "-c", cmd)
                    .redirectErrorStream(true).start();
            BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
            String line;
            while ((line = r.readLine()) != null) sb.append(line).append('\n');
            r.close();
            code = p.waitFor();
        } catch (Exception e) {
            sb.append("ERR: ").append(e.getMessage());
        }
        return new String[]{String.valueOf(code), sb.toString()};
    }

    /** 用 su 把分区内容经管道读进内存 */
    private byte[] readPartition(String part) throws IOException {
        String su = su();
        if (su == null) throw new IOException("找不到可用的 su，请确认已授予 root 权限");
        Process p;
        try {
            p = new ProcessBuilder(su, "-c", "dd if=" + part + " bs=4096 2>/dev/null").start();
        } catch (Exception e) {
            throw new IOException("无法启动 su：" + e.getMessage());
        }
        ByteArrayOutputStream bos = new ByteArrayOutputStream(32 * 1024 * 1024);
        InputStream in = p.getInputStream();
        byte[] buf = new byte[1 << 16];
        int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        in.close();
        try { p.waitFor(); } catch (InterruptedException ignored) {}
        byte[] out = bos.toByteArray();
        if (out.length == 0) throw new IOException("读取分区为空，可能没有获得 root 授权");
        return out;
    }

    /** 用 su 把内存数据经管道写回分区 */
    private String writePartition(String part, byte[] data) throws IOException {
        String su = su();
        if (su == null) throw new IOException("找不到可用的 su");
        Process p;
        try {
            p = new ProcessBuilder(su, "-c",
                    "dd of=" + part + " bs=4096 conv=fsync 2>&1").start();
        } catch (Exception e) {
            throw new IOException("无法启动 su：" + e.getMessage());
        }
        OutputStream os = p.getOutputStream();
        os.write(data);
        os.flush();
        os.close();
        StringBuilder sb = new StringBuilder();
        BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
        String line;
        while ((line = r.readLine()) != null) sb.append(line).append(' ');
        r.close();
        try { p.waitFor(); } catch (InterruptedException ignored) {}
        return sb.toString().trim();
    }

    /** 用 su 把内存数据保存到下载目录 */
    private String saveToDownload(byte[] data, String name) throws IOException {
        String su = su();
        if (su == null) throw new IOException("找不到可用的 su");
        String path = "/sdcard/Download/" + name;
        Process p;
        try {
            p = new ProcessBuilder(su, "-c",
                    "dd of=" + path + " bs=4096 2>&1").start();
        } catch (Exception e) {
            throw new IOException("无法启动 su：" + e.getMessage());
        }
        OutputStream os = p.getOutputStream();
        os.write(data);
        os.flush();
        os.close();
        BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
        while (r.readLine() != null) { /* 丢弃 dd 统计 */ }
        r.close();
        try { p.waitFor(); } catch (InterruptedException ignored) {}
        return path;
    }

    /** 用 su 读一个文件到内存（备份文件在 /sdcard，App 直接读会受分区存储限制） */
    private byte[] readFileViaSu(String path) throws IOException {
        String su = su();
        if (su == null) throw new IOException("找不到可用的 su");
        Process p;
        try {
            p = new ProcessBuilder(su, "-c", "cat '" + path + "'").start();
        } catch (Exception e) {
            throw new IOException("无法启动 su：" + e.getMessage());
        }
        ByteArrayOutputStream bos = new ByteArrayOutputStream(32 * 1024 * 1024);
        InputStream in = p.getInputStream();
        byte[] buf = new byte[1 << 16];
        int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        in.close();
        try { p.waitFor(); } catch (InterruptedException ignored) {}
        byte[] out = bos.toByteArray();
        if (out.length == 0) throw new IOException("读取备份失败：" + path);
        return out;
    }

    private boolean hasRoot() {
        return sh("id")[1].contains("uid=0");
    }

    private String slotSuffix() {
        String s = sh("getprop ro.boot.slot_suffix")[1].trim();
        if (s.isEmpty()) {
            String sl = sh("getprop ro.boot.slot")[1].trim();
            if (!sl.isEmpty()) s = "_" + sl;
        }
        return s;
    }

    /** 本机是 A/B 分槽（dtbo_a / dtbo_b），必须按槽位拼路径 */
    private String detectPartition() {
        return partForSlot(slotSuffix());
    }

    /** 指定槽位对应的分区路径，不存在返回空串 */
    private String partForSlot(String slot) {
        if (slot == null || slot.isEmpty()) return "";
        String[] cand = {
                "/dev/block/by-name/dtbo" + slot,
                "/dev/block/bootdevice/by-name/dtbo" + slot,
        };
        for (String c : cand) {
            String[] r = sh("[ -e " + c + " ] && echo OK");
            if (r[1].contains("OK")) return c;
        }
        return "";
    }

    // ------------------------------------------------------------ 简易 JSON 取值

    private static String jStr(String json, String key, String def) {
        int i = json.indexOf("\"" + key + "\":");
        if (i < 0) return def;
        int j = json.indexOf('"', i + key.length() + 3);
        if (j < 0) return def;
        int k = json.indexOf('"', j + 1);
        if (k < 0) return def;
        return json.substring(j + 1, k);
    }

    private static int jInt(String json, String key, int def) {
        int i = json.indexOf("\"" + key + "\":");
        if (i < 0) return def;
        int s = i + key.length() + 3;
        int e = s;
        while (e < json.length() && "-0123456789".indexOf(json.charAt(e)) >= 0) e++;
        if (e == s) return def;
        try { return Integer.parseInt(json.substring(s, e)); } catch (Exception ex) { return def; }
    }

    private static boolean jBool(String json, String key, boolean def) {
        int i = json.indexOf("\"" + key + "\":");
        if (i < 0) return def;
        return json.startsWith("true", i + key.length() + 3);
    }

    private static int[] jIntArr(String json, String key) {
        int i = json.indexOf("\"" + key + "\":[");
        if (i < 0) return new int[0];
        int j = json.indexOf(']', i);
        if (j < 0) return new int[0];
        String s = json.substring(i + key.length() + 4, j).trim();
        if (s.isEmpty()) return new int[0];
        List<Integer> vals = new ArrayList<>();
        for (String p : s.split(",")) {
            try { vals.add(Integer.parseInt(p.trim())); } catch (Exception ignored) {}
        }
        int[] out = new int[vals.size()];
        for (int k = 0; k < out.length; k++) out[k] = vals.get(k);
        return out;
    }

    private void js(String fn, String arg) {
        final String code = "window.__cb && window.__cb('" + fn + "'," + arg + ");";
        ui.post(new Runnable() {
            public void run() { if (web != null) web.evaluateJavascript(code, null); }
        });
    }

    private static String joinLog(List<String> log) {
        if (log == null) return "";
        StringBuilder sb = new StringBuilder();
        for (String s : log) { if (sb.length() > 0) sb.append("; "); sb.append(s); }
        return sb.toString();
    }

    private static String q(String s) {
        if (s == null) return "null";
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "") + "\"";
    }

    private byte[] readUri(Uri uri) throws IOException {
        InputStream in = getContentResolver().openInputStream(uri);
        if (in == null) throw new IOException("无法打开文件");
        ByteArrayOutputStream bos = new ByteArrayOutputStream(32 * 1024 * 1024);
        byte[] buf = new byte[1 << 16];
        int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        in.close();
        return bos.toByteArray();
    }


    /** 尝试把 SAF 的 Uri 换成真实文件路径（/sdcard 下的文件能直接省掉拷贝） */
    private String realPath(Uri uri) {
        try {
            if ("file".equals(uri.getScheme())) return uri.getPath();
            String docId = DocumentsContract.getDocumentId(uri);
            if (docId == null) return null;
            int c = docId.indexOf(':');
            if (c < 0) return null;
            String type = docId.substring(0, c);
            String rel = docId.substring(c + 1);
            if ("primary".equalsIgnoreCase(type))
                return android.os.Environment.getExternalStorageDirectory() + "/" + rel;
            return "/storage/" + type + "/" + rel;
        } catch (Exception e) {
            return null;
        }
    }

    /** 打开任意 Uri 为随机读取源；拿不到真实路径时退回 fd */
    private PayloadParser.Source openSource(Uri uri) throws IOException {
        String rp = realPath(uri);
        if (rp != null) {
            java.io.File f = new java.io.File(rp);
            if (f.isFile() && f.canRead()) return new PayloadParser.FileSource(f);
        }
        ParcelFileDescriptor pfd = getContentResolver().openFileDescriptor(uri, "r");
        if (pfd == null) throw new IOException("无法打开文件");
        // 必须把 pfd 一起传进去：否则方法返回后 pfd 被 GC 回收会关闭 fd
        return new PayloadParser.ChannelSource(pfd.getFileDescriptor(), pfd);
    }

    /**
     * 从 payload.bin 或整包 OTA zip 里提取 dtbo。
     * @return 镜像字节
     */
    private byte[] extractDtboFromPackage(Uri uri, List<String> log) throws IOException {
        try {
            PayloadParser.Source src = openSource(uri);
            try {
                byte[] head = new byte[4];
                src.readFully(0, head, 0, 4);
                boolean isZip = (head[0] == 'P' && head[1] == 'K');

                if (!isZip) {
                    log.add("识别为 payload.bin，直接解析");
                    return extractDtboFromSource(src, log);
                }

                // OTA 整包：手工解析 zip 定位 payload.bin（ZipFile 对大 entry 不可靠）
                log.add("OTA 整包：解析 zip 目录…");
                ZipLocator.Entry e = ZipLocator.findPayload(src, log);
                if (e == null)
                    throw new IOException("这个 zip 里没有 payload.bin，不是 OTA 整包");

                if (e.method == 0) {
                    // STORED：零拷贝切片，直接当 payload 读，不占额外空间
                    log.add("未压缩存储，直接读取（不复制）");
                    ZipLocator.SliceSource slice =
                            new ZipLocator.SliceSource(src, e.dataStart, e.compressedSize);
                    return extractDtboFromSource(slice, log);
                } else if (e.method == 8) {
                    log.add("DEFLATE 压缩，解出到缓存…");
                    java.io.File tmp = new java.io.File(getCacheDir(), "payload.bin");
                    inflateZipEntry(src, e, tmp, log);
                    return extractDtboFromPayloadFile(tmp, log);
                } else {
                    throw new IOException("不支持的 zip 压缩方法: " + e.method);
                }
            } finally {
                src.close();
            }
        } finally {
            cleanTempFiles(log);
        }
    }

    /** 把 Source 的一段包装成 InputStream（供 InflaterInputStream 使用） */
    private static final class SourceInputStream extends InputStream {
        private final PayloadParser.Source src;
        private final long end;
        private long pos;

        SourceInputStream(PayloadParser.Source src, long start, long length) {
            this.src = src;
            this.pos = start;
            this.end = start + length;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            int n = read(one, 0, 1);
            return n <= 0 ? -1 : (one[0] & 0xFF);
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (pos >= end) return -1;
            int n = (int) Math.min(len, end - pos);
            src.readFully(pos, b, off, n);
            pos += n;
            return n;
        }
    }

    /** DEFLATE 解压 zip 内的 entry 到目标文件 */
    private void inflateZipEntry(PayloadParser.Source src, ZipLocator.Entry e,
                                 java.io.File dst, List<String> log) throws IOException {
        InputStream in = new SourceInputStream(src, e.dataStart, e.compressedSize);
        // zip 里是 raw deflate（无 zlib 头），必须传 nowrap=true，否则 incorrect header check
        java.util.zip.Inflater inf = new java.util.zip.Inflater(true);
        java.util.zip.InflaterInputStream zis = new java.util.zip.InflaterInputStream(in, inf);
        OutputStream out = new java.io.BufferedOutputStream(
                new java.io.FileOutputStream(dst), 1 << 20);
        byte[] buf = new byte[1 << 20];
        long total = 0;
        int lastPct = -1;
        try {
            int n;
            while ((n = zis.read(buf)) > 0) {
                out.write(buf, 0, n);
                total += n;
                if (e.uncompressedSize > 0) {
                    int pct = (int) Math.min(100, total * 100 / e.uncompressedSize);
                    if (pct / 20 != lastPct / 20) {
                        lastPct = pct;
                        log.add("解出 " + pct + "%");
                    }
                }
            }
        } finally {
            try { out.close(); } catch (Exception ignored) {}
            try { zis.close(); } catch (Exception ignored) {}
        }
        log.add("payload.bin 已就绪 " + (total / 1048576) + " MB");
    }

    /** 提取用的临时文件名（解出来的 payload.bin、整包副本） */
    private static final String[] TEMP_NAMES = {"payload.bin", "ota_full.zip"};

    /** 删除提取过程产生的临时文件，返回释放的字节数 */
    private long cleanTempFiles(List<String> log) {
        long freed = 0;
        java.io.File dir = getCacheDir();
        if (dir == null) return 0;
        for (String name : TEMP_NAMES) {
            java.io.File f = new java.io.File(dir, name);
            if (f.exists()) {
                long sz = f.length();
                if (f.delete()) freed += sz;
            }
        }
        if (freed > 0 && log != null)
            log.add("已清理缓存 " + (freed / 1048576) + " MB");
        return freed;
    }

    private void copySourceToFile(PayloadParser.Source src, java.io.File dst, List<String> log) throws IOException {
        long len = src.length();
        OutputStream out = new java.io.BufferedOutputStream(new java.io.FileOutputStream(dst), 1 << 20);
        byte[] buf = new byte[1 << 20];
        long done = 0; int lastPct = -1;
        while (done < len) {
            int n = (int) Math.min(buf.length, len - done);
            src.readFully(done, buf, 0, n);
            out.write(buf, 0, n);
            done += n;
            int pct = (int) (done * 100 / len);
            if (pct / 10 != lastPct / 10) { lastPct = pct; log.add("复制 " + pct + "%"); }
        }
        out.close();
    }

    private byte[] extractDtboFromPayloadFile(java.io.File f, List<String> log) throws IOException {
        PayloadParser.Source src = new PayloadParser.FileSource(f);
        try { return extractDtboFromSource(src, log); } finally { src.close(); }
    }

    private byte[] extractDtboFromSource(PayloadParser.Source src, List<String> log) throws IOException {
        PayloadParser.Header h = PayloadParser.readHeader(src);
        log.add("payload v" + h.version + "，manifest " + h.manifestSize + " B");
        List<PayloadParser.Partition> parts = PayloadParser.parseManifest(src, h);
        log.add("共 " + parts.size() + " 个分区");

        PayloadParser.Partition dtbo = PayloadParser.find(parts, "dtbo");
        if (dtbo == null) {
            StringBuilder sb = new StringBuilder();
            for (PayloadParser.Partition p : parts) {
                if (sb.length() > 0) sb.append(", ");
                sb.append(p.name);
            }
            throw new IOException("这个包里没有 dtbo 分区。含有的分区：" + sb);
        }
        log.add("dtbo: " + dtbo.ops.size() + " 个操作，大小 " + dtbo.size + " B");
        byte[] img = PayloadParser.extract(src, h, dtbo, log);
        log.add("提取完成 " + img.length + " B");
        return img;
    }

    // ------------------------------------------------------------ 桥接

    public class Bridge {

        @JavascriptInterface
        public String env() {
            String part = detectPartition();
            StringBuilder sb = new StringBuilder("{");
            sb.append("\"root\":").append(hasRoot());
            sb.append(",\"model\":").append(q(Build.MODEL));
            sb.append(",\"release\":").append(q(Build.VERSION.RELEASE));
            sb.append(",\"partition\":").append(q(part));
            sb.append(",\"slot\":").append(q(slotSuffix()));
            sb.append("}");
            return sb.toString();
        }

        /** 重新检测 root（用户授权后点按钮触发） */
        @JavascriptInterface
        public String recheck() {
            resetSu();
            String part = detectPartition();
            StringBuilder sb = new StringBuilder("{");
            sb.append("\"root\":").append(hasRoot());
            sb.append(",\"model\":").append(q(Build.MODEL));
            sb.append(",\"release\":").append(q(Build.VERSION.RELEASE));
            sb.append(",\"partition\":").append(q(part));
            sb.append(",\"slot\":").append(q(slotSuffix()));
            sb.append("}");
            return sb.toString();
        }

        /** 列出可用槽位 */
        @JavascriptInterface
        public String slots() {
            String cur = slotSuffix();
            StringBuilder sb = new StringBuilder("{\"ok\":true,\"current\":").append(q(cur))
                    .append(",\"items\":[");
            boolean first = true;
            for (String s : new String[]{"_a", "_b"}) {
                String p = partForSlot(s);
                if (p.isEmpty()) continue;
                if (!first) sb.append(',');
                first = false;
                sb.append("{\"slot\":").append(q(s))
                  .append(",\"part\":").append(q(p))
                  .append(",\"current\":").append(cur.equals(s))
                  .append("}");
            }
            sb.append("]}");
            return sb.toString();
        }

        /** 从指定槽位提取 DTBO 到内存 */
        @JavascriptInterface
        public String extract(String slot) {
            if (!hasRoot()) return "{\"ok\":false,\"msg\":\"没有 root 权限\"}";
            String part = partForSlot(slot);
            if (part.isEmpty()) return "{\"ok\":false,\"msg\":" + q("找不到分区 dtbo" + slot) + "}";
            try {
                byte[] b = readPartition(part);
                if (!DtboTool.looksLikeDtbo(b))
                    return "{\"ok\":false,\"msg\":\"分区内容不是 DTBO 镜像\"}";
                origImg = b;
                curImg = b.clone();
                curSlot = slot;
                return "{\"ok\":true,\"size\":" + b.length + ",\"partition\":" + q(part)
                        + ",\"slot\":" + q(slot) + "}";
            } catch (Exception e) {
                return "{\"ok\":false,\"msg\":" + q("提取失败：" + e.getMessage()) + "}";
            }
        }

        /** 从系统包（payload.bin / OTA zip）提取 dtbo */
        @JavascriptInterface
        public void pickPayload() {
            if (picking) return;
            picking = true;
            ui.post(new Runnable() {
                public void run() {
                    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("*/*");
                    try {
                        startActivityForResult(i, REQ_PICK_PAYLOAD);
                    } catch (Exception e) {
                        picking = false;
                        js("payloadResult", "{\"ok\":false,\"msg\":\"无法打开文件选择器\"}");
                    }
                }
            });
        }

        @JavascriptInterface
        public void pickFile() {
            if (picking) return;
            picking = true;
            ui.post(new Runnable() {
                public void run() {
                    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("*/*");
                    try {
                        startActivityForResult(i, REQ_PICK);
                    } catch (Exception e) {
                        picking = false;
                        js("pickResult", "{\"ok\":false,\"msg\":\"无法打开文件选择器\"}");
                    }
                }
            });
        }

        /** 分析当前内存里的镜像 */
        @JavascriptInterface
        public String analyze() {
            if (curImg == null) return "{\"ok\":false,\"msg\":\"还没有选择镜像\"}";
            try {
                byte[] img = curImg;
                DtboTool.Table t = DtboTool.parseTable(img);
                DtboTool.AvbInfo ai = DtboTool.inspectAvb(img);
                DtboTool.Node root = DtboTool.parseFdt(img, t.entries[0].off);
                DtboTool.Node pps = DtboTool.nodeAt(root, DtboTool.PPS_PATH);
                DtboTool.Node ufcs = DtboTool.nodeAt(root, DtboTool.UFCS_PATH);
                int ppsMax = pps == null ? -1 : val(pps, "oplus,curr_max_ma");
                int ufcsOv = ufcs == null ? -1 : val(ufcs, "oplus,ufcs_ibat_over_third");
                //#[FULL]
                java.util.List<Integer> hz = DtboTool.listRefreshRates(root);
                //#[/FULL]
                StringBuilder sb = new StringBuilder("{");
                sb.append("\"ok\":true");
                sb.append(",\"size\":").append(img.length);
                sb.append(",\"total\":").append(t.total);
                sb.append(",\"entries\":").append(t.entries.length);
                sb.append(",\"ppsMax\":").append(ppsMax);
                sb.append(",\"ufcsOver\":").append(ufcsOv);
                sb.append(",\"avbValid\":").append(ai.oldValid);
                sb.append(",\"avbMagic\":").append(q(ai.oldMagic));
                sb.append(",\"avbWillMove\":").append(ai.moved);
                //#[FULL]
                sb.append(",\"hz\":[");
                for (int i = 0; i < hz.size(); i++) {
                    if (i > 0) sb.append(',');
                    sb.append(hz.get(i));
                }
                sb.append("]}");
                //#[/FULL]
                //#[CHARGE]
                sb.append(",\"hz\":[]}");
                //#[/CHARGE]
                return sb.toString();
            } catch (Exception e) {
                return "{\"ok\":false,\"msg\":" + q("解析失败：" + e.getMessage()) + "}";
            }
        }

        /** 生成修改后的镜像（统一走 FDT 重建，支持阶梯行数变化） */
        @JavascriptInterface
        public String build(String optsJson) {
            if (curImg == null) return "{\"ok\":false,\"msg\":\"还没有选择镜像\"}";
            try {
                byte[] base = curImg;
                DtboTool.Table t = DtboTool.parseTable(base);
                DtboTool.Node[] trees = new DtboTool.Node[t.entries.length];
                for (int i = 0; i < trees.length; i++)
                    trees[i] = DtboTool.parseFdt(base, t.entries[i].off);

                DtboTool.Options o = new DtboTool.Options();
                o.preset = jStr(optsJson, "preset", "aggressive");
                o.pps5A = jBool(optsJson, "pps5A", true);
                o.ufcs7A = jBool(optsJson, "ufcs7A", true);
                o.ppsA = jInt(optsJson, "ppsA", 4500);
                o.ppsB = jInt(optsJson, "ppsB", 3500);
                o.ppsC = jInt(optsJson, "ppsC", 3000);
                o.ppsD = jInt(optsJson, "ppsD", 2000);
                o.knee = jInt(optsJson, "knee", 4470);
                o.term = jInt(optsJson, "term", 4500);
                o.svcOn = jBool(optsJson, "svcOn", false);
                o.svcA = jInt(optsJson, "svcA", 50);
                o.svcB = jInt(optsJson, "svcB", 38);
                o.svcC = jInt(optsJson, "svcC", 25);
                o.tempOffset = jInt(optsJson, "tempOffset", 0);
                o.dtb0 = jBool(optsJson, "dtb0", true);
                o.dtb1 = jBool(optsJson, "dtb1", true);
                String ord = jStr(optsJson, "protocolOrder", "");
                o.protocolOrder = ord.isEmpty() ? null : ord;

                boolean doCharge = !"none".equals(jStr(optsJson, "charge", "on"));
                //#[FULL]
                boolean doOc = jBool(optsJson, "oc", false);
                int[] hzList = jIntArr(optsJson, "hz");
                //#[/FULL]
                //#[CHARGE]
                boolean doOc = false;
                int[] hzList = new int[0];
                //#[/CHARGE]

                if (!doCharge && !doOc)
                    return "{\"ok\":false,\"msg\":\"请至少选择一项要做的改动\"}";
                //#[FULL]
                if (doOc && hzList.length == 0)
                    return "{\"ok\":false,\"msg\":\"刷新率档位为空，请填写如 144,120,90\"}";
                //#[/FULL]
                if (!o.dtb0 && !o.dtb1)
                    return "{\"ok\":false,\"msg\":\"至少选择一个目标 DTB\"}";

                List<String> log = new ArrayList<>();
                int changed = 0;
                //#[FULL]
                int ocAdded = 0, ocUpdated = 0, ocSkipped = 0;
                //#[/FULL]


                for (int i = 0; i < trees.length; i++) {
                    boolean sel = (i == 0) ? o.dtb0 : (i == 1 && o.dtb1);
                    if (!sel) { log.add("DTB" + i + " 按要求跳过"); continue; }

                    if (doCharge) {
                        int c = DtboTool.applyCharge(trees[i], o, log);
                        changed += c;
                        log.add("DTB" + i + " 充电改动 " + c + " 处");
                    }
                    //#[FULL]
                    if (doOc) {
                        DtboTool.OcResult r = DtboTool.addRefreshRates(trees[i], hzList);
                        ocAdded += r.added;
                        ocUpdated += r.updated;
                        ocSkipped += r.skipped;
                        for (String w : r.warnings) log.add("DTB" + i + " " + w);
                        log.add("DTB" + i + " 超频新增 " + r.added + " 档、更新 " + r.updated + " 档"
                                + (r.skipped > 0 ? "、跳过 " + r.skipped + " 档" : ""));
                    }
                    //#[/FULL]
                }

                //#[FULL]
                if (changed == 0 && ocAdded == 0 && ocUpdated == 0)
                //#[/FULL]
                //#[CHARGE]
                if (changed == 0)
                //#[/CHARGE]

                    return "{\"ok\":false,\"msg\":\"没有产生任何改动（可能已是目标状态）\"}";

                byte[] out = DtboTool.packImage(base, trees, t);

                boolean avbFixed = false;
                DtboTool.AvbInfo ai = DtboTool.inspectAvb(out);
                if (!ai.oldValid) {
                    byte[] vbSrc = null;
                    DtboTool.AvbInfo as = DtboTool.inspectAvb(base);
                    if (as.oldValid) {
                        vbSrc = new byte[as.vbsz];
                        System.arraycopy(base, as.oldOff, vbSrc, 0, as.vbsz);
                    } else if (origImg != null) {
                        DtboTool.AvbInfo ao = DtboTool.inspectAvb(origImg);
                        if (ao.oldValid) {
                            vbSrc = new byte[ao.vbsz];
                            System.arraycopy(origImg, ao.oldOff, vbSrc, 0, ao.vbsz);
                        }
                    }
                    if (vbSrc == null)
                        return "{\"ok\":false,\"msg\":" + q("该镜像 vbmeta 已损坏且无可用来源，请先提取本机再试") + "}";
                    DtboTool.fixAvb(out, vbSrc);
                    avbFixed = true;
                }

                outImg = out;

                // 自动保存一份到 Download，避免用户忘了保存导致白做
                String autoSaved = "";
                try {
                    String stamp = new java.text.SimpleDateFormat("yyyyMMdd_HHmmss",
                            java.util.Locale.US).format(new java.util.Date());
                    autoSaved = saveToDownload(out, "ace5pro_dtbo_" + stamp + ".img");
                    log.add("已自动保存");
                } catch (Exception e) {
                    log.add("自动保存失败：" + e.getMessage());
                }

                DtboTool.AvbInfo after = DtboTool.inspectAvb(out);
                DtboTool.Table tAfter = DtboTool.parseTable(out);

                StringBuilder sb = new StringBuilder("{");
                sb.append("\"ok\":true");
                sb.append(",\"changed\":").append(changed);
                //#[FULL]
                sb.append(",\"ocAdded\":").append(ocAdded);
                sb.append(",\"ocUpdated\":").append(ocUpdated);
                sb.append(",\"ocSkipped\":").append(ocSkipped);
                //#[/FULL]
                //#[CHARGE]
                sb.append(",\"ocAdded\":0");
                sb.append(",\"ocUpdated\":0");
                sb.append(",\"ocSkipped\":0");
                //#[/CHARGE]
                sb.append(",\"total\":").append(tAfter.total);
                sb.append(",\"size\":").append(out.length);
                sb.append(",\"avbNewOff\":").append(after.newOff);
                sb.append(",\"avbFixed\":").append(avbFixed);
                sb.append(",\"avbValid\":").append(after.oldValid);
                sb.append(",\"savedTo\":").append(q(autoSaved));
                //#[FULL]
                {
                    java.util.List<Integer> gotHz = DtboTool.listRefreshRates(
                            trees.length > 0 ? trees[0] : null);
                    StringBuilder hb = new StringBuilder();
                    for (int i = 0; i < gotHz.size(); i++) {
                        if (i > 0) hb.append('/');
                        hb.append(gotHz.get(i));
                    }
                    sb.append(",\"hzAfter\":").append(q(hb.toString()));
                }
                //#[/FULL]
                //#[CHARGE]
                sb.append(",\"hzAfter\":\"\"");
                //#[/CHARGE]
                StringBuilder lg = new StringBuilder();
                for (String s : log) lg.append(s).append("; ");
                sb.append(",\"log\":").append(q(lg.toString()));
                sb.append("}");
                return sb.toString();
            } catch (Exception e) {
                return "{\"ok\":false,\"msg\":" + q("生成失败：" + e.getMessage()) + "}";
            }
        }

        /** 刷入指定槽位 */
        @JavascriptInterface
        public String flash(String slot) {
            if (!hasRoot()) return "{\"ok\":false,\"msg\":\"没有 root 权限\"}";
            if (outImg == null) return "{\"ok\":false,\"msg\":\"还没有生成镜像\"}";
            String part = partForSlot(slot);
            if (part.isEmpty()) return "{\"ok\":false,\"msg\":" + q("找不到分区 dtbo" + slot) + "}";
            String backup = "";
            try {
                // 先备份目标分区
                String bakName = "a5p_dtbo_backup_" + System.currentTimeMillis() + ".img";
                backup = saveToDownload(readPartition(part), bakName);
                String ddOut = writePartition(part, outImg);
                return "{\"ok\":true,\"msg\":" + q(ddOut) + ",\"backup\":" + q(backup)
                        + ",\"partition\":" + q(part) + ",\"slot\":" + q(slot) + "}";
            } catch (Exception e) {
                return "{\"ok\":false,\"msg\":" + q("刷入失败：" + e.getMessage())
                        + ",\"backup\":" + q(backup) + "}";
            }
        }

        /** 只保存到手机：走 SAF，不需要 root */
        @JavascriptInterface
        public void saveAs() {
            if (outImg == null) { js("saveResult", "{\"ok\":false,\"msg\":\"还没有生成镜像\"}"); return; }
            ui.post(new Runnable() {
                public void run() {
                    Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("application/octet-stream");
                    i.putExtra(Intent.EXTRA_TITLE, "ace5pro_dtbo_" + System.currentTimeMillis() + ".img");
                    try {
                        startActivityForResult(i, REQ_SAVE);
                    } catch (Exception e) {
                        js("saveResult", "{\"ok\":false,\"msg\":\"无法打开保存对话框\"}");
                    }
                }
            });
        }

        @JavascriptInterface
        public void reboot() {
            sh("(sleep 1; reboot) &");
        }

        /** 列出下载目录里的备份 */
        @JavascriptInterface
        public String listBackups() {
            if (!hasRoot()) return "{\"ok\":false,\"msg\":\"需要 root 才能读取备份\"}";
            String[] r = sh("ls -1 /sdcard/Download/ 2>/dev/null | grep '^a5p_dtbo_backup_' | sort -r | head -12");
            StringBuilder sb = new StringBuilder("{\"ok\":true,\"items\":[");
            boolean first = true;
            for (String line : r[1].split("\n")) {
                String name = line.trim();
                if (name.isEmpty()) continue;
                String szOut = sh("stat -c %s '/sdcard/Download/" + name + "' 2>/dev/null")[1].trim();
                long sz = 0;
                try { sz = Long.parseLong(szOut); } catch (Exception ignored) {}
                if (!first) sb.append(',');
                first = false;
                sb.append("{\"name\":").append(q(name)).append(",\"size\":").append(sz).append("}");
            }
            sb.append("]}");
            return sb.toString();
        }

        /** 从备份恢复 */
        @JavascriptInterface
        public String restore(String name) {
            if (!hasRoot()) return "{\"ok\":false,\"msg\":\"没有 root 权限\"}";
            String part = detectPartition();
            if (part.isEmpty()) return "{\"ok\":false,\"msg\":\"找不到 dtbo 分区\"}";
            try {
                String path = "/sdcard/Download/" + name;
                byte[] b = readFileViaSu(path);
                if (!DtboTool.looksLikeDtbo(b))
                    return "{\"ok\":false,\"msg\":\"该备份不是有效的 DTBO 镜像\"}";
                String ddOut = writePartition(part, b);
                return "{\"ok\":true,\"msg\":" + q(ddOut) + ",\"size\":" + b.length + "}";
            } catch (Exception e) {
                return "{\"ok\":false,\"msg\":" + q("恢复失败：" + e.getMessage()) + "}";
            }
        }
    }

    private static int val(DtboTool.Node nd, String name) {
        DtboTool.Prop p = nd.prop(name);
        return (p == null || p.data.length != 4) ? -1 : DtboTool.rd32(p.data, 0);
    }

    // ------------------------------------------------------------ 文件选择回调

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);

        if (req == REQ_SAVE) {
            if (res != RESULT_OK || data == null || data.getData() == null) {
                js("saveResult", "{\"ok\":false,\"msg\":\"已取消\"}");
                return;
            }
            try {
                OutputStream o = getContentResolver().openOutputStream(data.getData());
                if (o == null) throw new IOException("无法写入所选位置");
                o.write(outImg);
                o.flush();
                o.close();
                js("saveResult", "{\"ok\":true,\"msg\":\"已保存\"}");
            } catch (Exception e) {
                js("saveResult", "{\"ok\":false,\"msg\":" + q("保存失败：" + e.getMessage()) + "}");
            }
            return;
        }

        if (req == REQ_PICK_PAYLOAD) {
            picking = false;
            if (res != RESULT_OK || data == null || data.getData() == null) {
                js("payloadResult", "{\"ok\":false,\"msg\":\"已取消\"}");
                return;
            }
            final Uri u = data.getData();
            new Thread(new Runnable() {
                public void run() {
                    List<String> log = new ArrayList<>();
                    try {
                        byte[] b = extractDtboFromPackage(u, log);
                        if (!DtboTool.looksLikeDtbo(b)) {
                            fail("提取出来的内容不是 DTBO（magic 不符）", log);
                            return;
                        }
                        curImg = b;
                        StringBuilder sb = new StringBuilder("{\"ok\":true,\"size\":").append(b.length);
                        sb.append(",\"log\":").append(q(joinLog(log)));
                        sb.append("}");
                        js("payloadResult", sb.toString());
                    } catch (Exception e) {
                        fail(String.valueOf(e.getMessage()), log);
                    }
                }
                void fail(String msg, List<String> log) {
                    js("payloadResult", "{\"ok\":false,\"msg\":" + q(msg)
                            + ",\"log\":" + q(joinLog(log)) + "}");
                }
            }).start();
            return;
        }

        if (req != REQ_PICK) return;
        picking = false;
        if (res != RESULT_OK || data == null || data.getData() == null) {
            js("pickResult", "{\"ok\":false,\"msg\":\"已取消\"}");
            return;
        }
        try {
            byte[] b = readUri(data.getData());
            if (!DtboTool.looksLikeDtbo(b)) {
                js("pickResult", "{\"ok\":false,\"msg\":\"不是 DTBO 镜像（magic 不符）\"}");
                return;
            }
            curImg = b;
            js("pickResult", "{\"ok\":true,\"size\":" + b.length + "}");
        } catch (Exception e) {
            js("pickResult", "{\"ok\":false,\"msg\":" + q("读取失败：" + e.getMessage()) + "}");
        }
    }

    @Override
    public void onBackPressed() {
        if (web != null && web.canGoBack()) { web.goBack(); return; }
        super.onBackPressed();
    }
}
