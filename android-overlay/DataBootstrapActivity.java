package net.munique.openmu.game;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Man hinh khoi chay truoc BootstrapActivity:
 * - Neu MobilePreferences.isGameDataReady() == true (filesDir/game/.openmu-data-version khop BuildConfig.GAME_DATA_VERSION)
 *   -> chuyen thang sang BootstrapActivity (khong can mang).
 * - Neu chua co data -> tai MuMain-data-*.tar.gz + .sha256 tu GitHub Releases, xac minh SHA-256 & giai nen vao filesDir/game/.
 */
public class DataBootstrapActivity extends Activity {

    private TextView statusView;
    private TextView detailView;
    private ProgressBar progressBar;
    private Button retryButton;
    private Button continueOfflineButton;

    private String dataTag = "";
    private String dataUrl = "";
    private String sha256Url = "";
    private String targetActivity = "";
    private boolean forceCheckUpdate = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        forceCheckUpdate = getIntent().getBooleanExtra("check_update", false);

        loadConfig();
        File dataRoot = MobilePreferences.dataRoot(this);

        if (!forceCheckUpdate && GitHubDataDownloader.isDataReady(dataRoot, BuildConfig.GAME_DATA_VERSION)) {
            launchBootstrap();
            return;
        }

        buildUi();
        startDownload();
    }

    private void loadConfig() {
        Map<String, String> map = new HashMap<>();
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(getAssets().open("data_source.ini"), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#") || line.startsWith(";") || line.startsWith("[")) {
                    continue;
                }
                int eq = line.indexOf('=');
                if (eq > 0) {
                    map.put(line.substring(0, eq).trim(), line.substring(eq + 1).trim());
                }
            }
        } catch (IOException ignored) {
        }
        dataTag = map.getOrDefault("DataTag", "");
        dataUrl = map.getOrDefault("DataUrl", "");
        sha256Url = map.getOrDefault("Sha256Url", "");
        targetActivity = map.getOrDefault("TargetActivity", "net.munique.openmu.game.BootstrapActivity");
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setPadding(48, 48, 48, 48);
        root.setBackgroundColor(Color.parseColor("#111318"));

        TextView title = new TextView(this);
        title.setText("MU Online (OpenMU) — Tải dữ liệu");
        title.setTextColor(Color.WHITE);
        title.setTextSize(20f);
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        statusView = new TextView(this);
        statusView.setText("Đang chuẩn bị...");
        statusView.setTextColor(Color.parseColor("#D6DBE7"));
        statusView.setTextSize(15f);
        statusView.setPadding(0, 24, 0, 12);
        statusView.setGravity(Gravity.CENTER);
        root.addView(statusView);

        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        LinearLayout.LayoutParams pbParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        );
        pbParams.topMargin = 12;
        pbParams.bottomMargin = 12;
        root.addView(progressBar, pbParams);

        detailView = new TextView(this);
        detailView.setText("Phiên bản gói dữ liệu: " + dataTag);
        detailView.setTextColor(Color.parseColor("#8E96A8"));
        detailView.setTextSize(13f);
        detailView.setGravity(Gravity.CENTER);
        root.addView(detailView);

        retryButton = new Button(this);
        retryButton.setText("Thử tải lại");
        retryButton.setVisibility(View.GONE);
        retryButton.setOnClickListener(v -> startDownload());
        LinearLayout.LayoutParams btnParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        );
        btnParams.topMargin = 24;
        root.addView(retryButton, btnParams);

        continueOfflineButton = new Button(this);
        continueOfflineButton.setText("Vào game bằng dữ liệu cũ");
        continueOfflineButton.setVisibility(View.GONE);
        continueOfflineButton.setOnClickListener(v -> launchBootstrap());
        root.addView(continueOfflineButton, btnParams);

        setContentView(root);
    }

    private void startDownload() {
        retryButton.setVisibility(View.GONE);
        continueOfflineButton.setVisibility(View.GONE);
        progressBar.setIndeterminate(true);

        File dataRoot = MobilePreferences.dataRoot(this);
        new Thread(() -> {
            try {
                GitHubDataDownloader.downloadVerifyAndExtract(
                        getCacheDir(),
                        dataRoot,
                        BuildConfig.GAME_DATA_VERSION,
                        dataUrl,
                        sha256Url,
                        new GitHubDataDownloader.ProgressListener() {
                            @Override
                            public void onStatus(String message) {
                                runOnUiThread(() -> statusView.setText(message));
                            }

                            @Override
                            public void onProgress(int percent, long downloadedBytes, long totalBytes) {
                                runOnUiThread(() -> {
                                    if (percent >= 0) {
                                        progressBar.setIndeterminate(false);
                                        progressBar.setProgress(percent);
                                        detailView.setText(String.format(
                                                Locale.ROOT,
                                                "%.1f MB / %.1f MB (%d%%)",
                                                downloadedBytes / (1024.0 * 1024.0),
                                                totalBytes / (1024.0 * 1024.0),
                                                percent
                                        ));
                                    } else {
                                        progressBar.setIndeterminate(true);
                                        detailView.setText(String.format(
                                                Locale.ROOT,
                                                "Đã tải %.1f MB",
                                                downloadedBytes / (1024.0 * 1024.0)
                                        ));
                                    }
                                });
                            }
                        }
                );
                runOnUiThread(this::launchBootstrap);
            } catch (Exception e) {
                runOnUiThread(() -> {
                    progressBar.setIndeterminate(false);
                    statusView.setText("Không tải được dữ liệu: " + e.getMessage());
                    retryButton.setVisibility(View.VISIBLE);
                    if (GitHubDataDownloader.hasAnyInstalledData(dataRoot)) {
                        continueOfflineButton.setVisibility(View.VISIBLE);
                    }
                });
            }
        }, "mu-data-bootstrap").start();
    }

    private void launchBootstrap() {
        try {
            Class<?> cls = Class.forName(targetActivity);
            startActivity(new Intent(this, cls));
            finish();
        } catch (ClassNotFoundException e) {
            if (statusView != null) {
                statusView.setText("Không tìm thấy Activity: " + targetActivity);
            }
        }
    }
}
