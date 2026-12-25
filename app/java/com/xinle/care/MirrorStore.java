package com.xinle.care;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * 原生镜像：把 localStorage['yueji.v1'] 同步写进 filesDir/yueji/。
 * 覆盖安装不清 /data/data，所以镜像和 localStorage 都会保留。
 * 每次写入前把上一版轮转成快照，保留最近 3 份，防止误清空。
 */
public class MirrorStore {
    private static final String TAG = "XinleCare";
    private final File dir;
    private final File main;

    MirrorStore(Context ctx) {
        dir = new File(ctx.getFilesDir(), "yueji");
        if (!dir.exists() && !dir.mkdirs()) Log.w(TAG, "mkdirs failed");
        main = new File(dir, "mirror.json");
    }

    /** 主镜像损坏时依次回退到 snapshot-1/2/3。 */
    synchronized String readValid() {
        String s = readFile(main);
        if (isPlausible(s)) return s;
        for (int i = 1; i <= 3; i++) {
            s = readFile(new File(dir, "snapshot-" + i + ".json"));
            if (isPlausible(s)) {
                Log.i(TAG, "recovered from snapshot-" + i);
                return s;
            }
        }
        return "";
    }

    synchronized void write(String data) {
        if (data == null) return;
        data = data.trim();
        if (!isPlausible(data)) return;            // 拒绝空/损坏内容，避免劣化镜像
        if (data.equals(readFile(main))) return;  // 内容未变，避免频繁轮转
        rotate();
        File tmp = new File(dir, "mirror.tmp");
        FileOutputStream out = null;
        try {
            out = new FileOutputStream(tmp);
            out.write(data.getBytes(StandardCharsets.UTF_8));
            out.flush();
            out.getFD().sync();
            out.close();
            out = null;
            if (main.exists() && !main.delete()) Log.w(TAG, "delete main failed");
            if (!tmp.renameTo(main)) Log.w(TAG, "rename failed");
        } catch (Exception e) {
            Log.e(TAG, "write mirror failed", e);
        } finally {
            if (out != null) try { out.close(); } catch (Exception ignored) { }
            if (tmp.exists()) tmp.delete();
        }
    }

    private void rotate() {
        if (!main.exists()) return;
        new File(dir, "snapshot-3.json").delete();
        for (int i = 2; i >= 1; i--) {
            File f = new File(dir, "snapshot-" + i + ".json");
            if (f.exists()) {
                File t = new File(dir, "snapshot-" + (i + 1) + ".json");
                if (!f.renameTo(t)) Log.w(TAG, "rotate " + i + " failed");
            }
        }
        copy(main, new File(dir, "snapshot-1.json"));
    }

    private static boolean isPlausible(String s) {
        return s != null && s.length() > 10
            && s.charAt(0) == '{' && s.charAt(s.length() - 1) == '}';
    }

    private static String readFile(File f) {
        if (f == null || !f.exists()) return "";
        InputStream in = null;
        try {
            in = new FileInputStream(f);
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) > 0) bos.write(b, 0, n);
            return new String(bos.toByteArray(), StandardCharsets.UTF_8).trim();
        } catch (Exception e) {
            return "";
        } finally {
            if (in != null) try { in.close(); } catch (Exception ignored) { }
        }
    }

    private static void copy(File from, File to) {
        InputStream in = null;
        OutputStream out = null;
        try {
            in = new FileInputStream(from);
            out = new FileOutputStream(to);
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
            out.flush();
        } catch (Exception e) {
            Log.w(TAG, "snapshot copy failed", e);
        } finally {
            if (in != null) try { in.close(); } catch (Exception ignored) { }
            if (out != null) try { out.close(); } catch (Exception ignored) { }
        }
    }
}
