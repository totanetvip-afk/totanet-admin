package net.tota.admin;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

final class Store {
    static final Pattern IP_PATTERN = Pattern.compile("(?<![0-9.])(?:[0-9]{1,3}\\.){3}[0-9]{1,3}(?![0-9.])");
    private static final String PREFS = "tota_admin";
    private static final String KEY_ALIAS = "tota_admin_data_key";
    private static final byte[] BACKUP_MAGIC = "TOTABK1\n".getBytes(StandardCharsets.UTF_8);

    private Store() {}

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    // ---------- PIN ----------
    static boolean hasPin(Context c) {
        return prefs(c).contains("pin_hash");
    }

    static void setPin(Context c, String pin) throws Exception {
        byte[] salt = random(16);
        prefs(c).edit()
                .putString("pin_salt", b64(salt))
                .putString("pin_hash", b64(pbkdf2(pin, salt, 120000)))
                .apply();
    }

    static boolean checkPin(Context c, String pin) {
        try {
            byte[] salt = Base64.decode(prefs(c).getString("pin_salt", ""), Base64.DEFAULT);
            byte[] expected = Base64.decode(prefs(c).getString("pin_hash", ""), Base64.DEFAULT);
            return MessageDigest.isEqual(expected, pbkdf2(pin, salt, 120000));
        } catch (Exception e) {
            return false;
        }
    }

    // ---------- Data ----------
    static JSONObject loadData(Context c) throws Exception {
        File f = new File(c.getFilesDir(), "data.enc");
        if (f.exists()) {
            byte[] raw = readAll(new FileInputStream(f));
            JSONObject data = new JSONObject(new String(decryptKeystore(raw), StandardCharsets.UTF_8));
            if (ensureSchema(data)) saveData(c, data);
            return data;
        }
        byte[] seed = readAll(c.getAssets().open("seed.bin"));
        JSONObject data = new JSONObject(new String(decryptSeed(seed), StandardCharsets.UTF_8));
        ensureSchema(data);
        saveData(c, data);
        return data;
    }

    static void saveData(Context c, JSONObject data) throws Exception {
        byte[] enc = encryptKeystore(data.toString().getBytes(StandardCharsets.UTF_8));
        File tmp = new File(c.getFilesDir(), "data.enc.tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(enc);
        }
        File dst = new File(c.getFilesDir(), "data.enc");
        if (!tmp.renameTo(dst)) {
            try (FileOutputStream out = new FileOutputStream(dst)) {
                out.write(enc);
            }
            tmp.delete();
        }
    }

    static JSONArray records(JSONObject data) {
        JSONArray r = data.optJSONArray("records");
        return r == null ? new JSONArray() : r;
    }

    static List<String> sections(JSONObject data) {
        List<String> out = new ArrayList<>();
        JSONArray s = data.optJSONArray("sections");
        if (s != null) for (int i = 0; i < s.length(); i++) out.add(s.optString(i));
        Set<String> seen = new HashSet<>(out);
        JSONArray r = records(data);
        for (int i = 0; i < r.length(); i++) {
            String sec = r.optJSONObject(i).optString("section");
            if (!sec.isEmpty() && seen.add(sec)) out.add(sec);
        }
        return out;
    }

    static final String TYPE_CUSTOMERS = "customers";
    static final String TYPE_NETWORK = "network";

    /** v1.1 schema: classify every section as customers or network. Returns true if changed. */
    static boolean ensureSchema(JSONObject data) {
        try {
            boolean changed = false;
            if (data.optInt("version", 1) < 2) { data.put("version", 2); changed = true; }
            JSONObject types = data.optJSONObject("sectionTypes");
            if (types == null) { types = new JSONObject(); data.put("sectionTypes", types); changed = true; }
            for (String sec : sections(data)) {
                if (!types.has(sec)) {
                    types.put(sec, defaultSectionType(sec));
                    changed = true;
                }
            }
            JSONArray secs = data.optJSONArray("sections");
            if (secs == null) {
                secs = new JSONArray();
                for (String sec : sections(data)) secs.put(sec);
                data.put("sections", secs);
                changed = true;
            }
            return changed;
        } catch (Exception e) {
            return false;
        }
    }

