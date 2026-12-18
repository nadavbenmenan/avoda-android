package io.github.nadavbenmenan.avoda;

import android.Manifest;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Base64;
import androidx.core.content.FileProvider;
import com.getcapacitor.JSObject;
import com.getcapacitor.PermissionState;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.annotation.Permission;
import com.getcapacitor.annotation.PermissionCallback;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.TimeZone;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaScannerConnection;
import android.util.Size;
import java.io.ByteArrayOutputStream;
import org.json.JSONArray;
import java.util.ArrayList;
import com.getcapacitor.JSArray;

/**
 * האפליקציה העצמאית: הנתונים נשמרים בקבצים בטלפון (files/data), ההקלטות ב-files/track (קובץ ליום),
 * והגיבוי ב-files/backup (נכנס לגיבוי האוטומטי של גוגל) ובתיקיית ההורדות. מיקום ברקע: LocationService.
 */
@CapacitorPlugin(name = "Phone", permissions = {
        @Permission(alias = "location", strings = {Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION})})
public class PhonePlugin extends Plugin {

    File dir(String sub) { File d = new File(getContext().getFilesDir(), sub); d.mkdirs(); return d; }

    static String readAll(File f) throws Exception {
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] b = new byte[(int) f.length()]; int n = 0;
            while (n < b.length) { int r = in.read(b, n, b.length - n); if (r < 0) break; n += r; }
            return new String(b, 0, n, StandardCharsets.UTF_8);
        }
    }

    static void writeAtomic(File f, byte[] data) throws Exception {
        File tmp = new File(f.getPath() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) { out.write(data); out.getFD().sync(); }
        if (!tmp.renameTo(f)) { f.delete(); if (!tmp.renameTo(f)) throw new Exception("שמירה נכשלה"); }
    }

    File docFile(String path) throws Exception {
        if (path == null || path.contains("..")) throw new Exception("נתיב לא תקין");
        File f = new File(dir("docs"), path);
        f.getParentFile().mkdirs();
        return f;
    }

    /** פתיחת קישור בדפדפן של הטלפון (ולא בתוך האפליקציה). קישור ההתקנה הוא באותה כתובת כמו האפליקציה, ובלי זה הוא נפתח בפנים ולא יורד. */
    @PluginMethod
    public void openUrl(PluginCall call) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(call.getString("url", ""))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(i);
            call.resolve();
        } catch (Exception e) { call.reject(e.getMessage()); }
    }

    /** עדכון מתוך האפליקציה: מוריד את קובץ ההתקנה ל-cache/update ופותח את מסך ההתקנה של אנדרואיד (אותה חתימה, הנתונים נשמרים).
     *  בפעם הראשונה אנדרואיד מבקש לאשר "התקנת אפליקציות לא מוכרות": פותחים את המסך הזה ומחזירים needPermission. */
    @PluginMethod
    public void installApk(PluginCall call) {
        Context c = getContext();
        String url = call.getString("url", "");
        if (!url.startsWith("https://nadavbenmenan.github.io/")) { call.reject("bad url"); return; }
        if (!c.getPackageManager().canRequestPackageInstalls()) {
            try {
                c.startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + c.getPackageName())).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Exception e) { /* אין מסך כזה: ננסה בכל זאת */ }
            JSObject r = new JSObject(); r.put("needPermission", true); call.resolve(r); return;
        }
        new Thread(() -> {
            try {
                File d = new File(c.getCacheDir(), "update"); d.mkdirs();
                File f = new File(d, "update.apk"), tmp = new File(d, "update.part");
                HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
                h.setConnectTimeout(20000); h.setReadTimeout(60000); h.setUseCaches(false);
                if (h.getResponseCode() != 200) throw new Exception("HTTP " + h.getResponseCode());
                try (InputStream in = h.getInputStream(); OutputStream out = new FileOutputStream(tmp)) {
                    byte[] b = new byte[65536]; int n; while ((n = in.read(b)) > 0) out.write(b, 0, n);
                } finally { h.disconnect(); }
                if (tmp.length() < 1000000) throw new Exception("short file");
                f.delete(); if (!tmp.renameTo(f)) throw new Exception("rename");
                Uri u = FileProvider.getUriForFile(c, c.getPackageName() + ".fileprovider", f);
                c.startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(u, "application/vnd.android.package-archive")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK));
                call.resolve();
            } catch (Exception e) { call.reject(e.getMessage()); }
        }).start();
    }

    @PluginMethod
    public void read(PluginCall call) {
        try {
            File f = new File(dir("data"), call.getString("name", "mirror") + ".json");
            JSObject r = new JSObject(); r.put("text", f.exists() ? readAll(f) : null); call.resolve(r);
        } catch (Exception e) { call.reject(e.getMessage()); }
    }

    @PluginMethod
    public void write(PluginCall call) {
        try {
            writeAtomic(new File(dir("data"), call.getString("name", "mirror") + ".json"), call.getString("text", "").getBytes(StandardCharsets.UTF_8));
            call.resolve();
        } catch (Exception e) { call.reject(e.getMessage()); }
    }

    @PluginMethod
    public void writeFile(PluginCall call) {
        try { writeAtomic(docFile(call.getString("path")), Base64.decode(call.getString("b64", ""), Base64.DEFAULT)); call.resolve(); }
        catch (Exception e) { call.reject(e.getMessage()); }
    }

    @PluginMethod
    public void readFile(PluginCall call) {
        try {
            File f = docFile(call.getString("path"));
            JSObject r = new JSObject();
            if (f.exists()) {
                byte[] b = new byte[(int) f.length()];
                try (FileInputStream in = new FileInputStream(f)) { int n = 0; while (n < b.length) { int x = in.read(b, n, b.length - n); if (x < 0) break; n += x; } }
                r.put("b64", Base64.encodeToString(b, Base64.NO_WRAP));
            } else r.put("b64", null);
            call.resolve(r);
        } catch (Exception e) { call.reject(e.getMessage()); }
    }

    @PluginMethod
    public void deleteFile(PluginCall call) {
        try { docFile(call.getString("path")).delete(); call.resolve(); } catch (Exception e) { call.reject(e.getMessage()); }
    }

    /** פתיחת קובץ שמור (כרטיס טיסה, אישור מלון) באפליקציה המתאימה בטלפון: עותק זמני ב-cache/open עם השם המקורי. */
    @PluginMethod
    public void openFile(PluginCall call) {
        try {
            File src = docFile(call.getString("path"));
            if (!src.exists()) throw new Exception("הקובץ לא נמצא בטלפון");
            String name = call.getString("name", src.getName()).replaceAll("[\\\\/:*?\"<>|]", "_");
            File d = new File(getContext().getCacheDir(), "open"); d.mkdirs();
            File[] old = d.listFiles(); if (old != null) for (File x : old) x.delete();
            File out = new File(d, name);
            try (FileInputStream in = new FileInputStream(src); OutputStream o = new FileOutputStream(out)) {
                byte[] b = new byte[65536]; int n; while ((n = in.read(b)) > 0) o.write(b, 0, n);
            }
            Context c = getContext();
            Uri u = FileProvider.getUriForFile(c, c.getPackageName() + ".fileprovider", out);
            Intent v = new Intent(Intent.ACTION_VIEW).setDataAndType(u, call.getString("mime", "application/octet-stream"))
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(Intent.createChooser(v, name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            call.resolve();
        } catch (Exception e) { call.reject(e.getMessage()); }
    }

    /** שליחת קובץ שמור (קו"ח) בוואטסאפ, במייל וכו': עותק זמני ב-cache/open עם השם המקורי. */
    @PluginMethod
    public void shareFile(PluginCall call) {
        try {
            File src = docFile(call.getString("path"));
            if (!src.exists()) throw new Exception("הקובץ לא נמצא בטלפון");
            String name = call.getString("name", src.getName()).replaceAll("[\\\\/:*?\"<>|]", "_");
            File d = new File(getContext().getCacheDir(), "open"); d.mkdirs();
            File out = new File(d, name);
            try (FileInputStream in = new FileInputStream(src); OutputStream o = new FileOutputStream(out)) {
                byte[] b = new byte[65536]; int n; while ((n = in.read(b)) > 0) o.write(b, 0, n);
            }
            Context c = getContext();
            Uri u = FileProvider.getUriForFile(c, c.getPackageName() + ".fileprovider", out);
            Intent snd = new Intent(Intent.ACTION_SEND).setType(call.getString("mime", "application/pdf")).putExtra(Intent.EXTRA_STREAM, u)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            c.startActivity(Intent.createChooser(snd, name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION));
            call.resolve();
        } catch (Exception e) { call.reject(e.getMessage()); }
    }

    /** גיבוי: files/backup/latest.json (נכנס לגיבוי של גוגל), ועותק בהורדות. */
    @PluginMethod
    public void backup(PluginCall call) {
        try {
            byte[] data = call.getString("text", "").getBytes(StandardCharsets.UTF_8);
            writeAtomic(new File(dir("backup"), "latest.json"), data);
            String where = "בטלפון";
            String name = call.getString("file");
            if (name != null && Build.VERSION.SDK_INT >= 29) {
                ContentResolver cr = getContext().getContentResolver();
                String rel = Environment.DIRECTORY_DOWNLOADS + "/" + getContext().getString(R.string.app_name) + "/";
                Uri coll = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
                // אותו שם כבר קיים (גיבוי שני באותו יום): מחליפים
                try (Cursor c = cr.query(coll, new String[]{MediaStore.MediaColumns._ID},
                        MediaStore.MediaColumns.DISPLAY_NAME + "=? AND " + MediaStore.MediaColumns.RELATIVE_PATH + "=?", new String[]{name, rel}, null)) {
                    if (c != null) while (c.moveToNext()) cr.delete(ContentUris.withAppendedId(coll, c.getLong(0)), null, null);
                } catch (Exception ignored) { }
                ContentValues v = new ContentValues();
                v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                v.put(MediaStore.MediaColumns.MIME_TYPE, "application/json");
                v.put(MediaStore.MediaColumns.RELATIVE_PATH, rel);
                Uri u = cr.insert(coll, v);
                if (u != null) { try (OutputStream out = cr.openOutputStream(u)) { out.write(data); } where = "בטלפון ובהורדות"; }
            }
            JSObject r = new JSObject(); r.put("where", where); call.resolve(r);
        } catch (Exception e) { call.reject(e.getMessage()); }
    }


    /** ייצוא נתונים (אקסל): נשמר בהורדות, ונפתח "שיתוף" (דרייב, מייל, וואטסאפ, פתיחה באקסל). */
    @PluginMethod
    public void exportFile(PluginCall call) {
        try {
            String name = call.getString("name", "ייצוא.xlsx"), mime = call.getString("mime", "application/octet-stream");
            byte[] data = Base64.decode(call.getString("b64", ""), Base64.DEFAULT);
            File out = new File(dir("export"), name);
            writeAtomic(out, data);
            boolean saved = false;
            if (Build.VERSION.SDK_INT >= 29) {
                try {
                    ContentResolver cr = getContext().getContentResolver();
                    String rel = Environment.DIRECTORY_DOWNLOADS + "/" + getContext().getString(R.string.app_name) + "/";
                    Uri coll = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
                    try (Cursor c = cr.query(coll, new String[]{MediaStore.MediaColumns._ID},
                            MediaStore.MediaColumns.DISPLAY_NAME + "=? AND " + MediaStore.MediaColumns.RELATIVE_PATH + "=?", new String[]{name, rel}, null)) {
                        if (c != null) while (c.moveToNext()) cr.delete(ContentUris.withAppendedId(coll, c.getLong(0)), null, null);
                    } catch (Exception ignored) { }
                    ContentValues v = new ContentValues();
                    v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                    v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
                    v.put(MediaStore.MediaColumns.RELATIVE_PATH, rel);
                    Uri u = cr.insert(coll, v);
                    if (u != null) { try (OutputStream o = cr.openOutputStream(u)) { o.write(data); } saved = true; }
                } catch (Exception ignored) { }
            }
            Uri u = FileProvider.getUriForFile(getContext(), getContext().getPackageName() + ".fileprovider", out);
            Intent s = new Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, u)
                    .putExtra(Intent.EXTRA_SUBJECT, name).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            getContext().startActivity(Intent.createChooser(s, name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            JSObject r = new JSObject(); r.put("downloads", saved); call.resolve(r);
        } catch (Exception e) { call.reject(e.getMessage()); }
    }

    /** שליחת קובץ הגיבוי (לדרייב, למייל, לוואטסאפ). */
    @PluginMethod
    public void shareBackup(PluginCall call) {
        try {
            File f = new File(dir("backup"), "latest.json");
            if (!f.exists()) { call.reject("אין עדיין גיבוי"); return; }
            File out = new File(dir("backup"), call.getString("file", "גיבוי.json"));
            writeAtomic(out, readAll(f).getBytes(StandardCharsets.UTF_8));
            Uri u = FileProvider.getUriForFile(getContext(), getContext().getPackageName() + ".fileprovider", out);
            Intent s = new Intent(Intent.ACTION_SEND).setType("application/json").putExtra(Intent.EXTRA_STREAM, u)
                    .putExtra(Intent.EXTRA_SUBJECT, "גיבוי " + getContext().getString(R.string.app_name)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            Intent ch = Intent.createChooser(s, "שמירת הגיבוי").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(ch);
            call.resolve();
        } catch (Exception e) { call.reject(e.getMessage()); }
    }

    /* ---------- תיקיית הרכיבות: בחירה אחת דרך בורר הקבצים של אנדרואיד (בלי "גישה לכל הקבצים", ש-Play Protect חוסם) ---------- */
    static final String TREE_KEY = "ridesTree";
    android.content.SharedPreferences sp() { return getContext().getSharedPreferences("avoda", Context.MODE_PRIVATE); }

    Uri treeUri() {
        String t = sp().getString(TREE_KEY, null);
        if (t == null) return null;
        Uri u = Uri.parse(t);
        for (android.content.UriPermission p : getContext().getContentResolver().getPersistedUriPermissions())
            if (p.getUri().equals(u) && p.isReadPermission()) return u;
        return null;
    }

    @PluginMethod
    public void filesAccess(PluginCall call) { JSObject r = new JSObject(); r.put("granted", treeUri() != null); call.resolve(r); }

    /** פותח את בורר התיקיות של אנדרואיד, בהורדות. התיקייה שנבחרה נשמרת עם הרשאת קריאה קבועה. */
    @PluginMethod
    public void filesAccessAsk(PluginCall call) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        if (Build.VERSION.SDK_INT >= 26) {
            try { i.putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI, Uri.parse("content://com.android.externalstorage.documents/document/primary%3ADownload%2F" + Uri.encode("אימון אופניים"))); } catch (Exception e) { }
        }
        try { startActivityForResult(call, i, "treePicked"); } catch (Exception e) { call.reject("no picker"); }
    }

    /** טופס הגשה בתוך האפליקציה (FormActivity). הסקריפט וקו"ח נשמרים במטמון (גדולים מדי ל-Intent). מחזיר {submitted} בסגירה */
    @PluginMethod
    public void applyForm(PluginCall call) {
        try {
            File d = new File(getContext().getCacheDir(), "form"); d.mkdirs();
            File js = new File(d, "fill.js");
            writeAtomic(js, call.getString("script", "").getBytes(StandardCharsets.UTF_8));
            String b64 = call.getString("cvB64", "");
            File cv = b64.isEmpty() ? null : FormActivity.writeCv(new File(d, "cv"), call.getString("cvName", "CV.pdf"), b64);
            Intent i = new Intent(getContext(), FormActivity.class);
            i.putExtra("url", call.getString("url"));
            i.putExtra("script", js.getAbsolutePath());
            i.putExtra("cv", cv != null ? cv.getAbsolutePath() : "");
            startActivityForResult(call, i, "formDone");
        } catch (Exception e) { call.reject(String.valueOf(e.getMessage())); }
    }

    @com.getcapacitor.annotation.ActivityCallback
    private void formDone(PluginCall call, androidx.activity.result.ActivityResult res) {
        if (call == null) return;
        JSObject r = new JSObject();
        Intent data = res.getData();
        r.put("submitted", data != null && data.getBooleanExtra("submitted", false));
        call.resolve(r);
    }

    @com.getcapacitor.annotation.ActivityCallback
    private void treePicked(PluginCall call, androidx.activity.result.ActivityResult res) {
        if (call == null) return;
        JSObject r = new JSObject();
        Intent data = res.getData();
        if (res.getResultCode() == android.app.Activity.RESULT_OK && data != null && data.getData() != null) {
            Uri u = data.getData();
            try {
                getContext().getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                sp().edit().putString(TREE_KEY, u.toString()).apply();
            } catch (Exception e) { }
        }
        r.put("granted", treeUri() != null);
        call.resolve(r);
    }

    /** קריאת קובץ טקסט מהתיקייה שנבחרה (לפי שם הקובץ בסוף הנתיב). אין תיקייה או אין קובץ: text = null. */
    @PluginMethod
    public void readDownload(PluginCall call) {
        String rel = call.getString("path", "");
        String name = rel.substring(rel.lastIndexOf('/') + 1);
        JSObject r = new JSObject();
        Uri tree = treeUri();
        r.put("granted", tree != null);
        r.put("text", null);
        if (tree == null) { call.resolve(r); return; }
        ContentResolver cr = getContext().getContentResolver();
        String treeDoc = android.provider.DocumentsContract.getTreeDocumentId(tree);
        Uri kids = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(tree, treeDoc);
        String[] cols = {android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID, android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME, android.provider.DocumentsContract.Document.COLUMN_LAST_MODIFIED};
        try (Cursor c = cr.query(kids, cols, null, null, null)) {
            while (c != null && c.moveToNext()) {
                if (!name.equals(c.getString(1))) continue;
                Uri doc = android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0));
                try (InputStream in = cr.openInputStream(doc)) {
                    ByteArrayOutputStream bo = new ByteArrayOutputStream(); byte[] buf = new byte[8192]; int n;
                    while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                    r.put("text", new String(bo.toByteArray(), StandardCharsets.UTF_8));
                }
                r.put("mtime", c.getLong(2));
                break;
            }
            call.resolve(r);
        } catch (Exception e) { call.reject(e.toString()); }
    }

    /* ---------- הקלטה ברקע (LocationService, לא בשימוש בכושר), הקראה, סוללה ---------- */

    /** הרשאת מיקום (בזמן שימוש). השירות רץ בחזית עם התראה קבועה, ולכן לא צריך "תמיד". */
    @PluginMethod
    public void locPerm(PluginCall call) {
        if (getPermissionState("location") == PermissionState.GRANTED) { JSObject r = new JSObject(); r.put("granted", true); call.resolve(r); return; }
        requestPermissionForAlias("location", call, "locPermDone");
    }
    @PermissionCallback
    private void locPermDone(PluginCall call) {
        JSObject r = new JSObject(); r.put("granted", getPermissionState("location") == PermissionState.GRANTED); call.resolve(r);
    }

    /** הפעלה / עדכון של ההקלטה: gpsMs, gpsMinM, stillGpsMs, share (JSON או ריק: מה לשלוח לחברים ברקע), title */
    @PluginMethod
    public void trackStart(PluginCall call) {
        if (getPermissionState("location") != PermissionState.GRANTED) { call.reject("אין הרשאת מיקום"); return; }
        Intent i = new Intent(getContext(), LocationService.class);
        i.putExtra("cfg", call.getData().toString());
        if (Build.VERSION.SDK_INT >= 26) getContext().startForegroundService(i); else getContext().startService(i);
        call.resolve();
    }
    @PluginMethod
    public void trackStop(PluginCall call) {
        getContext().stopService(new Intent(getContext(), LocationService.class));
        new File(dir("track"), "stopped.json").delete();
        new File(dir("track"), "pause.json").delete();
        call.resolve();
    }
    /** הנקודות שנאספו מאז (from = מספר נקודות שכבר נקראו ביום הזה). day = YYYY-MM-DD */
    @PluginMethod
    public void trackRead(PluginCall call) {
        try {
            String day = call.getString("day", "");
            int from = call.getInt("from", 0);
            File f = new File(dir("track"), day + ".jsonl");
            JSObject r = new JSObject();
            StringBuilder sb = new StringBuilder("[");
            int n = 0, added = 0;
            if (f.exists()) {
                for (String line : readAll(f).split("\n")) {
                    if (line.trim().isEmpty()) continue;
                    if (n++ < from) continue;
                    if (added++ > 0) sb.append(',');
                    sb.append(line);
                }
            }
            sb.append(']');
            r.put("points", sb.toString()); r.put("total", n); r.put("running", LocationService.running);
            // הרכיבה נעצרה מההתראה (כפתור או 3 שעות בלי תנועה): {at, why}. נמחק כשהאפליקציה קוראת ל-trackStop
            File st = new File(dir("track"), "stopped.json");
            if (st.exists() && !LocationService.running) r.put("stopped", readAll(st));
            // השהייה (גם מכפתור בהתראה): {v, pausedAt, pauses}
            File ps = new File(dir("track"), "pause.json");
            if (ps.exists()) r.put("pause", readAll(ps));
            call.resolve(r);
        } catch (Exception e) { call.reject(e.getMessage()); }
    }
    @PluginMethod
    public void trackDays(PluginCall call) {
        JSArray a = new JSArray();
        String[] names = dir("track").list();
        if (names != null) for (String n : names) if (n.endsWith(".jsonl")) a.put(n.replace(".jsonl", ""));
        JSObject r = new JSObject(); r.put("days", a); r.put("running", LocationService.running); call.resolve(r);
    }
    @PluginMethod
    public void trackDelete(PluginCall call) {
        new File(dir("track"), call.getString("day", "x") + ".jsonl").delete();
        call.resolve();
    }

    /** הקראה בעברית (TextToSpeech של אנדרואיד) */
    android.speech.tts.TextToSpeech tts; boolean ttsReady = false; String ttsPending = null;
    @PluginMethod
    public void speak(PluginCall call) {
        Speech.say(getContext(), call.getString("text", ""));   // קצב רגיל, ניקוד, בלי לעצור מוזיקה (8.12.2026)
        call.resolve();
    }

    /** הגדרות הקול (9.12.2026): vol 1–10, voice (שם קול בטלפון או ריק = ברירת מחדל), pitch */
    @PluginMethod
    public void voiceCfg(PluginCall call) {
        Speech.config(getContext(), call.getInt("vol", 7), call.getString("voice", ""), call.getFloat("pitch", 1.0f), call.getFloat("rate", 1.4f));
        call.resolve();
    }
    /** הקולות בעברית שבטלפון. מנוע ההקראה עולה בפעם הראשונה, ולכן מחכים לו עד 4 שניות */
    @PluginMethod
    public void voices(PluginCall call) {
        Speech.warm(getContext());
        final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
        final long t0 = System.currentTimeMillis();
        h.post(new Runnable() { public void run() {
            java.util.List<String[]> v = Speech.voices();
            if (v.isEmpty() && System.currentTimeMillis() - t0 < 4000) { h.postDelayed(this, 300); return; }
            com.getcapacitor.JSArray a = new com.getcapacitor.JSArray();
            for (String[] x : v) { JSObject o = new JSObject(); o.put("name", x[0]); o.put("net", "1".equals(x[1])); o.put("q", Integer.parseInt(x[2])); a.put(o); }
            JSObject r = new JSObject(); r.put("voices", a); call.resolve(r);
        }});
    }

    /** אחוז סוללה (נשלח לחברים רק באישור) */
    @PluginMethod
    public void battery(PluginCall call) {
        android.os.BatteryManager bm = (android.os.BatteryManager) getContext().getSystemService(Context.BATTERY_SERVICE);
        JSObject r = new JSObject(); r.put("level", bm == null ? -1 : bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY) / 100.0);
        call.resolve(r);
    }

    /** המסך לא נכבה (ניווט, חימום) */
    /** בניווט: מדליקים את המסך ורואים את האפליקציה לפני פתיחת הנעילה (בקשת נדב 13.12.2026). הנעילה עצמה נשארת */
    @PluginMethod
    public void showOnLock(PluginCall call) {
        boolean on = Boolean.TRUE.equals(call.getBoolean("on", false));
        getActivity().runOnUiThread(() -> {
            if (Build.VERSION.SDK_INT >= 27) getActivity().setShowWhenLocked(on);
            else if (on) getActivity().getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED);
            else getActivity().getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED);
            call.resolve();
        });
    }
    @PluginMethod
    public void keepAwake(PluginCall call) {
        boolean on = call.getBoolean("on", false);
        getActivity().runOnUiThread(() -> {
            if (on) getActivity().getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            else getActivity().getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        });
        call.resolve();
    }

    /* ===== מה מתנגן (מ-v3): בלי "גישה להתראות", ש-Play Protect חוסם בהתקנה מקובץ =====
       רואים רק אם מוזיקה מתנגנת (isMusicActive, בלי הרשאה), ושולטים במקשי מדיה (dispatchMediaKeyEvent, בלי הרשאה). אין שם שיר. */
    static long musicSeen = 0; static boolean musicPausedByUs = false;
    static final String[] PLAYERS = {"com.spotify.music", "com.google.android.apps.youtube.music", "com.apple.android.music", "deezer.android.app"};
    String playerPkg() {
        for (String p : PLAYERS) { try { getContext().getPackageManager().getPackageInfo(p, 0); return p; } catch (Exception ignored) { } }
        return null;
    }
    @PluginMethod
    public void nowPlaying(PluginCall call) {
        JSObject r = new JSObject(); r.put("access", true);
        try {
            android.media.AudioManager am = (android.media.AudioManager) getContext().getSystemService(Context.AUDIO_SERVICE);
            boolean on = am != null && am.isMusicActive();
            long now = System.currentTimeMillis();
            if (on) { musicSeen = now; musicPausedByUs = false; }
            if (on || (musicPausedByUs && now - musicSeen < 30 * 60000)) {   // עצרנו מכאן: הפס נשאר כדי שאפשר יהיה להמשיך
                String pkg = playerPkg(), app = "הנגן";
                if (pkg != null) { try { app = getContext().getPackageManager().getApplicationLabel(getContext().getPackageManager().getApplicationInfo(pkg, 0)).toString(); } catch (Exception ignored) { } }
                r.put("title", on ? "מוזיקה מתנגנת" : "המוזיקה בהשהיה");
                r.put("playing", on); r.put("app", app); if (pkg != null) r.put("pkg", pkg);
                r.put("key", "music"); r.put("art", "");
            }
            call.resolve(r);
        } catch (Exception e) { r.put("err", e.getMessage()); call.resolve(r); }
    }
    void mediaKey(android.media.AudioManager am, int code) {
        long t = android.os.SystemClock.uptimeMillis();
        am.dispatchMediaKeyEvent(new android.view.KeyEvent(t, t, android.view.KeyEvent.ACTION_DOWN, code, 0));
        am.dispatchMediaKeyEvent(new android.view.KeyEvent(t, t, android.view.KeyEvent.ACTION_UP, code, 0));
    }
    /** שליטה: act = play | pause | next | prev | open (פותח את הנגן) */
    @PluginMethod
    public void mediaCtl(PluginCall call) {
        try {
            android.media.AudioManager am = (android.media.AudioManager) getContext().getSystemService(Context.AUDIO_SERVICE);
            String a = call.getString("act", "");
            if ("play".equals(a)) { mediaKey(am, android.view.KeyEvent.KEYCODE_MEDIA_PLAY); musicPausedByUs = false; }
            else if ("pause".equals(a)) { mediaKey(am, android.view.KeyEvent.KEYCODE_MEDIA_PAUSE); musicPausedByUs = true; musicSeen = System.currentTimeMillis(); }
            else if ("next".equals(a)) mediaKey(am, android.view.KeyEvent.KEYCODE_MEDIA_NEXT);
            else if ("prev".equals(a)) mediaKey(am, android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS);
            else if ("open".equals(a)) { String pkg = playerPkg(); Intent i = pkg == null ? null : getContext().getPackageManager().getLaunchIntentForPackage(pkg); if (i != null) { i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); getContext().startActivity(i); } }
            call.resolve();
        } catch (Exception e) { call.reject(e.getMessage()); }
    }
    /** פותח את המסך "גישה להתראות" כדי לאשר את האפליקציה */
    @PluginMethod
    public void mediaAccessOpen(PluginCall call) {
        try {
            Intent i = new Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(i); call.resolve();
        } catch (Exception e) { call.reject(e.getMessage()); }
    }
    /** פרטי האפליקציה (שם: ⋮ ← "התרת הגדרות מוגבלות", באנדרואיד 13 ומעלה) */
    @PluginMethod
    public void appInfoOpen(PluginCall call) {
        try {
            Intent i = new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getContext().getPackageName())).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(i); call.resolve();
        } catch (Exception e) { call.reject(e.getMessage()); }
    }
}
