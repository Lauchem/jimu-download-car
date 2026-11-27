package com.uestcit.download;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.net.wifi.WifiConfiguration;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.ecarx.xui.adaptapi.FunctionStatus;
import com.ecarx.xui.adaptapi.wifiap.WifiAp;

import java.io.File;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 网页文件管理器：开原车热点 → 本机 HTTP 服务 → 出二维码/地址。
 * 手机连热点后浏览器打开地址，即可在线管理车机整个外部存储。
 * 退出本页即停 HTTP，且仅关闭由本页打开的热点（不写 WifiConfiguration）。
 */
public class FileTransferActivity extends ThemeActivity {

    private static final String TAG = "FileTransfer";
    private static final String ACTION_WIFI_AP_STATE = "android.net.wifi.WIFI_AP_STATE_CHANGED";
    private static final int WIFI_AP_STATE_ENABLED = 13;
    private static final int QR_SIZE_PX = 512;
    private static final long IP_POLL_MS = 1500L;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final AtomicBoolean restored = new AtomicBoolean(false);

    private SoftApController softAp;
    private LanFileTransferServer server;

    private WifiConfiguration displayApConfig;
    private boolean apWasEnabled;
    private volatile boolean weEnabledAp;

    private String lastQrUrl;
    private String lastCandidatesLog;
    private int stableUrlHits;

    private ImageView imageQr;
    private TextView textSsid;
    private TextView textUrl;
    private TextView textStatus;
    private TextView textLog;
    private TextView textNetworks;

