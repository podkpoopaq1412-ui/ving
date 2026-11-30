package com.ving.app;

import android.app.Activity;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.arthenica.ffmpegkit.FFmpegKit;
import com.arthenica.ffmpegkit.FFmpegSession;
import com.arthenica.ffmpegkit.FFprobeKit;
import com.arthenica.ffmpegkit.MediaInformation;
import com.arthenica.ffmpegkit.MediaInformationSession;
import com.arthenica.ffmpegkit.ReturnCode;
import com.arthenica.ffmpegkit.StreamInformation;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends Activity {

    private static final int REQ_PICK = 1;
    private static final int REQ_SAVE = 2;

    private static final int[] EQ_F = {20, 40, 63, 80, 100, 160, 250, 400, 630, 800,
            1000, 1600, 2500, 4000, 6300, 8000, 10000, 12500, 16000, 20000};
    private static final double[] EQ_G = {0, 0, 1.0, 3.5, 5.0, 5.5, 5.8, 6.4, 6.4, 7.0,
            7.6, 7.5, 8.0, 7.9, 7.2, 6.7, 6.3, 5.8, 5.5, 5.3};

    private static final Pattern P_CHANNEL = Pattern.compile("Channel:\\s*(\\d+)");
    private static final Pattern P_DC = Pattern.compile("DC offset:\\s*(\\S+)");
    private static final Pattern P_PEAK = Pattern.compile("Peak level dB:\\s*(\\S+)");

    private TextView status;
    private ScrollView scroll;
    private Button pickBtn, cancelBtn, saveBtn;
    private ProgressBar bar;

    private volatile boolean busy = false;
    private volatile boolean cancelled = false;
    private File outFile = null;
    private String outName = "ving.ogg";

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        buildUi();
        if (b == null) handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(32, 64, 32, 32);

        pickBtn = new Button(this);
        pickBtn.setText("เลือกไฟล์เสียง (แล้วเริ่มทำเลย)");
        pickBtn.setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_GET_CONTENT);
            i.setType("audio/*");
            i.addCategory(Intent.CATEGORY_OPENABLE);
            startActivityForResult(Intent.createChooser(i, "เลือกไฟล์เสียง"), REQ_PICK);
        });

        cancelBtn = new Button(this);
        cancelBtn.setText("ยกเลิก");
        cancelBtn.setVisibility(View.GONE);
        cancelBtn.setOnClickListener(v -> {
            cancelled = true;
            FFmpegKit.cancel();
        });

        saveBtn = new Button(this);
        saveBtn.setText("บันทึกไฟล์ .ogg");
        saveBtn.setVisibility(View.GONE);
        saveBtn.setOnClickListener(v -> launchSave());

        bar = new ProgressBar(this);
        bar.setIndeterminate(true);
        bar.setVisibility(View.GONE);

        status = new TextView(this);
        status.setTextSize(14);
        status.setText("แชร์ไฟล์เสียงมาที่แอปนี้ หรือกดปุ่มด้านบน\n");
        scroll = new ScrollView(this);
        scroll.addView(status);

        root.addView(pickBtn);
        root.addView(cancelBtn);
        root.addView(saveBtn);
        root.addView(bar);
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);
    }

    @SuppressWarnings("deprecation")
    private void handleIntent(Intent intent) {
        if (intent == null) return;
        Uri u = null;
        if (Intent.ACTION_SEND.equals(intent.getAction())) {
            u = intent.getParcelableExtra(Intent.EXTRA_STREAM);
        } else if (Intent.ACTION_VIEW.equals(intent.getAction())) {
            u = intent.getData();
        }
        if (u != null) start(u);
    }

    @Override
    @SuppressWarnings("deprecation")
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        final Uri uri = data.getData();
        if (req == REQ_PICK) {
            start(uri);
        } else if (req == REQ_SAVE) {
            new Thread(() -> {
                try (InputStream in = new FileInputStream(outFile);
                     OutputStream out = getContentResolver().openOutputStream(uri, "w")) {
                    copy(in, out);
                    runOnUiThread(() -> Toast.makeText(this, "บันทึกแล้ว", Toast.LENGTH_LONG).show());
                    say("บันทึกไฟล์เรียบร้อย");
                } catch (Exception e) {
                    say("บันทึกไม่สำเร็จ: " + e);
                }
            }).start();
        }
    }

    @SuppressWarnings("deprecation")
    private void launchSave() {
        if (outFile == null || !outFile.exists()) return;
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("audio/ogg");
        i.putExtra(Intent.EXTRA_TITLE, outName);
        startActivityForResult(i, REQ_SAVE);
    }

    // ---------------------------------------------------------------- UI helpers

    private void say(final String s) {
        runOnUiThread(() -> {
            status.append(s + "\n");
            scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
        });
    }

    private void setBusy(final boolean b) {
        busy = b;
        runOnUiThread(() -> {
            pickBtn.setEnabled(!b);
            cancelBtn.setVisibility(b ? View.VISIBLE : View.GONE);
            bar.setVisibility(b ? View.VISIBLE : View.GONE);
            if (b) {
                saveBtn.setVisibility(View.GONE);
                getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            } else {
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            }
        });
    }

    // ---------------------------------------------------------------- pipeline

    private void start(final Uri uri) {
        if (busy) return;
        setBusy(true);
        cancelled = false;
        outFile = null;
        runOnUiThread(() -> status.setText(""));
        new Thread(() -> process(uri)).start();
    }

    private void process(Uri uri) {
        File cache = getCacheDir();
        File in = new File(cache, "in.bin");
        File t1 = new File(cache, "t1.raw");
        File t4 = new File(cache, "t4.raw");
        File out = new File(cache, "out.ogg");
        try {
            outName = displayName(uri) + "_ving.ogg";
            say("คัดลอกไฟล์ต้นฉบับ...");
            try (InputStream is = getContentResolver().openInputStream(uri);
                 OutputStream os = new FileOutputStream(in)) {
                copy(is, os);
            }

            // 0) sample rate
            int sr = probeSampleRate(in);
            boolean forceRate = false;
            if (sr < 8000 || sr > 192000) {
                sr = 44100;
                forceRate = true;
            }
            final String srS = String.valueOf(sr);
            say("sample rate = " + sr + " Hz (สเตอริโอ)");

            // 1) ช้าลงแบบเทป x0.625 สองรอบ -> raw float32 stereo
            int r = (int) Math.rint(sr * 0.625);
            String slow = (forceRate ? "aresample=" + sr + "," : "")
                    + "asetrate=" + r + ",aresample=" + sr
                    + ",asetrate=" + r + ",aresample=" + sr;
            runFF("[1/6] ช้าลงแบบเทป...", new String[]{
                    "-y", "-i", in.getPath(), "-map", "0:a:0", "-vn",
                    "-af", slow, "-ac", "2", "-ar", srS,
                    "-c:a", "pcm_f32le", "-f", "f32le", t1.getPath()});
            in.delete();
            long n1 = t1.length() / 8; // 2 ch * 4 bytes
            if (n1 <= 0) throw new IOException("ไฟล์ว่าง/ถอดรหัสไม่ได้");

            // 2) DC offset รายแชนเนล
            String log = runFF("[2/6] วัด DC offset...", new String[]{
                    "-y", "-f", "f32le", "-ar", srS, "-ac", "2", "-i", t1.getPath(),
                    "-af", "astats", "-f", "null", "-"});
            double[] dc = parseDc(log);
            say(String.format(Locale.US, "DC offset L=%.6f R=%.6f", dc[0], dc[1]));

            // 3+4) ลบ DC -> EQ -> ตัดหางเท่าเดิม -> time-stretch x2.56
            StringBuilder entries = new StringBuilder();
            for (int i = 0; i < EQ_F.length; i++) {
                if (EQ_F[i] >= sr / 2.0) continue;
                if (entries.length() > 0) entries.append(';');
                entries.append("entry(").append(EQ_F[i]).append(',')
                        .append(String.format(Locale.US, "%s", EQ_G[i])).append(')');
            }
            String delay = String.format(Locale.US, "%.10f", 4096.0 / sr);
            String af = String.format(Locale.US,
                    "aeval=val(0)-(%.9f)|val(1)-(%.9f):c=same,", dc[0], dc[1])
                    + "firequalizer=gain_entry='" + entries + "':delay=" + delay
                    + ":accuracy=1:wfunc=hann:fixed=on:zero_phase=on,"
                    + "asetpts=N/SR/TB,atrim=end_sample=" + n1 + ","
                    + "atempo=2.0,atempo=1.28";
            runFF("[3/6] ลบ DC + EQ + เร่งคืน (ใช้เวลานานสุด)...", new String[]{
                    "-y", "-f", "f32le", "-ar", srS, "-ac", "2", "-i", t1.getPath(),
                    "-af", af, "-c:a", "pcm_f32le", "-f", "f32le", t4.getPath()});
            t1.delete();

            // 5) peak
            log = runFF("[4/6] วัด peak...", new String[]{
                    "-y", "-f", "f32le", "-ar", srS, "-ac", "2", "-i", t4.getPath(),
                    "-af", "astats", "-f", "null", "-"});
            double peak = parsePeak(log);
            double gain = Double.isInfinite(peak) || Double.isNaN(peak) ? 0.0 : (-1.0 - peak);
            say(String.format(Locale.US, "peak = %.3f dB, gain = %.3f dB", peak, gain));

            // 6) encode Ogg Vorbis
            String vol = String.format(Locale.US, "volume=%.6fdB:precision=float", gain);
            String[] enc;
            if (sr >= 44100) {
                enc = new String[]{"-y", "-f", "f32le", "-ar", srS, "-ac", "2", "-i", t4.getPath(),
                        "-af", vol, "-c:a", "libvorbis", "-b:a", "192k",
                        "-ar", srS, "-ac", "2", out.getPath()};
            } else {
                enc = new String[]{"-y", "-f", "f32le", "-ar", srS, "-ac", "2", "-i", t4.getPath(),
                        "-af", vol, "-c:a", "libvorbis", "-q:a", "6",
                        "-ar", srS, "-ac", "2", out.getPath()};
            }
            runFF("[5/6] เข้ารหัส Ogg Vorbis...", enc);
            t4.delete();

            outFile = out;
            say(String.format(Locale.US, "[6/6] เสร็จแล้ว: %s (%.1f MB)",
                    outName, out.length() / 1048576.0));
            runOnUiThread(() -> {
                saveBtn.setVisibility(View.VISIBLE);
                launchSave();
            });
        } catch (Exception e) {
            say("ผิดพลาด: " + e.getMessage());
            in.delete();
            t1.delete();
            t4.delete();
        } finally {
            setBusy(false);
        }
    }

    private String runFF(String step, String[] args) throws IOException {
        if (cancelled) throw new IOException("ยกเลิกแล้ว");
        say(step);
        FFmpegSession s = FFmpegKit.executeWithArguments(args);
        String log = s.getAllLogsAsString();
        if (log == null) log = "";
        if (!ReturnCode.isSuccess(s.getReturnCode())) {
            if (cancelled) throw new IOException("ยกเลิกแล้ว");
            String tail = log.length() > 1500 ? log.substring(log.length() - 1500) : log;
            throw new IOException("ffmpeg ล้มเหลว\n" + tail);
        }
        return log;
    }

    private int probeSampleRate(File f) {
        try {
            MediaInformationSession s = FFprobeKit.getMediaInformation(f.getPath());
            MediaInformation mi = s.getMediaInformation();
            if (mi == null || mi.getStreams() == null) return 0;
            for (StreamInformation si : mi.getStreams()) {
                if ("audio".equals(si.getType()) && si.getSampleRate() != null) {
                    return Integer.parseInt(si.getSampleRate().trim());
                }
            }
        } catch (Exception ignored) {
        }
        return 0;
    }

    // astats: บรรทัด "Channel: n" ตามด้วย "DC offset: x" ... จนถึงส่วน "Overall"
    private double[] parseDc(String log) {
        double[] dc = {0, 0};
        int ch = -1;
        for (String line : log.split("\n")) {
            if (line.contains("Overall")) break;
            Matcher m = P_CHANNEL.matcher(line);
            if (m.find()) {
                ch = Integer.parseInt(m.group(1));
                continue;
            }
            m = P_DC.matcher(line);
            if (m.find() && ch >= 1 && ch <= 2) {
                try {
                    dc[ch - 1] = Double.parseDouble(m.group(1));
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return dc;
    }

    private double parsePeak(String log) {
        double best = Double.NEGATIVE_INFINITY;
        Matcher m = P_PEAK.matcher(log);
        while (m.find()) {
            String t = m.group(1).toLowerCase(Locale.US);
            if (t.contains("inf") || t.contains("nan")) continue;
            try {
                best = Math.max(best, Double.parseDouble(t));
            } catch (NumberFormatException ignored) {
            }
        }
        return best;
    }

    private String displayName(Uri u) {
        String name = null;
        try (Cursor c = getContentResolver().query(u, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (i >= 0) name = c.getString(i);
            }
        } catch (Exception ignored) {
        }
        if (name == null) name = u.getLastPathSegment();
        if (name == null) name = "audio";
        int d = name.lastIndexOf('.');
        if (d > 0) name = name.substring(0, d);
        return name;
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
    }
}
