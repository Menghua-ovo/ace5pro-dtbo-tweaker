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

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;
import java.util.ArrayList;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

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
    private volatile boolean picking = false;
    /** extract / build / flash / restore 互斥，防止并发写分区 */
    private final AtomicBoolean opBusy = new AtomicBoolean(false);
    private static final String BUSY_JSON = "{\"ok\":false,\"msg\":\"已有操作正在进行，请稍候\"}";
    /** 来自梦华工具箱 OTA 自检的跳转 */
    private volatile boolean otaFromMht = false;
    private boolean otaHintShown = false;

    private static final long MAX_URI_BYTES = 64L * 1024 * 1024;
    private static final String BACKUP_DIR = "/sdcard/Download/dtbo_backups";

    /** 当前选中的镜像 */
    private volatile byte[] curImg = null;
    /** 本机原版镜像（用于给被覆盖的 vbmeta 提供来源） */
    private volatile byte[] origImg = null;
    /** 当前镜像来自哪个槽 */
    private volatile String curSlot = null;
    /** 生成结果 */
    private volatile byte[] outImg = null;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Intent launch = getIntent();
        if (launch != null && "mht_ota".equals(launch.getStringExtra("from")))
            otaFromMht = true;

        getWindow().addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        boolean sysNight = (getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        applySystemBars(sysNight);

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
        s.setAllowFileAccess(false);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setSupportZoom(false);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        s.setAllowFileAccessFromFileURLs(false);
        s.setAllowUniversalAccessFromFileURLs(false);

        web.setBackgroundColor(sysNight ? 0xFF101115 : 0xFFF6F5EF);
        web.setWebViewClient(new WebViewClient(){
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, String url) {
                return handleNavigation(url);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView v, android.webkit.WebResourceRequest request) {
                if (request == null || request.getUrl() == null) return true;
                return handleNavigation(request.getUrl().toString());
            }

            @Override
            public void onPageFinished(WebView v, String url) {
                android.util.Log.i("A5P", "page finished: " + url);
                if (otaFromMht && !otaHintShown) {
                    otaHintShown = true;
                    js("otaHint", otaHintJson());
                }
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

    /** 只允许加载内置页面；其余导航交给系统浏览器，返回 true 阻止 WebView 打开。 */
    private boolean handleNavigation(String url) {
        if (url == null) return true;
        if (url.startsWith("file:///android_asset/")) return false;
        tryOpenExternal(url);
        return true;
    }

    private boolean tryOpenExternal(String url) {
        if (url == null || url.trim().isEmpty()) return false;
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url.trim()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            return true;
        } catch (Exception e) {
            android.util.Log.w("A5P", "无法打开外部链接: " + url);
            return false;
        }
    }

    private void applySystemBars(boolean dark) {
        int bg = dark ? 0xFF101115 : 0xFFF6F5EF;
        if (Build.VERSION.SDK_INT >= 21) {
            getWindow().setStatusBarColor(bg);
            getWindow().setNavigationBarColor(bg);
        }
        if (Build.VERSION.SDK_INT >= 23) {
            int flags = getWindow().getDecorView().getSystemUiVisibility();
            if (dark) {
                flags &= ~android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                if (Build.VERSION.SDK_INT >= 26)
                    flags &= ~android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            } else {
                flags |= android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                if (Build.VERSION.SDK_INT >= 26)
                    flags |= android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            }
            getWindow().getDecorView().setSystemUiVisibility(flags);
        }
        if (web != null) web.setBackgroundColor(bg);
    }

    private String findTempoLaunchPkg() {
        String[] pkgs = {"com.menghua.tempo", "com.menghua.ace5pro"};
        android.content.pm.PackageManager pm = getPackageManager();
        if (pm == null) return "";
        for (String pkg : pkgs) {
            try {
                if (pm.getLaunchIntentForPackage(pkg) != null) return pkg;
            } catch (Exception ignored) {}
        }
        return "";
    }

    private String buildEnvJson() {
        boolean root = hasRoot();
        String part = root ? detectPartition() : "";
        String slot = root ? slotSuffix() : "";
        String tempoAppPkg = findTempoLaunchPkg();
        boolean tempoModActive = false;
        String tempoModVer = "";
        boolean tempoOcRestore = false;
        int tempoOcStepHz = 0;
        String conflictOcMod = "";

        if (root) {
            String[] probe = sh(
                    "for d in /data/adb/modules/menghua_tempo /data/adb/modules/menghua_ace5pro; do " +
                    "if [ -d \"$d\" ] && [ ! -e \"$d/disable\" ] && [ ! -e \"$d/remove\" ]; then " +
                    "v=$(grep '^version=' \"$d/module.prop\" 2>/dev/null | head -n1 | cut -d= -f2-); " +
                    "c=\"$d/menghua_tempo.conf\"; [ -f \"$c\" ] || c=\"$d/menghua_ace5pro.conf\"; " +
                    "r=$(grep '^DISPLAY_OC_RESTORE_ENABLE=' \"$c\" 2>/dev/null | tail -n1 | cut -d= -f2-); " +
                    "s=$(grep '^DISPLAY_OC_STEP_HZ=' \"$c\" 2>/dev/null | tail -n1 | cut -d= -f2-); " +
                    "echo \"TEMPO|$v|$r|$s\"; break; fi; done; " +
                    "for m in /data/adb/modules/pkr110_pure_ko_oc /data/adb/modules/universal_display_oc; do " +
                    "if [ -d \"$m\" ] && [ ! -e \"$m/disable\" ] && [ ! -e \"$m/remove\" ]; then " +
                    "echo \"CONFLICT|$(basename \"$m\")\"; break; fi; done");
            if ("0".equals(probe[0]) && probe[1] != null) {
                for (String ln : probe[1].split("\n")) {
                    String t = ln.trim();
                    if (t.startsWith("TEMPO|")) {
                        tempoModActive = true;
                        String[] cols = t.split("\\|", -1);
                        if (cols.length > 1) tempoModVer = cols[1].trim();
                        if (cols.length > 2) tempoOcRestore = "1".equals(cols[2].trim());
                        if (cols.length > 3) {
                            try { tempoOcStepHz = Integer.parseInt(cols[3].trim()); }
                            catch (Exception ignored) {}
                        }
                    } else if (t.startsWith("CONFLICT|")) {
                        String[] cols = t.split("\\|", -1);
                        if (cols.length > 1)
                            conflictOcMod = cols[1].trim().replaceAll("[^A-Za-z0-9._-]", "");
                    }
                }
            }
        }

        StringBuilder sb = new StringBuilder("{");
        sb.append("\"root\":").append(root);
        sb.append(",\"model\":").append(q(Build.MODEL));
        sb.append(",\"release\":").append(q(Build.VERSION.RELEASE));
        sb.append(",\"partition\":").append(q(part));
        sb.append(",\"slot\":").append(q(slot));
        sb.append(",\"tempoApp\":").append(!tempoAppPkg.isEmpty());
        sb.append(",\"tempoMod\":").append(tempoModActive);
        sb.append(",\"tempoVer\":").append(q(tempoModVer));
        sb.append(",\"tempoOcRestore\":").append(tempoOcRestore);
        sb.append(",\"tempoOcStepHz\":").append(tempoOcStepHz);
        sb.append(",\"conflictOcMod\":").append(q(conflictOcMod));
        sb.append(",\"fromOta\":").append(otaFromMht);
        sb.append("}");
        return sb.toString();
    }

    private static String otaHintJson() {
        return "{\"msg\":" + q("已从「梦华萤律」OTA 自检联动拉起：建议先从本机当前槽位或新 OTA 包提取原版 DTBO，重新生成并刷入") + "}";
    }

    // ------------------------------------------------------------ 底层

    /** su 路径缓存：App 进程的 PATH 里没有 /system/bin，
     *  直接用 "su" 会报 ENOENT，必须用绝对路径并逐个探测。 */
    private volatile String suPath = null;
    /** 探测失败的时间戳，避免短时间内反复探测刷屏 */
    private volatile long suFailAt = 0;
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
        int code;
        try { code = p.waitFor(); } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("读取分区被中断");
        }
        if (code != 0) throw new IOException("读取分区失败（dd exit " + code + "）：" + part);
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
        int code;
        try { code = p.waitFor(); } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("写入分区被中断");
        }
        if (code != 0) throw new IOException("dd 写入分区失败（exit " + code + "）：" + sb.toString().trim());
        return sb.toString().trim();
    }

    /** 用 su 把内存数据保存到指定目录（目录必须为白名单内绝对路径） */
    private String saveToDownload(byte[] data, String name, String dir) throws IOException {
        String su = su();
        if (su == null) throw new IOException("找不到可用的 su");
        if (name == null || !name.matches("[A-Za-z0-9._-]+"))
            throw new IOException("非法文件名：" + name);
        if (dir == null || !dir.matches("/[A-Za-z0-9._/-]+"))
            throw new IOException("非法保存目录：" + dir);
        String[] mk = sh("mkdir -p '" + dir + "'");
        if (!"0".equals(mk[0]))
            throw new IOException("无法创建目录：" + dir + "（" + mk[1].trim() + "）");
        String path = dir + "/" + name;
        Process p;
        try {
            p = new ProcessBuilder(su, "-c",
                    "dd of='" + path + "' bs=4096 conv=fsync 2>&1").start();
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
        int code;
        try { code = p.waitFor(); } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("保存备份被中断");
        }
        if (code != 0) throw new IOException("备份写入失败（exit " + code + "）：" + sb.toString().trim());
        String[] st = sh("stat -c %s '" + path + "'");
        if (!"0".equals(st[0])) throw new IOException("无法校验备份文件大小：" + st[1].trim());
        long actual;
        try {
            actual = Long.parseLong(st[1].trim());
        } catch (Exception e) {
            throw new IOException("备份文件大小无法解析：" + st[1].trim());
        }
        if (actual != data.length)
            throw new IOException("备份文件大小校验失败：期望 " + data.length + " B，实际 " + actual + " B");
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
        int code;
        try { code = p.waitFor(); } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("读取备份被中断");
        }
        if (code != 0) throw new IOException("读取备份失败（exit " + code + "）：" + path);
        byte[] out = bos.toByteArray();
        if (out.length == 0) throw new IOException("读取备份失败：" + path);
        return out;
    }

    private boolean hasRoot() {
        return sh("id")[1].contains("uid=0");
    }

    private String slotSuffix() {
        String[] r = sh("getprop ro.boot.slot_suffix");
        String s = "0".equals(r[0]) ? r[1].trim() : "";
        if (s.isEmpty()) {
            r = sh("getprop ro.boot.slot");
            String sl = "0".equals(r[0]) ? r[1].trim() : "";
            if (!sl.isEmpty()) s = "_" + sl;
        }
        // 无 root 时 sh() 会返回错误文本，绝不能把它当成槽位
        return s.matches("_[A-Za-z0-9]+") ? s : "";
    }

    /** 本机是 A/B 分槽（dtbo_a / dtbo_b），必须按槽位拼路径 */
    private String detectPartition() {
        return partForSlot(slotSuffix());
    }

    /** 指定槽位对应的分区路径，不存在返回空串 */
    private String partForSlot(String slot) {
        if (!"_a".equals(slot) && !"_b".equals(slot)) return "";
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

    private static final Pattern BACKUP_NAME = Pattern.compile("^a5p_dtbo_backup_[0-9]+\\.img$");

    private static boolean validBackupName(String name) {
        return name != null && BACKUP_NAME.matcher(name).matches();
    }

    private static int clampInt(int v, int min, int max) {
        return v < min ? min : (v > max ? max : v);
    }

    private static boolean isProtocolPermutation(String s) {
        if (s == null) return false;
        String[] parts = s.split(",");
        if (parts.length != 4) return false;
        boolean[] seen = new boolean[5];
        for (String p : parts) {
            int v;
            try { v = Integer.parseInt(p.trim()); } catch (Exception e) { return false; }
            if (v < 1 || v > 4 || seen[v]) return false;
            seen[v] = true;
        }
        return true;
    }

    private long partitionSize(String part) throws IOException {
        String[] r = sh("blockdev --getsize64 " + part);
        if (!"0".equals(r[0]))
            throw new IOException("无法读取分区大小（" + part + "）：" + r[1].trim());
        try {
            long size = Long.parseLong(r[1].trim());
            if (size <= 0) throw new IOException("分区大小无效：" + size);
            return size;
        } catch (NumberFormatException e) {
            throw new IOException("分区大小无法解析：" + r[1].trim());
        }
    }

    private void requireTargetDevice() throws IOException {
        String model = Build.MODEL == null ? "" : Build.MODEL;
        String device = sh("getprop ro.product.device")[1].trim();
        if (!model.toUpperCase(Locale.US).contains("PKR110")
                && !device.toUpperCase(Locale.US).contains("PKR110")) {
            throw new IOException("机型校验失败：当前设备为 " + model + " / " + device + "，仅允许 PKR110");
        }
    }

    private void checkImageSize(String part, int imageLength) throws IOException {
        long partSize = partitionSize(part);
        if (imageLength > partSize)
            throw new IOException("镜像大小 " + imageLength + " B 超过分区大小 " + partSize + " B");
        if (imageLength != partSize)
            throw new IOException("镜像大小 " + imageLength + " B 与分区大小 " + partSize + " B 不一致，拒绝刷写");
    }

    private static String sha256(byte[] data) throws IOException {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(data);
            StringBuilder sb = new StringBuilder(d.length * 2);
            for (byte x : d) {
                String h = Integer.toHexString(x & 0xFF);
                if (h.length() == 1) sb.append('0');
                sb.append(h);
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("系统不支持 SHA-256");
        }
    }

    private String verifyAfterWrite(String part, byte[] written) throws IOException {
        byte[] back = readPartition(part);
        String want = sha256(written);
        String got = sha256(back);
        if (back.length != written.length || !want.equals(got)) {
            throw new IOException("刷入后回读校验失败：写入 " + written.length + " B / 回读 " + back.length
                    + " B，SHA-256 不一致");
        }
        return got;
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
        return JSONObject.quote(s);
    }

    private byte[] readUri(Uri uri) throws IOException {
        InputStream in = getContentResolver().openInputStream(uri);
        if (in == null) throw new IOException("无法打开文件");
        ByteArrayOutputStream bos = new ByteArrayOutputStream(32 * 1024 * 1024);
        byte[] buf = new byte[1 << 16];
        long total = 0;
        try {
            int n;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > MAX_URI_BYTES)
                    throw new IOException("文件过大（超过 64 MB 上限），拒绝载入");
                bos.write(buf, 0, n);
            }
        } finally {
            try { in.close(); } catch (Exception ignored) {}
        }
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
        long need = e.uncompressedSize + 64L * 1024 * 1024;
        if (e.uncompressedSize > 0 && getCacheDir().getUsableSpace() <= need)
            throw new IOException("缓存空间不足：需要至少 " + need + " B 可用空间");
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
            // Inflater(true) 传给 InflaterInputStream 时关闭流不会释放 native 内存
            try { inf.end(); } catch (Exception ignored) {}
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
            return buildEnvJson();
        }

        /** 重新检测 root（用户授权后点按钮触发） */
        @JavascriptInterface
        public String recheck() {
            resetSu();
            return buildEnvJson();
        }

        /** 同步原生状态栏/导航栏明暗主题 */
        @JavascriptInterface
        public void setDarkTheme(final boolean dark) {
            ui.post(new Runnable() {
                public void run() { applySystemBars(dark); }
            });
        }

        /** 原生剪贴板复制（规避 file:// WebView navigator.clipboard 权限限制） */
        @JavascriptInterface
        public boolean copyText(final String text) {
            if (text == null) return false;
            ui.post(new Runnable() {
                public void run() {
                    try {
                        android.content.ClipboardManager cm = (android.content.ClipboardManager)
                                getSystemService(CLIPBOARD_SERVICE);
                        if (cm != null) {
                            cm.setPrimaryClip(android.content.ClipData.newPlainText("萤律 DTBO", text));
                        }
                    } catch (Exception e) {
                        android.util.Log.w("A5P", "复制剪贴板失败: " + e.getMessage());
                    }
                }
            });
            return true;
        }

        /** 打开外部深链（如 coolmarket://），未安装目标客户端时自动回退网页链接 */
        @JavascriptInterface
        public boolean openLink(final String primaryUrl, final String fallbackUrl) {
            ui.post(new Runnable() {
                public void run() {
                    if (tryOpenExternal(primaryUrl)) return;
                    if (fallbackUrl != null && !fallbackUrl.equals(primaryUrl)) {
                        tryOpenExternal(fallbackUrl);
                    }
                }
            });
            return true;
        }

        /** 一键拉起配套「萤律」桌面端（未安装时跳转项目主页） */
        @JavascriptInterface
        public String openTempo() {
            final String pkg = findTempoLaunchPkg();
            if (!pkg.isEmpty()) {
                ui.post(new Runnable() {
                    public void run() {
                        try {
                            Intent li = getPackageManager().getLaunchIntentForPackage(pkg);
                            if (li != null) {
                                li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                                startActivity(li);
                            }
                        } catch (Exception e) {
                            android.util.Log.w("A5P", "拉起萤律失败: " + e.getMessage());
                        }
                    }
                });
                return "{\"ok\":true,\"via\":\"app\"}";
            }
            if (hasRoot()) {
                String[] r = sh("pm path com.menghua.tempo 2>/dev/null || pm path com.menghua.ace5pro 2>/dev/null");
                if ("0".equals(r[0]) && r[1] != null && r[1].contains("package:")) {
                    final String target = r[1].contains("com.menghua.tempo")
                            ? "com.menghua.tempo/.MainActivity"
                            : "com.menghua.ace5pro/.MainActivity";
                    sh("am start -n " + target + " >/dev/null 2>&1");
                    return "{\"ok\":true,\"via\":\"am\"}";
                }
            }
            ui.post(new Runnable() {
                public void run() {
                    handleNavigation("https://github.com/Menghua-ovo/menghua-tempo");
                }
            });
            return "{\"ok\":false,\"via\":\"web\"}";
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
        public void extract(final String slot) {
            if (!opBusy.compareAndSet(false, true)) {
                js("extractResult", BUSY_JSON);
                return;
            }
            new Thread(new Runnable() {
                public void run() {
                    try {
                        js("extractResult", extractInternal(slot));
                    } finally {
                        opBusy.set(false);
                    }
                }
            }).start();
        }

        private String extractInternal(String slot) {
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
                if (t.entries.length == 0)
                    return "{\"ok\":false,\"msg\":\"镜像没有 DTB 条目\"}";
                int ppsMax = -1;
                int ufcsOv = -1;
                String ocScheme = "stock";
                java.util.List<Integer> hz = new ArrayList<>();
                for (int ei = 0; ei < t.entries.length; ei++) {
                    DtboTool.Node root = DtboTool.parseFdt(img, t.entries[ei].off);
                    DtboTool.Node pps = DtboTool.nodeAtOrSearch(root, DtboTool.PPS_PATH);
                    DtboTool.Node ufcs = DtboTool.nodeAtOrSearch(root, DtboTool.UFCS_PATH);
                    int pm = pps == null ? -1 : val(pps, "oplus,curr_max_ma");
                    int uo = ufcs == null ? -1 : val(ufcs, "oplus,ufcs_ibat_over_third");
                    if (pm > ppsMax) ppsMax = pm;
                    if (uo > ufcsOv) ufcsOv = uo;
                    String sc = DtboTool.detectOcScheme(root);
                    if ("ad296".equals(sc)) ocScheme = "ad296";
                    else if ("standard".equals(sc) && "stock".equals(ocScheme)) ocScheme = "standard";
                    java.util.List<Integer> oneHz = DtboTool.listRefreshRates(root);
                    for (Integer h : oneHz)
                        if (h != null && !hz.contains(h)) hz.add(h);
                }
                java.util.Collections.sort(hz);
                StringBuilder sb = new StringBuilder("{");
                sb.append("\"ok\":true");
                sb.append(",\"size\":").append(img.length);
                sb.append(",\"total\":").append(t.total);
                sb.append(",\"entries\":").append(t.entries.length);
                sb.append(",\"ppsMax\":").append(ppsMax);
                sb.append(",\"ufcsOver\":").append(ufcsOv);
                sb.append(",\"pps5AUnlocked\":").append(ppsMax >= 5000);
                sb.append(",\"ufcs7AUnlocked\":").append(ufcsOv >= 7000);
                sb.append(",\"avbValid\":").append(ai.oldValid);
                sb.append(",\"avbMagic\":").append(q(ai.oldMagic));
                sb.append(",\"avbWillMove\":").append(ai.moved);
                sb.append(",\"ocScheme\":").append(q(ocScheme));
                sb.append(",\"hz\":[");
                for (int i = 0; i < hz.size(); i++) {
                    if (i > 0) sb.append(',');
                    sb.append(hz.get(i));
                }
                sb.append("],\"ocHz\":[");
                boolean firstOc = true;
                for (int i = 0; i < hz.size(); i++) {
                    if (hz.get(i) <= 120) continue;
                    if (!firstOc) sb.append(',');
                    firstOc = false;
                    sb.append(hz.get(i));
                }
                sb.append("]}");
                return sb.toString();
            } catch (Exception e) {
                return "{\"ok\":false,\"msg\":" + q("解析失败：" + e.getMessage()) + "}";
            }
        }

        /** 生成修改后的镜像（统一走 FDT 重建，支持阶梯行数变化） */
        @JavascriptInterface
        public void build(final String optsJson) {
            if (!opBusy.compareAndSet(false, true)) {
                js("buildResult", BUSY_JSON);
                return;
            }
            new Thread(new Runnable() {
                public void run() {
                    try {
                        js("buildResult", buildInternal(optsJson));
                    } finally {
                        opBusy.set(false);
                    }
                }
            }).start();
        }

        private String buildInternal(String optsJson) {
            byte[] base = curImg;
            byte[] orig = origImg;
            if (base == null) return "{\"ok\":false,\"msg\":\"还没有选择镜像\"}";
            try {
                DtboTool.Table t = DtboTool.parseTable(base);
                DtboTool.Node[] trees = new DtboTool.Node[t.entries.length];
                for (int i = 0; i < trees.length; i++)
                    trees[i] = DtboTool.parseFdt(base, t.entries[i].off);

                JSONObject jo = new JSONObject(optsJson == null ? "{}" : optsJson);
                DtboTool.Options o = new DtboTool.Options();
                o.preset = jo.optString("preset", "aggressive");
                o.pps5A = jo.optBoolean("pps5A", true);
                o.ufcs7A = jo.optBoolean("ufcs7A", true);
                o.ppsA = clampInt(jo.optInt("ppsA", 4500), 1000, 5000);
                o.ppsB = clampInt(jo.optInt("ppsB", 3500), 1000, 5000);
                o.ppsC = clampInt(jo.optInt("ppsC", 3000), 1000, 5000);
                o.ppsD = clampInt(jo.optInt("ppsD", 2000), 1000, 5000);
                o.knee = clampInt(jo.optInt("knee", 4470), 4200, 4520);
                o.term = clampInt(jo.optInt("term", 4500), 4400, 4550);
                if (o.knee > o.term) o.knee = o.term;
                o.svcOn = jo.optBoolean("svcOn", false);
                o.svcA = clampInt(jo.optInt("svcA", 50), 5, 91);
                o.svcB = clampInt(jo.optInt("svcB", 38), 5, 91);
                o.svcC = clampInt(jo.optInt("svcC", 25), 5, 91);
                o.tempOffset = clampInt(jo.optInt("tempOffset", 0), -4, 4);
                o.dtb0 = jo.optBoolean("dtb0", true);
                o.dtb1 = jo.optBoolean("dtb1", true);
                String ord = jo.optString("protocolOrder", "").trim();
                if (!ord.isEmpty()) {
                    if (!isProtocolPermutation(ord))
                        return "{\"ok\":false,\"msg\":\"协议顺序必须为 1,2,3,4 的合法全排列\"}";
                    o.protocolOrder = ord;
                } else {
                    o.protocolOrder = null;
                }

                boolean doCharge = !"none".equals(jo.optString("charge", "on"));
                boolean doOc = jo.optBoolean("oc", false);
                String ocMode = "ad296".equals(jo.optString("ocMode", "standard")) ? "ad296" : "standard";
                int oscConst = jo.optInt("oscConst", 16770);
                if (oscConst != 17250) oscConst = 16770;
                int maxAllowedHz = "ad296".equals(ocMode) ? ((oscConst + 38) / 0x4D) : 200;
                int minAllowedHz = "ad296".equals(ocMode) ? 60 : 30;

                JSONArray hzArr = jo.optJSONArray("hz");
                int[] hzList = new int[hzArr == null ? 0 : hzArr.length()];
                for (int i = 0; i < hzList.length; i++) hzList[i] = hzArr.optInt(i, 0);

                if (!doCharge && !doOc)
                    return "{\"ok\":false,\"msg\":\"请至少选择一项要做的改动\"}";
                if (doOc && hzList.length == 0)
                    return "{\"ok\":false,\"msg\":\"刷新率档位为空，请填写目标刷新率\"}";
                for (int hz : hzList) {
                    if (hz < minAllowedHz || hz > maxAllowedHz)
                        return "{\"ok\":false,\"msg\":" + q("刷新率档位超出当前模式安全范围（"
                                + minAllowedHz + "–" + maxAllowedHz + " Hz）：" + hz) + "}";
                }
                if (!o.dtb0 && !o.dtb1)
                    return "{\"ok\":false,\"msg\":\"至少选择一个目标 DTB\"}";

                List<String> log = new ArrayList<>();
                List<String> uniqWarnings = new ArrayList<>();
                int changed = 0;
                int ocAdded = 0, ocUpdated = 0, ocSkipped = 0;


                for (int i = 0; i < trees.length; i++) {
                    // 兼容任意数量条目：单条目时任一开关即处理；多条目时首个看 dtb0、其余看 dtb1
                    boolean sel = (trees.length == 1) ? (o.dtb0 || o.dtb1)
                            : (i == 0 ? o.dtb0 : o.dtb1);
                    if (!sel) { log.add("DTB" + i + " 按要求跳过"); continue; }

                    if (doCharge) {
                        int c = DtboTool.applyCharge(trees[i], o, log);
                        changed += c;
                        log.add("DTB" + i + " 充电改动 " + c + " 处");
                    }
                    if (doOc) {
                        DtboTool.OcResult r = "ad296".equals(ocMode)
                                ? DtboTool.applyAd296Overclock(trees[i], hzList, oscConst)
                                : DtboTool.addRefreshRates(trees[i], hzList);
                        ocAdded += r.added;
                        ocUpdated += r.updated;
                        ocSkipped += r.skipped;
                        for (String w : r.warnings) {
                            log.add("DTB" + i + " " + w);
                            if (w != null && !uniqWarnings.contains(w)) uniqWarnings.add(w);
                        }
                        log.add("DTB" + i + ("ad296".equals(ocMode) ? " [超限AD296] " : " [标准ADFR] ")
                                + "超频新增 " + r.added + " 档、更新 " + r.updated + " 档"
                                + (r.skipped > 0 ? "、跳过 " + r.skipped + " 档" : ""));
                    }
                }

                if (changed == 0 && ocAdded == 0 && ocUpdated == 0)

                    return "{\"ok\":false,\"msg\":\"没有产生任何改动（可能已是目标状态）\"}";

                byte[] out = DtboTool.packImage(base, trees, t);

                boolean avbFixed = false;
                DtboTool.AvbInfo ai = DtboTool.inspectAvb(out);
                DtboTool.Table tBuilt = DtboTool.parseTable(out);
                int foot = out.length - 64;
                boolean needFixAvb = !ai.oldValid || ai.moved
                        || DtboTool.rd64(out, foot + 12) != tBuilt.total;
                if (needFixAvb) {
                    byte[] vbSrc = null;
                    if (!ai.oldValid) {
                        DtboTool.AvbInfo as = DtboTool.inspectAvb(base);
                        if (as.oldValid) {
                            vbSrc = new byte[as.vbsz];
                            System.arraycopy(base, as.oldOff, vbSrc, 0, as.vbsz);
                        } else if (orig != null) {
                            DtboTool.AvbInfo ao = DtboTool.inspectAvb(orig);
                            if (ao.oldValid) {
                                vbSrc = new byte[ao.vbsz];
                                System.arraycopy(orig, ao.oldOff, vbSrc, 0, ao.vbsz);
                            }
                        }
                        if (vbSrc == null)
                            return "{\"ok\":false,\"msg\":" + q("该镜像 vbmeta 已损坏且无可用来源，请先提取本机再试") + "}";
                    }
                    DtboTool.fixAvb(out, vbSrc);
                    avbFixed = true;
                }

                outImg = out;

                // 自动保存一份到 Download，避免用户忘了保存导致白做
                String autoSaved = "";
                try {
                    String stamp = new java.text.SimpleDateFormat("yyyyMMdd_HHmmss",
                            java.util.Locale.US).format(new java.util.Date());
                    autoSaved = saveToDownload(out, "ace5pro_dtbo_" + stamp + ".img", "/sdcard/Download");
                    log.add("已自动保存");
                } catch (Exception e) {
                    log.add("自动保存失败：" + e.getMessage());
                }

                DtboTool.AvbInfo after = DtboTool.inspectAvb(out);
                DtboTool.Table tAfter = DtboTool.parseTable(out);

                StringBuilder sb = new StringBuilder("{");
                sb.append("\"ok\":true");
                sb.append(",\"changed\":").append(changed);
                sb.append(",\"ocAdded\":").append(ocAdded);
                sb.append(",\"ocUpdated\":").append(ocUpdated);
                sb.append(",\"ocSkipped\":").append(ocSkipped);
                sb.append(",\"total\":").append(tAfter.total);
                sb.append(",\"size\":").append(out.length);
                sb.append(",\"avbNewOff\":").append(after.newOff);
                sb.append(",\"avbFixed\":").append(avbFixed);
                sb.append(",\"avbValid\":").append(after.oldValid);
                sb.append(",\"savedTo\":").append(q(autoSaved));
                {
                    java.util.TreeSet<Integer> gotHz = new java.util.TreeSet<>();
                    for (DtboTool.Node tr : trees) {
                        if (tr == null) continue;
                        gotHz.addAll(DtboTool.listRefreshRates(tr));
                    }
                    StringBuilder hb = new StringBuilder();
                    for (Integer h : gotHz) {
                        if (hb.length() > 0) hb.append('/');
                        hb.append(h);
                    }
                    sb.append(",\"hzAfter\":").append(q(hb.toString()));
                }
                sb.append(",\"ocMode\":").append(q(ocMode));
                sb.append(",\"warnings\":[");
                for (int wi = 0; wi < uniqWarnings.size(); wi++) {
                    if (wi > 0) sb.append(',');
                    sb.append(q(uniqWarnings.get(wi)));
                }
                sb.append("]");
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
        public void flash(final String slot) {
            if (!opBusy.compareAndSet(false, true)) {
                js("flashResult", BUSY_JSON);
                return;
            }
            new Thread(new Runnable() {
                public void run() {
                    try {
                        js("flashResult", flashInternal(slot));
                    } finally {
                        opBusy.set(false);
                    }
                }
            }).start();
        }

        private String flashInternal(String slot) {
            byte[] out = outImg;
            if (!hasRoot()) return "{\"ok\":false,\"msg\":\"没有 root 权限\"}";
            if (out == null) return "{\"ok\":false,\"msg\":\"还没有生成镜像\"}";
            String part = partForSlot(slot);
            if (part.isEmpty()) return "{\"ok\":false,\"msg\":" + q("找不到分区 dtbo" + slot) + "}";
            String backup = "";
            try {
                requireTargetDevice();
                checkImageSize(part, out.length);
                // 先备份目标分区
                String bakName = "a5p_dtbo_backup_" + System.currentTimeMillis() + ".img";
                backup = saveToDownload(readPartition(part), bakName, BACKUP_DIR);
                String ddOut = writePartition(part, out);
                String sha = verifyAfterWrite(part, out);
                return "{\"ok\":true,\"msg\":" + q(ddOut) + ",\"backup\":" + q(backup)
                        + ",\"partition\":" + q(part) + ",\"slot\":" + q(slot)
                        + ",\"sha256\":" + q(sha) + "}";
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
            String[] r = sh("ls -1 '" + BACKUP_DIR + "/' 2>/dev/null | grep -E '^a5p_dtbo_backup_[0-9]+\\.img$' | sort -r | head -12");
            StringBuilder sb = new StringBuilder("{\"ok\":true,\"items\":[");
            boolean first = true;
            for (String line : r[1].split("\n")) {
                String name = line.trim();
                if (!validBackupName(name)) continue;
                String szOut = sh("stat -c %s '" + BACKUP_DIR + "/" + name + "' 2>/dev/null")[1].trim();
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
        public void restore(final String name, final String slot) {
            if (!opBusy.compareAndSet(false, true)) {
                js("restoreResult", BUSY_JSON);
                return;
            }
            new Thread(new Runnable() {
                public void run() {
                    try {
                        js("restoreResult", restoreInternal(name, slot));
                    } finally {
                        opBusy.set(false);
                    }
                }
            }).start();
        }

        private String restoreInternal(String name, String slot) {
            if (!hasRoot()) return "{\"ok\":false,\"msg\":\"没有 root 权限\"}";
            if (!validBackupName(name))
                return "{\"ok\":false,\"msg\":\"非法备份文件名\"}";
            String part = partForSlot(slot);
            if (part.isEmpty()) return "{\"ok\":false,\"msg\":" + q("找不到分区 dtbo" + slot) + "}";
            try {
                requireTargetDevice();
                String path = BACKUP_DIR + "/" + name;
                byte[] b = readFileViaSu(path);
                if (!DtboTool.looksLikeDtbo(b))
                    return "{\"ok\":false,\"msg\":\"该备份不是有效的 DTBO 镜像\"}";
                checkImageSize(part, b.length);
                String ddOut = writePartition(part, b);
                String sha = verifyAfterWrite(part, b);
                return "{\"ok\":true,\"msg\":" + q(ddOut) + ",\"size\":" + b.length
                        + ",\"slot\":" + q(slot) + ",\"sha256\":" + q(sha) + "}";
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
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent != null && "mht_ota".equals(intent.getStringExtra("from"))) {
            otaFromMht = true;
            otaHintShown = false;
            if (web != null) {
                otaHintShown = true;
                js("otaHint", otaHintJson());
            }
        }
    }

    @Override
    protected void onDestroy() {
        if (web != null) {
            try { web.removeJavascriptInterface("AB"); } catch (Exception ignored) {}
            try { web.stopLoading(); } catch (Exception ignored) {}
            try { web.destroy(); } catch (Exception ignored) {}
            web = null;
        }
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (web != null && web.canGoBack()) { web.goBack(); return; }
        super.onBackPressed();
    }
}
