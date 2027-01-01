package com.example.torrent;

import android.app.*;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.wifi.WifiManager;
import android.os.*;
import org.libtorrent4j.*;
import org.libtorrent4j.alerts.*;
import java.io.File;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.*;

public class TorrentService extends Service {
    static final List<TorrentHandle> TORRENTS = new CopyOnWriteArrayList<>();
    static volatile String lastError;
    static TorrentService instance;

    private final SessionManager session = new SessionManager();
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private PowerManager.WakeLock wake;
    private WifiManager.WifiLock wifi;

    static File saveDir() {
        File d = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Torrents");
        d.mkdirs();
        return d;
    }

    private File listDir() {
        File d = new File(getFilesDir(), "list");
        d.mkdirs();
        return d;
    }

    @Override public void onCreate() {
        super.onCreate();
        instance = this;

        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("t", "Transfers", NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, "t")
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle("Torrent is running")
                .setContentText("Downloading and seeding")
                .setContentIntent(open).build();
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        else startForeground(1, n);

        wake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "torrent:cpu");
        wake.acquire();
        wifi = getApplicationContext().getSystemService(WifiManager.class)
                .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "torrent:wifi");
        wifi.acquire();

        session.addListener(new AlertListener() {
            public int[] types() { return null; }
            public void alert(Alert<?> a) {
                if (a instanceof AddTorrentAlert) {
                    AddTorrentAlert add = (AddTorrentAlert) a;
                    if (add.error().isError()) { lastError = add.error().getMessage(); return; }
                    // The alert's handle points into memory that is freed right after this
                    // callback, so keep our own copy. Using the original later is a native crash.
                    TorrentHandle h = new TorrentHandle(
                            new org.libtorrent4j.swig.torrent_handle(add.handle().swig()));
                    if (!h.isValid()) return;
                    TORRENTS.add(h);
                    h.resume();
                }
            }
        });

        SettingsPack s = new SettingsPack();
        s.downloadRateLimit(0);          // 0 = unlimited
        s.uploadRateLimit(0);
        s.connectionsLimit(500);
        s.activeDownloads(8);
        s.activeSeeds(20);
        s.activeLimit(30);
        s.setEnableDht(true);
        s.setEnableLsd(true);

        worker.execute(() -> {
            session.start(new SessionParams(s));
            File[] saved = listDir().listFiles();
            if (saved != null) for (File f : saved) start(f);
        });
    }

    /** Re-adding a torrent makes libtorrent check existing files, then resume or seed. */
    private void start(File f) {
        try {
            if (f.getName().endsWith(".magnet")) {
                String uri = new String(Files.readAllBytes(f.toPath()), "UTF-8");
                session.download(uri, saveDir(), new org.libtorrent4j.swig.torrent_flags_t());
            } else {
                session.download(new TorrentInfo(f), saveDir());
            }
        } catch (Exception e) {
            lastError = e.getMessage();
            f.delete();
        }
    }

    void add(byte[] data, boolean magnet) {
        worker.execute(() -> {
            try {
                File f = new File(listDir(), Arrays.hashCode(data) + (magnet ? ".magnet" : ".torrent"));
                if (f.exists()) { lastError = "Already added"; return; }
                Files.write(f.toPath(), data);
                start(f);
            } catch (Exception e) {
                lastError = e.getMessage();
            }
        });
    }

    /** Removes from the list; downloaded files are kept. */
    void remove(TorrentHandle h) {
        worker.execute(() -> {
            String hash = h.infoHash().toHex();
            File[] saved = listDir().listFiles();
            if (saved != null) for (File f : saved) {
                try {
                    String id = f.getName().endsWith(".magnet")
                            ? AddTorrentParams.parseMagnetUri(new String(Files.readAllBytes(f.toPath()), "UTF-8"))
                                .getInfoHashes().getBest().toHex()
                            : new TorrentInfo(f).infoHash().toHex();
                    if (id.equalsIgnoreCase(hash)) f.delete();
                } catch (Exception ignored) { }
            }
            TORRENTS.remove(h);
            session.remove(h);
        });
    }

    @Override public int onStartCommand(Intent i, int flags, int id) { return START_STICKY; }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public void onDestroy() {
        instance = null;
        TORRENTS.clear();
        worker.execute(session::stop);
        worker.shutdown();
        if (wake.isHeld()) wake.release();
        if (wifi.isHeld()) wifi.release();
        super.onDestroy();
    }
}
