package de.coretastic.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.*;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;
import org.json.JSONArray;
import org.json.JSONObject;

public final class MainActivity extends Activity implements Link.Listener, Flasher.Listener {
    static final int BG = 0xFF10181D, CARD = 0xFF1B272E, INK = 0xFFF0F4F6, MUT = 0xFFA3B2BB, CMC = 0xFF4FC3B5, CMT = 0xFFFFB35C;

    static final class Row { Proto.Msg m; long time; int rssi; float snr; int size; int heard = 1; String sent; }

    private Link link;
    private EditText edit; private Button netBtn, sendBtn; private TextView left; private LinearLayout compose; private int outNet = Proto.MC, rid = 0; private long nodeId = -1; private int hw = 43;
    private final HashMap<Integer, Row> waiting = new HashMap<Integer, Row>(); private SharedPreferences prefs;
    private TextView state; private Button btn; private Flasher flasher; private ScrollView flash; private TextView flashMsg; private ProgressBar flashBar; private Button flashBtn;
    private Button[] tabs = new Button[4]; private int tab = 0;
    private ListView list; private ScrollView radio; private TextView empty; private LinearLayout stats; private Button[] modes = new Button[3]; private Button offBtn; private String conn = "";
    private final ArrayList<Row> msgs = new ArrayList<Row>(), all = new ArrayList<Row>();
    private final HashMap<String, Row> byKey = new HashMap<String, Row>();
    private final HashMap<String, String> names = new HashMap<String, String>();
    private final LinkedHashSet<Integer> seen = new LinkedHashSet<Integer>();
    private final BaseAdapter ad = new Rows();
    private final SimpleDateFormat clock = new SimpleDateFormat("HH:mm:ss", Locale.GERMANY);

