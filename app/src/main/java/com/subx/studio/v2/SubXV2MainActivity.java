package com.subx.studio.v2;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.subx.studio.R;
import com.subx.studio.model.SubtitleCue;
import com.subx.studio.transcribe.SenseVoiceBridge;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class SubXV2MainActivity extends AppCompatActivity {

    private static final int BG_DARK = Color.parseColor("#0D1117");
    private static final int CARD_BG = Color.parseColor("#161B22");
    private static final int TEXT_MAIN = Color.parseColor("#F0F6FC");
    private static final int TEXT_SUB = Color.parseColor("#8B949E");
    private static final int EMERALD = Color.parseColor("#10B981");
    private static final int EMERALD_DARK_TEXT = Color.parseColor("#04130D");

    private V2Store store;
    private int currentTab = 0;
    private LinearLayout contentHost;
    private TextView tab0, tab1, tab2;
    private String searchQuery = "";

    private final Runnable storeListener = this::renderCurrentTab;

    private final ActivityResultLauncher<Intent> pickMediaLauncher =
        registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), res -> {
            if (res.getResultCode() != RESULT_OK || res.getData() == null) return;
            Intent data = res.getData();
            List<Uri> uris = new ArrayList<>();
            if (data.getClipData() != null) {
                ClipData cd = data.getClipData();
                for (int i = 0; i < cd.getItemCount(); i++) uris.add(cd.getItemAt(i).getUri());
            } else if (data.getData() != null) {
                uris.add(data.getData());
            }
            for (Uri u : uris) {
                try { getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION); } catch (Exception ignored) {}
                String name = queryDisplayName(u);
                V2Store.JobItem item = new V2Store.JobItem();
                item.uriString = u.toString();
                item.displayName = name;
                item.isSrtOnly = name.toLowerCase().endsWith(".srt") || name.toLowerCase().endsWith(".vtt");
                item.statusDetail = item.isSrtOnly ? "รอคิว (แปล .SRT อย่างเดียว)" : "รอคิว";
                store.jobs.add(0, item);
            }
            store.saveJobsHistory(this);
            store.notifyChanged();
            Toast.makeText(this, "เพิ่มเข้าคิวแล้ว " + uris.size() + " ไฟล์", Toast.LENGTH_SHORT).show();
        });

    private final ActivityResultLauncher<Intent> importBackupLauncher =
        registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), res -> {
            if (res.getResultCode() != RESULT_OK || res.getData() == null || res.getData().getData() == null) return;
            try {
                store.importBackupJson(this, res.getData().getData());
                Toast.makeText(this, "✅ กู้คืนการตั้งค่าและโปรไฟล์ AI เรียบร้อย!", Toast.LENGTH_LONG).show();
                renderCurrentTab();
            } catch (Exception e) {
                Toast.makeText(this, "นำเข้าไฟล์ไม่สำเร็จ: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = V2Store.get(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG_DARK);

        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(16), dp(14), dp(16), dp(12));
        topBar.setBackgroundColor(CARD_BG);
        topBar.addView(makeText("SubX Studio Pro", 18, TEXT_MAIN, true), new LinearLayout.LayoutParams(0, -2, 1f));
        topBar.addView(makeBadge("v2.5.5", EMERALD, EMERALD_DARK_TEXT));
        root.addView(topBar);

        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        contentHost = new LinearLayout(this);
        contentHost.setOrientation(LinearLayout.VERTICAL);
        contentHost.setPadding(dp(14), dp(12), dp(14), dp(24));
        sv.addView(contentHost);
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));

        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setBackgroundColor(CARD_BG);
        nav.setPadding(dp(8), dp(8), dp(8), dp(10));
        tab0 = makeTabBtn("🎙️ สร้างซับ", 0);
        tab1 = makeTabBtn("✅ เสร็จแล้ว", 1);
        tab2 = makeTabBtn("⚙️ ตั้งค่า", 2);
        nav.addView(tab0, new LinearLayout.LayoutParams(0, -2, 1f));
        nav.addView(tab1, new LinearLayout.LayoutParams(0, -2, 1f));
        nav.addView(tab2, new LinearLayout.LayoutParams(0, -2, 1f));
        root.addView(nav);

        setContentView(root);
        store.addListener(storeListener);
        renderCurrentTab();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        store.removeListener(storeListener);
    }

    private TextView makeTabBtn(String label, int idx) {
        TextView tv = new TextView(this);
        tv.setText(label); tv.setTextSize(13); tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(6), dp(10), dp(6), dp(10)); tv.setTypeface(null, Typeface.BOLD);
        tv.setOnClickListener(v -> { currentTab = idx; renderCurrentTab(); });
        return tv;
    }

    private void updateTabColors() {
        TextView[] tabs = { tab0, tab1, tab2 };
        int doneCount = 0;
        for (V2Store.JobItem j : store.jobs) if (V2Store.STATE_COMPLETED.equals(j.state)) doneCount++;
        tab1.setText(doneCount > 0 ? "✅ เสร็จแล้ว (" + doneCount + ")" : "✅ เสร็จแล้ว");
        for (int i = 0; i < tabs.length; i++) {
            boolean active = (i == currentTab);
            tabs[i].setTextColor(active ? EMERALD_DARK_TEXT : TEXT_SUB);
            tabs[i].setBackgroundResource(active ? R.drawable.bg_v2_btn_primary : 0);
        }
    }

    private void renderCurrentTab() {
        updateTabColors();
        contentHost.removeAllViews();
        if (currentTab == 0) renderQueueTab();
        else if (currentTab == 1) renderCompletedTab();
        else renderSettingsTab();
    }

    private void renderQueueTab() {
        LinearLayout upCard = makeCard();
        upCard.addView(makeText("เพิ่มวิดีโอ เสียง หรือไฟล์ .SRT เข้าคิว", 15, TEXT_MAIN, true));
        upCard.addView(makeText("รองรับหนังยาว 1-2 ชม. (หั่นเสียงอัตโนมัติ) และ .SRT แปลอย่างเดียว", 12, TEXT_SUB, false));
        TextView btnPick = makePrimaryBtn("+ เลือกไฟล์ (เลือกได้หลายไฟล์)");
        btnPick.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            pickMediaLauncher.launch(intent);
        });
        upCard.addView(btnPick, marginTop(10));
        contentHost.addView(upCard);

        LinearLayout cfgCard = makeCard();
        cfgCard.addView(makeText("การตั้งค่างาน (Job Settings)", 14, TEXT_MAIN, true));

        Switch swCloud = new Switch(this);
        swCloud.setText("☁️ ใช้ Cloud ASR (SenseVoice / Groq) เป็นตัวหลัก");
        swCloud.setTextColor(TEXT_MAIN); swCloud.setChecked(store.useCloudAsr);
        swCloud.setOnCheckedChangeListener((b, chk) -> { store.useCloudAsr = chk; store.save(this); });
        cfgCard.addView(swCloud, marginTop(8));
        Switch swGeminiDirect = new Switch(this);
        swGeminiDirect.setText("✨ แปลตรงด้วย Gemini Live Translate (เสียง → ซับไทยรอบเดียว)");
        swGeminiDirect.setTextColor(TEXT_MAIN);
        swGeminiDirect.setChecked(store.useGeminiDirectTranslate);
        swGeminiDirect.setOnCheckedChangeListener((b, chk) -> { store.useGeminiDirectTranslate = chk; store.save(this); });
        cfgCard.addView(swGeminiDirect, marginTop(6));

        Switch swAutoTr = new Switch(this);
        swAutoTr.setText("🌐 แปลเป็นภาษาไทยอัตโนมัติหลังถอดเสียง");
        swAutoTr.setTextColor(TEXT_MAIN); swAutoTr.setChecked(store.autoTranslate);
        swAutoTr.setOnCheckedChangeListener((b, chk) -> { store.autoTranslate = chk; store.save(this); });
        cfgCard.addView(swAutoTr, marginTop(6));

        cfgCard.addView(makeText("ภาษาต้นฉบับ (Source Language):", 12, TEXT_SUB, false), marginTop(8));
        Spinner spLang = new Spinner(this);
        String[] langLabels = { "อัตโนมัติ (Auto)", "ญี่ปุ่น (ja)", "จีน (zh)", "อังกฤษ (en)", "เกาหลี (ko)" };
        String[] langCodes = { "auto", "ja", "zh", "en", "ko" };
        spLang.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, langLabels));
        for (int li = 0; li < langCodes.length; li++) if (langCodes[li].equals(store.sourceLanguage)) spLang.setSelection(li);
        spLang.setBackgroundResource(R.drawable.bg_v2_input);
        spLang.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                if (view instanceof TextView) ((TextView) view).setTextColor(TEXT_MAIN);
                if (!langCodes[pos].equals(store.sourceLanguage)) { store.sourceLanguage = langCodes[pos]; store.save(SubXV2MainActivity.this); }
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
        cfgCard.addView(spLang, marginTop(4));

        cfgCard.addView(makeText("บริบทฉากสำหรับงานนี้ (ไม่บังคับ):", 12, TEXT_SUB, false), marginTop(8));
        EditText etScene = makeInput("เช่น พระเอกชื่อหลินฟาน แนวกำลังภายใน ใช้สรรพนาม ข้า/เจ้า", store.sceneContext);
        etScene.addTextChangedListener(simpleWatcher(s -> store.sceneContext = s));
        cfgCard.addView(etScene, marginTop(4));
        contentHost.addView(cfgCard, marginTop(12));

        int qCount = 0;
        for (V2Store.JobItem j : store.jobs) if (V2Store.STATE_QUEUED.equals(j.state)) qCount++;
        final int queuedCount = qCount;

        LinearLayout actionRow = new LinearLayout(this);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView btnStart = makePrimaryBtn(store.isServiceRunning ? "⏳ กำลังรันคิว..." : "▶ เริ่มงาน (" + queuedCount + ")");
        btnStart.setOnClickListener(v -> {
            store.save(this);
            if (queuedCount == 0 && !store.isServiceRunning) {
                Toast.makeText(this, "ยังไม่มีไฟล์รอคิว กด + เลือกไฟล์ก่อนครับ", Toast.LENGTH_SHORT).show();
                return;
            }
            Intent svc = new Intent(this, V2PipelineService.class);
            svc.setAction(V2PipelineService.ACTION_START);
            ContextCompat.startForegroundService(this, svc);
        });
        TextView btnPause = makeSecondaryBtn(store.isServicePaused ? "▶ ทำต่อ" : "⏸ พักงาน");
        btnPause.setOnClickListener(v -> {
            if (!store.isServiceRunning) {
                Toast.makeText(this, "ยังไม่มีงานที่กำลังทำงาน", Toast.LENGTH_SHORT).show();
                return;
            }
            Intent svc = new Intent(this, V2PipelineService.class);
            svc.setAction(store.isServicePaused ? V2PipelineService.ACTION_RESUME : V2PipelineService.ACTION_PAUSE);
            startService(svc);
        });
        TextView btnCancel = makeDangerBtn("■ ยกเลิก");
        btnCancel.setOnClickListener(v -> {
            Intent svc = new Intent(this, V2PipelineService.class);
            svc.setAction(V2PipelineService.ACTION_CANCEL);
            startService(svc);
            Toast.makeText(this, "ส่งคำสั่งยกเลิกงานแล้ว", Toast.LENGTH_SHORT).show();
        });
        TextView btnDelSel = makeSecondaryBtn("🗑 ลบที่เลือก");
        btnDelSel.setOnClickListener(v -> {
            store.jobs.removeIf(j -> j.selected && !V2Store.STATE_TRANSCRIBING.equals(j.state) && !V2Store.STATE_TRANSLATING.equals(j.state));
            store.saveJobsHistory(this);
            store.notifyChanged();
        });

        actionRow.addView(btnStart, new LinearLayout.LayoutParams(0, -2, 1.3f));
        actionRow.addView(btnPause, rowLp(0.9f, 6));
        actionRow.addView(btnCancel, rowLp(0.8f, 6));
        actionRow.addView(btnDelSel, rowLp(0.9f, 6));
        contentHost.addView(actionRow, marginTop(12));

        CheckBox cbAll = new CheckBox(this);
        cbAll.setText("เลือกคิวทั้งหมด"); cbAll.setTextColor(TEXT_SUB);
        cbAll.setOnCheckedChangeListener((b, chk) -> {
            for (V2Store.JobItem j : store.jobs) if (!V2Store.STATE_COMPLETED.equals(j.state)) j.selected = chk;
            renderCurrentTab();
        });
        contentHost.addView(cbAll, marginTop(6));

        int shown = 0;
        for (V2Store.JobItem j : store.jobs) {
            if (V2Store.STATE_COMPLETED.equals(j.state)) continue;
            shown++;
            contentHost.addView(buildQueueItemCard(j), marginTop(8));
        }
        if (shown == 0) {
            LinearLayout empty = makeCard();
            empty.addView(makeText("ยังไม่มีงานในคิว — กดปุ่ม + เลือกไฟล์ด้านบนเพื่อเริ่มได้เลยครับ", 13, TEXT_SUB, false));
            contentHost.addView(empty, marginTop(8));
        }
    }

    private View buildQueueItemCard(V2Store.JobItem j) {
        LinearLayout card = makeCard();
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL); top.setGravity(Gravity.CENTER_VERTICAL);
        CheckBox cb = new CheckBox(this); cb.setChecked(j.selected);
        cb.setOnCheckedChangeListener((b, chk) -> j.selected = chk);
        top.addView(cb);
        top.addView(makeText(j.displayName, 14, TEXT_MAIN, true), new LinearLayout.LayoutParams(0, -2, 1f));
        top.addView(makeStateBadge(j.state));
        card.addView(top);
        card.addView(makeText(j.statusDetail, 12, TEXT_SUB, false), marginTop(4));
        if (j.progress > 0 && j.progress < 100) {
            ProgressBar pb = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            pb.setMax(100); pb.setProgress(j.progress);
            card.addView(pb, marginTop(6));
        }
        if (V2Store.STATE_FAILED.equals(j.state) || V2Store.STATE_CANCELLED.equals(j.state)) {
            TextView bRetry = makeSecondaryBtn("🔄 ลองใหม่ (ส่งกลับเข้าคิว)");
            bRetry.setOnClickListener(v -> { j.state = V2Store.STATE_QUEUED; j.progress = 0; j.statusDetail = "รอคิว"; store.saveJobsHistory(this); store.notifyChanged(); });
            card.addView(bRetry, marginTop(6));
        }
        return card;
    }

    private void renderCompletedTab() {
        EditText etSearch = makeInput("🔍 ค้นหาชื่อไฟล์ที่ทำเสร็จแล้ว...", searchQuery);
        LinearLayout listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        Runnable fillList = () -> {
            listBox.removeAllViews();
            int count = 0;
            for (V2Store.JobItem j : store.jobs) {
                if (!V2Store.STATE_COMPLETED.equals(j.state)) continue;
                if (!searchQuery.trim().isEmpty() && !j.displayName.toLowerCase().contains(searchQuery.trim().toLowerCase())) continue;
                count++;
                listBox.addView(buildCompletedCard(j), marginTop(10));
            }
            if (count == 0) {
                LinearLayout empty = makeCard();
                empty.addView(makeText("ยังไม่มีงานที่เสร็จสมบูรณ์ — งานที่ทำเสร็จจะย้ายมาอยู่ที่หน้านี้พร้อมปุ่มดูซับและส่งออกครับ", 13, TEXT_SUB, false));
                listBox.addView(empty, marginTop(10));
            }
        };
        etSearch.addTextChangedListener(simpleWatcher(s -> { searchQuery = s; fillList.run(); }));
        contentHost.addView(etSearch);
        contentHost.addView(listBox);
        fillList.run();
    }

    private View buildCompletedCard(V2Store.JobItem j) {
        LinearLayout card = makeCard();
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL); top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(makeText(j.displayName, 14, TEXT_MAIN, true), new LinearLayout.LayoutParams(0, -2, 1f));
        top.addView(makeStateBadge(V2Store.STATE_COMPLETED));
        card.addView(top);

        String meta = j.cues.size() + " บรรทัด · ASR: " + j.asrUsed + (j.translatorUsed.isEmpty() ? "" : " · แปล: " + j.translatorUsed);
        card.addView(makeText(meta, 12, TEXT_SUB, false), marginTop(4));
        card.addView(makeText("📁 " + j.statusDetail, 11, EMERALD, false), marginTop(2));
        TextView bReport = makeSecondaryBtn("📊 Translation Quality Report");
        bReport.setOnClickListener(v -> showQualityReportDialog(j));
        card.addView(bReport, marginTop(8));

        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        TextView bPrev = makeSecondaryBtn("👁 ดู/แก้ซับด่วน");
        bPrev.setOnClickListener(v -> showQuickPreviewDialog(j));
        TextView bExp = makePrimaryBtn("📤 ส่งออก (เลือกภาษา/ชื่อ)");
        bExp.setOnClickListener(v -> showSmartExportDialog(j));
        TextView bDel = makeDangerBtn("🗑");
        bDel.setOnClickListener(v -> { store.jobs.remove(j); store.saveJobsHistory(this); store.notifyChanged(); });

        btns.addView(bPrev, new LinearLayout.LayoutParams(0, -2, 1.1f));
        btns.addView(bExp, rowLp(1.4f, 6));
        btns.addView(bDel, rowLp(0.45f, 6));
        card.addView(btns, marginTop(10));
        return card;
    }

    private void showQualityReportDialog(V2Store.JobItem job) {
        // Analyze large subtitle files away from the UI thread to avoid Android ANR.
        Toast.makeText(this, "กำลังวิเคราะห์รายงานคุณภาพ...", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            SubtitleQualityAnalyzer.Report report = SubtitleQualityAnalyzer.analyze(job.cues);
            runOnUiThread(() -> renderQualityReportDialog(job, report));
        }, "SubX-Quality-Report").start();
    }

    private void renderQualityReportDialog(V2Store.JobItem job, SubtitleQualityAnalyzer.Report report) {
        int total = report.total;
        int passed = Math.max(0, total - report.issues.size());
        String qaState = job.qaCheckedCount > 0
            ? "AI QA ตรวจแล้ว " + job.qaCheckedCount + "/" + total + " บรรทัด · ซ่อม " + job.repairedCount
            : "ยังไม่มีผล AI QA · แสดงเฉพาะการตรวจโครงสร้าง SRT";

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(14), dp(12), dp(14), dp(12));
        content.addView(makeText("คะแนนโครงสร้าง SRT: " + report.score + "/100", 16, EMERALD, true));
        content.addView(makeText("คะแนนนี้วัดรูปแบบ/ความสมบูรณ์ของซับ ไม่ใช่คะแนนความถูกต้องเชิงความหมาย", 11, TEXT_SUB, false), marginTop(3));
        content.addView(makeText("จำนวนคิวทั้งหมด: " + total, 13, TEXT_MAIN, true), marginTop(8));
        content.addView(makeText("ผ่านการตรวจโครงสร้าง: " + passed, 13, EMERALD, true), marginTop(4));
        content.addView(makeText("ปัญหาที่ยังต้องตรวจ: " + report.issues.size(), 13,
            report.issues.isEmpty() ? EMERALD : Color.parseColor("#FF7B72"), true), marginTop(4));
        content.addView(makeText("AI QA: " + qaState, 11, TEXT_SUB, false), marginTop(4));
        content.addView(makeText("โหลดรายละเอียดครั้งละ 20 คิว เพื่อลดภาระหน่วยความจำและป้องกันหน้าจอค้าง", 11, TEXT_SUB, false), marginTop(8));

        LinearLayout filters = new LinearLayout(this);
        filters.setOrientation(LinearLayout.HORIZONTAL);
        ScrollView filterScroll = new ScrollView(this);
        filterScroll.setHorizontalScrollBarEnabled(false);
        filterScroll.addView(filters);
        content.addView(filterScroll, marginTop(8));

        LinearLayout issueList = new LinearLayout(this);
        issueList.setOrientation(LinearLayout.VERTICAL);
        ScrollView issueScroll = new ScrollView(this);
        issueScroll.setFillViewport(false);
        issueScroll.addView(issueList);
        content.addView(issueScroll, new LinearLayout.LayoutParams(-1, dp(360)));

        LinearLayout pager = new LinearLayout(this);
        pager.setGravity(Gravity.CENTER_VERTICAL);
        TextView pageInfo = makeText("", 11, TEXT_SUB, false);
        TextView prev = makeSecondaryBtn("ก่อนหน้า");
        TextView next = makeSecondaryBtn("ถัดไป");
        pager.addView(prev);
        pager.addView(pageInfo, new LinearLayout.LayoutParams(0, -2, 1f));
        pager.addView(next);
        content.addView(pager, marginTop(6));

        int[] selectedFilter = new int[]{0};
        int[] page = new int[]{0};
        String[] labels = new String[]{
            "ทั้งหมด (" + report.issues.size() + ")",
            "คำแปลขาด (" + report.missingTranslation + ")",
            "เวลา (" + report.invalidTiming + ")",
            "อ่านยาก (" + (report.overlongLines + report.tooManyLines) + ")",
            "ข้อความซ้ำ (" + report.repeatedText + ")"
        };
        Runnable[] render = new Runnable[1];
        render[0] = () -> {
            issueList.removeAllViews();
            List<SubtitleQualityAnalyzer.Issue> filtered = new ArrayList<>();
            for (SubtitleQualityAnalyzer.Issue issue : report.issues) {
                boolean missing = issue.warnings.contains("ยังไม่มีคำแปล");
                boolean timing = issue.warnings.contains("เวลาเริ่ม/สิ้นสุดไม่ถูกต้อง");
                boolean readability = issue.warnings.stream().anyMatch(w -> w.startsWith("มี ") && (w.contains("บรรทัด") || w.contains("ตัวอักษร")));
                boolean repeated = issue.warnings.contains("ข้อความซ้ำผิดปกติ");
                if (selectedFilter[0] == 1 && !missing) continue;
                if (selectedFilter[0] == 2 && !timing) continue;
                if (selectedFilter[0] == 3 && !readability) continue;
                if (selectedFilter[0] == 4 && !repeated) continue;
                filtered.add(issue);
            }
            int pageSize = 20;
            int pageCount = Math.max(1, (filtered.size() + pageSize - 1) / pageSize);
            page[0] = Math.max(0, Math.min(page[0], pageCount - 1));
            int from = page[0] * pageSize;
            int to = Math.min(filtered.size(), from + pageSize);
            pageInfo.setText((filtered.isEmpty() ? "0" : (from + 1) + "-" + to) + " / " + filtered.size() + " รายการ · หน้า " + (page[0] + 1) + "/" + pageCount);
            prev.setEnabled(page[0] > 0);
            next.setEnabled(page[0] + 1 < pageCount);
            for (int index = from; index < to; index++) {
                SubtitleQualityAnalyzer.Issue issue = filtered.get(index);
                SubtitleCue cue = issue.cue;
                LinearLayout row = makeCard();
                row.addView(makeText("คิว " + cue.cueId + " · " + V2Store.fmtTime(cue.startMs, ",") + " → " + V2Store.fmtTime(cue.endMs, ","), 11, Color.parseColor("#FF7B72"), true));
                for (String warning : issue.warnings) {
                    row.addView(makeText("• " + warning, 11, Color.parseColor("#FFB86C"), true), marginTop(2));
                }
                row.addView(makeText("ต้นฉบับ: " + compactReportText(cue.originalText, 180), 12, TEXT_SUB, false), marginTop(3));
                row.addView(makeText("คำแปล: " + compactReportText(cue.translatedText, 180), 13, TEXT_MAIN, false), marginTop(3));
                row.setOnClickListener(v -> {
                    EditText edit = makeInput("แก้ไขคำแปลภาษาไทย", cue.translatedText);
                    new AlertDialog.Builder(this).setTitle("แก้ไขคิว " + cue.cueId).setView(edit)
                        .setPositiveButton("บันทึก", (d, which) -> {
                            cue.translatedText = edit.getText().toString().trim();
                            store.saveJobsHistory(this);
                            showQualityReportDialog(job);
                        }).setNegativeButton("ยกเลิก", null).show();
                });
                issueList.addView(row, marginTop(6));
            }
            if (filtered.isEmpty()) {
                issueList.addView(makeText(report.issues.isEmpty()
                    ? "ไม่พบปัญหาเชิงโครงสร้างจากรายการที่ตรวจ"
                    : "ไม่พบปัญหาในตัวกรองนี้", 12, EMERALD, false), marginTop(10));
            }
        };
        for (int i = 0; i < labels.length; i++) {
            final int filter = i;
            TextView button = makeSecondaryBtn(labels[i]);
            button.setOnClickListener(v -> { selectedFilter[0] = filter; page[0] = 0; render[0].run(); });
            filters.addView(button, rowLp(1f, 5));
        }
        prev.setOnClickListener(v -> { page[0]--; render[0].run(); });
        next.setOnClickListener(v -> { page[0]++; render[0].run(); });
        render[0].run();

        ScrollView outer = new ScrollView(this);
        outer.addView(content);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Translation Quality Report")
            .setView(outer)
            .setPositiveButton("เปิดตัวแก้ไขซับ", (d, which) -> showQuickPreviewDialog(job))
            .setNegativeButton("ปิด", null).create();
        dialog.setOnShowListener(d -> {
            if (dialog.getWindow() != null) dialog.getWindow().setLayout(-1, dp(560));
        });
        dialog.show();
    }

    private String compactReportText(String value, int maxChars) {
        if (value == null || value.trim().isEmpty()) return "(ว่าง)";
        String clean = value.trim().replaceAll("\\s+", " ");
        return clean.length() <= maxChars ? clean : clean.substring(0, maxChars) + "… แตะคิวเพื่อดู/แก้ไขเต็ม";
    }

    private void showQuickPreviewDialog(V2Store.JobItem j) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(12), dp(16), dp(12));
        box.setBackgroundColor(BG_DARK);

        EditText search = makeInput("ค้นหาในต้นฉบับหรือคำแปล...", "");
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        Runnable[] refresh = new Runnable[1];
        refresh[0] = () -> {
            list.removeAllViews();
            String query = search.getText().toString().trim().toLowerCase(java.util.Locale.ROOT);
            int shown = 0;
            for (int i = 0; i < j.cues.size(); i++) {
                SubtitleCue c = j.cues.get(i);
                String source = c.originalText == null ? "" : c.originalText;
                String translated = c.translatedText == null ? "" : c.translatedText;
                if (!query.isEmpty() && !source.toLowerCase(java.util.Locale.ROOT).contains(query)
                        && !translated.toLowerCase(java.util.Locale.ROOT).contains(query)) continue;
                if (shown >= 500) break;
                shown++;
                final int cueIndex = i;
                LinearLayout row = makeCard();
                row.addView(makeText("#" + (i + 1) + "  " + V2Store.fmtTime(c.startMs, ",") + " → " + V2Store.fmtTime(c.endMs, ","), 11, EMERALD, true));
                row.addView(makeText(source, 12, TEXT_SUB, false), marginTop(2));
                TextView tvTh = makeText(translated.isEmpty() ? "(ยังไม่มีคำแปลไทย - แตะเพื่อแก้)" : translated, 14, TEXT_MAIN, false);
                row.addView(tvTh, marginTop(2));
                row.setOnClickListener(v -> {
                    EditText et = makeInput("แก้ไขคำแปลภาษาไทย", c.translatedText);
                    new AlertDialog.Builder(this).setTitle("แก้ไขบรรทัด #" + (cueIndex + 1)).setView(et)
                        .setPositiveButton("บันทึก", (d, w) -> {
                            c.translatedText = et.getText().toString().trim();
                            store.saveJobsHistory(this);
                            refresh[0].run();
                        }).setNegativeButton("ยกเลิก", null).show();
                });
                list.addView(row, marginTop(6));
            }
            if (shown == 0) list.addView(makeText("ไม่พบคิวที่ตรงกับคำค้นหา", 12, TEXT_SUB, false), marginTop(10));
            else if (shown >= 500) list.addView(makeText("แสดง 500 รายการแรกที่ตรงกับคำค้นหา", 11, TEXT_SUB, false), marginTop(6));
        };
        search.addTextChangedListener(simpleWatcher(s -> refresh[0].run()));
        box.addView(search);
        box.addView(list, marginTop(6));
        ScrollView sv = new ScrollView(this);
        sv.addView(box);
        refresh[0].run();
        new AlertDialog.Builder(this).setTitle("👁 ดู/ค้นหา/แก้ซับ: " + j.displayName)
            .setView(sv).setPositiveButton("📤 ส่งออกไฟล์นี้", (d, w) -> showSmartExportDialog(j))
            .setNegativeButton("ปิด", null).show();
    }

    private void showSmartExportDialog(V2Store.JobItem j) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(12), dp(18), dp(12));

        box.addView(makeText("1. เลือกประเภทซับ:", 13, Color.BLACK, true));
        RadioGroup rgType = new RadioGroup(this);
        RadioButton rbTh = new RadioButton(this); rbTh.setText("ภาษาไทย (Thai)"); rbTh.setId(View.generateViewId());
        RadioButton rbOr = new RadioButton(this); rbOr.setText("ต้นฉบับ (Original)"); rbOr.setId(View.generateViewId());
        RadioButton rbDu = new RadioButton(this); rbDu.setText("ซับคู่ (Dual Sub: ต้นฉบับ + ไทย)"); rbDu.setId(View.generateViewId());
        rgType.addView(rbTh); rgType.addView(rbOr); rgType.addView(rbDu);
        rgType.check("original".equals(store.defaultExportType) ? rbOr.getId() : ("dual".equals(store.defaultExportType) ? rbDu.getId() : rbTh.getId()));
        box.addView(rgType);

        box.addView(makeText("2. รูปแบบไฟล์:", 13, Color.BLACK, true), marginTop(8));
        Spinner spFmt = new Spinner(this);
        String[] fmts = { "srt", "vtt", "txt" };
        spFmt.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, fmts));
        box.addView(spFmt);

        box.addView(makeText("3. Prefix นำหน้าชื่อไฟล์ (เช่น th_, ch_, en_, dual_):", 13, Color.BLACK, true), marginTop(8));
        EditText etPrefix = new EditText(this); etPrefix.setText(store.defaultPrefix);
        box.addView(etPrefix);

        String baseName = j.displayName.replaceAll("\\.[^.]+$", "").replaceAll("[\\\\/:*?\"<>|]", "_");
        TextView tvPreview = makeText("ชื่อไฟล์ที่จะบันทึก: " + store.defaultPrefix + baseName + ".srt", 12, Color.DKGRAY, true);
        box.addView(tvPreview, marginTop(6));
        etPrefix.addTextChangedListener(simpleWatcher(s ->
            tvPreview.setText("ชื่อไฟล์ที่จะบันทึก: " + s + baseName + "." + spFmt.getSelectedItem())));

        new AlertDialog.Builder(this)
            .setTitle("📤 ส่งออกซับ (Smart Export)")
            .setView(box)
            .setPositiveButton("บันทึกลง Downloads/SubX_SRT/", (d, w) -> {
                try {
                    int tid = rgType.getCheckedRadioButtonId();
                    String type = tid == rbOr.getId() ? "original" : (tid == rbDu.getId() ? "dual" : "thai");
                    String fmt = spFmt.getSelectedItem().toString();
                    String prefix = etPrefix.getText().toString().trim();
                    String fname = prefix + baseName + "." + fmt;
                    String content = V2Store.buildSubtitleText(j.cues, type, fmt);
                    String path = V2Store.saveTextToDownloads(this, "SubX_SRT", fname, "text/plain", content);
                    Toast.makeText(this, "✅ บันทึกแล้วที่: " + path, Toast.LENGTH_LONG).show();
                } catch (Exception e) {
                    Toast.makeText(this, "บันทึกไม่สำเร็จ: " + e.getMessage(), Toast.LENGTH_LONG).show();
                }
            })
            .setNegativeButton("ยกเลิก", null).show();
    }

    private void renderSettingsTab() {
        // Card 1: Offline & Cloud ASR
        LinearLayout c1 = makeCard();
        c1.addView(makeText("1. 🎙️ ถอดเสียง (Cloud ASR)", 15, TEXT_MAIN, true));
        // เอาส่วน SenseVoice Offline ออกแล้ว
        // --- SenseVoice Cloud ASR Section (v2.3.0) ---
        // --- SenseVoice Cloud ASR Section (v2.3.0) ---
        c1.addView(makeText("🎙️ SenseVoice Cloud Endpoint URL (เว้นว่าง = ใช้ Groq):", 12, TEXT_SUB, false), marginTop(12));
        EditText etCloudAsrUrl = makeInput("https://54-66-213-155.sslip.io/v1/audio/transcriptions", store.cloudAsrUrl == null ? "" : store.cloudAsrUrl);
        c1.addView(etCloudAsrUrl, marginTop(4));

        c1.addView(makeText("🔑 SenseVoice API Key:", 12, TEXT_SUB, false), marginTop(8));
        EditText etCloudAsrKey = makeInput("subx-aws", store.cloudAsrKey == null ? "" : store.cloudAsrKey);
        c1.addView(etCloudAsrKey, marginTop(4));

        c1.addView(makeText("🤖 SenseVoice Model (เช่น sensevoice หรือ whisper-1):", 12, TEXT_SUB, false), marginTop(8));
        EditText etCloudAsrModel = makeInput("sensevoice", store.cloudAsrModel == null ? "" : store.cloudAsrModel);
        c1.addView(etCloudAsrModel, marginTop(4));

        LinearLayout awsRow = new LinearLayout(this);
        awsRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView btnSaveAws = makePrimaryBtn("💾 บันทึก SenseVoice");
        btnSaveAws.setOnClickListener(v -> {
            store.cloudAsrUrl = etCloudAsrUrl.getText().toString().trim();
            store.cloudAsrKey = etCloudAsrKey.getText().toString().trim();
            store.cloudAsrModel = etCloudAsrModel.getText().toString().trim();
            store.save(this);
            Toast.makeText(this, store.cloudAsrUrl.isEmpty() ? "✅ ล้างลิงก์แล้ว (กลับไปใช้ Groq Cloud)" : "✅ บันทึกค่า SenseVoice แล้ว!", Toast.LENGTH_SHORT).show();
        });
        TextView btnTestAws = makeSecondaryBtn("🧪 ทดสอบเชื่อมต่อ");
        btnTestAws.setOnClickListener(v -> {
            String raw = etCloudAsrUrl.getText().toString().trim();
            if (raw.isEmpty()) {
                Toast.makeText(this, "กรุณาใส่ลิงก์ SenseVoice ก่อนทดสอบครับ", Toast.LENGTH_SHORT).show();
                return;
            }
            store.cloudAsrUrl = raw;
            store.cloudAsrKey = etCloudAsrKey.getText().toString().trim();
            store.cloudAsrModel = etCloudAsrModel.getText().toString().trim();
            store.save(this);
            String healthUrl = raw.replace("/v1/audio/transcriptions", "/health");
            if (healthUrl.equals(raw)) {
                int idx = raw.indexOf("/", 8);
                healthUrl = (idx > 0 ? raw.substring(0, idx) : raw) + "/health";
            }
            final String targetUrl = healthUrl;
            Toast.makeText(this, "กำลังทดสอบ " + targetUrl + "...", Toast.LENGTH_SHORT).show();
            new Thread(() -> {
                long t0 = System.currentTimeMillis();
                try {
                    java.net.HttpURLConnection conn = (java.net.HttpURLConnection) new java.net.URL(targetUrl).openConnection();
                    conn.setRequestMethod("GET");
                    conn.setConnectTimeout(8000);
                    conn.setReadTimeout(8000);
                    int codeResp = conn.getResponseCode();
                    long ms = System.currentTimeMillis() - t0;
                    runOnUiThread(() -> Toast.makeText(this,
                        codeResp >= 200 && codeResp < 300 ? "✅ เชื่อมต่อ SenseVoice สำเร็จ! (" + ms + " ms)" : "⚠️ เซิร์ฟเวอร์ตอบกลับ HTTP " + codeResp,
                        Toast.LENGTH_LONG).show());
                } catch (Exception e) {
                    runOnUiThread(() -> Toast.makeText(this, "❌ เชื่อมต่อไม่สำเร็จ: " + e.getMessage(), Toast.LENGTH_LONG).show());
                }
            }).start();
        });
        awsRow.addView(btnSaveAws, new LinearLayout.LayoutParams(0, -2, 1.15f));
        awsRow.addView(btnTestAws, rowLp(0.95f, 6));
        c1.addView(awsRow, marginTop(8));
        contentHost.addView(c1);

        // Card 2: AI Profiles
        LinearLayout c2 = makeCard();
        c2.addView(makeText("2. 🤖 โปรไฟล์ AI แปลภาษา (เซฟเก็บไม่หาย)", 15, TEXT_MAIN, true));
        c2.addView(makeText("แตะที่โปรไฟล์เพื่อใส่ API Key / แก้ชื่อโมเดล / ตั้งเป็นตัวหลักหรือสำรอง", 12, TEXT_SUB, false), marginTop(2));

        for (V2Store.AiProfile p : store.profiles) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL); row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(10), dp(10), dp(10), dp(10)); row.setBackgroundResource(R.drawable.bg_v2_input);
            LinearLayout info = new LinearLayout(this); info.setOrientation(LinearLayout.VERTICAL);
            String tag = p.id.equals(store.primaryProfileId) ? " [ตัวหลัก]" : (p.id.equals(store.fallbackProfileId) ? " [สำรอง]" : "");
            info.addView(makeText(p.name + tag, 13, TEXT_MAIN, true));
            String keyState = (p.apiKey == null || p.apiKey.trim().isEmpty()) ? "ยังไม่ใส่คีย์" : "✅ มีคีย์แล้ว";
            info.addView(makeText("Model: " + (p.model.isEmpty() ? "(ยังไม่ระบุ)" : p.model) + " · " + keyState, 11, TEXT_SUB, false));
            row.addView(info, new LinearLayout.LayoutParams(0, -2, 1f));
            TextView btnEdit = makeSecondaryBtn("ตั้งค่า");
            btnEdit.setOnClickListener(v -> showEditProfileDialog(p));
            row.addView(btnEdit);
            c2.addView(row, marginTop(8));
        }

        c2.addView(makeText("โมเดลตรวจคุณภาพ / ซ่อมคำแปล (QA & Repair):", 12, TEXT_SUB, false), marginTop(12));
        String[] qaLabels = new String[store.profiles.size()];
        String[] qaIds = new String[store.profiles.size()];
        int selectedQa = 0;
        for (int i = 0; i < store.profiles.size(); i++) {
            V2Store.AiProfile profile = store.profiles.get(i);
            qaIds[i] = profile.id;
            qaLabels[i] = profile.name + (profile.apiKey == null || profile.apiKey.trim().isEmpty() ? " · ยังไม่ใส่ Key" : "");
            if (profile.id.equals(store.qaProfileId)) selectedQa = i;
        }
        Spinner spQaProfile = new Spinner(this);
        spQaProfile.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, qaLabels));
        spQaProfile.setSelection(selectedQa);
        spQaProfile.setBackgroundResource(R.drawable.bg_v2_input);
        spQaProfile.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (position >= 0 && position < qaIds.length && !qaIds[position].equals(store.qaProfileId)) {
                    store.qaProfileId = qaIds[position];
                    store.save(SubXV2MainActivity.this);
                    Toast.makeText(SubXV2MainActivity.this, "ตั้งค่าโมเดล QA / Repair แล้ว", Toast.LENGTH_SHORT).show();
                }
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
        c2.addView(spQaProfile, marginTop(4));
        c2.addView(makeText("หากโมเดล QA ไม่มี Key ระบบจะใช้โมเดลสำรอง แล้วจึงใช้โมเดลหลัก", 11, TEXT_SUB, false), marginTop(3));

        LinearLayout pActions = new LinearLayout(this); pActions.setOrientation(LinearLayout.HORIZONTAL);
        TextView btnAddCustom = makePrimaryBtn("+ เพิ่ม Custom AI");
        btnAddCustom.setOnClickListener(v -> {
            V2Store.AiProfile np = new V2Store.AiProfile();
            np.id = "custom_" + UUID.randomUUID().toString().substring(0, 6);
            np.name = "Custom AI ใหม่"; np.type = "custom"; np.baseUrl = "https://"; np.model = ""; np.apiKey = "";
            store.profiles.add(np); store.save(this); showEditProfileDialog(np);
        });
        TextView btnPrompt = makeSecondaryBtn("📝 Prompt & Memory");
        btnPrompt.setOnClickListener(v -> showPromptMemoryDialog());
        pActions.addView(btnAddCustom, new LinearLayout.LayoutParams(0, -2, 1f));
        pActions.addView(btnPrompt, rowLp(1f, 8));
        c2.addView(pActions, marginTop(10));
        contentHost.addView(c2, marginTop(12));

        // Card 3: Default Export
        LinearLayout c3 = makeCard();
        c3.addView(makeText("3. 📁 การส่งออกและตั้งชื่อเริ่มต้น", 15, TEXT_MAIN, true));
        c3.addView(makeText("โฟลเดอร์ปลายทาง: Downloads/SubX_SRT/", 12, EMERALD, true), marginTop(4));
        EditText etDefPrefix = makeInput("Prefix เช่น th_, ch_, en_", store.defaultPrefix);
        c3.addView(etDefPrefix, marginTop(6));
        TextView btnSavePrefix = makeSecondaryBtn("บันทึก Prefix เริ่มต้น");
        btnSavePrefix.setOnClickListener(v -> {
            store.defaultPrefix = etDefPrefix.getText().toString().trim(); store.save(this);
            Toast.makeText(this, "บันทึก Prefix แล้ว (" + store.defaultPrefix + ")", Toast.LENGTH_SHORT).show();
        });
        c3.addView(btnSavePrefix, marginTop(6));
        contentHost.addView(c3, marginTop(12));

        // Card 4: Backup & Restore JSON
        LinearLayout c4 = makeCard();
        c4.addView(makeText("4. 💾 สำรองและกู้คืนการตั้งค่า (.json)", 15, TEXT_MAIN, true));
        c4.addView(makeText("เก็บโปรไฟล์ AI, คีย์, System Memory และ Prompt ไว้ที่ Downloads/SubX_Backup/", 12, TEXT_SUB, false), marginTop(2));
        LinearLayout bkRow = new LinearLayout(this); bkRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView btnBackup = makePrimaryBtn("💾 สำรองข้อมูล");
        btnBackup.setOnClickListener(v -> showBackupDialog());
        TextView btnRestore = makeSecondaryBtn("📥 กู้คืนจากไฟล์");
        btnRestore.setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE); i.setType("*/*");
            importBackupLauncher.launch(i);
        });
        bkRow.addView(btnBackup, new LinearLayout.LayoutParams(0, -2, 1f));
        bkRow.addView(btnRestore, rowLp(1f, 8));
        c4.addView(bkRow, marginTop(10));
        contentHost.addView(c4, marginTop(12));

        // Card 5: Classic Studio Shortcut
        LinearLayout c5 = makeCard();
        c5.addView(makeText("5. 🎬 โหมดขั้นสูง (Studio / ฝังซับ MP4)", 14, TEXT_MAIN, true));
        c5.addView(makeText("ซ่อนไว้เพื่อความสะอาดตา — แตะปุ่มด้านล่างหากต้องการเปิดหน้า Studio เดิมเพื่อพรีวิววิดีโอหรือฝังซับ Hardsub", 12, TEXT_SUB, false), marginTop(2));
        TextView btnClassic = makeSecondaryBtn("เปิดโหมด Studio เดิม (วิดีโอ & Hardsub)");
        btnClassic.setOnClickListener(v -> {
            try {
                startActivity(new Intent(this, Class.forName("com.subx.studio.ui.SubXProMainActivity")));
            } catch (Exception e) {
                Toast.makeText(this, "ไม่พบหน้า Studio เดิม: " + e.getMessage(), Toast.LENGTH_SHORT).show();
            }
        });
        c5.addView(btnClassic, marginTop(8));
        contentHost.addView(c5, marginTop(12));
    }

    private void showEditProfileDialog(V2Store.AiProfile p) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL); box.setPadding(dp(18), dp(12), dp(18), dp(12));
        EditText etName = new EditText(this); etName.setHint("ชื่อโปรไฟล์"); etName.setText(p.name);
        EditText etUrl = new EditText(this); etUrl.setHint("Base URL"); etUrl.setText(p.baseUrl);
        EditText etModel = new EditText(this); etModel.setHint("ชื่อ Model (พิมพ์เองได้)"); etModel.setText(p.model);
        EditText etKey = new EditText(this); etKey.setHint("API Key (ใส่หลายคีย์คั่นด้วย , ได้)"); etKey.setText(p.apiKey);

        box.addView(makeText("ชื่อโปรไฟล์:", 12, Color.DKGRAY, true)); box.addView(etName);
        if (!"gemini".equals(p.type)) { box.addView(makeText("Base URL:", 12, Color.DKGRAY, true)); box.addView(etUrl); }
        box.addView(makeText("Model:", 12, Color.DKGRAY, true)); box.addView(etModel);
        box.addView(makeText("API Key:", 12, Color.DKGRAY, true)); box.addView(etKey);

        CheckBox cbPrim = new CheckBox(this); cbPrim.setText("ตั้งเป็น AI ตัวหลัก (Primary)"); cbPrim.setChecked(p.id.equals(store.primaryProfileId));
        CheckBox cbFall = new CheckBox(this); cbFall.setText("ตั้งเป็น AI ตัวสำรอง (Fallback)"); cbFall.setChecked(p.id.equals(store.fallbackProfileId) && !p.id.equals(store.primaryProfileId));
        cbPrim.setOnCheckedChangeListener((b, chk) -> { if (chk) cbFall.setChecked(false); });
        cbFall.setOnCheckedChangeListener((b, chk) -> { if (chk) cbPrim.setChecked(false); });
        box.addView(cbPrim); box.addView(cbFall);

        new AlertDialog.Builder(this).setTitle("ตั้งค่าโปรไฟล์: " + p.name).setView(box)
            .setPositiveButton("บันทึก", (d, w) -> {
                p.name = etName.getText().toString().trim(); p.baseUrl = etUrl.getText().toString().trim();
                p.model = etModel.getText().toString().trim(); p.apiKey = etKey.getText().toString().trim();
                if (cbPrim.isChecked()) store.primaryProfileId = p.id;
                if (cbFall.isChecked()) store.fallbackProfileId = p.id;
                store.save(this);
                Toast.makeText(this, "✅ บันทึกโปรไฟล์แล้ว", Toast.LENGTH_SHORT).show();
            })
            .setNeutralButton("🧪 ทดสอบคีย์", (d, w) -> {
                p.baseUrl = etUrl.getText().toString().trim(); p.model = etModel.getText().toString().trim(); p.apiKey = etKey.getText().toString().trim();
                store.save(this);
                Toast.makeText(this, "กำลังทดสอบการเชื่อมต่อ " + p.name + "...", Toast.LENGTH_SHORT).show();
                new Thread(() -> {
                    try {
                        String res = V2AiTranslator.testProfile(p);
                        runOnUiThread(() -> Toast.makeText(this, "✅ ใช้งานได้! ตอบกลับ: " + res, Toast.LENGTH_LONG).show());
                    } catch (Exception e) {
                        runOnUiThread(() -> Toast.makeText(this, "❌ ทดสอบไม่ผ่าน: " + e.getMessage(), Toast.LENGTH_LONG).show());
                    }
                }).start();
            })
            .setNegativeButton("ยกเลิก", null).show();
    }

    private void showPromptMemoryDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL); box.setPadding(dp(18), dp(12), dp(18), dp(12));
        box.addView(makeText("System Memory (ชื่อตัวละคร / สรรพนาม / ศัพท์ประจำเรื่อง):", 12, Color.DKGRAY, true));
        EditText etMem = new EditText(this); etMem.setMinLines(3); etMem.setText(store.systemMemory); box.addView(etMem);
        box.addView(makeText("Glossary (คลังคำศัพท์ / ชื่อตัวละคร):", 12, Color.DKGRAY, true), marginTop(8));
        box.addView(makeText("ใส่หนึ่งรายการต่อบรรทัด เช่น 神 → เทพ, 林凡 → หลินฟาน, 师尊 → อาจารย์", 11, Color.GRAY, false));
        EditText etGlossary = new EditText(this); etGlossary.setMinLines(4); etGlossary.setText(store.glossaryText);
        etGlossary.setHint("ต้นฉบับ → คำแปลที่ต้องการ"); box.addView(etGlossary);
        box.addView(makeText("Custom Prompt (คำสั่งบังคับสไตล์การแปล):", 12, Color.DKGRAY, true), marginTop(8));
        EditText etPr = new EditText(this); etPr.setMinLines(4); etPr.setText(store.customPrompt); box.addView(etPr);

        new AlertDialog.Builder(this).setTitle("📝 Prompt & System Memory").setView(box)
            .setPositiveButton("บันทึก", (d, w) -> {
                store.systemMemory = etMem.getText().toString().trim();
                store.glossaryText = etGlossary.getText().toString().trim();
                store.customPrompt = etPr.getText().toString().trim();
                store.save(this);
                Toast.makeText(this, "✅ บันทึก Prompt & Memory แล้ว", Toast.LENGTH_SHORT).show();
            })
            .setNeutralButton("รีเซ็ตค่าเริ่มต้น", (d, w) -> {
                store.customPrompt = V2Store.DEFAULT_PROMPT; store.save(this);
                Toast.makeText(this, "รีเซ็ต Prompt เป็นค่าเริ่มต้นแล้ว", Toast.LENGTH_SHORT).show();
            })
            .setNegativeButton("ยกเลิก", null).show();
    }

    private void showBackupDialog() {
        CheckBox cbKeys = new CheckBox(this);
        cbKeys.setText("รวม API Key ไว้ในไฟล์สำรองด้วย (เก็บไว้ใช้ส่วนตัว ห้ามแชร์ให้ผู้อื่น)"); cbKeys.setChecked(true);
        LinearLayout box = new LinearLayout(this); box.setPadding(dp(18), dp(12), dp(18), dp(12)); box.addView(cbKeys);
        new AlertDialog.Builder(this).setTitle("💾 สำรองการตั้งค่าเป็น .JSON").setView(box)
            .setPositiveButton("สำรองทันที", (d, w) -> {
                try {
                    String path = store.exportBackupJson(this, cbKeys.isChecked());
                    Toast.makeText(this, "✅ สำรองข้อมูลแล้วที่: " + path, Toast.LENGTH_LONG).show();
                } catch (Exception e) {
                    Toast.makeText(this, "สำรองไม่สำเร็จ: " + e.getMessage(), Toast.LENGTH_LONG).show();
                }
            })
            .setNegativeButton("ยกเลิก", null).show();
    }

    private LinearLayout makeCard() {
        LinearLayout ll = new LinearLayout(this);
        ll.setOrientation(LinearLayout.VERTICAL); ll.setPadding(dp(14), dp(14), dp(14), dp(14));
        ll.setBackgroundResource(R.drawable.bg_v2_card); return ll;
    }

    private TextView makeText(String s, int sp, int color, boolean bold) {
        TextView tv = new TextView(this); tv.setText(s); tv.setTextSize(sp); tv.setTextColor(color);
        if (bold) tv.setTypeface(null, Typeface.BOLD); return tv;
    }

    private TextView makePrimaryBtn(String s) {
        TextView tv = makeText(s, 13, EMERALD_DARK_TEXT, true);
        tv.setGravity(Gravity.CENTER); tv.setPadding(dp(12), dp(12), dp(12), dp(12));
        tv.setBackgroundResource(R.drawable.bg_v2_btn_primary); return tv;
    }

    private TextView makeSecondaryBtn(String s) {
        TextView tv = makeText(s, 13, TEXT_MAIN, true);
        tv.setGravity(Gravity.CENTER); tv.setPadding(dp(12), dp(11), dp(12), dp(11));
        tv.setBackgroundResource(R.drawable.bg_v2_btn_secondary); return tv;
    }

    private TextView makeDangerBtn(String s) {
        TextView tv = makeText(s, 13, Color.parseColor("#FF7B72"), true);
        tv.setGravity(Gravity.CENTER); tv.setPadding(dp(10), dp(11), dp(10), dp(11));
        tv.setBackgroundResource(R.drawable.bg_v2_btn_danger); return tv;
    }

    private EditText makeInput(String hint, String val) {
        EditText et = new EditText(this); et.setHint(hint); et.setText(val);
        et.setHintTextColor(TEXT_SUB); et.setTextColor(TEXT_MAIN); et.setTextSize(13);
        et.setPadding(dp(12), dp(10), dp(12), dp(10)); et.setBackgroundResource(R.drawable.bg_v2_input); return et;
    }

    private TextView makeStateBadge(String st) {
        int bg = Color.parseColor("#30363D"), fg = TEXT_MAIN; String label = st;
        if (V2Store.STATE_QUEUED.equals(st)) label = "รอคิว";
        else if (V2Store.STATE_TRANSCRIBING.equals(st)) { bg = Color.parseColor("#1D4ED8"); label = "กำลังถอดเสียง"; }
        else if (V2Store.STATE_TRANSLATING.equals(st)) { bg = Color.parseColor("#7E22CE"); label = "กำลังแปล"; }
        else if (V2Store.STATE_COMPLETED.equals(st)) { bg = EMERALD; fg = EMERALD_DARK_TEXT; label = "เสร็จแล้ว"; }
        else if (V2Store.STATE_FAILED.equals(st)) { bg = Color.parseColor("#B91C1C"); label = "ผิดพลาด"; }
        else if (V2Store.STATE_CANCELLED.equals(st)) { bg = Color.parseColor("#6B7280"); label = "ยกเลิก"; }
        return makeBadge(label, bg, fg);
    }

    private TextView makeBadge(String text, int bgColor, int fgColor) {
        TextView tv = makeText(text, 11, fgColor, true);
        tv.setPadding(dp(10), dp(4), dp(10), dp(4));
        GradientDrawable gd = new GradientDrawable(); gd.setColor(bgColor); gd.setCornerRadius(dp(99));
        tv.setBackground(gd); return tv;
    }

    private LinearLayout.LayoutParams marginTop(int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2); lp.topMargin = dp(topDp); return lp;
    }

    private LinearLayout.LayoutParams rowLp(float w, int leftDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, w); lp.leftMargin = dp(leftDp); return lp;
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private String queryDisplayName(Uri uri) {
        try (Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) return c.getString(idx);
            }
        } catch (Exception ignored) {}
        String seg = uri.getLastPathSegment();
        return seg != null ? seg : "media_file";
    }

    private interface StrCb { void onChange(String s); }
    private TextWatcher simpleWatcher(StrCb cb) {
        return new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) { cb.onChange(s.toString()); }
        };
    }
}
