package com.omniquest.iconhelper;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Looper;
import android.util.Base64;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

public final class Main {
    public static void main(String[] args) throws Exception {
        String mode = args.length == 0 ? "--meta-only" : args[0];
        Set<String> requested = new HashSet<>();
        for (String arg : args) {
            if (arg.startsWith("--pkgs=")) {
                requested.addAll(Arrays.asList(arg.substring("--pkgs=".length()).split(",")));
            }
        }

        Looper.prepareMainLooper();
        Class<?> threadClass = Class.forName("android.app.ActivityThread");
        Object thread = threadClass.getMethod("systemMain").invoke(null);
        Context context = (Context) threadClass.getMethod("getSystemContext").invoke(thread);
        // The MediaTek drawable cache dereferences processName on the synthetic system context.
        // In app_process this field can be null, even though the context belongs to Android.
        if (context.getApplicationInfo().processName == null) {
            context.getApplicationInfo().processName = "system";
        }
        PackageManager pm = context.getPackageManager();
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        Set<String> seen = new HashSet<>();
        for (ResolveInfo activity : pm.queryIntentActivities(launcher, 0)) {
            String pkg = activity.activityInfo.packageName;
            if ((!requested.isEmpty() && !requested.contains(pkg)) || !seen.add(pkg)) continue;
            try {
                long version = pm.getPackageInfo(pkg, 0).getLongVersionCode();
                String label = activity.loadLabel(pm).toString().replace('\t', ' ').replace('\n', ' ').replace('\r', ' ');
                String key = pkg + "\t" + version;
                switch (mode) {
                    case "--meta-only":
                        System.out.println("META\t" + key + "\t" + label);
                        break;
                    case "--fast-only":
                        System.out.println("FAST\t" + key + "\t" + label + "\t"
                                + encode(activity.loadIcon(pm), 96, 0));
                        break;
                    case "--layers-only":
                        Drawable icon = activity.loadIcon(pm);
                        if (icon instanceof AdaptiveIconDrawable) {
                            AdaptiveIconDrawable adaptive = (AdaptiveIconDrawable) icon;
                            System.out.println("LAYERS\t" + key + "\t"
                                    + encode(adaptive.getBackground(), 160, -40) + "\t"
                                    + encode(adaptive.getForeground(), 160, -40));
                        } else {
                            System.out.println("NO_LAYERS\t" + key);
                        }
                        break;
                    default:
                        throw new IllegalArgumentException("Unknown icon extraction mode");
                }
            } catch (Exception | LinkageError error) {
                System.err.println("ICON_ERROR " + mode + " " + error.getClass().getSimpleName());
            }
        }
        System.exit(0);
    }

    private static String encode(Drawable drawable, int size, int inset) {
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        try {
            drawable.setBounds(inset, inset, size - inset, size - inset);
            drawable.draw(new Canvas(bitmap));
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            Bitmap.CompressFormat format = Build.VERSION.SDK_INT >= 30
                    ? Bitmap.CompressFormat.WEBP_LOSSLESS : Bitmap.CompressFormat.WEBP;
            if (!bitmap.compress(format, 75, bytes)) throw new IllegalStateException("Icon compression failed");
            return Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP);
        } finally {
            bitmap.recycle();
        }
    }
}
