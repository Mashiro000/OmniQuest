package rikka.shizuku.server;

import static rikka.shizuku.server.ServerConstants.PERMISSION;

import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.util.AtomicFile;

import androidx.annotation.Nullable;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import kotlin.collections.ArraysKt;
import rikka.hidden.compat.PackageManagerApis;
import rikka.hidden.compat.PermissionManagerApis;
import rikka.hidden.compat.UserManagerApis;
import rikka.shizuku.server.ktx.HandlerKt;

public class ShizukuConfigManager extends ConfigManager {

    private static final Gson GSON_IN = new GsonBuilder()
            .create();
    private static final Gson GSON_OUT = new GsonBuilder()
            .setVersion(ShizukuConfig.LATEST_VERSION)
            .create();

    private static final long WRITE_DELAY = 10 * 1000;

    private static final File FILE = new File(ServerConstants.stateDirectory(), ServerConstants.MANAGER_APPLICATION_ID + ".json");
    private static final AtomicFile ATOMIC_FILE = new AtomicFile(FILE);

    public static ShizukuConfig load() {
        FileInputStream stream;
        try {
            stream = ATOMIC_FILE.openRead();
        } catch (FileNotFoundException e) {
            LOGGER.i("no existing config file " + ATOMIC_FILE.getBaseFile() + "; starting empty");
            return new ShizukuConfig();
        }

        ShizukuConfig config = null;
        try {
            config = GSON_IN.fromJson(new InputStreamReader(stream), ShizukuConfig.class);
        } catch (Throwable tr) {
            LOGGER.w(tr, "load config");
        } finally {
            try {
                stream.close();
            } catch (IOException e) {
                LOGGER.w("failed to close: " + e);
            }
        }
        if (config != null) return config;
        return new ShizukuConfig();
    }

    public static void write(ShizukuConfig config) {
        synchronized (ATOMIC_FILE) {
            FileOutputStream stream;
            try {
                stream = ATOMIC_FILE.startWrite();
            } catch (IOException e) {
                LOGGER.w("failed to write state: " + e);
                return;
            }

            try {
                String json = GSON_OUT.toJson(config);
                stream.write(json.getBytes());

                ATOMIC_FILE.finishWrite(stream);
                LOGGER.v("config saved");
            } catch (Throwable tr) {
                LOGGER.w(tr, "can't save %s, restoring backup.", ATOMIC_FILE.getBaseFile());
                ATOMIC_FILE.failWrite(stream);
            }
        }
    }

    private final Runnable mWriteRunner = new Runnable() {

        @Override
        public void run() {
            write(config);
        }
    };

    private final ShizukuConfig config;

    public ShizukuConfigManager() {
        this.config = load();

        boolean changed = false;

        if (config.packages == null) {
            config.packages = new ArrayList<>();
            changed = true;
        }

        for (ShizukuConfig.PackageEntry entry : new ArrayList<>(config.packages)) {
            if (entry.packages == null) {
                entry.packages = new ArrayList<>();
            }

            List<String> packages = PackageManagerApis.getPackagesForUidNoThrow(entry.uid);
            if (packages.isEmpty()) {
                LOGGER.i("remove config for uid %d since it has gone", entry.uid);
                config.packages.remove(entry);
                changed = true;
                continue;
            }

            boolean packagesChanged = true;

            for (String packageName : entry.packages) {
                if (packages.contains(packageName)) {
                    packagesChanged = false;
                    break;
                }
            }

            final int rawSize = entry.packages.size();
            Set<String> s = new LinkedHashSet<>(entry.packages);
            entry.packages.clear();
            entry.packages.addAll(s);
            final int shrunkSize = entry.packages.size();
            if (shrunkSize < rawSize) {
                LOGGER.w("entry.packages has duplicate! Shrunk. (%d -> %d)", rawSize, shrunkSize);
            }

            if (packagesChanged) {
                LOGGER.i("remove config for uid %d since the packages for it changed", entry.uid);
                config.packages.remove(entry);
                changed = true;
            }
        }

        if (changed) {
            scheduleWriteLocked();
        }
    }

