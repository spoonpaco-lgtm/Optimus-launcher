package nl.spoonpaco.optimuslauncher;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileWriter;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * USB-stick erin:
 *  1. logs (autolog van vandaag/gisteren, power.txt, rit) naar de stick kopiëren
 *     -> map Android/data/nl.spoonpaco.optimuslauncher/files/OptimusLog-JJJJMMDD-UUMM op de stick
 *     (Android laat apps alleen in die map op een stick schrijven)
 *  2. staat er optimus-launcher-X.Y.Z.apk in de hoofdmap of in OptimusUpdate/, van deze app, met dezelfde
 *     handtekening en nieuwer -> installeren aanbieden (ook bij contact aan, want de stick zit er vast in)
 */
final class UsbStick {

    private UsbStick() { }

    static void handle(Context c, String mount, Store store) {
        try { Thread.sleep(1500); } catch (InterruptedException ignored) { }
        exportLogs(c, mount, store);
        offerUpdate(c, mount);
    }

    private static void exportLogs(Context c, String mount, Store store) {
        try {
            File base = null;
            for (File f : c.getExternalFilesDirs(null)) {
                if (f != null && f.getAbsolutePath().startsWith(mount)) { base = f; break; }
            }
            if (base == null) base = new File(mount, "OptimusLog");
            // de muziekstick zit er vast in: hooguit één keer per dag kopiëren, en maar 3 logmappen bewaren
            android.content.SharedPreferences sp = c.getSharedPreferences("power", Context.MODE_PRIVATE);
            String todayKey = new SimpleDateFormat("yyyyMMdd", Locale.US).format(new Date(Clock.now()));
            if (todayKey.equals(sp.getString("logExportDay", ""))) { PowerLog.log("USB-stick: logs vandaag al gekopieerd"); return; }
            String stamp = new SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(new Date(Clock.now()));
            File dest = new File(base, "OptimusLog-" + stamp);
            if (!dest.mkdirs() && !dest.isDirectory()) throw new Exception("kan map niet maken op stick");

            File src = c.getExternalFilesDir(null);
            if (src == null) src = c.getFilesDir();
            File logDir = new File(src, "carlog");
            SimpleDateFormat day = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
            String today = day.format(new Date(Clock.now()));
            String yesterday = day.format(new Date(Clock.now() - 86_400_000L));
            int n = 0;
            File[] files = logDir.listFiles();
            if (files != null) {
                for (File f : files) {
                    String nm = f.getName();
                    if (nm.equals("power.txt") || nm.contains(today) || nm.contains(yesterday)) {
                        copy(f, new File(dest, nm));
                        n++;
                    }
                }
            }
            File crash = new File(c.getFilesDir(), "crash.txt");
            if (crash.exists()) { copy(crash, new File(dest, "crash.txt")); n++; }
            try (FileWriter w = new FileWriter(new File(dest, "rit.txt"))) {
                w.write("Optimus Launcher " + version(c) + "\n\n");
                w.write("Laatste ritsamenvatting:\n" + store.summaryText() + "\n\n");
                w.write("Huidige rit: " + store.summaryShort() + "\n");
                w.write(String.format(Locale.US, "Kalibratiefactor verbruik: %.3f\n", store.calFactor()));
            }
            sp.edit().putString("logExportDay", todayKey).apply();
            pruneOld(base, 3);
            PowerLog.log("USB-stick: " + n + " logbestanden gekopieerd naar " + dest.getAbsolutePath());
            toast(c, "Logs gekopieerd naar USB-stick (" + n + " bestanden)");
        } catch (Exception e) {
            PowerLog.log("USB-stick: kopiëren mislukt: " + e.getMessage());
            toast(c, "Logs kopiëren naar USB-stick mislukt: " + e.getMessage());
        }
    }

    /** Alleen de nieuwste 'keep' OptimusLog-mappen op de stick laten staan. */
    private static void pruneOld(File base, int keep) {
        File[] ds = base.listFiles(f -> f.isDirectory() && f.getName().startsWith("OptimusLog-"));
        if (ds == null || ds.length <= keep) return;
        java.util.Arrays.sort(ds, (a, b) -> b.getName().compareTo(a.getName()));   // naam = datum, nieuwste eerst
        for (int i = keep; i < ds.length; i++) {
            File[] in = ds[i].listFiles();
            if (in != null) for (File f : in) //noinspection ResultOfMethodCallIgnored
                f.delete();
            //noinspection ResultOfMethodCallIgnored
            ds[i].delete();
        }
        PowerLog.log("USB-stick: oude logmappen opgeruimd (" + (ds.length - keep) + ")");
    }

    private static volatile boolean updateBusy = false;

    /** Contact aan / dienst gestart: de stick zit er vast in, dus niet alleen op "aangekoppeld" wachten. */
    static void checkUpdateAnyStick(Context c) {
        for (File f : c.getExternalFilesDirs(null)) {
            if (f == null) continue;
            String p = f.getAbsolutePath();
            int i = p.indexOf("/Android/data/");
            if (i <= 0 || p.startsWith("/storage/emulated")) continue;
            final String mount = p.substring(0, i);
            new Thread(() -> offerUpdate(c, mount), "usb-update").start();
            return;
        }
    }

