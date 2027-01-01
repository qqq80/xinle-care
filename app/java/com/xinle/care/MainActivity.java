package com.xinle.care;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.util.Log;
import android.view.View;
import android.view.Window;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 鑫乐关心 · 主界面
 *
 * 数据继承的三个前提，全部在此固定：
 *  1. ORIGIN 恒为 https://localhost/ —— localStorage 的 origin 永不变化；
 *  2. assets/yueji.html 由 shouldInterceptRequest 提供，页面本身无外部资源依赖；
 *  3. JS Bridge 把每次写入同步镜像到 filesDir（见 MirrorStore），
 *     并在页面最前面注入恢复脚本作为兜底。
 */
public class MainActivity extends Activity {
    private static final String TAG = "XinleCare";
    static final String APP_ORIGIN = "https://localhost/";
    private static final int REQ_NOTIF = 1001;
    private static final int REQ_FILE = 1002;

    private WebView web;
    private MirrorStore mirror;
    private String pageCache;
    private ValueCallback<Uri[]> fileCallback;
    private boolean backPending = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        mirror = new MirrorStore(getApplicationContext());
        setupWindow();
        web = new WebView(this);
        setContentView(web);
        configureWebView();
        web.loadUrl(APP_ORIGIN);
        requestNotificationPermission();
        RemindReceiver.schedule(this);
    }

    private void setupWindow() {
        Window w = getWindow();
        // 沉浸式：状态栏与导航栏透明，页面背景一直铺到屏幕边缘，
        // 顶部/底部的安全区由页面 CSS 的 env(safe-area-inset-*) 留白承担。
        w.setStatusBarColor(Color.TRANSPARENT);
        w.setNavigationBarColor(Color.TRANSPARENT);
        View d = w.getDecorView();
        int flags = d.getSystemUiVisibility()
            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN      // 内容延伸到状态栏下方
            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION // 内容延伸到导航栏下方
            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE;         // 布局不随系统栏显隐跳动
        if (Build.VERSION.SDK_INT >= 23) {
            flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;      // 浅色背景 → 深色图标
        }
        if (Build.VERSION.SDK_INT >= 26) {
            flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;  // 浅色背景 → 深色图标
        }
        d.setSystemUiVisibility(flags);
    }

    private void configureWebView() {
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);          // 关键：localStorage 可用
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setAllowFileAccessFromFileURLs(false);
        s.setAllowUniversalAccessFromFileURLs(false);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(false);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        s.setTextZoom(100);
        s.setMediaPlaybackRequiresUserGesture(true);
        if (Build.VERSION.SDK_INT >= 21) {
            s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        }
        web.setBackgroundColor(Color.parseColor("#fdf7f9"));
        web.addJavascriptInterface(new Bridge(), "YuejiBridge");
        web.setWebChromeClient(new WebChromeClient() {
            // WebView 默认不会打开系统文件选择器；按网页 accept 类型区分备份 JSON 与背景图片
            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb,
                                             FileChooserParams params) {
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = cb;
                boolean wantImage = false;
                String[] accept = params.getAcceptTypes();
                if (accept != null) {
                    for (String t : accept) {
                        if (t != null && t.toLowerCase().contains("image/")) wantImage = true;
                    }
                }
                Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                if (wantImage) {
                    i.setType("image/*");
                    i.putExtra(Intent.EXTRA_MIME_TYPES, new String[] { "image/*" });
                } else {
                    i.setType("application/json");
                    i.putExtra(Intent.EXTRA_MIME_TYPES, new String[] { "application/json", "text/plain", "*/*" });
                }
                try {
                    startActivityForResult(Intent.createChooser(i, wantImage ? "选择背景图片" : "选择备份文件"), REQ_FILE);
                    return true;
                } catch (Exception e) {
                    fileCallback = null;
                    Log.e(TAG, "open file chooser failed", e);
                    return false;
                }
            }
        });
        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest req) {
                return intercept(req.getUrl());
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest req) {
                Uri u = req.getUrl();
                if (isLocal(u)) return false;
                // 外链（如 DeepSeek 平台）交给系统浏览器，避免困在 WebView 里
                try {
                    v.getContext().startActivity(
                        new Intent(Intent.ACTION_VIEW, u).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                } catch (Exception e) {
                    Log.w(TAG, "open external failed: " + u);
                }
                return true;
            }

            @Override
            public void onReceivedError(WebView v, WebResourceRequest req, WebResourceError err) {
                if (req.isForMainFrame()) {
                    Log.e(TAG, "main frame error " + err.getErrorCode() + " " + err.getDescription());
                }
            }
        });
    }

    private WebResourceResponse intercept(Uri u) {
        if (!isLocal(u)) return null;   // DeepSeek 等外部请求走真实网络
        String path = u.getPath();
        if (path == null) path = "/";
        Map<String, String> h = new HashMap<String, String>();
        h.put("Cache-Control", "no-store, no-cache, must-revalidate");
        h.put("X-Content-Type-Options", "nosniff");
        if ("/".equals(path) || "/index.html".equals(path) || "/app.html".equals(path)) {
            byte[] body = getPage().getBytes(StandardCharsets.UTF_8);
            return new WebResourceResponse("text/html", "utf-8", 200, "OK", h,
                new ByteArrayInputStream(body));
        }
        return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", h,
            new ByteArrayInputStream(new byte[0]));
    }

    private static boolean isLocal(Uri u) {
        return u != null
            && "https".equalsIgnoreCase(u.getScheme())
            && "localhost".equalsIgnoreCase(u.getHost());
    }

    /** 读取 assets 页面并把镜像数据内联进去（恢复不依赖 JS Bridge 时序，零闪烁）。 */
    private synchronized String getPage() {
        if (pageCache != null) return pageCache;
        String html = readAsset("yueji.html");
        if (html == null) {
            return "<!doctype html><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
                + "<body style=\"font-family:sans-serif;padding:24px;color:#352830\">"
                + "页面资源缺失，请重新安装应用。</body>";
        }
        String bootSrc = readAsset("boot.js");
        if (bootSrc == null) bootSrc = "";
        pageCache = PageInjector.inject(html, bootSrc, mirror.readValid());
        // 沉浸式兜底：WebView 里 env(safe-area-inset-*) 常取不到值，
        // 注入真实系统栏高度到 CSS 变量，页面用 max() 取较大者，避免内容被遮挡。
        String insets = "<style>:root{--sbh:" + systemBarHeight("status_bar_height")
            + "px;--nbh:" + systemBarHeight("navigation_bar_height") + "px}</style>";
        pageCache = pageCache.replaceFirst("</head>", insets + "</head>");
        return pageCache;
    }

    /** 读取系统栏高度（dp，与 CSS 像素一致）作为沉浸式 safe-area 兜底；取不到返回 0。 */
    private int systemBarHeight(String dimenName) {
        int id = getResources().getIdentifier(dimenName, "dimen", "android");
        if (id > 0) {
            try {
                float density = getResources().getDisplayMetrics().density;
                return Math.round(getResources().getDimensionPixelSize(id) / density);
            } catch (Exception ignored) { }
        }
        return 0;
    }

    private String readAsset(String name) {
        InputStream in = null;
        try {
            in = getAssets().open(name);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) > 0) bos.write(b, 0, n);
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            Log.e(TAG, "read asset failed", e);
            return null;
        } finally {
            if (in != null) try { in.close(); } catch (Exception ignored) { }
        }
    }

    private class Bridge {
        @JavascriptInterface
        public String readMirror() { return mirror.readValid(); }

        @JavascriptInterface
        public void writeMirror(String data) { mirror.write(data); }

        /** 深色模式：同步系统状态栏/导航栏图标颜色，避免深色背景下图标不可见。 */
        @JavascriptInterface
        public void setDarkStatusBar(final boolean dark) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    View d = getWindow().getDecorView();
                    int flags = d.getSystemUiVisibility()
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE;
                    if (Build.VERSION.SDK_INT >= 23 && !dark) {
                        flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                    }
                    if (Build.VERSION.SDK_INT >= 26 && !dark) {
                        flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                    }
                    d.setSystemUiVisibility(flags);
                }
            });
        }

        /** 导出备份：写到应用外部专属 Download 目录，无需存储权限，系统文件管理器可见。 */
        @JavascriptInterface
        public void saveBackup(final String content) {
            try {
                File dir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
                if (dir == null) dir = getFilesDir();
                if (!dir.exists() && !dir.mkdirs()) Log.w(TAG, "mkdirs download failed");
                String name = "月记备份-"
                    + new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date()) + ".json";
                File f = new File(dir, name);
                OutputStreamWriter w = new OutputStreamWriter(
                    new FileOutputStream(f), StandardCharsets.UTF_8);
                w.write(content);
                w.flush();
                w.close();
                final String path = f.getAbsolutePath();
                final String fname = name;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        final String dirPath = new File(path).getParent();
                        // 由用户决定是否跳转，不自动跳；目录打不开时可一键复制路径
                        new AlertDialog.Builder(MainActivity.this)
                            .setTitle("备份已保存")
                            .setMessage(fname + "\n\n目录：" + dirPath)
                            .setPositiveButton("跳转目录", new DialogInterface.OnClickListener() {
                                @Override public void onClick(DialogInterface dlg, int which) {
                                    openBackup(path);
                                }
                            })
                            .setNeutralButton("复制目录", new DialogInterface.OnClickListener() {
                                @Override public void onClick(DialogInterface dlg, int which) {
                                    copyText(dirPath);
                                    if (Build.VERSION.SDK_INT >= 33) {
                                        // Android 13+ 系统会自带「已复制」提示
                                    } else {
                                        Toast.makeText(MainActivity.this,
                                            "目录路径已复制，可粘贴到文件管理器", Toast.LENGTH_LONG).show();
                                    }
                                }
                            })
                            .setNegativeButton("取消", null)
                            .show();
                    }
                });
            } catch (Exception e) {
                Log.e(TAG, "save backup failed", e);
            }
        }
    }

    /** 复制文本到系统剪贴板（导出弹窗的一键复制路径）。 */
    private void copyText(String text) {
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("text", text));
    }

    /**
     * 跳转查看刚导出的备份。优先让系统文件管理器打开所在目录；
     * 部分系统版本禁止浏览 Android/data（目录打不开）时，退而直接打开备份文件本身。
     */
    private void openBackup(String path) {
        // 1) 尝试打开备份所在目录
        try {
            String docId = "primary:Android/data/" + getPackageName() + "/files/Download";
            Uri dir = DocumentsContract.buildDocumentUri(
                "com.android.externalstorage.documents", docId);
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(dir, DocumentsContract.Document.MIME_TYPE_DIR);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(i);
            return;
        } catch (Exception ignored) { }
        // 2) 目录打不开：通过自有 Provider 直接打开备份文件
        try {
            Uri u = new Uri.Builder()
                .scheme("content").authority("com.xinle.care.backup")
                .appendPath("files").appendPath(new File(path).getName()).build();
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(u, "application/json");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(i);
            return;
        } catch (Exception ignored) { }
        // 3) 都不行：提示手动查找
        Toast.makeText(this, "无法打开，请在文件管理器中查看：" + path, Toast.LENGTH_LONG).show();
    }

    private void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33
            && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] { Manifest.permission.POST_NOTIFICATIONS }, REQ_NOTIF);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == REQ_FILE && fileCallback != null) {
            Uri[] results = null;
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                results = new Uri[] { data.getData() };
            }
            fileCallback.onReceiveValue(results);
            fileCallback = null;
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    @Override
    public void onBackPressed() {
        if (web == null) { exitApp(); return; }
        if (backPending) return;
        backPending = true;
        web.evaluateJavascript(
            "(function(){try{return window.__yuejiBack?String(window.__yuejiBack()):'false';}catch(e){return 'false';}})()",
            new ValueCallback<String>() {
                @Override public void onReceiveValue(String value) {
                    backPending = false;
                    boolean handled = "true".equals(value) || "\"true\"".equals(value);
                    if (handled) return;
                    if (web != null && web.canGoBack()) web.goBack();
                    else exitApp();
                }
            });
    }

    /** 逐级返回都未消费时才退出 App。 */
    private void exitApp() {
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        if (web != null) {
            web.stopLoading();
            if (web.getParent() instanceof android.view.ViewGroup) {
                ((android.view.ViewGroup) web.getParent()).removeView(web);
            }
            web.destroy();
            web = null;
        }
        super.onDestroy();
    }
}