    static String defaultSectionType(String section) {
        String n = Logic.normalize(section);
        return (n.contains("عملاء") || n.contains("مشترك")) ? TYPE_CUSTOMERS : TYPE_NETWORK;
    }

    static String sectionType(JSONObject data, String section) {
        JSONObject types = data.optJSONObject("sectionTypes");
        if (types != null && types.has(section)) return types.optString(section, TYPE_NETWORK);
        return defaultSectionType(section);
    }

    static boolean isCustomerSection(JSONObject data, String section) {
        return TYPE_CUSTOMERS.equals(sectionType(data, section));
    }

    static List<String> sectionsByType(JSONObject data, String type) {
        List<String> out = new ArrayList<>();
        for (String sec : sections(data)) {
            if (type == null || type.equals(sectionType(data, sec))) out.add(sec);
        }
        return out;
    }

    static void addSection(JSONObject data, String name, String type) throws Exception {
        ensureSchema(data);
        JSONArray secs = data.optJSONArray("sections");
        boolean found = false;
        for (int i = 0; i < secs.length(); i++) if (name.equals(secs.optString(i))) found = true;
        if (!found) secs.put(name);
        data.optJSONObject("sectionTypes").put(name, type);
    }

    static List<String> extractIps(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) return out;
        Matcher m = IP_PATTERN.matcher(text);
        while (m.find()) {
            String ip = m.group();
            if (validIp(ip) && !out.contains(ip)) out.add(ip);
        }
        return out;
    }

    static boolean validIp(String ip) {
        String[] p = ip.split("\\.");
        if (p.length != 4) return false;
        for (String part : p) {
            if (part.isEmpty() || part.length() > 3) return false;
            for (char ch : part.toCharArray()) if (!Character.isDigit(ch)) return false;
            int v = Integer.parseInt(part);
            if (v > 255) return false;
            if (part.length() > 1 && part.charAt(0) == '0') return false;
        }
        return true;
    }

    static void refreshIps(JSONObject rec) throws Exception {
        Set<String> ips = new HashSet<>();
        JSONArray fields = rec.optJSONArray("fields");
        if (fields != null) {
            for (int i = 0; i < fields.length(); i++) {
                ips.addAll(extractIps(fields.optJSONObject(i).optString("v")));
            }
        }
        rec.put("ips", new JSONArray(ips));
    }

    static boolean isPasswordField(String key) {
        String k = key.toLowerCase(Locale.ROOT);
        return k.contains("pass") || k.contains("password") || k.contains("باسورد")
                || k.contains("كلمة المرور") || k.contains("كلمه المرور") || k.contains("سر");
    }

    // ---------- Backup ----------
    static byte[] makeBackup(JSONObject data, String password) throws Exception {
        byte[] salt = random(16);
        byte[] iv = random(12);
        SecretKey key = new SecretKeySpec(pbkdf2(password, salt, 120000), "AES");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, iv));
        byte[] body = cipher.doFinal(data.toString().getBytes(StandardCharsets.UTF_8));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(BACKUP_MAGIC);
        out.write(salt);
        out.write(iv);
        out.write(body);
        return out.toByteArray();
    }

    static JSONObject readBackup(byte[] raw, String password) throws Exception {
        String text = new String(raw, StandardCharsets.UTF_8).trim();
        if (text.startsWith("{")) return new JSONObject(text); // plain JSON import
        if (raw.length < BACKUP_MAGIC.length + 28) throw new IllegalArgumentException("ملف غير صالح");
        for (int i = 0; i < BACKUP_MAGIC.length; i++) {
            if (raw[i] != BACKUP_MAGIC[i]) throw new IllegalArgumentException("ملف غير صالح");
        }
        int off = BACKUP_MAGIC.length;
        byte[] salt = slice(raw, off, 16);
        byte[] iv = slice(raw, off + 16, 12);
        byte[] body = slice(raw, off + 28, raw.length - off - 28);
        SecretKey key = new SecretKeySpec(pbkdf2(password, salt, 120000), "AES");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, iv));
        return new JSONObject(new String(cipher.doFinal(body), StandardCharsets.UTF_8));
    }

    static void setBackupPassword(Context c, String password) throws Exception {
        byte[] enc = encryptKeystore(password.getBytes(StandardCharsets.UTF_8));
        prefs(c).edit().putString("backup_pw", b64(enc)).apply();
    }

    static String backupPassword(Context c) {
        try {
            String s = prefs(c).getString("backup_pw", null);
            if (s == null) return null;
            return new String(decryptKeystore(Base64.decode(s, Base64.DEFAULT)), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    static String backupFileName() {
        return "totanet-backup-" + new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date()) + ".totabk";
    }

    static String excelBackupFileName() {
        return "totanet-backup-" + new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date()) + ".xlsx";
    }

    /** Default backup format is Excel (Mohamed's request); "encrypted" keeps the old format. */
    static String backupFormat(Context c) {
        return prefs(c).getString("backup_format", "xlsx");
    }

    static boolean excelBackup(Context c) {
        return !"encrypted".equals(backupFormat(c));
    }

    /** Build the Excel backup: one sheet per section, all fields, hidden restore columns. */
    static byte[] makeExcelBackup(JSONObject data) throws Exception {
        ensureSchema(data);
        List<Xlsx.Sheet> sheets = new ArrayList<>();
        java.util.Set<String> usedNames = new HashSet<>();

        Xlsx.Sheet meta = new Xlsx.Sheet(Xlsx.safeSheetName("_sections", usedNames));
        meta.hidden = true;
        meta.rows.add(java.util.Arrays.asList("section", "type"));
        for (String sec : sections(data)) {
            meta.rows.add(java.util.Arrays.asList(sec, sectionType(data, sec)));
        }
        sheets.add(meta);

        JSONArray recs = records(data);
        for (String sec : sections(data)) {
            List<JSONObject> inSection = new ArrayList<>();
            List<String> columns = new ArrayList<>();
            columns.add("الاسم");
            for (int i = 0; i < recs.length(); i++) {
                JSONObject r = recs.optJSONObject(i);
                if (!sec.equals(r.optString("section"))) continue;
                inSection.add(r);
                JSONArray fields = r.optJSONArray("fields");
                if (fields != null) {
                    for (int j = 0; j < fields.length(); j++) {
                        String k = fields.optJSONObject(j).optString("k");
                        if (!k.isEmpty() && !columns.contains(k)) columns.add(k);
                    }
                }
            }
            int visibleCols = columns.size();
            columns.add("__id");
            columns.add("__favorite");
            columns.add("__updated");
            Xlsx.Sheet sheet = new Xlsx.Sheet(Xlsx.safeSheetName(sec, usedNames));
            sheet.hiddenFromColumn = visibleCols;
            sheet.rows.add(new ArrayList<>(columns));
            for (JSONObject r : inSection) {
                Map<String, String> byKey = new LinkedHashMap<>();
                JSONArray fields = r.optJSONArray("fields");
                if (fields != null) {
                    for (int j = 0; j < fields.length(); j++) {
                        JSONObject f = fields.optJSONObject(j);
                        String k = f.optString("k");
                        String v = f.optString("v");
                        byKey.put(k, byKey.containsKey(k) ? byKey.get(k) + " | " + v : v);
                    }
                }
                List<String> row = new ArrayList<>();
                for (String col : columns) {
                    if ("الاسم".equals(col)) row.add(r.optString("title"));
                    else if ("__id".equals(col)) row.add(r.optString("id"));
                    else if ("__favorite".equals(col)) row.add(r.optBoolean("favorite") ? "1" : "");
                    else if ("__updated".equals(col)) row.add(String.valueOf(r.optLong("updated")));
                    else row.add(byKey.containsKey(col) ? byKey.get(col) : "");
                }
                sheet.rows.add(row);
            }
            sheets.add(sheet);
        }
        return Xlsx.write(sheets);
    }

    /** Restore data from an Excel backup produced by makeExcelBackup (or a similar workbook). */
    static JSONObject readExcelBackup(byte[] raw) throws Exception {
        List<Xlsx.Sheet> sheets = Xlsx.read(raw);
        JSONObject data = new JSONObject();
        JSONArray secs = new JSONArray();
        JSONObject types = new JSONObject();
        JSONArray recs = new JSONArray();
        Map<String, String> metaTypes = new HashMap<>();
        for (Xlsx.Sheet sh : sheets) {
            if ("_sections".equals(sh.name)) {
                for (int i = 1; i < sh.rows.size(); i++) {
                    List<String> row = sh.rows.get(i);
                    if (row.size() >= 2 && !row.get(0).trim().isEmpty()) {
                        metaTypes.put(row.get(0).trim(), row.get(1).trim());
                    }
                }
            }
        }
        for (Xlsx.Sheet sh : sheets) {
            if ("_sections".equals(sh.name) || sh.rows.isEmpty()) continue;
            String sec = sh.name.trim();
            if (sec.isEmpty()) continue;
            secs.put(sec);
            types.put(sec, metaTypes.containsKey(sec) ? metaTypes.get(sec) : defaultSectionType(sec));
            List<String> header = sh.rows.get(0);
            for (int i = 1; i < sh.rows.size(); i++) {
                List<String> row = sh.rows.get(i);
                boolean empty = true;
                for (String v : row) if (v != null && !v.trim().isEmpty()) empty = false;
                if (empty) continue;
                JSONObject rec = new JSONObject();
                JSONArray fields = new JSONArray();
                String title = "";
                for (int c = 0; c < header.size() && c < row.size(); c++) {
                    String k = header.get(c).trim();
                    String v = row.get(c) == null ? "" : row.get(c).trim();
                    if (k.isEmpty() || v.isEmpty()) continue;
                    if (c == 0 || "الاسم".equals(k) || "إسم العميل".equals(k) || "اسم العميل".equals(k)) {
                        if (title.isEmpty()) title = v;
                        if (c != 0) fields.put(new JSONObject().put("k", k).put("v", v));
                    } else if ("__id".equals(k)) {
                        rec.put("id", v);
                    } else if ("__favorite".equals(k)) {
                        rec.put("favorite", "1".equals(v) || "true".equalsIgnoreCase(v));
                    } else if ("__updated".equals(k)) {
                        try { rec.put("updated", Long.parseLong(v)); } catch (Exception ignored) {}
                    } else {
                        fields.put(new JSONObject().put("k", k).put("v", v));
                    }
                }
                if (title.isEmpty()) {
                    for (int j = 0; j < fields.length(); j++) {
                        String v = fields.optJSONObject(j).optString("v");
                        if (!v.isEmpty()) { title = v; break; }
                    }
                }
                if (!rec.has("id") || rec.optString("id").isEmpty()) {
                    rec.put("id", java.util.UUID.randomUUID().toString());
                }
                if (!rec.has("favorite")) rec.put("favorite", false);
                rec.put("title", title);
                rec.put("section", sec);
                rec.put("fields", fields);
                refreshIps(rec);
                recs.put(rec);
            }
        }
        data.put("version", 2);
        data.put("sections", secs);
        data.put("sectionTypes", types);
        data.put("records", recs);
        data.put("recent", new JSONArray());
        ensureSchema(data);
        return data;
    }

    /** Writes today's backup (Excel by default, or encrypted) into the SAF tree. */
    static String writeDailyBackup(Context c) throws Exception {
        String tree = prefs(c).getString("backup_tree", null);
        if (tree == null) throw new IllegalStateException("لم يتم اختيار مجلد النسخ");
        JSONObject data = loadData(c);
        byte[] bytes;
        String name;
        String mime;
        if (excelBackup(c)) {
            bytes = makeExcelBackup(data);
            name = excelBackupFileName();
            mime = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
        } else {
            String pw = backupPassword(c);
            if (pw == null) throw new IllegalStateException("لم يتم إعداد كلمة مرور النسخ المشفر");
            bytes = makeBackup(data, pw);
            name = backupFileName();
            mime = "application/octet-stream";
        }
        Uri treeUri = Uri.parse(tree);
        String docId = DocumentsContract.getTreeDocumentId(treeUri);
        Uri parent = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId);
        // Replace a same-day file if the provider lets us find it.
        Uri existing = findChild(c, treeUri, docId, name);
        Uri target = existing;
        if (target == null) {
            target = DocumentsContract.createDocument(c.getContentResolver(), parent, mime, name);
        }
        if (target == null) throw new IllegalStateException("تعذر إنشاء ملف النسخة");
        try (OutputStream out = c.getContentResolver().openOutputStream(target, "wt")) {
            if (out == null) throw new IllegalStateException("تعذر فتح ملف النسخة");
            out.write(bytes);
        }
        prefs(c).edit()
                .putString("last_backup", new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(new Date()))
                .putString("last_backup_file", name)
                .apply();
        return name;
    }

    private static Uri findChild(Context c, Uri treeUri, String parentDocId, String name) {
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId);
        try (android.database.Cursor cur = c.getContentResolver().query(children,
                new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
            if (cur != null) {
                while (cur.moveToNext()) {
                    if (name.equals(cur.getString(1))) {
                        return DocumentsContract.buildDocumentUriUsingTree(treeUri, cur.getString(0));
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    static void scheduleDaily(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        PendingIntent pi = backupPendingIntent(c);
        if (!prefs(c).getBoolean("daily_backup", false)) {
            am.cancel(pi);
            return;
        }
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY, 2);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        if (cal.getTimeInMillis() <= System.currentTimeMillis()) cal.add(Calendar.DAY_OF_YEAR, 1);
        am.setInexactRepeating(AlarmManager.RTC_WAKEUP, cal.getTimeInMillis(),
                AlarmManager.INTERVAL_DAY, pi);
    }

    private static PendingIntent backupPendingIntent(Context c) {
        Intent intent = new Intent(c, BackupReceiver.class);
        return PendingIntent.getBroadcast(c, 8400, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    // ---------- Crypto helpers ----------
    private static SecretKey keystoreKey() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(KEY_ALIAS)) {
            return ((KeyStore.SecretKeyEntry) ks.getEntry(KEY_ALIAS, null)).getSecretKey();
        }
        KeyGenerator gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder(KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        return gen.generateKey();
    }

    private static byte[] encryptKeystore(byte[] plain) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, keystoreKey());
        byte[] iv = cipher.getIV();
        byte[] body = cipher.doFinal(plain);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(iv.length);
        out.write(iv);
        out.write(body);
        return out.toByteArray();
    }

    private static byte[] decryptKeystore(byte[] raw) throws Exception {
        int ivLen = raw[0] & 0xff;
        byte[] iv = slice(raw, 1, ivLen);
        byte[] body = slice(raw, 1 + ivLen, raw.length - 1 - ivLen);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, keystoreKey(), new GCMParameterSpec(128, iv));
        return cipher.doFinal(body);
    }

    private static byte[] decryptSeed(byte[] raw) throws Exception {
        int ivLen = raw[0] & 0xff;
        byte[] iv = slice(raw, 1, ivLen);
        byte[] body = slice(raw, 1 + ivLen, raw.length - 1 - ivLen);
        byte[] keyBytes = MessageDigest.getInstance("SHA-256")
                .digest("TotaNetAdminSeed|v1|net.tota.admin".getBytes(StandardCharsets.UTF_8));
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(keyBytes, "AES"),
                new GCMParameterSpec(128, iv));
        return cipher.doFinal(body);
    }

    private static byte[] pbkdf2(String password, byte[] salt, int iterations) throws Exception {
        PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, iterations, 256);
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
    }

    private static byte[] random(int n) {
        byte[] b = new byte[n];
        new SecureRandom().nextBytes(b);
        return b;
    }

    private static byte[] slice(byte[] a, int off, int len) {
        byte[] out = new byte[len];
        System.arraycopy(a, off, out, 0, len);
        return out;
    }

    private static String b64(byte[] b) {
        return Base64.encodeToString(b, Base64.NO_WRAP);
    }

    static byte[] readAll(InputStream in) throws Exception {
        try (InputStream input = in; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = input.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }
}
