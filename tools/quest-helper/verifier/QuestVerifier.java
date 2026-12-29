import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Looper;
import java.security.MessageDigest;
import java.util.Locale;

// Executed with the authorized desktop's shell identity. No code is loaded from the candidate APK.
public final class QuestVerifier {
    private static final String PACKAGE = "com.mashiro.omniquest";
    private static final String SIGNER = "6bc81e9a22cfa68ee1d1a254fb4bc507bd7d8b56e26b623e4daf9587f13dda8d";

    private static String hex(byte[] digest) {
        StringBuilder hash = new StringBuilder();
        for (byte b : digest) hash.append(String.format(Locale.ROOT, "%02x", b & 255));
        return hash.toString();
    }

    static boolean trusted(PackageInfo info, String path, String localDigest) throws Exception {
        if (info == null || !PACKAGE.equals(info.packageName) || info.signingInfo == null) return false;
        Signature[] signers = info.signingInfo.getApkContentsSigners();
        if (signers.length != 1) return false;
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(signers[0].toByteArray());
        if (SIGNER.equals(hex(digest))) return true;
        // An internal QA build may pin one exact, independently verified candidate.
        if (!localDigest.matches("[a-f0-9]{64}")) return false;
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        try (java.io.InputStream in = new java.io.FileInputStream(path)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) != -1) sha.update(buf, 0, n);
        }
        return localDigest.equals(hex(sha.digest()));
    }

    public static void main(String[] args) throws Exception {
        try {
            verify(args);
        } catch (SecurityException error) {
            System.err.println(error.getMessage());
            System.exit(1);
        }
    }

    private static void verify(String[] args) throws Exception {
        String pin = args[0];
        Looper.prepareMainLooper();
        Class<?> thread = Class.forName("android.app.ActivityThread");
        Object activity = thread.getMethod("systemMain").invoke(null);
        Context context = (Context)thread.getMethod("getSystemContext").invoke(activity);
        PackageManager pm = context.getPackageManager();
        PackageInfo current = null;
        try {
            current = pm.getPackageInfo(PACKAGE, PackageManager.GET_SIGNING_CERTIFICATES);
        } catch (PackageManager.NameNotFoundException absent) {
            if (args.length == 1) throw absent;
        }
        if (current != null && !trusted(current,current.applicationInfo.sourceDir,pin)) throw new SecurityException("INSTALLED_SIGNER");
        PackageInfo target = args.length == 1 ? current :
                pm.getPackageArchiveInfo(args[1], PackageManager.GET_SIGNING_CERTIFICATES);
        if (args.length > 1 && !trusted(target,args[1],pin)) throw new SecurityException("PACKAGE_OR_SIGNER");
        if (current != null && !current.signingInfo.getApkContentsSigners()[0].equals(target.signingInfo.getApkContentsSigners()[0]))
            throw new SecurityException("SIGNATURE_CONFLICT");
        if (current != null && target.getLongVersionCode() < current.getLongVersionCode())
            throw new SecurityException("VERSION_DOWNGRADE");
        System.out.println("OQ_VERIFIED " + target.getLongVersionCode());
        if (args.length == 1) {
            System.out.println("OQ_BASE " + current.applicationInfo.sourceDir);
            System.out.println("OQ_LIB " + current.applicationInfo.nativeLibraryDir);
        }
        System.exit(0);
    }
}
