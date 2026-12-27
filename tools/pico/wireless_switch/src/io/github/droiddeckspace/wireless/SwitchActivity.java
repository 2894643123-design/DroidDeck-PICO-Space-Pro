package io.github.droiddeckspace.wireless;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

public final class SwitchActivity extends Activity {
    private static final String WIRELESS = "adb_wifi_enabled";
    private static final int BG = 0xff09131e, CARD = 0xff142535;
    private static final int TEXT = 0xfff1f7ff, DIM = 0xffb2c7da, GREEN = 0xff74efd2, GOLD = 0xffffca7e;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private LinearLayout panel;
    private TextView status, hint, result;
    private Button toggle;
    private SwitchPolicy.Status displayed;
    private int expected = -1;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        scroll.setFillViewport(true);
        LinearLayout centered = new LinearLayout(this);
        centered.setGravity(Gravity.CENTER);
        centered.setOrientation(LinearLayout.VERTICAL);
        int padding = dp(16);
        centered.setPadding(padding, padding, padding, padding);
        scroll.addView(centered, new FrameLayout.LayoutParams(-1, -2));
        panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(box(CARD, 24));
        panel.setPadding(dp(25), dp(21), dp(25), dp(21));
        centered.addView(panel, new LinearLayout.LayoutParams(-1, -2));
        centered.addOnLayoutChangeListener((v, left, top, right, bottom, pl, pt, pr, pb) -> {
            int w = Math.min(dp(615), right - left - 2 * padding);
            if (w > 0 && panel.getLayoutParams().width != w) {
                panel.setLayoutParams(new LinearLayout.LayoutParams(w, -2));
            }
        });
        label("SPACE PRO   /   开发工具", 13, GREEN, 0, true);
        label("无线 ADB 调试", 28, TEXT, 4, true);
        status = label("", 19, TEXT, 14, true);
        hint = label("", 15, DIM, 6, false);
        result = label("", 15, GOLD, 6, false);
        result.setVisibility(View.GONE);
        toggle = button("", GREEN, BG);
        toggle.setOnClickListener(v -> toggleFromClick());
        button("打开系统开发者选项", 0xff263e52, TEXT).setOnClickListener(v -> openSettings());
        label("仅在自己信任的 Wi-Fi 上开启。配对只在系统设置中进行，用完可以关闭。", 13, DIM, 12, false);
        setContentView(scroll);
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private GradientDrawable box(int color, int radius) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(radius));
        return bg;
    }

    private void put(View view, int margin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(margin);
        panel.addView(view, lp);
    }

    private TextView label(String text, int size, int color, int margin, boolean bold) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextColor(color);
        v.setTextSize(size);
        if (bold) v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setLineSpacing(dp(2), 1f);
        put(v, margin);
        return v;
    }

    private Button button(String text, int color, int ink) {
        Button v = new Button(this);
        v.setText(text);
        v.setAllCaps(false);
        v.setTextSize(17);
        v.setTextColor(ink);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setMinHeight(dp(52));
        v.setPadding(dp(8), dp(10), dp(8), dp(10));
        v.setFilterTouchesWhenObscured(true);
        v.setBackground(new android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(0x46ffffff), box(color, 14), null));
        put(v, 12);
        return v;
    }

    private int read(String name) {
        try {
            Uri key = Uri.withAppendedPath(Settings.Global.CONTENT_URI, name);
            try (Cursor c = getContentResolver().query(key, new String[]{Settings.NameValueTable.VALUE}, null, null, null)) {
                if (c != null && c.moveToFirst()) {
                    String value = c.getString(0);
                    if ("1".equals(value)) return 1;
                    if ("0".equals(value)) return 0;
                }
            }
        } catch (RuntimeException ignored) {}
        try {
            return Settings.Global.getInt(getContentResolver(), name, -1);
        } catch (RuntimeException ignored) { return -1; }
    }

    private boolean wifi() {
        try {
            ConnectivityManager manager = getSystemService(ConnectivityManager.class);
            for (Network network : manager.getAllNetworks()) {
                NetworkCapabilities caps = manager.getNetworkCapabilities(network);
                if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                        && !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return true;
            }
        } catch (RuntimeException ignored) {}
        return false;
    }

    private SwitchPolicy.Status snapshot() {
        return SwitchPolicy.status("B3110".equalsIgnoreCase(Build.MODEL),
            checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED,
            read(Settings.Global.DEVELOPMENT_SETTINGS_ENABLED), wifi(), read(WIRELESS));
    }

    private void refresh(String notice) {
        displayed = snapshot();
        boolean on = displayed == SwitchPolicy.Status.ON;
        boolean ready = displayed == SwitchPolicy.Status.READY;
        String title, help;
        switch (displayed) {
            case ON:
                title = "系统开关已开启";
                help = "在开发者选项中点击「无线调试」文字，查看实际连接端口或配对新设备。";
                break;
            case READY:
                title = "已连接 Wi-Fi，开关已关闭";
                help = "开启后，已授权的调试设备可以通过这个网络连接头显。其他设备仍需配对。";
                break;
            case DEVELOPER:
                title = "请先开启开发者选项";
                help = "开启后回到这里。此工具不会自动更改开发者模式。";
                break;
            case WIFI:
                title = "请先连接可信的 Wi-Fi";
                help = "连接后回到这里。切换网络可能会使无线调试自动关闭。";
                break;
            case PERMISSION:
                title = "需要一次 USB 授权";
                help = "仅开启开发者模式还不够。请使用随附的授权脚本授予此工具安全设置写入权限。";
                break;
            case UNSUPPORTED:
                title = "仅支持 PICO Space Pro";
                help = "当前机型不匹配，未修改系统设置。";
                break;
            default:
                title = "无法读取系统开关";
                help = "请在系统开发者选项中查看无线调试状态。";
        }
        status.setText(expected == -1 ? title : "正在核对系统开关…");
        status.setTextColor(on || ready ? GREEN : GOLD);
        hint.setText(help);
        result.setText(notice);
        result.setVisibility(notice.isEmpty() ? View.GONE : View.VISIBLE);
        toggle.setText(on ? "关闭无线调试" : ready ? "开启无线调试" : "重新检查");
        toggle.setEnabled(expected == -1);
        toggle.setAlpha(expected == -1 ? 1f : 0.55f);
    }

    private void toggleFromClick() {
        if (expected != -1 || !hasWindowFocus() || isFinishing()) return;
        boolean enable = displayed == SwitchPolicy.Status.READY;
        if (!SwitchPolicy.canWrite(displayed, snapshot(), enable)) {
            refresh("");
            return;
        }
        expected = enable ? 1 : 0;
        try {
            if (Settings.Global.putInt(getContentResolver(), WIRELESS, expected)) {
                refresh("");
                handler.postDelayed(this::checkResult, 2200L);
                return;
            }
        } catch (RuntimeException ignored) {}
        expected = -1;
        refresh("系统拒绝了请求，请检查安全设置写入授权。");
    }

    private void checkResult() {
        int wanted = expected;
        expected = -1;
        if (isDestroyed() || isFinishing()) return;
        boolean saved = SwitchPolicy.confirmed(wanted, read(WIRELESS));
        refresh(saved ? "" : wanted == 1 ? "系统没有保持开启。请确认当前 Wi-Fi 已获允许，或用 USB 设置本网络的信任。"
                : "未确认关闭，请打开系统设置检查。");
    }

    private void openSettings() {
        Intent dev = new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
                .putExtra(":settings:fragment_args_key", "toggle_adb_wireless");
        try { startActivity(dev.setPackage("com.android.settings")); }
        catch (RuntimeException unavailable) {
            try { startActivity(dev.setPackage(null)); }
            catch (RuntimeException ignored) { refresh("无法启动系统开发者选项。"); }
        }
    }

    @Override protected void onResume() {
        super.onResume();
        refresh("");
    }

    @Override protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
