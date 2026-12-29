import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.AssetManager;
import android.content.res.XmlResourceParser;
import android.os.Build;
import org.json.JSONArray;
import org.json.JSONObject;
import org.xmlpull.v1.XmlPullParser;
import java.io.*;
import java.nio.file.Files;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.*;

/**
 * InstallerX-compatible single-package bundles. All split APKs are committed in one Android
 * install session. Archive entries never become local paths except validated OBB basenames.
 * Supports multi-variant ABI/density/language filtering and dry-run compatibility inspection.
 */
public final class QuestPackages {
    private static final String OMNI = "com.mashiro.omniquest";
    private final QuestCatalog catalog;
    private final File work;
    private final List<File> apks = new ArrayList<>();
    private final Map<String, File> expansions = new LinkedHashMap<>();
    private final Set<String> splits = new HashSet<>();
    private final List<String> skippedVariants = new ArrayList<>();
    private String pkg;
    private long version;
    private File base;

    private QuestPackages(QuestCatalog catalog, File work) {
        this.catalog = catalog;
        this.work = work;
    }

    private static void require(boolean test, String reason) throws IOException {
        if (!test) throw new IOException(reason);
    }

    private void checkUser() throws Exception {
        require(QuestCatalog.activeUser() == catalog.user, "头显用户已切换，请刷新后重试");
    }

    private static boolean isIncompatibleAbiSplit(String splitName) {
        if (splitName == null) return false;
        String lower = splitName.toLowerCase(Locale.ROOT);
        String[] knownAbis = {"arm64_v8a", "armeabi_v7a", "armeabi", "x86_64", "x86", "mips", "mips64"};
        String matched = null;
        for (String abi : knownAbis) {
            if (lower.endsWith("." + abi) || lower.contains("config." + abi) || lower.equals(abi)) {
                matched = abi.replace('_', '-');
                break;
            }
        }
        if (matched == null) return false;
        for (String supported : Build.SUPPORTED_ABIS) {
            if (supported.equalsIgnoreCase(matched)) return false;
        }
        return true;
    }

    private void apk(File file) throws Exception {
        // Match InstallerXAnalyser.readManifest, including split APKs unknown to getPackageArchiveInfo.
        try (AssetManager assets = AssetManager.class.getDeclaredConstructor().newInstance()) {
            int cookie = (int)AssetManager.class.getMethod("addAssetPath", String.class).invoke(assets, file.getPath());
            require(cookie != 0, "无法读取 APK 资源（可能是加密或损坏的安装包）");
            try (XmlResourceParser xml = assets.openXmlResourceParser(cookie, "AndroidManifest.xml")) {
                while (xml.getEventType() != XmlPullParser.START_TAG && xml.getEventType() != XmlPullParser.END_DOCUMENT) xml.next();
                require("manifest".equals(xml.getName()), "缺少安装清单");
                String name = xml.getAttributeValue(null, "package");
                require(name != null && name.matches("[a-zA-Z0-9_]+(\\.[a-zA-Z0-9_]+)*"), "无效包名");
                String ns = "http://schemas.android.com/apk/res/android";
                long code = (xml.getAttributeIntValue(ns, "versionCode", 0) & 0xffffffffL)
                    | ((long)xml.getAttributeIntValue(ns, "versionCodeMajor", 0) << 32);
                if (pkg == null) { pkg = name; version = code; }
                require(pkg.equals(name) && version == code, "分包的包名或版本不一致");
                String split = xml.getAttributeValue(null, "split");
                if (split == null || split.isEmpty()) {
                    require(base == null, "包含多个基础 APK，请选择适用于头显的一组分包");
                    base = file;
                } else {
                    if (isIncompatibleAbiSplit(split)) {
                        skippedVariants.add(split);
                        return;
                    }
                    if (!splits.add(split)) {
                        skippedVariants.add(split + " (duplicate)");
                        return;
                    }
                }
                apks.add(file);
            }
        }
    }

