package com.omniquest.app.homescreen;

import android.app.ActivityManager.RunningTaskInfo;
import android.content.ComponentName;
import android.graphics.Bitmap;
import android.hardware.HardwareBuffer;
import android.util.Base64;
import java.io.*;
import java.util.*;
import org.json.*;

// Runs as the local ADB/Shizuku shell via app_process. Never persist window pixels.
public final class PanelShell {
    private static final int MAX_THUMB_LONG_EDGE = 960;

    private static Set<String> hosts() throws Exception {
        Process dump = new ProcessBuilder("dumpsys", "activity", "service",
                "com.oculus.vrshell/.ShellService").start();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(dump.getInputStream()))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.contains("\"controlBars\":")) continue;
                JSONArray bars = new JSONObject(line.trim()).getJSONArray("controlBars");
                Set<String> result = new HashSet<>();
                for (int i = 0; i < bars.length(); i++)
                    result.add(bars.getJSONObject(i).optString("hostComponentName"));
                return result;
            }
            throw new IOException("No Quest window data");
        } finally {
            dump.destroy();
        }
    }

    static Bitmap snapshot(Class<?> api, Object service, int id) {
        try {
            Object shot = api.getMethod("takeTaskSnapshot", int.class, boolean.class)
                    .invoke(service, id, false);
            if (shot == null) return null;
            try (HardwareBuffer buffer = (HardwareBuffer) shot.getClass()
                    .getMethod("getHardwareBuffer").invoke(shot)) {
                Bitmap hardware = Bitmap.wrapHardwareBuffer(buffer, null);
                if (hardware == null) return null;
                Bitmap sw;
                try {
                    sw = hardware.copy(Bitmap.Config.ARGB_8888, false);
                } finally {
                    hardware.recycle();
                }
                if (sw == null) return null;
                Bitmap outBmp = sw;
                int w = sw.getWidth();
                int h = sw.getHeight();
                int longEdge = Math.max(w, h);
                if (longEdge > MAX_THUMB_LONG_EDGE && w > 0 && h > 0) {
                    float scale = (float) MAX_THUMB_LONG_EDGE / (float) longEdge;
                    int targetW = Math.max(1, Math.round(w * scale));
                    int targetH = Math.max(1, Math.round(h * scale));
                    outBmp = Bitmap.createScaledBitmap(sw, targetW, targetH, true);
                    if (outBmp != sw) sw.recycle();
                }
                return outBmp;
            }
        } catch (Exception unavailable) {
            return null;
        }
    }

    private static String picture(Class<?> api, Object service, int id) {
        Bitmap bitmap = snapshot(api, service, id);
        if (bitmap == null) return "";
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            bitmap.compress(Bitmap.CompressFormat.JPEG, 88, out);
            return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
        } finally {
            bitmap.recycle();
        }
    }

    public static void main(String[] args) throws Exception {
        Object service = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null);
        Class<?> api = Class.forName("android.app.IActivityTaskManager");

        // Fast path: close a specific task directly without running dumpsys or snapshotting other windows.
        boolean iconsOnly = args.length == 2 && "--icons".equals(args[1]);
        if (args.length == 2 && !iconsOnly) {
            int colon = args[1].indexOf(':');
            if (colon > 0) {
                int targetId = Integer.parseInt(args[1].substring(0, colon));
                if (Boolean.TRUE.equals(api.getMethod("removeTask", int.class).invoke(service, targetId))) {
                    System.out.println("REMOVED");
                    return;
                }
            }
            System.out.println("FAILED");
            return;
        }

        int selfTaskId = Integer.parseInt(args[0]);
        Set<String> panels = hosts();
        List<?> tasks = (List<?>) api.getMethod("getTasks", int.class, boolean.class, boolean.class, int.class)
                .invoke(service, 128, false, false, -1);
        for (Object entry : tasks) {
            RunningTaskInfo task = (RunningTaskInfo) entry;
            ComponentName base = task.baseActivity;
            if (base == null || task.taskId == selfTaskId ||
                    !panels.contains(base.flattenToString()) || base.getPackageName().equals("com.oculus.vrshell")
                    || base.getPackageName().equals("com.oculus.systemux")) continue;
            String key = task.taskId + ":" + base.flattenToString();
            System.out.println("PANEL " + key + " " + (iconsOnly ? "" : picture(api, service, task.taskId)));
        }
        System.out.println("DONE");
    }
}
