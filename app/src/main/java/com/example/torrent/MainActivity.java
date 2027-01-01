package com.example.torrent;

import android.Manifest;
import android.app.*;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.View;
import android.widget.*;
import org.libtorrent4j.*;
import java.io.*;
import java.util.*;

public class MainActivity extends Activity {
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final List<TorrentHandle> shown = new ArrayList<>();
    private ArrayAdapter<String> rows;
    private Intent pending;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setFitsSystemWindows(true);
        root.setPadding(32, 32, 32, 32);

        EditText input = new EditText(this);
        input.setHint("Paste magnet link");
        input.setSingleLine();
        root.addView(input);
        root.addView(button("Add magnet", v -> {
            addMagnet(input.getText().toString().trim());
            input.setText("");
        }));
        root.addView(button("Open .torrent file", v -> startActivityForResult(
                new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
                        .addCategory(Intent.CATEGORY_OPENABLE), 1)));
        root.addView(button("Stop all and exit", v -> {
            stopService(new Intent(this, TorrentService.class));
            finishAndRemoveTask();
        }));

        ListView list = new ListView(this);
        rows = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, new ArrayList<>());
        list.setAdapter(rows);
        list.setOnItemClickListener((p, v, pos, id) -> menu(shown.get(pos)));
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);

        pending = getIntent();
        if (Build.VERSION.SDK_INT >= 33)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 2);
    }

    private Button button(String text, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setOnClickListener(l);
        return b;
    }

    private boolean hasStorage() {
        if (Build.VERSION.SDK_INT >= 30) return Environment.isExternalStorageManager();
        return checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    @Override protected void onResume() {
        super.onResume();
        if (hasStorage()) {
            startForegroundService(new Intent(this, TorrentService.class));
        } else if (Build.VERSION.SDK_INT >= 30) {
            Toast.makeText(this, "Allow file access to save downloads", Toast.LENGTH_LONG).show();
            startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
        } else {
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, 3);
        }
        ui.post(refresh);
    }

    @Override protected void onPause() {
        super.onPause();
        ui.removeCallbacks(refresh);
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        pending = i;
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        if (res == RESULT_OK && data != null) pending = new Intent(Intent.ACTION_VIEW, data.getData());
    }

    private final Runnable refresh = new Runnable() {
        public void run() {
            if (TorrentService.instance != null && pending != null) {
                Uri u = pending.getData();
                pending = null;
                if (u != null && "magnet".equals(u.getScheme())) addMagnet(u.toString());
                else if (u != null) addFile(u);
            }
            if (TorrentService.lastError != null) {
                Toast.makeText(MainActivity.this, TorrentService.lastError, Toast.LENGTH_LONG).show();
                TorrentService.lastError = null;
            }
            shown.clear();
            rows.setNotifyOnChange(false);
            rows.clear();
            for (TorrentHandle h : TorrentService.TORRENTS) {
                try {
                    if (!h.isValid()) continue;
                    TorrentStatus s = h.status();
                    String title = h.getName();
                    String name = title == null || title.isEmpty() ? "Magnet link" : title;
                    String state = s.errorCode().isError() ? "Error: " + s.errorCode().getMessage()
                            : label(s);
                    String row = String.format(Locale.US,
                            "%s\n%.1f%%  %s\nDown %.2f MB/s  Up %.2f MB/s  Peers %d",
                            name, s.progress() * 100, state,
                            s.downloadPayloadRate() / 1e6, s.uploadPayloadRate() / 1e6, s.numPeers());
                    shown.add(h);
                    rows.add(row);
                } catch (RuntimeException ignored) {
                    // The torrent was removed while it was being read.
                }
            }
            rows.notifyDataSetChanged();
            ui.postDelayed(this, 1000);
        }
    };

    private static String label(TorrentStatus s) {
        switch (s.state()) {
            case DOWNLOADING_METADATA: return "Finding peers";
            case DOWNLOADING: return "Downloading";
            case FINISHED: return "Finished";
            case SEEDING: return "Seeding";
            case CHECKING_FILES:
            case CHECKING_RESUME_DATA: return "Checking files";
            default: return "Starting";
        }
    }

    private void addMagnet(String uri) {
        if (TorrentService.instance == null || !uri.startsWith("magnet:")) {
            Toast.makeText(this, "Enter a valid magnet link", Toast.LENGTH_SHORT).show();
            return;
        }
        TorrentService.instance.add(uri.getBytes(), true);
    }

    private void addFile(Uri u) {
        try (InputStream in = getContentResolver().openInputStream(u)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) {
                out.write(buf, 0, n);
                if (out.size() > 10_000_000) throw new IOException("File too large");
            }
            TorrentService.instance.add(out.toByteArray(), false);
        } catch (Exception e) {
            Toast.makeText(this, "Could not open file: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void menu(TorrentHandle h) {
        new AlertDialog.Builder(this).setItems(new String[]{"Pause", "Resume", "Remove (keep files)"}, (d, which) -> {
            if (!h.isValid()) return;
            if (which == 0) { h.unsetFlags(TorrentFlags.AUTO_MANAGED); h.pause(); }
            else if (which == 1) { h.setFlags(TorrentFlags.AUTO_MANAGED); h.resume(); }
            else if (TorrentService.instance != null) TorrentService.instance.remove(h);
        }).show();
    }
}
