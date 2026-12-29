import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.os.LocaleList;
import android.os.Looper;
import android.os.UserHandle;
import android.provider.Settings;
import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.util.*;

/** Short-lived app_process query. Mirrors HomeScreen.installedApps, including the Quest VR launcher. */
public final class QuestCatalog {
    final PackageManager pm;
    final int user;
    private final String language;
    private final Map<String, List<ResolveInfo>> launchers = new HashMap<>();
    private final Map<String, String> categories = new HashMap<>();

    static int activeUser() throws Exception {
        return (int)Class.forName("android.app.ActivityManager").getMethod("getCurrentUser").invoke(null);
    }

    QuestCatalog() throws Exception {
        Looper.prepareMainLooper();
        Class<?> thread = Class.forName("android.app.ActivityThread");
        Object activity = thread.getMethod("systemMain").invoke(null);
        Context context = (Context)thread.getMethod("getSystemContext").invoke(activity);
        user = activeUser();
        if (user != 0) {
            UserHandle handle = (UserHandle)UserHandle.class.getMethod("of", int.class).invoke(null, user);
            context = (Context)Context.class.getMethod("createContextAsUser", UserHandle.class, int.class)
                .invoke(context, handle, 0);
        }
        String locales = null;
        try { locales = Settings.System.getString(context.getContentResolver(), "system_locales"); }
        catch (RuntimeException ignored) {}
        language = locales == null || locales.isEmpty() ? LocaleList.getDefault().toLanguageTags() : locales;
        Configuration config = new Configuration(context.getResources().getConfiguration());
        config.setLocales(LocaleList.forLanguageTags(language));
        pm = context.createConfigurationContext(config).getPackageManager();
    }

    static boolean system(ApplicationInfo app) {
        return (app.flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0;
    }

    private void discover() {
        for (String category : new String[]{"com.omniquest.intent.category.TOOL", "com.oculus.intent.category.VR", Intent.CATEGORY_LAUNCHER}) {
            Intent intent = new Intent(Intent.ACTION_MAIN).addCategory(category);
            for (ResolveInfo ri : pm.queryIntentActivities(intent, 0)) {
                if (ri.activityInfo == null || !ri.activityInfo.exported || !ri.activityInfo.enabled
                    || !ri.activityInfo.applicationInfo.enabled) continue;
                String pkg = ri.activityInfo.packageName;
                launchers.computeIfAbsent(pkg, key -> new ArrayList<>()).add(ri);
                categories.putIfAbsent(pkg, category);
            }
        }
    }

    private String label(ApplicationInfo app) {
        List<String> values = new ArrayList<>();
        try { values.add(pm.getApplicationLabel(app).toString().trim()); }
        catch (RuntimeException ignored) {}
        for (ResolveInfo ri : launchers.getOrDefault(app.packageName, Collections.emptyList())) {
            try { values.add(ri.loadLabel(pm).toString().trim()); }
            catch (RuntimeException ignored) {}
        }
        for (String value : values) {
            if (!value.isEmpty() && !value.equals(app.packageName) && !value.endsWith("Activity")
                && !value.matches("[a-zA-Z0-9_]+(\\.[a-zA-Z0-9_]+){2,}")) return value;
        }
        for (String value : values) if (!value.isEmpty() && !value.equals(app.packageName)) return value;
        return app.packageName;
    }

    private String icon(ApplicationInfo app) {
        Drawable image = null;
        for (ResolveInfo ri : launchers.getOrDefault(app.packageName, Collections.emptyList())) {
            if (ri.getIconResource() == 0) continue;
            try { image = pm.getDrawable(app.packageName, ri.getIconResource(), app); }
            catch (RuntimeException ignored) {}
            if (image != null) break;
        }
        if (image == null && app.icon != 0) image = pm.getDrawable(app.packageName, app.icon, app);
        if (image == null) {
            try {
                android.content.res.Resources resources = pm.getResourcesForApplication(app);
                for (String key : new String[]{"mipmap/ic_launcher", "mipmap/ic_launcher_round",
                        "mipmap/app_icon", "drawable/icon", "drawable/app_banner", "drawable/launcher_banner"}) {
                    int id = resources.getIdentifier(key, null, app.packageName);
                    if (id != 0) image = pm.getDrawable(app.packageName, id, app);
                    if (image != null) break;
                }
                if (image == null && app.banner != 0) image = pm.getDrawable(app.packageName, app.banner, app);
            } catch (Exception ignored) {}
        }
        if (image == null) return "";
        // Let Android render adaptive, vector, layered and legacy icons. No application code is loaded.
        int size = 144;
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        try {
            int w = image.getIntrinsicWidth(), h = image.getIntrinsicHeight();
            int x = w > 0 && h > w ? (size - size * w / h) / 2 : 0;
            int y = h > 0 && w > h ? (size - size * h / w) / 2 : 0;
            image.setBounds(x, y, size - x, size - y);
            image.draw(new Canvas(bitmap));
            ByteArrayOutputStream stream = new ByteArrayOutputStream();
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream);
            return Base64.encodeToString(stream.toByteArray(), Base64.NO_WRAP);
        } finally { bitmap.recycle(); }
    }

