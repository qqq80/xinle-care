package com.xinle.care;

/**
 * 纯字符串处理：把恢复/双写脚本注入页面。
 * 刻意不引用任何 android.* 类，便于用标准 JDK 单独编译后做回归测试。
 */
public final class PageInjector {
    private PageInjector() { }

    /**
     * 注入点选在 </head> 之前：
     *  - charset 已声明，内联的中文镜像数据不会被误解码；
     *  - 仍早于页面所有业务脚本（业务脚本在 body 内），恢复与 setItem 包装都能生效。
     */
    public static String inject(String html, String bootSrc, String mirrorJson) {
        String boot = "<script data-yueji-boot=\"1\">"
            + bootSrc.replace("__MIRROR_JSON__", jsLiteral(mirrorJson))
            + "</script>";
        int end = html.indexOf("</head>");
        if (end >= 0) {
            return html.substring(0, end) + "\n" + boot + "\n" + html.substring(end);
        }
        int i = html.indexOf("<head");
        if (i >= 0) {
            int gt = html.indexOf('>', i);
            if (gt > i) {
                return html.substring(0, gt + 1) + "\n" + boot + html.substring(gt + 1);
            }
        }
        return boot + html;
    }

    /** 转成安全的 JS 单引号字符串字面量；尖括号与和号用 unicode 转义规避脚本标签提前闭合。 */
    public static String jsLiteral(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(s.length() + 32);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\': b.append("\\\\"); break;
                case '\'': b.append("\\'"); break;
                case '"':  b.append("\\\""); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                case '<':  b.append("\\u003C"); break;
                case '>':  b.append("\\u003E"); break;
                case '&':  b.append("\\u0026"); break;
                default:
                    if (c < 0x20) b.append(String.format("\\u%04X", (int) c));
                    else b.append(c);
            }
        }
        return b.toString();
    }
}