    /**
     * Update op de stick zoeken (hoofdmap of map OptimusUpdate) en installatie aanbieden (één tik).
     * Alleen een APK van deze app, met dezelfde handtekening, en een hogere versie.
     * Nooit tijdens het rijden: dan wachten tot de auto stilstaat.
     */
    private static void offerUpdate(Context c, String mount) {
        if (updateBusy) return;
        updateBusy = true;
        try {
            android.content.pm.PackageManager pm = c.getPackageManager();
            android.content.pm.PackageInfo me = pm.getPackageInfo(c.getPackageName(), android.content.pm.PackageManager.GET_SIGNATURES);
            File best = null; android.content.pm.PackageInfo bestInfo = null;
            for (File dir : new File[]{new File(mount), new File(mount, "OptimusUpdate")}) {
                File[] files = dir.listFiles();
                if (files == null) continue;
                for (File f : files) {
                    String nm = f.getName().toLowerCase(Locale.US);
                    if (!nm.startsWith("optimus-launcher") || !nm.endsWith(".apk")) continue;
                    android.content.pm.PackageInfo pi = pm.getPackageArchiveInfo(f.getAbsolutePath(), android.content.pm.PackageManager.GET_SIGNATURES);
                    if (pi == null) { PowerLog.log("USB-update: " + f.getName() + " is geen geldige APK"); continue; }
                    if (!c.getPackageName().equals(pi.packageName)) { PowerLog.log("USB-update: " + f.getName() + " is een andere app, genegeerd"); continue; }
                    if (!java.util.Arrays.equals(pi.signatures, me.signatures)) { PowerLog.log("USB-update: " + f.getName() + " heeft een vreemde handtekening, genegeerd"); continue; }
                    if (pi.versionCode <= me.versionCode) continue;   // zelfde of ouder: stil negeren
                    if (bestInfo == null || pi.versionCode > bestInfo.versionCode) { best = f; bestInfo = pi; }
                }
            }
            if (best == null) return;
            String v = bestInfo.versionName;
            // niet blijven zeuren: dezelfde versie hooguit om de 6 uur opnieuw aanbieden
            android.content.SharedPreferences sp = c.getSharedPreferences("power", Context.MODE_PRIVATE);
            long now = System.currentTimeMillis();
            if (bestInfo.versionCode == sp.getInt("usbUpdOfferCode", 0) && Math.abs(now - sp.getLong("usbUpdOfferAt", 0)) < 6 * 3_600_000L) return;
            PowerLog.log("USB-update: versie " + v + " gevonden (nu " + me.versionName + ")");
            // rijden? wachten tot stilstand (max 2 uur)
            long until = android.os.SystemClock.elapsedRealtime() + 2 * 3_600_000L;
            boolean said = false;
            while (TrackerService.speedKmh > 5f && android.os.SystemClock.elapsedRealtime() < until) {
                if (!said) { PowerLog.log("USB-update: wacht tot de auto stilstaat"); said = true; }
                try { Thread.sleep(15_000L); } catch (InterruptedException e) { return; }
            }
            if (TrackerService.speedKmh > 5f) return;
            if (!pm.canRequestPackageInstalls()) {
                PowerLog.log("USB-update: installeren van apps staat uit voor Optimus Launcher");
                toast(c, "Update " + v + " op USB-stick: zet 'installeren toestaan' aan voor Optimus Launcher");
                return;
            }
            copy(best, new File(c.getFilesDir(), ApkProvider.FILE_NAME));
            sp.edit().putInt("usbUpdOfferCode", bestInfo.versionCode).putLong("usbUpdOfferAt", now).apply();
            PowerLog.log("USB-update: installatie " + v + " aangeboden");
            new Handler(Looper.getMainLooper()).post(() -> {
                Toast.makeText(c, "Update " + v + " van USB-stick", Toast.LENGTH_LONG).show();
                try { Updater.installFromContext(c); } catch (Exception e) {
                    Toast.makeText(c, "Installeren mislukt: " + e.getMessage(), Toast.LENGTH_LONG).show();
                }
            });
        } catch (Exception e) {
            PowerLog.log("USB-update: zoeken mislukt: " + e.getMessage());
        } finally {
            updateBusy = false;
        }
    }

    private static String version(Context c) {
        try { return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName; }
        catch (Exception e) { return "0"; }
    }

    private static void copy(File from, File to) throws Exception {
        try (InputStream in = new FileInputStream(from); OutputStream out = new FileOutputStream(to)) {
            byte[] buf = new byte[65536];
            int r;
            while ((r = in.read(buf)) > 0) out.write(buf, 0, r);
        }
    }

    private static void toast(Context c, String msg) {
        new Handler(Looper.getMainLooper()).post(() -> Toast.makeText(c, msg, Toast.LENGTH_LONG).show());
    }
}
