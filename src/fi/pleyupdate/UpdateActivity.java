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
 * "Pley-päivitys" -kuvake Android TV:hen.
 *
 * Järjestys: 1) tarkistetaan onko Pley-päivityksestä itsestään uudempi
 * versio GitHub-repon viimeisimmässä julkaisussa (token valinnainen,
 * Config.java); jos on, ladataan ja asennetaan se ensin, ja käyttäjä
 * avaa kuvakkeen uudelleen. 2) muuten haetaan Pleyn uusin Android-APK
 * GitHub-julkaisuista ja asennetaan se. Ajan tasalla olevasta versiosta
 * kerrotaan ja sulkeudutaan itsestään. Android vaatii aina yhden
 * "Asenna"-vahvistuksen ruudulta: täysin hiljaista asennusta ei ole ilman
 * root-oikeuksia.
 */
public class UpdateActivity extends Activity {

    private static final String PLEY_PACKAGE = "com.formandelement.pley";
    private static final String PLEY_RELEASES_API =
            "https://api.github.com/repos/pley-media-server/pley/releases?per_page=15";
    private static final String STATUS_ACTION = "fi.pleyupdate.STATUS";
    private static final String USER_AGENT = "pley-paivitys/1.0 (Android TV updater)";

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
                // Järjestelmän vahvistusdialogi: käyttäjä painaa "Asenna".
                Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    context.startActivity(confirm);
                }
            } else if (st == PackageInstaller.STATUS_SUCCESS) {
                new File(getCacheDir(), "pley.apk").delete();
                if (selfUpdated) {
                    show("Pley-päivitys päivitetty!\n"
                            + "Avaa kuvake uudelleen: se jatkaa Pleyn päivityksellä.");
                } else {
                    show("Pley " + nz(installedPleyVersion(), "") + " päivitetty!\n"
                            + "Paina takaisin-nappia ja avaa Pley.");
                }
            } else {
                String m = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                show("Asennus ei onnistunut"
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
            show("Salli ensin asennus tuntemattomista lähteistä:\n\n"
                    + "Asetukset > Sovellukset > Tietoturva ja rajoitukset >\n"
                    + "Asenna tuntemattomia sovelluksia > Pley-päivitys > Salli\n\n"
                    + "Asetukset aukeavat nyt. Palaa sitten tähän kuvakkeeseen.");
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + getPackageName())));
            } catch (Exception ignored) {
                // Ei asetuspaneelia: ohje näkyy tekstinä yllä.
            }
            return;
        }

        show("Tarkistetaan päivityksiä…");
        new Thread(this::runTask).start();
    }

    private void runTask() {
        // --- 1) Oma päivitystarkistus (aina kun REPO_SLUG asetettu) ---
        if (Config.REPO_SLUG.length() > 0) {
            String mine = myVersion();
            JSONObject upd = null;
            try {
                upd = findLatestUpdaterRelease();
            } catch (Exception e) {
                // Oma tarkistus ei saa estää Pleyn päivitystä: jatketaan.
            }
            if (upd != null) {
                String newest;
                try {
                    newest = upd.getString("version");
                } catch (Exception e) {
                    newest = null;
                }
                if (newest != null && isNewer(newest, mine)) {
                    try {
                        show("Päivitetään Pley-päivitys itse " + mine + " → " + newest + "…");
                        File apk = download(upd.getString("url"), true);
                        selfUpdated = true;
                        install(apk);
                        show("Paina Asenna ruudulta. Kun asennus on valmis,\n"
                                + "avaa Pley-päivitys uudelleen: se jatkaa Pleyn tarkistuksella.");
                    } catch (Exception e) {
                        String m = e.getMessage();
                        show("Oma päivitys ei onnistunut:\n"
                                + (m == null || m.isEmpty() ? e.toString() : m)
                                + "\n\nPaina takaisin-nappia ja yritä uudelleen.");
                    }
                    return;
                }
            }
        }

        // --- 2) Pleyn päivitystarkistus ---
        try {
            JSONObject rel = findLatestPleyRelease();
            String newest = rel.getString("version");
            String url = rel.getString("url");
            String body = rel.optString("body", "");
            String installed = installedPleyVersion();

            if (installed != null && installed.equals(newest)) {
                // Jos updater päivittyi juuri äsken, tämä näkyy vasta uudelleenavauksessa.
                show("Pley " + newest + " on jo ajan tasalla.");
                finishSoon(2500);
                return;
            }

            // Näytä ensin julkaisun muistiinpanot; asennus vasta Asenna-painikkeesta.
            showReleaseNotes(newest, installed, body, url);
        } catch (Exception e) {
            String m = e.getMessage();
            show("Pleyn päivitys ei onnistunut:\n"
                    + (m == null || m.isEmpty() ? e.toString() : m));
        }
    }

    /** Lataa ja asenna Pleyn APK (ajetaan taustasäikeessä). */
    private void runInstall(String url) {
        try {
            String target = "Pley " + nz(installedPleyVersion(), "?");
            show("Ladataan " + target + "…");
            File apk = download(url, false);
            show("Käynnistetään asennus…");
            install(apk);
            show("Vahvista asennus ruudulta (Asenna).");
        } catch (Exception e) {
            String m = e.getMessage();
            show("Pleyn päivitys ei onnistunut:\n"
                    + (m == null || m.isEmpty() ? e.toString() : m));
        }
    }

    /**
     * Näyttää uuden Pleyn julkaisun muistiinpanot ennen asennusta:
     * versionumero, vieritettävä muutosluettelo ja Asenna/Ohita-painikkeet.
     */
    private void showReleaseNotes(final String newest, final String installed,
                                  String body, final String url) {
        main.post(new Runnable() {
            @Override public void run() {
                LinearLayout col = new LinearLayout(UpdateActivity.this);
                col.setOrientation(LinearLayout.VERTICAL);
                col.setBackgroundColor(Color.rgb(13, 27, 42));
                col.setPadding(72, 56, 72, 56);

                TextView title = new TextView(UpdateActivity.this);
                title.setTextColor(Color.rgb(226, 232, 240));
                title.setTextSize(30);
                title.setText("Uusi Pley-versio: " + newest);
                col.addView(title, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));

                TextView sub = new TextView(UpdateActivity.this);
                sub.setTextColor(Color.rgb(148, 163, 184));
                sub.setTextSize(18);
                sub.setPadding(0, 10, 0, 24);
                sub.setText(installed == null
                        ? "Pleytä ei ole asennettu — asennetaan versio " + newest + "."
                        : "Asennettu nyt: " + installed + "  →  päivitys: " + newest);
                col.addView(sub, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));

                String notes = body == null || body.trim().isEmpty()
                        ? "Julkaisussa ei ole muistiinpanoja."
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
                installBtn.setText("Asenna");
                installBtn.setTextSize(20);
                installBtn.setTextColor(Color.rgb(13, 27, 42));
                installBtn.setBackgroundColor(Color.rgb(34, 197, 94));
                installBtn.setPadding(48, 20, 48, 20);
                installBtn.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        col.setVisibility(View.GONE);
                        statusView.setVisibility(View.VISIBLE);
                        new Thread(new Runnable() {
                            @Override public void run() { runInstall(url); }
                        }).start();
                    }
                });

                Button skipBtn = new Button(UpdateActivity.this);
                skipBtn.setText("Ohita");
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
                        show("Ohitettu — Pley pysyy versiossa "
                                + nz(installed, "asentamatta") + ".");
                        finishSoon(2500);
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
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(PLEY_PACKAGE, 0);
            return pi.versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    /**
     * Pley-päivityksen oma uusin julkaisu. Authorization-otsake lähetetään
     * vain jos token on asetettu: yksityinen repo vaatii sen, julkinen
     * toimii myös ilman. Palauttaa version assetin nimestä ja
     * latausosoitteena assetin API-URL:n (browser_download_url ei toimi
     * yksityisessä repossa).
     */
    private JSONObject findLatestUpdaterRelease() throws Exception {
        HttpURLConnection c = open("https://api.github.com/repos/"
                + Config.REPO_SLUG + "/releases/latest");
        if (Config.GITHUB_TOKEN.length() > 0) {
            c.setRequestProperty("Authorization", "Bearer " + Config.GITHUB_TOKEN);
        }
        try {
            if (c.getResponseCode() != 200) {
                throw new IllegalStateException("GitHub vastasi HTTP " + c.getResponseCode());
            }
            JSONArray assets = new JSONObject(new String(readAll(c.getInputStream()), "UTF-8"))
                    .getJSONArray("assets");
            for (int j = 0; j < assets.length(); j++) {
                JSONObject a = assets.getJSONObject(j);
                String name = a.getString("name");
                if (name.startsWith("pley-paivitys-") && name.endsWith(".apk")) {
                    return new JSONObject()
                            .put("version", name.substring("pley-paivitys-".length(),
                                    name.length() - ".apk".length()))
                            .put("url", a.getString("url"));
                }
            }
        } finally {
            c.disconnect();
        }
        throw new IllegalStateException("Ei pley-paivitys-*.apk:ta viimeisimmässä julkaisussa.");
    }

    /**
     * Pleyn uusin julkaisu, jossa on pley-android-x.y.z.apk.
     * Osa julkaisuista on pelkkiä palvelinjulkaisuja ilman Android-APK:ta,
     * joten käydään läpi 15 uusinta ja palautetaan ensimmäinen osuma.
     */
    private JSONObject findLatestPleyRelease() throws Exception {
        HttpURLConnection c = open(PLEY_RELEASES_API);
        try {
            if (c.getResponseCode() != 200) {
                throw new IllegalStateException("GitHub vastasi HTTP " + c.getResponseCode()
                        + " (rajapinnalla on tuntikohtainen raja, yritä hetken päästä uudelleen).");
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
                                .put("body", rel.optString("body", ""));
                    }
                }
            }
        } finally {
            c.disconnect();
        }
        throw new IllegalStateException(
                "Ei pley-android-*.apk -tiedostoa viimeaikaisissa julkaisuissa.");
    }

    /** true jos remote on numeroversioSuurempi kuin local ("1.2" > "1.1.9"). */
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

    private File download(String urlText, boolean withToken) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(urlText).openConnection();
        c.setRequestProperty("User-Agent", USER_AGENT);
        if (withToken && Config.GITHUB_TOKEN.length() > 0) {
            c.setRequestProperty("Authorization", "Bearer " + Config.GITHUB_TOKEN);
        }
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
                        show("Ladataan… " + pct + " %");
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
            // Järjestelmä täyttää tilatiedot PendingIntentiin, joten tämä ei
            // saa olla IMMUTABLE (Android 12+ vaatii FLAG_MUTABLE-asennuksissa).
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
