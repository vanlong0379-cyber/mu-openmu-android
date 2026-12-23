package net.munique.openmu.game;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;

/**
 * Tai goi du lieu MuMain (.tar.gz + .sha256) tu GitHub Releases, ho tro resume,
 * xac thuc SHA-256 truoc khi giai nen an toan (chan path traversal) vao filesDir/game/
 * va ghi marker .openmu-data-version khop voi MobilePreferences.isGameDataReady().
 */
public final class GitHubDataDownloader {

    public interface ProgressListener {
        void onStatus(String message);
        void onProgress(int percent, long downloadedBytes, long totalBytes);
    }

    static final String VERSION_MARKER = ".openmu-data-version";

    private static final int CONNECT_TIMEOUT_MS = 15_000;
    private static final int READ_TIMEOUT_MS = 30_000;
    private static final int BUFFER_SIZE = 32 * 1024;
    private static final String USER_AGENT = "OpenMU-Android-Thin/1.0";

    private GitHubDataDownloader() {}

    public static boolean isDataReady(File dataRoot, String expectedVersion) {
        File versionFile = new File(dataRoot, VERSION_MARKER);
        File localDir = new File(dataRoot, "Data/Local");
        if (!versionFile.isFile() || !localDir.isDirectory()) {
            return false;
        }
        String installed = readTrimmedText(versionFile);
        return installed != null && installed.equals(expectedVersion);
    }

    public static boolean hasAnyInstalledData(File dataRoot) {
        return new File(dataRoot, "Data/Local").isDirectory();
    }

    public static void downloadVerifyAndExtract(
            File cacheDir,
            File dataRoot,
            String versionMarkerValue,
            String dataUrl,
            String sha256Url,
            ProgressListener listener
    ) throws Exception {
        if (!cacheDir.exists() && !cacheDir.mkdirs()) {
            throw new IOException("Không tạo được thư mục tạm: " + cacheDir);
        }

        File partFile = new File(cacheDir, "mumain_data.tar.gz.part");
        File stageDir = new File(cacheDir, "game_data_stage");

        listener.onStatus("Đang lấy mã kiểm tra SHA-256 từ GitHub...");
        String expectedSha256 = fetchExpectedSha256(sha256Url);
        if (expectedSha256 == null || expectedSha256.length() != 64) {
            throw new IOException("Không đọc được mã SHA-256 hợp lệ từ: " + sha256Url);
        }

        listener.onStatus("Đang tải dữ liệu game từ GitHub Releases...");
        downloadWithResume(dataUrl, partFile, listener);

        listener.onStatus("Đang kiểm tra toàn vẹn SHA-256...");
        String actualSha256 = computeSha256(partFile);
        if (!expectedSha256.equalsIgnoreCase(actualSha256)) {
            //noinspection ResultOfMethodCallIgnored
            partFile.delete();
            throw new IOException(
                    "Sai mã SHA-256! Mong đợi: " + expectedSha256 + ", thực tế: " + actualSha256
            );
        }

        listener.onStatus("Đang giải nén dữ liệu game (chờ 1–2 phút)...");
        deleteRecursively(stageDir);
        if (!stageDir.mkdirs()) {
            throw new IOException("Không tạo được thư mục tạm giải nén");
        }
        extractTarGzSafely(partFile, stageDir);

        File extractedData = findDirectoryNamed(stageDir, "Data");
        File extractedFonts = findDirectoryNamed(stageDir, "fonts");
        if (extractedData == null || !new File(extractedData, "Local").isDirectory()) {
            deleteRecursively(stageDir);
            throw new IOException("Gói dữ liệu không chứa thư mục Data/Local hợp lệ");
        }

        // Giu lai config.ini cu neu nguoi dung da chinh IP/cai dat
        File existingConfig = new File(dataRoot, "config.ini");
        File savedConfig = new File(cacheDir, "config.ini.bak");
        if (existingConfig.isFile()) {
            copyFile(existingConfig, savedConfig);
        }

        File backupDir = new File(dataRoot.getParentFile(), "game.backup");
        deleteRecursively(backupDir);
        if (dataRoot.exists() && !dataRoot.renameTo(backupDir)) {
            deleteRecursively(dataRoot);
        }
        if (!dataRoot.mkdirs()) {
            throw new IOException("Không tạo được thư mục dữ liệu đích: " + dataRoot);
        }

        moveOrCopy(extractedData, new File(dataRoot, "Data"));
        if (extractedFonts != null && extractedFonts.isDirectory()) {
            moveOrCopy(extractedFonts, new File(dataRoot, "fonts"));
        }
        if (savedConfig.isFile()) {
            copyFile(savedConfig, new File(dataRoot, "config.ini"));
            //noinspection ResultOfMethodCallIgnored
            savedConfig.delete();
        }

        // Marker phai khop BuildConfig.GAME_DATA_VERSION de MobilePreferences.isGameDataReady() tra ve true
        writeText(new File(dataRoot, VERSION_MARKER), versionMarkerValue);
        deleteRecursively(backupDir);
        deleteRecursively(stageDir);
        //noinspection ResultOfMethodCallIgnored
        partFile.delete();

        listener.onProgress(100, 1, 1);
        listener.onStatus("Hoàn tất! Đang vào game...");
    }

