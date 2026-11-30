package nl.spoonpaco.optimuslauncher;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.text.method.DigitsKeyListener;
import android.view.View;
import android.view.WindowManager;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.lang.reflect.Method;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Optimus Launcher 0.0.2 — cockpit met snelheid, statusbalk, ritregel,
 * tanken en zelf-update.
 */
public class MainActivity extends Activity {

    private static final Locale NL = new Locale("nl");
    /** Android Auto-ontvanger van FlyAudio */
    private static final String PKG_AA = "com.carletter.car";
    private static final String PKG_RADIO = "com.flyaudio.media.radio";
    private static final int REQ_LOCATION = 1;

    private static boolean updateCheckedThisRun = false;

    private TextView clock, speed;   // verborgen oude weergave; alleen nog voor tik/lang indrukken
    private Store store;

    private final Handler handler = new Handler(Looper.getMainLooper());

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            refresh();
            handler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(R.layout.activity_main);
        store = new Store(this);

        clock = findViewById(R.id.clock);
        speed = findViewById(R.id.speed);
        cockpit = findViewById(R.id.cockpit);
        applyTheme(Theme.byId(getSharedPreferences("optimus", MODE_PRIVATE).getString("theme", "led")));
        // lopende titel op de band in een eigen klein vlak (de cockpit wordt dan niet steeds helemaal hertekend)
        if (cockpit.getParent() instanceof android.widget.FrameLayout) {
            MarqueeLines band = new MarqueeLines(this, theme, 1f);
            ((android.widget.FrameLayout) cockpit.getParent()).addView(band, new android.widget.FrameLayout.LayoutParams(1, 1));
            cockpit.bandText = band;
        }
        handler.postDelayed(() -> { if (scanner != null) scanner.sweepOnce(); }, 600);
        instance = this;
        handleMenuExtra(getIntent());
        cockpit.listener = new CockpitView.Listener() {
            @Override public void onSpeedTap() { toggleOverlay(); }
            @Override public void onMusicTap() { startActivity(new Intent(MainActivity.this, MusicActivity.class)); }
            @Override public void onMusicKey(int k) {
                MusicPlayer mp = MusicPlayer.get(MainActivity.this);
                if (mp.current() != null && (mp.isPlaying() || !BtMedia.playing)) {
                    if (k == 0) mp.previous(); else if (k == 1) mp.toggle(); else mp.next();
                } else BtMedia.control(k);
                CarLogger.note("muziek: bandknop " + (k == 0 ? "vorige" : k == 1 ? "speel/pauze" : "volgende"));
                cockpit.postDelayed(() -> refreshCockpit(false), 300);
            }
            @Override public void onClockLongPress() { startActivity(new Intent(MainActivity.this, DebugActivity.class)); }
            @Override public void onTankTap() { showFuelDialog(); }
            @Override public void onTripTap() { showTripCard(); }
        };

        // AA-knop: normaal Android Auto; verbindt AA niet binnen 30 s, dan wordt hij "Offline navigeren"
        findViewById(R.id.btn_aa).setOnClickListener(v -> {
            if (aaKeyIsNav) launch("app.organicmaps", "Organic Maps");
            else launch(PKG_AA, "Android Auto");
        });

        // Contact aan (= tablet net opgestart): na 4 s vanzelf Android Auto openen, één keer per opstart
        if (!aaAutoStarted && android.os.SystemClock.elapsedRealtime() < 5L * 60L * 1000L && installed(PKG_AA)
                && getSharedPreferences("optimus", MODE_PRIVATE).getBoolean("startAA", false)) {
            aaAutoStarted = true;
            handler.postDelayed(() -> launch(PKG_AA, "Android Auto"), 4000L);
        }
        // Lang indrukken op Android Auto: afspelen/pauze zonder van scherm te wisselen
        findViewById(R.id.btn_aa).setOnLongClickListener(v -> {
            mediaKey(android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
            toast(Lang.t("Afspelen / pauze", "Play / pause"));
            return true;
        });
        findViewById(R.id.btn_music).setOnClickListener(v -> startActivity(new Intent(this, MusicActivity.class)));

        // Tik op de snelheid: zwevend snelheidsvenster aan/uit (boven Android Auto)
        speed.setOnClickListener(v -> toggleOverlay());
        wireApp(R.id.btn_radio, PKG_RADIO, getString(R.string.radio));

        // Verborgen debugscherm: klok lang ingedrukt houden
        clock.setOnLongClickListener(v -> {
            startActivity(new Intent(this, DebugActivity.class));
            return true;
        });

        findViewById(R.id.btn_apps).setOnClickListener(v -> showApps());
        findViewById(R.id.btn_menu).setOnClickListener(v -> showMenu());
        findViewById(R.id.btn_video).setOnClickListener(v -> startActivity(new Intent(this, VideoActivity.class)));
        // RIT: kort = deze rit is een werkrit (gaat na de rit vanzelf uit), lang = rittenscherm
        findViewById(R.id.btn_trips).setOnClickListener(v -> {
            boolean on = !WorkLog.flag(this);
            WorkLog.setFlag(this, on);
            toast(on ? Lang.t("WERKRIT: deze rit gaat naar spoonpaco-ritten", "WORK TRIP: this trip goes to spoonpaco-ritten")
                     : Lang.t("Werkrit uit", "Work trip off"));
            refresh();
        });
        findViewById(R.id.btn_trips).setOnLongClickListener(v -> {
            startActivity(new Intent(this, TripLogActivity.class));
            return true;
        });
        // Lang indrukken op een icoon = naam tonen (behalve AA: dat is afspelen/pauze)
        for (int id : new int[]{R.id.btn_music, R.id.btn_radio, R.id.btn_video, R.id.btn_apps,
                R.id.btn_menu}) {
            findViewById(id).setOnLongClickListener(v -> { toast(String.valueOf(v.getContentDescription())); return true; });
        }

        ensureLocationAndStartTracker();

        if (!updateCheckedThisRun) {
            updateCheckedThisRun = true;
            handler.postDelayed(() -> Updater.check(this, false), 15000);
        }
        refresh();
    }

