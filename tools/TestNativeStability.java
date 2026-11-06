import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

/** Runs an explicit native selector on a named disposable AVD with continuously retained logs. */
class TestNativeStability {
    private static final String RUNNER = "org.libreframe.app.test/org.libreframe.app.RecoveryQualificationRunner";
    private static final long LOG_LIMIT = 64L * 1024 * 1024;
    private static final long RESULT_LIMIT = 4L * 1024 * 1024;
    private static final Pattern PASSED = Pattern.compile("(?m)^OK \\(([1-9][0-9]*) tests?\\)\\s*$");
    private final String adb;
    private final String port;
    private final String serial;

    private TestNativeStability(String port, String serial) {
        this.port = port;
        this.serial = serial;
        String sdk = System.getenv("ANDROID_HOME");
        if (sdk == null || sdk.isBlank()) throw new IllegalArgumentException("Set ANDROID_HOME.");
        adb = Path.of(sdk, "platform-tools",
                System.getProperty("os.name").startsWith("Windows") ? "adb.exe" : "adb").toString();
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 1 && args[0].equals("--self-test")) {
            selfTest();
            return;
        }
        if (args.length < 5) {
            throw new IllegalArgumentException(
                    "Use: java tools\\TestNativeStability.java <adb-port> <serial> <CortoStable-avd> <selector> <report-name> [deadline-seconds [forensicKey=value ...]]");
        }
        int port = Integer.parseInt(args[0]);
        if (port < 1024 || port > 65535) throw new IllegalArgumentException("Invalid private ADB port.");
        if (!args[1].matches("emulator-[0-9]+|127\\.0\\.0\\.1:[0-9]+")) {
            throw new IllegalArgumentException("Only a local disposable emulator is allowed.");
        }
        if (!args[2].matches("CortoStable[A-Za-z0-9_]+")) {
            throw new IllegalArgumentException("Use an explicitly task-owned CortoStable AVD.");
        }
        if (!args[3].matches("org\\.libreframe\\.app\\.[A-Za-z0-9_#.,]+")) {
            throw new IllegalArgumentException("Specify exact Corto native test classes/methods.");
        }
        if (!args[4].matches("[A-Za-z0-9][A-Za-z0-9_-]{0,95}")) {
            throw new IllegalArgumentException("Report name must be a unique simple name.");
        }
        int deadline = args.length >= 6 ? Integer.parseInt(args[5]) : 1800;
        if (deadline < 30 || deadline > 3600) throw new IllegalArgumentException("Use a bounded 30-3600 second host run.");
        Map<String, String> extras = forensicArguments(Arrays.asList(args).subList(Math.min(6, args.length), args.length));
        new TestNativeStability(Integer.toString(port), args[1]).run(args[2], args[3], args[4], deadline, extras);
    }

    private void run(String avd, String selector, String name, int deadlineSeconds, Map<String, String> extras) throws Exception {
        if (!device("shell", "getprop", "ro.kernel.qemu").trim().equals("1")) {
            throw new IOException("Target is not an emulator.");
        }
        String actualAvd = device("shell", "getprop", "ro.boot.qemu.avd_name").trim();
        if (actualAvd.isEmpty()) actualAvd = device("shell", "getprop", "ro.kernel.qemu.avd_name").trim();
        if (!actualAvd.equals(avd)) throw new IOException("AVD identity mismatch: requested " + avd + ", actual " + actualAvd);
        if (!device("shell", "getprop", "sys.boot_completed").trim().equals("1")) {
            throw new IOException("Owned emulator is not ready.");
        }
        Path output = Path.of("app", "build", "reports", "native-stability", name);
        if (Files.exists(output)) throw new IOException("Preserve existing report directory: " + output);
        Files.createDirectories(output);
        Properties report = new Properties();
        report.setProperty("status", "running");
        report.setProperty("startedAtUtc", Instant.now().toString());
        report.setProperty("adbPort", port);
        report.setProperty("serial", serial);
        report.setProperty("ownedAvd", avd);
        report.setProperty("selector", selector);
        extras.forEach((key, value) -> report.setProperty("argument." + key, value));
        report.setProperty("hostDeadlineSeconds", Integer.toString(deadlineSeconds));
        report.setProperty("logLimitBytes", Long.toString(LOG_LIMIT));
        report.setProperty("api", device("shell", "getprop", "ro.build.version.sdk").trim());
        report.setProperty("fingerprint", device("shell", "getprop", "ro.build.fingerprint").trim());
        report.setProperty("applicationApkSha256", installedHash("org.libreframe.app"));
        report.setProperty("testApkSha256", installedHash("org.libreframe.app.test"));
        Files.writeString(output.resolve("surfaceflinger.txt"), device("shell", "dumpsys", "SurfaceFlinger"));
        Process logcat = null;
        Process tests = null;
        Thread logReader = null;
        Thread resultReader = null;
        AtomicReference<Throwable> streamFailure = new AtomicReference<>();
        AtomicBoolean stoppingLog = new AtomicBoolean();
        boolean testSettled = false;
        Exception operationFailure = null;
        try {
            logcat = process("logcat", "-v", "threadtime", "-T", "1").redirectErrorStream(true).start();
            logReader = pump(logcat.getInputStream(), output.resolve("live-logcat.txt"), LOG_LIMIT, streamFailure, stoppingLog);
            var testArguments = new ArrayList<>(List.of("shell", "am", "instrument", "-w", "-e", "class", selector));
            extras.forEach((key, value) -> testArguments.addAll(List.of("-e", key, value)));
            testArguments.add(RUNNER);
            tests = process(testArguments.toArray(String[]::new)).redirectErrorStream(true).start();
            resultReader = pump(tests.getInputStream(), output.resolve("instrumentation.txt"), RESULT_LIMIT, streamFailure, null);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(deadlineSeconds);
            while (!tests.waitFor(250, TimeUnit.MILLISECONDS)) {
                if (streamFailure.get() != null) throw new IOException("Evidence stream failed.", streamFailure.get());
                if (!logcat.isAlive()) throw new IOException("Live logcat ended before the test run.");
                if (System.nanoTime() >= deadline) throw new IOException("Bounded native test run timed out.");
            }
            testSettled = true;
            resultReader.join(10_000);
            if (resultReader.isAlive()) throw new IOException("Instrumentation result reader did not settle.");
            String result = Files.readString(output.resolve("instrumentation.txt"));
            if (tests.exitValue() != 0 || !passed(result)) throw new IOException("Native tests did not pass; see " + output);
            if (streamFailure.get() != null) throw new IOException("Evidence stream failed.", streamFailure.get());
            if (!installedHash("org.libreframe.app").equals(report.getProperty("applicationApkSha256")) ||
                    !installedHash("org.libreframe.app.test").equals(report.getProperty("testApkSha256"))) {
                throw new IOException("Installed APK generation changed during execution.");
            }
            var count = PASSED.matcher(result);
            if (!count.find()) throw new IOException("Missing native test count.");
            report.setProperty("testCount", count.group(1));
            report.setProperty("status", "passed");
        } catch (Exception error) {
            operationFailure = error;
            report.setProperty("status", "failed");
            report.setProperty("failure", error.toString());
            throw error;
        } finally {
            Exception cleanupFailure = null;
            try {
                if (!testSettled && tests != null) device("shell", "am", "force-stop", "org.libreframe.app");
            } catch (Exception error) {
                cleanupFailure = error;
            }
            try {
                stop(tests);
                stoppingLog.set(true);
                stop(logcat);
                if (resultReader != null) resultReader.join(10_000);
                if (logReader != null) logReader.join(10_000);
                if ((resultReader != null && resultReader.isAlive()) || (logReader != null && logReader.isAlive())) {
                    throw new IOException("Owned evidence reader did not settle.");
                }
                if (streamFailure.get() != null) throw new IOException("Evidence stream incomplete.", streamFailure.get());
            } catch (Exception error) {
                if (cleanupFailure == null) cleanupFailure = error;
                else cleanupFailure.addSuppressed(error);
            }
            report.setProperty("finishedAtUtc", Instant.now().toString());
            report.setProperty("logcatStopRequestedByHost", Boolean.toString(stoppingLog.get()));
            if (Files.exists(output.resolve("live-logcat.txt"))) {
                report.setProperty("retainedLogcatBytes", Long.toString(Files.size(output.resolve("live-logcat.txt"))));
            }
            if (cleanupFailure != null) {
                report.setProperty("status", "failed");
                report.setProperty("cleanupFailure", cleanupFailure.toString());
            }
            try (var writer = Files.newBufferedWriter(output.resolve("result.properties"))) {
                report.store(writer, "Explicit selector; live bounded evidence; same installed APK pair. Not release qualification.");
            }
            if (cleanupFailure != null) {
                if (operationFailure != null) operationFailure.addSuppressed(cleanupFailure);
                else throw cleanupFailure;
            }
        }
        System.out.println("Native run passed; retained evidence: " + output);
    }

    private String installedHash(String pkg) throws Exception {
        String path = device("shell", "pm", "path", pkg).trim();
        if (!path.startsWith("package:") || path.contains("\n")) throw new IOException("Expected one installed base APK for " + pkg);
        String hash = device("shell", "run-as", pkg, "sha256sum", path.substring("package:".length()))
                .trim().split("\\s+")[0];
        if (!hash.matches("[a-fA-F0-9]{64}")) throw new IOException("Invalid installed APK hash.");
        return hash.toLowerCase(java.util.Locale.ROOT);
    }

    private static Thread pump(InputStream source, Path destination, long limit,
            AtomicReference<Throwable> failure, AtomicBoolean expectedClose) {
        Thread reader = new Thread(() -> {
            try (source; OutputStream sink = Files.newOutputStream(destination)) {
                copyBounded(source, sink, limit);
            } catch (Exception error) {
                boolean requestedPipeClose = expectedClose != null && expectedClose.get() &&
                        error instanceof IOException &&
                        ("Stream closed".equals(error.getMessage()) || "Pipe closed".equals(error.getMessage()));
                if (!requestedPipeClose) failure.compareAndSet(null, error);
            }
        }, "CortoNativeEvidence");
        reader.start();
        return reader;
    }

    private static void copyBounded(InputStream source, OutputStream sink, long limit) throws IOException {
        byte[] buffer = new byte[8192];
        long total = 0;
        int count;
        while ((count = source.read(buffer)) != -1) {
            if (count > limit - total) throw new IOException("Evidence exceeded its explicit byte budget.");
            sink.write(buffer, 0, count);
            total += count;
        }
    }

    private static boolean passed(String text) {
        return PASSED.matcher(text).find() && !text.contains("FAILURES!!!") &&
                !text.contains("INSTRUMENTATION_FAILED") && !text.contains("Process crashed.");
    }

    private static Map<String, String> forensicArguments(List<String> arguments) {
        Map<String, String> result = new LinkedHashMap<>();
        for (String argument : arguments) {
            int separator = argument.indexOf('=');
            if (separator <= 0) throw new IllegalArgumentException("Expected forensicKey=value.");
            String key = argument.substring(0, separator);
            String value = argument.substring(separator + 1);
            boolean valid = switch (key) {
                case "videoForensics", "audioForensics", "previewCancellationForensics" -> value.equals("true");
                case "videoSourceInputsSha256", "audioSourceInputsSha256", "previewSourceInputsSha256" ->
                        value.matches("[a-fA-F0-9]{64}");
                case "videoBackendProfile", "audioBackendProfile", "previewBackendProfile" ->
                        value.matches("[A-Za-z0-9][A-Za-z0-9_.:+-]{0,255}");
                default -> false;
            };
            if (!valid || result.putIfAbsent(key, value) != null) {
                throw new IllegalArgumentException("Unsupported or duplicate forensic argument: " + key);
            }
        }
        return result;
    }

    private ProcessBuilder process(String... args) {
        var command = new ArrayList<>(List.of(adb, "-P", port, "-s", serial));
        command.addAll(Arrays.asList(args));
        return new ProcessBuilder(command);
    }

    private String device(String... args) throws Exception {
        Path log = Files.createTempFile("corto-native-adb-", ".txt");
        try {
            Process child = process(args).redirectErrorStream(true).redirectOutput(log.toFile()).start();
            if (!child.waitFor(90, TimeUnit.SECONDS)) {
                stop(child);
                throw new IOException("ADB command timed out: " + String.join(" ", args));
            }
            String text = Files.readString(log);
            if (child.exitValue() != 0) throw new IOException("ADB command failed: " + text);
            return text;
        } finally {
            Files.deleteIfExists(log);
        }
    }

    private static void stop(Process child) throws Exception {
        if (child != null && child.isAlive()) {
            child.destroy();
            if (!child.waitFor(10, TimeUnit.SECONDS)) {
                child.destroyForcibly();
                if (!child.waitFor(10, TimeUnit.SECONDS)) throw new IOException("Owned child process did not stop.");
            }
        }
    }

    private static void selfTest() throws Exception {
        if (!passed("OK (1 test)\n") || !passed("OK (97 tests)\n") ||
                passed("OK (0 tests)\n") || passed("prefix OK (1 test)\n") ||
                passed("OK (1 test)\nFAILURES!!!") || passed("OK (1 test)\nProcess crashed.")) {
            throw new AssertionError("Instrumentation classification regression.");
        }
        var bytes = "bounded-native-evidence".getBytes(StandardCharsets.UTF_8);
        var sink = new ByteArrayOutputStream();
        copyBounded(new java.io.ByteArrayInputStream(bytes), sink, bytes.length);
        if (!Arrays.equals(bytes, sink.toByteArray())) throw new AssertionError("Evidence bytes changed.");
        try {
            copyBounded(new java.io.ByteArrayInputStream(bytes), new ByteArrayOutputStream(), bytes.length - 1);
            throw new AssertionError("Evidence byte budget was not enforced.");
        } catch (IOException expected) {
            if (!expected.getMessage().contains("byte budget")) throw expected;
        }
        Map<String, String> extras = forensicArguments(List.of("videoForensics=true",
                "videoSourceInputsSha256=" + "a".repeat(64), "videoBackendProfile=api36-swiftshader-gles3"));
        if (extras.size() != 3) throw new AssertionError("Forensic arguments were not retained.");
        for (String invalid : List.of("phase=prepare", "videoForensics=false",
                "audioSourceInputsSha256=bad", "audioBackendProfile=line\nbreak")) {
            try {
                forensicArguments(List.of(invalid));
                throw new AssertionError("Unexpected forensic argument accepted.");
            } catch (IllegalArgumentException expected) {
                // Only the explicit, bounded forensic protocol may be forwarded.
            }
        }
        System.out.println("Native stability host self-test passed.");
    }
}