    private static String fetchExpectedSha256(String sha256Url) throws IOException {
        HttpURLConnection conn = openConnection(sha256Url);
        try {
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IOException("HTTP " + code + " khi tải SHA-256");
            }
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line = br.readLine();
                if (line == null) return null;
                String[] parts = line.trim().split("\\s+");
                return parts.length > 0 ? parts[0].toLowerCase(Locale.ROOT) : null;
            }
        } finally {
            conn.disconnect();
        }
    }

    private static void downloadWithResume(
            String url, File targetFile, ProgressListener listener
    ) throws IOException {
        long existing = targetFile.exists() ? targetFile.length() : 0L;
        HttpURLConnection conn = openConnection(url);
        if (existing > 0) {
            conn.setRequestProperty("Range", "bytes=" + existing + "-");
        }
        try {
            int code = conn.getResponseCode();
            boolean append = false;
            long totalBytes = -1L;

            if (code == HttpURLConnection.HTTP_PARTIAL) {
                append = true;
                long remaining = conn.getContentLengthLong();
                totalBytes = remaining >= 0 ? existing + remaining : -1L;
            } else if (code == HttpURLConnection.HTTP_OK) {
                existing = 0L;
                totalBytes = conn.getContentLengthLong();
            } else if (code == 416 && existing > 0) {
                return;
            } else {
                throw new IOException("HTTP " + code + " khi tải gói dữ liệu");
            }

            try (InputStream in = new BufferedInputStream(conn.getInputStream(), BUFFER_SIZE);
                 RandomAccessFile raf = new RandomAccessFile(targetFile, "rw")) {
                if (append) {
                    raf.seek(existing);
                } else {
                    raf.setLength(0L);
                }
                byte[] buf = new byte[BUFFER_SIZE];
                long downloaded = existing;
                long lastReport = 0L;
                int read;
                while ((read = in.read(buf)) != -1) {
                    raf.write(buf, 0, read);
                    downloaded += read;
                    long now = System.currentTimeMillis();
                    if (now - lastReport >= 200 || (totalBytes > 0 && downloaded >= totalBytes)) {
                        int pct = totalBytes > 0 ? (int) Math.min(99, (downloaded * 100L) / totalBytes) : -1;
                        listener.onProgress(pct, downloaded, totalBytes);
                        lastReport = now;
                    }
                }
            }
        } finally {
            conn.disconnect();
        }
    }

    private static HttpURLConnection openConnection(String urlStr) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setInstanceFollowRedirects(true);
        conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
        conn.setReadTimeout(READ_TIMEOUT_MS);
        conn.setRequestProperty("User-Agent", USER_AGENT);
        return conn;
    }

    private static String computeSha256(File file) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new BufferedInputStream(new FileInputStream(file), BUFFER_SIZE)) {
            byte[] buf = new byte[BUFFER_SIZE];
            int n;
            while ((n = in.read(buf)) != -1) {
                md.update(buf, 0, n);
            }
        }
        StringBuilder sb = new StringBuilder(64);
        for (byte b : md.digest()) {
            sb.append(String.format(Locale.ROOT, "%02x", b));
        }
        return sb.toString();
    }

    private static void extractTarGzSafely(File tarGzFile, File outDir) throws IOException {
        String canonicalBase = outDir.getCanonicalPath() + File.separator;
        byte[] buf = new byte[BUFFER_SIZE];
        try (FileInputStream fis = new FileInputStream(tarGzFile);
             BufferedInputStream bis = new BufferedInputStream(fis, BUFFER_SIZE);
             GzipCompressorInputStream gzis = new GzipCompressorInputStream(bis);
             TarArchiveInputStream tis = new TarArchiveInputStream(gzis)) {
            TarArchiveEntry entry;
            while ((entry = tis.getNextTarEntry()) != null) {
                File dest = new File(outDir, entry.getName());
                String canonicalDest = dest.getCanonicalPath();
                if (!canonicalDest.startsWith(canonicalBase)) {
                    throw new IOException("Phát hiện đường dẫn nguy hiểm trong archive: " + entry.getName());
                }
                if (entry.isDirectory()) {
                    if (!dest.exists() && !dest.mkdirs()) {
                        throw new IOException("Không tạo được thư mục: " + dest);
                    }
                } else {
                    File parent = dest.getParentFile();
                    if (parent != null && !parent.exists() && !parent.mkdirs()) {
                        throw new IOException("Không tạo được thư mục cha: " + parent);
                    }
                    try (FileOutputStream fos = new FileOutputStream(dest)) {
                        int n;
                        while ((n = tis.read(buf)) != -1) {
                            fos.write(buf, 0, n);
                        }
                    }
                }
            }
        }
    }

    private static File findDirectoryNamed(File root, String targetName) {
        if (root.isDirectory() && targetName.equalsIgnoreCase(root.getName())) {
            return root;
        }
        File[] children = root.listFiles();
        if (children == null) return null;
        for (File child : children) {
            if (child.isDirectory()) {
                if (targetName.equalsIgnoreCase(child.getName())) {
                    return child;
                }
                File found = findDirectoryNamed(child, targetName);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static void moveOrCopy(File src, File dst) throws IOException {
        if (src.renameTo(dst)) return;
        if (src.isDirectory()) {
            if (!dst.exists() && !dst.mkdirs()) {
                throw new IOException("Không tạo được thư mục: " + dst);
            }
            File[] files = src.listFiles();
            if (files != null) {
                for (File f : files) {
                    moveOrCopy(f, new File(dst, f.getName()));
                }
            }
        } else {
            copyFile(src, dst);
        }
    }

    private static void copyFile(File src, File dst) throws IOException {
        try (InputStream in = new FileInputStream(src);
             FileOutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[BUFFER_SIZE];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
        }
    }

    private static void deleteRecursively(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] children = f.listFiles();
            if (children != null) {
                for (File c : children) deleteRecursively(c);
            }
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    private static String readTrimmedText(File f) {
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String s = br.readLine();
            return s == null ? null : s.trim();
        } catch (IOException e) {
            return null;
        }
    }

    private static void writeText(File f, String content) throws IOException {
        try (FileOutputStream fos = new FileOutputStream(f)) {
            fos.write(content.getBytes(StandardCharsets.UTF_8));
        }
    }
}