    int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }
    TextView tv(String s, float sp, int col, boolean bold) {
        TextView t = new TextView(this); t.setText(s); t.setTextSize(sp); t.setTextColor(col);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD); return t;
    }
    GradientDrawable box(int col, int r) { GradientDrawable g = new GradientDrawable(); g.setColor(col); g.setCornerRadius(dp(r)); return g; }
    Button button(String s) {
        Button b = new Button(this); b.setText(s); b.setAllCaps(false); b.setTextSize(15); b.setTextColor(INK);
        b.setBackground(box(CARD, 10)); b.setStateListAnimator(null); b.setMinHeight(dp(48)); b.setMinimumHeight(dp(48)); b.setPadding(dp(8), 0, dp(8), 0); return b;
    }
    void mark(Button b, boolean on) { b.setBackground(box(on ? CMC : CARD, 10)); b.setTextColor(on ? BG : INK); b.setSelected(on); }

    @Override protected void onCreate(Bundle s) {
        super.onCreate(s);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        prefs = getSharedPreferences("coretastic", MODE_PRIVATE);
        link = new Link(getApplicationContext(), this); flasher = new Flasher(getApplicationContext(), this);
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setBackgroundColor(BG); root.setFitsSystemWindows(true);

        LinearLayout head = new LinearLayout(this); head.setGravity(Gravity.CENTER_VERTICAL); head.setPadding(dp(16), dp(12), dp(16), dp(8));
        LinearLayout tt = new LinearLayout(this); tt.setOrientation(LinearLayout.VERTICAL);
        tt.addView(tv("Coretastic", 22, INK, true));
        state = tv("Nicht verbunden", 14, MUT, false); tt.addView(state);
        head.addView(tt, new LinearLayout.LayoutParams(0, -2, 1));
        btn = button("Verbinden"); head.addView(btn, new LinearLayout.LayoutParams(dp(120), dp(48)));
        btn.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { if (link.active()) link.stop(); else begin(); } });
        root.addView(head);

        LinearLayout tb = new LinearLayout(this); tb.setPadding(dp(12), dp(4), dp(12), dp(8));
        String[] tn = {"Nachrichten", "Pakete", "Funk", "Flashen"};
        for (int i = 0; i < 4; i++) {
            final int k = i; tabs[i] = button(tn[i]); tabs[i].setTextSize(13); tabs[i].setSingleLine(true); tabs[i].setPadding(dp(2), 0, dp(2), 0);
            tabs[i].setOnClickListener(new View.OnClickListener() { public void onClick(View v) { show(k); } });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(48), i == 0 ? 1.25f : 1); lp.setMargins(dp(3), 0, dp(3), 0); tb.addView(tabs[i], lp);
        }
        root.addView(tb);

        FrameLayout body = new FrameLayout(this);
        list = new ListView(this); list.setDivider(null); list.setSelector(android.R.color.transparent); list.setAdapter(ad); list.setPadding(dp(16), 0, dp(16), dp(16)); list.setClipToPadding(false);
        LinearLayout page = new LinearLayout(this); page.setOrientation(LinearLayout.VERTICAL); body.addView(page, new FrameLayout.LayoutParams(-1, -1));
        FrameLayout lf = new FrameLayout(this); page.addView(lf, new LinearLayout.LayoutParams(-1, 0, 1)); lf.addView(list);
        empty = tv("", 16, MUT, false); empty.setGravity(Gravity.CENTER); empty.setPadding(dp(32), 0, dp(32), 0); lf.addView(empty, new FrameLayout.LayoutParams(-1, -1));
        compose = new LinearLayout(this); compose.setOrientation(LinearLayout.VERTICAL); compose.setPadding(dp(16), dp(8), dp(16), dp(10)); compose.setBackgroundColor(CARD);
        LinearLayout c1 = new LinearLayout(this); c1.setGravity(Gravity.CENTER_VERTICAL);
        netBtn = button(""); netBtn.setTextSize(14); netBtn.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { outNet ^= 1; edited(); } });
        c1.addView(netBtn, new LinearLayout.LayoutParams(dp(150), dp(48)));
        left = tv("", 13, MUT, false); left.setGravity(Gravity.END); c1.addView(left, new LinearLayout.LayoutParams(0, -2, 1)); compose.addView(c1);
        LinearLayout c2 = new LinearLayout(this); c2.setGravity(Gravity.CENTER_VERTICAL);
        edit = new EditText(this); edit.setTextColor(INK); edit.setHintTextColor(MUT); edit.setTextSize(16); edit.setMaxLines(4); edit.setMinHeight(dp(48));
        edit.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        edit.addTextChangedListener(new android.text.TextWatcher() { public void beforeTextChanged(CharSequence a, int b, int c, int d) { } public void onTextChanged(CharSequence a, int b, int c, int d) { } public void afterTextChanged(android.text.Editable e) { edited(); } });
        c2.addView(edit, new LinearLayout.LayoutParams(0, -2, 1)); sendBtn = button("Senden"); sendBtn.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { submit(); } });
        c2.addView(sendBtn, new LinearLayout.LayoutParams(dp(96), dp(48))); compose.addView(c2); page.addView(compose);
        radio = new ScrollView(this); LinearLayout rl = new LinearLayout(this); rl.setOrientation(LinearLayout.VERTICAL); rl.setPadding(dp(16), dp(4), dp(16), dp(24));
        rl.addView(tv("Betriebsart", 16, INK, true));
        LinearLayout ml = new LinearLayout(this); ml.setPadding(0, dp(8), 0, dp(12));
        String[] mn = {"Beide", "MeshCore", "Meshtastic"}; final String[] mc = {"mode both", "mode mc", "mode mt"};
        for (int i = 0; i < 3; i++) {
            final int k = i; modes[i] = button(mn[i]); modes[i].setTextSize(14);
            modes[i].setOnClickListener(new View.OnClickListener() { public void onClick(View v) { link.send(mc[k]); link.send("status"); } });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(48), 1); lp.setMargins(i == 0 ? 0 : dp(6), 0, 0, 0); ml.addView(modes[i], lp);
        }
        rl.addView(ml);
        stats = new LinearLayout(this); stats.setOrientation(LinearLayout.VERTICAL); rl.addView(stats);
        Button z = button("Zähler auf null"); z.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { link.send("reset"); link.send("status"); } });
        LinearLayout.LayoutParams zp = new LinearLayout.LayoutParams(-1, dp(48)); zp.topMargin = dp(12); rl.addView(z, zp);
        Button nb = button("Meinen Namen ändern"); nb.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { askName(false); } });
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(-1, dp(48)); np.topMargin = dp(8); rl.addView(nb, np);
        offBtn = button("Heltec ausschalten"); offBtn.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            ask("Heltec ausschalten?", "Er hört und sendet dann nichts mehr. Die gemerkten Pakete auf dem Heltec gehen verloren.\n\nEinschalten geht nur am Gerät: " + KEY, new String[]{"Ausschalten"}, new Flasher.Answer() { public void pick(int i) { if (i == 0) link.send("off"); } }); } });
        LinearLayout.LayoutParams op = new LinearLayout.LayoutParams(-1, dp(48)); op.topMargin = dp(8); rl.addView(offBtn, op);
        TextView hint = tv("Coretastic hält die in der EU erlaubten 10 % Sendezeit für beide Netze zusammen ein.", 14, MUT, false); hint.setPadding(0, dp(16), 0, 0); rl.addView(hint);
        TextView ind = tv("Unabhängiges Projekt, nicht mit Meshtastic oder MeshCore verbunden.", 14, MUT, false); ind.setPadding(0, dp(8), 0, 0); rl.addView(ind);
        radio.addView(rl); body.addView(radio);
        flash = new ScrollView(this); LinearLayout fl = new LinearLayout(this); fl.setOrientation(LinearLayout.VERTICAL); fl.setPadding(dp(16), dp(4), dp(16), dp(24));
        fl.addView(tv("Firmware aufspielen", 18, INK, true));
        TextView ft = tv("1. Heltec V3 oder V4 per USB-Datenkabel an dieses Handy anschließen.\n2. Auf „Aufspielen“ tippen und den USB-Zugriff erlauben.\n3. Kabel bis zum Schluss stecken lassen.", 16, INK, false); ft.setLineSpacing(dp(4), 1); ft.setPadding(0, dp(10), 0, dp(12)); fl.addView(ft);
        fl.addView(tv("Ersetzt Meshtastic oder MeshCore samt Schlüsseln und Einstellungen. Ist schon Coretastic drauf, bleiben PIN, Kopplung und Einstellungen erhalten. Die App bietet vorher eine Sicherung an.", 15, CMT, false));
        flashBtn = button("Aufspielen"); mark(flashBtn, true); flashBtn.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { if (link.active()) link.stop(); flasher.start(null); } });
        LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(-1, dp(52)); fp.topMargin = dp(16); fl.addView(flashBtn, fp);
        flashBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal); flashBar.setVisibility(View.INVISIBLE); fl.addView(flashBar, new LinearLayout.LayoutParams(-1, dp(28)));
        flashMsg = tv("", 16, INK, false); flashMsg.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE); fl.addView(flashMsg);
        Button back = button("Sicherung zurückspielen"); back.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            open(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/octet-stream"), 2); } });
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, dp(48)); bp.topMargin = dp(20); fl.addView(back, bp);
        Button t1 = button("Heltec T114"); t1.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            ask("Heltec T114", "1. T114 per USB anschließen.\n2. Taste RST zweimal schnell drücken. Das Handy meldet dann einen USB-Speicher.\n3. Auf „Laufwerk wählen“ tippen und das Laufwerk HT-n5262 freigeben.\n\nNicht jedes Handy kann solche Laufwerke öffnen. Dann den Web-Flasher am PC verwenden.", new String[]{"Laufwerk wählen"}, new Flasher.Answer() { public void pick(int i) { if (i == 0) open(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), 3); } }); } });
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-1, dp(48)); tp.topMargin = dp(8); fl.addView(t1, tp);
        flash.addView(fl); body.addView(flash);
        root.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
        noStats(); edited(); show(0);
    }

    @Override protected void onDestroy() { link.stop(); super.onDestroy(); }

    void begin() {
        ArrayList<String> need = new ArrayList<String>();
        String[] p = Build.VERSION.SDK_INT >= 31
            ? new String[]{"android.permission.BLUETOOTH_SCAN", "android.permission.BLUETOOTH_CONNECT"}
            : new String[]{"android.permission.ACCESS_COARSE_LOCATION", "android.permission.ACCESS_FINE_LOCATION"};
        for (String x : p) if (checkSelfPermission(x) != PackageManager.PERMISSION_GRANTED) need.add(x);
        if (need.isEmpty()) go(); else requestPermissions(need.toArray(new String[0]), 1);
    }
    void go() { try { link.start(); } catch (SecurityException e) { onState("Bitte die Bluetooth-Berechtigung erlauben", false); } }
    @Override public void onRequestPermissionsResult(int r, String[] p, int[] g) {
        for (int x : g) if (x != PackageManager.PERMISSION_GRANTED) { onState(Build.VERSION.SDK_INT >= 31 ? "Bitte „Geräte in der Nähe“ erlauben. Sonst kann die App den Heltec nicht finden." : "Bitte den Standort erlauben. Diese Android-Version verlangt ihn für die Bluetooth-Suche.", false); return; }
        if (g.length > 0) go();
    }

    void show(int k) {
        tab = k; for (int i = 0; i < 4; i++) mark(tabs[i], i == k);
        radio.setVisibility(k == 2 ? View.VISIBLE : View.GONE); flash.setVisibility(k == 3 ? View.VISIBLE : View.GONE); page().setVisibility(k > 1 ? View.GONE : View.VISIBLE); compose.setVisibility(k == 0 ? View.VISIBLE : View.GONE); refresh();
    }
    View page() { return (View) compose.getParent(); }
    void open(Intent i, int code) { try { startActivityForResult(i, code); } catch (ActivityNotFoundException e) { onFlash("Dieses Handy hat keine passende Dateiauswahl.", -1, false, false); } }
    @Override protected void onActivityResult(int code, int res, Intent d) {
        if (res != RESULT_OK || d == null || d.getData() == null) return;
        if (code == 2) { if (link.active()) link.stop(); flasher.start(d.getData()); } else if (code == 3) flasher.t114(d.getData());
    }
    @Override public void ask(String title, String text, String[] b, final Flasher.Answer a) {
        if (isFinishing()) { a.pick(-1); return; }
        final boolean[] done = {false};
        AlertDialog.Builder q = new AlertDialog.Builder(this).setTitle(title).setMessage(text).setPositiveButton(b[0], new DialogInterface.OnClickListener() { public void onClick(DialogInterface x, int w) { done[0] = true; a.pick(0); } })
            .setNegativeButton("Abbrechen", null).setOnDismissListener(new DialogInterface.OnDismissListener() { public void onDismiss(DialogInterface x) { if (!done[0]) { done[0] = true; a.pick(-1); } } });
        if (b.length > 1) q.setNeutralButton(b[1], new DialogInterface.OnClickListener() { public void onClick(DialogInterface x, int w) { done[0] = true; a.pick(1); } });
        q.show();
    }

    // ---------- Schreiben ----------
    String myName() { return prefs.getString("name", ""); }
    void askName(final boolean thenSend) {
        final EditText e = new EditText(this); e.setText(myName()); e.setHint("z. B. Rufname"); e.setSingleLine(true); e.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(20)});
        FrameLayout f = new FrameLayout(this); f.setPadding(dp(20), 0, dp(20), 0); f.addView(e);
        new AlertDialog.Builder(this).setTitle("Dein Name im Funk").setMessage("Er steht öffentlich an jeder Nachricht. Alle in Reichweite können ihn lesen.").setView(f).setNegativeButton("Abbrechen", null)
            .setPositiveButton("Speichern", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) {
                String n = e.getText().toString().replace(":", "").trim(); if (n.isEmpty()) return;
                prefs.edit().putString("name", n).remove("intro").apply(); edited(); if (thenSend) submit();
            } }).show();
    }
    int room() { String t = edit.getText().toString().trim(); return outNet == Proto.MC ? Proto.MAX_MC - Proto.utf(myName() + ": " + t).length : Proto.MAX_MT - Proto.utf(t).length; }
    void edited() {
        netBtn.setText(outNet == Proto.MC ? "MeshCore ⇄" : "Meshtastic ⇄"); netBtn.setTextColor(outNet == Proto.MC ? CMC : CMT); netBtn.setContentDescription("Senden über " + (outNet == Proto.MC ? "MeshCore" : "Meshtastic") + ", tippen zum Wechseln"); netBtn.setBackground(box(BG, 10));
        int n = room(); boolean text = edit.getText().toString().trim().length() > 0, con = link.ready(), can = con && nodeId >= 0;
        left.setText(n < 0 ? -n + " Zeichen zu lang" : text ? "noch " + n : "Öffentlicher Kanal"); left.setTextColor(n < 0 ? CMT : MUT);
        edit.setHint(!con ? "Erst mit dem Heltec verbinden" : can ? "Nachricht an alle" : "Heltec braucht die neue Firmware"); edit.setEnabled(can);
        boolean on = can && text && n >= 0; sendBtn.setEnabled(on); sendBtn.setAlpha(on ? 1 : .5f); mark(sendBtn, on);
    }
    void submit() {
        String t = edit.getText().toString().trim(); if (t.isEmpty() || nodeId < 0 || !link.ready()) return;
        if (myName().isEmpty()) { askName(true); return; }
        if (room() < 0) return;
        byte[] p; long now = System.currentTimeMillis();
        if (outNet == Proto.MC) p = Proto.mcText(myName(), t, now / 1000);
        else {
            if (now - prefs.getLong("intro", 0) > 3 * 3600000L || prefs.getLong("introId", -1) != nodeId) {   // Name bekannt machen
                transmit(Proto.MT, Proto.mtUser(nodeId, pid(), myName(), hw), null); prefs.edit().putLong("intro", now).putLong("introId", nodeId).apply();
            }
            p = Proto.mtText(nodeId, pid(), t);
        }
        Row r = new Row(); r.m = Proto.parse(outNet, p); r.time = now; r.heard = 0; r.sent = "wird gesendet …";
        names.put(Proto.MT + String.format("!%08x", nodeId), myName());
        byKey.put(r.m.key, r); insert(msgs, r); transmit(outNet, p, r); edit.setText(""); refresh(); list.setSelection(0);
    }
    static long pid() { return new java.security.SecureRandom().nextInt() & 0xFFFFFFFFL | 1; }
    void transmit(int net, byte[] p, Row r) {
        rid = rid % 255 + 1; if (r != null) waiting.put(rid, r);
        byte[] b = new byte[3 + p.length]; b[0] = 'T'; b[1] = (byte) net; b[2] = (byte) rid; System.arraycopy(p, 0, b, 3, p.length); link.send(b);
    }
    void result(int id, int code) {
        Row r = waiting.remove(id); if (r == null) return;
        String[] t = {"gesendet", "nicht gesendet: Kanal dauernd belegt", "nicht gesendet: Sendezeit für diese Stunde verbraucht", "nicht gesendet: Funkfehler", "nicht gesendet: zu viele Nachrichten auf einmal", "nicht gesendet: Frequenz nicht erlaubt"};
        r.sent = code < t.length ? t[code] : "nicht gesendet"; refresh();
    }

    void refresh() {
        ad.notifyDataSetChanged();
        boolean e = tab < 2 && cur().isEmpty();
        empty.setVisibility(e ? View.VISIBLE : View.GONE);
        empty.setText(!link.active() ? "Heltec einschalten und auf „Verbinden“ tippen." : tab == 0 ? "Noch keine öffentliche Nachricht gehört." : "Noch kein Paket gehört.");
    }
    @Override public void onFlash(String t, int p, boolean run, boolean ok) {
        flashMsg.setText(t); flashMsg.setTextColor(run ? INK : ok ? CMC : CMT); flashBtn.setEnabled(!run); flashBtn.setAlpha(run ? .5f : 1);
        flashBar.setVisibility(run || ok ? View.VISIBLE : View.INVISIBLE); flashBar.setIndeterminate(run && p < 0); if (p >= 0) flashBar.setProgress(p);
    }
    ArrayList<Row> cur() { return tab == 0 ? msgs : all; }

    static final String KEY = "Taste PRG oder USER kurz drücken.";
    @Override public void onState(String s, boolean c) { conn = s; state.setText(s); state.setTextColor(c ? CMC : MUT); btn.setText(link.active() ? "Trennen" : "Verbinden"); if (!c) { noStats(); nodeId = -1; for (Row r : waiting.values()) r.sent = "unklar, Verbindung getrennt"; waiting.clear(); } edited(); refresh(); }

    @Override public void onFrame(byte[] f) {
        if (f[0] == 'S') { try { status(new JSONObject(new String(f, 1, f.length - 1, StandardCharsets.UTF_8))); } catch (Exception ignored) { } return; }
        if (f[0] == 'R' && f.length >= 3) { result(f[1] & 255, f[2] & 255); return; }
        if (f[0] == 'O') { link.stop(); onState("Heltec ist aus. Einschalten: " + KEY, false); return; }
        if (f[0] != 'P' || f.length < 13) return;
        int uid = (f[8] & 255) << 24 | (f[9] & 255) << 16 | (f[10] & 255) << 8 | (f[11] & 255);
        if (!seen.add(uid)) return;                       // schon ueber den Verlauf bekommen
        if (seen.size() > 2000) { Iterator<Integer> it = seen.iterator(); it.next(); it.remove(); }
        add(f[1] == 0 ? Proto.MC : Proto.MT, Arrays.copyOfRange(f, 12, f.length), f[2], f[3] / 4f, System.currentTimeMillis() - Proto.le32(f, 4));
        refresh();
    }

    void add(int net, byte[] raw, int rssi, float snr, long time) {
        Row r = new Row(); r.m = Proto.parse(net, raw); r.rssi = rssi; r.snr = snr; r.size = raw.length; r.time = time;
        if (r.m.name != null && r.m.from != null) names.put(net + r.m.from, r.m.name);
        Row old = byKey.get(r.m.key);
        if (old != null) { old.heard++; if (rssi > old.rssi || old.rssi == 0) { old.rssi = rssi; old.snr = snr; } return; }
        byKey.put(r.m.key, r); insert(all, r); if (r.m.text != null) insert(msgs, r);
        if (all.size() > 500) { Row x = all.remove(all.size() - 1); if (x.m.text == null) byKey.remove(x.m.key); }
        if (msgs.size() > 500) { Row x = msgs.remove(msgs.size() - 1); byKey.remove(x.m.key); }
    }
    static void insert(ArrayList<Row> l, Row r) { int i = 0; while (i < l.size() && l.get(i).time > r.time) i++; l.add(i, r); }

    void noStats() { stats.removeAllViews(); stats.addView(tv("Messwerte erscheinen, sobald der Heltec verbunden ist.", 15, MUT, false)); for (Button b : modes) { mark(b, false); b.setEnabled(false); b.setAlpha(.5f); } offBtn.setVisibility(View.GONE); }

    void status(JSONObject j) throws Exception {
        int mode = j.getInt("mode"); int[] mv = {3, 1, 2};
        for (int i = 0; i < 3; i++) { modes[i].setEnabled(true); modes[i].setAlpha(1); mark(modes[i], mv[i] == mode); }
        hw = j.optInt("hw", 43); long id = j.optLong("id", -1); if (id != nodeId) { nodeId = id; edited(); }
        stats.removeAllViews();
        int proto = j.optInt("proto", 0); offBtn.setVisibility(proto >= 1 ? View.VISIBLE : View.GONE);
        String old = Proto.versions(proto); if (old != null) stats.addView(tv(old, 16, CMT, true));
        int pct = j.optInt("pct", -1); boolean usb = j.optInt("usb", -1) == 1;
        state.setText(conn + (pct < 0 ? "" : " · Akku " + pct + " %"));
        int rad = j.getInt("radio");
        if (rad != 1) stats.addView(tv(rad == 0 ? "Funkchip startet …" : "Funkchip meldet Fehler " + rad, 16, CMT, true));
        LinearLayout g = card(0xFFB7C4CB, "Wechsel");
        line(g, "Beide Netze geprüft in", String.format(Locale.GERMANY, "%.0f ms", j.getDouble("cyc")));
        long up = j.getLong("up"); line(g, "Heltec läuft seit", up / 3600 + " h " + (up / 60 % 60) + " min");
        line(g, "Funkfehler", "" + j.getLong("err"));
        if (j.has("v")) line(g, "Firmware", j.getString("v"));
        if (j.has("pct")) line(g, "Akku", pct < 0 ? "nicht gefunden" : String.format(Locale.GERMANY, "%d %% (%.2f V)%s", pct, j.optInt("bat") / 1000.0, usb ? ", am USB" : ""));
        if (j.has("sent")) { line(g, "Gesendet", "" + j.getLong("sent")); line(g, "Sendezeit in 60 min", String.format(Locale.GERMANY, "%.1f von 360 s", j.getLong("air") / 1000.0)); }
        JSONArray n = j.getJSONArray("n");
        for (int i = 0; i < 2; i++) {
            JSONObject o = n.getJSONObject(i); LinearLayout c = card(i == 0 ? CMC : CMT, i == 0 ? "MeshCore" : "Meshtastic");
            line(c, "Pakete empfangen", "" + o.getLong("ok")); line(c, "Beschädigt", "" + o.getLong("crc"));
            line(c, "Signal erkannt", "" + o.getLong("det")); line(c, "Fehlalarme", "" + o.getLong("fa"));
            line(c, "Frequenz", String.format(Locale.GERMANY, "%.3f MHz", o.getDouble("f") > 10000 ? o.getDouble("f") / 1000 : o.getDouble("f")));
            line(c, "Bandbreite / Spreizfaktor", String.format(Locale.GERMANY, "%.1f kHz / %d", j.has("id") ? o.getDouble("bw") / 10 : o.getDouble("bw"), o.getInt("sf")));
        }
    }
    LinearLayout card(int col, String title) {
        LinearLayout c = new LinearLayout(this); c.setOrientation(LinearLayout.VERTICAL); c.setBackground(box(CARD, 12)); c.setPadding(dp(14), dp(12), dp(14), dp(12));
        c.addView(tv(title, 16, col, true)); LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2); p.topMargin = dp(10); stats.addView(c, p); return c;
    }
    void line(LinearLayout c, String a, String b) {
        LinearLayout r = new LinearLayout(this); r.setPadding(0, dp(6), 0, 0); r.addView(tv(a, 15, MUT, false), new LinearLayout.LayoutParams(0, -2, 1)); r.addView(tv(b, 15, INK, false)); c.addView(r);
    }

    final class Rows extends BaseAdapter {
        public int getCount() { return cur().size(); } public Object getItem(int i) { return cur().get(i); } public long getItemId(int i) { return i; }
        @Override public boolean isEnabled(int i) { return false; }
        public View getView(int i, View v, ViewGroup g) {
            Row r = cur().get(i); boolean mc = r.m.net == Proto.MC;
            LinearLayout o = new LinearLayout(MainActivity.this); o.setPadding(0, dp(4), 0, dp(4));
            LinearLayout c = new LinearLayout(MainActivity.this); c.setOrientation(LinearLayout.VERTICAL); c.setBackground(box(CARD, 12)); c.setPadding(dp(14), dp(10), dp(14), dp(12)); o.addView(c, new LinearLayout.LayoutParams(-1, -2));
            LinearLayout t = new LinearLayout(MainActivity.this);
            t.addView(tv(mc ? "MeshCore" : "Meshtastic", 13, mc ? CMC : CMT, true), new LinearLayout.LayoutParams(0, -2, 1)); t.addView(tv(clock.format(new Date(r.time)), 13, MUT, false)); c.addView(t);
            String who = r.m.from == null ? null : names.get(r.m.net + r.m.from); if (who == null) who = r.m.from;
            if (r.m.text != null) {
                c.addView(tv(who + "  ·  " + r.m.detail, 14, MUT, false));
                TextView x = tv(r.m.text, 17, INK, false); x.setPadding(0, dp(3), 0, dp(4)); c.addView(x);
            } else c.addView(tv(r.m.kind + (who == null ? "" : "  ·  " + who) + (r.m.detail.length() == 0 ? "" : "  ·  " + r.m.detail), 16, INK, false));
            if (r.sent != null) { c.addView(tv(r.sent + (r.heard > 0 ? "  ·  " + r.heard + "-mal weitergeleitet gehört" : ""), 13, r.sent.startsWith("nicht") || r.sent.startsWith("unklar") ? CMT : CMC, false)); return o; }
            c.addView(tv(r.rssi + " dBm" + (r.m.hops < 0 ? "" : r.m.hops == 0 ? "  ·  direkt" : "  ·  " + r.m.hops + (r.m.hops == 1 ? " Sprung" : " Sprünge")) + (r.heard > 1 ? "  ·  " + r.heard + "-mal gehört" : ""), 13, MUT, false));
            return o;
        }
    }
}
