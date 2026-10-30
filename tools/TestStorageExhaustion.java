import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/** Real ENOSPC in a bounded emulator-only tmpfs. Never fills Android userdata or the host disk. */
class TestStorageExhaustion {
    private static final String APP = "org.libreframe.app";
    private static final String MOUNT = "/data/user/0/" + APP + "/files/n5-storage-volume";
    private static String adb;
    private static String serial;

    public static void main(String[] args) throws Exception {
        if (args.length != 1 || !args[0].matches("emulator-[0-9]+")) {
            throw new IllegalArgumentException("Specify one disposable, root-capable Google APIs emulator serial.");
        }
        serial = args[0];
        boolean windows = System.getProperty("os.name").startsWith("Windows");
        adb = Path.of(System.getenv("ANDROID_HOME"), "platform-tools", windows ? "adb.exe" : "adb").toString();
        Path output = Path.of("app", "build", "reports", "storage-exhaustion");
        Files.createDirectories(output);
        for (String name : List.of("result.json", "result.properties", "instrumentation.txt")) {
            Files.deleteIfExists(output.resolve(name));
        }
        if (!device("shell", "getprop", "ro.kernel.qemu").trim().equals("1") ||
                !device("shell", "getprop", "ro.build.type").trim().equals("userdebug") ||
                !device("shell", "getprop", "sys.boot_completed").trim().equals("1")) {
            throw new IOException("Only a booted disposable userdebug emulator is eligible.");
        }
        List<String> build = windows
                ? List.of("cmd.exe", "/c", "gradlew.bat", ":app:assembleDebug", ":app:assembleDebugAndroidTest",
                    "-PcortoAlpha=true", "--no-daemon", "--console=plain")
                : List.of("./gradlew", ":app:assembleDebug", ":app:assembleDebugAndroidTest",
                    "-PcortoAlpha=true", "--no-daemon", "--console=plain");
        if (new ProcessBuilder(build).inheritIO().start().waitFor() != 0) throw new IOException("Qualification APK build failed.");
        Properties report = new Properties();
        report.setProperty("passed", "false");
        report.setProperty("serial", serial);
        report.setProperty("fingerprint", device("shell", "getprop", "ro.build.fingerprint").trim());
        report.setProperty("api", device("shell", "getprop", "ro.build.version.sdk").trim());
        for (Path apk : List.of(Path.of("debug", "app-debug.apk"), Path.of("androidTest", "debug", "app-debug-androidTest.apk"))) {
            Path file = Path.of("app", "build", "outputs", "apk").resolve(apk);
            report.setProperty(apk + ".sha256", HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file))));
            device("install", "-r", file.toAbsolutePath().toString());
        }
        boolean restoreUnroot = !device("shell", "id", "-u").trim().equals("0");
        boolean created = false;
        boolean mounted = false;
        String result = null;
        try {
            device("root");
            device("wait-for-device");
            if (!device("shell", "id", "-u").trim().equals("0")) throw new IOException("Emulator does not allow adb root.");
            // mkdir without -p refuses an existing path, including any previous or unrelated mount.
            device("shell", "run-as", APP, "mkdir", "-p", "files");
            device("shell", "run-as", APP, "mkdir", "files/n5-storage-volume");
            created = true;
            String owner = device("shell", "stat", "-c", "%u:%g", MOUNT).trim();
            if (!owner.matches("[0-9]+:[0-9]+")) throw new IOException("Cannot determine app ownership.");
            String label = device("shell", "ls", "-Zd", MOUNT).trim().split("\\s+")[0];
            if (!label.matches("u:object_r:app_data_file:s0(:c[0-9]+(,c[0-9]+)*)?")) {
                throw new IOException("Unexpected app SELinux label: " + label);
            }
            String[] ids = owner.split(":");
            device("shell", "mount", "-t", "tmpfs", "-o",
                    "size=4m,mode=0700,uid=" + ids[0] + ",gid=" + ids[1], "tmpfs", MOUNT);
            mounted = true;
            device("shell", "chcon", label, MOUNT);
            String log = device("shell", "am", "instrument", "-w", "-e", "phase", "storage",
                    "org.libreframe.app.test/org.libreframe.app.RecoveryQualificationRunner");
            Files.writeString(output.resolve("instrumentation.txt"), log);
            var match = Pattern.compile("^STORAGE_JSON (\\{.*\\})\\r?$", Pattern.MULTILINE).matcher(log);
            if (!log.contains("N5_QUALIFICATION_OK") || !match.find()) {
                throw new IOException("Storage qualification failed; see " + output.resolve("instrumentation.txt"));
            }
            result = match.group(1);
        } finally {
            try {
                if (mounted) device("shell", "umount", MOUNT);
                if (created) device("shell", "run-as", APP, "rmdir", "files/n5-storage-volume");
                report.setProperty("volumeRemoved", "true");
            } finally {
                try {
                    if (restoreUnroot) {
                        device("unroot");
                        device("wait-for-device");
                        if (device("shell", "id", "-u").trim().equals("0")) throw new IOException("Failed to restore unrooted adb.");
                    }
                    report.setProperty("adbRootStateRestored", "true");
                    if (result != null && report.getProperty("volumeRemoved", "false").equals("true")) {
                        Files.writeString(output.resolve("result.json"), result);
                        report.setProperty("passed", "true");
                    }
                } finally {
                    report.setProperty("checkedAtUtc", Instant.now().toString());
                    try (var writer = Files.newBufferedWriter(output.resolve("result.properties"))) {
                        report.store(writer, "Bounded 4 MiB real ENOSPC; cleanup and adb root restoration required for pass");
                    }
                }
            }
        }
        System.out.println("Storage qualification passed; isolated volume removed. " + result);
    }

    private static String device(String... args) throws Exception {
        var command = new ArrayList<>(List.of(adb, "-s", serial));
        command.addAll(Arrays.asList(args));
        Path log = Files.createTempFile("corto-storage-adb-", ".txt");
        try {
            Process child = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log.toFile()).start();
            if (!child.waitFor(120, TimeUnit.SECONDS)) {
                child.destroyForcibly();
                child.waitFor(15, TimeUnit.SECONDS);
                throw new IOException("ADB timed out: " + command);
            }
            String text = Files.readString(log);
            if (child.exitValue() != 0) throw new IOException("ADB failed: " + command + "\n" + text);
            return text;
        } finally {
            Files.deleteIfExists(log);
        }
    }
}
