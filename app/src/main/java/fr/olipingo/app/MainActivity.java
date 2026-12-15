package fr.olipingo.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.provider.Settings;
import android.webkit.CookieManager;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;
import androidx.core.content.FileProvider;
import androidx.webkit.JavaScriptReplyProxy;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/* Olipingo app (code and releases: github.com/damienburglin-cyber/Olipingo-app).
   The Olipingo artifact on claude.ai is the brain (coachs, data); this app shows it full screen, keeps
   the claude.ai sign-in, opens the camera for meal photos, opens other sites (Foulée, WhatsApp) in their
   own app, and updates itself from this repo's releases.

   Updates, done cleanly so the phone does not complain:
   - every release is signed with the same private key (never the public debug key, which Play Protect flags);
   - before installing, the app checks that the downloaded file carries that same signature and a higher
     version, and refuses anything else;
   - the update is opened in Android's own installer screen (one tap to confirm), never installed silently. */
public class MainActivity extends Activity {
    static String VERSION = "0";
    static long VERSION_CODE = 0;
    private static final String HOME = "https://claude.ai/artifact/U6CkAKW5Lu89RqSjpzH8oi";
    private static final String RELEASES = "https://api.github.com/repos/damienburglin-cyber/Olipingo-app/releases/latest";
    private static final String ARTIFACT_ORIGINS = "https://*.frame.claudeusercontent.com";
    private static final int PICK_FILE = 7;
    private static final int DICTATE = 8;
    private JavaScriptReplyProxy dictPending;
    private String dictId;

