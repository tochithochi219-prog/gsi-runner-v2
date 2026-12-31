package com.example.gsirunner;

import android.app.Activity;
import android.os.Build;
import android.os.Bundle;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import java.io.File;
import java.util.Arrays;

public class MainActivity extends Activity {
    private TextView logView;
    private EditText ramInput;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        ramInput = findViewById(R.id.ramInput);
        logView = findViewById(R.id.logView);
        Button btnCheck = findViewById(R.id.btnCheck);

        btnCheck.setOnClickListener(v -> runCheck());
    }

    private void runCheck() {
        String ram = ramInput.getText().toString().trim();
        if (ram.isEmpty()) ram = "1024";

        File nativeDir = new File(getApplicationInfo().nativeLibraryDir);
        File qemuBin = new File(nativeDir, "libqemu.so");

        String info = "Target RAM: " + ram + " MB\n"
                + "Device: " + Build.MANUFACTURER + " " + Build.MODEL + "\n"
                + "ABIs: " + Arrays.toString(Build.SUPPORTED_ABIS) + "\n"
                + "CPU cores: " + Runtime.getRuntime().availableProcessors() + "\n"
                + "nativeLibraryDir: " + nativeDir.getAbsolutePath() + "\n"
                + "libqemu.so exists: " + qemuBin.exists();

        logView.setText(info);
    }
}
