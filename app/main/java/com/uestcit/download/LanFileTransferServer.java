package com.uestcit.download;

import android.util.Log;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.URLDecoder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 局域网在线文件管理器：手机连车机热点后，浏览器打开本服务即可浏览/上传/下载/管理
 * 车机整个外部存储（受黑名单保护）。复用 {@link LanApkReceiveServer} 的 token + ServerSocket
 * 架构，换 8766 端口，与扫码传 APK 互不干扰。
 *
 * <p>接口：
 * <ul>
 *   <li>GET  /?t=token                     文件管理器网页</li>
 *   <li>GET  /api/list?t=token&p=路径       目录列表（JSON）</li>
 *   <li>GET  /api/dl?t=token&p=路径         下载文件（二进制）</li>
 *   <li>POST /api/up?t=token&p=路径         上传文件（octet-stream + X-File-Name）</li>
 *   <li>POST /api/mkdir?t=token&p=路径      新建目录（表单 name=name）</li>
 *   <li>POST /api/delete?t=token&p=路径     删除文件/目录（表单 name=name）</li>
 * </ul>
 * 退出页面调用 {@link #stop()} 即停服。
 */
final class LanFileTransferServer {

    private static final String TAG = "LanFileXfer";
    static final int DEFAULT_PORT = 8766;
    private static final long MAX_BYTES = 1024L * 1024L * 1024L; // 1GiB
    private static final Charset UTF8 = StandardCharsets.UTF_8;

    interface Listener {
        void onStatus(String line);
    }

    private final File root;
    private final Listener listener;
    private final String token;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private ServerSocket serverSocket;
    private ExecutorService pool;
    private volatile int boundPort = -1;
    /** 网页主题与 App 一致；初始目录固定为扫码上传的下载目录，根目录按钮仍可回根。 */
    private volatile boolean night = true;
    private volatile String initialRel = "";
    /** 允许网页访问的应用私有目录（下载/备份），其余 Android/data 仍受保护。 */
    private volatile String[] openRels = new String[0];
    /** 网页「复制」暂存的相对路径（仅内存，页面服务停止即失效）。 */
    private volatile String clipboardRel;

    LanFileTransferServer(File root, Listener listener) {
        this.root = root;
        this.listener = listener;
        this.token = randomToken(8);
        Log.i(TAG, "根目录: " + root.getAbsolutePath()
                + " 存在=" + root.exists() + " 可读=" + root.canRead()
                + " 子项=" + (root.list() == null ? "null" : root.list().length));
    }

    String token() {
        return token;
    }

    void setNight(boolean night) {
        this.night = night;
    }

    void setInitialRel(String rel) {
        this.initialRel = rel == null ? "" : rel;
    }

    void setOpenRels(String... rels) {
        this.openRels = rels == null ? new String[0] : rels.clone();
    }

    int port() {
        return boundPort;
    }

    String buildUrl(String lanIp) {
        return "http://" + lanIp + ":" + boundPort + "/?t=" + token;
    }

    synchronized void start() throws IOException {
        if (running.get()) {
            return;
        }
        serverSocket = new ServerSocket(DEFAULT_PORT);
        boundPort = serverSocket.getLocalPort();
        running.set(true);
        pool = Executors.newCachedThreadPool();
        pool.execute(this::acceptLoop);
        Log.i(TAG, "文件服务 http://*:" + boundPort + "/?t=" + token);
        notifyStatus("文件服务监听 :" + boundPort + "（访问码 " + token + "）");
    }

    synchronized void stop() {
        running.set(false);
        if (serverSocket != null) {
            try {
                serverSocket.close();
            } catch (IOException ignored) {
                // ignore
            }
            serverSocket = null;
        }
        if (pool != null) {
            pool.shutdownNow();
            pool = null;
        }
        boundPort = -1;
    }

    private void acceptLoop() {
        while (running.get()) {
            try {
                Socket s = serverSocket.accept();
                pool.execute(() -> handleClient(s));
            } catch (SocketException e) {
                if (running.get()) {
                    Log.w(TAG, "accept: " + e.getMessage());
                }
                break;
            } catch (IOException e) {
                if (running.get()) {
                    Log.w(TAG, "accept io: " + e.getMessage());
                }
            }
        }
    }

    private void handleClient(Socket socket) {
        try (Socket s = socket;
             InputStream in = new BufferedInputStream(s.getInputStream());
             OutputStream out = new BufferedOutputStream(s.getOutputStream())) {
            String requestLine = readLine(in);
            if (requestLine == null || requestLine.isEmpty()) {
                return;
            }
            String[] parts = requestLine.split(" ");
            if (parts.length < 2) {
                writeText(out, 400, "Bad Request");
                return;
            }
            String method = parts[0].toUpperCase(Locale.US);
            String pathQuery = parts[1];
            Headers headers = readHeaders(in);

            // 标准 HTTP：客户端可能先发 Expect: 100-continue 等待许可再传 body，
            // 不响应会导致上传死锁（curl 会带此头，浏览器 fetch 一般不带）
            String expect = headers.get("expect");
            if (expect != null && expect.toLowerCase(Locale.US).contains("100-continue")) {
                out.write("HTTP/1.1 100 Continue\r\n\r\n"
                        .getBytes(StandardCharsets.ISO_8859_1));
                out.flush();
            }

            String path = pathQuery;
            String query = "";
            int q = pathQuery.indexOf('?');
            if (q >= 0) {
                path = pathQuery.substring(0, q);
                query = pathQuery.substring(q + 1);
            }
            // 二维码传 APK 页也经 8766 代理：模拟器上只需转发一个端口即可测试两个功能，
            // 真实车机的 8765 热点扫码方式保持不变。
            boolean apkProxy = path.equals("/apk") || path.equals("/apk/")
                    || path.equals("/xfer") || path.equals("/xfer/")
                    || path.equals("/apk/upload");
            if (apkProxy) {
                LanApkReceiveServer apkServer = LanApkReceiveServer.active();
                if (apkServer != null) {
                    apkServer.serveProxy(method, path, query, headers.asMap(), in, out);
                } else {
                    writeText(out, 404, "二维码传 APK 服务未启动");
                }
                return;
            }

            String reqToken = param(query, "t");
            if (reqToken == null) {
                reqToken = headers.get("x-token");
            }
            if (!token.equals(reqToken)) {
                writeText(out, 403, "Forbidden");
                return;
            }

            if ("GET".equals(method) && (path.equals("/") || path.equals("/index.html"))) {
                writeRaw(out, 200, "text/html; charset=utf-8", pageHtml().getBytes(UTF8));
                return;
            }
            if ("GET".equals(method) && path.equals("/api/list")) {
                handleList(param(query, "p"), out);
                return;
            }
            if ("GET".equals(method) && path.equals("/api/dl")) {
                handleDownload(param(query, "p"), headers, out);
                return;
            }
            if ("POST".equals(method) && path.equals("/api/up")) {
                handleUpload(param(query, "p"), headers, in, out);
                return;
            }
            if ("POST".equals(method) && path.equals("/api/mkdir")) {
                String body = readBody(headers, in);
                String name = formValue(body, "name");
                handleMkdir(param(query, "p"), name, out);
                return;
            }
            if ("POST".equals(method) && path.equals("/api/delete")) {
                String body = readBody(headers, in);
                String name = formValue(body, "name");
                handleDelete(param(query, "p"), name, out);
                return;
            }
            if ("GET".equals(method) && path.equals("/api/view")) {
                handleView(param(query, "p"), out);
                return;
            }
            if ("GET".equals(method) && path.equals("/api/clip")) {
                writeJson(out, "{\"ok\":true,\"path\":"
                        + json(clipboardRel == null ? "" : clipboardRel) + "}");
                return;
            }
            if ("POST".equals(method) && path.equals("/api/rename")) {
                String body = readBody(headers, in);
                handleRename(param(query, "p"), formValue(body, "from"),
                        formValue(body, "to"), out);
                return;
            }
            if ("POST".equals(method) && path.equals("/api/copy")) {
                String body = readBody(headers, in);
                handleCopy(param(query, "p"), formValue(body, "name"), out);
                return;
            }
            if ("POST".equals(method) && path.equals("/api/paste")) {
                handlePaste(param(query, "p"), out);
                return;
            }
            writeText(out, 404, "Not Found");
        } catch (Exception e) {
            Log.w(TAG, "client: " + e.getMessage());
            notifyStatus("请求失败: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ 目录列表

    private void handleList(String rel, OutputStream out) throws IOException {
        File dir = resolve(rel);
        if (dir == null || !dir.exists() || !dir.isDirectory()) {
            writeJson(out, "{\"ok\":false,\"msg\":\"目录不存在或被保护\"}");
            return;
        }
        File[] children = dir.listFiles();
        List<File> list = new ArrayList<>();
        if (children != null) {
            for (File f : children) {
                if (isProtected(f)) {
                    continue;
                }
                list.add(f);
            }
        }
        list.sort((a, b) -> {
            if (a.isDirectory() != b.isDirectory()) {
                return a.isDirectory() ? -1 : 1;
            }
            return a.getName().compareToIgnoreCase(b.getName());
        });

        StringBuilder sb = new StringBuilder("{\"ok\":true,\"path\":");
        appendJson(sb, displayRel(dir));
        sb.append(",\"parent\":");
        File parent = dir.getParentFile();
        String parentRel = parent == null ? null : displayRel(parent);
        appendJson(sb, parentRel);
        sb.append(",\"items\":[");
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA);
        for (int i = 0; i < list.size(); i++) {
            File f = list.get(i);
            if (i > 0) {
                sb.append(',');
            }
            sb.append("{\"n\":");
            appendJson(sb, f.getName());
            sb.append(",\"d\":").append(f.isDirectory() ? "true" : "false");
            sb.append(",\"sys\":").append(isSystemManagedDir(f) ? "true" : "false");
            sb.append(",\"s\":").append(f.isDirectory() ? 0 : f.length());
            sb.append(",\"m\":");
            appendJson(sb, fmt.format(new Date(f.lastModified())));
            sb.append('}');
        }
        sb.append("]}");
        writeJson(out, sb.toString());
    }

    // ------------------------------------------------------------------ 下载

    private void handleDownload(String rel, Headers headers, OutputStream out)
            throws IOException {
        File f = resolve(rel);
        if (f == null || !f.exists() || !f.isFile() || isProtected(f)) {
            writeText(out, 404, "文件不存在或被保护");
            return;
        }
        long len = f.length();
        long rangeStart = 0;
        String range = headers.get("range");
        if (range != null && range.startsWith("bytes=")) {
            try {
                String v = range.substring(6).split("-")[0].trim();
                rangeStart = Long.parseLong(v);
            } catch (Exception ignored) {
                rangeStart = 0;
            }
        }
        byte[] nameBytes = f.getName().getBytes(UTF8);
        StringBuilder sb = new StringBuilder();
        if (rangeStart > 0 && rangeStart < len) {
            long remain = len - rangeStart;
            sb.append("HTTP/1.1 206 Partial Content\r\n")
                    .append("Content-Type: application/octet-stream\r\n")
                    .append("Content-Length: ").append(remain).append("\r\n")
                    .append("Content-Range: bytes ").append(rangeStart).append('-')
                    .append(len - 1).append('/').append(len).append("\r\n")
                    .append("Accept-Ranges: bytes\r\n")
                    .append("Content-Disposition: attachment; filename*=UTF-8''");
            for (byte b : nameBytes) {
                sb.append((char) (b & 0xFF));
            }
            sb.append("\r\nConnection: close\r\n\r\n");
        } else {
            sb.append("HTTP/1.1 200 OK\r\n")
                    .append("Content-Type: application/octet-stream\r\n")
                    .append("Content-Length: ").append(len).append("\r\n")
                    .append("Accept-Ranges: bytes\r\n")
                    .append("Content-Disposition: attachment; filename*=UTF-8''");
            for (byte b : nameBytes) {
                sb.append((char) (b & 0xFF));
            }
            sb.append("\r\nConnection: close\r\n\r\n");
        }
        // 头必须用 ISO-8859-1 字节写出（上面按字节拼的字符正好 1:1）
        out.write(sb.toString().getBytes(StandardCharsets.ISO_8859_1));
        try (InputStream fis = new BufferedInputStream(new FileInputStream(f))) {
            if (rangeStart > 0) {
                fis.skip(rangeStart);
            }
            byte[] buf = new byte[65536];
            int n;
            while ((n = fis.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
        }
        out.flush();
    }

    // ------------------------------------------------------------------ 上传

    private void handleUpload(String rel, Headers headers, InputStream in, OutputStream out)
            throws IOException {
        String name = headers.get("x-file-name");
        if (name != null && !name.isEmpty()) {
            try {
                name = URLDecoder.decode(name, "UTF-8");
            } catch (Exception ignored) {
                // keep raw
            }
        }
        if (name == null || name.isEmpty()) {
            writeJson(out, "{\"ok\":false,\"msg\":\"缺少文件名\"}");
            return;
        }
        name = sanitizeName(name);
        File dir = resolve(rel);
        if (dir == null || !dir.exists() || !dir.isDirectory()) {
            writeJson(out, "{\"ok\":false,\"msg\":\"目标目录不存在或被保护\"}");
            return;
        }
        // 必须按 Content-Length 精确读取：浏览器 fetch 走 keep-alive，
        // 若用 while(in.read()>0) 等 EOF，请求体读完后会一直阻塞，页面永远停在「上传中」。
        long len = parseLong(headers.get("content-length"), -1);
        // len==0 是合法空文件（例如空的 txt），不能当成「缺少 Content-Length」
        if (len < 0) {
            writeJson(out, "{\"ok\":false,\"msg\":\"缺少 Content-Length\"}");
            return;
        }
        if (len > MAX_BYTES) {
            writeJson(out, "{\"ok\":false,\"msg\":\"文件超过 1GB 上限\"}");
            return;
        }
        File dest = new File(dir, name);
        if (isProtected(dest) || !withinRoot(dest)) {
            writeJson(out, "{\"ok\":false,\"msg\":\"目标被保护\"}");
            return;
        }
        File tmp = File.createTempFile("fx-", ".bin", dir);
        try {
            byte[] buf = new byte[65536];
            long left = len;
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                while (left > 0) {
                    int n = in.read(buf, 0, (int) Math.min(buf.length, left));
                    if (n < 0) {
                        break;
                    }
                    fos.write(buf, 0, n);
                    left -= n;
                }
            }
            if (left > 0) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
                writeJson(out, "{\"ok\":false,\"msg\":\"上传数据不完整\"}");
                return;
            }
            if (dest.exists()) {
                //noinspection ResultOfMethodCallIgnored
                dest.delete();
            }
            if (!tmp.renameTo(dest)) {
                copyFile(tmp, dest);
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
            notifyStatus("已上传: " + dest.getName());
            writeJson(out, "{\"ok\":true,\"name\":" + json(name) + "}");
        } catch (Exception e) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            throw e;
        }
    }

    // ------------------------------------------------------------------ 新建/删除

    private void handleMkdir(String rel, String name, OutputStream out) throws IOException {
        if (name == null || name.isEmpty()) {
            writeJson(out, "{\"ok\":false,\"msg\":\"缺少名称\"}");
            return;
        }
        name = sanitizeName(name);
        File dir = resolve(rel);
        if (dir == null || !dir.exists() || !dir.isDirectory()) {
            writeJson(out, "{\"ok\":false,\"msg\":\"目标目录不存在或被保护\"}");
            return;
        }
        File target = new File(dir, name);
        if (isProtected(target) || !withinRoot(target) || target.exists()) {
            writeJson(out, "{\"ok\":false,\"msg\":\"无法创建：已存在或被保护\"}");
            return;
        }
        boolean ok = target.mkdirs();
        notifyStatus(ok ? "已建目录: " + name : "建目录失败");
        writeJson(out, ok ? "{\"ok\":true}" : "{\"ok\":false,\"msg\":\"创建失败\"}");
    }

    private void handleDelete(String rel, String name, OutputStream out) throws IOException {
        if (name == null || name.isEmpty()) {
            writeJson(out, "{\"ok\":false,\"msg\":\"缺少名称\"}");
            return;
        }
        File dir = resolve(rel);
        if (dir == null || !dir.exists() || !dir.isDirectory()) {
            writeJson(out, "{\"ok\":false,\"msg\":\"目录不存在或被保护\"}");
            return;
        }
        File target = new File(dir, name);
        if (isProtected(target) || isSystemManagedDir(target)
                || !withinRoot(target) || !target.exists()) {
            writeJson(out, "{\"ok\":false,\"msg\":\"目标不存在或被保护\"}");
            return;
        }
        boolean ok = deleteRecursive(target);
        notifyStatus(ok ? "已删除: " + name : "删除失败");
        writeJson(out, ok ? "{\"ok\":true}" : "{\"ok\":false,\"msg\":\"删除失败\"}");
    }

    private static boolean deleteRecursive(File f) {
        if (f.isDirectory()) {
            File[] children = f.listFiles();
            if (children != null) {
                for (File c : children) {
                    if (!deleteRecursive(c)) {
                        return false;
                    }
                }
            }
        }
        return f.delete();
    }

    private static void copyFile(File src, File dst) throws IOException {
        try (InputStream in = new BufferedInputStream(new FileInputStream(src));
             OutputStream out = new BufferedOutputStream(new FileOutputStream(dst))) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
        }
    }

    // ------------------------------------------------------------------ 在线查看 / 重命名 / 复制粘贴

    /** 以 inline 方式返回文件内容，浏览器可直接查看文本、图片、PDF。 */
    private void handleView(String rel, OutputStream out) throws IOException {
        File f = resolve(rel);
        if (f == null || !f.exists() || !f.isFile() || isProtected(f)) {
            writeText(out, 404, "文件不存在或被保护");
            return;
        }
        StringBuilder sb = new StringBuilder("HTTP/1.1 200 OK\r\n")
                .append("Content-Type: ").append(contentType(f.getName())).append("\r\n")
                .append("Content-Length: ").append(f.length()).append("\r\n")
                .append("Content-Disposition: inline; filename*=UTF-8''");
        for (byte b : f.getName().getBytes(UTF8)) {
            sb.append((char) (b & 0xFF));
        }
        sb.append("\r\nConnection: close\r\n\r\n");
        out.write(sb.toString().getBytes(StandardCharsets.ISO_8859_1));
        try (InputStream fis = new BufferedInputStream(new FileInputStream(f))) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = fis.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
        }
        out.flush();
    }

    private void handleRename(String rel, String from, String to, OutputStream out)
            throws IOException {
        if (from == null || to == null || from.isEmpty() || to.isEmpty()) {
            writeJson(out, "{\"ok\":false,\"msg\":\"缺少名称\"}");
            return;
        }
        to = sanitizeName(to);
        File dir = resolve(rel);
        if (dir == null || !dir.exists() || !dir.isDirectory()) {
            writeJson(out, "{\"ok\":false,\"msg\":\"目录不存在或被保护\"}");
            return;
        }
        File src = new File(dir, from);
        File dst = new File(dir, to);
        if (!withinRoot(src) || !withinRoot(dst) || isProtected(src)
                || isProtected(dst) || isSystemManagedDir(src) || isSystemManagedDir(dst)
                || !src.exists() || dst.exists()) {
            writeJson(out, "{\"ok\":false,\"msg\":\"无法重命名：目标已存在或被保护\"}");
            return;
        }
        boolean ok = src.renameTo(dst);
        notifyStatus(ok ? "已重命名: " + from + " → " + to : "重命名失败");
        writeJson(out, ok ? "{\"ok\":true}" : "{\"ok\":false,\"msg\":\"重命名失败\"}");
    }

    private void handleCopy(String rel, String name, OutputStream out) throws IOException {
        File dir = resolve(rel);
        if (name == null || name.isEmpty() || dir == null || !dir.isDirectory()) {
            writeJson(out, "{\"ok\":false,\"msg\":\"目录不存在或被保护\"}");
            return;
        }
        File src = new File(dir, name);
        if (!src.exists() || !withinRoot(src) || isProtected(src)) {
            writeJson(out, "{\"ok\":false,\"msg\":\"无法复制：目标被保护\"}");
            return;
        }
        clipboardRel = displayRel(src);
        notifyStatus("已复制: " + name);
        writeJson(out, "{\"ok\":true,\"name\":" + json(name) + "}");
    }

    private void handlePaste(String rel, OutputStream out) throws IOException {
        if (clipboardRel == null || clipboardRel.isEmpty()) {
            writeJson(out, "{\"ok\":false,\"msg\":\"剪贴板为空，请先复制\"}");
            return;
        }
        File src = resolve(clipboardRel);
        File dir = resolve(rel);
        if (src == null || !src.exists() || dir == null || !dir.isDirectory()) {
            writeJson(out, "{\"ok\":false,\"msg\":\"源或目标目录不存在\"}");
            return;
        }
        String base = src.getName();
        File dst = new File(dir, base);
        if (dst.exists()) {
            for (int i = 1; i <= 99; i++) {
                int dot = base.lastIndexOf('.');
                String alt = dot > 0
                        ? base.substring(0, dot) + " (" + i + ")" + base.substring(dot)
                        : base + " (" + i + ")";
                dst = new File(dir, alt);
                if (!dst.exists()) {
                    break;
                }
            }
        }
        if (!withinRoot(dst) || isProtected(dst)) {
            writeJson(out, "{\"ok\":false,\"msg\":\"目标被保护\"}");
            return;
        }
        copyRecursive(src, dst);
        // 粘贴是一次性操作：成功后清空剪贴板，避免「粘贴」按钮一直可点、无限复制。
        clipboardRel = null;
        notifyStatus("已粘贴: " + dst.getName());
        writeJson(out, "{\"ok\":true,\"name\":" + json(dst.getName()) + "}");
    }

    private void copyRecursive(File src, File dst) throws IOException {
        if (src.isDirectory()) {
            if (!dst.exists() && !dst.mkdirs()) {
                throw new IOException("创建目录失败");
            }
            File[] children = src.listFiles();
            if (children != null) {
                for (File c : children) {
                    if (!isProtected(c)) {
                        copyRecursive(c, new File(dst, c.getName()));
                    }
                }
            }
        } else {
            if (dst.exists()) {
                //noinspection ResultOfMethodCallIgnored
                dst.delete();
            }
            copyFile(src, dst);
        }
    }

    private static String contentType(String name) {
        String n = name.toLowerCase(Locale.US);
        if (n.endsWith(".txt") || n.endsWith(".log") || n.endsWith(".json")
                || n.endsWith(".xml") || n.endsWith(".md") || n.endsWith(".csv")
                || n.endsWith(".ini") || n.endsWith(".java") || n.endsWith(".html")
                || n.endsWith(".htm")) {
            return "text/plain; charset=utf-8";
        }
        if (n.endsWith(".png")) return "image/png";
        if (n.endsWith(".jpg") || n.endsWith(".jpeg")) return "image/jpeg";
        if (n.endsWith(".gif")) return "image/gif";
        if (n.endsWith(".webp")) return "image/webp";
        if (n.endsWith(".bmp")) return "image/bmp";
        if (n.endsWith(".svg")) return "image/svg+xml";
        if (n.endsWith(".pdf")) return "application/pdf";
        return "application/octet-stream";
    }

    // ------------------------------------------------------------------ 路径安全

    /** rel 为相对 root 的路径（URL 解码），返回规范化 File；越界或被保护返回 null。 */
    private File resolve(String rel) {
        if (rel == null) {
            rel = "";
        }
        try {
            rel = URLDecoder.decode(rel, "UTF-8");
        } catch (Exception ignored) {
            // keep raw
        }
        File target = rel.isEmpty() ? root : new File(root, rel);
        try {
            String canonical = target.getCanonicalPath();
            String rootCanonical = root.getCanonicalPath();
            if (!canonical.equals(rootCanonical)
                    && !canonical.startsWith(rootCanonical + File.separator)) {
                return null;
            }
        } catch (IOException e) {
            return null;
        }
        return target;
    }

    private boolean withinRoot(File f) {
        File check = resolve(displayRel(f));
        return check != null;
    }

    /** 展示用相对路径；root 自身返回 ""。 */
    private String displayRel(File f) {
        try {
            String canonical = f.getCanonicalPath();
            String rootCanonical = root.getCanonicalPath();
            if (canonical.equals(rootCanonical)) {
                return "";
            }
            if (canonical.startsWith(rootCanonical + File.separator)) {
                return canonical.substring(rootCanonical.length() + 1)
                        .replace(File.separatorChar, '/');
            }
        } catch (IOException ignored) {
            // fall through
        }
        return "";
    }

    /**
     * 保护：root 自身 + 关键子目录不允许改删。
     * 注意必须用「相对 root 的路径」判断：外部存储的 canonical path 在 Android 上
     * 通常是 /data/media/0/...，若用绝对路径匹配 /data/ 会误伤所有文件。
     */
    /**
     * 系统/应用预置的一级目录：正常显示、可进入，但禁止重命名与删除，避免误操作破坏结构。
     * 仅判定「根目录下的一级目录」；进入其内部后文件仍可正常管理，用户自建目录不受影响。
     */
    private static final String[] SYSTEM_TOP_DIRS = {
            "android", "dcim", "pictures", "movies", "music", "download", "documents",
            "alarms", "notifications", "ringtones", "podcasts", "camera",
            "amapauto9", "amapauto", "ota_update", "backups", "autodiu", "bluetooth",
            "obb", "data", "lost+found", ".android_secure"
    };

    private boolean isSystemManagedDir(File f) {
        if (f == null || !f.isDirectory()) {
            return false;
        }
        String rel = displayRel(f);
        // 只看根目录下一级；含分隔符说明是更深层级，允许用户自行管理
        if (rel.isEmpty() || rel.indexOf('/') >= 0 || rel.indexOf('\\') >= 0) {
            return false;
        }
        String lower = rel.toLowerCase(Locale.US);
        for (String s : SYSTEM_TOP_DIRS) {
            if (lower.equals(s)) {
                return true;
            }
        }
        // 应用私有目录 com.xxx / org.xxx / net.xxx（如 com.ecarx.appstore）
        return lower.startsWith("com.") || lower.startsWith("org.") || lower.startsWith("net.");
    }

    private boolean isProtected(File f) {
        String rel = displayRel(f);
        // root 本身不允许删除/改名
        if (rel.isEmpty()) {
            return true;
        }
        // 固定的默认目录与备份目录即使位于 Android/data 也显式放行，
        // 否则文件管理器无法打开它们（APK 默认存在应用私有 downloads 下）。
        String[] allowed = openRels;
        for (String a : allowed) {
            String core = a == null ? "" : a.replace('\\', '/');
            if (!core.isEmpty() && (rel.equals(core) || rel.startsWith(core + "/"))) {
                return false;
            }
        }
        String lower = ("/" + rel).toLowerCase(Locale.US);
        String[] blocked = {
                "/android/data", "/android/obb", "/android/system",
                "/dcim/.thumbnails", "/.android_secure"
        };
        for (String b : blocked) {
            if (lower.startsWith(b) || lower.contains("/" + b.substring(1))) {
                return true;
            }
        }
        return false;
    }

    private static String safeCanonical(File f) {
        try {
            return f.getCanonicalPath().replace(File.separatorChar, '/');
        } catch (IOException e) {
            return f.getAbsolutePath().replace(File.separatorChar, '/');
        }
    }

    private static String sanitizeName(String name) {
        String n = name.replace('/', '_').replace('\\', '_').replace("\0", "");
        n = n.trim();
        if (n.isEmpty() || n.equals(".") || n.equals("..")) {
            return "unnamed";
        }
        return n;
    }

    // ------------------------------------------------------------------ HTTP 工具

    private void writeJson(OutputStream out, String json) throws IOException {
        writeRaw(out, 200, "application/json; charset=utf-8", json.getBytes(UTF8));
    }

    private void writeText(OutputStream out, int code, String text) throws IOException {
        writeRaw(out, code, "text/plain; charset=utf-8", text.getBytes(UTF8));
    }

    private static void writeRaw(OutputStream out, int code, String type, byte[] body)
            throws IOException {
        String status = code == 200 ? "OK" : (code == 403 ? "Forbidden"
                : (code == 404 ? "Not Found" : (code == 400 ? "Bad Request" : "Error")));
        String head = "HTTP/1.1 " + code + " " + status + "\r\n"
                + "Content-Type: " + type + "\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Cache-Control: no-store\r\n"
                + "Connection: close\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.ISO_8859_1));
        out.write(body);
        out.flush();
    }

    private static Headers readHeaders(InputStream in) throws IOException {
        Headers h = new Headers();
        String line;
        while ((line = readLine(in)) != null && !line.isEmpty()) {
            int c = line.indexOf(':');
            if (c > 0) {
                h.put(line.substring(0, c).trim().toLowerCase(Locale.US),
                        line.substring(c + 1).trim());
            }
        }
        return h;
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        int prev = -1;
        int b;
        while ((b = in.read()) >= 0) {
            if (b == '\n') {
                break;
            }
            if (prev == '\r') {
                bos.write('\r');
            }
            if (b != '\r') {
                bos.write(b);
            }
            prev = b;
            if (bos.size() > 8192) {
                break;
            }
        }
        if (b < 0 && bos.size() == 0) {
            return null;
        }
        return new String(bos.toByteArray(), UTF8);
    }

    private static String readBody(Headers headers, InputStream in) throws IOException {
        long len = parseLong(headers.get("content-length"), 0);
        if (len <= 0 || len > 65536) {
            return "";
        }
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        long left = len;
        while (left > 0) {
            int n = in.read(buf, 0, (int) Math.min(buf.length, left));
            if (n < 0) {
                break;
            }
            bos.write(buf, 0, n);
            left -= n;
        }
        return new String(bos.toByteArray(), UTF8);
    }

    private static String formValue(String body, String key) {
        if (body == null || body.isEmpty()) {
            return null;
        }
        for (String pair : body.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0 && key.equals(pair.substring(0, eq))) {
                try {
                    return URLDecoder.decode(pair.substring(eq + 1), "UTF-8");
                } catch (Exception e) {
                    return pair.substring(eq + 1);
                }
            }
        }
        return null;
    }

    private static String param(String query, String key) {
        if (query == null || query.isEmpty()) {
            return null;
        }
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            if (key.equals(pair.substring(0, eq))) {
                try {
                    return URLDecoder.decode(pair.substring(eq + 1), "UTF-8");
                } catch (Exception e) {
                    return pair.substring(eq + 1);
                }
            }
        }
        return null;
    }

    private static long parseLong(String s, long def) {
        if (s == null) {
            return def;
        }
        try {
            return Long.parseLong(s.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static void appendJson(StringBuilder sb, String s) {
        if (s == null) {
            sb.append("null");
            return;
        }
        sb.append(json(s));
    }

    private static String json(String s) {
        if (s == null) {
            return "null";
        }
        StringBuilder sb = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\':
                    sb.append("\\\\");
                    break;
                case '"':
                    sb.append("\\\"");
                    break;
                case '\n':
                    sb.append("\\n");
                    break;
                case '\r':
                    sb.append("\\r");
                    break;
                default:
                    if (c < 0x20) {
                        sb.append(String.format(Locale.US, "\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
            }
        }
        return sb.append('"').toString();
    }

    private static String randomToken(int len) {
        char[] alphabet = "abcdefghijklmnopqrstuvwxyz0123456789".toCharArray();
        SecureRandom r = new SecureRandom();
        StringBuilder sb = new StringBuilder(len);
        for (int i = 0; i < len; i++) {
            sb.append(alphabet[r.nextInt(alphabet.length)]);
        }
        return sb.toString();
    }

    private void notifyStatus(String line) {
        if (listener != null) {
            listener.onStatus(line);
        }
    }

    // ------------------------------------------------------------------ 网页

    private String pageHtmlLegacy() {
        // 旧版网页（单行 JS 有 ASI 语法错误，保留仅作参考，不再调用）
        String t = json(token);
        return "<!DOCTYPE html><html lang=zh-CN><head><meta charset=utf-8>"
                + "<meta name=viewport content=\"width=device-width,initial-scale=1\">"
                + "<title>车机文件管理器</title><style>"
                + ":root{--bg:#f4f7fa;--card:#fff;--fg:#16202f;--mut:#6b7f95;--ac:#1d9e75;--line:#e1e8f0}"
                + "*{box-sizing:border-box;-webkit-tap-highlight-color:transparent}"
                + "body{margin:0;font-family:-apple-system,sans-serif;background:var(--bg);color:var(--fg);padding:12px}"
                + "header{display:flex;align-items:center;gap:8px;margin-bottom:12px}"
                + "h1{font-size:17px;margin:0;flex:1}"
                + "button{font-size:14px;border:1px solid var(--line);background:var(--card);color:var(--fg);"
                + "border-radius:10px;padding:9px 12px;cursor:pointer}"
                + "button:active{opacity:.6}.ac{background:var(--ac);color:#fff;border-color:var(--ac)}"
                + "#path{font-size:12px;color:var(--mut);margin-bottom:10px;word-break:break-all}"
                + "#list{background:var(--card);border:1px solid var(--line);border-radius:12px;overflow:hidden}"
                + ".row{display:flex;align-items:center;gap:10px;padding:12px 14px;border-bottom:1px solid var(--line)}"
                + ".row:last-child{border-bottom:0}.ic{width:30px;text-align:center}"
                + ".fi{display:inline-block;width:17px;height:15px;border-radius:3px;vertical-align:middle}"
                + ".fo{background:#e8a838}.ff{background:#8aa8c8;width:14px;height:18px}"
                + ".nm{flex:1;min-width:0;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;font-size:14px}"
                + ".meta{font-size:11px;color:var(--mut);margin-top:2px}"
                + ".mini{padding:6px 10px;font-size:12px}"
                + ".bar{display:flex;gap:8px;margin-bottom:12px;flex-wrap:wrap}"
                + "input{flex:1;min-width:120px;font-size:14px;padding:9px 10px;border:1px solid var(--line);"
                + "border-radius:10px;background:var(--card);color:var(--fg)}"
                + "#msg{position:fixed;left:0;right:0;bottom:0;background:#16202f;color:#fff;font-size:13px;"
                + "padding:12px;text-align:center;transform:translateY(100%);transition:transform .2s;z-index:9}"
                + "#msg.on{transform:translateY(0)}"
                + "@media(prefers-color-scheme:dark){:root{--bg:#101825;--card:#1b2839;--fg:#e6edf5;"
                + "--mut:#94a6ba;--ac:#33c7a5;--line:#2b3c54}}"
                + "</style></head><body>"
                + "<header><h1>车机文件管理器</h1>"
                + "<button onclick=go('')>根目录</button></header>"
                + "<div id=path></div><div class=bar>"
                + "<button onclick=up()>↑ 上级</button>"
                + "<button class=ac onclick=mkdir()>新建目录</button>"
                + "<button onclick=document.getElementById('file').click()>上传文件</button>"
                + "<input type=file id=file style='display:none' onchange=upload(this)>"
                + "</div><div id=list></div><div id=msg></div>"
                + "<script>"
                + "var T=" + t + ",cur='';"
                + "function toast(s){var m=document.getElementById('msg');m.textContent=s;m.className='on';"
                + "clearTimeout(m._t);m._t=setTimeout(function(){m.className=''},2200)}"
                + "function api(u,o){return fetch(u,o).then(function(r){return r.json()})}"
                + "function esc(s){return String(s).replace(/[&<>]/g,function(c){return {'&':'&amp;','<':'&lt;','>':'&gt;'}[c]})}"
                + "function fmt(s){if(s<1024)return s+' B';if(s<1048576)return (s/1024).toFixed(1)+' KB';"
                + "if(s<1073741824)return (s/1048576).toFixed(1)+' MB';return (s/1073741824).toFixed(2)+' GB'}"
                + "function load(p){cur=p==null?cur:p;api('/api/list?t='+T+'&p='+encodeURIComponent(cur)).then(function(d){"
                + "if(!d.ok){toast(d.msg||'读取失败');return}"
                + "document.getElementById('path').textContent='/ '+d.path;"
                + "var h='';var idx=0;"
                + "d.items.forEach(function(it){"
                + "h+='<div class=row data-i='+idx+'>'"
                + "+'<div class=ic><span class=fi '+(it.d?'fo':'ff')+'></span></div>'"
                + "+'<div style=flex:1;min-width:0><div class=nm>'+esc(it.n)+'</div>'"
                + "+'<div class=meta>'+(it.d?'目录':fmt(it.s))+' · '+it.m+'</div></div>'"
                + "+'<button class=mini data-a=dl'+(it.d?' style=display:none':'')+'>下载</button>'"
                + "+'<button class=mini data-a=del>删</button></div>';idx++});"
                + "document.getElementById('list').innerHTML=h||'<div class=row><div class=nm>空目录</div></div>';"
                + "window._items=d.items;"
                + "}).catch(function(e){toast('网络错误 '+e)})}"
                + "document.getElementById('list').onclick=function(e){"
                + "var row=e.target.closest?e.target.closest('[data-i]'):null;if(!row)return;"
                + "var it=window._items[+row.getAttribute('data-i')];if(!it)return;"
                + "var a=e.target.getAttribute?e.target.getAttribute('data-a'):null;"
                + "var p=cur?cur+'/'+it.n:it.n;"
                + "if(a=='dl')dl(encodeURIComponent(p),it.n);"
                + "else if(a=='del')del(it.n);"
                + "else if(it.d)load(decodeURIComponent(encodeURIComponent(p)));"
                + "else dl(encodeURIComponent(p),it.n)}"

                + "function open2(p,isDir){if(isDir)load(decodeURIComponent(p));else dl(p,decodeURIComponent(p).split('/').pop())}"
                + "function go(p){load(p)}function up(){var i=cur.lastIndexOf('/');load(i<0?'':cur.substring(0,i))}"
                + "function dl(p,n){location.href='/api/dl?t='+T+'&p='+p}"
                + "function upload(inp){var f=inp.files[0];if(!f)return;toast('上传中 '+f.name+'…');"
                + "fetch('/api/up?t='+T+'&p='+encodeURIComponent(cur),{method:'POST',"
                + "headers:{'Content-Type':'application/octet-stream','X-File-Name':encodeURIComponent(f.name)},body:f})"
                + ".then(function(r){return r.json()}).then(function(d){toast(d.ok?'已上传 '+d.name:(d.msg||'失败'));"
                + "inp.value='';load()}).catch(function(e){toast('上传失败 '+e)})}"

                + "function mkdir(){var n=prompt('新目录名称');if(!n)return;"
                + "var b='name='+encodeURIComponent(n);fetch('/api/mkdir?t='+T+'&p='+encodeURIComponent(cur),"
                + "{method:'POST',headers:{'Content-Type':'application/x-www-form-urlencoded'},body:b})"
                + ".then(function(r){return r.json()}).then(function(d){toast(d.ok?'已创建':(d.msg||'失败'));load()})}"
                + "function del(n){if(!confirm('确定删除「'+n+'」？此操作不可恢复'))return;"
                + "var b='name='+encodeURIComponent(n);fetch('/api/delete?t='+T+'&p='+encodeURIComponent(cur),"
                + "{method:'POST',headers:{'Content-Type':'application/x-www-form-urlencoded'},body:b})"
                + ".then(function(r){return r.json()}).then(function(d){toast(d.ok?'已删除':(d.msg||'失败'));load()})}"
                + "load('');"
                + "</script></body></html>";
    }

    private String pageHtml() {
        // Java 17 文本块：多行 JS 避免旧版 ASI 陷阱
        // （onclick=function(){} 后紧跟 function 声明、中间无分号 → 整段脚本解析失败，
        //  页面只剩内联的上传按钮能点，正好复现用户「点不动」的现象）
        String html = """
                <!DOCTYPE html>
                <html lang="zh-CN">
                <head>
                <meta charset="utf-8">
                <meta name="viewport" content="width=device-width,initial-scale=1">
                <title>车机文件管理器</title>
                <style>
                __THEME_CSS__
                *{box-sizing:border-box;-webkit-tap-highlight-color:transparent}
                body{margin:0;font:14px -apple-system,sans-serif;background:var(--bg);color:var(--fg);padding:12px 12px 88px}
                header{display:flex;align-items:center;gap:8px;margin-bottom:6px}
                h1{font-size:17px;margin:0;flex:1}
                button{font-size:13px;border:1px solid var(--line);background:var(--card);color:var(--fg);border-radius:9px;padding:8px 11px;cursor:pointer}
                button:active{opacity:.55}
                .ac{background:var(--ac);color:#fff;border-color:var(--ac)}
                .dg{color:var(--dg)}
                #path{font-size:12px;color:var(--mut);margin:6px 0 10px;word-break:break-all}
                .bar{display:flex;gap:7px;flex-wrap:wrap;align-items:center;margin-bottom:10px}
                #clip{font-size:12px;color:var(--ac)}
                #list{background:var(--card);border:1px solid var(--line);border-radius:12px;overflow:hidden}
                .row{display:flex;align-items:center;gap:9px;padding:10px 12px;border-bottom:1px solid var(--line)}
                .row:last-child{border-bottom:0}
                .ico{width:24px;text-align:center;font-size:17px}
                .info{flex:1;min-width:0}
                .nm{font-size:14px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
                .meta{font-size:11px;color:var(--mut);margin-top:2px}
                .ops{display:flex;gap:5px;flex-wrap:wrap;justify-content:flex-end}
                .ops button{font-size:11px;padding:5px 7px;border-radius:7px}
                #fab{position:fixed;right:18px;bottom:22px;width:56px;height:56px;border-radius:50%;
                     background:var(--ac);color:#fff;border:0;font-size:30px;line-height:1;
                     box-shadow:0 4px 14px #0004;z-index:8}
                #msg{position:fixed;left:12px;right:12px;bottom:88px;background:#16202f;color:#fff;font-size:13px;
                     padding:10px 12px;border-radius:10px;text-align:center;z-index:9;
                     opacity:0;visibility:hidden;transform:translateY(10px);
                     transition:opacity .18s,transform .18s,visibility .18s}
                #msg.on{opacity:1;visibility:visible;transform:translateY(0)}
                @keyframes xferSpin{to{transform:rotate(360deg)}}
                @keyframes xferFade{from{opacity:.2;transform:translateY(5px)}to{opacity:1;transform:translateY(0)}}
                button.busy{position:relative;padding-left:32px}
                button.busy::before{content:'';position:absolute;left:10px;top:50%;width:12px;height:12px;
                      margin-top:-6px;border:2px solid currentColor;border-top-color:transparent;
                      border-radius:50%;animation:xferSpin .7s linear infinite}
                #list.fadein{animation:xferFade .28s ease-out}
                #modal{position:fixed;inset:0;background:#0008;display:none;z-index:20;
                       align-items:center;justify-content:center;padding:18px}
                #modal.on{display:flex}
                #mbox{background:var(--card);border-radius:14px;padding:18px;width:min(420px,100%);
                      box-shadow:0 8px 32px #0005}
                #mtitle{font-weight:600;font-size:15px;margin-bottom:12px;word-break:break-all;max-height:96px;overflow:auto}
                #minput{width:100%;font-size:14px;padding:10px;border:1px solid var(--line);
                        border-radius:9px;background:var(--bg);color:var(--fg);margin-bottom:14px}
                #mbtns{display:flex;gap:8px;justify-content:flex-end}
                #viewer{position:fixed;inset:0;background:#000c;display:none;z-index:10;padding:16px;overflow:auto}
                #viewer.on{display:block}
                #vhead{display:flex;gap:8px;margin-bottom:10px}
                #vbody{background:var(--card);border-radius:12px;padding:14px;white-space:pre-wrap;
                       word-break:break-all;min-height:120px;font-size:13px}
                #vbody img{max-width:100%;height:auto}
                #vbody iframe{width:100%;height:70vh;border:0}
                </style>
                </head>
                <body>
                <header><h1>车机文件管理器</h1><button onclick="go('')">根目录</button><button class="ac" onclick="go(HOME)">主目录</button></header>
                <div id="path"></div>
                <div class="bar">
                  <button onclick="up()">↑ 上级</button>
                  <button id="btn_refresh" onclick="refresh()">刷新</button>
                  <button class="ac" onclick="mkdir()">新建目录</button>
                  <button id="btn_paste" onclick="paste()">粘贴</button>
                  <span id="clip"></span>
                </div>
                <div id="list"></div>
                <button id="fab" title="上传到当前目录" onclick="document.getElementById('file').click()">＋</button>
                <input type="file" id="file" style="display:none" onchange="upload(this)">
                <div id="msg"></div>
                <div id="viewer">
                  <div id="vhead">
                    <button onclick="closeViewer()">关闭</button>
                    <button class="ac" onclick="downloadViewing()">下载此文件</button>
                  </div>
                  <div id="vbody"></div>
                </div>
                <div id="modal">
                  <div id="mbox">
                    <div id="mtitle"></div>
                    <input type="text" id="minput">
                    <div id="mbtns">
                      <button onclick="closeModal()">取消</button>
                      <button class="ac" id="mok">确定</button>
                    </div>
                  </div>
                </div>
                <script>
                const T = "__TOKEN__";
                const INIT = __INITIAL__;
                const HOME = __HOME__;
                let cur = "", items = [], clipPath = "", viewPath = "";

                function toast(s) {
                  const m = document.getElementById('msg');
                  m.textContent = s; m.className = 'on';
                  clearTimeout(m._t);
                  m._t = setTimeout(function(){ m.className = ''; }, 2400);
                };

                // 页面内对话框：移动浏览器常拦截原生 prompt/confirm，
                // 会导致「重命名」「新建目录」点了没反应。
                let modalAction = null;
                function showModal(title, value, needInput, action) {
                  document.getElementById('mtitle').textContent = title;
                  const inp = document.getElementById('minput');
                  inp.style.display = needInput ? 'block' : 'none';
                  inp.value = value || '';
                  modalAction = action;
                  document.getElementById('modal').className = 'on';
                  if (needInput) setTimeout(function(){ inp.focus(); inp.select(); }, 40);
                };
                function closeModal() {
                  document.getElementById('modal').className = '';
                  modalAction = null;
                };
                document.getElementById('mok').onclick = function() {
                  const f = modalAction;
                  const v = document.getElementById('minput').value;
                  closeModal();
                  if (f) f(v);
                };
                document.getElementById('minput').onkeydown = function(e) {
                  if (e.key === 'Enter') document.getElementById('mok').click();
                };
                document.getElementById('modal').onclick = function(e) {
                  if (e.target === this) closeModal();
                };

                function esc(s) {
                  return String(s).replace(/[&<>"']/g, function(c){
                    return {'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c];
                  });
                };

                function fmtSize(s) {
                  if (s < 1024) return s + ' B';
                  if (s < 1048576) return (s/1024).toFixed(1) + ' KB';
                  if (s < 1073741824) return (s/1048576).toFixed(1) + ' MB';
                  return (s/1073741824).toFixed(2) + ' GB';
                };

                function api(u, o) {
                  return fetch(u, o).then(function(r){ return r.json(); });
                };

                function post(u, body) {
                  return fetch(u, {method:'POST',
                    headers:{'Content-Type':'application/x-www-form-urlencoded'}, body:body})
                    .then(function(r){ return r.json(); });
                };

                function fullPath(name) { return cur ? cur + '/' + name : name; };

                // 刷新带反馈：按钮转圈 + 列表淡入 + toast，避免点了不知道有没有刷新。
                let refreshing = false;
                function refresh() {
                  if (refreshing) { toast('正在刷新…'); return; }
                  refreshing = true;
                  const btn = document.getElementById('btn_refresh');
                  btn.classList.add('busy'); btn.disabled = true;
                  toast('正在刷新…');
                  const t0 = Date.now();
                  const finish = function() {
                    const wait = Math.max(0, 380 - (Date.now() - t0));
                    setTimeout(function(){
                      btn.classList.remove('busy'); btn.disabled = false;
                      refreshing = false;
                      toast('已刷新');
                    }, wait);
                  };
                  load(null, finish);
                };

                function load(p, done) {
                  if (p !== undefined && p !== null) cur = p;
                  api('/api/list?t=' + T + '&p=' + encodeURIComponent(cur)).then(function(d){
                    if (!d.ok) { toast(d.msg || '读取失败'); if (done) done(); return; }
                    document.getElementById('path').textContent = '/ ' + d.path;
                    items = d.items;
                    let h = '';
                    items.forEach(function(it, i){
                      const fp = fullPath(it.n);
                      let ops = '';
                      if (!it.d) {
                        ops += '<button data-a="view" data-i="' + i + '">查看</button>';
                        ops += '<button data-a="dl" data-i="' + i + '">下载</button>';
                      }
                      // 系统/应用预置的一级目录：不显示重命名与删除，避免误操作破坏结构
                      if (!it.sys) ops += '<button data-a="ren" data-i="' + i + '">重命名</button>';
                      ops += '<button data-a="cp" data-i="' + i + '">复制</button>';
                      if (!it.sys) ops += '<button class="dg" data-a="del" data-i="' + i + '">删</button>';
                      h += '<div class="row" data-i="' + i + '">'
                        + '<div class="ico">' + (it.d ? '📁' : '📄') + '</div>'
                        + '<div class="info"><div class="nm">' + esc(it.n) + '</div>'
                        + '<div class="meta">' + (it.d ? '目录' : fmtSize(it.s)) + ' · ' + esc(it.m) + '</div></div>'
                        + '<div class="ops">' + ops + '</div></div>';
                    });
                    const list = document.getElementById('list');
                    list.innerHTML = h || '<div class="row"><div class="info">空目录</div></div>';
                    list.classList.remove('fadein');
                    void list.offsetWidth;
                    list.classList.add('fadein');
                    refreshClip();
                    if (done) done();
                  }).catch(function(e){ toast('网络错误 ' + e); if (done) done(); });
                };

                function refreshClip() {
                  api('/api/clip?t=' + T).then(function(d){
                    clipPath = d.path || '';
                    document.getElementById('clip').textContent =
                      clipPath ? ('已复制：' + clipPath.split('/').pop()) : '';
                    const pb = document.getElementById('btn_paste');
                    pb.disabled = !clipPath;
                    pb.style.opacity = clipPath ? '1' : '.45';
                  }).catch(function(){});
                };

                document.getElementById('list').onclick = function(e) {
                  const row = e.target.closest ? e.target.closest('.row[data-i]') : null;
                  if (!row) return;
                  const it = items[+row.getAttribute('data-i')];
                  if (!it) return;
                  const b = e.target.closest ? e.target.closest('button[data-a]') : null;
                  const a = b ? b.getAttribute('data-a') : 'open';
                  const p = fullPath(it.n);
                  if (a === 'open') { if (it.d) load(p); else viewFile(p, it.n); }
                  else if (a === 'view') viewFile(p, it.n);
                  else if (a === 'dl') location.href = '/api/dl?t=' + T + '&p=' + encodeURIComponent(p);
                  else if (a === 'ren') renameFile(it.n);
                  else if (a === 'cp') copyFile(it.n);
                  else if (a === 'del') delFile(it.n);
                };

                function viewFile(p, name) {
                  const ext = (name.split('.').pop() || '').toLowerCase();
                  const body = document.getElementById('vbody');
                  viewPath = p;
                  if (['png','jpg','jpeg','gif','webp','bmp','svg'].indexOf(ext) >= 0) {
                    body.innerHTML = '<img src="/api/view?t=' + T + '&p=' + encodeURIComponent(p) + '">';
                  } else if (['txt','log','json','xml','md','csv','ini','java','html','htm'].indexOf(ext) >= 0) {
                    body.textContent = '加载中…';
                    fetch('/api/view?t=' + T + '&p=' + encodeURIComponent(p))
                      .then(function(r){ return r.text(); })
                      .then(function(t){ body.textContent = t; })
                      .catch(function(e){ body.textContent = '读取失败 ' + e; });
                  } else if (ext === 'pdf') {
                    body.innerHTML = '<iframe src="/api/view?t=' + T + '&p=' + encodeURIComponent(p) + '"></iframe>';
                  } else {
                    toast('此格式不支持在线查看，请下载后用其它应用打开');
                    return;
                  }
                  document.getElementById('viewer').className = 'on';
                };

                function closeViewer() {
                  document.getElementById('viewer').className = '';
                  document.getElementById('vbody').innerHTML = '';
                };

                function downloadViewing() {
                  if (viewPath) location.href = '/api/dl?t=' + T + '&p=' + encodeURIComponent(viewPath);
                };

                function go(p) { load(p); };
                function up() {
                  const i = cur.lastIndexOf('/');
                  load(i < 0 ? '' : cur.substring(0, i));
                };

                function mkdir() {
                  showModal('新建目录名称', '', true, function(n) {
                    n = (n || '').trim();
                    if (!n) return;
                    post('/api/mkdir?t=' + T + '&p=' + encodeURIComponent(cur),
                         'name=' + encodeURIComponent(n))
                      .then(function(d){ toast(d.ok ? '已创建' : (d.msg || '失败')); load(); })
                      .catch(function(e){ toast('请求失败 ' + e); });
                  });
                };

                function renameFile(n) {
                  showModal('重命名「' + n + '」', n, true, function(to) {
                    to = (to || '').trim();
                    if (!to || to === n) return;
                    post('/api/rename?t=' + T + '&p=' + encodeURIComponent(cur),
                         'from=' + encodeURIComponent(n) + '&to=' + encodeURIComponent(to))
                      .then(function(d){ toast(d.ok ? '已重命名' : (d.msg || '失败')); load(); })
                      .catch(function(e){ toast('请求失败 ' + e); });
                  });
                };

                function copyFile(n) {
                  post('/api/copy?t=' + T + '&p=' + encodeURIComponent(cur),
                       'name=' + encodeURIComponent(n))
                    .then(function(d){
                      toast(d.ok ? ('已复制 ' + n + '，进入目标目录后点「粘贴」') : (d.msg || '失败'));
                      refreshClip();
                    });
                };

                function paste() {
                  const pb = document.getElementById('btn_paste');
                  pb.disabled = true;
                  post('/api/paste?t=' + T + '&p=' + encodeURIComponent(cur), '')
                    .then(function(d){ toast(d.ok ? ('已粘贴 ' + d.name) : (d.msg || '失败')); load(); })
                    .catch(function(e){ toast('粘贴失败 ' + e); refreshClip(); });
                };

                function delFile(n) {
                  showModal('确定删除「' + n + '」？此操作不可恢复', '', false, function() {
                    post('/api/delete?t=' + T + '&p=' + encodeURIComponent(cur),
                         'name=' + encodeURIComponent(n))
                      .then(function(d){ toast(d.ok ? '已删除' : (d.msg || '失败')); load(); })
                      .catch(function(e){ toast('请求失败 ' + e); });
                  });
                };

                function upload(inp) {
                  const f = inp.files[0];
                  if (!f) return;
                  toast('上传中 ' + f.name + '…');
                  const xhr = new XMLHttpRequest();
                  xhr.open('POST', '/api/up?t=' + T + '&p=' + encodeURIComponent(cur), true);
                  xhr.setRequestHeader('Content-Type', 'application/octet-stream');
                  xhr.setRequestHeader('X-File-Name', encodeURIComponent(f.name));
                  xhr.upload.onprogress = function(e) {
                    if (e.lengthComputable && e.total > 0) {
                      toast('上传中 ' + f.name + ' ' + Math.round(e.loaded * 100 / e.total) + '%');
                    }
                  };
                  xhr.onload = function() {
                    inp.value = '';
                    if (xhr.status !== 200) { toast('上传失败 HTTP ' + xhr.status); return; }
                    try {
                      const d = JSON.parse(xhr.responseText);
                      toast(d.ok ? ('已上传 ' + d.name) : (d.msg || '上传失败'));
                    } catch (e) { toast('上传完成，但返回解析失败'); }
                    load();
                  };
                  xhr.onerror = function() { inp.value = ''; toast('上传失败：网络错误'); };
                  xhr.ontimeout = function() { inp.value = ''; toast('上传超时，请重试'); };
                  xhr.send(f);
                };

                load(INIT);
                </script>
                </body>
                </html>
                """;
        // json(token) 自带引号，文本块里 __TOKEN__ 已被双引号包裹，这里只替换裸 token
        return html.replace("__TOKEN__", token)
                .replace("__THEME_CSS__", WebTheme.css(night))
                .replace("__INITIAL__", json(initialRel))
                .replace("__HOME__", json(initialRel));
    }

    /** 供 UI 枚举网卡 IP（复用同一套打分逻辑，避免重复）。 */
    static List<LanApkReceiveServer.Ipv4Candidate> candidates() {
        return LanApkReceiveServer.listLanIpv4Candidates();
    }

    static String pickIp() {
        return LanApkReceiveServer.pickLanIpv4(candidates());
    }

    private static final class Headers {
        private final java.util.HashMap<String, String> map = new java.util.HashMap<>();

        void put(String k, String v) {
            map.put(k, v);
        }

        String get(String k) {
            return map.get(k);
        }

        java.util.Map<String, String> asMap() {
            return map;
        }
    }
}