    // ---------- GPS-tracker ----------

    private void ensureLocationAndStartTracker() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED
                && checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED) {
            startTracker();
        } else {
            requestPermissions(new String[]{
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                    Manifest.permission.READ_EXTERNAL_STORAGE,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_LOCATION);
        }
    }

    private void startTracker() {
        try {
            startForegroundService(new Intent(this, TrackerService.class));
        } catch (Exception e) {
            toast(Lang.t("Ritregistratie kon niet starten", "Trip logging could not start"));
        }
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] results) {
        if (req == REQ_LOCATION && results.length > 0
                && results[0] == PackageManager.PERMISSION_GRANTED) {
            startTracker();
        } else if (req == REQ_LOCATION) {
            toast(Lang.t("Zonder locatie geen snelheid en ritgegevens", "No location means no speed or trip data"));
        }
    }

    // ---------- scherm verversen ----------

    private void toggleOverlay() {
        if (!Settings.canDrawOverlays(this)) {
            toast(Lang.t("Zet 'Weergeven over andere apps' aan voor Optimus Launcher", "Turn on 'Display over other apps' for Optimus Launcher"));
            try {
                Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        android.net.Uri.parse("package:" + getPackageName()));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
            } catch (Exception e) {
                toast(Lang.t("Instelling niet gevonden", "Setting not found"));
            }
            return;
        }
        boolean on = !store.overlayEnabled();
        store.setOverlayEnabled(on);
        toast(on ? Lang.t("Zwevende snelheid aan (verschijnt buiten de launcher)", "Floating speed on (shows outside the launcher)") : Lang.t("Zwevende snelheid uit", "Floating speed off"));
    }

    private void refresh() {
        // (de oude tekst-statusbalk is verborgen; alles staat in de cockpit)
        boolean fresh = System.currentTimeMillis() - TrackerService.lastFixTime < 3000
                && TrackerService.speedKmh >= 0;
        refreshCockpit(fresh);
        maybeShowSummary();
        updateOfflineButton();
    }

    // ---------- menu + thema's ----------

    private Theme theme = Theme.LED;

    private int lastNav = -1;
    private long avgAt;

    /** Gemiddelde km/l over alle ritten (max. 1x per minuut uitrekenen) voor het bereik. */
    private void updateAvgKmPerL() {
        long now = System.currentTimeMillis();
        if (now - avgAt < 60_000L) return;
        avgAt = now;
        float km = 0, l = 0;
        for (TripLog.Trip t : TripLog.all(this)) { km += t.km; l += t.liters; }
        Store.avgKmPerL = km >= 50f && l > 0.5f ? km / l : -1f;
    }

    /** Rit eindigde bij een opgeslagen locatie zonder werkrit-knop: één keer vragen. */
    private void askWorkTrip() {
        long id = WorkLog.pendingAsk(this);
        if (id == 0 || !visible) return;
        // eerst de RIT KLAAR-kaart wegtikken, dan pas de vraag (niet twee vensters over elkaar)
        if (store.summaryPending() || (summaryDialog != null && summaryDialog.isShowing())) return;
        boolean fresh = System.currentTimeMillis() - TrackerService.lastFixTime < 5000;
        if (fresh && TrackerService.speedKmh > 5) return;      // niet tijdens het rijden
        String name = WorkLog.pendingName(this);
        float km = WorkLog.pendingKm(this);
        WorkLog.clearAsk(this);
        InputForm.list(this, Lang.t("WAS DIT EEN WERKRIT?", "WAS THIS A WORK TRIP?"),
                String.format(java.util.Locale.US, Lang.t("RIT VAN %.1f KM  ·  LOCATIE: %s", "TRIP OF %.1f KM  ·  PLACE: %s"), km, name.toUpperCase(java.util.Locale.ROOT)),
                new String[]{Lang.t("JA, WERKRIT", "YES, WORK TRIP"), Lang.t("NEE", "NO")},
                new String[]{Lang.t("WORDT TOEGEVOEGD AAN SPOONPACO-RITTEN", "WILL BE ADDED TO SPOONPACO-RITTEN"), Lang.t("PRIVÉRIT, NIETS OPSLAAN", "PRIVATE TRIP, SAVE NOTHING")},
                i -> {
                    if (i == 0) {
                        WorkLog.setWork(this, id, true);
                        CarLogger.note("werkrit achteraf bevestigd (" + name + ")");
                        toast(Lang.t("Opgeslagen als werkrit", "Saved as work trip"));
                    }
                });
    }

    /** Heeft Maps via Android Auto een route actief? CarLetter zet dit in een systeeminstelling. */
    private boolean navActive() {
        int v = 0;
        try { v = Settings.System.getInt(getContentResolver(), "carletter_navi_state", 0); } catch (Exception ignored) { }
        if (v != lastNav) { if (lastNav != -1) CarLogger.note("nav: " + (v == 1 ? "route actief" : "geen route") + " (carletter_navi_state=" + v + ")"); lastNav = v; }
        return v == 1;
    }

    /** EQ: geluidsinstellingen van FlyAudio (nu via menu Instellingen). */
    void openEq() {
        for (String pk : new String[]{"com.flyaudio.soundeffect", "com.flyaudio.service.dsp", "com.flyaudio.settings"}) {
            if (installed(pk)) { launch(pk, "EQ"); return; }
        }
        toast(Lang.t("Geen EQ-app gevonden", "No EQ app found"));
    }

    private static final int[] KEY_IDS = {R.id.btn_aa, R.id.btn_music, R.id.btn_radio, R.id.btn_video,
            R.id.btn_trips, R.id.btn_apps, R.id.btn_menu};
    private static String[] keyText() {
        return Lang.en ? new String[]{"AUTO", "MUSIC", "FM", "VIDEO", "TRIP", "APPS", "MENU"}
                       : new String[]{"AUTO", "MUZIEK", "FM", "VIDEO", "RIT", "APPS", "MENU"};
    }
    private static final int[] KEY_ICON = {R.drawable.ic_aa, R.drawable.ic_music, R.drawable.ic_radio, R.drawable.ic_video,
            R.drawable.ic_trip, R.drawable.ic_apps, R.drawable.ic_menu};

    private ScannerView scanner;

    private void applyTheme(Theme t) {
        theme = t;
        cockpit.setTheme(t);
        if (cockpit.bandText != null) cockpit.bandText.setTheme(t);
        if (scanner == null) scanner = findViewById(R.id.scanner);
        if (scanner != null) scanner.setTheme(t);
        float d = getResources().getDisplayMetrics().density;
        for (int i = 0; i < KEY_IDS.length; i++) {
            android.widget.ImageButton b = findViewById(KEY_IDS[i]);
            b.setBackground(keyBackground(t.key, d));
            b.setContentDescription((KEY_IDS[i] == R.id.btn_aa && aaKeyIsNav) ? "NAV" : keyText()[i]);
            if (t.leds) {
                b.setImageTintList(null);
                String label = (KEY_IDS[i] == R.id.btn_aa && aaKeyIsNav) ? "NAV" : keyText()[i];
                b.setImageDrawable(new LedTextDrawable(label, t.key, 3.2f * d));
            } else {
                b.setImageResource(KEY_ICON[i] == R.drawable.ic_aa && aaKeyIsNav ? R.drawable.ic_nav : KEY_ICON[i]);
                b.setImageTintList(android.content.res.ColorStateList.valueOf(t.key));
            }
        }
    }

    /** Retro drukknop in de themakleur: glanzende bovenkant, schaduw, gloeiende streep onderaan. */
    private android.graphics.drawable.Drawable keyBackground(int col, float d) {
        android.graphics.drawable.GradientDrawable shadow = new android.graphics.drawable.GradientDrawable();
        shadow.setCornerRadius(6 * d); shadow.setColor(0xFF000000);
        android.graphics.drawable.GradientDrawable body = new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xFF2A2A31, 0xFF16161B, 0xFF0B0B0E});
        body.setCornerRadius(6 * d); body.setStroke((int) d, 0xFF000000);
        android.graphics.drawable.GradientDrawable line = new android.graphics.drawable.GradientDrawable();
        line.setCornerRadius(2 * d); line.setColor(col);
        android.graphics.drawable.LayerDrawable ld = new android.graphics.drawable.LayerDrawable(
                new android.graphics.drawable.Drawable[]{shadow, body, line});
        ld.setLayerInset(0, 0, (int) (3 * d), 0, 0);
        ld.setLayerInset(1, 0, 0, 0, (int) (3 * d));
        ld.setLayerGravity(2, android.view.Gravity.BOTTOM | android.view.Gravity.FILL_HORIZONTAL);
        ld.setLayerHeight(2, (int) (2 * d));
        ld.setLayerInsetLeft(2, (int) (22 * d)); ld.setLayerInsetRight(2, (int) (22 * d));
        ld.setLayerInsetBottom(2, (int) (11 * d));
        android.graphics.drawable.GradientDrawable pressed = new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xFF1A1A1F, 0xFF08080A});
        pressed.setCornerRadius(6 * d); pressed.setStroke((int) (2 * d), col);
        android.graphics.drawable.StateListDrawable sl = new android.graphics.drawable.StateListDrawable();
        sl.addState(new int[]{android.R.attr.state_pressed}, pressed);
        sl.addState(new int[]{}, ld);
        return sl;
    }

    /** Taal gewisseld: datum, toetsen en cockpit opnieuw opbouwen. */
    private void languageChanged() {
        recreate();
    }

    private android.app.Dialog menuDlg;
    private MenuView menuView;

    /** Menu met tabbladen, getekend in cockpitstijl (MenuView). */
    private void showMenu() {
        final android.content.SharedPreferences op = getSharedPreferences("optimus", MODE_PRIVATE);
        final MainActivity act = this;
        menuView = new MenuView(this, theme, store, new MenuView.Host() {
            @Override public void close() { if (menuDlg != null) menuDlg.dismiss(); }
            @Override public void fuel() { close(); showFuelDialog(); }
            @Override public void tripLog() { close(); startActivity(new Intent(act, TripLogActivity.class)); }
            @Override public void highscores() { Dialogs.highscores(act, theme); }
            @Override public void export() { Dialogs.export(act); }
            @Override public void saveHere() { Dialogs.saveHere(act, () -> menuView.invalidate()); }
            @Override public void location(int i) { Dialogs.renameLocation(act, i, () -> menuView.invalidate()); }
            @Override public void maintenance() { Dialogs.maintenance(act, store, () -> menuView.invalidate()); }
            @Override public void pickTheme(Theme t) {
                op.edit().putString("theme", t.id).apply();
                applyTheme(t);
                menuView.setTheme(t);
            }
            @Override public void setLanguage(boolean en) {
                if (en == Lang.en) return;
                Lang.set(act, en);
                close();
                languageChanged();
            }
            @Override public void setStartAA(boolean aa) { op.edit().putBoolean("startAA", aa).apply(); }
            @Override public void setOverlay(boolean on) { store.setOverlayEnabled(on); }
            @Override public void speakerTest() { SpeakerTest.start(MainActivity.this, null); }
            @Override public boolean musicResume() { return MusicPlayer.get(MainActivity.this).resumeEnabled(); }
            @Override public void setMusicResume(boolean on) { MusicPlayer.get(MainActivity.this).setResumeEnabled(on); }
            @Override public void update() { close(); Updater.check(act, true); }
            @Override public void debug() { close(); startActivity(new Intent(act, DebugActivity.class)); }
            @Override public void eq() { close(); openEq(); }
            @Override public void androidSettings() {
                close();
                try {
                    Intent i = new Intent(Settings.ACTION_SETTINGS);
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(i);
                } catch (Exception e) { toast(Lang.t("Instellingen niet beschikbaar", "Settings not available")); }
            }
            @Override public boolean startAA() { return op.getBoolean("startAA", false); }
            @Override public boolean overlay() { return store.overlayEnabled(); }
            @Override public String version() {
                try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception e) { return ""; }
            }
            @Override public String status() {
                int net = netState();
                return Lang.t("VERSIE ", "VERSION ") + version() + "\n"
                        + "INTERNET: " + (net == 2 ? "OK" : net == 1 ? Lang.t("VERBONDEN, GEEN INTERNET", "CONNECTED, NO INTERNET") : Lang.t("GEEN", "NONE")) + "\n"
                        + "GPS: " + TrackerService.satsUsed + Lang.t(" SATELLIETEN", " SATELLITES") + "\n"
                        + "AUTOLOG: " + (CarLogger.state == 2 ? Lang.t("ACTIEF", "ACTIVE") : CarLogger.state == 1 ? Lang.t("ALLEEN GPS", "GPS ONLY") : Lang.t("UIT", "OFF")) + "\n"
                        + Lang.t("ACCU: ", "BATTERY: ") + (CarSignals.volts > 0 ? String.format(java.util.Locale.US, "%.2f V", CarSignals.volts) : "--");
            }
        });
        menuDlg = new android.app.Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        menuDlg.setContentView(menuView);
        menuDlg.show();
        Immersive.apply(menuDlg.getWindow());
    }

    private void refreshCockpit(boolean fresh) {
        CockpitView c = cockpit;
        c.now = Clock.now();
        c.speed = fresh ? Math.round(TrackerService.speedKmh) : -1;
        c.sats = TrackerService.satsUsed;
        c.heading = TrackerService.bearing;
        c.tripKm = store.tripKm();
        c.tripAvg = store.tripAvgKmh();
        c.tripMax = store.tripMaxKmh();
        c.tripL = store.tripLiters();
        c.tripCost = store.tripCost();
        c.tripMinutes = Math.round(store.tripMovingH() * 60f);
        c.l100 = c.tripKm >= 0.5f ? c.tripL / c.tripKm * 100f : -1f;
        updateAvgKmPerL();
        c.rangeKm = store.rangeKm();
        c.tankL = store.tankLiters();
        // de MCU stuurt alleen bij verandering: de laatste waarde blijft geldig zolang het contact aan is
        c.volts = CarSignals.contact != 0 ? CarSignals.displayVolts() : -1f;
        c.lContact = CarSignals.contact == 1 || (CarSignals.contact < 0 && c.volts > 0);
        c.lMotor = CarSignals.engineRunning();
        c.lLicht = CarSignals.lights == 1;
        c.lTrips = WorkLog.flag(this);
        c.accuWarn = BatteryHealth.level;
        c.lAuto = aaSeenRecently;
        // nu speelt: eigen speler (USB) of telefoon via Bluetooth
        MusicPlayer mpl = MusicPlayer.get(this);
        MusicPlayer.Track nt = mpl.current();
        if (nt != null && (mpl.isPlaying() || !BtMedia.playing)) {
            c.npShow = true; c.npPlaying = mpl.isPlaying(); c.npSrc = "USB"; c.npTitle = nt.label(); c.npArtist = nt.artist;
            c.npSub = (nt.album.isEmpty() ? "" : nt.album + "   ") + (mpl.queueIndex() + 1) + "/" + mpl.queueSize();
            int du = mpl.durationMs(), po = mpl.positionMs();
            c.npFrac = du > 0 ? po / (float) du : 0; c.npTime = MusicPlayer.time(po); c.npTotal = MusicPlayer.time(du);
        } else if (BtMedia.playing && BtMedia.title != null && !BtMedia.title.isEmpty()) {
            c.npShow = true; c.npPlaying = true; c.npSrc = "BT"; c.npTitle = BtMedia.title; c.npArtist = BtMedia.artist == null ? "" : BtMedia.artist;
            c.npSub = BtMedia.album == null ? "" : BtMedia.album; c.npFrac = 0; c.npTime = ""; c.npTotal = "";
        } else c.npShow = false;
        if (scanner != null) scanner.update(CarSignals.mcu04 == 1 || mpl.isPlaying(), Math.max(BatteryHealth.level, store.serviceDue(Clock.now()) ? 1 : 0));
        c.lLog = navActive();
        askWorkTrip();
        c.invalidateChanged();   // alleen vakken die veranderd zijn
    }

    /** 0 = geen netwerk, 1 = verbonden zonder internet, 2 = internet ok. */
    private int netState() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            Network n = cm.getActiveNetwork();
            if (n == null) return 0;
            NetworkCapabilities c = cm.getNetworkCapabilities(n);
            if (c == null) return 0;
            if (c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) return 2;
            return 1;
        } catch (Exception e) {
            return 0;
        }
    }

    // ---------- knoppen ----------

    private void wireApp(int viewId, final String pkg, final String naam) {
        findViewById(viewId).setOnClickListener(v -> launch(pkg, naam));
    }

    // ---------- offline navigeren ----------

    private long lastArpCheck = 0L;
    private boolean aaSeen = false;
    private boolean aaSeenRecently = false;
    private boolean aaKeyIsNav = false;

    /** Knop "Offline navigeren" alleen tonen als Android Auto 30 s na opstart/wakker niet verbonden is. */
    private void updateOfflineButton() {
        android.widget.ImageButton b = findViewById(R.id.btn_aa);
        long now = android.os.SystemClock.elapsedRealtime();
        long since = now - TrackerService.lastWakeElapsed;
        if (since < 30_000L || TrackerService.lastWakeElapsed == 0L) aaSeen = false;
        if (now - lastArpCheck > 5_000L) {
            lastArpCheck = now;
            aaSeenRecently = aaClientPresent();
            if (aaSeenRecently) aaSeen = true;
        }
        boolean nav = since >= 30_000L && !aaSeen && installed("app.organicmaps");
        if (nav != aaKeyIsNav) {
            aaKeyIsNav = nav;
            if (theme.leds) b.setImageDrawable(new LedTextDrawable(nav ? "NAV" : "AUTO", theme.key, 3.2f * getResources().getDisplayMetrics().density));
            else b.setImageResource(nav ? R.drawable.ic_nav : R.drawable.ic_aa);
            b.setContentDescription(nav ? "Offline navigeren" : "Android Auto");
        }
    }

    /** Telefoon verbonden met de Android Auto-hotspot van de tablet (192.168.43.x in ARP-tabel)? */
    private static boolean aaClientPresent() {
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader("/proc/net/arp"))) {
            String l;
            while ((l = r.readLine()) != null) {
                if (l.startsWith("192.168.43.") && !l.startsWith("192.168.43.1 ") && l.contains("0x2")) return true;
            }
        } catch (Exception ignored) { }
        return false;
    }

    private boolean installed(String pkg) {
        return getPackageManager().getLaunchIntentForPackage(pkg) != null;
    }

    private void mediaKey(int code) {
        try {
            android.media.AudioManager am = (android.media.AudioManager) getSystemService(Context.AUDIO_SERVICE);
            long t = android.os.SystemClock.uptimeMillis();
            am.dispatchMediaKeyEvent(new android.view.KeyEvent(t, t, android.view.KeyEvent.ACTION_DOWN, code, 0));
            am.dispatchMediaKeyEvent(new android.view.KeyEvent(t, t, android.view.KeyEvent.ACTION_UP, code, 0));
            CarLogger.note("mediatoets " + code + " verstuurd");
        } catch (Exception e) {
            toast(Lang.t("Mediatoets mislukt: ", "Media key failed: ") + e.getMessage());
        }
    }

    // ---------- ritsamenvatting ----------

    private AlertDialog summaryDialog;

    private void maybeShowSummary() {
        if (!store.summaryPending() || (summaryDialog != null && summaryDialog.isShowing())) return;
        RetroCard card = new RetroCard(this, theme);
        card.setSizeDp(460, 440);
        card.title = Lang.t("RIT KLAAR", "TRIP DONE");
        card.rows = store.summaryRows();
        card.hint = Lang.t("TIK = OK", "TAP = OK");
        final String rec = store.newRecord();
        if (!rec.isEmpty()) {
            // nieuw record: hint knippert "NEW HIGH SCORE"
            final String okText = card.hint;
            final String hs = "NEW HIGH SCORE  " + rec;
            Runnable blink = new Runnable() {
                boolean on;
                @Override public void run() {
                    if (summaryDialog == null || !summaryDialog.isShowing()) return;
                    on = !on;
                    card.hint = on ? hs : okText;
                    card.hintCol = on ? CockpitView.WA : 0;
                    card.invalidate();
                    handler.postDelayed(this, 600);
                }
            };
            handler.postDelayed(blink, 300);
        }
        summaryDialog = new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar)
                .setView(card)
                .setOnCancelListener(d -> store.clearSummary())
                .create();
        card.setOnClickListener(v -> { store.clearSummary(); summaryDialog.dismiss(); });
        summaryDialog.show();
        Immersive.apply(summaryDialog.getWindow());
        if (summaryDialog.getWindow() != null) {
            summaryDialog.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
        }
    }

    /** Tik op het vak DEZE RIT: samenvatting tonen; tik op de kaart = werkrit aan/uit. */
    private void showTripCard() {
        if (summaryDialog != null && summaryDialog.isShowing()) return;
        final boolean running = TripLog.active(this);
        final long id = running ? TripLog.currentId(this) : TripLog.lastId(this);
        RetroCard card = new RetroCard(this, theme);
        card.setSizeDp(460, 440);
        final boolean work;
        if (running) {
            work = WorkLog.flag(this);
            card.title = Lang.t("DEZE RIT", "THIS TRIP");
            card.rows = store.liveRows();
            card.hint = work ? Lang.t("WERKRIT AAN · TIK = UIT", "WORK TRIP ON · TAP = OFF")
                             : Lang.t("TIK = OPSLAAN ALS WERKRIT", "TAP = SAVE AS WORK TRIP");
        } else if (id != 0) {
            work = WorkLog.isWork(this, id);
            card.title = Lang.t("VORIGE RIT", "LAST TRIP");
            card.rows = store.summaryRows();
            card.hint = work ? Lang.t("IS WERKRIT · TIK = ONGEDAAN", "WORK TRIP · TAP = UNDO")
                             : Lang.t("TIK = OPSLAAN ALS WERKRIT", "TAP = SAVE AS WORK TRIP");
        } else {
            toast(Lang.t("Nog geen rit", "No trip yet"));
            return;
        }
        if (work) card.hintCol = CockpitView.WA;
        summaryDialog = new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar)
                .setView(card).create();
        summaryDialog.setCanceledOnTouchOutside(true);   // naast de kaart tikken = sluiten
        card.setOnClickListener(v -> {
            summaryDialog.dismiss();
            if (running) {
                WorkLog.setFlag(this, !work);
                CarLogger.note("werkrit " + (!work ? "aan" : "uit") + " via ritvak");
                toast(!work ? Lang.t("Werkrit: deze rit wordt opgeslagen voor spoonpaco", "Work trip: this trip will be saved")
                            : Lang.t("Werkrit uit", "Work trip off"));
            } else {
                WorkLog.setWork(this, id, !work);
                CarLogger.note("vorige rit " + (!work ? "als werkrit opgeslagen" : "geen werkrit meer") + " via ritvak");
                toast(!work ? Lang.t("Opgeslagen als werkrit", "Saved as work trip") : Lang.t("Werkrit ongedaan gemaakt", "Work trip undone"));
            }
        });
        summaryDialog.show();
        Immersive.apply(summaryDialog.getWindow());
        if (summaryDialog.getWindow() != null) {
            summaryDialog.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
        }
    }

    private void launch(String pkg, String naam) {
        Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
        if (i != null) {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } else {
            toast(naam + Lang.t(" is niet geïnstalleerd", " is not installed"));
        }
    }

    private void showApps() {
        final PackageManager pm = getPackageManager();
        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> list = new ArrayList<>(pm.queryIntentActivities(main, 0));
        Collections.sort(list, new Comparator<ResolveInfo>() {
            @Override public int compare(ResolveInfo a, ResolveInfo b) {
                return a.loadLabel(pm).toString().compareToIgnoreCase(b.loadLabel(pm).toString());
            }
        });
        final List<String> pkgs = new ArrayList<>();
        final List<String> labels = new ArrayList<>();
        final List<android.graphics.drawable.Drawable> icons = new ArrayList<>();
        for (ResolveInfo ri : list) {
            String p = ri.activityInfo.packageName;
            if (p.equals(getPackageName()) || pkgs.contains(p)) continue;
            pkgs.add(p);
            labels.add(ri.loadLabel(pm).toString());
            icons.add(ri.loadIcon(pm));
        }
        final float d = getResources().getDisplayMetrics().density;
        android.widget.GridView grid = new android.widget.GridView(this);
        grid.setNumColumns(6);
        grid.setVerticalSpacing((int) (12 * d));
        grid.setHorizontalSpacing((int) (12 * d));
        grid.setPadding((int) (16 * d), (int) (16 * d), (int) (16 * d), (int) (16 * d));
        grid.setBackgroundColor(0xFF040405);
        final AlertDialog[] dlg = new AlertDialog[1];
        grid.setAdapter(new android.widget.BaseAdapter() {
            @Override public int getCount() { return pkgs.size(); }
            @Override public Object getItem(int i) { return pkgs.get(i); }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int i, View conv, android.view.ViewGroup parent) {
                LinearLayout cell;
                android.widget.ImageView iv;
                TextView tv;
                if (conv instanceof LinearLayout) {
                    cell = (LinearLayout) conv;
                    iv = (android.widget.ImageView) cell.getChildAt(0);
                    tv = (TextView) cell.getChildAt(1);
                } else {
                    cell = new LinearLayout(MainActivity.this);
                    cell.setOrientation(LinearLayout.VERTICAL);
                    cell.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
                    cell.setPadding(0, (int) (6 * d), 0, (int) (6 * d));
                    iv = new android.widget.ImageView(MainActivity.this);
                    int sz = (int) (72 * d);
                    iv.setLayoutParams(new LinearLayout.LayoutParams(sz, sz));
                    iv.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
                    tv = new TextView(MainActivity.this);
                    tv.setTypeface(android.graphics.Typeface.create("sans-serif-condensed", android.graphics.Typeface.BOLD));
                    tv.setTextSize(11);
                    tv.setLetterSpacing(0.15f);
                    tv.setTextColor(0xFFFFB21A);
                    tv.setShadowLayer(8f, 0f, 0f, 0x99FFB21A);
                    tv.setAllCaps(true);
                    tv.setSingleLine(true);
                    tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    tv.setGravity(android.view.Gravity.CENTER);
                    tv.setPadding((int) (2 * d), (int) (6 * d), (int) (2 * d), 0);
                    cell.addView(iv);
                    cell.addView(tv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
                }
                iv.setImageDrawable(icons.get(i));
                tv.setText(labels.get(i));
                cell.setContentDescription(labels.get(i));
                return cell;
            }
        });
        grid.setOnItemClickListener((p, v, i, id) -> {
            if (dlg[0] != null) dlg[0].dismiss();
            launch(pkgs.get(i), labels.get(i));
        });
        grid.setOnItemLongClickListener((p, v, i, id) -> { toast(labels.get(i)); return true; });
        dlg[0] = new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_NoActionBar_Fullscreen)
                .setView(grid)
                .create();
        dlg[0].show();
        Immersive.apply(dlg[0].getWindow());
    }

    private void showFuelDialog() {
        String pr = store.price() > 0 ? String.format(java.util.Locale.US, "%.3f", store.price()) : "";
        InputForm.Field[] f = {
                new InputForm.Field(Lang.t("LITERS GETANKT", "LITRES FILLED"), "", Lang.t("bv. 39.94", "e.g. 39.94"), false),
                new InputForm.Field(Lang.t("PRIJS PER LITER (€)", "PRICE PER LITRE (€)"), pr, Lang.t("bv. 2.089", "e.g. 2.089"), false),
                new InputForm.Field(Lang.t("KM-STAND TELLER (MAG LEEG)", "ODOMETER (OPTIONAL)"), "",
                        store.odometer() > 0 ? String.format(java.util.Locale.US, Lang.t("nu ongeveer %d, maakt de verbruiksmeting exacter", "now about %d, makes the fuel measurement exact"), store.odometer())
                                : Lang.t("maakt de verbruiksmeting exacter", "makes the fuel measurement exact"), false)};
        float t = store.tankLiters();
        String sub = t >= 0 ? String.format(java.util.Locale.US, Lang.t("TANK NU ~%.0f VAN 57 L", "TANK NOW ~%.0f OF 57 L"), t) : "";
        InputForm.show(this, Lang.t("TANKEN", "REFUEL"), sub, f, Lang.t("TANK IS NU VOL (57 L)", "TANK IS NOW FULL (57 L)"), false, ".",
                (v, full) -> {
                    float l = parse(v[0]), p = parse(v[1]);
                    int odo = Math.round(parse(v[2]));
                    if (!full && l <= 0) return Lang.t("VUL LITERS IN, OF ZET 'VOL' AAN", "ENTER LITRES, OR SWITCH 'FULL' ON");
                    // vol zonder liters mag alleen als startpunt; na een gereden tank zijn de liters nodig voor de meting
                    if (full && l <= 0 && store.hadFull() && store.kmSinceFull() >= 50f)
                        return Lang.t("VUL DE LITERS IN: NODIG VOOR DE VERBRUIKSMETING", "ENTER THE LITRES: NEEDED FOR THE FUEL MEASUREMENT");
                    if (l > 80) return Lang.t("MEER DAN 80 LITER? CONTROLEER DE INVOER", "MORE THAN 80 LITRES? CHECK THE INPUT");
                    if (!v[2].trim().isEmpty() && (odo < 1000 || odo > 2_000_000)) return Lang.t("KM-STAND KLOPT NIET", "ODOMETER LOOKS WRONG");
                    int known = store.odometer();
                    if (odo > 0 && known > 0 && Math.abs(odo - known) > 5000)
                        CarLogger.note("tanken: km-stand " + odo + " wijkt veel af van de schatting " + known);
                    store.fill(Math.max(0f, l), p, full, v[2].trim().isEmpty() ? -1 : odo);
                    CarLogger.note(String.format(java.util.Locale.US, "tanken: %.2f l, %.3f EUR/l, vol=%b, km-stand %s", l, p, full, v[2].trim().isEmpty() ? "-" : String.valueOf(odo)));
                    toast(full ? Lang.t("Tank vol opgeslagen", "Full tank saved") : Lang.t("Tankbeurt opgeslagen", "Refuel saved"));
                    refresh();
                    return null;
                });
    }

    private static float parse(String s) {
        try { return Float.parseFloat(s.trim().replace(',', '.')); }
        catch (Exception e) { return -1f; }
    }

    // ---------- overig ----------

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    private static boolean aaAutoStarted = false;
    private CockpitView cockpit;

    /** Staat de launcher op het scherm? (dan geen zwevend venster nodig) */
    public static volatile boolean visible = false;

    /** Laatst gemaakte MainActivity (voor de afstandsbediening). */
    static MainActivity instance;

    @Override public void onWindowFocusChanged(boolean has) {
        super.onWindowFocusChanged(has);
        if (has) Immersive.apply(getWindow());
    }

    /** Huidig thema (voor vensters buiten de launcher-activity). */
    static Theme currentTheme() { return instance != null ? instance.theme : Theme.LED; }

    /** Intent van de afstandsbediening (of oude extra "menuTab") afhandelen. */
    private void handleMenuExtra(Intent i) {
        if (i == null) return;
        if (i.hasExtra("menuTab")) {
            final int t = i.getIntExtra("menuTab", 0);
            i.removeExtra("menuTab");
            handler.postDelayed(() -> openMenuTab(t), 400);
        }
        if (i.getBooleanExtra("remote", false) && i.hasExtra("cmd")) {
            final String cmd = i.getStringExtra("cmd");
            final Intent copy = new Intent(i);
            i.removeExtra("remote"); i.removeExtra("cmd");
            handler.postDelayed(() -> remote(cmd, copy), 400);
        }
    }

    private void openMenuTab(int t) {
        if (menuDlg != null && menuDlg.isShowing()) menuDlg.dismiss();
        showMenu();
        menuView.setTab(Math.max(0, Math.min(4, t)));
    }

    /** Commando's van Remote die de launcher zelf uitvoert. */
    void remote(String cmd, Intent in) {
        switch (cmd) {
            case "menu": openMenuTab(in.getIntExtra("tab", 0)); break;
            case "tone": SpeakerTest.start(this, in.getStringExtra("side")); break;
            case "close": if (menuDlg != null) menuDlg.dismiss(); break;
            case "open": {
                String w = String.valueOf(in.getStringExtra("what"));
                if (menuDlg != null && menuDlg.isShowing() && !w.equals("maintenance") && !w.equals("highscores") && !w.equals("locations")) menuDlg.dismiss();
                switch (w) {
                    case "triplog": startActivity(new Intent(this, TripLogActivity.class)); break;
                    case "debug": startActivity(new Intent(this, DebugActivity.class)); break;
                    case "music": startActivity(new Intent(this, MusicActivity.class)); break;
                    case "video": startActivity(new Intent(this, VideoActivity.class)); break;
                    case "fuel": showFuelDialog(); break;
                    case "maintenance": Dialogs.maintenance(this, store, () -> { if (menuView != null) menuView.invalidate(); }); break;
                    case "highscores": Dialogs.highscores(this, theme); break;
                    case "locations": Dialogs.locationList(this, null); break;
                    default: break; // home: alleen launcher naar voren
                }
                break;
            }
            case "key": case "longkey": {
                String n = String.valueOf(in.getStringExtra("name"));
                int[] ids = {R.id.btn_aa, R.id.btn_music, R.id.btn_radio, R.id.btn_video, R.id.btn_trips, R.id.btn_apps, R.id.btn_menu};
                String[] names = {"aa", "music", "radio", "video", "trips", "apps", "menu"};
                for (int k = 0; k < names.length; k++) if (names[k].equals(n)) {
                    View v = findViewById(ids[k]);
                    if (cmd.equals("key")) v.performClick(); else v.performLongClick();
                }
                break;
            }
            case "theme": {
                Theme t = Theme.byId(String.valueOf(in.getStringExtra("id")));
                getSharedPreferences("optimus", MODE_PRIVATE).edit().putString("theme", t.id).apply();
                applyTheme(t);
                if (menuView != null) menuView.setTheme(t);
                break;
            }
            case "lang": Lang.set(this, "en".equals(in.getStringExtra("value"))); languageChanged(); break;
            default: CarLogger.note("remote: onbekend commando " + cmd);
        }
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleMenuExtra(intent);
        // terug na het opstartfilmpje of de HOME-knop: één sweep
        if (scanner != null) scanner.sweepOnce();
    }

    @Override protected void onResume() {
        super.onResume();
        visible = true;
        handler.removeCallbacks(tick);
        handler.post(tick);
    }

    @Override protected void onPause() {
        super.onPause();
        visible = false;
        handler.removeCallbacks(tick);
    }

    @Override public void onBackPressed() {
        // Home-scherm: terug-knop doet niets.
    }
}