    private JSONObject item(PackageInfo info) throws Exception {
        ApplicationInfo app = info.applicationInfo;
        JSONObject json = new JSONObject();
        json.put("packageName", info.packageName);
        json.put("label", label(app));
        json.put("version", info.versionName == null ? "" : info.versionName);
        json.put("code", info.getLongVersionCode());
        json.put("installed", info.firstInstallTime);
        json.put("updated", info.lastUpdateTime);
        json.put("system", system(app));
        json.put("category", categories.getOrDefault(info.packageName, ""));
        List<String> paths = new ArrayList<>();
        paths.add(app.sourceDir);
        if (app.splitSourceDirs != null) paths.addAll(Arrays.asList(app.splitSourceDirs));
        json.put("paths", new JSONArray(paths));
        long size = 0;
        for (String path : paths) {
            long length = new File(path).length();
            if (length <= 0) { size = -1; break; }
            size += length;
        }
        json.put("bytes", size);
        File root = new File("/storage/emulated/" + user + "/Android/obb");
        File dir = new File(root, info.packageName);
        File[] children = dir.listFiles();
        JSONArray obbs = new JSONArray();
        boolean readable = children != null || (root.canRead() && !dir.exists());
        if (children != null) {
            for (File child : children) {
                if (!child.getName().toLowerCase(Locale.ROOT).endsWith(".obb")) continue;
                if (child.isFile() && child.canRead()) obbs.put(child.getName());
                else readable = false;
            }
        }
        json.put("obb", obbs);
        json.put("obbReadable", readable);
        return json;
    }

    private void run(String[] args) throws Exception {
        discover();
        JSONObject response = new JSONObject().put("user", user).put("language", language);
        JSONArray items = new JSONArray();
        switch (args[0]) {
            case "list":
                for (PackageInfo info : pm.getInstalledPackages(0)) {
                    if (info.applicationInfo == null || info.applicationInfo.sourceDir == null) continue;
                    if (!"all".equals(args[1]) && system(info.applicationInfo)) continue;
                    items.put(item(info));
                }
                break;
            case "one":
                items.put(item(pm.getPackageInfo(args[1], 0)));
                break;
            case "icons":
                for (int i = 1; i < args.length; i++) {
                    try {
                        PackageInfo info = pm.getPackageInfo(args[i], 0);
                        String png = icon(info.applicationInfo);
                        items.put(new JSONObject().put("packageName", info.packageName)
                            .put("updated", info.lastUpdateTime).put("png", png));
                    } catch (Exception ignored) {
                        // A missing resource or uninstall must not drop the other icons.
                    }
                }
                break;
            default: throw new IllegalArgumentException("unknown operation");
        }
        if (user != activeUser()) throw new IllegalStateException("USER_CHANGED");
        System.out.println("OQ_JSON " + response.put("items", items));
    }

    public static void main(String[] args) throws Exception {
        new QuestCatalog().run(args);
        System.exit(0);
    }
}