    private final BroadcastReceiver apStateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) {
                return;
            }
            int state = intent.getIntExtra("wifi_state", 0);
            if (state == WIFI_AP_STATE_ENABLED) {
                appendLog("热点已开启");
                startServerIfNeeded();
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_file_transfer);

        softAp = new SoftApController(this);
        imageQr = findViewById(R.id.image_qr);
        textSsid = findViewById(R.id.text_ssid);
        textUrl = findViewById(R.id.text_url);
        textStatus = findViewById(R.id.text_status);
        textLog = findViewById(R.id.text_log);
        textNetworks = findViewById(R.id.text_networks);
        // 调测模式默认关闭：隐藏「其它可访问地址」，实车仅保留热点扫码
        textNetworks.setVisibility(DebugModePrefs.isEnabled(this)
                ? android.view.View.VISIBLE : android.view.View.GONE);

        findViewById(R.id.btn_back).setOnClickListener(v -> finish());

        displayApConfig = softAp.getApConfiguration();
        apWasEnabled = softAp.isApEnabled();
        weEnabledAp = false;
        refreshSsidUi();

        setStatus("准备热点…");
        appendLog("进页前热点=" + (apWasEnabled ? "已开" : "未开"));

        try {
            registerReceiver(apStateReceiver, new IntentFilter(ACTION_WIFI_AP_STATE));
        } catch (Exception e) {
            Log.w(TAG, "register AP receiver: " + e.getMessage());
        }
        probeAdaptApi();
        enableHotspotIfNeeded();
    }

    private void probeAdaptApi() {
        try {
            WifiAp wifiAp = WifiAp.create(this);
            if (wifiAp == null) {
                appendLog("AdaptAPI WifiAp=null");
                return;
            }
            FunctionStatus st = wifiAp.isWifiAPSupported();
            appendLog("WifiAp.isWifiAPSupported=" + st);
        } catch (Throwable t) {
            appendLog("AdaptAPI 不可用: " + t.getClass().getSimpleName());
        }
    }

    private void enableHotspotIfNeeded() {
        if (apWasEnabled) {
            setStatus("热点已开，准备服务…");
            startServerIfNeeded();
            return;
        }
        io.execute(() -> {
            boolean ok = softAp.setApEnabled(true);
            if (ok) {
                weEnabledAp = true;
            }
            mainHandler.post(() -> {
                if (ok) {
                    setStatus("正在开启热点…");
                    appendLog("startSoftAp(null)=true");
                    if (softAp.isApEnabled()) {
                        startServerIfNeeded();
                    } else {
                        mainHandler.postDelayed(this::startServerIfNeeded, 2500);
                    }
                } else {
                    setStatus("自动开热点失败，请手动打开车机热点后重试");
                    appendLog("开热点失败");
                    startServerIfNeeded();
                }
            });
        });
    }

    private void startServerIfNeeded() {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        synchronized (this) {
            if (server != null && server.port() > 0) {
                refreshQrUi();
                return;
            }
            if (server != null) {
                return;
            }
            server = new LanFileTransferServer(resolveRoot(), line -> mainHandler.post(() -> {
                setStatus(line);
                appendLog(line);
            }));
            server.setNight(ThemePrefs.isNight(this));
            // 默认目录固定为扫码上传的下载目录；备份目录同级，同样允许网页访问
            server.setInitialRel(TransferPaths.downloadRel(this));
            server.setOpenRels(TransferPaths.downloadRel(this), TransferPaths.backupRel(this));
        }
        final LanFileTransferServer s = server;
        io.execute(() -> {
            try {
                s.start();
                mainHandler.post(() -> {
                    setStatus("等待手机访问…");
                    refreshQrUi();
                });
            } catch (Exception e) {
                synchronized (FileTransferActivity.this) {
                    if (server == s) {
                        server = null;
                    }
                }
                mainHandler.post(() -> {
                    setStatus("启动服务失败: " + e.getMessage());
                    appendLog("HTTP: " + e.getMessage());
                });
            }
        });
    }

    /**
     * 整个外部存储作为根。部分车机 ROM 上 getExternalStorageDirectory() 会返回
     * 应用私有目录（/Android/data/...），因此显式优先使用标准根目录。
     */
    private File resolveRoot() {
        String[] candidates = {"/storage/emulated/0", "/sdcard", "/storage/sdcard0"};
        for (String path : candidates) {
            File f = new File(path);
            // 车机 FUSE 挂载下 canRead() 判断不准，只要 exists+isDirectory 就优先用标准根
            if (f.exists() && f.isDirectory()) {
                return f;
            }
        }
        File external = Environment.getExternalStorageDirectory();
        if (external != null && external.exists() && external.canRead()) {
            return external;
        }
        File fallback = getExternalFilesDir(null);
        return fallback != null ? fallback : getFilesDir();
    }

    private void refreshSsidUi() {
        String ssid = SoftApController.displaySsid(displayApConfig);
        String pass = SoftApController.displayPassword(displayApConfig);
        if (pass.isEmpty()) {
            pass = "（请看系统热点设置）";
        }
        textSsid.setText(getString(R.string.qr_apk_ssid_fmt, ssid, pass));
    }

    private void refreshQrUi() {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        if (server == null || server.port() <= 0) {
            return;
        }
        boolean debug = DebugModePrefs.isEnabled(this);
        if (debug) {
            textNetworks.setText(NetAddressHelper.build(server.port(), server.token()));
        }
        List<LanApkReceiveServer.Ipv4Candidate> candidates =
                LanApkReceiveServer.listLanIpv4Candidates();
        if (debug) {
            StringBuilder sb = new StringBuilder("网卡候选");
            for (LanApkReceiveServer.Ipv4Candidate c : candidates) {
                sb.append(' ').append(c.iface).append('=').append(c.host)
                        .append('(').append(c.score).append(')');
            }
            String candLine = sb.toString();
            if (!candLine.equals(lastCandidatesLog)) {
                lastCandidatesLog = candLine;
                appendLog(candLine);
            }
        }
        String ip = LanApkReceiveServer.pickLanIpv4(candidates);
        boolean fallback = false;
        if (ip == null) {
            // 无 SoftAp 网卡时（如验证环境/热点 IP 未就绪），用可用局域网 IP 兜底出码，
            // 避免二维码空白；正式版热点起来后 pickLanIpv4 会返回正确的网关 IP
            for (LanApkReceiveServer.Ipv4Candidate c : candidates) {
                if (c.host != null && c.score >= 0) {
                    ip = c.host;
                    fallback = true;
                    break;
                }
            }
        }
        if (ip == null) {
            stableUrlHits = 0;
            setStatus("等待局域网 IP（请确认热点已开）…");
            textUrl.setText(getString(R.string.qr_apk_url_fmt, "（暂无可用 IP）"));
            mainHandler.postDelayed(this::refreshQrUi, IP_POLL_MS);
            return;
        }
        if (fallback && DebugModePrefs.isEnabled(this)) {
            appendLog("未检测到 SoftAp 网卡，用候选 IP 兜底: " + ip);
        }
        String url = server.buildUrl(ip);
        textUrl.setText(getString(R.string.qr_apk_url_fmt, url));
        refreshSsidUi();
        if (!url.equals(lastQrUrl)) {
            stableUrlHits = 0;
            lastQrUrl = url;
            try {
                Bitmap bmp = QrBitmapEncoder.encode(url, QR_SIZE_PX);
                imageQr.setImageBitmap(bmp);
                String ssid = SoftApController.displaySsid(displayApConfig);
                setStatus("请连接「" + ssid + "」后扫码或打开网址");
                appendLog("出码 " + url);
            } catch (Exception e) {
                appendLog("二维码生成失败: " + e.getMessage());
            }
        } else {
            stableUrlHits++;
        }
        if (stableUrlHits < 3) {
            mainHandler.postDelayed(this::refreshQrUi, IP_POLL_MS * 2);
        }
    }

    @Override
    protected void onDestroy() {
        mainHandler.removeCallbacksAndMessages(null);
        try {
            unregisterReceiver(apStateReceiver);
        } catch (Exception ignored) {
            // 可能未注册
        }
        if (server != null) {
            server.stop();
            server = null;
            appendLog("已停止文件服务");
        }
        restoreHotspot();
        io.shutdownNow();
        super.onDestroy();
    }

    private void restoreHotspot() {
        if (!restored.compareAndSet(false, true)) {
            return;
        }
        try {
            if (weEnabledAp) {
                softAp.setApEnabled(false);
                appendLog("已关闭由本页打开的热点");
            } else {
                appendLog("热点保持进页前状态");
            }
        } catch (Exception e) {
            Log.w(TAG, "restoreHotspot: " + e.getMessage());
        }
    }

    private void setStatus(String s) {
        if (s != null) {
            textStatus.setText(s);
        }
    }

    private void appendLog(String s) {
        if (s == null || textLog == null) {
            return;
        }
        String one = s.replace('\n', ' ').trim();
        if (one.length() > 200) {
            one = one.substring(0, 197) + "…";
        }
        CharSequence old = textLog.getText();
        textLog.setText(old == null || old.length() == 0 ? one : old + " · " + one);
    }
}
