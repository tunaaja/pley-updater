package fi.pleyupdate;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.graphics.Color;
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

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * "Pley Updater" icon for Android TV.
 *
 * Order: 1) check whether the updater itself has a newer version in the
 * (public) GitHub repo's latest release — no token needed; if so, show
 * that release's notes and install it first, then the user reopens the
 * icon. 2) otherwise fetch Pley's newest Android APK release, show its
 * notes, and install it. An up-to-date version is reported and the activity
 * closes itself. Android always requires one "Install" confirmation on
 * screen: a fully silent install is impossible without root.
 */
public class UpdateActivity extends Activity {

    private static final String PLEY_PACKAGE = "com.formandelement.pley";
    private static final String PLEY_PACKAGE_ALT = "com.pley.pley";
    private static final String PLEY_RELEASES_API =
            "https://api.github.com/repos/pley-media-server/pley/releases?per_page=15";
    private static final String STATUS_ACTION = "fi.pleyupdate.STATUS";
    private static final String USER_AGENT = "pley-updater (Android TV updater)";

    private FrameLayout root;
    private TextView statusView;
    private final Handler main = new Handler(Looper.getMainLooper());
    private boolean receiverRegistered;
    private boolean selfUpdated = false;

    private final BroadcastReceiver statusReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            int st = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, Integer.MIN_VALUE);
            if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                // System confirmation dialog: the user taps "Install".
                Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    context.startActivity(confirm);
                }
            } else if (st == PackageInstaller.STATUS_SUCCESS) {
                new File(getCacheDir(), "pley.apk").delete();
                if (selfUpdated) {
                    show("Pley Updater updated!\n"
                            + "Reopen the icon: it will continue with the Pley update.");
                } else {
                    show("Pley " + nz(installedPleyVersion(), "") + " updated!\n"
                            + "Press Back and open Pley.");
                }
            } else {
                String m = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                show("Install failed"
                        + (m != null && !m.isEmpty() ? "\n(" + m + ")" : ""));
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        root = new FrameLayout(this);
        root.setBackgroundColor(Color.rgb(13, 27, 42));
        statusView = new TextView(this);
        statusView.setTextColor(Color.rgb(226, 232, 240));
        statusView.setTextSize(22);
        statusView.setGravity(Gravity.CENTER);
        statusView.setPadding(60, 60, 60, 60);
        root.addView(statusView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        setContentView(root);

        registerStatusReceiver();

        if (!getPackageManager().canRequestPackageInstalls()) {
            show("Allow installs from unknown sources first:\n\n"
                    + "Settings > Apps > Special app access >\n"
                    + "Install unknown apps > Pley Updater > Allow\n\n"
                    + "Settings opens now. Then come back to this icon.");
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + getPackageName())));
            } catch (Exception ignored) {
                // No settings panel: the instructions above stay on screen.
            }
            return;
        }

        show("Pley Updater v" + myVersion() + "\n\nChecking for updates…");
        new Thread(this::runTask).start();
    }

    private void runTask() {
        // --- 1) Self-update check (whenever REPO_SLUG is set) ---
        if (Config.REPO_SLUG.length() > 0) {
            String mine = myVersion();
            JSONObject upd = null;
            try {
                upd = findLatestUpdaterRelease();
            } catch (Exception e) {
                // A failed self-check must not block the Pley update: continue.
            }
            if (upd != null) {
                String newest;
                try {
                    newest = upd.getString("version");
                } catch (Exception e) {
                    newest = null;
                }
                String url = upd.optString("url", "");
                if (newest != null && !url.isEmpty() && isNewer(newest, mine)) {
                    // Show the updater release's notes first; install on Install.
                    showReleaseNotes(true, newest, mine, upd.optString("body", ""),
                            upd.optString("tag", ""), upd.optString("published", ""), url);
                    return;
                }
                if (newest != null) {
                    // Updater itself is up to date: keep the status visible ~3 s,
                    // then continue to the Pley check.
                    show("Pley Updater v" + mine + " is up to date.");
                    try {
                        Thread.sleep(3000);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }
                }
            }
        }

        // --- 2) Pley update check ---
        try {
            JSONObject rel = findLatestPleyRelease();
            String newest = rel.getString("version");
            String url = rel.getString("url");
            String body = rel.optString("body", "");
            String tag = rel.optString("tag", "");
            String published = rel.optString("published", "");
            String installed = installedPleyVersion();

            if (installed != null && !isNewer(newest, installed)) {
                // If the updater just updated itself, this shows on the next open.
                show("Pley " + installed + " is up to date.");
                finishSoon(3500);
                return;
            }

            // Show the release notes first; install only from the Install button.
            showReleaseNotes(false, newest, installed, body, tag, published, url);
        } catch (Exception e) {
            String m = e.getMessage();
            show("Pley update failed:\n"
                    + (m == null || m.isEmpty() ? e.toString() : m));
        }
    }

    /** Downloads and installs the Pley APK (background thread). */
    private void runInstall(String url) {
        try {
            show("Downloading Pley…");
            File apk = download(url);
            show("Starting install…");
            install(apk);
            show("Confirm the install on screen (Install).");
        } catch (Exception e) {
            String m = e.getMessage();
            show("Pley update failed:\n"
                    + (m == null || m.isEmpty() ? e.toString() : m));
        }
    }

    /** Downloads and installs the updater APK itself (background thread). */
    private void runSelfInstall(String url) {
        try {
            show("Downloading updater…");
            File apk = download(url);
            selfUpdated = true;
            show("Starting install…");
            install(apk);
            show("Tap Install on screen. Once done, reopen this icon:\n"
                    + "it will continue with the Pley check.");
        } catch (Exception e) {
            String m = e.getMessage();
            show("Updater self-update failed:\n"
                    + (m == null || m.isEmpty() ? e.toString() : m)
                    + "\n\nPress Back and try again.");
        }
    }

    /**
     * Shows a release's notes before installing: version number, scrollable
     * changelog and Install/Skip buttons. selfUpdate=true -> the updater's
     * own release, false -> Pley's release.
     */
    private void showReleaseNotes(final boolean selfUpdate, final String newest,
                                  final String installed, String body, String tag,
                                  String published, final String url) {
        main.post(new Runnable() {
            @Override public void run() {
                LinearLayout col = new LinearLayout(UpdateActivity.this);
                col.setOrientation(LinearLayout.VERTICAL);
                col.setBackgroundColor(Color.rgb(13, 27, 42));
                col.setPadding(72, 56, 72, 56);

                TextView title = new TextView(UpdateActivity.this);
                title.setTextColor(Color.rgb(226, 232, 240));
                title.setTextSize(30);
                title.setText((selfUpdate ? "New updater version: " : "New Pley version: ")
                        + newest);
                col.addView(title, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));

                TextView sub = new TextView(UpdateActivity.this);
                sub.setTextColor(Color.rgb(148, 163, 184));
                sub.setTextSize(18);
                sub.setPadding(0, 10, 0, 24);
                sub.setText(installed == null
                        ? "Pley is not installed — installing version " + newest + "."
                        : "Installed: " + installed + "  →  update: " + newest);
                col.addView(sub, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));

                String date = published != null && published.length() >= 10
                        ? published.substring(0, 10) : nz(published, "");
                String notes = body == null || body.trim().isEmpty()
                        ? nz(tag, "release") + (date.isEmpty() ? "" : " (" + date + ")")
                                + "\nNo release notes."
                        : body.trim();
                TextView changelog = new TextView(UpdateActivity.this);
                changelog.setTextColor(Color.rgb(203, 213, 225));
                changelog.setTextSize(18);
                changelog.setLineSpacing(0, 1.25f);
                changelog.setText(notes);
                ScrollView scroll = new ScrollView(UpdateActivity.this);
                scroll.addView(changelog, new ScrollView.LayoutParams(
                        ScrollView.LayoutParams.MATCH_PARENT,
                        ScrollView.LayoutParams.WRAP_CONTENT));
                col.addView(scroll, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

                LinearLayout buttons = new LinearLayout(UpdateActivity.this);
                buttons.setOrientation(LinearLayout.HORIZONTAL);
                buttons.setPadding(0, 28, 0, 0);
                buttons.setGravity(Gravity.CENTER);

                Button installBtn = new Button(UpdateActivity.this);
                installBtn.setText("Install");
                installBtn.setTextSize(20);
                installBtn.setTextColor(Color.rgb(13, 27, 42));
                installBtn.setBackgroundColor(Color.rgb(34, 197, 94));
                installBtn.setPadding(48, 20, 48, 20);
                installBtn.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        col.setVisibility(View.GONE);
                        statusView.setVisibility(View.VISIBLE);
                        new Thread(new Runnable() {
                            @Override public void run() {
                                if (selfUpdate) runSelfInstall(url);
                                else runInstall(url);
                            }
                        }).start();
                    }
                });

                Button skipBtn = new Button(UpdateActivity.this);
                skipBtn.setText("Skip");
                skipBtn.setTextSize(20);
                skipBtn.setTextColor(Color.rgb(226, 232, 240));
                skipBtn.setBackgroundColor(Color.rgb(51, 65, 85));
                skipBtn.setPadding(48, 20, 48, 20);
                LinearLayout.LayoutParams skipLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                skipLp.setMargins(32, 0, 0, 0);
                skipBtn.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        show(selfUpdate
                                ? "Skipped — updater stays on " + nz(installed, "?") + "."
                                : "Skipped — Pley stays on " + nz(installed, "not installed") + ".");
                        finishSoon(3500);
                    }
                });

                buttons.addView(installBtn, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));
                buttons.addView(skipBtn, skipLp);
                col.addView(buttons, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));

                root.addView(col, new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT));
                statusView.setVisibility(View.GONE);
                installBtn.requestFocus();
            }
        });
    }

    private String myVersion() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return "";
        }
    }

    private String installedPleyVersion() {
        for (String pkg : new String[]{PLEY_PACKAGE, PLEY_PACKAGE_ALT}) {
            try {
                PackageInfo pi = getPackageManager().getPackageInfo(pkg, 0);
                return pi.versionName;
            } catch (PackageManager.NameNotFoundException e) {
                // try the other package name
            }
        }
        return null;
    }

    /**
     * The updater's own latest release (public repo, no token needed).
     * Returns the version parsed from the asset name, the asset's
     * browser_download_url, and the release's body/tag_name/published_at
     * for the notes screen.
     */
    private JSONObject findLatestUpdaterRelease() throws Exception {
        HttpURLConnection c = open("https://api.github.com/repos/"
                + Config.REPO_SLUG + "/releases/latest");
        try {
            if (c.getResponseCode() != 200) {
                throw new IllegalStateException("GitHub returned HTTP " + c.getResponseCode());
            }
            JSONObject rel = new JSONObject(new String(readAll(c.getInputStream()), "UTF-8"));
            JSONArray assets = rel.getJSONArray("assets");
            for (int j = 0; j < assets.length(); j++) {
                JSONObject a = assets.getJSONObject(j);
                String name = a.getString("name");
                // Accept both the new prefix and the legacy one, so TVs still
                // on v1.5/v1.6 (which match only "pley-paivitys-") keep working
                // and we can still serve old versions during the transition.
                String prefix = null;
                if (name.startsWith("pley-updater-")) prefix = "pley-updater-";
                else if (name.startsWith("pley-paivitys-")) prefix = "pley-paivitys-";
                if (prefix != null && name.endsWith(".apk")) {
                    return new JSONObject()
                            .put("version", name.substring(prefix.length(),
                                    name.length() - ".apk".length()))
                            .put("url", a.getString("browser_download_url"))
                            .put("body", rel.optString("body", ""))
                            .put("tag", rel.optString("tag_name", ""))
                            .put("published", rel.optString("published_at", ""));
                }
            }
        } finally {
            c.disconnect();
        }
        throw new IllegalStateException(
                "No pley-updater-*.apk (or legacy pley-paivitys-*.apk) in the latest release.");
    }

    /**
     * Pley's newest release that has a pley-android-x.y.z.apk asset.
     * Some releases are server-only without an Android APK, so the 15
     * newest are scanned and the first match is returned.
     */
    private JSONObject findLatestPleyRelease() throws Exception {
        HttpURLConnection c = open(PLEY_RELEASES_API);
        try {
            if (c.getResponseCode() != 200) {
                throw new IllegalStateException("GitHub returned HTTP " + c.getResponseCode()
                        + " (API rate limit hit, retry in a moment).");
            }
            JSONArray releases = new JSONArray(new String(readAll(c.getInputStream()), "UTF-8"));
            for (int i = 0; i < releases.length(); i++) {
                JSONObject rel = releases.getJSONObject(i);
                JSONArray assets = rel.getJSONArray("assets");
                for (int j = 0; j < assets.length(); j++) {
                    JSONObject a = assets.getJSONObject(j);
                    String name = a.getString("name");
                    if (name.startsWith("pley-android-") && name.endsWith(".apk")) {
                        return new JSONObject()
                                .put("version", name.substring("pley-android-".length(),
                                        name.length() - ".apk".length()))
                                .put("url", a.getString("browser_download_url"))
                                .put("body", rel.optString("body", ""))
                                .put("tag", rel.optString("tag_name", ""))
                                .put("published", rel.optString("published_at", ""));
                    }
                }
            }
        } finally {
            c.disconnect();
        }
        throw new IllegalStateException(
                "No pley-android-*.apk asset in recent releases.");
    }

    /** true if remote is a numerically newer version than local ("1.2" > "1.1.9"). */
    private static boolean isNewer(String remote, String local) {
        if (remote == null || local == null || remote.equals(local)) return false;
        String[] a = remote.split("\\.");
        String[] b = local.split("\\.");
        int n = Math.max(a.length, b.length);
        for (int i = 0; i < n; i++) {
            int x = i < a.length ? parseNum(a[i]) : 0;
            int y = i < b.length ? parseNum(b[i]) : 0;
            if (x != y) return x > y;
        }
        return false;
    }

    private static int parseNum(String s) {
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private HttpURLConnection open(String urlText) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(urlText).openConnection();
        c.setRequestProperty("User-Agent", USER_AGENT);
        c.setRequestProperty("Accept", "application/vnd.github+json");
        return c;
    }

    private File download(String urlText) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(urlText).openConnection();
        c.setRequestProperty("User-Agent", USER_AGENT);
        try {
            InputStream in = c.getInputStream();
            long total = c.getContentLength();
            File out = new File(getCacheDir(), "pley.apk");
            OutputStream os = new FileOutputStream(out);
            byte[] buf = new byte[16384];
            long done = 0;
            int n, lastDecile = -1;
            while ((n = in.read(buf)) > 0) {
                os.write(buf, 0, n);
                done += n;
                if (total > 0) {
                    int pct = (int) (done * 100 / total);
                    if (pct / 10 != lastDecile) {
                        lastDecile = pct / 10;
                        show("Downloading… " + pct + " %");
                    }
                }
            }
            os.close();
            return out;
        } finally {
            c.disconnect();
        }
    }

    private void install(File apk) throws Exception {
        PackageInstaller installer = getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        int sessionId = installer.createSession(params);
        PackageInstaller.Session session = installer.openSession(sessionId);
        try {
            OutputStream out = session.openWrite("pley", 0, apk.length());
            InputStream in = new FileInputStream(apk);
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            in.close();
            out.close();

            Intent status = new Intent(STATUS_ACTION).setPackage(getPackageName());
            // The system fills the status extras into the PendingIntent, so it
            // must not be IMMUTABLE (Android 12+ requires FLAG_MUTABLE here).
            PendingIntent pi = PendingIntent.getBroadcast(this, 0, status,
                    PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            session.commit(pi.getIntentSender());
        } finally {
            session.close();
        }
    }

    private byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream(1 << 16);
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        in.close();
        return bos.toByteArray();
    }

    private void show(final String text) {
        main.post(new Runnable() {
            @Override public void run() {
                if (statusView != null) statusView.setText(text);
            }
        });
    }

    private void finishSoon(long ms) {
        main.postDelayed(new Runnable() {
            @Override public void run() { finish(); }
        }, ms);
    }

    private static String nz(String s, String fallback) {
        return s == null ? fallback : s;
    }

    private void registerStatusReceiver() {
        IntentFilter f = new IntentFilter(STATUS_ACTION);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(statusReceiver, f, Context.RECEIVER_EXPORTED);
        } else {
            registerReceiver(statusReceiver, f);
        }
        receiverRegistered = true;
    }

    @Override
    protected void onDestroy() {
        if (receiverRegistered) unregisterReceiver(statusReceiver);
        super.onDestroy();
    }
}
