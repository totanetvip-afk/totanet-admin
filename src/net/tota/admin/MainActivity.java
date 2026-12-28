package net.tota.admin;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

public class MainActivity extends Activity {
    private static final int BLUE = Color.rgb(11, 60, 138);
    private static final int BLUE2 = Color.rgb(21, 101, 192);
    private static final int ORANGE = Color.rgb(245, 124, 0);
    private static final int BG = Color.rgb(244, 248, 252);
    private static final int INK = Color.rgb(23, 43, 66);
    private static final int MUTED = Color.rgb(96, 116, 136);
    private static final int REQ_TREE = 11;
    private static final int REQ_EXPORT = 12;
    private static final int REQ_IMPORT = 13;
    private static final int REQ_EXPORT_XLSX = 14;

    private JSONObject data;
    private boolean unlocked = false;
    private boolean suppressLock = false;
    private String screen = "home";
    private String sideFilter = null; // Store.TYPE_CUSTOMERS / TYPE_NETWORK / null = all
    private String sectionFilter = "كل الأقسام";
    private String addressFilter = "كل العناوين";
    private String typeFilter = "كل الأنواع";
    private String sortMode = "أبجدي";
    private String query = "";
    private boolean onlyFav = false;
    private boolean onlyIp = false;
    private boolean onlyPass = false;
    private String currentId = null;
    private final Set<String> revealed = new HashSet<>();
    private byte[] pendingImport = null;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(BLUE);
        showLogin();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (unlocked && !suppressLock) {
            unlocked = false;
            revealed.clear();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        suppressLock = false;
        if (!unlocked) showLogin();
    }

