package com.bingcx.localai;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.atomic.AtomicBoolean;

/** Resumable model downloader: writes to <file>.part, sends Range on retry,
 *  verifies GGUF magic + expected size, then renames into place. */
public final class Downloader {
    public interface Listener {
        void onProgress(long done, long total);
        void onDone(File file);
        void onError(String message);
        void onCancelled(long downloadedBytes);
    }

    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private volatile HttpURLConnection conn;

    public void cancel() {
        cancelled.set(true);
        HttpURLConnection c = conn;
        if (c != null) c.disconnect();
    }

    /** Blocking; run on a background thread. */
    public void download(String url, File dest, long expectedSize, Listener listener) {
        File part = new File(dest.getParentFile(), dest.getName() + ".part");
        try {
            long existing = part.exists() ? part.length() : 0;
            if (expectedSize > 0 && existing == expectedSize) {
                finish(part, dest, expectedSize, listener);
                return;
            }
            if (expectedSize > 0 && existing > expectedSize) { part.delete(); existing = 0; }

            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(20000);
            conn.setReadTimeout(60000);
            conn.setRequestProperty("User-Agent", "LocalAIManager/1.0 (Android)");
            if (existing > 0) conn.setRequestProperty("Range", "bytes=" + existing + "-");
            int code = conn.getResponseCode();
            boolean append = false;
            if (code == HttpURLConnection.HTTP_PARTIAL) {
                append = existing > 0;
            } else if (code == HttpURLConnection.HTTP_OK) {
                existing = 0; // server ignored Range; start over
            } else {
                throw new IOException("服务器返回 HTTP " + code);
            }
            long total = expectedSize > 0 ? expectedSize
                    : (conn.getContentLengthLong() > 0 ? existing + conn.getContentLengthLong() : -1);

            long done = existing;
            long lastReport = 0;
            byte[] buf = new byte[256 * 1024];
            try (InputStream in = conn.getInputStream();
                 FileOutputStream out = new FileOutputStream(part, append)) {
                int n;
                while ((n = in.read(buf)) != -1) {
                    if (cancelled.get()) {
                        out.flush();
                        listener.onCancelled(part.length());
                        return;
                    }
                    out.write(buf, 0, n);
                    done += n;
                    long now = System.currentTimeMillis();
                    if (now - lastReport > 300) {
                        lastReport = now;
                        listener.onProgress(done, total);
                    }
                }
                out.flush();
            }
            if (cancelled.get()) { listener.onCancelled(part.length()); return; }
            listener.onProgress(done, total);
            finish(part, dest, expectedSize, listener);
        } catch (Exception e) {
            if (cancelled.get()) listener.onCancelled(part.exists() ? part.length() : 0);
            else listener.onError(e.getMessage() != null ? e.getMessage() : e.toString());
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private void finish(File part, File dest, long expectedSize, Listener listener) throws IOException {
        if (expectedSize > 0 && part.length() != expectedSize) {
            throw new IOException("文件不完整：" + part.length() + " / " + expectedSize
                    + " 字节，可点继续下载断点续传");
        }
        if (!isGguf(part)) {
            part.delete();
            throw new IOException("下载到的不是 GGUF 模型文件，已删除，请重试");
        }
        if (dest.exists()) dest.delete();
        if (!part.renameTo(dest)) throw new IOException("保存模型文件失败");
        listener.onDone(dest);
    }

    public static boolean isGguf(File f) {
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] magic = new byte[4];
            return in.read(magic) == 4 && magic[0] == 'G' && magic[1] == 'G'
                    && magic[2] == 'U' && magic[3] == 'F';
        } catch (IOException e) {
            return false;
        }
    }
}
