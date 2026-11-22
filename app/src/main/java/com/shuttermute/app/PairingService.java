package com.shuttermute.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;

public class PairingService extends Service {
    public static final String ACTION_START = "start";
    public static final String ACTION_CODE = "code";
    private static final String CH_WAIT = "pair_wait";
    private static final String CH_CODE = "pair_code";
    private static final String INPUT_KEY = "pair_code";
    private static final int ID_FG = 1;
    private static final int ID_CODE = 2;
    private static final long WATCH_MS = 5 * 60 * 1000L;

    private volatile int pairPort = -1;
    private volatile boolean watching;
    private volatile boolean pairing;

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        createChannels();
        String action = intent != null ? intent.getAction() : ACTION_START;
        if (ACTION_CODE.equals(action)) {
            Bundle results = RemoteInput.getResultsFromIntent(intent);
            CharSequence cs = results != null ? results.getCharSequence(INPUT_KEY) : null;
            String code = cs != null ? cs.toString().replaceAll("\\D", "") : "";
            goForeground(status("페어링 중…", true));
            if (code.length() != 6) {
                showCodePopup("6자리 숫자를 입력해 주세요.");
            } else if (!pairing) {
                cancel(ID_CODE);
                pairing = true;
                new Thread(() -> runPairing(code)).start();
            }
        } else {
            goForeground(status("‘무선 디버깅’ › ‘페어링 코드로 기기 페어링’을 누르면 여기에 입력창이 떠요.", true));
            startWatching();
        }
        return START_NOT_STICKY;
    }

    private void startWatching() {
        if (watching) return;
        watching = true;
        new Thread(this::watchPairingDialog).start();
    }

    private void watchPairingDialog() {
        long end = System.currentTimeMillis() + WATCH_MS;
        try {
            while (watching && !pairing && System.currentTimeMillis() < end) {
                int p = AdbHelper.discoverPort(this, AdbHelper.TYPE_PAIRING, 4000);
                if (p > 0 && p != pairPort) {
                    pairPort = p;
                    showCodePopup(null);
                }
            }
        } catch (InterruptedException ignored) {
        }
        watching = false;
        if (!pairing) done("시간이 지나 페어링을 멈췄어요. 앱에서 다시 시작해 주세요.");
    }

    private void runPairing(String code) {
        try {
            int port = pairPort;
            if (port < 0) port = AdbHelper.discoverPort(this, AdbHelper.TYPE_PAIRING, 10_000);
            if (port < 0) throw new Exception("페어링 창이 닫혔어요. 다시 열고 새 코드를 입력해 주세요.");
            AdbHelper.pair(this, port, code);
            watching = false;
            update(status("연결됨! 셔터음 끄는 중…", true));
            Thread.sleep(1500);
            String v = AdbHelper.setShutterMuted(this, true);
            done("0".equals(v)
                    ? "설정 끝! 셔터음이 꺼졌어요.\n이제 무선 디버깅은 꺼도 되고, 다시 켜지면 앱이 알아서 꺼요."
                    : "연결은 됐지만 값이 '" + v + "'예요. 앱에서 ‘셔터음 끄기’를 눌러주세요.");
        } catch (Exception e) {
            pairing = false;
            pairPort = -1;
            showCodePopup(e.getMessage());
            startWatching();
        }
    }

    private void done(String msg) {
        watching = false;
        cancel(ID_CODE);
        stopForeground(STOP_FOREGROUND_REMOVE);
        update(status(msg, false));
        stopSelf();
    }

    private void showCodePopup(String error) {
        Intent i = new Intent(this, PairingService.class).setAction(ACTION_CODE);
        PendingIntent pi = PendingIntent.getForegroundService(this, 1, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
        RemoteInput input = new RemoteInput.Builder(INPUT_KEY).setLabel("6자리 코드").build();
        Notification.Action action = new Notification.Action.Builder(null, "코드 입력", pi)
                .addRemoteInput(input)
                .build();
        String text = error != null ? error : "화면에 보이는 6자리 페어링 코드를 입력하세요.";
        getSystemService(NotificationManager.class).notify(ID_CODE, new Notification.Builder(this, CH_CODE)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("페어링 코드 입력")
                .setContentText(text)
                .setCategory(Notification.CATEGORY_MESSAGE)
                .setOngoing(true)
                .addAction(action)
                .build());
    }

    private Notification status(String text, boolean ongoing) {
        PendingIntent open = PendingIntent.getActivity(this, 2, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CH_WAIT)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("카메라 무음 설정")
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setOngoing(ongoing)
                .setAutoCancel(!ongoing)
                .setContentIntent(open)
                .build();
    }

    private void goForeground(Notification n) {
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(ID_FG, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(ID_FG, n);
        }
    }

    private void update(Notification n) {
        getSystemService(NotificationManager.class).notify(ID_FG, n);
    }

    private void cancel(int id) {
        getSystemService(NotificationManager.class).cancel(id);
    }

    private void createChannels() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CH_WAIT, "설정 진행", NotificationManager.IMPORTANCE_LOW));
        nm.createNotificationChannel(new NotificationChannel(CH_CODE, "페어링 코드 입력", NotificationManager.IMPORTANCE_HIGH));
    }

    @Override
    public void onDestroy() {
        watching = false;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
