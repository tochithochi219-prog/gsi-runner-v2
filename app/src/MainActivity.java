package com.example.gsirunner;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.widget.Button;
import android.widget.EditText;
import android.widget.RadioGroup;
import android.widget.TextView;
import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.Arrays;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public class MainActivity extends Activity {
    private static final int REQ_PICK_FIRMWARE = 1001;

    private TextView logView;
    private EditText ramInput;
    private RadioGroup modeGroup;
    private File importedFile;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        modeGroup = findViewById(R.id.modeGroup);
        ramInput = findViewById(R.id.ramInput);
        logView = findViewById(R.id.logView);

        Button btnPickFile = findViewById(R.id.btnPickFile);
        Button btnCheck = findViewById(R.id.btnCheck);
        Button btnPrepareQemu = findViewById(R.id.btnPrepareQemu);

        btnPickFile.setOnClickListener(v -> openFirmwarePicker());
        btnCheck.setOnClickListener(v -> runCheck());
        btnPrepareQemu.setOnClickListener(v -> prepareQemuCommand());
    }

    private void openFirmwarePicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
            "application/octet-stream",
            "application/zip",
            "application/x-tar",
            "application/x-gzip",
            "text/plain",
            "*/*"
        });
        startActivityForResult(intent, REQ_PICK_FIRMWARE);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_FIRMWARE && resultCode == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            try {
                File fwDir = new File(getFilesDir(), "firmware");
                if (!fwDir.exists()) fwDir.mkdirs();

                String name = queryDisplayName(uri);
                if (name == null || name.trim().isEmpty()) {
                    name = "firmware_" + System.currentTimeMillis() + ".bin";
                }
                name = name.replaceAll("[^a-zA-Z0-9._-]", "_");

                File outFile = new File(fwDir, name);
                copyUriToFile(uri, outFile);
                importedFile = outFile;

                String lower = name.toLowerCase(Locale.ROOT);
                String extra = "";
                if (lower.endsWith(".zip")) {
                    File extractDir = new File(fwDir, name + "_extracted");
                    int count = extractZipSafely(outFile, extractDir);
                    extra = "\nExtracted ZIP entries: " + count + " -> " + extractDir.getAbsolutePath();
                } else if (lower.endsWith(".tar") || lower.endsWith(".tar.md5") || lower.endsWith(".md5")) {
                    extra = "\nNote: TAR/MD5 detected (ใช้ tar/md5sum ใน native helper เพื่อแตกหรือตรวจ checksum)";
                }

                logView.setText("Imported: " + outFile.getAbsolutePath()
                        + "\nSize: " + outFile.length() + " bytes" + extra);
            } catch (Exception e) {
                logView.setText("Import failed: " + e.getMessage());
            }
        }
    }

    private String queryDisplayName(Uri uri) {
        try (android.database.Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) return c.getString(idx);
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private void copyUriToFile(Uri uri, File dst) throws Exception {
        try (InputStream in = getContentResolver().openInputStream(uri);
             FileOutputStream out = new FileOutputStream(dst)) {
            if (in == null) throw new IllegalStateException("Cannot open URI");
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            out.flush();
        }
    }

    private int extractZipSafely(File zipFile, File destDir) throws Exception {
        if (!destDir.exists()) destDir.mkdirs();
        String canonicalDest = destDir.getCanonicalPath() + File.separator;
        int count = 0;

        try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(new java.io.FileInputStream(zipFile)))) {
            ZipEntry entry;
            byte[] buf = new byte[8192];
            while ((entry = zis.getNextEntry()) != null) {
                File out = new File(destDir, entry.getName());
                String canonicalOut = out.getCanonicalPath();
                if (!canonicalOut.startsWith(canonicalDest)) {
                    throw new SecurityException("Blocked Zip Slip: " + entry.getName());
                }
                if (entry.isDirectory()) {
                    out.mkdirs();
                } else {
                    File parent = out.getParentFile();
                    if (parent != null && !parent.exists()) parent.mkdirs();
                    try (FileOutputStream fos = new FileOutputStream(out)) {
                        int n;
                        while ((n = zis.read(buf)) > 0) fos.write(buf, 0, n);
                    }
                    count++;
                }
                zis.closeEntry();
            }
        }
        return count;
    }

    private int getRamMb() {
        String raw = ramInput.getText().toString().trim();
        try {
            int v = Integer.parseInt(raw);
            if (v < 256) return 256;
            if (v > 8192) return 8192;
            return v;
        } catch (Exception e) {
            return 1024;
        }
    }

    private String getModeName() {
        int id = modeGroup.getCheckedRadioButtonId();
        if (id == R.id.modeEco) return "ECO";
        if (id == R.id.modePerf) return "PERF";
        return "BALANCED";
    }

    private int getCpuThreadsForMode(String mode) {
        int cores = Math.max(1, Runtime.getRuntime().availableProcessors());
        if ("ECO".equals(mode)) return Math.min(2, cores);
        if ("PERF".equals(mode)) return Math.max(1, cores - 1);
        return Math.max(1, cores / 2);
    }

    private void runCheck() {
        String mode = getModeName();
        int ram = getRamMb();
        int threads = getCpuThreadsForMode(mode);

        File nativeDir = new File(getApplicationInfo().nativeLibraryDir);
        File qemuBin = new File(nativeDir, "libqemu.so");

        String info = "Mode: " + mode + " (threads=" + threads + ")\n"
                + "Target RAM: " + ram + " MB\n"
                + "Device: " + Build.MANUFACTURER + " " + Build.MODEL + "\n"
                + "ABIs: " + Arrays.toString(Build.SUPPORTED_ABIS) + "\n"
                + "CPU cores: " + Runtime.getRuntime().availableProcessors() + "\n"
                + "nativeLibraryDir: " + nativeDir.getAbsolutePath() + "\n"
                + "libqemu.so exists: " + qemuBin.exists() + "\n"
                + "Imported file: " + (importedFile != null ? importedFile.getAbsolutePath() : "none");

        logView.setText(info);
    }

    private void prepareQemuCommand() {
        String mode = getModeName();
        int ram = getRamMb();
        int threads = getCpuThreadsForMode(mode);

        File nativeDir = new File(getApplicationInfo().nativeLibraryDir);
        File qemuBin = new File(nativeDir, "libqemu.so");
        String imagePath = (importedFile != null) ? importedFile.getAbsolutePath() : "<select_img_or_tar>";

        String cmd = qemuBin.getAbsolutePath()
                + " -accel tcg,thread=multi"
                + " -cpu max"
                + " -smp " + threads
                + " -m " + ram
                + " -drive file=" + imagePath + ",format=raw,if=virtio";

        String status = qemuBin.exists()
                ? "Engine found. Ready to launch via ProcessBuilder."
                : "Missing libqemu.so in nativeLibraryDir (ต้อง build NDK/QEMU แยกมาใส่ app/libs/arm64-v8a ก่อน)";

        logView.setText(status + "\n\nCommand:\n" + cmd);
    }
}