    private static void copy(InputStream in, OutputStream out, long length) throws IOException {
        byte[] buffer = new byte[128 * 1024];
        int n;
        while ((n = in.read(buffer)) != -1) {
            length -= n;
            require(length >= 0, "安装包条目长度异常");
            out.write(buffer, 0, n);
        }
        require(length == 0, "安装包传输不完整");
    }

    private void unpack(File file) throws Exception {
        if (file.getName().endsWith(".apk")) { apk(file); return; }
        try (ZipFile zip = new ZipFile(file)) {
            require(zip.size() <= 4096, "安装包内条目过多");
            Enumeration<? extends ZipEntry> entries = zip.entries();
            int index = 0;
            long available = Math.min(work.getUsableSpace() - 128L * 1024 * 1024, 64L << 30);
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if (entry.isDirectory() || name.startsWith("__MACOSX/")) continue;
                String lower = name.toLowerCase(Locale.ROOT);
                boolean expansion = lower.endsWith(".obb");
                if (!expansion && !lower.endsWith(".apk")) continue;
                require(!name.startsWith("/") && !name.contains("\\") && !Arrays.asList(name.split("/")).contains(".."),
                        "安装包内路径无效");
                long size = entry.getSize();
                require(size > 0 && size <= available && ++index <= 512, "空间不足或安装包条目异常");
                available -= size;
                File local = new File(work, index + (expansion ? ".obb" : ".apk"));
                CRC32 crc = new CRC32();
                try (InputStream in = new CheckedInputStream(zip.getInputStream(entry), crc);
                     OutputStream out = new FileOutputStream(local)) {
                    copy(in, out, size);
                }
                require(crc.getValue() == entry.getCrc(), "压缩包校验失败");
                if (expansion) {
                    String leaf = new File(name).getName();
                    require(leaf.matches("[A-Za-z0-9_.-]+") && expansions.put(leaf, local) == null, "OBB 文件名无效或重复");
                } else apk(local);
            }
        }
    }

    private static String command(File input, String... args) throws Exception {
        List<String> params = new ArrayList<>(Arrays.asList("/system/bin/cmd", "package"));
        Collections.addAll(params, args);
        ProcessBuilder pb = new ProcessBuilder(params).redirectErrorStream(true);
        if (input != null) pb.redirectInput(input);
        Process p = pb.start();
        StringBuilder log = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
            String line;
            while ((line = reader.readLine()) != null) log.append(line).append('\n');
        }
        String output = log.toString().trim();
        require(p.waitFor() == 0 && output.contains("Success"), output.isEmpty() ? "系统未确认操作完成" : output);
        return output;
    }

    private void commit() throws Exception {
        checkUser();
        String result = command(null, "install-create", "-r", "--user", String.valueOf(catalog.user), "--pkg", pkg);
        Matcher m = Pattern.compile("\\[(\\d+)\\]").matcher(result);
        require(m.find(), "未取得安装会话");
        String session = m.group(1);
        boolean done = false;
        try {
            for (int i = 0; i < apks.size(); i++) {
                File file = apks.get(i);
                String name = file.equals(base) ? "base.apk" : "split" + i + ".apk";
                command(file, "install-write", "-S", String.valueOf(file.length()), session, name, "-");
            }
            checkUser();
            command(null, "install-commit", session);
            done = true;
        } finally {
            if (!done) try { command(null, "install-abandon", session); } catch (Exception ignored) {}
        }
    }

    private void install(File source, boolean dryRun) throws Exception {
        unpack(source);
        require(base != null, "缺少基础 APK，请选择包含全部分包的 APKS、APKM 或 XAPK");
        PackageInfo target = catalog.pm.getPackageArchiveInfo(base.getPath(), PackageManager.GET_SIGNING_CERTIFICATES);
        require(target != null && pkg.equals(target.packageName) && version == target.getLongVersionCode(), "APK 签名或清单不可读");
        PackageInfo current = null;
        try { current = catalog.pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES); }
        catch (PackageManager.NameNotFoundException ignored) {}
        require(current == null || !QuestCatalog.system(current.applicationInfo), "系统应用受保护");
        if (OMNI.equals(pkg)) {
            require(apks.size() == 1 && expansions.isEmpty() && version >= 4 &&
                    QuestVerifier.trusted(target, base.getPath(), "none") &&
                    (current == null || QuestVerifier.trusted(current, current.applicationInfo.sourceDir, "none")),
                    "OmniQuest 只允许安装签名匹配的正式版");
        }
        require(current == null || version >= current.getLongVersionCode(), "不能降级安装");
        File obb = new File("/storage/emulated/" + catalog.user + "/Android/obb", pkg);
        for (String name : expansions.keySet()) {
            require(!new File(obb, name).exists(), "已有同名 OBB，未覆盖，请先备份并移走冲突文件");
        }
        if (!dryRun) {
            commit();
            if (!expansions.isEmpty()) {
                try {
                    checkUser();
                    require(obb.isDirectory() || obb.mkdirs(), "无法创建 OBB 目录");
                    for (Map.Entry<String, File> part : expansions.entrySet()) {
                        File path = new File(obb, part.getKey());
                        // Files.copy without REPLACE_EXISTING cannot overwrite a user's file.
                        Files.copy(part.getValue().toPath(), path.toPath());
                    }
                } catch (Exception error) {
                    throw new IOException("应用已安装，但 OBB 未全部恢复：" + error.getMessage());
                }
            }
        }
        if (dryRun) {
            boolean sigMatch = true;
            if (current != null && current.signingInfo != null && target.signingInfo != null) {
                sigMatch = Arrays.equals(
                    current.signingInfo.getApkContentsSigners(),
                    target.signingInfo.getApkContentsSigners()
                );
            }
            JSONObject report = new JSONObject();
            report.put("packageName", pkg);
            report.put("versionCode", version);
            report.put("installedVersionCode", current != null ? current.getLongVersionCode() : -1);
            report.put("signatureMatch", sigMatch);
            report.put("apkCount", apks.size());
            report.put("obbCount", expansions.size());
            report.put("skippedVariants", new JSONArray(skippedVariants));
            System.out.println("OQ_CHECK_JSON " + report);
        }
        System.out.println((dryRun ? "OQ_CHECK " : "OQ_INSTALLED ") + pkg + " " + apks.size() + " " + expansions.size());
    }

    private void uninstall(String name, long updated) throws Exception {
        PackageInfo installed = catalog.pm.getPackageInfo(name, 0);
        require(!QuestCatalog.system(installed.applicationInfo), "系统应用受保护");
        require(updated > 0 && installed.lastUpdateTime == updated, "应用信息已变化，请刷新并重新选择");
        checkUser();
        command(null, "uninstall", "--user", String.valueOf(catalog.user), name);
        System.out.println("OQ_UNINSTALLED " + name);
    }

    public static void main(String[] args) {
        int status = 0;
        File work = null;
        try {
            QuestCatalog catalog = new QuestCatalog();
            require(catalog.user == Integer.parseInt(args[1]), "头显用户已切换，请刷新后重试");
            if ("uninstall".equals(args[0])) {
                new QuestPackages(catalog, null).uninstall(args[2], Long.parseLong(args[3]));
            } else {
                require("install".equals(args[0]) || "check".equals(args[0]), "无效操作");
                require(args[2].matches("/data/local/tmp/oq-[a-fA-F0-9-]+\\.(apk|zip)"), "无效暂存路径");
                work = Files.createTempDirectory(new File("/data/local/tmp").toPath(), "oq-unpack-").toFile();
                new QuestPackages(catalog, work).install(new File(args[2]), "check".equals(args[0]));
            }
        } catch (Exception e) {
            System.out.println("OQ_ERROR " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
            status = 1;
        } finally {
            if (work != null) {
                File[] children = work.listFiles();
                if (children != null) for (File entry : children) entry.delete();
                work.delete();
            }
        }
        System.exit(status);
    }
}
