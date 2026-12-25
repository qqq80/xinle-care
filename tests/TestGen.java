import com.xinle.care.PageInjector;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * 用工程里真实的 PageInjector + assets 生成注入后页面，供 Playwright 验证。
 * 不依赖 Android SDK，纯 JDK 即可编译运行。
 */
public class TestGen {
    public static void main(String[] args) throws Exception {
        Path assets = Paths.get(args[0]);
        Path work = Paths.get(args[1]);
        String html = read(assets.resolve("yueji.html"));
        String boot = read(assets.resolve("boot.js"));
        Files.createDirectories(work);

        for (String name : new String[] { "empty", "normal", "special" }) {
            String mirror = read(work.resolve("mirror_" + name + ".txt"));
            String page = PageInjector.inject(html, boot, mirror);
            Files.write(work.resolve("page_" + name + ".html"),
                page.getBytes(StandardCharsets.UTF_8));
            Files.write(work.resolve("literal_" + name + ".txt"),
                PageInjector.jsLiteral(mirror).getBytes(StandardCharsets.UTF_8));
            System.out.println(name + ": page=" + page.length() + " literal=" + PageInjector.jsLiteral(mirror).length());
        }
    }

    private static String read(Path p) throws Exception {
        return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
    }
}
