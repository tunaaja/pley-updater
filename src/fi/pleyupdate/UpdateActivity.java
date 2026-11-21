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
import android.widget.FrameLayout;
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
 * versio GitHub-repon viimeisimmässä julkaisussa (hienojakoinen vain-luku-
 * token, Config.java); jos on, ladataan ja asennetaan se ensin, ja käyttäjä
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

        FrameLayout root = new FrameLayout(this);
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
        // --- 1) Oma päivitystarkistus (vain jos token asetettu) ---
        if (Config.GITHUB_TOKEN.length() > 0 && Config.REPO_SLUG.length() > 0) {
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
            String installed = installedPleyVersion();

            if (installed != null && installed.equals(newest)) {
                // Jos updater päivittyi juuri äsken, tämä näkyy vasta uudelleenavauksessa.
                show("Pley " + newest + " on jo ajan tasalla.");
                finishSoon(2500);
                return;
            }

            String target = installed == null
                    ? "asennetaan Pley " + newest
                    : "Pley " + installed + " → " + newest;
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
     * Pley-päivityksen oma uusin julkaisu (yksityinen repo: token vaaditaan).
     * Palauttaa version assetin nimestä ja latausosoitteena assetin API-URL:n,
     * jota haetaan tokenilla (browser_download_url ei toimi yksityisessä).
     */
    private JSONObject findLatestUpdaterRelease() throws Exception {
        HttpURLConnection c = open("https://api.github.com/repos/"
                + Config.REPO_SLUG + "/releases/latest");
        c.setRequestProperty("Authorization", "Bearer " + Config.GITHUB_TOKEN);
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
                JSONArray assets = releases.getJSONObject(i).getJSONArray("assets");
                for (int j = 0; j < assets.length(); j++) {
                    JSONObject a = assets.getJSONObject(j);
                    String name = a.getString("name");
                    if (name.startsWith("pley-android-") && name.endsWith(".apk")) {
                        return new JSONObject()
                                .put("version", name.substring("pley-android-".length(),
                                        name.length() - ".apk".length()))
                                .put("url", a.getString("browser_download_url"));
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
        if (withToken) {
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
