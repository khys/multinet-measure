package io.github.khys.multinetmeasure;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.os.LocaleList;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.view.WindowManager;
import android.text.method.ScrollingMovementMethod;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;

import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends Activity {

    // ---------- colors ----------
    private static final int PRIMARY = Color.rgb(21, 101, 192);   // #1565C0 blue (upload)
    private static final int DOWN_COLOR = Color.rgb(230, 81, 0);  // #E65100 orange (download)
    private static final int BG = Color.rgb(247, 248, 250);
    private static final int TEXT_DARK = Color.rgb(33, 37, 41);
    private static final int TEXT_MUTED = Color.rgb(117, 117, 117);
    private static final int BORDER = Color.rgb(224, 228, 232);
    private static final int CHIP_BG = Color.rgb(238, 243, 246);
    private static final int DANGER = Color.rgb(198, 40, 40);
    private static final int OK_GREEN = Color.rgb(46, 125, 50);

    // ---------- model ----------
    class IfaceInfo {
        String name;
        String ipv4 = "";
        String ipv6 = "";
        boolean up = false;
        String displayIp() { return !ipv4.isEmpty() ? ipv4 : ipv6; }
        String label() {
            String ip = displayIp();
            return ip.isEmpty() ? getString(R.string.iface_no_ip, name) : name + "  " + ip;
        }
    }

    class IfaceRow {
        IfaceInfo info; // null = デフォルト経路
        CheckBox check;
        EditText hostInput, portInput;
        String key() { return info == null ? "__default__" : info.name; }
        String displayName() { return info == null ? getString(R.string.default_route) : info.name; }
    }

    static class Runner {
        String label = "";
        boolean isPing = false;
        boolean isCf = false;
        boolean isCfLatency = false;
        double cfMinMs = -1, cfMaxMs = -1, cfJitterMs = -1;
        int cfSamples = 0;
        volatile Socket cfSocket;
        volatile long cfBytes = 0;
        final java.util.ArrayList<Socket> cfSockets = new java.util.ArrayList<>();
        ConnectivityManager.NetworkCallback cfCallback;
        final java.util.ArrayList<String> cfDiag = new java.util.ArrayList<>();
        double avgMs = -1, lossPct = -1, lastMs = -1;
        final java.util.ArrayList<Double> pingTimes = new java.util.ArrayList<>();
        int index;
        int port;
        boolean reverse;
        Process process;
        Thread thread;
        volatile boolean finished = false;
        volatile boolean stopped = false;
        double lastMbps = -1;
        double finalMbps = -1;
        TextView titleView, statusView, logView;
        StringBuilder logBuf = new StringBuilder();
        GraphView graphView;
        GraphView.Series graphSeries;
    }

    private void addGraphSample(Runner r, float v) {
        if (r.graphSeries == null) return;
        r.graphSeries.data.add(v);
        while (r.graphSeries.data.size() > 240) r.graphSeries.data.remove(0);
        if (r.graphView != null) r.graphView.invalidate();
    }

    // 上部グラフの系列色（インタフェース順に割り当て）
    private static final int[] GRAPH_COLORS = {
        Color.rgb(21, 101, 192),  // 青
        Color.rgb(230, 81, 0),    // オレンジ
        Color.rgb(46, 125, 50),   // 緑
        Color.rgb(106, 27, 154),  // 紫
        Color.rgb(0, 131, 143),   // ティール
        Color.rgb(173, 20, 87),   // ピンク
    };
    private GraphView throughputGraph, latencyGraph;
    private void attachGraph(Runner r, boolean latency, String label) {
        r.graphView = latency ? latencyGraph : throughputGraph;
        if (r.graphView != null)
            r.graphSeries = r.graphView.addSeries(GRAPH_COLORS[r.index % GRAPH_COLORS.length], label);
    }
    private void clearGraphs() {
        if (throughputGraph != null) throughputGraph.clearSeries();
        if (latencyGraph != null) latencyGraph.clearSeries();
    }

    /** リアルタイム折れ線グラフ（外部ライブラリなしの自前描画）。右端が最新で、左へ流れていく。
     *  画面上部に常時表示し、インタフェースごとの系列を重ねて描く。 */
    static class GraphView extends View {
        static class Series {
            final ArrayList<Float> data = new ArrayList<>();
            int color;
            String label = "";
        }
        private final ArrayList<Series> seriesList = new ArrayList<>();
        private String unit = "";
        private boolean zeroBase = true;
        GraphView(android.content.Context c) { super(c); }
        void setup(String u, boolean zb) { unit = u; zeroBase = zb; }
        Series addSeries(int color, String label) {
            Series s = new Series(); s.color = color; s.label = label;
            seriesList.add(s); return s;
        }
        void clearSeries() { seriesList.clear(); invalidate(); }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth(), h = getHeight();
            Paint bg = new Paint();
            bg.setColor(Color.WHITE);
            canvas.drawRect(0, 0, w, h, bg);
            Paint border = new Paint();
            border.setColor(Color.rgb(224, 228, 232));
            border.setStyle(Paint.Style.STROKE);
            border.setStrokeWidth(1f);
            canvas.drawRect(0.5f, 0.5f, w - 0.5f, h - 0.5f, border);
            Paint tp = new Paint();
            tp.setColor(Color.rgb(117, 117, 117));
            tp.setTextSize(h * 0.13f); tp.setAntiAlias(true);
            float topPad = h * 0.24f;
            boolean hasData = false;
            float maxV = Float.MIN_VALUE, minV = Float.MAX_VALUE;
            for (Series s : seriesList) {
                if (s.data.size() >= 2) hasData = true;
                for (float v : s.data) { if (v > maxV) maxV = v; if (v < minV) minV = v; }
            }
            if (!hasData) {
                String msg = getContext().getString(R.string.graph_placeholder);
                float tw = tp.measureText(msg);
                canvas.drawText(msg, (w - tw) / 2f, h / 2f + tp.getTextSize() / 3f, tp);
                return;
            }
            float lo, hi;
            if (zeroBase) { lo = 0f; hi = Math.max(maxV * 1.1f, 1f); }
            else {
                float pad = Math.max((maxV - minV) * 0.15f, maxV * 0.05f + 0.1f);
                lo = Math.max(0f, minV - pad); hi = maxV + pad;
                if (hi - lo < 0.1f) hi = lo + 0.1f;
            }
            float plotH = h - topPad - 2f;
            float stepX = w / 239f;
            for (Series s : seriesList) {
                int n = s.data.size();
                if (n < 2) continue;
                Path line = new Path();
                Path fill = new Path();
                for (int i = 0; i < n; i++) {
                    float x = w - (n - 1 - i) * stepX;
                    float y = topPad + (1f - (s.data.get(i) - lo) / (hi - lo)) * plotH;
                    if (i == 0) { line.moveTo(x, y); fill.moveTo(x, h - 1); fill.lineTo(x, y); }
                    else { line.lineTo(x, y); fill.lineTo(x, y); }
                    if (i == n - 1) fill.lineTo(x, h - 1);
                }
                fill.close();
                if (seriesList.size() == 1) {
                    Paint fp = new Paint();
                    fp.setColor(s.color); fp.setAlpha(36); fp.setStyle(Paint.Style.FILL);
                    canvas.drawPath(fill, fp);
                }
                Paint lp = new Paint();
                lp.setColor(s.color); lp.setStyle(Paint.Style.STROKE);
                lp.setStrokeWidth(2f); lp.setAntiAlias(true);
                canvas.drawPath(line, lp);
            }
            String lbl = zeroBase
                ? getContext().getString(R.string.graph_max, maxV, unit)
                : getContext().getString(R.string.graph_range, minV, maxV, unit);
            canvas.drawText(lbl, 6f, topPad - 3f, tp);
            // 凡例（右上、系列ごと）
            float lx = w - 6f;
            for (int i = seriesList.size() - 1; i >= 0; i--) {
                Series s = seriesList.get(i);
                if (s.label == null || s.label.isEmpty()) continue;
                float tw = tp.measureText(s.label);
                lx -= tw;
                tp.setColor(s.color);
                canvas.drawText(s.label, lx, topPad - 3f, tp);
                lx -= tp.getTextSize() * 0.9f;
                Paint dot = new Paint();
                dot.setColor(s.color); dot.setAntiAlias(true);
                canvas.drawCircle(lx + tp.getTextSize() * 0.35f, topPad - 3f - tp.getTextSize() * 0.35f, tp.getTextSize() * 0.35f, dot);
                lx -= tp.getTextSize() * 0.4f;
            }
        }
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ArrayList<IfaceInfo> ifaces = new ArrayList<>();
    private final ArrayList<Runner> runners = new ArrayList<>();
    private boolean reportSavedForRun = true;
    private volatile String iperfPath = null;
    private volatile String iperfVersion = "";

    // ---------- views ----------
    private LinearLayout contentBox;
    private TextView iperfStatusView, ifaceDetailView, summaryView;
    private EditText binaryPathInput, hostInput, portInput, durationInput, intervalInput, udpRateInput, extraInput;
    private LinearLayout ifaceRowsBox;
    private final ArrayList<IfaceRow> ifaceRows = new ArrayList<>();
    private CheckBox udpCheck, bindDevCheck, keepAwakeCheck;
    private PowerManager.WakeLock wakeLock;
    private Button upBtn, downBtn, stopBtn, pingBtn, pingStopBtn;
    private Button cfDownBtn, cfUpBtn, cfStopBtn, cfLatencyBtn;
    private View cardIperf, cardCf, cardPing;
    private Button[] tabBtns;
    private Button[] langBtns;
    private EditText cfSizeInput, cfStreamsInput, cfDurationInput, cfWarmupInput;
    private CheckBox cfTimeModeCheck;
    private Spinner cfIpSpinner;
    private TextView cfSummaryView;
    private EditText pingCountInput;
    private TextView pingStatusView, pingSummaryView;
    private volatile String pingPath = null;
    private LinearLayout resultsBox;

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }

    @Override protected void attachBaseContext(Context base) {
        String lang = base.getSharedPreferences("multinet_measure", MODE_PRIVATE)
                .getString("uiLanguage", "system");
        if ("en".equals(lang) || "ja".equals(lang)) {
            Locale locale = new Locale(lang);
            Locale.setDefault(locale);
            Configuration config = new Configuration(base.getResources().getConfiguration());
            config.setLocale(locale);
            config.setLocales(new LocaleList(locale));
            super.attachBaseContext(base.createConfigurationContext(config));
            return;
        }
        super.attachBaseContext(base);
    }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        buildUi();
        loadPrefs();
        refreshInterfaces();
        checkIperf();
        checkPing();
    }

    @Override protected void onDestroy() {
        stopAllProcesses();
        releaseWake();
        super.onDestroy();
    }

    // ---------- prefs ----------
    private SharedPreferences prefs() { return getSharedPreferences("multinet_measure", MODE_PRIVATE); }

    private void loadPrefs() {
        SharedPreferences p = prefs();
        binaryPathInput.setText(p.getString("binary", ""));
        hostInput.setText(p.getString("host", ""));
        portInput.setText(String.valueOf(p.getInt("port", 5201)));
        durationInput.setText(String.valueOf(p.getInt("duration", 10)));
        intervalInput.setText(String.valueOf(p.getInt("interval", 1)));
        udpRateInput.setText(p.getString("udpRate", ""));
        extraInput.setText(p.getString("extra", ""));
        udpCheck.setChecked(p.getBoolean("udp", false));
        bindDevCheck.setChecked(p.getBoolean("bindDev", false));
        keepAwakeCheck.setChecked(p.getBoolean("keepAwake", true));
        if (cfSizeInput != null) cfSizeInput.setText(String.valueOf(p.getInt("cfSize", 25)));
        if (cfStreamsInput != null) cfStreamsInput.setText(String.valueOf(p.getInt("cfStreams", 4)));
        if (cfTimeModeCheck != null) cfTimeModeCheck.setChecked(p.getBoolean("cfTimeMode", false));
        if (cfDurationInput != null) cfDurationInput.setText(String.valueOf(p.getInt("cfDuration", 10)));
        if (cfWarmupInput != null) cfWarmupInput.setText(String.valueOf(p.getInt("cfWarmup", 1)));
        if (cfIpSpinner != null) cfIpSpinner.setSelection(p.getInt("cfIpMode", 0));
        updateCfModeUi();
    }

    private void savePrefs() {
        prefs().edit()
            .putString("binary", binaryPathInput.getText().toString().trim())
            .putString("host", hostInput.getText().toString().trim())
            .putInt("port", parseInt(portInput, 5201))
            .putInt("duration", parseInt(durationInput, 10))
            .putInt("interval", parseInt(intervalInput, 1))
            .putString("udpRate", udpRateInput.getText().toString().trim())
            .putString("extra", extraInput.getText().toString().trim())
            .putBoolean("udp", udpCheck.isChecked())
            .putBoolean("bindDev", bindDevCheck.isChecked())
            .putBoolean("keepAwake", keepAwakeCheck.isChecked())
            .putInt("cfSize", cfSizeInput != null ? parseInt(cfSizeInput, 25) : 25)
            .putInt("cfStreams", cfStreamsInput != null ? parseInt(cfStreamsInput, 4) : 4)
            .putBoolean("cfTimeMode", cfTimeModeCheck != null && cfTimeModeCheck.isChecked())
            .putInt("cfDuration", cfDurationInput != null ? parseInt(cfDurationInput, 10) : 10)
            .putInt("cfWarmup", cfWarmupInput != null ? parseInt(cfWarmupInput, 1) : 1)
            .putInt("cfIpMode", cfIpSpinner != null ? cfIpSpinner.getSelectedItemPosition() : 0)
            .apply();
        // インタフェース行ごとの選択と宛先も保存する
        SharedPreferences.Editor ed = prefs().edit();
        for (IfaceRow row : ifaceRows) {
            ed.putBoolean("row_checked_" + row.key(), row.check.isChecked());
            ed.putString("row_host_" + row.key(), row.hostInput.getText().toString().trim());
            ed.putInt("row_port_" + row.key(), parseInt(row.portInput, 5201));
        }
        ed.apply();
    }

    private int parseInt(EditText e, int def) {
        try { return Integer.parseInt(e.getText().toString().trim()); }
        catch (Exception ex) { return def; }
    }

    // ================================================================
    //  Interface detection (rmnet_data*)
    // ================================================================
    /**
     * rmnet_data 系インタフェースを自動取得する。
     * 1) NetworkInterface API
     * 2) `ip -o addr show` のシェル出力（APIで拾えない場合の補完）
     * の両方をマージする。rmnet_data を先頭に、それ以外の rmnet / ccmni、
     * wlan 等の順に並べる。
     */
    private ArrayList<IfaceInfo> detectInterfaces() {
        Map<String, IfaceInfo> map = new LinkedHashMap<>();
        // 1) NetworkInterface
        try {
            Enumeration<NetworkInterface> en = NetworkInterface.getNetworkInterfaces();
            while (en != null && en.hasMoreElements()) {
                NetworkInterface ni = en.nextElement();
                IfaceInfo info = map.get(ni.getName());
                if (info == null) { info = new IfaceInfo(); info.name = ni.getName(); map.put(info.name, info); }
                try { info.up = ni.isUp(); } catch (Exception ignored) {}
                Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress a = addrs.nextElement();
                    if (a.isLoopbackAddress()) continue;
                    String host = a.getHostAddress();
                    if (host == null) continue;
                    int pct = host.indexOf('%');
                    if (pct >= 0) host = host.substring(0, pct);
                    if (a instanceof Inet4Address) { if (info.ipv4.isEmpty()) info.ipv4 = host; }
                    else if (info.ipv6.isEmpty()) info.ipv6 = host;
                }
            }
        } catch (Exception ignored) {}
        // 2) ip command fallback / complement
        try {
            Process p = new ProcessBuilder("ip", "-o", "addr", "show").redirectErrorStream(true).start();
            BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()));
            String line;
            Pattern pat = Pattern.compile("^\\d+:\\s+(\\S+)\\s+inet6?\\s+([0-9a-fA-F.:]+)");
            while ((line = br.readLine()) != null) {
                Matcher m = pat.matcher(line.trim());
                if (!m.find()) continue;
                String name = m.group(1);
                int at = name.indexOf('@'); if (at >= 0) name = name.substring(0, at);
                String ip = m.group(2);
                IfaceInfo info = map.get(name);
                if (info == null) { info = new IfaceInfo(); info.name = name; info.up = true; map.put(name, info); }
                if (ip.contains(":")) { if (info.ipv6.isEmpty()) info.ipv6 = ip; }
                else if (info.ipv4.isEmpty()) info.ipv4 = ip;
            }
            p.waitFor(3, TimeUnit.SECONDS);
        } catch (Exception ignored) {}

        ArrayList<IfaceInfo> all = new ArrayList<>(map.values());
        // ループバックと IP の無いインタフェースは除外（ただし rmnet_data は IP なしでも残す）
        ArrayList<IfaceInfo> kept = new ArrayList<>();
        for (IfaceInfo i : all) {
            if ("lo".equals(i.name)) continue;
            if (i.name.startsWith("dummy")) continue;
            if (i.displayIp().isEmpty() && !i.name.startsWith("rmnet_data")) continue;
            kept.add(i);
        }
        kept.sort((a, b) -> {
            int ra = rank(a.name), rb = rank(b.name);
            if (ra != rb) return Integer.compare(ra, rb);
            return a.name.compareTo(b.name);
        });
        return kept;
    }

    private static int rank(String name) {
        if (name.startsWith("rmnet_data")) return 0;
        if (name.startsWith("ccmni")) return 0; // MediaTek系のモバイル回線 (rmnet_data の MediaTek 版)
        if (name.startsWith("rmnet")) return 1;
        if (name.startsWith("wlan")) return 2;
        if (name.startsWith("eth")) return 3;
        return 4;
    }

    private void refreshInterfaces() {
        new Thread(() -> {
            ArrayList<IfaceInfo> found = detectInterfaces();
            handler.post(() -> {
                ifaces.clear(); ifaces.addAll(found);
                buildIfaceRows();
                // 一覧は行表示と重複するので、警告があるときだけ出す
                StringBuilder sb = new StringBuilder();
                int cellCount = 0;
                for (IfaceInfo i : ifaces) if (i.name.startsWith("rmnet_data") || i.name.startsWith("ccmni")) cellCount++;
                if (ifaces.isEmpty()) {
                    sb.append(getString(R.string.iface_none));
                } else if (cellCount == 0) {
                    sb.append(getString(R.string.iface_no_cellular));
                }
                ifaceDetailView.setText(sb.toString());
                ifaceDetailView.setVisibility(sb.length() == 0 ? View.GONE : View.VISIBLE);
            });
        }).start();
    }

    /** 並列実行の単位 = インタフェース行。チェックした行だけが同時実行され、
     *  行ごとに宛先ホストとポートを分けられる（iperf3サーバーは1宛先で1テストしか受けないため）。 */
    private void buildIfaceRows() {
        if (ifaceRowsBox == null) return;
        ifaceRowsBox.removeAllViews();
        ifaceRows.clear();
        String globalHost = hostInput == null ? "" : hostInput.getText().toString().trim();
        int basePort = portInput == null ? 5201 : parseInt(portInput, 5201);
        // デフォルト経路の行 + 検出インタフェースの行
        ArrayList<IfaceInfo> all = new ArrayList<>();
        all.add(null);
        all.addAll(ifaces);
        int idx = 0;
        for (IfaceInfo info : all) {
            IfaceRow row = new IfaceRow();
            row.info = info;
            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(dp(12), dp(8), dp(12), dp(10));
            GradientDrawable bg = roundRect(Color.WHITE, 14); bg.setStroke(dp(1), BORDER);
            box.setBackground(bg);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            blp.setMargins(0, dp(8), 0, 0);
            box.setLayoutParams(blp);

            row.check = new CheckBox(this);
            if (info == null) row.check.setText(getString(R.string.iface_default_row));
            else row.check.setText(info.label() + (isCellular(info.name) ? getString(R.string.iface_cellular_suffix) : ""));
            row.check.setTextSize(14);
            box.addView(row.check);

            LinearLayout hp = new LinearLayout(this);
            hp.setOrientation(LinearLayout.HORIZONTAL);
            // 左列: 宛先ホスト (iperf / ping 共通)
            LinearLayout colH = new LinearLayout(this);
            colH.setOrientation(LinearLayout.VERTICAL);
            TextView lh = new TextView(this); lh.setText(getString(R.string.iface_host_common)); lh.setTextSize(11); lh.setTextColor(TEXT_MUTED);
            colH.addView(lh);
            row.hostInput = input(getString(R.string.iface_host_hint), android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
            row.hostInput.setTextSize(14);
            colH.addView(row.hostInput, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            hp.addView(colH, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            // 右列: ポート (iperf3 のみ使用)
            LinearLayout colP = new LinearLayout(this);
            colP.setOrientation(LinearLayout.VERTICAL);
            TextView lp2 = new TextView(this); lp2.setText(getString(R.string.iface_port_iperf)); lp2.setTextSize(11); lp2.setTextColor(TEXT_MUTED);
            colP.addView(lp2);
            row.portInput = input(getString(R.string.iface_port_hint), android.text.InputType.TYPE_CLASS_NUMBER);
            row.portInput.setTextSize(14);
            colP.addView(row.portInput, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            LinearLayout.LayoutParams plp2 = new LinearLayout.LayoutParams(dp(110), ViewGroup.LayoutParams.WRAP_CONTENT);
            plp2.setMargins(dp(8), 0, 0, 0);
            hp.addView(colP, plp2);
            box.addView(hp);

            // 保存値があれば復元、なければ既定値（宛先=全体設定、ポート=既定+連番）
            SharedPreferences p = prefs();
            String hk = "row_host_" + row.key(), pk = "row_port_" + row.key(), ck = "row_checked_" + row.key();
            row.hostInput.setText(p.contains(hk) ? p.getString(hk, "") : globalHost);
            row.portInput.setText(String.valueOf(p.contains(pk) ? p.getInt(pk, basePort) : basePort + idx));
            if (p.contains(ck)) row.check.setChecked(p.getBoolean(ck, false));
            else row.check.setChecked(info != null && !info.ipv4.isEmpty()); // 初回は IPv4 のある実インタフェースを全部選択
            ifaceRows.add(row);
            ifaceRowsBox.addView(box);
            idx++;
        }
    }

    private static boolean isCellular(String name) {
        return name.startsWith("rmnet") || name.startsWith("ccmni");
    }

    // ================================================================
    //  iperf3 binary detection
    // ================================================================
    /** APK同梱の iperf3（jniLibs の libiperf3.so として入れ、インストール時に
     *  nativeLibraryDir へ展開される。ここはアプリから実行可能な場所なので root 不要）。 */
    private String bundledIperfPath() {
        try {
            File f = new File(getApplicationInfo().nativeLibraryDir, "libiperf3.so");
            if (f.exists()) return f.getAbsolutePath();
        } catch (Exception ignored) {}
        return null;
    }

    private void checkIperf() {
        iperfStatusView.setText(getString(R.string.iperf_searching));
        new Thread(() -> {
            String custom = binaryPathInput.getText().toString().trim();
            ArrayList<String> candidates = new ArrayList<>();
            if (!custom.isEmpty()) candidates.add(custom);
            String bundled = bundledIperfPath();
            if (bundled != null) candidates.add(bundled);
            candidates.add("iperf3");
            candidates.add("/system/bin/iperf3");
            candidates.add("/system/xbin/iperf3");
            candidates.add("/vendor/bin/iperf3");
            candidates.add("/data/local/tmp/iperf3");
            String found = null, version = "";
            for (String c : candidates) {
                try {
                    if (c.contains("/") && c.contains(" ") == false && !c.equals("iperf3")) {
                        // パス指定の場合は存在チェック（PATH検索の "iperf3" は除く）
                        if (c.startsWith("/") && !new File(c).exists()) continue;
                    }
                    Process p = new ProcessBuilder(c, "--version").redirectErrorStream(true).start();
                    BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()));
                    String first = br.readLine();
                    boolean ok = p.waitFor(3, TimeUnit.SECONDS) && p.exitValue() == 0;
                    if (ok) { found = c; version = first == null ? "" : first.trim(); break; }
                } catch (Exception ignored) {}
            }
            iperfPath = found; iperfVersion = version;
            handler.post(() -> {
                if (iperfPath != null) {
                    String bundledNow = bundledIperfPath();
                    boolean isBundled = bundledNow != null && bundledNow.equals(iperfPath);
                    iperfStatusView.setText(getString(isBundled ? R.string.iperf_available_bundled : R.string.iperf_available, iperfPath, iperfVersion));
                    iperfStatusView.setTextColor(OK_GREEN);
                } else {
                    iperfStatusView.setText(getString(R.string.iperf_not_found));
                    iperfStatusView.setTextColor(DANGER);
                }
            });
        }).start();
    }

    // ================================================================
    //  ping (system ping binary, per-interface parallel)
    // ================================================================
    private void checkPing() {
        new Thread(() -> {
            String[] candidates = {"ping", "/system/bin/ping"};
            String found = null;
            for (String c : candidates) {
                try {
                    Process pr = new ProcessBuilder(c, "-c", "1", "-W", "1", "127.0.0.1").redirectErrorStream(true).start();
                    BufferedReader br = new BufferedReader(new InputStreamReader(pr.getInputStream()));
                    String line; boolean ok = false;
                    while ((line = br.readLine()) != null) if (line.contains("bytes from")) ok = true;
                    pr.waitFor(4, TimeUnit.SECONDS);
                    if (ok) { found = c; break; }
                } catch (Exception ignored) {}
            }
            pingPath = found;
            handler.post(() -> {
                if (pingStatusView == null) return;
                if (pingPath != null) {
                    pingStatusView.setText(getString(R.string.ping_available, pingPath));
                    pingStatusView.setTextColor(OK_GREEN);
                } else {
                    pingStatusView.setText(getString(R.string.ping_unavailable));
                    pingStatusView.setTextColor(DANGER);
                }
            });
        }).start();
    }

    private List<String> buildPingCommand(String binary, String host, IfaceInfo iface, int count) {
        ArrayList<String> cmd = new ArrayList<>();
        cmd.add(binary);
        cmd.add("-c"); cmd.add(String.valueOf(count));
        cmd.add("-W"); cmd.add("2");
        if (iface != null) { cmd.add("-I"); cmd.add(iface.name); } // ping の -I はインタフェース名指定が標準
        cmd.add(host);
        return cmd;
    }

    private void startPing() {
        if (!runners.isEmpty()) {
            for (Runner r : runners) if (!r.finished) {
                Toast.makeText(this, getString(R.string.toast_running), Toast.LENGTH_SHORT).show(); return;
            }
        }
        if (pingPath == null) { Toast.makeText(this, getString(R.string.toast_ping_unavailable), Toast.LENGTH_LONG).show(); return; }
        String globalHost = hostInput.getText().toString().trim();
        ArrayList<IfaceRow> targets = new ArrayList<>();
        for (IfaceRow row : ifaceRows) if (row.check.isChecked()) targets.add(row);
        if (targets.isEmpty()) {
            Toast.makeText(this, getString(R.string.toast_ping_select), Toast.LENGTH_LONG).show(); return;
        }
        int count = Math.max(1, parseInt(pingCountInput, 10));
        savePrefs();
        runners.clear();
        resultsBox.removeAllViews();
        clearGraphs();
        pingSummaryView.setText(getString(R.string.ping_running_summary, targets.size(), count));
        setRunningUi(true);
        acquireWake();
        int i = 0;
        for (IfaceRow row : targets) {
            String host = row.hostInput.getText().toString().trim();
            if (host.isEmpty()) host = globalHost;
            if (host.isEmpty()) { Toast.makeText(this, getString(R.string.toast_dest_empty, row.displayName()), Toast.LENGTH_SHORT).show(); continue; }
            Runner r = new Runner();
            r.index = i++; r.reverse = false; r.isPing = true;
            attachGraph(r, true, row.displayName());
            r.label = row.displayName() + " → " + host + "  ping";
            addRunnerCard(r);
            runners.add(r);
            startRunner(r, buildPingCommand(pingPath, host, row.info, count));
        }
        if (runners.isEmpty()) { setRunningUi(false); releaseWake(); }
    }


    // ================================================================
    //  Cloudflare speed test (serverless, per-interface)
    // ================================================================
    private Network findNetworkForIface(String ifaceName) {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            if (cm == null) return null;
            for (Network n : cm.getAllNetworks()) {
                LinkProperties lp = cm.getLinkProperties(n);
                if (lp != null && ifaceName.equals(lp.getInterfaceName())) return n;
            }
        } catch (Exception ignored) {}
        return null;
    }

    private static String readHttpLine(InputStream in) throws Exception {
        StringBuilder sb = new StringBuilder();
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') break;
            if (c != '\r') sb.append((char) c);
        }
        return sb.toString();
    }

    static class HttpResp {
        String status = "";
        long contentLength = -1;
        boolean chunked = false;
    }

    private static HttpResp readHttpResponseHead(InputStream in) throws Exception {
        HttpResp r = new HttpResp();
        r.status = readHttpLine(in);
        String line;
        while (!(line = readHttpLine(in)).isEmpty()) {
            String low = line.toLowerCase(Locale.US);
            if (low.startsWith("content-length:")) {
                try { r.contentLength = Long.parseLong(line.substring(15).trim()); } catch (Exception ignored) {}
            } else if (low.startsWith("transfer-encoding:") && low.contains("chunked")) {
                r.chunked = true;
            }
        }
        return r;
    }

    private static long readHttpBody(InputStream in, HttpResp resp, byte[] buf) throws Exception {
        long total = 0;
        if (resp.chunked) {
            while (true) {
                String sizeLine = readHttpLine(in);
                int semi = sizeLine.indexOf(';');
                if (semi >= 0) sizeLine = sizeLine.substring(0, semi);
                long size;
                try { size = Long.parseLong(sizeLine.trim(), 16); } catch (Exception e) { break; }
                if (size <= 0) {
                    String t;
                    while (!(t = readHttpLine(in)).isEmpty()) { /* trailer */ }
                    break;
                }
                long remain = size;
                while (remain > 0) {
                    int n = in.read(buf, 0, (int) Math.min(buf.length, remain));
                    if (n == -1) return total;
                    remain -= n; total += n;
                }
                readHttpLine(in); // chunk 末尾 CRLF
            }
            return total;
        }
        if (resp.contentLength >= 0) {
            long remain = resp.contentLength;
            while (remain > 0) {
                int n = in.read(buf, 0, (int) Math.min(buf.length, remain));
                if (n == -1) break;
                remain -= n; total += n;
            }
            return total;
        }
        int n;
        while ((n = in.read(buf)) != -1) total += n;
        return total;
    }

    static class CfBind {
        Network net;
        boolean fromRequest;
        boolean ipBind;
        String desc = "";
        InetAddress[] addrs;
    }

    /** バインドする回線の決定と DNS 解決（IPバージョンの絞り込み・優先順位付けを含む）。全ストリームで共用する。 */
    private CfBind resolveCfBind(Runner r, IfaceRow row, int ipMode) throws Exception {
        CfBind b = new CfBind();
        ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
        b.desc = getString(R.string.cf_bind_default);
        if (row.info != null && cm != null) {
            Network matched = findNetworkForIface(row.info.name);
            if (matched != null) {
                Socket probe = new Socket();
                try {
                    matched.bindSocket(probe);
                    b.net = matched;
                    b.desc = getString(R.string.cf_bind_network, row.info.name);
                } catch (Exception bindErr) {
                    final String be = bindErr.getMessage();
                    handler.post(() -> { r.logBuf.append(getString(R.string.cf_bind_socket_failed, be)); r.logView.setText(r.logBuf.toString()); });
                } finally {
                    try { probe.close(); } catch (Exception ignored) {}
                }
            }
            if (b.net == null) {
                int transport = -1;
                if (matched != null) {
                    NetworkCapabilities nc = cm.getNetworkCapabilities(matched);
                    if (nc != null) {
                        if (nc.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) transport = NetworkCapabilities.TRANSPORT_CELLULAR;
                        else if (nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) transport = NetworkCapabilities.TRANSPORT_WIFI;
                        else if (nc.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) transport = NetworkCapabilities.TRANSPORT_ETHERNET;
                    }
                }
                if (transport < 0) transport = guessTransportByName(row.info.name);
                if (transport >= 0) {
                    handler.post(() -> r.statusView.setText(getString(R.string.cf_acquiring)));
                    Network reqNet = requestNetworkSync(cm, transport, r);
                    synchronized (r.cfDiag) {
                        for (String d : r.cfDiag) {
                            final String dd = d;
                            handler.post(() -> { r.logBuf.append(dd).append("\n"); r.logView.setText(r.logBuf.toString()); });
                        }
                    }
                    if (reqNet != null) {
                        b.net = reqNet;
                        b.fromRequest = true;
                        String ifName = "?";
                        String linkInfo = "";
                        try {
                            LinkProperties lp = cm.getLinkProperties(reqNet);
                            if (lp != null) {
                                if (lp.getInterfaceName() != null) ifName = lp.getInterfaceName();
                                linkInfo = getString(R.string.cf_link_info, String.valueOf(lp.getLinkAddresses()), String.valueOf(lp.getDnsServers()));
                            }
                        } catch (Exception ignored) {}
                        b.desc = getString(R.string.cf_bind_request, ifName);
                        final String li = getString(R.string.cf_acquired, linkInfo);
                        handler.post(() -> { r.logBuf.append(li).append("\n"); r.logView.setText(r.logBuf.toString()); });
                    } else {
                        handler.post(() -> { r.logBuf.append(getString(R.string.cf_request_fallback)); r.logView.setText(r.logBuf.toString()); });
                    }
                }
            }
            if (b.net == null && !row.info.displayIp().isEmpty()) {
                b.desc = getString(R.string.cf_bind_source_ip, row.info.displayIp());
                b.ipBind = true;
            }
        }
        final String bd = b.desc;
        handler.post(() -> { r.logBuf.append(getString(R.string.cf_bind_method, bd)); r.logView.setText(r.logBuf.toString()); });
        InetAddress[] all = b.net != null
            ? b.net.getAllByName("speed.cloudflare.com")
            : InetAddress.getAllByName("speed.cloudflare.com");
        ArrayList<InetAddress> list = new ArrayList<>();
        for (InetAddress a : all) {
            if (ipMode == 2 && !(a instanceof Inet4Address)) continue; // IPv4のみ
            if (ipMode == 3 && !(a instanceof Inet6Address)) continue; // IPv6のみ
            list.add(a);
        }
        if (list.isEmpty()) {
            throw new Exception(getString(ipMode == 3 ? R.string.cf_resolve_ipv6_fail : ipMode == 2 ? R.string.cf_resolve_ipv4_fail : R.string.cf_resolve_fail));
        }
        boolean preferV6 = ipMode == 1 || (ipMode == 0 && row.info != null
            && guessTransportByName(row.info.name) == NetworkCapabilities.TRANSPORT_CELLULAR);
        if (preferV6) list.sort((x, y) -> Boolean.compare(y instanceof Inet6Address, x instanceof Inet6Address));
        b.addrs = list.toArray(new InetAddress[0]);
        StringBuilder sb = new StringBuilder(getString(R.string.cf_resolved, b.addrs.length));
        for (InetAddress a : b.addrs) sb.append(" ").append(a.getHostAddress());
        final String dl = sb.toString();
        handler.post(() -> { r.logBuf.append(dl).append("\n"); r.logView.setText(r.logBuf.toString()); });
        return b;
    }

    /** 1ストリーム分の接続を確立する。アドレスは streamIdx からローテーションして順に試す。 */
    private SSLSocket connectCfStream(Runner r, CfBind bind, IfaceRow row, int streamIdx) throws Exception {
        int tries = Math.min(bind.addrs.length, 4);
        Exception last = null;
        for (int k = 0; k < tries; k++) {
            InetAddress addr = bind.addrs[(streamIdx + k) % bind.addrs.length];
            Socket raw = bind.fromRequest ? bind.net.getSocketFactory().createSocket() : new Socket();
            try {
                if (bind.net != null && !bind.fromRequest) bind.net.bindSocket(raw);
                else if (bind.ipBind) raw.bind(new InetSocketAddress(InetAddress.getByName(row.info.displayIp()), 0));
                synchronized (r.cfSockets) { r.cfSockets.add(raw); }
                raw.connect(new InetSocketAddress(addr, 443), 12000);
                SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
                SSLSocket t = (SSLSocket) factory.createSocket(raw, "speed.cloudflare.com", 443, true);
                SSLParameters params = t.getSSLParameters();
                params.setServerNames(Collections.singletonList(new SNIHostName("speed.cloudflare.com")));
                t.setSSLParameters(params);
                t.setSoTimeout(60000);
                t.startHandshake();
                return t;
            } catch (Exception ce) {
                last = ce;
                synchronized (r.cfSockets) { r.cfSockets.remove(raw); }
                try { raw.close(); } catch (Exception ignored) {}
                if (r.stopped) break;
            }
        }
        throw last != null ? last : new Exception(getString(R.string.cf_connect_failed));
    }


    private ArrayList<IfaceRow> checkedRowsOrToast() {
        ArrayList<IfaceRow> targets = new ArrayList<>();
        for (IfaceRow row : ifaceRows) if (row.check.isChecked()) targets.add(row);
        if (targets.isEmpty()) {
            Toast.makeText(this, getString(R.string.toast_select_iface), Toast.LENGTH_LONG).show();
            return null;
        }
        for (Runner r : runners) if (!r.finished) {
            Toast.makeText(this, getString(R.string.toast_running), Toast.LENGTH_SHORT).show(); return null;
        }
        return targets;
    }

    private void startCf(boolean download) {
        ArrayList<IfaceRow> targets = checkedRowsOrToast();
        if (targets == null) return;
        int sizeMb = Math.max(1, Math.min(500, parseInt(cfSizeInput, 25)));
        long bytes = sizeMb * 1_000_000L;
        int streams = Math.max(1, Math.min(8, parseInt(cfStreamsInput, 4)));
        boolean timeMode = cfTimeModeCheck.isChecked();
        int durationSec = Math.max(3, Math.min(120, parseInt(cfDurationInput, 10)));
        int warmupSec = Math.max(0, Math.min(10, parseInt(cfWarmupInput, 1)));
        int ipMode = cfIpSpinner.getSelectedItemPosition();
        savePrefs();
        runners.clear();
        resultsBox.removeAllViews();
        clearGraphs();
        cfSummaryView.setText(getString(R.string.cf_summary_running,
            getString(download ? R.string.download : R.string.upload), targets.size(),
            timeMode ? getString(R.string.cf_seconds, durationSec) : getString(R.string.cf_mb, sizeMb), streams));
        setRunningUi(true);
        acquireWake();
        int i = 0;
        for (IfaceRow row : targets) {
            Runner r = new Runner();
            r.index = i++; r.isCf = true; r.reverse = download;
            attachGraph(r, false, row.displayName());
            r.label = row.displayName() + " → speed.cloudflare.com";
            addRunnerCard(r);
            runners.add(r);
            startCfRunner(r, row, download, streams, bytes, timeMode, durationSec, warmupSec, ipMode);
        }
        if (runners.isEmpty()) { setRunningUi(false); releaseWake(); }
    }

    private void startCfLatency() {
        ArrayList<IfaceRow> targets = checkedRowsOrToast();
        if (targets == null) return;
        int ipMode = cfIpSpinner.getSelectedItemPosition();
        savePrefs();
        runners.clear();
        resultsBox.removeAllViews();
        clearGraphs();
        cfSummaryView.setText(getString(R.string.cf_latency_summary_running, targets.size()));
        setRunningUi(true);
        acquireWake();
        int i = 0;
        for (IfaceRow row : targets) {
            Runner r = new Runner();
            r.index = i++; r.isCf = true; r.isCfLatency = true;
            attachGraph(r, true, row.displayName());
            r.label = row.displayName() + " → speed.cloudflare.com";
            addRunnerCard(r);
            runners.add(r);
            runCfLatency(r, row, ipMode);
        }
        if (runners.isEmpty()) { setRunningUi(false); releaseWake(); }
    }

    private void runCfLatency(Runner r, IfaceRow row, int ipMode) {
        r.statusView.setText(getString(R.string.status_connecting));
        r.logBuf.append(getString(R.string.cf_latency_log));
        r.logView.setText(r.logBuf.toString());
        r.thread = new Thread(() -> {
            try {
                CfBind bind = resolveCfBind(r, row, ipMode);
                SSLSocket tls = connectCfStream(r, bind, row, 0);
                InputStream in = tls.getInputStream();
                OutputStream out = tls.getOutputStream();
                ArrayList<Double> samples = new ArrayList<>();
                byte[] buf = new byte[8192];
                for (int i = 0; i < 10 && !r.stopped; i++) {
                    long t0 = System.nanoTime();
                    out.write("GET /__down?bytes=0 HTTP/1.1\r\nHost: speed.cloudflare.com\r\nUser-Agent: MultiNetMeasure\r\n\r\n".getBytes("UTF-8"));
                    out.flush();
                    HttpResp resp = readHttpResponseHead(in);
                    if (!resp.status.contains("200")) throw new Exception(getString(R.string.cf_response, resp.status));
                    readHttpBody(in, resp, buf);
                    double ms = (System.nanoTime() - t0) / 1e6;
                    samples.add(ms);
                    final String sl = String.format(Locale.US, "  #%d %.1f ms", i + 1, ms);
                    final float msF = (float) ms;
                    handler.post(() -> { r.logBuf.append(sl).append("\n"); r.logView.setText(r.logBuf.toString()); r.statusView.setText(getString(R.string.cf_latency_progress, samples.size())); addGraphSample(r, msF); });
                }
                try { tls.close(); } catch (Exception ignored) {}
                if (samples.size() < 3) throw new Exception(getString(R.string.cf_samples_insufficient, samples.size()));
                double sum = 0, mn = Double.MAX_VALUE, mx = 0;
                for (double v : samples) { sum += v; mn = Math.min(mn, v); mx = Math.max(mx, v); }
                r.avgMs = sum / samples.size();
                r.cfMinMs = mn; r.cfMaxMs = mx; r.cfSamples = samples.size();
                if (samples.size() >= 2) {
                    double d = 0;
                    for (int i = 1; i < samples.size(); i++) d += Math.abs(samples.get(i) - samples.get(i - 1));
                    r.cfJitterMs = d / (samples.size() - 1);
                }
                final String done = getString(R.string.cf_latency_result,
                    r.avgMs, r.cfMinMs, r.cfMaxMs, r.cfJitterMs, r.cfSamples);
                handler.post(() -> { r.logBuf.append(done); r.logView.setText(r.logBuf.toString()); });
                finishCf(r, null);
            } catch (Exception e) {
                finishCf(r, r.stopped ? null : (e.getMessage() != null ? e.getMessage() : e.toString()));
            }
        });
        r.thread.start();
    }


    private void startCfRunner(Runner r, IfaceRow row, boolean download, int streams, long bytes,
                                 boolean timeMode, int durationSec, int warmupSec, int ipMode) {
        r.statusView.setText(getString(R.string.status_connecting));
        r.logBuf.append(getString(download ? R.string.cf_download_log : R.string.cf_upload_log, streams,
            timeMode ? getString(R.string.cf_time_mode_part, durationSec) : getString(R.string.cf_size_mode_part),
            warmupSec > 0 ? getString(R.string.cf_warmup_part, warmupSec) : ""));
        r.logView.setText(r.logBuf.toString());
        r.thread = new Thread(() -> {
            try {
                CfBind bind = resolveCfBind(r, row, ipMode);
                final long warmupNs = warmupSec * 1_000_000_000L;
                final AtomicLong totalAll = new AtomicLong(0);
                final AtomicLong totalCounted = new AtomicLong(0);
                final AtomicLong startNano = new AtomicLong(0);
                final AtomicInteger doneCount = new AtomicInteger(0);
                final AtomicInteger okCount = new AtomicInteger(0);
                final AtomicReference<String> firstErr = new AtomicReference<>(null);
                ArrayList<Thread> pool = new ArrayList<>();

                // 進捗表示（集計対象バイト数ベース）
                final Runnable[] progressRef = new Runnable[1];
                progressRef[0] = () -> {
                    long s0 = startNano.get();
                    long counted = totalCounted.get();
                    double sec = 0;
                    if (s0 > 0) {
                        long from = warmupNs > 0 ? s0 + warmupNs : s0;
                        sec = (System.nanoTime() - from) / 1e9;
                    }
                    final double mbps = sec > 0 && counted > 0 ? counted * 8.0 / sec / 1e6 : 0;
                    final long tt = totalAll.get();
                    final int dc = doneCount.get();
                    handler.post(() -> {
                        if (mbps > 0) { r.lastMbps = mbps; addGraphSample(r, (float) mbps); }
                        r.statusView.setText(getString(R.string.cf_progress, tt / 1e6, mbps, dc, streams));
                    });
                };

                for (int si = 0; si < streams; si++) {
                    final int streamIdx = si;
                    Thread st = new Thread(() -> {
                        try {
                            if (timeMode) {
                                runCfTimedStream(r, bind, row, streamIdx, download, durationSec, warmupNs,
                                    totalAll, totalCounted, startNano, progressRef[0]);
                            } else if (download) {
                                long perStream = (bytes + streams - 1) / streams;
                                SSLSocket tls = connectCfStream(r, bind, row, streamIdx);
                                InputStream in = tls.getInputStream();
                                OutputStream out = tls.getOutputStream();
                                String req = "GET /__down?bytes=" + perStream + " HTTP/1.1\r\nHost: speed.cloudflare.com\r\nUser-Agent: MultiNetMeasure\r\nConnection: close\r\n\r\n";
                                out.write(req.getBytes("UTF-8"));
                                out.flush();
                                String status = readHttpLine(in);
                                if (!status.contains("200")) throw new Exception(getString(R.string.cf_response, status));
                                String line;
                                while (!(line = readHttpLine(in)).isEmpty()) { /* skip headers */ }
                                startNano.compareAndSet(0, System.nanoTime());
                                byte[] buf = new byte[65536];
                                long lastPost = 0;
                                int n;
                                while ((n = in.read(buf)) != -1) {
                                    totalAll.addAndGet(n);
                                    if (System.nanoTime() - startNano.get() >= warmupNs) totalCounted.addAndGet(n);
                                    r.cfBytes = totalAll.get();
                                    long now = System.currentTimeMillis();
                                    if (now - lastPost > 500) { lastPost = now; progressRef[0].run(); }
                                }
                                try { tls.close(); } catch (Exception ignored) {}
                            } else {
                                long perStream = (bytes + streams - 1) / streams;
                                SSLSocket tls = connectCfStream(r, bind, row, streamIdx);
                                InputStream in = tls.getInputStream();
                                OutputStream out = tls.getOutputStream();
                                String head = "POST /__up HTTP/1.1\r\nHost: speed.cloudflare.com\r\nUser-Agent: MultiNetMeasure\r\nContent-Type: application/octet-stream\r\nContent-Length: " + perStream + "\r\nConnection: close\r\n\r\n";
                                out.write(head.getBytes("UTF-8"));
                                startNano.compareAndSet(0, System.nanoTime());
                                byte[] buf = new byte[65536];
                                long sentLocal = 0; long lastPost = 0;
                                while (sentLocal < perStream) {
                                    int chunk = (int) Math.min(buf.length, perStream - sentLocal);
                                    out.write(buf, 0, chunk);
                                    sentLocal += chunk;
                                    totalAll.addAndGet(chunk);
                                    if (System.nanoTime() - startNano.get() >= warmupNs) totalCounted.addAndGet(chunk);
                                    r.cfBytes = totalAll.get();
                                    long now = System.currentTimeMillis();
                                    if (now - lastPost > 500) { lastPost = now; progressRef[0].run(); }
                                }
                                out.flush();
                                String status = readHttpLine(in);
                                if (!status.contains("200")) throw new Exception(getString(R.string.cf_response, status));
                                while (!readHttpLine(in).isEmpty()) { /* skip headers */ }
                                byte[] drain = new byte[8192];
                                while (in.read(drain) != -1) { /* drain body */ }
                                try { tls.close(); } catch (Exception ignored) {}
                            }
                            okCount.incrementAndGet();
                        } catch (Exception e) {
                            if (!r.stopped) {
                                firstErr.compareAndSet(null, e.getMessage() != null ? e.getMessage() : e.toString());
                                final String fe = getString(R.string.cf_stream_failed, streamIdx + 1, String.valueOf(e.getMessage()));
                                handler.post(() -> { r.logBuf.append(fe).append("\n"); r.logView.setText(r.logBuf.toString()); });
                            }
                        } finally {
                            doneCount.incrementAndGet();
                        }
                    });
                    pool.add(st);
                    st.start();
                }
                for (Thread st : pool) { try { st.join(); } catch (InterruptedException ignored) {} }

                long s0 = startNano.get();
                long endNano = System.nanoTime();
                long counted = totalCounted.get();
                long all = totalAll.get();
                boolean usedWarmup = warmupNs > 0 && counted > 0 && s0 > 0 && endNano > s0 + warmupNs;
                if (s0 > 0 && (usedWarmup ? counted > 0 : all > 0)) {
                    double sec;
                    long useBytes;
                    if (usedWarmup) { sec = (endNano - (s0 + warmupNs)) / 1e9; useBytes = counted; }
                    else { sec = (endNano - s0) / 1e9; useBytes = all; }
                    r.finalMbps = sec > 0 ? useBytes * 8.0 / sec / 1e6 : 0;
                    final String done = getString(R.string.cf_transfer_result,
                        useBytes / 1e6, sec, r.finalMbps, okCount.get(), streams,
                        (okCount.get() == 0 ? getString(R.string.cf_all_partial) : "") + (usedWarmup ? getString(R.string.cf_warmup_excluded, warmupSec) : (warmupNs > 0 ? getString(R.string.cf_warmup_full) : "")));
                    handler.post(() -> { r.logBuf.append(done); r.logView.setText(r.logBuf.toString()); });
                    finishCf(r, null);
                } else {
                    finishCf(r, r.stopped ? null : (firstErr.get() != null ? firstErr.get() : getString(R.string.cf_all_failed)));
                }
            } catch (Exception e) {
                finishCf(r, r.stopped ? null : (e.getMessage() != null ? e.getMessage() : e.toString()));
            }
        });
        r.thread.start();
    }

    /** 時間指定モードの1ストリーム: 制限時間いっぱいまでチャンク要求を繰り返す。 */
    private void runCfTimedStream(Runner r, CfBind bind, IfaceRow row, int streamIdx, boolean download,
                                  int durationSec, long warmupNs,
                                  AtomicLong totalAll, AtomicLong totalCounted, AtomicLong startNano,
                                  Runnable progress) throws Exception {
        long chunkBytes = download ? 10_000_000L : 5_000_000L;
        final long chunkCap = download ? 100_000_000L : 50_000_000L;
        final long durationNs = durationSec * 1_000_000_000L;
        int chunksDone = 0;
        boolean retried429 = false;
        byte[] buf = new byte[65536];
        while (!r.stopped) {
            long s0 = startNano.get();
            if (s0 > 0 && System.nanoTime() - s0 >= durationNs) break;
            long chunkStartNs = System.nanoTime();
            try {
                SSLSocket tls = connectCfStream(r, bind, row, streamIdx);
                try {
                    InputStream in = tls.getInputStream();
                    OutputStream out = tls.getOutputStream();
                    if (download) {
                        String req = "GET /__down?bytes=" + chunkBytes + " HTTP/1.1\r\nHost: speed.cloudflare.com\r\nUser-Agent: MultiNetMeasure\r\nConnection: close\r\n\r\n";
                        out.write(req.getBytes("UTF-8"));
                        out.flush();
                        String status = readHttpLine(in);
                        if (!status.contains("200")) throw new Exception(getString(R.string.cf_response, status));
                        String line;
                        while (!(line = readHttpLine(in)).isEmpty()) { /* skip headers */ }
                        startNano.compareAndSet(0, System.nanoTime());
                        int n;
                        while ((n = in.read(buf)) != -1) {
                            totalAll.addAndGet(n);
                            if (System.nanoTime() - startNano.get() >= warmupNs) totalCounted.addAndGet(n);
                            r.cfBytes = totalAll.get();
                            if (System.nanoTime() - startNano.get() >= durationNs) break;
                        }
                    } else {
                        String head = "POST /__up HTTP/1.1\r\nHost: speed.cloudflare.com\r\nUser-Agent: MultiNetMeasure\r\nContent-Type: application/octet-stream\r\nContent-Length: " + chunkBytes + "\r\nConnection: close\r\n\r\n";
                        out.write(head.getBytes("UTF-8"));
                        startNano.compareAndSet(0, System.nanoTime());
                        long sentLocal = 0;
                        while (sentLocal < chunkBytes) {
                            int chunk = (int) Math.min(buf.length, chunkBytes - sentLocal);
                            out.write(buf, 0, chunk);
                            sentLocal += chunk;
                            totalAll.addAndGet(chunk);
                            if (System.nanoTime() - startNano.get() >= warmupNs) totalCounted.addAndGet(chunk);
                            r.cfBytes = totalAll.get();
                            if (System.nanoTime() - startNano.get() >= durationNs) break;
                        }
                        out.flush();
                        String status = readHttpLine(in);
                        if (!status.contains("200")) throw new Exception(getString(R.string.cf_response, status));
                        while (!readHttpLine(in).isEmpty()) { /* skip headers */ }
                        byte[] drain = new byte[8192];
                        while (in.read(drain) != -1) { /* drain body */ }
                    }
                } finally {
                    try { tls.close(); } catch (Exception ignored) {}
                }
            } catch (Exception e) {
                String emsg = e.getMessage() != null ? e.getMessage() : e.toString();
                if (!retried429 && emsg.contains("429") && !r.stopped) {
                    retried429 = true;
                    final String note429 = getString(R.string.cf_429_retry, streamIdx + 1);
                    handler.post(() -> { r.logBuf.append(note429); r.logView.setText(r.logBuf.toString()); });
                    try { Thread.sleep(2000); } catch (InterruptedException ie) { break; }
                    continue;
                }
                if (chunksDone > 0 && !r.stopped) {
                    final String noteEnd = getString(R.string.cf_early_end, streamIdx + 1, emsg);
                    handler.post(() -> { r.logBuf.append(noteEnd); r.logView.setText(r.logBuf.toString()); });
                    break;
                }
                throw e;
            }
            chunksDone++;
            double chunkSec = (System.nanoTime() - chunkStartNs) / 1e9;
            if (chunkSec < 1.5 && chunkBytes < chunkCap) chunkBytes = Math.min(chunkCap, chunkBytes * 2);
            progress.run();
        }
    }


    private void finishCf(Runner r, String errorMsg) {
        if (r.cfCallback != null) {
            try {
                ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
                if (cm != null) cm.unregisterNetworkCallback(r.cfCallback);
            } catch (Exception ignored) {}
            r.cfCallback = null;
        }
        r.finished = true;
        handler.post(() -> {
            if (errorMsg != null && !r.stopped) {
                r.logBuf.append(getString(R.string.error_prefix, errorMsg));
                r.logView.setText(r.logBuf.toString());
            }
            if (r.stopped) r.statusView.setText(getString(R.string.status_stopped));
            else if (errorMsg != null) { r.statusView.setText(getString(R.string.status_failed, errorMsg)); r.statusView.setTextColor(DANGER); }
            else if (r.isCfLatency && r.avgMs >= 0) r.statusView.setText(getString(R.string.cf_latency_done_status, r.avgMs, r.cfMinMs, r.cfMaxMs, r.cfSamples));
            else if (r.finalMbps >= 0) r.statusView.setText(getString(R.string.status_done_result, r.finalMbps));
            else r.statusView.setText(getString(R.string.status_done_unparsed));
            if (!r.stopped && errorMsg == null) r.statusView.setTextColor(TEXT_DARK);
            updateSummary();
            checkAllFinished();
        });
    }

    private static int guessTransportByName(String name) {
        if (name == null) return -1;
        if (name.startsWith("wlan")) return NetworkCapabilities.TRANSPORT_WIFI;
        if (name.startsWith("ccmni") || name.startsWith("rmnet")) return NetworkCapabilities.TRANSPORT_CELLULAR;
        if (name.startsWith("eth")) return NetworkCapabilities.TRANSPORT_ETHERNET;
        return -1;
    }

    private Network requestNetworkSync(ConnectivityManager cm, int transport, Runner r) {
        final CountDownLatch latch = new CountDownLatch(1);
        final Network[] holder = new Network[1];
        NetworkRequest req = new NetworkRequest.Builder()
            .addTransportType(transport)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build();
        ConnectivityManager.NetworkCallback cb = new ConnectivityManager.NetworkCallback() {
            @Override public void onAvailable(Network n) {
                holder[0] = n;
                synchronized (r.cfDiag) { r.cfDiag.add("requestNetwork: onAvailable"); }
                latch.countDown();
            }
            @Override public void onUnavailable() {
                synchronized (r.cfDiag) { r.cfDiag.add(getString(R.string.diag_unavailable)); }
                latch.countDown();
            }
            @Override public void onLost(Network n) {
                synchronized (r.cfDiag) { r.cfDiag.add("requestNetwork: onLost"); }
            }
        };
        r.cfCallback = cb;
        try { cm.requestNetwork(req, cb); }
        catch (Exception e) {
            synchronized (r.cfDiag) { r.cfDiag.add(getString(R.string.diag_exception, String.valueOf(e.getMessage()))); }
            return null;
        }
        boolean inTime = false;
        try { inTime = latch.await(25, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
        if (!inTime) synchronized (r.cfDiag) { r.cfDiag.add(getString(R.string.diag_timeout)); }
        Network net = holder[0];
        if (net != null) {
            // 検証済み (VALIDATED) になるまで最大10秒待つ。未検証の回線は通信が通らないことがある。
            long deadline = System.currentTimeMillis() + 10000;
            boolean validated = false;
            while (System.currentTimeMillis() < deadline) {
                NetworkCapabilities nc = cm.getNetworkCapabilities(net);
                if (nc != null && nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) { validated = true; break; }
                try { Thread.sleep(500); } catch (InterruptedException ignored) { break; }
            }
            synchronized (r.cfDiag) { r.cfDiag.add(getString(R.string.diag_validated, getString(validated ? R.string.diag_yes : R.string.diag_no))); }
        }
        return net;
    }

    // ================================================================
    //  iperf3 execution (parallel)
    // ================================================================
    private List<String> buildCommand(String binary, String host, int port, boolean reverse,
                                      int duration, int interval, boolean udp, String udpRate,
                                      IfaceInfo iface, boolean useBindDev, String extra) {
        ArrayList<String> cmd = new ArrayList<>();
        cmd.add(binary);
        cmd.add("-c"); cmd.add(host);
        cmd.add("-p"); cmd.add(String.valueOf(port));
        cmd.add("-t"); cmd.add(String.valueOf(duration));
        cmd.add("-i"); cmd.add(String.valueOf(interval));
        cmd.add("-f"); cmd.add("m"); // Mbits/sec で統一して集計しやすくする
        if (reverse) cmd.add("-R");
        if (udp) {
            cmd.add("-u");
            if (udpRate != null && !udpRate.trim().isEmpty()) { cmd.add("-b"); cmd.add(udpRate.trim()); }
        }
        if (iface != null) {
            // インタフェース選択: 基本はそのインタフェースのIPへ -B バインド。
            // --bind-dev 対応版ではデバイス名バインドも併用できる（チェック時）。
            if (useBindDev) { cmd.add("--bind-dev"); cmd.add(iface.name); }
            else if (!iface.displayIp().isEmpty()) { cmd.add("-B"); cmd.add(iface.displayIp()); }
        }
        if (extra != null && !extra.trim().isEmpty()) {
            for (String tok : extra.trim().split("\\s+")) if (!tok.isEmpty()) cmd.add(tok);
        }
        return cmd;
    }

    private static final Pattern PING_TIME_PAT = Pattern.compile("time=([0-9]+(?:\\.[0-9]+)?)\\s*ms");
    private static final Pattern PING_LOSS_PAT = Pattern.compile("([0-9]+(?:\\.[0-9]+)?)% packet loss");
    private static final Pattern PING_RTT_PAT = Pattern.compile("min/avg/max/(?:mdev|stddev) = [0-9.]+/([0-9]+(?:\\.[0-9]+)?)/");
    private static final Pattern BITRATE_PAT = Pattern.compile("([0-9]+(?:\\.[0-9]+)?)\\s*(Gbits/sec|Mbits/sec|Kbits/sec|bits/sec)");
    private static double toMbps(double v, String unit) {
        switch (unit) {
            case "Gbits/sec": return v * 1000.0;
            case "Kbits/sec": return v / 1000.0;
            case "bits/sec": return v / 1_000_000.0;
            default: return v; // Mbits/sec
        }
    }

    private void startTest(boolean reverse) {
        if (!runners.isEmpty()) {
            for (Runner r : runners) if (!r.finished) {
                Toast.makeText(this, getString(R.string.toast_running), Toast.LENGTH_SHORT).show(); return;
            }
        }
        String globalHost = hostInput.getText().toString().trim();
        String binary = binaryPathInput.getText().toString().trim();
        if (binary.isEmpty()) binary = iperfPath;
        if (binary == null || binary.isEmpty()) {
            Toast.makeText(this, getString(R.string.toast_iperf_missing), Toast.LENGTH_LONG).show(); return;
        }
        // 並列実行の単位はインタフェース: チェックした行を集める
        ArrayList<IfaceRow> targets = new ArrayList<>();
        for (IfaceRow row : ifaceRows) if (row.check.isChecked()) targets.add(row);
        if (targets.isEmpty()) {
            Toast.makeText(this, getString(R.string.toast_select_parallel), Toast.LENGTH_LONG).show(); return;
        }
        int duration = Math.max(1, parseInt(durationInput, 10));
        int interval = Math.max(1, parseInt(intervalInput, 1));
        boolean udp = udpCheck.isChecked();
        String udpRate = udpRateInput.getText().toString().trim();
        String extra = extraInput.getText().toString().trim();
        boolean useBindDev = bindDevCheck.isChecked();
        savePrefs();

        runners.clear();
        resultsBox.removeAllViews();
        clearGraphs();
        summaryView.setText(getString(R.string.iperf_summary_running, getString(reverse ? R.string.direction_down : R.string.direction_up), targets.size()));

        setRunningUi(true);
        acquireWake();
        int i = 0;
        for (IfaceRow row : targets) {
            String host = row.hostInput.getText().toString().trim();
            if (host.isEmpty()) host = globalHost;
            if (host.isEmpty()) {
                Toast.makeText(this, getString(R.string.toast_dest_empty, row.displayName()), Toast.LENGTH_SHORT).show();
                continue;
            }
            int port = parseInt(row.portInput, 5201);
            Runner r = new Runner();
            r.index = i++; r.port = port; r.reverse = reverse;
            attachGraph(r, false, row.displayName());
            r.label = row.displayName() + " → " + host + ":" + port;
            addRunnerCard(r);
            runners.add(r);
            List<String> cmd = buildCommand(binary, host, port, reverse, duration, interval, udp, udpRate, row.info, useBindDev, extra);
            startRunner(r, cmd);
        }
        if (runners.isEmpty()) { setRunningUi(false); releaseWake(); }
    }

    private void startRunner(Runner r, List<String> cmd) {
        String cmdText = "$ " + String.join(" ", cmd) + "\n";
        r.logBuf.append(cmdText);
        r.logView.setText(cmdText);
        r.statusView.setText(getString(R.string.status_running));
        r.thread = new Thread(() -> {
            try {
                ProcessBuilder pb = new ProcessBuilder(cmd);
                pb.redirectErrorStream(true);
                r.process = pb.start();
                BufferedReader br = new BufferedReader(new InputStreamReader(r.process.getInputStream()));
                String line;
                while ((line = br.readLine()) != null) {
                    final String l = line;
                    Float graphSample = null;
                    if (r.isPing) {
                        Matcher tm = PING_TIME_PAT.matcher(l);
                        if (tm.find()) {
                            double ms = Double.parseDouble(tm.group(1));
                            r.lastMs = ms; r.pingTimes.add(ms);
                            graphSample = (float) ms;
                        }
                        Matcher lm = PING_LOSS_PAT.matcher(l);
                        if (lm.find()) r.lossPct = Double.parseDouble(lm.group(1));
                        Matcher rm = PING_RTT_PAT.matcher(l);
                        if (rm.find()) r.avgMs = Double.parseDouble(rm.group(1));
                    } else {
                        // parse bitrate
                        Matcher m = BITRATE_PAT.matcher(l);
                        if (m.find()) {
                            double mbps = toMbps(Double.parseDouble(m.group(1)), m.group(2));
                            r.lastMbps = mbps;
                            if (l.contains("sender") || l.contains("receiver")) r.finalMbps = mbps;
                            else graphSample = (float) mbps;
                        }
                    }
                    final Float gs = graphSample;
                    handler.post(() -> {
                        r.logBuf.append(l).append("\n");
                        // ログが長くなりすぎないよう末尾 12000 文字だけ保持
                        if (r.logBuf.length() > 12000) r.logBuf.delete(0, r.logBuf.length() - 12000);
                        r.logView.setText(r.logBuf.toString());
                        if (r.isPing) { if (r.lastMs >= 0) r.statusView.setText(getString(R.string.status_running_ping, r.lastMs)); }
                        else if (r.lastMbps >= 0) r.statusView.setText(getString(R.string.status_running_mbps, r.lastMbps));
                        if (gs != null) addGraphSample(r, gs);
                        updateSummary();
                    });
                }
                int code = r.process.waitFor();
                r.finished = true;
                // receiver を優先する最終値: sender/receiver 両方ある場合は最後に来た receiver が finalMbps に残る想定。
                // 明示的に拾えなかった場合は直近値を最終値にする。
                if (r.finalMbps < 0) r.finalMbps = r.lastMbps;
                handler.post(() -> {
                    if (r.stopped) r.statusView.setText(getString(R.string.status_stopped));
                    else if (r.isPing) {
                        if (r.avgMs < 0 && !r.pingTimes.isEmpty()) {
                            double sum = 0; for (double v : r.pingTimes) sum += v;
                            r.avgMs = sum / r.pingTimes.size();
                        }
                        if (r.lossPct < 0) r.lossPct = r.pingTimes.isEmpty() ? 100 : 0;
                        r.statusView.setText(r.avgMs >= 0
                            ? getString(R.string.ping_done, code, r.avgMs, r.lossPct, r.pingTimes.size())
                            : getString(R.string.ping_done_no_reply, code));
                    }
                    else if (r.finalMbps >= 0) r.statusView.setText(getString(R.string.status_done_exit_result, code, r.finalMbps));
                    else r.statusView.setText(getString(R.string.status_done_exit_unparsed, code));
                    r.statusView.setTextColor(r.stopped ? TEXT_MUTED : TEXT_DARK);
                    updateSummary();
                    checkAllFinished();
                });
            } catch (Exception e) {
                r.finished = true;
                handler.post(() -> {
                    r.logBuf.append(getString(R.string.error_prefix, String.valueOf(e.getMessage())));
                    r.logView.setText(r.logBuf.toString());
                    r.statusView.setText(getString(R.string.status_start_failed, String.valueOf(e.getMessage())));
                    r.statusView.setTextColor(DANGER);
                    updateSummary();
                    checkAllFinished();
                });
            }
        });
        r.thread.start();
    }

    private void updateSummary() {
        if (runners.isEmpty()) return;
        if (runners.get(0).isCf) {
            if (runners.get(0).isCfLatency) {
                int done = 0;
                for (Runner r : runners) if (r.finished) done++;
                if (cfSummaryView != null) cfSummaryView.setText(done == runners.size()
                    ? getString(R.string.cf_latency_summary_done, runners.size())
                    : getString(R.string.cf_latency_summary_progress, done, runners.size()));
                return;
            }
            double liveSum = 0, finalSum = 0;
            int done = 0; boolean anyLive = false;
            for (Runner r : runners) {
                if (r.finished) { done++; if (r.finalMbps >= 0) finalSum += r.finalMbps; }
                else if (r.lastMbps >= 0) { liveSum += r.lastMbps; anyLive = true; }
            }
            String dir = getString(runners.get(0).reverse ? R.string.download : R.string.upload);
            if (cfSummaryView != null) {
                if (done == runners.size()) {
                    cfSummaryView.setText(getString(R.string.summary_cf_done,
                        dir, finalSum, runners.size(), runners.size() == 0 ? 0 : finalSum / runners.size()));
                } else {
                    cfSummaryView.setText(getString(R.string.summary_cf_running,
                        dir, done, runners.size(), anyLive ? getString(R.string.summary_live_part, liveSum) : ""));
                }
            }
            return;
        }
        if (runners.get(0).isPing) {
            int done = 0;
            for (Runner r : runners) if (r.finished) done++;
            if (pingSummaryView != null) pingSummaryView.setText(done == runners.size()
                ? getString(R.string.ping_summary_done, runners.size())
                : getString(R.string.ping_summary_progress, done, runners.size()));
            return;
        }
        double liveSum = 0, finalSum = 0;
        int done = 0; boolean anyLive = false;
        for (Runner r : runners) {
            if (r.finished) { done++; if (r.finalMbps >= 0) finalSum += r.finalMbps; }
            else if (r.lastMbps >= 0) { liveSum += r.lastMbps; anyLive = true; }
        }
        String dir = getString(runners.get(0).reverse ? R.string.direction_down : R.string.direction_up);
        if (done == runners.size()) {
            summaryView.setText(getString(R.string.summary_done,
                dir, finalSum, runners.size(), runners.size() == 0 ? 0 : finalSum / runners.size()));
        } else {
            summaryView.setText(getString(R.string.summary_running,
                dir, done, runners.size(),
                anyLive ? getString(R.string.summary_live_part, liveSum) : ""));
        }
    }

    private void checkAllFinished() {
        for (Runner r : runners) if (!r.finished) return;
        setRunningUi(false);
        releaseWake();
        if (!reportSavedForRun && !runners.isEmpty()) {
            reportSavedForRun = true;
            StringBuilder sb = new StringBuilder();
            for (Runner r : runners) {
                sb.append("---- ").append(r.titleView == null ? "" : r.titleView.getText()).append('\n');
                if (r.statusView != null) sb.append(r.statusView.getText()).append('\n');
                sb.append(r.logBuf).append('\n');
            }
            ReportLog.saveMeasurement(this, sb.toString());
            ReportLog.log(this, "measurement finished: " + runners.size() + " runner(s)");
        }
    }

    private void sendReport() {
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_SUBJECT, getString(R.string.report_subject));
        i.putExtra(Intent.EXTRA_TEXT, ReportLog.buildReport(this, buildReportState()));
        startActivity(Intent.createChooser(i, getString(R.string.send_report)));
    }

    private String buildReportState() {
        StringBuilder sb = new StringBuilder();
        sb.append("tab: ").append(prefs().getInt("uiTab", 0)).append('\n');
        sb.append("defaultHost: ").append(hostInput == null ? "" : hostInput.getText()).append('\n');
        sb.append("defaultPort: ").append(portInput == null ? "" : portInput.getText()).append('\n');
        for (IfaceRow row : ifaceRows) {
            sb.append("iface: ").append(row.displayName())
              .append(" checked=").append(row.check != null && row.check.isChecked())
              .append(" host=").append(row.hostInput == null ? "" : row.hostInput.getText())
              .append(" port=").append(row.portInput == null ? "" : row.portInput.getText())
              .append('\n');
        }
        sb.append("iperf: duration=").append(durationInput == null ? "" : durationInput.getText())
          .append(" interval=").append(intervalInput == null ? "" : intervalInput.getText())
          .append(" udp=").append(udpCheck != null && udpCheck.isChecked())
          .append(" udpRate=").append(udpRateInput == null ? "" : udpRateInput.getText())
          .append(" bindDev=").append(bindDevCheck != null && bindDevCheck.isChecked())
          .append(" extra=").append(extraInput == null ? "" : extraInput.getText())
          .append(" binary=").append(binaryPathInput == null ? "" : binaryPathInput.getText())
          .append('\n');
        sb.append("cloudflare: sizeMB=").append(cfSizeInput == null ? "" : cfSizeInput.getText())
          .append(" streams=").append(cfStreamsInput == null ? "" : cfStreamsInput.getText())
          .append(" timeMode=").append(cfTimeModeCheck != null && cfTimeModeCheck.isChecked())
          .append(" duration=").append(cfDurationInput == null ? "" : cfDurationInput.getText())
          .append(" warmup=").append(cfWarmupInput == null ? "" : cfWarmupInput.getText())
          .append(" ipMode=").append(cfIpSpinner == null ? "" : cfIpSpinner.getSelectedItem())
          .append('\n');
        sb.append("ping: count=").append(pingCountInput == null ? "" : pingCountInput.getText()).append('\n');
        sb.append("keepAwake: ").append(keepAwakeCheck != null && keepAwakeCheck.isChecked()).append('\n');
        return sb.toString();
    }

    // ---------- sleep prevention while measuring ----------
    /** 測定中だけ画面オン維持 (FLAG_KEEP_SCREEN_ON) と CPU の WakeLock を取る。
     *  全プロセス終了・停止・画面破棄で必ず解放する。安全のため WakeLock は最大2時間で自動解放。 */
    private void acquireWake() {
        if (keepAwakeCheck == null || !keepAwakeCheck.isChecked()) return;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null) {
                releaseWakeInternal();
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "multinetmeasure:measure");
                wakeLock.setReferenceCounted(false);
                wakeLock.acquire(2 * 60 * 60 * 1000L);
            }
        } catch (Exception ignored) {}
    }

    private void releaseWakeInternal() {
        try { if (wakeLock != null && wakeLock.isHeld()) wakeLock.release(); } catch (Exception ignored) {}
        wakeLock = null;
    }

    private void releaseWake() {
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        releaseWakeInternal();
    }

    private void stopAllProcesses() {
        for (Runner r : runners) {
            if (!r.finished) {
                r.stopped = true;
                if (r.process != null) { try { r.process.destroy(); } catch (Exception ignored) {} }
                if (r.cfSocket != null) { try { r.cfSocket.close(); } catch (Exception ignored) {} }
                synchronized (r.cfSockets) {
                    for (Socket sk : r.cfSockets) { try { sk.close(); } catch (Exception ignored) {} }
                }
            }
        }
    }

    private void stopTest() {
        stopAllProcesses();
        releaseWake();
        Toast.makeText(this, getString(R.string.status_stopped), Toast.LENGTH_SHORT).show();
        // プロセス終了で finished になり UI は戻るが、念のため少し後に確認
        handler.postDelayed(this::checkAllFinished, 800);
    }

    private void setRunningUi(boolean running) {
        if (running) reportSavedForRun = false;
        upBtn.setEnabled(!running); downBtn.setEnabled(!running);
        stopBtn.setEnabled(running);
        if (pingStopBtn != null) pingStopBtn.setEnabled(running);
        if (pingBtn != null) { pingBtn.setEnabled(!running); pingBtn.setAlpha(running ? 0.45f : 1f); }
        if (cfDownBtn != null) {
            cfDownBtn.setEnabled(!running); cfUpBtn.setEnabled(!running); cfStopBtn.setEnabled(running);
            if (cfLatencyBtn != null) { cfLatencyBtn.setEnabled(!running); cfLatencyBtn.setAlpha(running ? 0.45f : 1f); }
            cfDownBtn.setAlpha(running ? 0.45f : 1f); cfUpBtn.setAlpha(running ? 0.45f : 1f);
            stopBtn.setEnabled(running); if (pingStopBtn != null) pingStopBtn.setEnabled(running);
        }
        upBtn.setAlpha(running ? 0.45f : 1f); downBtn.setAlpha(running ? 0.45f : 1f);
    }

    // ================================================================
    //  UI construction
    // ================================================================
    private GradientDrawable roundRect(int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color); g.setCornerRadius(dp((int) radiusDp));
        return g;
    }
    private GradientDrawable flatCard() {
        GradientDrawable g = roundRect(Color.WHITE, 20);
        g.setStroke(dp(1), BORDER);
        return g;
    }
    private Drawable rippleBg(int color, float radiusDp, int strokeColor) {
        GradientDrawable g = roundRect(color, radiusDp);
        if (strokeColor != 0) g.setStroke(dp(1), strokeColor);
        int ripple = (color == Color.WHITE || color == CHIP_BG || color == Color.TRANSPARENT) ? Color.argb(38, 0, 0, 0) : Color.argb(64, 255, 255, 255);
        return new RippleDrawable(ColorStateList.valueOf(ripple), g, null);
    }
    private Button btn(String text, int bgColor, boolean bold) {
        Button b = new Button(this);
        b.setText(text); b.setTextSize(15); b.setAllCaps(false);
        b.setMinWidth(0); b.setMinHeight(dp(50));
        b.setPadding(dp(18), dp(10), dp(18), dp(10));
        b.setTextColor(bgColor == Color.WHITE ? TEXT_DARK : Color.WHITE);
        // 標準ボタンのテーマが付ける影 (StateListAnimator の elevation) を明示的に潰す。
        // これをしないとボタンの下・右の縁にだけ不自然な影が残る (v1.3で修正)。
        b.setElevation(0);
        try { b.setStateListAnimator(null); } catch (Exception ignored) {}
        if (bold) b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(rippleBg(bgColor, 25, bgColor == Color.WHITE ? BORDER : 0));
        return b;
    }
    private TextView label(String text) {
        TextView t = new TextView(this);
        t.setText(text); t.setTextSize(13); t.setTextColor(TEXT_MUTED);
        t.setPadding(0, dp(12), 0, dp(4));
        return t;
    }
    private TextView sectionTitle(String text) {
        TextView t = new TextView(this);
        t.setText(text); t.setTextSize(16); t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(TEXT_DARK);
        t.setPadding(0, 0, 0, dp(4));
        return t;
    }
    private EditText input(String hint, int inputType) {
        EditText e = new EditText(this);
        e.setHint(hint); e.setTextSize(16); e.setSingleLine(true);
        e.setTextColor(TEXT_DARK);
        e.setInputType(inputType);
        GradientDrawable bg = roundRect(Color.WHITE, 12); bg.setStroke(dp(1), BORDER);
        e.setBackground(bg);
        e.setPadding(dp(12), dp(10), dp(12), dp(10));
        e.setMinHeight(dp(48));
        return e;
    }
    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(16), dp(14), dp(16), dp(16));
        c.setBackground(flatCard());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(12), 0, 0);
        c.setLayoutParams(lp);
        return c;
    }
    private void addField(LinearLayout parent, String labelText, EditText field) {
        parent.addView(label(labelText));
        parent.addView(field, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }
    private LinearLayout rowOf2(EditText a, EditText b) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.addView(a, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(10), 0, 0, 0);
        row.addView(b, lp);
        return row;
    }
    private LinearLayout labeledRow(String l1, EditText f1, String l2, EditText f2) {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        LinearLayout labels = new LinearLayout(this); labels.setOrientation(LinearLayout.HORIZONTAL);
        TextView t1 = label(l1); TextView t2 = label(l2);
        labels.addView(t1, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(10), 0, 0, 0);
        labels.addView(t2, lp);
        wrap.addView(labels);
        wrap.addView(rowOf2(f1, f2));
        return wrap;
    }

    private void selectTab(int idx, boolean save) {
        if (cardIperf == null || tabBtns == null) return;
        if (!BuildVariant.CLOUDFLARE_ENABLED && idx == 1) idx = 0;
        View[] cards = {cardIperf, cardCf, cardPing};
        for (int i = 0; i < cards.length; i++) {
            if (cards[i] != null) cards[i].setVisibility(i == idx ? View.VISIBLE : View.GONE);
            Button b = tabBtns[i];
            if (b != null) {
                boolean sel = i == idx;
                b.setBackground(rippleBg(sel ? PRIMARY : Color.TRANSPARENT, 21, 0));
                b.setTextColor(sel ? Color.WHITE : TEXT_DARK);
                b.setTypeface(sel ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            }
        }
        if (save) prefs().edit().putInt("uiTab", idx).apply();
    }

    private LinearLayout sectionHeading(String text, int topMarginDp) {
        LinearLayout h = new LinearLayout(this);
        h.setOrientation(LinearLayout.HORIZONTAL);
        h.setGravity(Gravity.CENTER_VERTICAL);
        View bar = new View(this);
        bar.setBackground(roundRect(PRIMARY, 3));
        h.addView(bar, new LinearLayout.LayoutParams(dp(4), dp(20)));
        TextView t = new TextView(this);
        t.setText(text); t.setTextSize(17); t.setTypeface(Typeface.DEFAULT_BOLD); t.setTextColor(TEXT_DARK);
        t.setPadding(dp(10), 0, 0, 0);
        h.addView(t);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(topMarginDp), 0, 0);
        h.setLayoutParams(lp);
        return h;
    }
    private TextView note(String text) {
        TextView t = new TextView(this);
        t.setText(text); t.setTextSize(12); t.setTextColor(TEXT_MUTED);
        t.setPadding(0, dp(2), 0, dp(2));
        return t;
    }
    private View divider() {
        View v = new View(this);
        v.setBackgroundColor(BORDER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        lp.setMargins(0, dp(14), 0, dp(2));
        v.setLayoutParams(lp);
        return v;
    }
    private LinearLayout weightedRow(int topMarginDp, Button[] btns, float[] weights) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(topMarginDp), 0, 0);
        row.setLayoutParams(lp);
        for (int i = 0; i < btns.length; i++) {
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weights[i]);
            if (i > 0) blp.setMargins(dp(10), 0, 0, 0);
            row.addView(btns[i], blp);
        }
        return row;
    }
    private void updateCfModeUi() {
        if (cfTimeModeCheck == null || cfSizeInput == null || cfDurationInput == null) return;
        boolean time = cfTimeModeCheck.isChecked();
        cfSizeInput.setEnabled(!time); cfSizeInput.setAlpha(time ? 0.4f : 1f);
        cfDurationInput.setEnabled(time); cfDurationInput.setAlpha(time ? 1f : 0.4f);
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        // targetSdk 35+ edge-to-edge: keep content clear of system bars.
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            v.setPadding(0, insets.getSystemWindowInsetTop(), 0,
                    insets.getSystemWindowInsetBottom());
            return insets;
        });

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBackgroundColor(Color.WHITE);
        header.setPadding(dp(18), dp(16), dp(18), dp(14));
        View accent = new View(this);
        accent.setBackground(roundRect(PRIMARY, 3));
        header.addView(accent, new LinearLayout.LayoutParams(dp(5), dp(30)));
        TextView title = new TextView(this);
        title.setText(getString(R.string.app_name));
        title.setTextSize(21); title.setTypeface(Typeface.DEFAULT_BOLD); title.setTextColor(TEXT_DARK);
        title.setPadding(dp(12), 0, 0, 0);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView ver = new TextView(this);
        ver.setTextSize(12); ver.setTextColor(TEXT_MUTED);
        try { ver.setText("v" + getPackageManager().getPackageInfo(getPackageName(), 0).versionName); } catch (Exception ignored) {}
        header.addView(ver);
        root.addView(header);
        View div = new View(this); div.setBackgroundColor(BORDER);
        root.addView(div, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));

        ScrollView scroll = new ScrollView(this);
        contentBox = new LinearLayout(this);
        contentBox.setOrientation(LinearLayout.VERTICAL);
        contentBox.setPadding(dp(16), dp(4), dp(16), dp(24));
        scroll.addView(contentBox);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);

        final int TYPE_TEXT = android.text.InputType.TYPE_CLASS_TEXT;
        final int TYPE_NUM = android.text.InputType.TYPE_CLASS_NUMBER;
        final int TYPE_URI = android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI;

        // ============ 測定セクション（起動直後に測定ボタンへ届くよう最上部） ============
        contentBox.addView(sectionHeading(getString(R.string.section_measure), 10));

        // タブ（セグメント風）
        LinearLayout tabBar = new LinearLayout(this);
        tabBar.setOrientation(LinearLayout.HORIZONTAL);
        GradientDrawable segBg = roundRect(CHIP_BG, 25); segBg.setStroke(dp(1), BORDER);
        tabBar.setBackground(segBg);
        tabBar.setPadding(dp(4), dp(4), dp(4), dp(4));
        LinearLayout.LayoutParams tbLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tbLp.setMargins(0, dp(10), 0, 0);
        tabBar.setLayoutParams(tbLp);
        tabBtns = new Button[3];
        String[] tabNames = {"iperf3", "Cloudflare", "ping"};
        for (int ti = 0; ti < 3; ti++) {
            final int idx = ti;
            Button tb = btn(tabNames[ti], Color.TRANSPARENT, false);
            tb.setTextSize(14);
            tb.setMinHeight(dp(42));
            tb.setPadding(dp(8), dp(8), dp(8), dp(8));
            LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (ti > 0) tLp.setMargins(dp(4), 0, 0, 0);
            tb.setLayoutParams(tLp);
            tb.setOnClickListener(v -> selectTab(idx, true));
            tabBtns[ti] = tb;
            tabBar.addView(tb);
        }
        if (!BuildVariant.CLOUDFLARE_ENABLED) tabBtns[1].setVisibility(View.GONE);
        contentBox.addView(tabBar);

        // ---- iperf3 カード: ボタン → 要約 → 設定 ----
        LinearLayout cB = card();
        cB.addView(note(getString(R.string.iperf_note)));
        upBtn = btn(getString(R.string.btn_up), PRIMARY, true);
        downBtn = btn(getString(R.string.btn_down), DOWN_COLOR, true);
        stopBtn = btn(getString(R.string.btn_stop), Color.WHITE, false);
        stopBtn.setTextColor(DANGER); stopBtn.setEnabled(false);
        upBtn.setOnClickListener(v -> startTest(false));
        downBtn.setOnClickListener(v -> startTest(true));
        stopBtn.setOnClickListener(v -> stopTest());
        cB.addView(weightedRow(10, new Button[]{upBtn, downBtn, stopBtn}, new float[]{1f, 1f, 0.55f}));
        summaryView = new TextView(this);
        summaryView.setTextSize(16); summaryView.setTypeface(Typeface.DEFAULT_BOLD); summaryView.setTextColor(TEXT_DARK);
        summaryView.setPadding(0, dp(12), 0, 0);
        summaryView.setText(getString(R.string.not_measured_yet));
        cB.addView(summaryView);
        cB.addView(note(getString(R.string.iperf_total_note)));
        cB.addView(divider());
        iperfStatusView = new TextView(this);
        iperfStatusView.setTextSize(13); iperfStatusView.setTextColor(TEXT_DARK);
        iperfStatusView.setPadding(0, dp(6), 0, 0);
        cB.addView(iperfStatusView);
        durationInput = input("10", TYPE_NUM);
        intervalInput = input("1", TYPE_NUM);
        cB.addView(labeledRow(getString(R.string.label_duration_t), durationInput, getString(R.string.label_interval_i), intervalInput));
        udpCheck = new CheckBox(this);
        udpCheck.setText(getString(R.string.udp_check));
        udpCheck.setTextSize(14);
        cB.addView(udpCheck);
        udpRateInput = input(getString(R.string.udp_rate_hint), TYPE_TEXT);
        addField(cB, getString(R.string.udp_rate_label), udpRateInput);
        bindDevCheck = new CheckBox(this);
        bindDevCheck.setText(getString(R.string.bind_dev_check));
        bindDevCheck.setTextSize(13);
        cB.addView(bindDevCheck);
        extraInput = input(getString(R.string.extra_hint), TYPE_TEXT);
        addField(cB, getString(R.string.extra_label), extraInput);
        binaryPathInput = input(getString(R.string.binary_hint), TYPE_TEXT);
        addField(cB, getString(R.string.binary_label), binaryPathInput);
        Button checkBtn = btn(getString(R.string.btn_check_iperf), Color.WHITE, false);
        LinearLayout.LayoutParams cbLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cbLp.setMargins(0, dp(10), 0, 0);
        checkBtn.setLayoutParams(cbLp);
        checkBtn.setOnClickListener(v -> { savePrefs(); checkIperf(); });
        cB.addView(checkBtn);
        cardIperf = cB;
        contentBox.addView(cB);

        // ---- Cloudflare カード: ボタン → 要約 → 設定 ----
        LinearLayout cCf = card();
        cCf.addView(note(getString(R.string.cf_note)));
        cfDownBtn = btn(getString(R.string.btn_cf_download), DOWN_COLOR, true);
        cfUpBtn = btn(getString(R.string.btn_cf_upload), PRIMARY, true);
        cfStopBtn = btn(getString(R.string.btn_stop), Color.WHITE, false);
        cfStopBtn.setTextColor(DANGER); cfStopBtn.setEnabled(false);
        cfDownBtn.setOnClickListener(v -> startCf(true));
        cfUpBtn.setOnClickListener(v -> startCf(false));
        cfStopBtn.setOnClickListener(v -> stopTest());
        cCf.addView(weightedRow(10, new Button[]{cfDownBtn, cfUpBtn, cfStopBtn}, new float[]{1f, 1f, 0.55f}));
        cfLatencyBtn = btn(getString(R.string.btn_cf_latency), Color.WHITE, false);
        LinearLayout.LayoutParams cfLLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cfLLp.setMargins(0, dp(10), 0, 0);
        cfLatencyBtn.setLayoutParams(cfLLp);
        cfLatencyBtn.setOnClickListener(v -> startCfLatency());
        cCf.addView(cfLatencyBtn);
        cfSummaryView = new TextView(this);
        cfSummaryView.setTextSize(15); cfSummaryView.setTypeface(Typeface.DEFAULT_BOLD); cfSummaryView.setTextColor(TEXT_DARK);
        cfSummaryView.setPadding(0, dp(12), 0, 0);
        cfSummaryView.setText(getString(R.string.not_measured_yet));
        cCf.addView(cfSummaryView);
        cCf.addView(note(getString(R.string.cf_time_note)));
        cCf.addView(divider());
        cfSizeInput = input("25", TYPE_NUM);
        cfStreamsInput = input("4", TYPE_NUM);
        cCf.addView(labeledRow(getString(R.string.cf_size_label), cfSizeInput, getString(R.string.cf_streams_label), cfStreamsInput));
        cfTimeModeCheck = new CheckBox(this);
        cfTimeModeCheck.setText(getString(R.string.cf_time_mode_check));
        cfTimeModeCheck.setTextSize(13);
        cfTimeModeCheck.setOnCheckedChangeListener((v, checked) -> updateCfModeUi());
        cCf.addView(cfTimeModeCheck);
        cfDurationInput = input("10", TYPE_NUM);
        cfWarmupInput = input("1", TYPE_NUM);
        cCf.addView(labeledRow(getString(R.string.cf_duration_label), cfDurationInput, getString(R.string.cf_warmup_label), cfWarmupInput));
        cCf.addView(label(getString(R.string.ip_version_label)));
        cfIpSpinner = new Spinner(this);
        ArrayAdapter<String> ipAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item,
            new String[]{getString(R.string.ip_auto), getString(R.string.ip_v6_prefer), getString(R.string.ip_v4_only), getString(R.string.ip_v6_only)});
        cfIpSpinner.setAdapter(ipAdapter);
        GradientDrawable spinBg = roundRect(Color.WHITE, 12); spinBg.setStroke(dp(1), BORDER);
        cfIpSpinner.setBackground(spinBg);
        cfIpSpinner.setPadding(dp(8), dp(6), dp(8), dp(6));
        cCf.addView(cfIpSpinner, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        cardCf = cCf;
        if (BuildVariant.CLOUDFLARE_ENABLED) contentBox.addView(cCf);

        // ---- ping カード: ボタン → 要約 → 設定 ----
        LinearLayout cC = card();
        cC.addView(note(getString(R.string.ping_note)));
        pingBtn = btn(getString(R.string.btn_ping_run), PRIMARY, true);
        pingStopBtn = btn(getString(R.string.btn_stop), Color.WHITE, false);
        pingStopBtn.setTextColor(DANGER); pingStopBtn.setEnabled(false);
        pingBtn.setOnClickListener(v -> startPing());
        pingStopBtn.setOnClickListener(v -> stopTest());
        cC.addView(weightedRow(10, new Button[]{pingBtn, pingStopBtn}, new float[]{1f, 0.4f}));
        pingSummaryView = new TextView(this);
        pingSummaryView.setTextSize(15); pingSummaryView.setTypeface(Typeface.DEFAULT_BOLD); pingSummaryView.setTextColor(TEXT_DARK);
        pingSummaryView.setPadding(0, dp(12), 0, 0);
        pingSummaryView.setText(getString(R.string.ping_not_yet));
        cC.addView(pingSummaryView);
        cC.addView(divider());
        pingStatusView = new TextView(this);
        pingStatusView.setTextSize(13); pingStatusView.setTextColor(TEXT_DARK);
        pingStatusView.setPadding(0, dp(6), 0, 0);
        pingStatusView.setText(getString(R.string.ping_checking));
        cC.addView(pingStatusView);
        pingCountInput = input("10", TYPE_NUM);
        addField(cC, getString(R.string.ping_count_label), pingCountInput);
        cardPing = cC;
        contentBox.addView(cC);

        // ============ 結果セクション（グラフも結果の一部） ============
        contentBox.addView(sectionHeading(getString(R.string.section_results), 28));
        LinearLayout cG = card();
        TextView tgLabel = label(getString(R.string.throughput_label));
        tgLabel.setPadding(0, 0, 0, dp(4));
        cG.addView(tgLabel);
        throughputGraph = new GraphView(this);
        throughputGraph.setup("Mbps", true);
        LinearLayout.LayoutParams tgLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(92));
        tgLp.setMargins(0, dp(4), 0, 0);
        throughputGraph.setLayoutParams(tgLp);
        cG.addView(throughputGraph);
        cG.addView(label(getString(R.string.latency_label)));
        latencyGraph = new GraphView(this);
        latencyGraph.setup("ms", false);
        LinearLayout.LayoutParams lgLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(72));
        lgLp.setMargins(0, dp(4), 0, 0);
        latencyGraph.setLayoutParams(lgLp);
        cG.addView(latencyGraph);
        contentBox.addView(cG);
        resultsBox = new LinearLayout(this);
        resultsBox.setOrientation(LinearLayout.VERTICAL);
        contentBox.addView(resultsBox);

        // ============ 設定セクション（インタフェース共通） ============
        contentBox.addView(sectionHeading(getString(R.string.section_settings), 28));
        LinearLayout cA = card();
        // 設定カードは結果カード（白）と見分けがつくよう薄く色付けする
        GradientDrawable cABg = roundRect(CHIP_BG, 20);
        cABg.setStroke(dp(1), BORDER);
        cA.setBackground(cABg);
        cA.addView(sectionTitle(getString(R.string.iface_common_title)));
        cA.addView(note(getString(BuildVariant.CLOUDFLARE_ENABLED
            ? R.string.iface_note_cf : R.string.iface_note_no_cf)));
        hostInput = input(getString(R.string.host_hint), TYPE_URI);
        portInput = input("5201", TYPE_NUM);
        cA.addView(labeledRow(getString(R.string.default_host_label), hostInput, getString(R.string.default_port_label), portInput));
        ifaceDetailView = new TextView(this);
        ifaceDetailView.setTextSize(12); ifaceDetailView.setTextColor(DANGER);
        ifaceDetailView.setPadding(0, dp(8), 0, 0);
        ifaceDetailView.setVisibility(View.GONE);
        cA.addView(ifaceDetailView);
        cA.addView(label(getString(R.string.iface_and_dest_label)));
        ifaceRowsBox = new LinearLayout(this);
        ifaceRowsBox.setOrientation(LinearLayout.VERTICAL);
        cA.addView(ifaceRowsBox);
        keepAwakeCheck = new CheckBox(this);
        keepAwakeCheck.setText(getString(R.string.keep_awake_check));
        keepAwakeCheck.setTextSize(13);
        keepAwakeCheck.setChecked(true);
        LinearLayout.LayoutParams kaLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        kaLp.setMargins(0, dp(8), 0, 0);
        keepAwakeCheck.setLayoutParams(kaLp);
        cA.addView(keepAwakeCheck);
        Button refBtn = btn(getString(R.string.btn_refresh_ifaces), Color.WHITE, false);
        LinearLayout.LayoutParams rbLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rbLp.setMargins(0, dp(10), 0, 0);
        refBtn.setLayoutParams(rbLp);
        refBtn.setOnClickListener(v -> refreshInterfaces());
        cA.addView(refBtn);
        contentBox.addView(cA);

        // ---- 言語カード ----
        LinearLayout cLang = card();
        cLang.addView(sectionTitle(getString(R.string.language_title)));
        LinearLayout langBar = new LinearLayout(this);
        langBar.setOrientation(LinearLayout.HORIZONTAL);
        GradientDrawable langBg = roundRect(CHIP_BG, 25); langBg.setStroke(dp(1), BORDER);
        langBar.setBackground(langBg);
        langBar.setPadding(dp(4), dp(4), dp(4), dp(4));
        LinearLayout.LayoutParams lbLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lbLp.setMargins(0, dp(8), 0, 0);
        langBar.setLayoutParams(lbLp);
        String[] langValues = {"system", "en", "ja"};
        String[] langNames = {getString(R.string.lang_system), getString(R.string.lang_english), getString(R.string.lang_japanese)};
        String currentLang = prefs().getString("uiLanguage", "system");
        langBtns = new Button[3];
        for (int li = 0; li < 3; li++) {
            final String value = langValues[li];
            Button lb = btn(langNames[li], Color.TRANSPARENT, false);
            lb.setTextSize(14);
            lb.setMinHeight(dp(42));
            lb.setPadding(dp(8), dp(8), dp(8), dp(8));
            LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (li > 0) lLp.setMargins(dp(4), 0, 0, 0);
            lb.setLayoutParams(lLp);
            boolean sel = value.equals(currentLang);
            lb.setBackground(rippleBg(sel ? PRIMARY : Color.TRANSPARENT, 21, 0));
            lb.setTextColor(sel ? Color.WHITE : TEXT_DARK);
            lb.setTypeface(sel ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            lb.setOnClickListener(v -> {
                if (!value.equals(prefs().getString("uiLanguage", "system"))) {
                    savePrefs();
                    prefs().edit().putString("uiLanguage", value).apply();
                    recreate();
                }
            });
            langBtns[li] = lb;
            langBar.addView(lb);
        }
        cLang.addView(langBar);
        contentBox.addView(cLang);

        // ---- 診断カード（インタフェース設定とは分ける） ----
        LinearLayout cDiag = card();
        cDiag.addView(sectionTitle(getString(R.string.diagnostics_title)));
        Button reportBtn = btn(getString(R.string.send_report), Color.WHITE, false);
        LinearLayout.LayoutParams repLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        repLp.setMargins(0, dp(10), 0, 0);
        reportBtn.setLayoutParams(repLp);
        reportBtn.setOnClickListener(v -> sendReport());
        cDiag.addView(reportBtn);
        cDiag.addView(note(getString(R.string.report_note)));
        contentBox.addView(cDiag);

        selectTab(prefs().getInt("uiTab", 0), false);
    }

    private void addRunnerCard(Runner r) {
        LinearLayout c = card();
        r.titleView = new TextView(this);
        r.titleView.setTextSize(15); r.titleView.setTypeface(Typeface.DEFAULT_BOLD); r.titleView.setTextColor(TEXT_DARK);
        String suffix = r.isCfLatency ? getString(R.string.suffix_latency)
            : r.isCf ? getString(r.reverse ? R.string.suffix_download : R.string.suffix_upload)
            : r.isPing ? "" : getString(r.reverse ? R.string.suffix_down : R.string.suffix_up);
        r.titleView.setText("#" + (r.index + 1) + "  " + (r.label == null || r.label.isEmpty() ? getString(R.string.runner_port_label, r.port) : r.label) + suffix);
        c.addView(r.titleView);
        r.statusView = new TextView(this);
        r.statusView.setTextSize(14); r.statusView.setTextColor(TEXT_DARK);
        r.statusView.setPadding(0, dp(4), 0, 0);
        r.statusView.setText(getString(R.string.status_starting));
        c.addView(r.statusView);
        r.logView = new TextView(this);
        r.logView.setTextSize(11); r.logView.setTextColor(Color.rgb(55, 71, 79));
        r.logView.setTypeface(Typeface.MONOSPACE);
        r.logView.setPadding(0, dp(8), 0, 0);
        r.logView.setMaxLines(8);
        r.logView.setMovementMethod(new ScrollingMovementMethod());
        c.addView(r.logView);
        // タップでログ全文ダイアログ
        c.setOnClickListener(v -> {
            new AlertDialog.Builder(this)
                .setTitle(r.titleView.getText())
                .setMessage(r.logBuf.toString())
                .setPositiveButton(getString(R.string.dialog_close), null)
                .show();
        });
        resultsBox.addView(c);
    }
}
