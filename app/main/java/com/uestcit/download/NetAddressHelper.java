package com.uestcit.download;

import java.util.List;

/** 汇总当前所有可访问地址：车机热点 + 同网段局域网 + 模拟器 adb 端口转发。 */
final class NetAddressHelper {

    private NetAddressHelper() {
    }

    /**
     * 生成可复制的地址清单。车机热点方式保持默认不变；
     * 若手机/电脑与车机在同一局域网，可直接用列表中的地址访问；
     * 模拟器（NAT 隔离）可在电脑执行 adb forward 后用 127.0.0.1 访问。
     */
    static String build(int port, String token) {
        StringBuilder sb = new StringBuilder("其它可访问地址（同网段设备可直接打开）：");
        List<LanApkReceiveServer.Ipv4Candidate> candidates =
                LanApkReceiveServer.listLanIpv4Candidates();
        for (LanApkReceiveServer.Ipv4Candidate c : candidates) {
            sb.append("\n  ").append(c.iface).append("  http://")
                    .append(c.host).append(':').append(port).append("/?t=").append(token);
        }
        sb.append("\n\n模拟器测试：电脑执行 adb forward tcp:")
                .append(port).append(" tcp:").append(port)
                .append("\n再打开 http://127.0.0.1:").append(port)
                .append("/?t=").append(token);
        return sb.toString();
    }

    /** 二维码传 APK 页：文件服务 8766 已代理同一页面，避免模拟器还要转发 8765。 */
    static String buildApkProxy(String apkToken) {
        int filePort = LanFileTransferServer.DEFAULT_PORT;
        return "\n\n也可直接用文件服务的 " + filePort + " 端口（无需再转发 8765）："
                + "\n  模拟器  http://127.0.0.1:" + filePort + "/apk/?t=" + apkToken
                + "\n  局域网  http://车机IP:" + filePort + "/apk/?t=" + apkToken;
    }
}