    private WebView web;
    /* A "paste" asked while the window has no focus (Android only lets the focused app read the clipboard). */
    private JavaScriptReplyProxy pastePending;
    private String pasteId;
    /* A code received in a link (olipingo://open/…?c=BS1…, 0.3.0), until the page takes it ("inbox"). */
    private final ImportCodes.Inbox inbox = new ImportCodes.Inbox();
    private ValueCallback<Uri[]> pendingFiles;
    private Uri pendingPhoto;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private AlertDialog updateDialog;
    private long lastCheck = 0;
    private String pendingApk, pendingVersion;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            VERSION = pi.versionName;
            VERSION_CODE = Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode;
        } catch (Exception ignored) { }
        FrameLayout root = new FrameLayout(this);
        root.setFitsSystemWindows(true);
        web = newWeb();
        root.addView(web);
        setContentView(root);
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.addWebMessageListener(web, "OlipingoApp", Collections.singleton(ARTIFACT_ORIGINS),
                (view, message, origin, isMainFrame, reply) -> ui.post(() -> handle(message.getData(), reply)));
        }
        String deep = deepLink(getIntent());
        keepCode(getIntent());
        if (deep != null) web.loadUrl(deep);
        else if (state != null) web.restoreState(state);
        else web.loadUrl(HOME);
        lastCheck = SystemClock.elapsedRealtime();
        checkUpdate();
    }

    /* olipingo://open/name opens the artifact at #name (a plain name only, as claude.ai passes it on). */
    private static String deepLink(Intent i) {
        if (i == null || !Intent.ACTION_VIEW.equals(i.getAction()) || i.getData() == null) return null;
        Uri u = i.getData();
        if (!"olipingo".equals(u.getScheme())) return null;
        String f = u.getPath() == null ? null : u.getPath().replaceFirst("^/", "");
        return HOME + (f != null && f.matches("[A-Za-z0-9-]{1,40}") ? "#" + f : "");
    }

    /* olipingo://open/seance-bouclette?c=BS1j.… : the code goes to the inbox (never into the page's URL,
       which claude.ai would not pass on anyway). Only a whole FS1/BS1 code is kept. */
    private void keepCode(Intent i) {
        if (i == null || !Intent.ACTION_VIEW.equals(i.getAction()) || i.getData() == null) return;
        Uri u = i.getData();
        if (!"olipingo".equals(u.getScheme())) return;
        try { inbox.put(ImportCodes.fromLink(u.getQueryParameter("c"))); } catch (Exception ignored) { }
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        keepCode(i);
        String deep = deepLink(i);
        if (deep != null) web.loadUrl(deep);
    }

    /* ---------- The page ---------- */

    /* Pages that stay inside the app: claude.ai, its artifact frames, and the sign-in steps. */
    private static boolean inApp(Uri u) {
        String h = u.getHost() == null ? "" : u.getHost().toLowerCase();
        if (!"https".equals(u.getScheme())) return false;
        return h.equals("claude.ai") || h.endsWith(".claude.ai") || h.endsWith(".claudeusercontent.com")
            || h.equals("anthropic.com") || h.endsWith(".anthropic.com")
            || h.equals("accounts.google.com") || h.equals("appleid.apple.com");
    }

    private void openOutside(Uri u) {
        String s = u.getScheme() == null ? "" : u.getScheme().toLowerCase();
        if (!s.equals("https") && !s.equals("mailto") && !s.equals("tel") && !s.equals("whatsapp")) return;
        try { startActivity(new Intent(Intent.ACTION_VIEW, u).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
        catch (Exception e) { Toast.makeText(this, "Aucune appli ne peut ouvrir ce lien", Toast.LENGTH_SHORT).show(); }
    }

    private WebView newWeb() {
        WebView w = new WebView(this);
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        /* A link opened in a new tab (Foulée, WhatsApp…) is caught in onCreateWindow and opened outside. */
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        s.setSupportMultipleWindows(true);
        s.setUserAgentString(s.getUserAgentString() + " OlipingoApp/" + VERSION);
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, true);
        w.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest req) {
                Uri u = req.getUrl();
                if (req.isForMainFrame() && !inApp(u)) { openOutside(u); return true; }
                if (!req.isForMainFrame() && !"https".equals(u.getScheme())) { openOutside(u); return true; }
                return false;
            }
        });
        w.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog, boolean userGesture, Message msg) {
                WebView tmp = new WebView(MainActivity.this);
                tmp.setWebViewClient(new WebViewClient() {
                    @Override
                    public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest req) {
                        Uri u = req.getUrl();
                        if (inApp(u)) view.loadUrl(u.toString()); else openOutside(u);
                        ui.post(v::destroy);
                        return true;
                    }
                });
                ((WebView.WebViewTransport) msg.obj).setWebView(tmp);
                msg.sendToTarget();
                return true;
            }

            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> cb, FileChooserParams params) {
                if (pendingFiles != null) pendingFiles.onReceiveValue(null);
                pendingFiles = cb;
                pendingPhoto = null;
                boolean image = wantsImage(params);
                /* 0.1.5: for anything but images (a .json backup to restore), Android gets "any file". The page's
                   filter ".json,application/json" was passed as is: Android does not read ".json" as a file type,
                   so the backup could not be picked. The page still checks the file it receives. */
                Intent pick = image ? params.createIntent()
                    : new Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
                /* The gallery and, for images, the camera app are offered together. */
                Intent chooser = Intent.createChooser(pick, image ? "Ajouter une photo" : "Choisir un fichier");
                if (image) {
                    try {
                        File dir = new File(getCacheDir(), "photos");
                        dir.mkdirs();
                        File f = new File(dir, "photo-" + System.currentTimeMillis() + ".jpg");
                        pendingPhoto = FileProvider.getUriForFile(MainActivity.this, "fr.olipingo.app.files", f);
                        Intent cam = new Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, pendingPhoto)
                            .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS, new Intent[] { cam });
                    } catch (Exception ignored) { pendingPhoto = null; }
                }
                try { startActivityForResult(chooser, PICK_FILE); }
                catch (Exception e) { pendingFiles = null; return false; }
                return true;
            }
        });
        return w;
    }

    private static boolean wantsImage(WebChromeClient.FileChooserParams p) {
        String[] t = p.getAcceptTypes();
        if (t == null || t.length == 0) return true;
        for (String x : t) if (x == null || x.isEmpty() || x.startsWith("image") || x.equals("*/*")) return true;
        return false;
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == DICTATE && dictPending != null) {
            JavaScriptReplyProxy r = dictPending; String id = dictId;
            dictPending = null; dictId = null;
            try {
                java.util.ArrayList<String> said = res == RESULT_OK && data != null ? data.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS) : null;
                JSONObject o = new JSONObject().put("id", id);
                if (said != null && !said.isEmpty()) o.put("ok", true).put("text", said.get(0));
                else o.put("ok", false).put("error", "cancelled");
                r.postMessage(o.toString());
            } catch (Exception ignored) { }
            return;
        }
        if (req != PICK_FILE || pendingFiles == null) return;
        final ValueCallback<Uri[]> cb = pendingFiles;
        pendingFiles = null;
        /* 0.1.1: the photo picker of recent Android versions may answer with a list (ClipData) and no
           single address; both are read here. Before, a photo chosen in the gallery never reached the page. */
        java.util.ArrayList<Uri> picked = new java.util.ArrayList<>();
        if (res == RESULT_OK && data != null) {
            if (data.getClipData() != null)
                for (int k = 0; k < data.getClipData().getItemCount(); k++) picked.add(data.getClipData().getItemAt(k).getUri());
            else if (data.getData() != null) picked.add(data.getData());
        }
        if (picked.isEmpty() && res == RESULT_OK && pendingPhoto != null && photoTaken()) picked.add(pendingPhoto);
        if (picked.isEmpty()) { cb.onReceiveValue(null); return; }
        /* Gallery photos can be HEIC, which the page cannot read: those are turned into JPEG first. */
        new Thread(() -> {
            Uri[] out = new Uri[picked.size()];
            for (int k = 0; k < out.length; k++) out[k] = asReadableImage(picked.get(k));
            ui.post(() -> cb.onReceiveValue(out));
        }).start();
    }

    private Uri asReadableImage(Uri u) {
        try {
            String type = getContentResolver().getType(u);
            if (type == null || !type.startsWith("image/") || type.equals("image/jpeg") || type.equals("image/png")
                || type.equals("image/webp") || type.equals("image/gif")) return u;
            android.graphics.Bitmap bmp;
            if (Build.VERSION.SDK_INT >= 28) {
                bmp = android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(getContentResolver(), u),
                    (dec, info, src) -> {
                        int w = info.getSize().getWidth(), h = info.getSize().getHeight(), m = Math.max(w, h);
                        if (m > 2048) dec.setTargetSize(w * 2048 / m, h * 2048 / m);
                        dec.setAllocator(android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE);
                    });
            } else {
                try (InputStream in = getContentResolver().openInputStream(u)) { bmp = android.graphics.BitmapFactory.decodeStream(in); }
            }
            if (bmp == null) return u;
            File dir = new File(getCacheDir(), "photos");
            dir.mkdirs();
            File f = new File(dir, "photo-" + System.currentTimeMillis() + ".jpg");
            try (FileOutputStream out = new FileOutputStream(f)) { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, out); }
            return FileProvider.getUriForFile(this, "fr.olipingo.app.files", f);
        } catch (Exception e) { return u; }
    }

    private boolean photoTaken() {
        try (InputStream in = getContentResolver().openInputStream(pendingPhoto)) { return in != null && in.read() != -1; }
        catch (Exception e) { return false; }
    }

    /* ---------- Bridge: only claude.ai artifact pages can call it ----------
       The page posts {"id","cmd",...}; the app answers {"id","ok",...}.
       hello -> {version}; copy {text}; share {text,title}; openUrl {url} (https only);
       save {name, text} -> writes a .json backup to the phone's Downloads (Android 10+), answers {name};
       paste -> {code, kind} (the Foulée code FS1… or, since 0.3.0, the Bouclette code BS1… from the clipboard, or "";
       kind = foulee | bouclette | ""); inbox -> {code, kind} (0.3.0: the code received by olipingo://open/…?c=, given once
       then forgotten, or ""); keyboard -> shows the soft keyboard;
       podo {action: status|start|stop|battery} -> {sensor, activity, notif, running, debut, pas, actives, m, now, pending}
       (m = steps per minute since the start, the last item being the minute in progress; now = phone time);
       walks -> {walks: [{id, debut, fin, m: [steps per minute]}]}; walksAck {ids} forgets the walks the page has saved;
       dictate {prompt} -> {text} (Android's speech recognition screen, in French);
       pas {action: status|on|off} -> {on, sensor, activity, since, last, now, jours: {"AAAA-MM-JJ": {t, h: [24 hourly steps]}}}
       (0.2.5, the day's steps without the pedometer: status reads the counter first, about a second;
       on asks the physical activity permission if needed; off stops the readings and forgets the steps kept). */
    private void handle(String json, JavaScriptReplyProxy r) {
        String id = "";
        try {
            JSONObject in = new JSONObject(json);
            id = in.optString("id");
            JSONObject out = new JSONObject().put("id", id).put("ok", true);
            switch (in.optString("cmd")) {
                case "hello":
                    out.put("app", "olipingo").put("version", VERSION).put("commands", new JSONArray(Arrays.asList("hello", "copy", "share", "openUrl", "save", "paste", "inbox", "keyboard", "podo", "walks", "walksAck", "dictate", "pas")));
                    break;
                case "paste": {
                    /* Only a Foulée or Bouclette session code ever leaves the clipboard; anything else stays private. */
                    if (!hasWindowFocus()) {
                        if (pastePending != null) { try { pastePending.postMessage(new JSONObject().put("id", pasteId).put("ok", false).put("error", "superseded").toString()); } catch (Exception ignored) { } }
                        pastePending = r; pasteId = id;
                        return;
                    }
                    String c = importCode();
                    out.put("code", c).put("kind", ImportCodes.kind(c));
                    break;
                }
                case "inbox": {
                    String c = inbox.take();
                    out.put("code", c).put("kind", ImportCodes.kind(c));
                    break;
                }
                case "podo": {
                    /* The pedometer: status, start (asks the permissions first), stop, battery settings. */
                    String a = in.optString("action");
                    if ("start".equals(a)) {
                        String[] miss = podoMissing();
                        if (miss.length > 0) {
                            if (podoPending != null) { try { podoPending.postMessage(new JSONObject().put("id", podoId).put("ok", false).put("error", "superseded").toString()); } catch (Exception ignored) { } }
                            podoPending = r; podoId = id;
                            requestPermissions(miss, PODO_PERMS);
                            return;
                        }
                        if (!podoSensor()) { out.put("ok", false).put("error", "no_sensor"); podoStatus(out); break; }
                        podoStart();
                        out.put("started", true);
                    } else if ("stop".equals(a)) {
                        startService(new Intent(this, PedometerService.class).setAction(PedometerService.ACTION_STOP));
                    } else if ("battery".equals(a)) {
                        try { startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))); } catch (Exception ignored) { }
                    }
                    podoStatus(out);
                    /* The service records the start or the stop a moment later: answer what was asked. */
                    if (out.optBoolean("started")) { out.put("running", true); if (!out.has("debut")) out.put("debut", System.currentTimeMillis()).put("pas", 0).put("actives", 0); }
                    if ("stop".equals(a)) out.put("running", false);
                    break;
                }
                case "walks": {
                    out.put("walks", PedometerService.pending(this));
                    break;
                }
                case "walksAck": {
                    JSONArray ids = in.optJSONArray("ids");
                    if (ids != null) PedometerService.ack(this, ids);
                    break;
                }
                case "pas": {
                    String a = in.optString("action", "status");
                    if ("off".equals(a)) { DailySteps.turnOff(this); out.put("pas", DailySteps.status(this)); break; }
                    if ("on".equals(a)) {
                        if (!DailySteps.sensor(this)) { out.put("ok", false).put("error", "no_sensor").put("pas", DailySteps.status(this)); break; }
                        DailySteps.prefs(this).edit().putBoolean("on", true).apply();
                        if (!DailySteps.allowed(this)) {
                            if (pasPending != null) { try { pasPending.postMessage(new JSONObject().put("id", pasId).put("ok", false).put("error", "superseded").toString()); } catch (Exception ignored) { } }
                            pasPending = r; pasId = id;
                            requestPermissions(new String[] { "android.permission.ACTIVITY_RECOGNITION" }, PAS_PERMS);
                            return;
                        }
                        DailySteps.turnOn(this);
                    }
                    final String pid = id;
                    DailySteps.readNow(this, () -> {
                        try { r.postMessage(new JSONObject().put("id", pid).put("ok", true).put("pas", DailySteps.status(this)).toString()); } catch (Exception ignored) { }
                    });
                    return;
                }
                case "dictate": {
                    /* Android's own speech recognition screen ("Parlez maintenant"): the recognizer app
                       listens, so Olipingo needs no microphone permission. Answers {text} once done. */
                    Intent sp = new Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                        .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "fr-FR")
                        .putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, in.optString("prompt", "Dis ce que tu as mangé"));
                    if (sp.resolveActivity(getPackageManager()) == null) { out.put("ok", false).put("error", "unavailable"); break; }
                    if (dictPending != null) { try { dictPending.postMessage(new JSONObject().put("id", dictId).put("ok", false).put("error", "superseded").toString()); } catch (Exception ignored) { } }
                    dictPending = r; dictId = id;
                    try { startActivityForResult(sp, DICTATE); }
                    catch (Exception e) { dictPending = null; out.put("ok", false).put("error", "unavailable"); break; }
                    return;
                }
                case "keyboard": {
                    /* The page has focused a text field; Android does not open the keyboard for a focus made by script. */
                    web.requestFocus();
                    android.view.inputmethod.InputMethodManager imm = (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                    if (imm != null) imm.showSoftInput(web, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
                    break;
                }
                case "copy": {
                    ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(ClipData.newPlainText("Olipingo", in.optString("text")));
                    break;
                }
                case "share": {
                    Intent s = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, in.optString("text"));
                    startActivity(Intent.createChooser(s, in.optString("title", "Partager")));
                    break;
                }
                case "openUrl": {
                    Uri u = Uri.parse(in.optString("url"));
                    if (!"https".equals(u.getScheme())) { out.put("ok", false).put("error", "https_only"); break; }
                    openOutside(u);
                    break;
                }
                case "save": {
                    /* Runs off the main thread: a backup can weigh a few megabytes. */
                    final String sid = id, name = safeName(in.optString("name")), text = in.optString("text");
                    new Thread(() -> {
                        JSONObject o = new JSONObject();
                        try {
                            String saved = saveDownload(name, text);
                            o.put("id", sid).put("ok", saved != null);
                            if (saved != null) o.put("name", saved); else o.put("error", "android_too_old");
                        } catch (Exception e) {
                            try { o.put("id", sid).put("ok", false).put("error", "write_failed"); } catch (Exception ignored) { }
                        }
                        ui.post(() -> { try { r.postMessage(o.toString()); } catch (Exception ignored) { } });
                    }).start();
                    return;
                }
                default:
                    out.put("ok", false).put("error", "unknown_command");
            }
            r.postMessage(out.toString());
        } catch (Exception e) {
            try { r.postMessage(new JSONObject().put("id", id).put("ok", false).put("error", "bad_request").toString()); } catch (Exception ignored) { }
        }
    }

    private static String safeName(String n) {
        n = n == null ? "" : n.replaceAll("[^A-Za-z0-9._-]", "-");
        if (!n.endsWith(".json")) n = (n.isEmpty() ? "olipingo-sauvegarde" : n) + ".json";
        return n.length() > 80 ? n.substring(n.length() - 80) : n;
    }

    /* Android 10+: the file goes to Downloads through MediaStore, which needs no storage permission. */
    private String saveDownload(String name, String text) throws Exception {
        if (Build.VERSION.SDK_INT < 29) return null;
        android.content.ContentValues v = new android.content.ContentValues();
        v.put(MediaStore.Downloads.DISPLAY_NAME, name);
        v.put(MediaStore.Downloads.MIME_TYPE, "application/json");
        v.put(MediaStore.Downloads.IS_PENDING, 1);
        Uri u = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
        if (u == null) throw new Exception("insert");
        try (OutputStream out = getContentResolver().openOutputStream(u)) { out.write(text.getBytes("UTF-8")); }
        v.clear();
        v.put(MediaStore.Downloads.IS_PENDING, 0);
        getContentResolver().update(u, v, null, null);
        return name;
    }

    /* ---------- Updates from this repo's releases ---------- */

    static boolean newer(String a, String b) {
        String[] x = a.split("\\."), y = b.split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int p = i < x.length ? num(x[i]) : 0, q = i < y.length ? num(y[i]) : 0;
            if (p != q) return p > q;
        }
        return false;
    }
    private static int num(String s) { try { return Integer.parseInt(s.replaceAll("[^0-9]", "")); } catch (Exception e) { return 0; } }

    private void checkUpdate() {
        new Thread(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(RELEASES).openConnection();
                c.setRequestProperty("Accept", "application/vnd.github+json");
                c.setConnectTimeout(10000);
                c.setReadTimeout(10000);
                if (c.getResponseCode() != 200) return;
                JSONObject rel = new JSONObject(readAll(c.getInputStream()));
                String tag = rel.optString("tag_name").replaceFirst("^v", "");
                if (!newer(tag, VERSION)) return;
                JSONArray assets = rel.optJSONArray("assets");
                String apk = null;
                for (int i = 0; assets != null && i < assets.length(); i++) {
                    JSONObject a = assets.getJSONObject(i);
                    String u = a.optString("browser_download_url");
                    if (a.optString("name").endsWith(".apk") && u.startsWith("https://github.com/damienburglin-cyber/Olipingo-app/releases/download/")) apk = u;
                }
                if (apk == null) return;
                final String url = apk, notes = rel.optString("body");
                ui.post(() -> offerUpdate(tag, url, notes));
            } catch (Exception ignored) { }
        }).start();
    }

    private void offerUpdate(String version, String url, String notes) {
        if (isFinishing() || (updateDialog != null && updateDialog.isShowing())) return;
        updateDialog = new AlertDialog.Builder(this)
            .setTitle("Olipingo " + version + " est disponible")
            .setMessage((notes == null || notes.isEmpty() ? "" : notes + "\n\n") + "Tu as la " + VERSION
                + ". Tes connexions et tes données sont gardées. L'appli se ferme pendant la mise à jour : rouvre-la ensuite.")
            .setPositiveButton("Mettre à jour", (d, w) -> install(version, url))
            .setNegativeButton("Plus tard", null)
            .show();
    }

    private void install(String version, String url) {
        if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
            pendingApk = url; pendingVersion = version;
            Toast.makeText(this, "Autorise Olipingo à installer ses mises à jour, puis reviens", Toast.LENGTH_LONG).show();
            startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName())));
            return;
        }
        Toast.makeText(this, "Téléchargement d'Olipingo " + version + "…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            try {
                File dir = new File(getCacheDir(), "updates");
                dir.mkdirs();
                File f = new File(dir, "olipingo.apk");
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setInstanceFollowRedirects(true);
                try (InputStream in = c.getInputStream(); FileOutputStream out = new FileOutputStream(f)) {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                String problem = checkApk(f);
                if (problem != null) {
                    f.delete();
                    ui.post(() -> Toast.makeText(this, problem, Toast.LENGTH_LONG).show());
                    return;
                }
                commit(f);
            } catch (Exception e) {
                ui.post(() -> Toast.makeText(this, "Téléchargement impossible, réessaie plus tard.", Toast.LENGTH_LONG).show());
            }
        }).start();
    }

    /* Refuses a file that is not Olipingo, not newer, or not signed with the same key as the installed app. */
    @SuppressWarnings("deprecation")
    private String checkApk(File f) {
        PackageManager pm = getPackageManager();
        int flags = Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
        PackageInfo got = pm.getPackageArchiveInfo(f.getPath(), flags);
        if (got == null || !getPackageName().equals(got.packageName)) return "Mise à jour refusée : ce fichier n'est pas Olipingo.";
        long code = Build.VERSION.SDK_INT >= 28 ? got.getLongVersionCode() : got.versionCode;
        if (code <= VERSION_CODE) return "Mise à jour refusée : version pas plus récente.";
        try {
            PackageInfo mine = pm.getPackageInfo(getPackageName(), flags);
            if (!signatures(mine).equals(signatures(got))) return "Mise à jour refusée : signature différente.";
        } catch (Exception e) { return "Mise à jour refusée : signature illisible."; }
        return null;
    }

    @SuppressWarnings("deprecation")
    private static Set<String> signatures(PackageInfo p) {
        Signature[] s;
        if (Build.VERSION.SDK_INT >= 28) s = p.signingInfo == null ? null : p.signingInfo.getApkContentsSigners();
        else s = p.signatures;
        Set<String> out = new HashSet<>();
        if (s != null) for (Signature x : s) out.add(x.toCharsString());
        return out;
    }

    /* 0.1.2: the update is handed to Android's own installer screen, as Echo does. 0.1.0-0.1.1 installed it
       themselves through PackageInstaller without asking, which is what Play Protect watches for in apps
       that download and install other apps; it flagged Olipingo. */
    private void commit(File f) {
        Uri u = FileProvider.getUriForFile(this, "fr.olipingo.app.files", f);
        Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(u, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        ui.post(() -> startActivity(i));
    }

    /* ---------- Pedometer ---------- */
    private static final int PODO_PERMS = 11;
    private JavaScriptReplyProxy podoPending;
    private String podoId;

    private String[] podoMissing() {
        java.util.ArrayList<String> m = new java.util.ArrayList<>();
        if (Build.VERSION.SDK_INT >= 29 && checkSelfPermission("android.permission.ACTIVITY_RECOGNITION") != PackageManager.PERMISSION_GRANTED) m.add("android.permission.ACTIVITY_RECOGNITION");
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) m.add("android.permission.POST_NOTIFICATIONS");
        return m.toArray(new String[0]);
    }

    private boolean podoSensor() {
        android.hardware.SensorManager sm = (android.hardware.SensorManager) getSystemService(SENSOR_SERVICE);
        return sm != null && sm.getDefaultSensor(android.hardware.Sensor.TYPE_STEP_COUNTER) != null;
    }

    private void podoStart() {
        Intent i = new Intent(this, PedometerService.class).setAction(PedometerService.ACTION_START);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
    }

    private void podoStatus(JSONObject out) throws org.json.JSONException {
        JSONObject cur = PedometerService.current(this);
        boolean actOk = Build.VERSION.SDK_INT < 29 || checkSelfPermission("android.permission.ACTIVITY_RECOGNITION") == PackageManager.PERMISSION_GRANTED;
        boolean notOk = Build.VERSION.SDK_INT < 33 || checkSelfPermission("android.permission.POST_NOTIFICATIONS") == PackageManager.PERMISSION_GRANTED;
        out.put("sensor", podoSensor()).put("activity", actOk).put("notif", notOk).put("running", cur != null);
        if (cur != null) {
            out.put("debut", cur.optLong("debut")).put("pas", PedometerService.steps(cur)).put("actives", PedometerService.active(cur));
            /* Live screen (0.2.1): steps minute by minute since the start, the last one being the minute in progress. */
            JSONArray m = cur.optJSONArray("m");
            out.put("m", m != null ? m : new JSONArray()).put("now", System.currentTimeMillis());
        }
        out.put("pending", PedometerService.pending(this).length());
    }

    /* The day's steps (0.2.5): the page asked to turn them on and Android asked the permission. */
    private static final int PAS_PERMS = 12;
    private JavaScriptReplyProxy pasPending;
    private String pasId;

    private void pasAnswer() {
        JavaScriptReplyProxy r = pasPending; String id = pasId;
        pasPending = null; pasId = null;
        if (r == null) return;
        boolean ok = DailySteps.allowed(this);
        if (ok) DailySteps.turnOn(this);
        DailySteps.readNow(this, () -> {
            try {
                JSONObject o = new JSONObject().put("id", id).put("ok", ok).put("pas", DailySteps.status(this));
                if (!ok) o.put("error", "permission");
                r.postMessage(o.toString());
            } catch (Exception ignored) { }
        });
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        super.onRequestPermissionsResult(req, perms, res);
        if (req == PAS_PERMS) { pasAnswer(); return; }
        if (req != PODO_PERMS || podoPending == null) return;
        JavaScriptReplyProxy r = podoPending; String id = podoId;
        podoPending = null; podoId = null;
        try {
            JSONObject out = new JSONObject().put("id", id);
            boolean actOk = Build.VERSION.SDK_INT < 29 || checkSelfPermission("android.permission.ACTIVITY_RECOGNITION") == PackageManager.PERMISSION_GRANTED;
            if (actOk && podoSensor()) { podoStart(); out.put("ok", true); }
            else out.put("ok", false).put("error", actOk ? "no_sensor" : "permission");
            podoStatus(out);
            if (actOk && podoSensor()) { out.put("running", true).put("started", true); if (!out.has("debut")) out.put("debut", System.currentTimeMillis()).put("pas", 0).put("actives", 0); }
            r.postMessage(out.toString());
        } catch (Exception ignored) { }
    }

    /* The Foulée or Bouclette code in the clipboard, or "" (no code, empty clipboard, or reading refused). */
    private String importCode() {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip() || cm.getPrimaryClip() == null || cm.getPrimaryClip().getItemCount() == 0) return "";
            CharSequence t = cm.getPrimaryClip().getItemAt(0).coerceToText(this);
            if (t == null) return "";
            return ImportCodes.find(t);
        } catch (Exception e) { return ""; }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && pastePending != null) {
            JavaScriptReplyProxy r = pastePending; String id = pasteId;
            pastePending = null; pasteId = null;
            ui.postDelayed(() -> {
                try { String c = importCode(); r.postMessage(new JSONObject().put("id", id).put("ok", true).put("code", c).put("kind", ImportCodes.kind(c)).toString()); } catch (Exception ignored) { }
            }, 150);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        web.onResume();
        web.resumeTimers();
        /* The day's steps (0.2.5): a reading each time the app comes back, and the readings planned again. */
        if (DailySteps.on(this)) { DailySteps.schedule(this); DailySteps.readNow(this, null); }
        /* A walk still running but its service gone (the app was closed): restart it, it catches up the steps. */
        if (PedometerService.current(this) != null && podoSensor() && podoMissing().length == 0) {
            try { podoStart(); } catch (Exception ignored) { }
        }
        if (SystemClock.elapsedRealtime() - lastCheck > 10 * 60 * 1000L && (updateDialog == null || !updateDialog.isShowing())) {
            lastCheck = SystemClock.elapsedRealtime();
            checkUpdate();
        }
        if (pendingApk != null && (Build.VERSION.SDK_INT < 26 || getPackageManager().canRequestPackageInstalls())) {
            String u = pendingApk, v = pendingVersion;
            pendingApk = null;
            install(v, u);
        }
    }

    private static String readAll(InputStream in) throws java.io.IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        return out.toString("UTF-8");
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        web.saveState(out);
    }

    @Override
    public void onBackPressed() {
        if (web.canGoBack()) web.goBack(); else super.onBackPressed();
    }

    @Override
    protected void onPause() {
        super.onPause();
        CookieManager.getInstance().flush();
        /* Out of sight, the page sleeps (no timers, no animations): the walk is counted by the service. */
        web.onPause();
        web.pauseTimers();
    }
}
