package com.shuttermute.app;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {
    private int BG, CARD, LINE, TEXT, SUB, ACCENT;
    private static final int GREEN = 0xFF34C759;
    private static final int RED = 0xFFFF453A;
    private static final int GRAY = 0xFF8E8E93;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private TextView statusTitle, statusSub;
    private View statusDot;
    private TextView primaryBtn;
    private volatile boolean busy;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        boolean dark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        BG = dark ? 0xFF000000 : 0xFFF4F4F6;
        CARD = dark ? 0xFF1C1C1E : 0xFFFFFFFF;
        LINE = dark ? 0xFF2C2C2E : 0xFFE5E5EA;
        TEXT = dark ? 0xFFFFFFFF : 0xFF111111;
        SUB = dark ? 0xFF8E8E93 : 0xFF6E6E73;
        ACCENT = dark ? 0xFF4C8DFF : 0xFF2F6FED;
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);

        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        build();
        GuardJobService.schedule(this);
        refreshStatus();
    }

    private void build() {
        boolean paired = AdbHelper.isPaired(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(32), dp(20), dp(32));

        TextView title = text("카메라 무음", 28, TEXT, true);
        title.setPadding(dp(4), 0, 0, dp(20));
        root.addView(title);

        root.addView(statusCard());

        if (paired) {
            primaryBtn = filledButton("셔터음 끄기", v -> apply(true));
            root.addView(primaryBtn, lp(16));

            LinearLayout row = new LinearLayout(this);
            row.addView(plainButton("원래대로", v -> apply(false)), new LinearLayout.LayoutParams(0, dp(48), 1f));
            row.addView(plainButton("새로고침", v -> refreshStatus()), new LinearLayout.LayoutParams(0, dp(48), 1f));
            root.addView(row, lp(4));

            root.addView(section("자동"));
            LinearLayout auto = card();
            auto.addView(switchRow());
            auto.addView(divider());
            boolean unrestricted = getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(getPackageName());
            auto.addView(row("백그라운드 제한 해제",
                    unrestricted ? "허용됨" : "자동 보호가 잘 동작하도록 배터리 제한을 풀어주세요.",
                    unrestricted ? null : "설정", v -> requestUnrestricted()));
            auto.addView(divider());
            auto.addView(row("다시 페어링", "연결이 안 될 때만 사용하세요.", "시작", v -> startPairing()));
            root.addView(auto);
        } else {
            root.addView(section("처음 설정 (한 번만)"));
            boolean dev = AdbHelper.isDevOptionsOn(this);
            boolean wifi = AdbHelper.isOnWifi(this);
            LinearLayout steps = card();
            steps.addView(stepRow(1, dev, "개발자 옵션 켜기",
                    "휴대전화 정보 › 소프트웨어 정보 › ‘빌드번호’를 7번 탭"));
            steps.addView(divider());
            steps.addView(stepRow(2, wifi, "와이파이 연결", "무선 디버깅은 와이파이에서만 켜져요"));
            steps.addView(divider());
            steps.addView(stepRow(3, false, "페어링",
                    "‘무선 디버깅’ 켜기 (‘이 네트워크에서 항상 허용’ 체크) › ‘페어링 코드로 기기 페어링’ › 위에 뜨는 알림에 코드 입력"));
            root.addView(steps);

            String label;
            View.OnClickListener action;
            if (!dev) {
                label = "개발자 옵션 켜러 가기";
                action = v -> open(new Intent(Settings.ACTION_DEVICE_INFO_SETTINGS));
            } else if (!wifi) {
                label = "와이파이 연결하기";
                action = v -> open(new Intent(Settings.ACTION_WIFI_SETTINGS));
            } else {
                label = "페어링 시작";
                action = v -> startPairing();
            }
            primaryBtn = filledButton(label, action);
            root.addView(primaryBtn, lp(16));
        }

        TextView notes = text("무음·진동 모드이거나 시스템 음량이 0일 때 셔터음이 나지 않아요.\n"
                + "타인을 몰래 촬영하는 행위는 불법입니다.", 12, SUB, false);
        notes.setLineSpacing(dp(3), 1f);
        notes.setPadding(dp(4), dp(24), dp(4), 0);
        root.addView(notes);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        scroll.addView(root);
        setContentView(scroll);
    }

    private View statusCard() {
        LinearLayout c = card();
        c.setPadding(dp(20), dp(20), dp(20), dp(20));
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        statusDot = new View(this);
        GradientDrawable dot = new GradientDrawable();
        dot.setShape(GradientDrawable.OVAL);
        dot.setColor(GRAY);
        statusDot.setBackground(dot);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(10), dp(10));
        dlp.rightMargin = dp(10);
        top.addView(statusDot, dlp);
        statusTitle = text("확인 중…", 22, TEXT, true);
        top.addView(statusTitle);
        c.addView(top);
        statusSub = text(" ", 14, SUB, false);
        statusSub.setPadding(dp(20), dp(6), 0, 0);
        statusSub.setLineSpacing(dp(2), 1f);
        c.addView(statusSub);
        return c;
    }

    private View switchRow() {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(14), 0, dp(14));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(text("자동으로 다시 끄기", 16, TEXT, false));
        TextView d = text("재부팅·업데이트 후와 1시간마다 확인해서, 셔터음이 다시 켜져 있으면 알아서 꺼요. (와이파이 연결 시)", 13, SUB, false);
        d.setPadding(0, dp(3), dp(12), 0);
        col.addView(d);
        r.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Switch sw = new Switch(this);
        sw.setChecked(GuardJobService.isEnabled(this));
        int[][] states = {{android.R.attr.state_checked}, {}};
        sw.setThumbTintList(new ColorStateList(states, new int[]{Color.WHITE, Color.WHITE}));
        sw.setTrackTintList(new ColorStateList(states, new int[]{ACCENT, LINE}));
        sw.setOnCheckedChangeListener((b, on) -> GuardJobService.setEnabled(this, on));
        r.addView(sw);
        return r;
    }

    private View row(String title, String desc, String chip, View.OnClickListener l) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(14), 0, dp(14));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(text(title, 16, TEXT, false));
        TextView d = text(desc, 13, SUB, false);
        d.setPadding(0, dp(3), dp(12), 0);
        col.addView(d);
        r.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (chip != null) {
            TextView b = text(chip, 14, ACCENT, true);
            b.setGravity(Gravity.CENTER);
            b.setPadding(dp(14), 0, dp(14), 0);
            b.setBackground(ripple(round(withAlpha(ACCENT, 0x1A), dp(16)), dp(16)));
            b.setOnClickListener(l);
            r.addView(b, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)));
        }
        return r;
    }

    private View stepRow(int n, boolean done, String title, String desc) {
        LinearLayout r = new LinearLayout(this);
        r.setPadding(0, dp(14), 0, dp(14));
        TextView mark = text(done ? "✓" : String.valueOf(n), 13, done ? Color.WHITE : SUB, true);
        mark.setGravity(Gravity.CENTER);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        if (done) circle.setColor(GREEN); else circle.setStroke(dp(1), LINE);
        mark.setBackground(circle);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(dp(26), dp(26));
        mlp.rightMargin = dp(14);
        r.addView(mark, mlp);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(text(title, 16, done ? SUB : TEXT, false));
        TextView d = text(desc, 13, SUB, false);
        d.setPadding(0, dp(3), 0, 0);
        d.setLineSpacing(dp(2), 1f);
        col.addView(d);
        r.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return r;
    }

    private void refreshStatus() {
        String v = AdbHelper.readValueDirect(this);
        if (!AdbHelper.isPaired(this)) trySilentConnect();
        if (v != null) {
            show(v, null);
            return;
        }
        if (!AdbHelper.isPaired(this)) {
            show(null, "처음 설정을 마치면 상태가 표시돼요.");
            return;
        }
        runAsync("확인 중", () -> AdbHelper.readValue(this));
    }

    private void trySilentConnect() {
        new Thread(() -> {
            try {
                AdbHelper.withAdb(this, m -> "");
                ui.post(() -> {
                    if (!busy) {
                        build();
                        refreshStatus();
                    }
                });
            } catch (Exception ignored) {
            }
        }).start();
    }

    private void apply(boolean mute) {
        runAsync(mute ? "셔터음 끄는 중" : "되돌리는 중", () -> AdbHelper.setShutterMuted(this, mute));
    }

    private interface Job { String run() throws Exception; }

    private void runAsync(String working, Job job) {
        if (busy) {
            Toast.makeText(this, "처리 중이에요. 잠시만요.", Toast.LENGTH_SHORT).show();
            return;
        }
        busy = true;
        statusTitle.setText(working + "…");
        statusSub.setText("잠시만 기다려 주세요");
        setDot(GRAY);
        new Thread(() -> {
            String v = null, err = null;
            try {
                v = job.run();
            } catch (Exception e) {
                err = e.getMessage();
            }
            String fv = v, fe = err;
            ui.post(() -> {
                busy = false;
                show(fv, fe);
                if (fe == null && AdbHelper.isPaired(this) && primaryBtn != null
                        && primaryBtn.getText().toString().contains("페어링")) {
                    build();
                    show(fv, null);
                }
            });
        }).start();
    }

    private void show(String value, String error) {
        if (error != null) {
            statusTitle.setText("연결 필요");
            statusSub.setText(error);
            setDot(GRAY);
        } else if ("0".equals(value)) {
            statusTitle.setText("셔터음 꺼짐");
            statusSub.setText("무음·진동 모드에서 촬영음이 나지 않아요.");
            setDot(GREEN);
        } else {
            statusTitle.setText("셔터음 켜짐");
            statusSub.setText(AdbHelper.isPaired(this) ? "‘셔터음 끄기’를 눌러주세요." : "아래 처음 설정을 진행해 주세요.");
            setDot(RED);
        }
    }

    private void setDot(int color) {
        ((GradientDrawable) statusDot.getBackground()).setColor(color);
    }

    private void startPairing() {
        startForegroundService(new Intent(this, PairingService.class).setAction(PairingService.ACTION_START));
        Toast.makeText(this, "무선 디버깅 › 페어링 코드로 기기 페어링을 누르세요", Toast.LENGTH_LONG).show();
        Intent i = new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS);
        Bundle args = new Bundle();
        args.putString(":settings:fragment_args_key", "toggle_adb_wireless");
        i.putExtra(":settings:fragment_args_key", "toggle_adb_wireless");
        i.putExtra(":settings:show_fragment_args", args);
        open(i);
    }

    @SuppressWarnings("BatteryLife")
    private void requestUnrestricted() {
        open(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:" + getPackageName())));
    }

    private void open(Intent i) {
        try {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (ActivityNotFoundException e) {
            startActivity(new Intent(Settings.ACTION_SETTINGS));
        }
    }

    private TextView section(String s) {
        TextView t = text(s, 13, SUB, true);
        t.setPadding(dp(4), dp(28), 0, dp(10));
        return t;
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(18), dp(2), dp(18), dp(2));
        c.setBackground(round(CARD, dp(20)));
        return c;
    }

    private View divider() {
        View v = new View(this);
        v.setBackgroundColor(LINE);
        v.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
        return v;
    }

    private TextView filledButton(String label, View.OnClickListener l) {
        TextView b = text(label, 16, Color.WHITE, true);
        b.setGravity(Gravity.CENTER);
        b.setBackground(ripple(round(ACCENT, dp(16)), dp(16)));
        b.setOnClickListener(l);
        b.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56)));
        b.setMinHeight(dp(56));
        return b;
    }

    private TextView plainButton(String label, View.OnClickListener l) {
        TextView b = text(label, 15, ACCENT, false);
        b.setGravity(Gravity.CENTER);
        b.setBackground(ripple(round(Color.TRANSPARENT, dp(14)), dp(14)));
        b.setOnClickListener(l);
        return b;
    }

    private Drawable ripple(Drawable content, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(withAlpha(TEXT, 0x22)), content, round(Color.WHITE, radius));
    }

    private GradientDrawable round(int color, int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radius);
        return g;
    }

    private TextView text(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setTypeface(Typeface.create("sans-serif", bold ? Typeface.BOLD : Typeface.NORMAL));
        return t;
    }

    private LinearLayout.LayoutParams lp(int topDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(topDp);
        return p;
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | (alpha << 24);
    }

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }
}
