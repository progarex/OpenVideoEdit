import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;
import java.util.HexFormat;
import java.security.MessageDigest;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/** Host-driven Android force-stop recovery. Run: java tools\TestProcessRecovery.java emulator-5554 10 */
class TestProcessRecovery {
    private static final String RUNNER = "org.libreframe.app.test/org.libreframe.app.RecoveryQualificationRunner";
    private static String adb;
    private static String serial;

    public static void main(String[] args) throws Exception {
        if (args.length < 1 || !args[0].matches("emulator-[0-9]+")) {
            throw new IllegalArgumentException("Specify a disposable emulator serial, then an optional cycle count (default 10).");
        }
        serial = args[0];
        int cycles = args.length > 1 ? Integer.parseInt(args[1]) : 10;
        if (cycles < 1 || cycles > 100) throw new IllegalArgumentException("Use 1-100 cycles; qualification needs at least ten.");
        boolean windows = System.getProperty("os.name").startsWith("Windows");
        adb = Path.of(System.getenv("ANDROID_HOME"), "platform-tools", windows ? "adb.exe" : "adb").toString();
        Path output = Path.of("app", "build", "reports", "process-recovery");
        Files.createDirectories(output);
        Files.deleteIfExists(output.resolve("result.properties"));
        List<String> build = windows
                ? List.of("cmd.exe", "/c", "gradlew.bat", ":app:assembleDebug", ":app:assembleDebugAndroidTest", "-PcortoAlpha=true", "--no-daemon", "--console=plain")
                : List.of("./gradlew", ":app:assembleDebug", ":app:assembleDebugAndroidTest", "-PcortoAlpha=true", "--no-daemon", "--console=plain");
        if (new ProcessBuilder(build).inheritIO().start().waitFor() != 0) throw new IOException("Qualification APK build failed.");
        if (!device("shell", "getprop", "sys.boot_completed").trim().equals("1")) throw new IOException("Emulator is not booted.");
        device("install", "-r", Path.of("app", "build", "outputs", "apk", "debug", "app-debug.apk").toAbsolutePath().toString());
        device("install", "-r", Path.of("app", "build", "outputs", "apk", "androidTest", "debug", "app-debug-androidTest.apk").toAbsolutePath().toString());
        Properties report = new Properties();
        report.setProperty("serial", serial);
        report.setProperty("fingerprint", device("shell", "getprop", "ro.build.fingerprint").trim());
        report.setProperty("api", device("shell", "getprop", "ro.build.version.sdk").trim());
        report.setProperty("requestedCycles", Integer.toString(cycles));
        report.setProperty("candidateVersion", "0.2.0-alpha01");
        report.setProperty("terminationMethod", "adb shell am force-stop");
        for (Path file : List.of(Path.of("debug", "app-debug.apk"), Path.of("androidTest", "debug", "app-debug-androidTest.apk"))) {
            report.setProperty(file + ".sha256", HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(Files.readAllBytes(Path.of("app", "build", "outputs", "apk").resolve(file)))));
        }
        int completed = 0;
        try {
            for (int cycle = 1; cycle <= cycles; cycle++) {
                Path log = output.resolve("prepare-" + cycle + ".txt");
                Process preparing = process("shell", "am", "instrument", "-w", "-e", "phase", "prepare",
                        "-e", "cycle", Integer.toString(cycle), RUNNER).redirectErrorStream(true).redirectOutput(log.toFile()).start();
                try {
                    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
                    String pid;
                    while (true) {
                        String state = device(false, "shell", "run-as", "org.libreframe.app", "cat", "files/n5-recovery.json");
                        if (state.contains("\"ready\":true")) {
                            var match = Pattern.compile("\"pid\":([0-9]+)").matcher(state);
                            if (!match.find()) throw new IOException("Prepared state has no PID.");
                            pid = match.group(1);
                            break;
                        }
                        if (!preparing.isAlive() || System.nanoTime() >= deadline) {
                            throw new IOException("Preparation failed/timed out. See " + log);
                        }
                        Thread.sleep(100);
                    }
                    if (!device("shell", "pidof", "org.libreframe.app").trim().equals(pid)) throw new IOException("Prepared PID is not live.");
                    device("shell", "am", "force-stop", "org.libreframe.app");
                    if (!device(false, "shell", "pidof", "org.libreframe.app").trim().isEmpty()) {
                        throw new IOException("The prepared application survived force-stop.");
                    }
                    if (!preparing.waitFor(15, TimeUnit.SECONDS)) throw new IOException("Instrumentation did not disconnect after force-stop.");
                    Files.writeString(output.resolve("verify-" + cycle + ".txt"), phase("verify"));
                    completed++;
                    report.setProperty("cycle." + cycle + ".killedPid", pid);
                    System.out.println("Process-death cycle " + cycle + "/" + cycles + " passed.");
                } finally {
                    if (preparing.isAlive()) {
                        preparing.destroy();
                        if (!preparing.waitFor(15, TimeUnit.SECONDS)) preparing.destroyForcibly();
                    }
                }
            }
        } finally {
            boolean cleaned = false;
            try {
                phase("cleanup");
                cleaned = true;
            } finally {
                report.setProperty("checkedAtUtc", Instant.now().toString());
                report.setProperty("completedCycles", Integer.toString(completed));
                report.setProperty("tenCycleGatePassed", Boolean.toString(cleaned && completed == cycles && completed >= 10));
                try (var writer = Files.newBufferedWriter(output.resolve("result.properties"))) {
                    report.store(writer, "Last acknowledged UI edit; real service interruption; fresh-process recovery; unchanged source hash; exact interrupted destination");
                }
            }
        }
    }

    private static ProcessBuilder process(String... args) {
        var command = new ArrayList<>(List.of(adb, "-s", serial));
        command.addAll(Arrays.asList(args));
        return new ProcessBuilder(command);
    }

    private static String device(String... args) throws Exception {
        return device(true, args);
    }

    private static String device(boolean checked, String... args) throws Exception {
        Path log = Files.createTempFile("corto-adb-", ".txt");
        try {
            Process child = process(args).redirectErrorStream(true).redirectOutput(log.toFile()).start();
            if (!child.waitFor(90, TimeUnit.SECONDS)) {
                child.destroyForcibly();
                child.waitFor();
                throw new IOException("adb command timed out: " + String.join(" ", args));
            }
            String text = Files.readString(log);
            if (checked && child.exitValue() != 0) throw new IOException("adb failed: " + text);
            return text;
        } finally {
            Files.deleteIfExists(log);
        }
    }

    private static String phase(String phase) throws Exception {
        String result = device("shell", "am", "instrument", "-w", "-e", "phase", phase, RUNNER);
        if (!result.contains("N5_QUALIFICATION_OK")) throw new IOException(phase + " failed: " + result);
        return result;
    }
}