    private void scheduleWriteLocked() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (HandlerKt.getWorkerHandler().hasCallbacks(mWriteRunner)) {
                return;
            }
        } else {
            HandlerKt.getWorkerHandler().removeCallbacks(mWriteRunner);
        }
        HandlerKt.getWorkerHandler().postDelayed(mWriteRunner, WRITE_DELAY);
    }

    private static boolean packagesMatch(@Nullable List<String> stored, @Nullable List<String> current) {
        if (stored == null || stored.isEmpty() || current == null || current.isEmpty()) {
            return false;
        }
        for (String name : stored) {
            if (current.contains(name)) {
                return true;
            }
        }
        return false;
    }

    @SuppressWarnings("deprecation")
    @Nullable
    private static android.content.pm.Signature[] resolveSigners(String packageName, int userId) {
        PackageInfo info = PackageManagerApis.getPackageInfoNoThrow(
                packageName, PackageManager.GET_SIGNING_CERTIFICATES, userId);
        if (info != null && info.signingInfo != null) {
            android.content.pm.Signature[] signers = info.signingInfo.getApkContentsSigners();
            if (signers != null && signers.length > 0) {
                return signers;
            }
            signers = info.signingInfo.getSigningCertificateHistory();
            if (signers != null && signers.length > 0) {
                return signers;
            }
        }
        PackageInfo legacy = PackageManagerApis.getPackageInfoNoThrow(
                packageName, PackageManager.GET_SIGNATURES, userId);
        if (legacy != null && legacy.signatures != null && legacy.signatures.length > 0) {
            return legacy.signatures;
        }
        return null;
    }

    private static List<String> currentIdentity(int uid, @Nullable List<String> fallbackPackages) {
        int userId = uid / 100000;
        List<String> packages = PackageManagerApis.getPackagesForUidNoThrow(uid);
        if (packages.isEmpty() && fallbackPackages != null && !fallbackPackages.isEmpty()) {
            packages = new ArrayList<>(fallbackPackages);
        }
        if (packages.isEmpty()) {
            return java.util.Collections.emptyList();
        }
        List<String> result = new ArrayList<>();
        for (String name : packages) {
            android.content.pm.Signature[] signers = resolveSigners(name, userId);
            if (signers != null && signers.length > 0) {
                for (android.content.pm.Signature signer : signers) {
                    try {
                        byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                                .digest(signer.toByteArray());
                        result.add(name + ":" + android.util.Base64.encodeToString(digest, android.util.Base64.NO_WRAP));
                    } catch (java.security.NoSuchAlgorithmException e) {
                        throw new IllegalStateException(e);
                    }
                }
            } else {
                LOGGER.w("signing info unavailable for %s (uid=%d, user=%d); using package identity", name, uid, userId);
                result.add("pkg:" + name);
            }
        }
        java.util.Collections.sort(result);
        return result;
    }

    private ShizukuConfig.PackageEntry findLocked(int uid) {
        for (ShizukuConfig.PackageEntry entry : config.packages) {
            if (uid == entry.uid) {
                List<String> currentPackages = PackageManagerApis.getPackagesForUidNoThrow(uid);
                List<String> identity = currentIdentity(uid, null);
                if (identity.isEmpty()) {
                    LOGGER.w("currentIdentity empty for uid %d; matching by uid", uid);
                    return entry;
                }
                if (entry.signatures != null && !entry.signatures.isEmpty()) {
                    if (identity.equals(entry.signatures)) {
                        return entry;
                    }
                    if (packagesMatch(entry.packages, currentPackages)) {
                        entry.signatures = identity;
                        scheduleWriteLocked();
                        return entry;
                    }
                    return null;
                }
                if (currentPackages.isEmpty() || packagesMatch(entry.packages, currentPackages)) {
                    entry.signatures = identity;
                    scheduleWriteLocked();
                    return entry;
                }
                return null;
            }
        }
        return null;
    }

    @Nullable
    public ShizukuConfig.PackageEntry find(int uid) {
        synchronized (this) {
            return findLocked(uid);
        }
    }

    private void updateLocked(int uid, List<String> packages, int mask, int values) {
        ShizukuConfig.PackageEntry entry = findLocked(uid);
        if (entry == null) {
            List<String> identity = currentIdentity(uid, packages);
            config.packages.removeIf(existing -> existing.uid == uid);
            entry = new ShizukuConfig.PackageEntry(uid, mask & values);
            entry.signatures = identity.isEmpty() ? null : identity;
            config.packages.add(entry);
        } else {
            int newValue = (entry.flags & ~mask) | (mask & values);
            if (newValue == entry.flags) {
                return;
            }
            entry.flags = newValue;
        }
        if (packages != null) {
            for (String packageName : packages) {
                if (entry.packages.contains(packageName)) {
                    continue;
                }
                entry.packages.add(packageName);
            }
        }
        write(config);
    }

    public void update(int uid, List<String> packages, int mask, int values) {
        synchronized (this) {
            updateLocked(uid, packages, mask, values);
        }
    }

    private void removeLocked(int uid) {
        ShizukuConfig.PackageEntry entry = findLocked(uid);
        if (entry == null) {
            return;
        }
        config.packages.remove(entry);
        write(config);
    }

    public void remove(int uid) {
        synchronized (this) {
            removeLocked(uid);
        }
    }
}
