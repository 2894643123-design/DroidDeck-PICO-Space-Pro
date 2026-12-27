import android.net.wifi.WifiInfo;
import android.os.IBinder;
import android.os.Process;
import android.os.SystemClock;
import java.lang.reflect.Method;

public final class NetworkConsent {
    private static Object service(String name, Class<?> type) throws Exception {
        IBinder binder = (IBinder) Class.forName("android.os.ServiceManager")
                .getMethod("getService", String.class).invoke(null, name);
        if (binder == null || !type.getName().equals(binder.getInterfaceDescriptor()))
            throw new IllegalStateException();
        return Class.forName(type.getName() + "$Stub").getMethod("asInterface", IBinder.class)
                .invoke(null, binder);
    }

    private static String accessPoint() throws Exception {
        Class<?> type = Class.forName("android.net.wifi.IWifiManager");
        Object wifi = service("wifi", type);
        WifiInfo info = (WifiInfo) type.getMethod("getConnectionInfo", String.class, String.class)
                .invoke(wifi, "com.android.shell", null);
        if (info == null || info.getNetworkId() < 0) return null;
        String id = info.getBSSID();
        if (id == null || !id.matches("(?i)[0-9a-f][02468ace](:[0-9a-f]{2}){5}")
                || id.equals("02:00:00:00:00:00") || id.equals("00:00:00:00:00:00")) return null;
        return id;
    }

    private static String check(boolean trust) throws Exception {
        if (Process.myUid() != 2000 || android.os.Build.VERSION.SDK_INT != 36
                || !"B3110".equals(android.os.Build.MODEL)) return "UNSUPPORTED";
        Class<?> type = Class.forName("android.debug.IAdbManager");
        Object adb = service("adb", type);
        if (!Boolean.TRUE.equals(type.getMethod("isAdbWifiSupported").invoke(adb))) return "UNSUPPORTED";
        String current = accessPoint();
        if (current == null) return "NO_WIFI";
        Method port = type.getMethod("getAdbWirelessPort");
        int initial = (Integer) port.invoke(adb);
        if (initial > 0) return initial == 5555 || initial > 65535 ? "UNEXPECTED" : "LISTENING";
        if (!trust) return "OFF";
        Method allow = type.getMethod("allowWirelessDebugging", boolean.class, String.class);
        if (!current.equals(accessPoint())) return "NETWORK_CHANGED";
        allow.invoke(adb, true, current);
        long deadline = SystemClock.elapsedRealtime() + 10000;
        while (SystemClock.elapsedRealtime() < deadline) {
            int value = (Integer) port.invoke(adb);
            if (value > 0 && value < 65536 && value != 5555)
                return current.equals(accessPoint()) ? "ALLOWED" : "NETWORK_CHANGED";
            Thread.sleep(200);
        }
        return "UNCONFIRMED";
    }

    public static void main(String[] args) {
        if (args.length != 1 || (!"status".equals(args[0]) && !"trust-current".equals(args[0]))) return;
        try {
            System.out.println(check("trust-current".equals(args[0])));
        } catch (Exception unavailable) {
            System.out.println("UNAVAILABLE");
        }
    }
}