    // ---------------- Login ----------------
    private void showLogin() {
        LinearLayout root = baseRoot(false);
        LinearLayout box = contentBox(root);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.logo);
        logo.setAdjustViewBounds(true);
        box.addView(logo, new LinearLayout.LayoutParams(dp(190), dp(190)));
        ((LinearLayout.LayoutParams) logo.getLayoutParams()).gravity = Gravity.CENTER_HORIZONTAL;
        box.addView(title("إدارة توتانت", 30, BLUE));
        box.addView(centerText("بيانات الشبكة والعملاء والأجهزة في مكان واحد", MUTED, 16));
        boolean setup = !Store.hasPin(this);
        box.addView(centerText(setup
                ? "أول تشغيل: اختر رقم PIN من 4 أرقام على الأقل لحماية التطبيق. احفظه جيدًا، فلا توجد طريقة لاسترجاعه من داخل التطبيق."
                : "أدخل رقم PIN لفتح التطبيق", INK, 16));
        EditText pin = input("رقم PIN", true);
        pin.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        pin.setGravity(Gravity.CENTER);
        box.addView(pin);
        EditText confirm = null;
        if (setup) {
            confirm = input("تأكيد رقم PIN", true);
            confirm.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
            confirm.setGravity(Gravity.CENTER);
            box.addView(confirm);
        }
        final EditText confirmFinal = confirm;
        Button open = primaryButton(setup ? "حفظ PIN وفتح التطبيق" : "فتح التطبيق");
        open.setOnClickListener(v -> {
            String p = pin.getText().toString().trim();
            if (p.length() < 4) {
                toast("PIN لازم يكون 4 أرقام على الأقل");
                return;
            }
            try {
                if (setup) {
                    if (!p.equals(confirmFinal.getText().toString().trim())) {
                        toast("تأكيد PIN غير مطابق");
                        return;
                    }
                    Store.setPin(this, p);
                } else if (!Store.checkPin(this, p)) {
                    toast("رقم PIN غير صحيح");
                    return;
                }
                data = Store.loadData(this);
                unlocked = true;
                Store.scheduleDaily(this);
                showHome();
            } catch (Exception e) {
                toast("تعذر فتح البيانات: " + e.getMessage());
            }
        });
        box.addView(open);
        boolean biometricOn = !setup
                && Store.prefs(this).getBoolean("biometric_enabled", false)
                && BiometricHelper.isAvailable(this);
        if (biometricOn) {
            Button bio = orangeButton("👆  الدخول بالبصمة");
            bio.setOnClickListener(v -> unlockWithBiometric());
            box.addView(bio);
            box.addView(centerText("أو أدخل PIN كبديل احتياطي", MUTED, 14));
        } else if (!setup && BiometricHelper.isAvailable(this)) {
            box.addView(centerText("يمكنك تفعيل الدخول بالبصمة من «النسخ والأمان» بعد الفتح بـPIN.", MUTED, 14));
        }
        box.addView(centerText("تنبيه: هذا التطبيق يحتوي بيانات شبكة حساسة. لا تشارك ملف APK مع أي شخص.", ORANGE, 14));
        setContentView(root);
        if (biometricOn) {
            root.postDelayed(() -> { if (!unlocked) unlockWithBiometric(); }, 400);
        }
    }

    private void unlockWithBiometric() {
        BiometricHelper.authenticate(this, new BiometricHelper.Callback() {
            @Override public void onSuccess() {
                try {
                    data = Store.loadData(MainActivity.this);
                    unlocked = true;
                    Store.scheduleDaily(MainActivity.this);
                    showHome();
                } catch (Exception e) {
                    toast("تعذر فتح البيانات: " + e.getMessage());
                }
            }
            @Override public void onError(String message) {
                if (message != null && !message.contains("PIN")) toast(message + " — أدخل PIN");
            }
        });
    }

    // ---------------- Screens ----------------
    private void showHome() {
        screen = "home";
        LinearLayout root = baseRoot(true);
        LinearLayout box = contentBox(root);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.logo);
        logo.setAdjustViewBounds(true);
        box.addView(logo, new LinearLayout.LayoutParams(dp(130), dp(130)));
        ((LinearLayout.LayoutParams) logo.getLayoutParams()).gravity = Gravity.CENTER_HORIZONTAL;
        box.addView(title("إدارة شبكة توتانت", 27, BLUE));

        JSONArray recs = Store.records(data);
        int customers = 0, devices = 0;
        Set<String> ips = new HashSet<>();
        Set<String> customerIps = new HashSet<>();
        Set<String> networkIps = new HashSet<>();
        for (int i = 0; i < recs.length(); i++) {
            JSONObject r = recs.optJSONObject(i);
            boolean cust = Store.isCustomerSection(data, r.optString("section"));
            if (cust) customers++; else devices++;
            JSONArray a = r.optJSONArray("ips");
            if (a != null) for (int j = 0; j < a.length(); j++) {
                ips.add(a.optString(j));
                if (cust) customerIps.add(a.optString(j)); else networkIps.add(a.optString(j));
            }
        }
        int customerSections = Store.sectionsByType(data, Store.TYPE_CUSTOMERS).size();
        int networkSections = Store.sectionsByType(data, Store.TYPE_NETWORK).size();

        Button addSub = orangeButton("＋  إضافة مشترك جديد");
        addSub.setTextSize(20);
        addSub.setPadding(dp(14), dp(18), dp(14), dp(18));
        addSub.setOnClickListener(v -> showAddSubscriber());
        box.addView(addSub);

        LinearLayout sides = row();
        LinearLayout custCard = card();
        custCard.addView(centerText("👥", BLUE, 30));
        custCard.addView(centerText("العملاء", BLUE, 22));
        custCard.addView(centerText(customers + " عميل  •  " + customerSections + " قسم  •  "
                + customerIps.size() + " IP", MUTED, 14));
        custCard.setOnClickListener(v -> showSide(Store.TYPE_CUSTOMERS));
        sides.addView(custCard, weight());
        LinearLayout netCard = card();
        netCard.addView(centerText("📡", BLUE, 30));
        netCard.addView(centerText("الشبكة والمحطات", BLUE, 22));
        netCard.addView(centerText(devices + " سجل  •  " + networkSections + " قسم  •  "
                + networkIps.size() + " IP", MUTED, 14));
        netCard.setOnClickListener(v -> showSide(Store.TYPE_NETWORK));
        sides.addView(netCard, weight());
        box.addView(sides);

        LinearLayout stats1 = row();
        stats1.addView(statCard("كل الأقسام", String.valueOf(Store.sections(data).size())), weight());
        stats1.addView(statCard("كل السجلات", String.valueOf(recs.length())), weight());
        stats1.addView(statCard("عناوين IP", String.valueOf(ips.size())), weight());
        box.addView(stats1);

        Button searchCust = primaryButton("🔎  بحث في العملاء بالاسم أو العنوان أو IP");
        searchCust.setOnClickListener(v -> { sideFilter = Store.TYPE_CUSTOMERS; showRecords("كل الأقسام"); });
        box.addView(searchCust);
        Button searchNet = primaryButton("🔎  بحث في الشبكة والمحطات");
        searchNet.setOnClickListener(v -> { sideFilter = Store.TYPE_NETWORK; showRecords("كل الأقسام"); });
        box.addView(searchNet);
        LinearLayout addRow = row();
        Button add = smallButton("＋ إضافة سجل");
        add.setOnClickListener(v -> showEdit(null));
        addRow.addView(add, weight());
        Button addSec = smallButton("＋ إضافة قسم جديد");
        addSec.setOnClickListener(v -> addSectionDialog());
        addRow.addView(addSec, weight());
        box.addView(addRow);

        List<JSONObject> recent = recentRecords();
        if (!recent.isEmpty()) {
            box.addView(sectionTitle("آخر السجلات المفتوحة"));
            for (JSONObject r : recent) box.addView(recordCard(r));
        }
        List<JSONObject> favs = new ArrayList<>();
        for (int i = 0; i < recs.length() && favs.size() < 5; i++) {
            JSONObject r = recs.optJSONObject(i);
            if (r.optBoolean("favorite")) favs.add(r);
        }
        if (!favs.isEmpty()) {
            box.addView(sectionTitle("المفضلة ⭐"));
            for (JSONObject r : favs) box.addView(recordCard(r));
        }
        String last = Store.prefs(this).getString("last_backup", null);
        box.addView(infoCard("النسخ الاحتياطي",
                Store.prefs(this).getBoolean("daily_backup", false)
                        ? "النسخ اليومي مفعّل" + (last == null ? "، ولم تتم أول نسخة بعد." : "، آخر نسخة: " + last)
                        : "النسخ اليومي غير مفعّل بعد. فعّله من قسم النسخ الاحتياطي واختر مجلد Google Drive."));
        setContentView(root);
    }

    private void showSide(String side) {
        sideFilter = side;
        screen = Store.TYPE_CUSTOMERS.equals(side) ? "customers" : "network";
        LinearLayout root = baseRoot(true);
        LinearLayout box = contentBox(root);
        boolean cust = Store.TYPE_CUSTOMERS.equals(side);
        box.addView(title(cust ? "👥 العملاء" : "📡 الشبكة والمحطات", 26, BLUE));
        JSONArray recs = Store.records(data);
        int total = 0;
        Set<String> sideIps = new HashSet<>();
        for (int i = 0; i < recs.length(); i++) {
            JSONObject r = recs.optJSONObject(i);
            if (side.equals(Store.sectionType(data, r.optString("section")))) {
                total++;
                JSONArray a = r.optJSONArray("ips");
                if (a != null) for (int j = 0; j < a.length(); j++) sideIps.add(a.optString(j));
            }
        }
        box.addView(centerText(total + (cust ? " عميل" : " سجل") + "  •  " + sideIps.size() + " عنوان IP", MUTED, 16));
        if (cust) {
            Button addSub = orangeButton("＋  إضافة مشترك جديد");
            addSub.setTextSize(19);
            addSub.setOnClickListener(v -> showAddSubscriber());
            box.addView(addSub);
        }
        Button search = primaryButton(cust ? "🔎  بحث في كل العملاء بالاسم أو العنوان أو IP" : "🔎  بحث في الأجهزة والمحطات");
        search.setOnClickListener(v -> { addressFilter = "كل العناوين"; query = ""; showRecords("كل الأقسام"); });
        box.addView(search);
        LinearLayout addRow = row();
        Button addSec = smallButton("＋ إضافة قسم جديد");
        addSec.setOnClickListener(v -> addSectionDialog());
        addRow.addView(addSec, weight());
        if (cust) {
            Button allCust = smallButton("👥 كل العملاء (" + total + ")");
            allCust.setOnClickListener(v -> { addressFilter = "كل العناوين"; query = ""; showRecords("كل الأقسام"); });
            addRow.addView(allCust, weight());
        }
        box.addView(addRow);

        if (cust) {
            // Each region separate, name exactly as written in Excel.
            List<Logic.Region> regions = customerRegions();
            box.addView(sectionTitle("المناطق (" + regions.size() + ") — اختر منطقة لعرض عملائها فقط"));
            LinearLayout gridRow = null;
            int col = 0;
            for (Logic.Region region : regions) {
                if (col == 0) { gridRow = row(); box.addView(gridRow); }
                final String regionName = region.name;
                LinearLayout card = compactCard();
                TextView regionTitle = centerText(regionName.isEmpty() ? "بدون منطقة مسجلة" : regionName, BLUE, 18);
                regionTitle.setTypeface(Typeface.DEFAULT_BOLD);
                card.addView(regionTitle);
                card.addView(centerText(region.count + " عميل", ORANGE, 14));
                card.setOnClickListener(v -> {
                    addressFilter = regionName.isEmpty() ? "بدون منطقة مسجلة" : regionName;
                    query = "";
                    showRecords("كل الأقسام");
                });
                gridRow.addView(card, weight());
                col = (col + 1) % 2;
            }
            if (col == 1 && gridRow != null) {
                // Fill the last row so cards keep equal width without empty space.
                android.view.View filler = new android.view.View(this);
                gridRow.addView(filler, weight());
            }
        }

        box.addView(sectionTitle(cust ? "أقسام العملاء" : "أقسام الشبكة والمحطات"));
        LinearLayout secRow = null;
        int secCol = 0;
        for (String sec : Store.sectionsByType(data, side)) {
            int count = 0;
            Set<String> ips = new HashSet<>();
            for (int i = 0; i < recs.length(); i++) {
                JSONObject r = recs.optJSONObject(i);
                if (sec.equals(r.optString("section"))) {
                    count++;
                    JSONArray a = r.optJSONArray("ips");
                    if (a != null) for (int j = 0; j < a.length(); j++) ips.add(a.optString(j));
                }
            }
            if (secCol == 0) { secRow = row(); box.addView(secRow); }
            LinearLayout card = compactCard();
            TextView secTitle = centerText(sec, BLUE, 17);
            secTitle.setTypeface(Typeface.DEFAULT_BOLD);
            card.addView(secTitle);
            card.addView(centerText(count + " سجل  •  " + ips.size() + " IP", MUTED, 13));
            card.setOnClickListener(v -> { addressFilter = "كل العناوين"; showRecords(sec); });
            secRow.addView(card, weight());
            secCol = (secCol + 1) % 2;
        }
        if (secCol == 1 && secRow != null) {
            android.view.View filler = new android.view.View(this);
            secRow.addView(filler, weight());
        }
        setContentView(root);
    }

    private void addSectionDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(10), dp(20), dp(10));
        EditText name = input("اسم القسم الجديد", false);
        box.addView(name);
        Spinner type = spinner(java.util.Arrays.asList("عملاء", "شبكة ومحطات"),
                Store.TYPE_CUSTOMERS.equals(sideFilter) ? "عملاء" : "شبكة ومحطات");
        box.addView(label("نوع القسم"));
        box.addView(type);
        new AlertDialog.Builder(this)
                .setTitle("إضافة قسم جديد")
                .setView(box)
                .setPositiveButton("إضافة", (d, w) -> {
                    String secName = name.getText().toString().trim();
                    if (secName.isEmpty()) { toast("اكتب اسم القسم"); return; }
                    if (Store.sections(data).contains(secName)) { toast("القسم موجود بالفعل"); return; }
                    String secType = "عملاء".equals(String.valueOf(type.getSelectedItem()))
                            ? Store.TYPE_CUSTOMERS : Store.TYPE_NETWORK;
                    try {
                        Store.addSection(data, secName, secType);
                        save();
                        toast("تمت إضافة قسم «" + secName + "»");
                        showSide(secType);
                    } catch (Exception e) { toast(e.getMessage()); }
                })
                .setNegativeButton("إلغاء", null)
                .show();
    }

    private void showRecords(String section) {
        screen = "records";
        sectionFilter = section;
        if (!"كل الأقسام".equals(section)) {
            sideFilter = Store.sectionType(data, section);
        }
        LinearLayout root = baseRoot(true);
        LinearLayout box = contentBox(root);
        boolean custSide = Store.TYPE_CUSTOMERS.equals(sideFilter);
        box.addView(title(custSide ? "👥 العملاء" : Store.TYPE_NETWORK.equals(sideFilter)
                ? "📡 الشبكة والمحطات" : "السجلات", 26, BLUE));
        if (custSide) {
            Button addSub = orangeButton("＋  إضافة مشترك جديد");
            addSub.setTextSize(18);
            addSub.setOnClickListener(v -> showAddSubscriber());
            box.addView(addSub);
        }

        EditText search = input(custSide
                ? "ابحث بالعنوان أو الاسم أو IP أو المحطة..."
                : "ابحث بالاسم أو IP أو العنوان أو المحطة...", false);
        search.setText(query);
        box.addView(search);

        List<String> sectionOptions = new ArrayList<>();
        sectionOptions.add("كل الأقسام");
        sectionOptions.addAll(Store.sectionsByType(data, sideFilter));
        if (!sectionOptions.contains(sectionFilter)) sectionFilter = "كل الأقسام";
        Spinner secSpinner = spinner(sectionOptions, sectionFilter);
        box.addView(label("القسم / المحطة"));
        box.addView(secSpinner);

        Spinner addressSpinner = null;
        if (custSide) {
            List<String> addressOptions = new ArrayList<>();
            addressOptions.add("كل العناوين");
            addressOptions.addAll(customerAddresses());
            addressOptions.add("بدون منطقة مسجلة");
            if (!addressOptions.contains(addressFilter)) addressFilter = "كل العناوين";
            addressSpinner = spinner(addressOptions, addressFilter);
            box.addView(label("المنطقة / العنوان — اختر موجودة أو اكتب منطقة جديدة فتظهر منفصلة"));
            box.addView(addressSpinner);
        }
        final Spinner addressSpinnerFinal = addressSpinner;

        List<String> typeOptions = new ArrayList<>();
        typeOptions.add("كل الأنواع");
        typeOptions.addAll(allTypes());
        if (!typeOptions.contains(typeFilter)) typeFilter = "كل الأنواع";
        Spinner typeSpinner = spinner(typeOptions, typeFilter);
        box.addView(label("النوع"));
        box.addView(typeSpinner);

        Spinner sortSpinner = spinner(java.util.Arrays.asList("أبجدي", "حسب القسم", "الأحدث تعديلًا"), sortMode);
        box.addView(label("الترتيب"));
        box.addView(sortSpinner);

        LinearLayout chips = row();
        chips.addView(chip("⭐ المفضلة", onlyFav, v -> { onlyFav = !onlyFav; showRecords(sectionFilter); }), weight());
        chips.addView(chip("🌐 له IP", onlyIp, v -> { onlyIp = !onlyIp; showRecords(sectionFilter); }), weight());
        chips.addView(chip("🔐 له باسورد", onlyPass, v -> { onlyPass = !onlyPass; showRecords(sectionFilter); }), weight());
        box.addView(chips);

        Button apply = primaryButton("بحث وتطبيق الفلاتر");
        box.addView(apply);
        Button add = orangeButton("＋  إضافة سجل جديد");
        add.setOnClickListener(v -> showEdit(null));
        box.addView(add);

        LinearLayout results = new LinearLayout(this);
        results.setOrientation(LinearLayout.VERTICAL);
        box.addView(results);

        Runnable render = () -> {
            query = search.getText().toString().trim();
            sectionFilter = String.valueOf(secSpinner.getSelectedItem());
            if (addressSpinnerFinal != null) {
                addressFilter = String.valueOf(addressSpinnerFinal.getSelectedItem());
            }
            typeFilter = String.valueOf(typeSpinner.getSelectedItem());
            sortMode = String.valueOf(sortSpinner.getSelectedItem());
            results.removeAllViews();
            List<JSONObject> list = filteredRecords();
            results.addView(text((custSide && !"كل العناوين".equals(addressFilter)
                            ? "منطقة «" + addressFilter + "» — " : "")
                    + "النتيجة: " + list.size() + (custSide ? " عميل" : " سجل")
                    + (custSide && (!query.isEmpty() || !"كل العناوين".equals(addressFilter))
                        ? " — بكل بياناتهم" : ""), 16, MUTED, true));
            int shown = 0;
            for (JSONObject r : list) {
                if (shown++ >= 150) {
                    results.addView(infoCard("تنبيه", "يتم عرض أول 150 نتيجة فقط. ضيّق البحث أو الفلاتر لرؤية الباقي."));
                    break;
                }
                results.addView(recordCard(r));
            }
            if (list.isEmpty()) results.addView(infoCard("لا توجد نتائج", "جرّب كلمة بحث أخرى أو غيّر الفلاتر."));
        };
        apply.setOnClickListener(v -> render.run());
        search.setOnEditorActionListener((v, actionId, event) -> { render.run(); return true; });
        AdapterView.OnItemSelectedListener listener = new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) { render.run(); }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        };
        secSpinner.setOnItemSelectedListener(listener);
        if (addressSpinner != null) addressSpinner.setOnItemSelectedListener(listener);
        typeSpinner.setOnItemSelectedListener(listener);
        sortSpinner.setOnItemSelectedListener(listener);
        render.run();
        setContentView(root);
    }

    private void showDetail(String id) {
        JSONObject rec = findRecord(id);
        if (rec == null) { showRecords(sectionFilter); return; }
        screen = "detail";
        currentId = id;
        rememberRecent(id);
        LinearLayout root = baseRoot(true);
        LinearLayout box = contentBox(root);
        Button back = smallButton("‹ رجوع للسجلات");
        back.setOnClickListener(v -> showRecords(sectionFilter));
        box.addView(back);
        box.addView(title(displayTitle(rec), 25, BLUE));
        box.addView(centerText(rec.optString("section"), ORANGE, 17));
        if (Store.isCustomerSection(data, rec.optString("section"))
                && customerName(rec).isEmpty()) {
            box.addView(centerText("إسم العميل: بدون اسم مسجل", ORANGE, 16));
        }

        LinearLayout actions = row();
        Button fav = smallButton(rec.optBoolean("favorite") ? "⭐ في المفضلة" : "☆ مفضلة");
        fav.setOnClickListener(v -> {
            try {
                rec.put("favorite", !rec.optBoolean("favorite"));
                save();
                showDetail(id);
            } catch (Exception e) { toast(e.getMessage()); }
        });
        Button edit = smallButton("✏️ تعديل");
        edit.setOnClickListener(v -> showEdit(rec));
        Button share = smallButton("مشاركة");
        share.setOnClickListener(v -> shareRecord(rec));
        Button del = smallButton("حذف");
        del.setTextColor(Color.rgb(183, 28, 28));
        del.setOnClickListener(v -> confirmDelete(rec));
        actions.addView(fav, weight());
        actions.addView(edit, weight());
        actions.addView(share, weight());
        actions.addView(del, weight());
        box.addView(actions);

        JSONArray fields = rec.optJSONArray("fields");
        if (fields != null) {
            for (int i = 0; i < fields.length(); i++) {
                JSONObject f = fields.optJSONObject(i);
                box.addView(fieldCard(rec, f, i));
            }
        }
        setContentView(root);
    }

    private View fieldCard(JSONObject rec, JSONObject f, int index) {
        String key = f.optString("k");
        String value = f.optString("v");
        boolean password = Store.isPasswordField(key);
        String revealKey = rec.optString("id") + ":" + index;
        LinearLayout card = card();
        card.addView(text(key, 15, ORANGE, true));
        TextView val = text(password && !revealed.contains(revealKey) ? "••••••••" : value, 19, INK, false);
        val.setTextIsSelectable(true);
        card.addView(val);

        LinearLayout actions = row();
        Button copy = smallButton("نسخ");
        copy.setOnClickListener(v -> copyText(key, value));
        actions.addView(copy, weight());
        if (password) {
            Button show = smallButton(revealed.contains(revealKey) ? "إخفاء" : "إظهار");
            show.setOnClickListener(v -> {
                if (revealed.contains(revealKey)) revealed.remove(revealKey);
                else revealed.add(revealKey);
                showDetail(rec.optString("id"));
            });
            actions.addView(show, weight());
        }
        card.addView(actions);

        List<String> ips = Store.extractIps(value);
        for (String ip : ips) {
            Button open = primaryButton("🌐  فتح " + ip + " في المتصفح");
            open.setOnClickListener(v -> openUrl("http://" + ip));
            open.setOnLongClickListener(v -> { ipOptions(ip); return true; });
            card.addView(open);
        }
        String trimmed = value.trim();
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            Button open = primaryButton("🌐  فتح الرابط في المتصفح");
            open.setOnClickListener(v -> openUrl(trimmed.split("\\s+")[0]));
            card.addView(open);
        }
        return card;
    }

    // ---------------- Add subscriber ----------------
    private void showAddSubscriber() {
        screen = "addsub";
        sideFilter = Store.TYPE_CUSTOMERS;
        LinearLayout root = baseRoot(true);
        LinearLayout box = contentBox(root);
        box.addView(title("➕ إضافة مشترك جديد", 26, BLUE));
        box.addView(centerText("سيُحفظ المشترك في قاعدة بيانات العملاء ويظهر فورًا في البحث والنسخ الاحتياطي.", MUTED, 15));

        List<String> custSections = Store.sectionsByType(data, Store.TYPE_CUSTOMERS);
        if (custSections.isEmpty()) custSections.add("العملاء");
        Spinner secSpinner = spinner(custSections, custSections.get(0));
        box.addView(label("قسم العملاء"));
        box.addView(secSpinner);

        EditText name = input("إسم العميل *", false);
        box.addView(label("إسم العميل"));
        box.addView(name);

        EditText address = input("العنوان / المنطقة * (مثال: اسم القرية أو الحي)", false);
        box.addView(label("العنوان / المنطقة"));
        box.addView(address);
        List<String> addresses = customerAddresses();
        if (!addresses.isEmpty()) {
            List<String> addrOptions = new ArrayList<>();
            addrOptions.add("اختر منطقة موجودة كما هي مكتوبة...");
            addrOptions.addAll(addresses);
            Spinner addrSpinner = spinner(addrOptions, addrOptions.get(0));
            addrSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                @Override public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                    if (pos > 0) address.setText(addrOptions.get(pos));
                }
                @Override public void onNothingSelected(AdapterView<?> parent) {}
            });
            box.addView(addrSpinner);
        }

        EditText station = input("المحطه", false);
        box.addView(label("المحطه"));
        box.addView(station);
        List<String> stations = customerFieldValues("المحطه");
        if (!stations.isEmpty()) {
            List<String> stOptions = new ArrayList<>();
            stOptions.add("اختر محطة موجودة...");
            stOptions.addAll(stations);
            Spinner stSpinner = spinner(stOptions, stOptions.get(0));
            stSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                @Override public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                    if (pos > 0) station.setText(stOptions.get(pos));
                }
                @Override public void onNothingSelected(AdapterView<?> parent) {}
            });
            box.addView(stSpinner);
        }

        EditText receiverType = input("نوع اللاقط", false);
        box.addView(label("نوع اللاقط"));
        box.addView(receiverType);
        // Broadband username prefix: tota / MAN auto-serial, or manual.
        final String[] prefixOptions = {
                "tota — رقم تلقائي بالتسلسل",
                "MAN — رقم تلقائي بالتسلسل",
                "يدوي / بدون توليد"};
        Spinner prefixSpinner = spinner(java.util.Arrays.asList(prefixOptions), prefixOptions[0]);
        box.addView(label("بادئة اسم مستخدم البرودباند"));
        box.addView(prefixSpinner);
        EditText broadband = input("برودباند - user", false);
        box.addView(label("برودباند - user"));
        box.addView(broadband);
        TextView userNote = text("", 14, ORANGE, false);
        box.addView(userNote);
        // Track manual edits so switching prefix does not overwrite them.
        final boolean[] userManual = {false};
        final boolean[] userProgrammatic = {false};
        final String[] lastGenerated = {""};
        Runnable generateUser = () -> {
            int pos = prefixSpinner.getSelectedItemPosition();
            if (pos >= 2) {
                userNote.setText("وضع يدوي: اكتب اسم مستخدم البرودباند بنفسك، "
                        + "وسيتم فحص التكرار عند الحفظ.");
                return;
            }
            String prefix = pos == 1 ? "MAN" : "tota";
            Logic.UsernameSuggestion sug =
                    Logic.suggestNextUsername(allCustomerUsernames(), prefix);
            userProgrammatic[0] = true;
            broadband.setText(sug.username);
            userProgrammatic[0] = false;
            lastGenerated[0] = sug.username;
            userManual[0] = false;
            userNote.setText(sug.note + " — تقدر تعدّله يدويًا قبل الحفظ.");
        };
        broadband.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(android.text.Editable e) {
                if (userProgrammatic[0]) return;
                userManual[0] = !e.toString().trim().equals(lastGenerated[0]);
                if (userManual[0]) {
                    userNote.setText("تم تعديل اليوزر يدويًا، فلن يتغير عند تبديل البادئة. "
                            + "اضغط «توليد الرقم التالي» لو عاوز رقمًا تلقائيًا.");
                }
            }
        });
        prefixSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                if (pos >= 2) {
                    userNote.setText("وضع يدوي: اكتب اسم مستخدم البرودباند بنفسك، "
                            + "وسيتم فحص التكرار عند الحفظ.");
                } else if (!userManual[0]) {
                    generateUser.run();
                } else {
                    userNote.setText("اليوزر معدّل يدويًا فلم يتغير. "
                            + "اضغط «توليد الرقم التالي» لتوليد رقم بالبادئة المختارة.");
                }
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
        Button generateBtn = smallButton("🔢 توليد الرقم التالي");
        generateBtn.setOnClickListener(v -> {
            if (prefixSpinner.getSelectedItemPosition() >= 2) {
                toast("اختر بادئة tota أو MAN أولًا");
                return;
            }
            generateUser.run();
        });
        box.addView(generateBtn);
        generateUser.run();

        EditText ipLocal = input("IP LOCAL (يُقترح تلقائيًا)", false);
        ipLocal.setInputType(InputType.TYPE_CLASS_TEXT);
        box.addView(label("IP LOCAL — تلقائي بالتسلسل بعد آخر عميل من نفس العنوان"));
        box.addView(ipLocal);
        TextView ipNote = text("", 14, ORANGE, false);
        box.addView(ipNote);
        Runnable suggest = () -> {
            Logic.IpSuggestion sug = suggestIpFor(address.getText().toString(), station.getText().toString());
            if (sug.ip != null) ipLocal.setText(sug.ip);
            ipNote.setText(sug.note == null ? "" : sug.note);
        };
        Button suggestBtn = smallButton("🔢 اقتراح IP تلقائي من نفس العنوان");
        suggestBtn.setOnClickListener(v -> suggest.run());
        box.addView(suggestBtn);
        android.text.TextWatcher watcher = new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(android.text.Editable e) { suggest.run(); }
        };
        address.addTextChangedListener(watcher);
        station.addTextChangedListener(watcher);

        EditText receiverIp = input("ip اللاقط", false);
        box.addView(label("ip اللاقط"));
        box.addView(receiverIp);
        EditText receiverUser = input("بيانات اللاقط - user", false);
        box.addView(label("بيانات اللاقط - user"));
        box.addView(receiverUser);
        EditText receiverPass = input("بيانات اللاقط - pass", true);
        box.addView(label("بيانات اللاقط - pass"));
        box.addView(receiverPass);
        EditText carrier = input("الجهاز الناقل", false);
        box.addView(label("الجهاز الناقل"));
        box.addView(carrier);
        EditText notes = input("ملاحظات", false);
        box.addView(label("ملاحظات"));
        box.addView(notes);

        Button saveBtn = orangeButton("💾 حفظ المشترك في قاعدة العملاء");
        saveBtn.setTextSize(18);
        saveBtn.setOnClickListener(v -> {
            try {
                String custName = name.getText().toString().trim();
                String addr = address.getText().toString().trim();
                if (custName.isEmpty()) { toast("اكتب إسم العميل"); return; }
                if (addr.isEmpty()) { toast("اكتب العنوان / المنطقة"); return; }
                String ip = ipLocal.getText().toString().trim();
                if (!ip.isEmpty() && !Logic.validIp(ip)) { toast("IP LOCAL غير صحيح"); return; }
                String rip = receiverIp.getText().toString().trim();
                if (!rip.isEmpty() && !Logic.validIp(rip)) { toast("ip اللاقط غير صحيح"); return; }
                String bbUser = broadband.getText().toString().trim();
                if (!bbUser.isEmpty()
                        && Logic.usernameTaken(allCustomerUsernames(), bbUser)) {
                    new AlertDialog.Builder(this)
                            .setTitle("تنبيه: اسم مستخدم مكرر")
                            .setMessage("اسم مستخدم البرودباند «" + bbUser
                                    + "» مستخدم بالفعل لعميل آخر، فلم يتم الحفظ.\n\n"
                                    + "ولّد الرقم التالي بالتسلسل أو عدّل اليوزر يدويًا.")
                            .setPositiveButton("توليد الرقم التالي", (d, w) -> {
                                String[] parsed = Logic.parseSerialUsername(bbUser, null);
                                if (parsed != null) {
                                    prefixSpinner.setSelection(
                                            parsed[0].equalsIgnoreCase("man") ? 1 : 0);
                                } else if (prefixSpinner.getSelectedItemPosition() >= 2) {
                                    prefixSpinner.setSelection(0);
                                }
                                generateUser.run();
                            })
                            .setNegativeButton("رجوع للتعديل", null)
                            .show();
                    return;
                }

                JSONObject rec = new JSONObject();
                rec.put("id", UUID.randomUUID().toString());
                rec.put("favorite", false);
                rec.put("title", custName);
                rec.put("section", String.valueOf(secSpinner.getSelectedItem()));
                rec.put("kind", Store.TYPE_CUSTOMERS);
                JSONArray fields = new JSONArray();
                addFieldIf(fields, "إسم العميل", custName);
                addFieldIf(fields, "العنوان", addr);
                addFieldIf(fields, "نوع اللاقط", receiverType.getText().toString());
                addFieldIf(fields, "برودباند - user", bbUser);
                addFieldIf(fields, "IP LOCAL", ip);
                addFieldIf(fields, "ip اللاقط", rip);
                addFieldIf(fields, "بيانات اللاقط - user", receiverUser.getText().toString());
                addFieldIf(fields, "بيانات اللاقط - pass", receiverPass.getText().toString());
                addFieldIf(fields, "المحطه", station.getText().toString());
                addFieldIf(fields, "الجهاز الناقل", carrier.getText().toString());
                addFieldIf(fields, "ملاحظات", notes.getText().toString());
                rec.put("fields", fields);
                rec.put("updated", System.currentTimeMillis());
                Store.refreshIps(rec);

                List<String> dup = duplicateIps(rec);
                Runnable commit = () -> {
                    try {
                        Store.records(data).put(rec);
                        save();
                        toast("تمت إضافة المشترك «" + custName + "»" + (ip.isEmpty() ? "" : " بـIP " + ip));
                        showDetail(rec.optString("id"));
                    } catch (Exception e) { toast("تعذر الحفظ: " + e.getMessage()); }
                };
                if (!dup.isEmpty()) {
                    new AlertDialog.Builder(this)
                            .setTitle("تنبيه: IP مكرر")
                            .setMessage("عناوين IP التالية مستخدمة بالفعل:\n" + String.join("\n", dup)
                                    + "\n\nهل تريد الحفظ رغم التكرار؟")
                            .setPositiveButton("حفظ رغم التكرار", (d, w) -> commit.run())
                            .setNegativeButton("رجوع للتعديل", null)
                            .show();
                } else {
                    commit.run();
                }
            } catch (Exception e) {
                toast("تعذر الحفظ: " + e.getMessage());
            }
        });
        box.addView(saveBtn);
        Button cancel = smallButton("إلغاء");
        cancel.setOnClickListener(v -> showSide(Store.TYPE_CUSTOMERS));
        box.addView(cancel);
        setContentView(root);
    }

    private void addFieldIf(JSONArray fields, String key, String value) throws Exception {
        String v = value == null ? "" : value.trim();
        if (!v.isEmpty()) fields.put(new JSONObject().put("k", key).put("v", v));
    }

    /**
     * Sequential IP suggestion: same address first (then same station),
     * dominant /24 range, highest used last octet + 1, skipping used IPs.
     */
    private Logic.IpSuggestion suggestIpFor(String address, String station) {
        Set<String> allUsed = new HashSet<>();
        List<String> sameAddress = new ArrayList<>();
        List<String> sameStation = new ArrayList<>();
        JSONArray recs = Store.records(data);
        for (int i = 0; i < recs.length(); i++) {
            JSONObject r = recs.optJSONObject(i);
            JSONArray ips = r.optJSONArray("ips");
            if (ips != null) for (int j = 0; j < ips.length(); j++) allUsed.add(ips.optString(j));
            boolean cust = Store.isCustomerSection(data, r.optString("section"));
            String recAddress = fieldValue(r, "العنوان");
            String recStation = fieldValue(r, "المحطه");
            if (recStation.isEmpty()) recStation = r.optString("section");
            boolean addrMatch = cust && Logic.samePlaceExact(recAddress, address);
            boolean stationMatch = Logic.samePlaceExact(recStation, station)
                    && (cust || !fieldValue(r, "الاسم").isEmpty());
            if (!addrMatch && !stationMatch) continue;
            // Preferred IP fields first, then every IP on the record.
            List<String> pool = new ArrayList<>();
            for (String key : new String[]{"IP LOCAL", "IP"}) {
                pool.addAll(Store.extractIps(fieldValue(r, key)));
            }
            if (pool.isEmpty() && ips != null) {
                for (int j = 0; j < ips.length(); j++) pool.add(ips.optString(j));
            }
            if (addrMatch) sameAddress.addAll(pool);
            else sameStation.addAll(pool);
        }
        List<String> pool = !sameAddress.isEmpty() ? sameAddress : sameStation;
        return Logic.suggestNextIp(pool, allUsed);
    }

    private void showEdit(JSONObject existing) {
        screen = "edit";
        LinearLayout root = baseRoot(true);
        LinearLayout box = contentBox(root);
        box.addView(title(existing == null ? "إضافة سجل جديد" : "تعديل سجل", 25, BLUE));
        EditText titleInput = input("اسم السجل / الجهاز / العميل", false);
        if (existing != null) titleInput.setText(existing.optString("title"));
        box.addView(label("الاسم"));
        box.addView(titleInput);

        List<String> secs = Store.sections(data);
        List<String> sideSecs = Store.sectionsByType(data, sideFilter);
        String currentSec = existing == null
                ? ("كل الأقسام".equals(sectionFilter)
                    ? (sideSecs.isEmpty() ? secs.get(0) : sideSecs.get(0)) : sectionFilter)
                : existing.optString("section");
        Spinner secSpinner = spinner(secs, currentSec);
        box.addView(label("القسم / المحطة"));
        box.addView(secSpinner);
        EditText newSection = input("أو اكتب قسمًا جديدًا (اختياري)", false);
        box.addView(newSection);
        Spinner newSectionType = spinner(java.util.Arrays.asList("عملاء", "شبكة ومحطات"),
                Store.TYPE_CUSTOMERS.equals(sideFilter) ? "عملاء" : "شبكة ومحطات");
        box.addView(label("نوع القسم الجديد (إن كتبت قسمًا جديدًا)"));
        box.addView(newSectionType);

        boolean customerRecord = Store.isCustomerSection(data, currentSec)
                || Store.TYPE_CUSTOMERS.equals(sideFilter);
        Spinner regionSpinner = null;
        if (customerRecord) {
            List<String> regionOptions = new ArrayList<>();
            regionOptions.add("اختر منطقة موجودة كما هي مكتوبة...");
            regionOptions.addAll(customerAddresses());
            regionSpinner = spinner(regionOptions, regionOptions.get(0));
            box.addView(label("المنطقة / العنوان — أو اكتبه في حقل «العنوان» بالأسفل كمنطقة جديدة"));
            box.addView(regionSpinner);
        }
        final Spinner regionSpinnerFinal = regionSpinner;

        box.addView(sectionTitle("الحقول"));
        LinearLayout fieldsBox = new LinearLayout(this);
        fieldsBox.setOrientation(LinearLayout.VERTICAL);
        box.addView(fieldsBox);
        List<EditText[]> fieldRows = new ArrayList<>();
        Runnable addRowEmpty = () -> addFieldRow(fieldsBox, fieldRows, "", "");
        if (existing != null && existing.optJSONArray("fields") != null) {
            JSONArray fields = existing.optJSONArray("fields");
            for (int i = 0; i < fields.length(); i++) {
                JSONObject f = fields.optJSONObject(i);
                addFieldRow(fieldsBox, fieldRows, f.optString("k"), f.optString("v"));
            }
        } else {
            addFieldRow(fieldsBox, fieldRows, "IP", "");
            addFieldRow(fieldsBox, fieldRows, "user", "");
            addFieldRow(fieldsBox, fieldRows, "pass", "");
            addFieldRow(fieldsBox, fieldRows, "ملاحظات", "");
        }
        if (regionSpinnerFinal != null) {
            regionSpinnerFinal.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                @Override public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                    if (pos <= 0) return;
                    String region = String.valueOf(parent.getItemAtPosition(pos));
                    for (EditText[] pair : fieldRows) {
                        if ("العنوان".equals(pair[0].getText().toString().trim())) {
                            pair[1].setText(region);
                            return;
                        }
                    }
                    addFieldRow(fieldsBox, fieldRows, "العنوان", region);
                }
                @Override public void onNothingSelected(AdapterView<?> parent) {}
            });
        }
        Button addField = smallButton("＋ إضافة حقل");
        addField.setOnClickListener(v -> addRowEmpty.run());
        box.addView(addField);

        Button saveBtn = primaryButton("حفظ السجل");
        saveBtn.setOnClickListener(v -> {
            try {
                String title = titleInput.getText().toString().trim();
                if (title.isEmpty()) { toast("اكتب اسم السجل"); return; }
                String sec = newSection.getText().toString().trim();
                if (sec.isEmpty()) sec = String.valueOf(secSpinner.getSelectedItem());
                JSONArray fields = new JSONArray();
                for (EditText[] pair : fieldRows) {
                    String k = pair[0].getText().toString().trim();
                    String val = pair[1].getText().toString().trim();
                    if (!k.isEmpty() && !val.isEmpty()) {
                        fields.put(new JSONObject().put("k", k).put("v", val));
                    }
                }
                JSONObject rec = existing == null ? new JSONObject() : existing;
                if (existing == null) {
                    rec.put("id", UUID.randomUUID().toString());
                    rec.put("favorite", false);
                }
                rec.put("title", title);
                rec.put("section", sec);
                final String sectionName = sec;
                rec.put("fields", fields);
                rec.put("updated", System.currentTimeMillis());
                Store.refreshIps(rec);

                List<String> dup = duplicateIps(rec);
                Runnable commit = () -> {
                    try {
                        if (existing == null) Store.records(data).put(rec);
                        Store.addSection(data, sectionName,
                                Store.sections(data).contains(sectionName)
                                        ? Store.sectionType(data, sectionName)
                                        : ("عملاء".equals(String.valueOf(newSectionType.getSelectedItem()))
                                            ? Store.TYPE_CUSTOMERS : Store.TYPE_NETWORK));
                        save();
                        toast("تم الحفظ");
                        showDetail(rec.optString("id"));
                    } catch (Exception e) { toast("تعذر الحفظ: " + e.getMessage()); }
                };
                if (!dup.isEmpty()) {
                    new AlertDialog.Builder(this)
                            .setTitle("تنبيه: IP مكرر")
                            .setMessage("عناوين IP التالية موجودة في سجلات أخرى:\n" + String.join("\n", dup)
                                    + "\n\nهل تريد الحفظ رغم التكرار؟")
                            .setPositiveButton("حفظ رغم التكرار", (d, w) -> commit.run())
                            .setNegativeButton("رجوع للتعديل", null)
                            .show();
                } else {
                    commit.run();
                }
            } catch (Exception e) {
                toast("تعذر الحفظ: " + e.getMessage());
            }
        });
        box.addView(saveBtn);
        Button cancel = smallButton("إلغاء");
        cancel.setOnClickListener(v -> {
            if (existing == null) showRecords(sectionFilter);
            else showDetail(existing.optString("id"));
        });
        box.addView(cancel);
        setContentView(root);
    }

    private void addFieldRow(LinearLayout parent, List<EditText[]> rows, String k, String v) {
        LinearLayout card = card();
        EditText key = input("اسم الحقل", false);
        key.setText(k);
        EditText val = input("القيمة", false);
        val.setText(v);
        if (Store.isPasswordField(k)) {
            val.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        }
        card.addView(key);
        card.addView(val);
        Button remove = smallButton("حذف هذا الحقل");
        EditText[] pair = new EditText[]{key, val};
        rows.add(pair);
        remove.setOnClickListener(x -> {
            parent.removeView(card);
            rows.remove(pair);
        });
        card.addView(remove);
        parent.addView(card);
    }

    private void showBackup() {
        screen = "backup";
        LinearLayout root = baseRoot(true);
        LinearLayout box = contentBox(root);
        box.addView(title("النسخ الاحتياطي والأمان", 25, BLUE));
        String tree = Store.prefs(this).getString("backup_tree", null);
        boolean daily = Store.prefs(this).getBoolean("daily_backup", false);
        String last = Store.prefs(this).getString("last_backup", null);
        String error = Store.prefs(this).getString("last_backup_error", null);
        boolean excel = Store.excelBackup(this);
        box.addView(infoCard("حالة النسخ اليومي",
                (daily ? "مفعّل، ويعمل تقريبًا الساعة 2 فجرًا كل يوم." : "غير مفعّل.")
                        + "\nصيغة النسخة: " + (excel ? "Excel (.xlsx) — ورقة لكل قسم/محطة" : "مشفرة (.totabk)")
                        + "\nالمجلد: " + (tree == null ? "لم يتم اختياره" : "تم اختياره")
                        + "\nآخر نسخة ناجحة: " + (last == null ? "لا توجد بعد" : last)
                        + (error == null ? "" : "\nآخر خطأ: " + error)));

        box.addView(sectionTitle("صيغة النسخة الاحتياطية"));
        LinearLayout formatRow = row();
        formatRow.addView(chip("📊 Excel", excel, v -> {
            Store.prefs(this).edit().putString("backup_format", "xlsx").apply();
            showBackup();
        }), weight());
        formatRow.addView(chip("🔐 مشفرة", !excel, v -> {
            Store.prefs(this).edit().putString("backup_format", "encrypted").apply();
            showBackup();
        }), weight());
        box.addView(formatRow);
        if (excel) {
            box.addView(infoCard("⚠️ تنبيه أمان — ملف Excel غير مشفر",
                    "نسخة Excel تحتوي كل البيانات بما فيها كلمات المرور بنص واضح. لا تشاركها مع أي شخص، "
                            + "واحفظها في مجلد Google Drive خاص بحسابك فقط. لو أردت حماية أقوى اختر الصيغة المشفرة."));
        }

        box.addView(infoCard("النسخ على Google Drive",
                "اضغط «اختيار مجلد النسخ»، ثم اختر Google Drive من منتقي ملفات أندرويد إن ظهر، واختر أو أنشئ مجلدًا للنسخ. "
                        + "سيكتب التطبيق ملف " + (excel ? "Excel" : "مشفرًا") + " بتاريخ اليوم داخل هذا المجلد. قد يؤخر أندرويد التشغيل في الخلفية حسب البطارية، لذلك يظهر وقت آخر نسخة ناجحة هنا."));

        Button choose = primaryButton("اختيار مجلد النسخ / Google Drive");
        choose.setOnClickListener(v -> {
            suppressLock = true;
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            startActivityForResult(intent, REQ_TREE);
        });
        box.addView(choose);

        Button toggleDaily = orangeButton(daily ? "إيقاف النسخ اليومي" : "تفعيل النسخ اليومي");
        toggleDaily.setOnClickListener(v -> {
            if (daily) {
                Store.prefs(this).edit().putBoolean("daily_backup", false).apply();
                Store.scheduleDaily(this);
                showBackup();
            } else if (tree == null) {
                toast("اختر مجلد النسخ أولًا");
            } else if (Store.excelBackup(this)) {
                Store.prefs(this).edit().putBoolean("daily_backup", true).apply();
                Store.scheduleDaily(this);
                toast("تم تفعيل النسخ اليومي Excel");
                showBackup();
            } else {
                askBackupPassword(true, pw -> {
                    try {
                        Store.setBackupPassword(this, pw);
                        Store.prefs(this).edit().putBoolean("daily_backup", true).apply();
                        Store.scheduleDaily(this);
                        toast("تم تفعيل النسخ اليومي");
                        showBackup();
                    } catch (Exception e) { toast(e.getMessage()); }
                });
            }
        });
        box.addView(toggleDaily);

        Button now = primaryButton("نسخ احتياطي فوري الآن");
        now.setOnClickListener(v -> {
            if (tree == null) { toast("اختر مجلد النسخ أولًا"); return; }
            if (Store.excelBackup(this)) {
                runBackupNow();
            } else if (Store.backupPassword(this) == null) {
                askBackupPassword(true, pw -> {
                    try {
                        Store.setBackupPassword(this, pw);
                        runBackupNow();
                    } catch (Exception e) { toast(e.getMessage()); }
                });
            } else {
                runBackupNow();
            }
        });
        box.addView(now);

        Button exportExcel = primaryButton("📊 تصدير نسخة Excel إلى ملف");
        exportExcel.setOnClickListener(v -> {
            suppressLock = true;
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            intent.setType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
            intent.putExtra(Intent.EXTRA_TITLE, Store.excelBackupFileName());
            startActivityForResult(intent, REQ_EXPORT_XLSX);
        });
        box.addView(exportExcel);

        Button shareExcel = smallButton("مشاركة نسخة Excel");
        shareExcel.setOnClickListener(v -> shareExcelBackup());
        box.addView(shareExcel);

        Button export = smallButton("تصدير نسخة مشفرة إلى ملف");
        export.setOnClickListener(v -> askBackupPassword(false, pw -> {
            try {
                Store.setBackupPassword(this, pw);
                suppressLock = true;
                Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                intent.setType("application/octet-stream");
                intent.putExtra(Intent.EXTRA_TITLE, Store.backupFileName());
                startActivityForResult(intent, REQ_EXPORT);
            } catch (Exception e) { toast(e.getMessage()); }
        }));
        box.addView(export);

        Button share = smallButton("مشاركة نسخة مشفرة");
        share.setOnClickListener(v -> askBackupPassword(false, pw -> shareBackup(pw)));
        box.addView(share);

        Button importBtn = smallButton("استيراد / استعادة نسخة احتياطية");
        importBtn.setOnClickListener(v -> {
            suppressLock = true;
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.setType("*/*");
            startActivityForResult(intent, REQ_IMPORT);
        });
        box.addView(importBtn);

        box.addView(sectionTitle("الأمان"));
        boolean bioAvailable = BiometricHelper.isAvailable(this);
        boolean bioOn = Store.prefs(this).getBoolean("biometric_enabled", false);
        box.addView(infoCard("الدخول بالبصمة",
                bioAvailable
                        ? (bioOn ? "مفعّل: يمكنك فتح التطبيق ببصمتك، ويبقى PIN بديلًا احتياطيًا عند فشل البصمة."
                                 : "جهازك يدعم البصمة. فعّلها لفتح التطبيق ببصمتك بدل كتابة PIN كل مرة، ويبقى PIN احتياطيًا.")
                        : "البصمة غير متاحة أو غير مفعّلة على هذا الجهاز، لذلك يبقى الدخول بـPIN."));
        if (bioAvailable) {
            Button bioToggle = orangeButton(bioOn ? "إيقاف الدخول بالبصمة" : "👆 تفعيل الدخول بالبصمة");
            bioToggle.setOnClickListener(v -> {
                if (bioOn) {
                    Store.prefs(this).edit().putBoolean("biometric_enabled", false).apply();
                    toast("تم إيقاف الدخول بالبصمة");
                    showBackup();
                } else {
                    BiometricHelper.authenticate(this, new BiometricHelper.Callback() {
                        @Override public void onSuccess() {
                            Store.prefs(MainActivity.this).edit()
                                    .putBoolean("biometric_enabled", true).apply();
                            toast("تم تفعيل الدخول بالبصمة");
                            showBackup();
                        }
                        @Override public void onError(String message) {
                            toast("لم يتم التفعيل: " + message);
                        }
                    });
                }
            });
            box.addView(bioToggle);
        }
        Button changePin = smallButton("تغيير رقم PIN");
        changePin.setOnClickListener(v -> changePinDialog());
        box.addView(changePin);
        Button lock = smallButton("قفل التطبيق الآن");
        lock.setOnClickListener(v -> {
            unlocked = false;
            revealed.clear();
            showLogin();
        });
        box.addView(lock);
        box.addView(infoCard("حدود الحماية",
                "البيانات المحلية مشفرة بمفتاح Android Keystore. نسخة Excel غير مشفرة وتحتوي كلمات المرور، فاحفظها في مجلد خاص ولا تشاركها؛ والصيغة المشفرة متاحة كخيار. "
                        + "لكن ملف APK نفسه يحتوي بيانات بداية حساسة مشفرة تشفيرًا مضمّنًا، فلا تشاركه. "
                        + "من يملك APK ويعرف PIN أو يفك التطبيق قد يصل إلى البيانات. التوقيع الحالي Debug للتجربة وليس للنشر على متجر."));
        setContentView(root);
    }

    // ---------------- Actions ----------------
    private void runBackupNow() {
        toast("جارٍ عمل النسخة...");
        new Thread(() -> {
            try {
                String name = Store.writeDailyBackup(this);
                runOnUiThread(() -> {
                    toast("تم حفظ النسخة: " + name);
                    if ("backup".equals(screen)) showBackup();
                });
            } catch (Exception e) {
                runOnUiThread(() -> toast("فشل النسخ: " + e.getMessage()));
            }
        }).start();
    }

    private interface PasswordCallback { void run(String pw); }

    private void askBackupPassword(boolean setting, PasswordCallback cb) {
        String saved = Store.backupPassword(this);
        if (!setting && saved != null) {
            cb.run(saved);
            return;
        }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(10), dp(20), dp(10));
        EditText pw = input("كلمة مرور النسخة الاحتياطية", true);
        EditText confirm = input("تأكيد كلمة المرور", true);
        box.addView(pw);
        box.addView(confirm);
        box.addView(text("احفظها جيدًا؛ بدونها لا يمكن استعادة النسخة المشفرة.", ORANGE, 14, false));
        new AlertDialog.Builder(this)
                .setTitle("كلمة مرور النسخ الاحتياطي")
                .setView(box)
                .setPositiveButton("متابعة", (d, w) -> {
                    String p = pw.getText().toString();
                    if (p.length() < 6) { toast("كلمة المرور 6 أحرف على الأقل"); return; }
                    if (!p.equals(confirm.getText().toString())) { toast("التأكيد غير مطابق"); return; }
                    cb.run(p);
                })
                .setNegativeButton("إلغاء", null)
                .show();
    }

    private void shareBackup(String pw) {
        try {
            Store.setBackupPassword(this, pw);
            File f = new File(getCacheDir(), "totanet-backup.totabk");
            try (FileOutputStream out = new FileOutputStream(f)) {
                out.write(Store.makeBackup(data, pw));
            }
            Uri uri = Uri.parse("content://net.tota.admin.files/" + Store.backupFileName());
            Intent intent = new Intent(Intent.ACTION_SEND);
            intent.setType("application/octet-stream");
            intent.putExtra(Intent.EXTRA_STREAM, uri);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            suppressLock = true;
            startActivity(Intent.createChooser(intent, "مشاركة النسخة الاحتياطية المشفرة"));
        } catch (Exception e) {
            toast("تعذرت المشاركة: " + e.getMessage());
        }
    }

    private void shareExcelBackup() {
        try {
            File f = new File(getCacheDir(), "totanet-backup.xlsx");
            try (FileOutputStream out = new FileOutputStream(f)) {
                out.write(Store.makeExcelBackup(data));
            }
            Uri uri = Uri.parse("content://net.tota.admin.files/" + Store.excelBackupFileName());
            Intent intent = new Intent(Intent.ACTION_SEND);
            intent.setType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
            intent.putExtra(Intent.EXTRA_STREAM, uri);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            suppressLock = true;
            startActivity(Intent.createChooser(intent, "مشاركة نسخة Excel — تحتوي بيانات حساسة"));
        } catch (Exception e) {
            toast("تعذرت المشاركة: " + e.getMessage());
        }
    }

    private void changePinDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(10), dp(20), dp(10));
        EditText oldPin = input("PIN الحالي", true);
        EditText newPin = input("PIN الجديد", true);
        EditText confirm = input("تأكيد PIN الجديد", true);
        for (EditText e : new EditText[]{oldPin, newPin, confirm}) {
            e.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
            box.addView(e);
        }
        new AlertDialog.Builder(this)
                .setTitle("تغيير رقم PIN")
                .setView(box)
                .setPositiveButton("حفظ", (d, w) -> {
                    if (!Store.checkPin(this, oldPin.getText().toString())) { toast("PIN الحالي غير صحيح"); return; }
                    String p = newPin.getText().toString();
                    if (p.length() < 4) { toast("PIN الجديد 4 أرقام على الأقل"); return; }
                    if (!p.equals(confirm.getText().toString())) { toast("التأكيد غير مطابق"); return; }
                    try {
                        Store.setPin(this, p);
                        toast("تم تغيير PIN");
                    } catch (Exception e) { toast(e.getMessage()); }
                })
                .setNegativeButton("إلغاء", null)
                .show();
    }

    private void confirmDelete(JSONObject rec) {
        new AlertDialog.Builder(this)
                .setTitle("حذف السجل؟")
                .setMessage("سيتم حذف «" + displayTitle(rec) + "» من التطبيق. لا يمكن التراجع إلا من نسخة احتياطية.")
                .setPositiveButton("حذف", (d, w) -> {
                    try {
                        JSONArray recs = Store.records(data);
                        JSONArray kept = new JSONArray();
                        for (int i = 0; i < recs.length(); i++) {
                            JSONObject r = recs.optJSONObject(i);
                            if (!rec.optString("id").equals(r.optString("id"))) kept.put(r);
                        }
                        data.put("records", kept);
                        save();
                        toast("تم الحذف");
                        showRecords(sectionFilter);
                    } catch (Exception e) { toast(e.getMessage()); }
                })
                .setNegativeButton("إلغاء", null)
                .show();
    }

    private void shareRecord(JSONObject rec) {
        StringBuilder sb = new StringBuilder();
        sb.append(displayTitle(rec)).append("\nالقسم: ").append(rec.optString("section")).append("\n");
        JSONArray fields = rec.optJSONArray("fields");
        if (fields != null) {
            for (int i = 0; i < fields.length(); i++) {
                JSONObject f = fields.optJSONObject(i);
                if (Store.isPasswordField(f.optString("k"))) continue;
                sb.append(f.optString("k")).append(": ").append(f.optString("v")).append("\n");
            }
        }
        Intent intent = new Intent(Intent.ACTION_SEND);
        intent.setType("text/plain");
        intent.putExtra(Intent.EXTRA_TEXT, sb.toString());
        suppressLock = true;
        startActivity(Intent.createChooser(intent, "مشاركة ملخص السجل بدون كلمات المرور"));
    }

    private void ipOptions(String ip) {
        new AlertDialog.Builder(this)
                .setTitle(ip)
                .setItems(new String[]{"فتح HTTP", "فتح HTTPS", "نسخ IP"}, (d, which) -> {
                    if (which == 0) openUrl("http://" + ip);
                    else if (which == 1) openUrl("https://" + ip);
                    else copyText("IP", ip);
                })
                .show();
    }

    private void openUrl(String url) {
        try {
            suppressLock = true;
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            toast("لا يوجد متصفح متاح لفتح الرابط");
        }
    }

    private void copyText(String label, String value) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText(label, value));
        toast("تم النسخ");
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent intent) {
        super.onActivityResult(requestCode, resultCode, intent);
        suppressLock = false;
        unlocked = data != null;
        if (resultCode != RESULT_OK || intent == null || intent.getData() == null) return;
        Uri uri = intent.getData();
        try {
            if (requestCode == REQ_TREE) {
                int flags = intent.getFlags() & (Intent.FLAG_GRANT_READ_URI_PERMISSION
                        | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                getContentResolver().takePersistableUriPermission(uri, flags);
                Store.prefs(this).edit().putString("backup_tree", uri.toString()).apply();
                toast("تم اختيار مجلد النسخ");
                showBackup();
            } else if (requestCode == REQ_EXPORT) {
                String pw = Store.backupPassword(this);
                if (pw == null) { toast("عيّن كلمة مرور النسخة أولًا"); return; }
                try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                    out.write(Store.makeBackup(data, pw));
                }
                toast("تم تصدير النسخة المشفرة");
                showBackup();
            } else if (requestCode == REQ_EXPORT_XLSX) {
                try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                    out.write(Store.makeExcelBackup(data));
                }
                toast("تم تصدير نسخة Excel");
                showBackup();
            } else if (requestCode == REQ_IMPORT) {
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    pendingImport = Store.readAll(in);
                }
                if (Xlsx.isXlsx(pendingImport)) {
                    confirmImport(Store.readExcelBackup(pendingImport));
                    return;
                }
                String text = new String(pendingImport, java.nio.charset.StandardCharsets.UTF_8).trim();
                if (text.startsWith("{")) {
                    confirmImport(Store.readBackup(pendingImport, ""));
                } else {
                    EditText pw = input("كلمة مرور النسخة", true);
                    LinearLayout box = new LinearLayout(this);
                    box.setOrientation(LinearLayout.VERTICAL);
                    box.setPadding(dp(20), dp(10), dp(20), dp(10));
                    box.addView(pw);
                    new AlertDialog.Builder(this)
                            .setTitle("استعادة نسخة مشفرة")
                            .setView(box)
                            .setPositiveButton("استعادة", (d, w) -> {
                                try {
                                    confirmImport(Store.readBackup(pendingImport, pw.getText().toString()));
                                } catch (Exception e) {
                                    toast("كلمة المرور غير صحيحة أو الملف تالف");
                                }
                            })
                            .setNegativeButton("إلغاء", null)
                            .show();
                }
            }
        } catch (Exception e) {
            toast("حدث خطأ: " + e.getMessage());
        }
    }

    private void confirmImport(JSONObject imported) {
        int count = Store.records(imported).length();
        new AlertDialog.Builder(this)
                .setTitle("استبدال البيانات الحالية؟")
                .setMessage("النسخة تحتوي " + count + " سجلًا. ستستبدل البيانات الحالية بالكامل.")
                .setPositiveButton("استعادة واستبدال", (d, w) -> {
                    try {
                        data = imported;
                        Store.ensureSchema(data);
                        save();
                        toast("تمت الاستعادة");
                        showHome();
                    } catch (Exception e) { toast(e.getMessage()); }
                })
                .setNegativeButton("إلغاء", null)
                .show();
    }

    // ---------------- Data helpers ----------------
    private void save() throws Exception {
        Store.saveData(this, data);
    }

    private JSONObject findRecord(String id) {
        JSONArray recs = Store.records(data);
        for (int i = 0; i < recs.length(); i++) {
            JSONObject r = recs.optJSONObject(i);
            if (id.equals(r.optString("id"))) return r;
        }
        return null;
    }

    private void rememberRecent(String id) {
        try {
            JSONArray recent = data.optJSONArray("recent");
            if (recent == null) recent = new JSONArray();
            JSONArray next = new JSONArray();
            next.put(id);
            for (int i = 0; i < recent.length() && next.length() < 10; i++) {
                String x = recent.optString(i);
                if (!id.equals(x)) next.put(x);
            }
            data.put("recent", next);
            save();
        } catch (Exception ignored) {
        }
    }

    private List<JSONObject> recentRecords() {
        List<JSONObject> out = new ArrayList<>();
        JSONArray recent = data.optJSONArray("recent");
        if (recent != null) {
            for (int i = 0; i < recent.length(); i++) {
                JSONObject r = findRecord(recent.optString(i));
                if (r != null) out.add(r);
            }
        }
        return out;
    }

    private List<String> allTypes() {
        Set<String> types = new LinkedHashSet<>();
        JSONArray recs = Store.records(data);
        for (int i = 0; i < recs.length(); i++) {
            JSONArray fields = recs.optJSONObject(i).optJSONArray("fields");
            if (fields == null) continue;
            for (int j = 0; j < fields.length(); j++) {
                JSONObject f = fields.optJSONObject(j);
                String k = f.optString("k");
                if (k.contains("نوع")) {
                    String v = f.optString("v").trim();
                    if (!v.isEmpty() && v.length() <= 40) types.add(v);
                }
            }
        }
        List<String> out = new ArrayList<>(types);
        Collections.sort(out);
        return out;
    }

    private boolean hasPassword(JSONObject rec) {
        JSONArray fields = rec.optJSONArray("fields");
        if (fields == null) return false;
        for (int i = 0; i < fields.length(); i++) {
            JSONObject f = fields.optJSONObject(i);
            if (Store.isPasswordField(f.optString("k")) && !f.optString("v").isEmpty()) return true;
        }
        return false;
    }

    private String recordType(JSONObject rec) {
        JSONArray fields = rec.optJSONArray("fields");
        if (fields != null) {
            for (int i = 0; i < fields.length(); i++) {
                JSONObject f = fields.optJSONObject(i);
                if (f.optString("k").contains("نوع")) return f.optString("v");
            }
        }
        return "";
    }

    private String fieldValueAny(JSONObject rec, String... keys) {
        for (String key : keys) {
            String v = fieldValue(rec, key);
            if (!v.trim().isEmpty()) return v.trim();
        }
        return "";
    }

    /** Real customer name from its field, or "" when not recorded. */
    private String customerName(JSONObject rec) {
        return fieldValueAny(rec, "إسم العميل", "اسم العميل", "إسم المشترك",
                "اسم المشترك", "الاسم");
    }

    private String broadbandUser(JSONObject rec) {
        String v = fieldValueAny(rec, "برودباند - user", "برودباند-user",
                "برودباند user", "برودباند");
        if (!v.isEmpty()) return v;
        JSONArray fields = rec.optJSONArray("fields");
        if (fields != null) {
            for (int i = 0; i < fields.length(); i++) {
                JSONObject f = fields.optJSONObject(i);
                String k = f.optString("k").toLowerCase(Locale.ROOT);
                if (k.contains("برودباند") && k.contains("user")
                        && !f.optString("v").trim().isEmpty()) {
                    return f.optString("v").trim();
                }
            }
        }
        return "";
    }

    /**
     * Card/detail title: the customer name for customers (never the broadband
     * username), the device/station name for network records.
     */
    private String displayTitle(JSONObject rec) {
        if (Store.isCustomerSection(data, rec.optString("section"))) {
            String name = customerName(rec);
            return name.isEmpty() ? "بدون اسم مسجل" : name;
        }
        String device = fieldValueAny(rec, "إسم الجهاز", "اسم الجهاز",
                "إسم المحطة", "اسم المحطة", "الاسم", "إسم", "اسم", "المحطه",
                "المحطة", "السيستم");
        if (!device.isEmpty()) return device;
        String title = rec.optString("title").trim();
        return title.isEmpty() ? "بدون اسم مسجل" : title;
    }

    /** Named customers first, then unnamed, then alphabetical by display title. */
    private Comparator<JSONObject> titleComparator() {
        return Comparator
                .comparingInt((JSONObject r) ->
                        Store.isCustomerSection(data, r.optString("section"))
                                && customerName(r).isEmpty() ? 1 : 0)
                .thenComparing(r -> Logic.normalize(displayTitle(r)));
    }

    /** Every broadband username in the customer database (for serials/duplicates). */
    private List<String> allCustomerUsernames() {
        List<String> out = new ArrayList<>();
        JSONArray recs = Store.records(data);
        for (int i = 0; i < recs.length(); i++) {
            JSONObject r = recs.optJSONObject(i);
            if (!Store.isCustomerSection(data, r.optString("section"))) continue;
            String user = broadbandUser(r);
            if (user.isEmpty()
                    && Logic.parseSerialUsername(r.optString("title"), null) != null) {
                user = r.optString("title").trim();
            }
            if (!user.isEmpty()) out.add(user);
        }
        return out;
    }

    private String fieldValue(JSONObject rec, String key) {
        JSONArray fields = rec.optJSONArray("fields");
        if (fields != null) {
            for (int i = 0; i < fields.length(); i++) {
                JSONObject f = fields.optJSONObject(i);
                if (key.equals(f.optString("k"))) return f.optString("v");
            }
        }
        return "";
    }

    private List<String> customerFieldValues(String key) {
        List<String> values = new ArrayList<>();
        JSONArray recs = Store.records(data);
        for (int i = 0; i < recs.length(); i++) {
            JSONObject r = recs.optJSONObject(i);
            if (!Store.isCustomerSection(data, r.optString("section"))) continue;
            values.add(fieldValue(r, key));
        }
        return Logic.distinctSorted(values);
    }

    /** Regions derived from the العنوان field, names exactly as written in Excel. */
    private List<Logic.Region> customerRegions() {
        List<String> addresses = new ArrayList<>();
        JSONArray recs = Store.records(data);
        for (int i = 0; i < recs.length(); i++) {
            JSONObject r = recs.optJSONObject(i);
            if (!Store.isCustomerSection(data, r.optString("section"))) continue;
            addresses.add(fieldValue(r, "العنوان"));
        }
        return Logic.groupRegions(addresses);
    }

    private List<String> customerAddresses() {
        List<String> out = new ArrayList<>();
        for (Logic.Region region : customerRegions()) {
            if (!region.name.isEmpty()) out.add(region.name);
        }
        return out;
    }

    private List<JSONObject> filteredRecords() {
        List<JSONObject> out = new ArrayList<>();
        JSONArray recs = Store.records(data);
        for (int i = 0; i < recs.length(); i++) {
            JSONObject r = recs.optJSONObject(i);
            if (sideFilter != null
                    && !sideFilter.equals(Store.sectionType(data, r.optString("section")))) continue;
            if (!"كل الأقسام".equals(sectionFilter) && !sectionFilter.equals(r.optString("section"))) continue;
            if (Store.TYPE_CUSTOMERS.equals(sideFilter) && !"كل العناوين".equals(addressFilter)) {
                String addr = fieldValue(r, "العنوان");
                if ("بدون منطقة مسجلة".equals(addressFilter)) {
                    if (!Logic.cleanRegion(addr).isEmpty()) continue;
                } else if (!Logic.sameRegion(addr, addressFilter)) continue;
            }
            if (!"كل الأنواع".equals(typeFilter) && !typeFilter.equals(recordType(r))) continue;
            if (onlyFav && !r.optBoolean("favorite")) continue;
            JSONArray ips = r.optJSONArray("ips");
            if (onlyIp && (ips == null || ips.length() == 0)) continue;
            if (onlyPass && !hasPassword(r)) continue;
            if (!query.trim().isEmpty()) {
                StringBuilder hay = new StringBuilder();
                hay.append(r.optString("title")).append(' ').append(r.optString("section")).append(' ');
                JSONArray fields = r.optJSONArray("fields");
                if (fields != null) {
                    for (int j = 0; j < fields.length(); j++) {
                        JSONObject f = fields.optJSONObject(j);
                        if (Store.isPasswordField(f.optString("k"))) continue;
                        hay.append(f.optString("k")).append(' ').append(f.optString("v")).append(' ');
                    }
                }
                if (!Logic.matches(hay.toString(), query)) continue;
            }
            out.add(r);
        }
        Comparator<JSONObject> cmp;
        if ("حسب القسم".equals(sortMode)) {
            cmp = Comparator.comparing((JSONObject r) -> r.optString("section"))
                    .thenComparing(titleComparator());
        } else if ("الأحدث تعديلًا".equals(sortMode)) {
            cmp = (a, b) -> Long.compare(b.optLong("updated"), a.optLong("updated"));
        } else {
            cmp = titleComparator();
        }
        out.sort(cmp);
        return out;
    }

    private List<String> duplicateIps(JSONObject rec) {
        Set<String> mine = new HashSet<>();
        JSONArray ips = rec.optJSONArray("ips");
        if (ips != null) for (int i = 0; i < ips.length(); i++) mine.add(ips.optString(i));
        Set<String> dup = new LinkedHashSet<>();
        JSONArray recs = Store.records(data);
        for (int i = 0; i < recs.length(); i++) {
            JSONObject other = recs.optJSONObject(i);
            if (rec.optString("id").equals(other.optString("id"))) continue;
            JSONArray a = other.optJSONArray("ips");
            if (a == null) continue;
            for (int j = 0; j < a.length(); j++) {
                if (mine.contains(a.optString(j))) dup.add(a.optString(j));
            }
        }
        return new ArrayList<>(dup);
    }

    // ---------------- UI helpers ----------------
    private LinearLayout baseRoot(boolean nav) {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(10), dp(10), dp(10), dp(16));
        scroll.addView(box);
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        root.setTag(box);
        if (nav) root.addView(bottomNav());
        return root;
    }

    private LinearLayout contentBox(LinearLayout root) {
        return (LinearLayout) root.getTag();
    }

    private View bottomNav() {
        LinearLayout nav = row();
        nav.setBackgroundColor(Color.WHITE);
        nav.setPadding(dp(4), dp(4), dp(4), dp(4));
        nav.addView(navButton("الرئيسية", "home", v -> showHome()), weight());
        nav.addView(navButton("العملاء", "customers", v -> showSide(Store.TYPE_CUSTOMERS)), weight());
        nav.addView(navButton("الشبكة", "network", v -> showSide(Store.TYPE_NETWORK)), weight());
        nav.addView(navButton("النسخ والأمان", "backup", v -> showBackup()), weight());
        return nav;
    }

    private Button navButton(String label, String target, View.OnClickListener listener) {
        Button b = smallButton(label);
        boolean sideScreen = "records".equals(screen) || "detail".equals(screen) || "edit".equals(screen)
                || "addsub".equals(screen);
        if (target.equals(screen)
                || (sideScreen && Store.TYPE_CUSTOMERS.equals(sideFilter) && "customers".equals(target))
                || (sideScreen && Store.TYPE_NETWORK.equals(sideFilter) && "network".equals(target))) {
            b.setBackground(rounded(BLUE, 12));
            b.setTextColor(Color.WHITE);
        }
        b.setOnClickListener(listener);
        return b;
    }

    private View recordCard(JSONObject r) {
        LinearLayout card = card();
        String fav = r.optBoolean("favorite") ? " ⭐" : "";
        boolean customer = Store.isCustomerSection(data, r.optString("section"));
        // Title is the customer/device name exactly as in Excel, never the username.
        LinearLayout head = row();
        TextView titleView = text(displayTitle(r) + fav, 18, BLUE, true);
        head.addView(titleView, weight());
        TextView secView = text(r.optString("section"), 13, ORANGE, true);
        head.addView(secView);
        card.addView(head);
        {
            // Rich card: every field, passwords hidden until requested.
            // The name field is already shown explicitly above for customers.
            JSONArray fields = r.optJSONArray("fields");
            if (fields != null) {
                for (int i = 0; i < fields.length(); i++) {
                    JSONObject f = fields.optJSONObject(i);
                    String k = f.optString("k");
                    String v = f.optString("v");
                    if (v.trim().isEmpty()) continue;
                    if (customer && ("إسم العميل".equals(k) || "اسم العميل".equals(k)
                            || "إسم المشترك".equals(k) || "اسم المشترك".equals(k))) continue;
                    if (!customer && v.trim().equals(displayTitle(r))
                            && (k.contains("اسم") || k.contains("إسم"))) continue;
                    boolean password = Store.isPasswordField(k);
                    String revealKey = r.optString("id") + ":card:" + i;
                    LinearLayout line = row();
                    TextView tv = text(k + ": " + (password && !revealed.contains(revealKey)
                            ? "••••••••" : v), 14, INK, false);
                    tv.setTextIsSelectable(true);
                    line.addView(tv, weight());
                    if (password) {
                        Button show = smallButton(revealed.contains(revealKey) ? "إخفاء" : "إظهار");
                        show.setOnClickListener(x -> {
                            if (revealed.contains(revealKey)) revealed.remove(revealKey);
                            else revealed.add(revealKey);
                            showRecords(sectionFilter);
                        });
                        line.addView(show);
                    }
                    card.addView(line);
                }
            }
        }
        JSONArray ips = r.optJSONArray("ips");
        if (ips != null && ips.length() > 0) {
            LinearLayout ipRow = row();
            for (int i = 0; i < Math.min(ips.length(), 3); i++) {
                String ip = ips.optString(i);
                Button b = smallButton("🌐 " + ip);
                b.setOnClickListener(v -> openUrl("http://" + ip));
                b.setOnLongClickListener(v -> { ipOptions(ip); return true; });
                ipRow.addView(b, weight());
            }
            card.addView(ipRow);
        }
        card.setOnClickListener(v -> showDetail(r.optString("id")));
        return card;
    }

    private LinearLayout statCard(String label, String value) {
        LinearLayout card = card();
        card.addView(centerText(value, BLUE, 24));
        card.addView(centerText(label, MUTED, 14));
        return card;
    }

    private View infoCard(String title, String body) {
        LinearLayout card = card();
        card.addView(text(title, 18, BLUE, true));
        card.addView(text(body, 15, INK, false));
        return card;
    }

    private LinearLayout card() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(10), dp(8), dp(10), dp(8));
        card.setBackground(rounded(Color.WHITE, 12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(3), dp(3), dp(3), dp(3));
        card.setLayoutParams(lp);
        card.setElevation(dp(1));
        return card;
    }

    /** Compact tile for region/section grids: height fits its content only. */
    private LinearLayout compactCard() {
        LinearLayout card = card();
        card.setPadding(dp(8), dp(10), dp(8), dp(10));
        card.setGravity(Gravity.CENTER);
        return card;
    }

    private GradientDrawable rounded(int color, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radius));
        return d;
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        return row;
    }

    private LinearLayout.LayoutParams weight() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(2), dp(2), dp(2), dp(2));
        return lp;
    }

    private TextView title(String s, int size, int color) {
        TextView t = centerText(s, color, size);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, dp(4), 0, dp(6));
        return t;
    }

    private TextView sectionTitle(String s) {
        TextView t = text(s, 20, BLUE, true);
        t.setPadding(0, dp(10), 0, dp(3));
        return t;
    }

    private TextView label(String s) {
        TextView t = text(s, 15, MUTED, true);
        t.setPadding(0, dp(7), 0, dp(1));
        return t;
    }

    private TextView text(String s, int size, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setLineSpacing(0, 1.05f);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private TextView centerText(String s, int color, int size) {
        TextView t = text(s, size, color, false);
        t.setGravity(Gravity.CENTER);
        return t;
    }

    private EditText input(String hint, boolean password) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setTextSize(17);
        e.setTextColor(INK);
        e.setHintTextColor(MUTED);
        e.setPadding(dp(12), dp(9), dp(12), dp(9));
        e.setBackground(rounded(Color.WHITE, 12));
        if (password) {
            e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(3), 0, dp(3));
        e.setLayoutParams(lp);
        return e;
    }

    private Button primaryButton(String s) {
        Button b = baseButton(s, BLUE2, Color.WHITE);
        return b;
    }

    private Button orangeButton(String s) {
        return baseButton(s, ORANGE, Color.WHITE);
    }

    private Button smallButton(String s) {
        return baseButton(s, Color.rgb(232, 240, 248), BLUE);
    }

    private Button chip(String s, boolean active, View.OnClickListener listener) {
        Button b = baseButton(s, active ? ORANGE : Color.rgb(232, 240, 248),
                active ? Color.WHITE : BLUE);
        b.setOnClickListener(listener);
        return b;
    }

    private Button baseButton(String s, int bg, int fg) {
        Button b = new Button(this);
        b.setText(s);
        b.setTextSize(16);
        b.setTextColor(fg);
        b.setAllCaps(false);
        b.setBackground(rounded(bg, 14));
        b.setPadding(dp(8), dp(8), dp(8), dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(2), dp(3), dp(2), dp(3));
        b.setLayoutParams(lp);
        return b;
    }

    private Spinner spinner(List<String> options, String selected) {
        Spinner spinner = new Spinner(this);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, options);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        int idx = options.indexOf(selected);
        if (idx >= 0) spinner.setSelection(idx);
        spinner.setBackground(rounded(Color.WHITE, 12));
        spinner.setPadding(dp(10), dp(8), dp(10), dp(8));
        return spinner;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }
}
