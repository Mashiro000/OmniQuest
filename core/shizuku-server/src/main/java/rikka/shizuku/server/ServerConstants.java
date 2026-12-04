package rikka.shizuku.server;

public class ServerConstants {

    static java.io.File stateDirectory() {
        return android.os.Process.myUid() == 0
                ? new java.io.File("/data/adb/omniquest-shizuku")
                : new java.io.File("/data/user_de/0/com.android.shell");
    }

    public static final int MANAGER_APP_NOT_FOUND = 50;

    public static final String PERMISSION = "moe.shizuku.manager.permission.API_V23";
    public static final String MANAGER_APPLICATION_ID = managerPackage();
    private static String managerPackage() {
        String name = System.getProperty("omniquest.manager.package", "");
        if (!name.equals("com.mashiro.omniquest") && !name.equals("com.mashiro.omniquest.debug")) {
            throw new IllegalArgumentException("Invalid OmniQuest manager package");
        }
        return name;
    }
    public static final String REQUEST_PERMISSION_ACTION = MANAGER_APPLICATION_ID + ".intent.action.REQUEST_PERMISSION";

    public static final int BINDER_TRANSACTION_getApplications = 10001;
}
