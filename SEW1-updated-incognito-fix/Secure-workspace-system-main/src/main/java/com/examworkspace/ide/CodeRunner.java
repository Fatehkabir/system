package com.examworkspace.ide;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Compiles and executes student code safely inside an isolated working directory
 * using hidden background processes (no console window, no foreground focus steal),
 * with hard compile/run timeouts, a 256 KB output cap, and full process-tree cancellation.
 */
public final class CodeRunner {

    public static final int DEFAULT_COMPILE_TIMEOUT_SEC = 15;
    public static final int DEFAULT_RUN_TIMEOUT_SEC = 10;
    public static final int MAX_OUTPUT_BYTES = 256 * 1024;

    private static final boolean IS_WINDOWS =
            System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");

    private static final Pattern PUBLIC_CLASS =
            Pattern.compile("\\bpublic\\s+(?:final\\s+)?class\\s+([A-Za-z_$][A-Za-z0-9_$]*)");
    private static final Pattern ANY_CLASS =
            Pattern.compile("\\bclass\\s+([A-Za-z_$][A-Za-z0-9_$]*)");

    private static final Map<CodeLanguage, Toolchain> CACHE = new ConcurrentHashMap<>();

    public record Toolchain(boolean available, String compiler, String runtime, String summary) {}

    public record RunResult(
            boolean compiled,
            boolean timedOut,
            boolean cancelled,
            int exitCode,
            long durationMs,
            String stdout,
            String stderr,
            String errorMessage) {

        public boolean succeeded() {
            return compiled && !timedOut && !cancelled && exitCode == 0 && (errorMessage == null || errorMessage.isBlank());
        }
    }

    /** Cancellable handle for an in-flight compile/run job. */
    public static final class RunHandle {
        private final AtomicBoolean cancelled = new AtomicBoolean(false);
        private final AtomicReference<Process> activeProcess = new AtomicReference<>();

        public void cancel() {
            cancelled.set(true);
            Process p = activeProcess.get();
            if (p != null) {
                killProcessTree(p);
            }
        }

        public boolean isCancelled() {
            return cancelled.get();
        }

        void attach(Process process) {
            activeProcess.set(process);
            if (cancelled.get() && process != null) {
                killProcessTree(process);
            }
        }
    }

    private CodeRunner() {
    }

    /** Detects whether the compiler/runtime for {@code language} is available on this PC. */
    public static Toolchain detect(CodeLanguage language) {
        return CACHE.computeIfAbsent(language, CodeRunner::probeToolchain);
    }

    public static void clearDetectionCache() {
        CACHE.clear();
    }

    /** Extracts the main class name from Java source code, defaulting to {@code Main}. */
    public static String resolveJavaClassName(String source) {
        if (source == null || source.isBlank()) {
            return "Main";
        }
        Matcher pub = PUBLIC_CLASS.matcher(source);
        if (pub.find()) {
            return pub.group(1);
        }
        Matcher any = ANY_CLASS.matcher(source);
        if (any.find()) {
            return any.group(1);
        }
        return "Main";
    }

    public static RunResult run(CodeLanguage language, String sourceCode, String stdinInput, Path workDir) {
        return run(language, sourceCode, stdinInput, workDir, DEFAULT_RUN_TIMEOUT_SEC, new RunHandle());
    }

    public static RunResult run(CodeLanguage language, String sourceCode, String stdinInput,
                                Path workDir, int timeoutSeconds, RunHandle handle) {
        Toolchain tc = detect(language);
        if (!tc.available()) {
            return new RunResult(false, false, false, -1, 0, "", "",
                    language.displayName() + " compiler/runtime is not installed on this PC.");
        }

        String code = sourceCode == null ? "" : sourceCode;
        String input = stdinInput == null ? "" : stdinInput;
        int runTimeout = Math.max(1, timeoutSeconds);
        Path runDir = workDir.resolve("ide-run");

        try {
            resetDirectory(runDir);
        } catch (IOException ex) {
            return new RunResult(false, false, false, -1, 0, "", "",
                    "Could not prepare workspace directory: " + ex.getMessage());
        }

        long t0 = System.currentTimeMillis();
        try {
            return switch (language) {
                case JAVA -> runJava(tc, code, input, runDir, runTimeout, handle, t0);
                case PYTHON -> runInterpreted(List.of(tc.runtime(), "-u"), "main.py", code, input, runDir,
                        Map.of("PYTHONIOENCODING", "utf-8"), runTimeout, handle, t0);
                case JAVASCRIPT -> runInterpreted(List.of(tc.runtime()), "main.js", code, input, runDir,
                        Map.of(), runTimeout, handle, t0);
                case C -> runNativeCompiled(tc.compiler(), List.of("-O2"), "main.c", code, input, runDir,
                        runTimeout, handle, t0);
                case CPP -> runNativeCompiled(tc.compiler(), List.of("-std=c++17", "-O2"), "main.cpp", code, input,
                        runDir, runTimeout, handle, t0);
            };
        } catch (Exception ex) {
            return new RunResult(false, false, handle.isCancelled(), -1,
                    System.currentTimeMillis() - t0, "", "", "Execution error: " + ex.getMessage());
        }
    }

    private static RunResult runJava(Toolchain tc, String code, String input, Path runDir,
                                     int runTimeout, RunHandle handle, long t0) throws Exception {
        String className = resolveJavaClassName(code);
        Path sourceFile = runDir.resolve(className + ".java");
        Files.writeString(sourceFile, code, StandardCharsets.UTF_8);

        ExecOut compile = exec(List.of(tc.compiler(), "-encoding", "UTF-8", sourceFile.getFileName().toString()),
                runDir, "", Map.of(), DEFAULT_COMPILE_TIMEOUT_SEC, handle);
        if (handle.isCancelled()) {
            return cancelledResult(t0);
        }
        if (compile.timedOut) {
            return new RunResult(false, true, false, -1, System.currentTimeMillis() - t0,
                    compile.stdout, compile.stderr, "Compilation timed out after " + DEFAULT_COMPILE_TIMEOUT_SEC + "s.");
        }
        if (compile.exitCode != 0) {
            return new RunResult(false, false, false, compile.exitCode, System.currentTimeMillis() - t0,
                    compile.stdout, compile.stderr, "Compilation failed.");
        }

        ExecOut run = exec(List.of(tc.runtime(), "-Xmx256m", "-Dfile.encoding=UTF-8", "-cp", ".", className),
                runDir, input, Map.of(), runTimeout, handle);
        return toRunResult(run, runTimeout, handle, t0);
    }

    private static RunResult runNativeCompiled(String compiler, List<String> flags, String fileName, String code,
                                               String input, Path runDir, int runTimeout, RunHandle handle, long t0)
            throws Exception {
        Path sourceFile = runDir.resolve(fileName);
        Files.writeString(sourceFile, code, StandardCharsets.UTF_8);
        String exeName = IS_WINDOWS ? "program.exe" : "./program";
        Path exePath = runDir.resolve(IS_WINDOWS ? "program.exe" : "program");

        var compileCmd = new java.util.ArrayList<String>();
        compileCmd.add(compiler);
        compileCmd.addAll(flags);
        compileCmd.add(fileName);
        compileCmd.add("-o");
        compileCmd.add(exePath.getFileName().toString());

        ExecOut compile = exec(compileCmd, runDir, "", Map.of(), DEFAULT_COMPILE_TIMEOUT_SEC, handle);
        if (handle.isCancelled()) {
            return cancelledResult(t0);
        }
        if (compile.timedOut) {
            return new RunResult(false, true, false, -1, System.currentTimeMillis() - t0,
                    compile.stdout, compile.stderr, "Compilation timed out after " + DEFAULT_COMPILE_TIMEOUT_SEC + "s.");
        }
        if (compile.exitCode != 0) {
            return new RunResult(false, false, false, compile.exitCode, System.currentTimeMillis() - t0,
                    compile.stdout, compile.stderr, "Compilation failed.");
        }

        ExecOut run = exec(List.of(exePath.toAbsolutePath().toString()), runDir, input, Map.of(), runTimeout, handle);
        return toRunResult(run, runTimeout, handle, t0);
    }

    private static RunResult runInterpreted(List<String> baseCmd, String fileName, String code, String input,
                                            Path runDir, Map<String, String> env, int runTimeout,
                                            RunHandle handle, long t0) throws Exception {
        Path sourceFile = runDir.resolve(fileName);
        Files.writeString(sourceFile, code, StandardCharsets.UTF_8);
        var cmd = new java.util.ArrayList<>(baseCmd);
        cmd.add(sourceFile.getFileName().toString());
        ExecOut run = exec(cmd, runDir, input, env, runTimeout, handle);
        return toRunResult(run, runTimeout, handle, t0);
    }

    private static RunResult toRunResult(ExecOut run, int timeoutSec, RunHandle handle, long t0) {
        long elapsed = System.currentTimeMillis() - t0;
        if (handle.isCancelled()) {
            return new RunResult(true, false, true, -1, elapsed, run.stdout, run.stderr, "Execution stopped by user.");
        }
        if (run.timedOut) {
            return new RunResult(true, true, false, -1, elapsed, run.stdout, run.stderr,
                    "Execution timed out after " + timeoutSec + " seconds (check for infinite loops or missing input).");
        }
        return new RunResult(true, false, false, run.exitCode, elapsed, run.stdout, run.stderr, null);
    }

    private static RunResult cancelledResult(long t0) {
        return new RunResult(false, false, true, -1, System.currentTimeMillis() - t0, "", "", "Execution stopped by user.");
    }

    private record ExecOut(int exitCode, boolean timedOut, String stdout, String stderr) {}

    private static ExecOut exec(List<String> cmd, Path workDir, String stdinText, Map<String, String> extraEnv,
                                int timeoutSeconds, RunHandle handle) throws Exception {
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(workDir.toFile());
        if (extraEnv != null && !extraEnv.isEmpty()) {
            pb.environment().putAll(extraEnv);
        }
        Process process = pb.start();
        handle.attach(process);

        BoundedCollector stdoutCollector = new BoundedCollector(process.getInputStream());
        BoundedCollector stderrCollector = new BoundedCollector(process.getErrorStream());
        Thread tOut = new Thread(stdoutCollector, "ide-stdout-reader");
        Thread tErr = new Thread(stderrCollector, "ide-stderr-reader");
        tOut.setDaemon(true);
        tErr.setDaemon(true);
        tOut.start();
        tErr.start();

        // Feed custom stdin and close cleanly so Scanner/input()/cin don't hang waiting for EOF
        Thread tIn = new Thread(() -> {
            try (OutputStream os = process.getOutputStream()) {
                if (stdinText != null && !stdinText.isEmpty()) {
                    os.write(stdinText.getBytes(StandardCharsets.UTF_8));
                    os.flush();
                }
            } catch (IOException ignored) {
            }
        }, "ide-stdin-writer");
        tIn.setDaemon(true);
        tIn.start();

        boolean finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS);
        boolean timedOut = !finished && !handle.isCancelled();
        if (!finished) {
            killProcessTree(process);
            process.waitFor(2, TimeUnit.SECONDS);
        }

        tOut.join(1000);
        tErr.join(1000);
        handle.attach(null);

        int exit = finished ? process.exitValue() : -1;
        return new ExecOut(exit, timedOut, stdoutCollector.text(), stderrCollector.text());
    }

    private static final class BoundedCollector implements Runnable {
        private final InputStream in;
        private final ByteArrayOutputStream buf = new ByteArrayOutputStream();
        private volatile boolean truncated;

        BoundedCollector(InputStream in) {
            this.in = in;
        }

        @Override
        public void run() {
            byte[] chunk = new byte[4096];
            int remaining = MAX_OUTPUT_BYTES;
            try (InputStream stream = in) {
                int read;
                while ((read = stream.read(chunk)) != -1) {
                    if (remaining > 0) {
                        int toWrite = Math.min(read, remaining);
                        buf.write(chunk, 0, toWrite);
                        remaining -= toWrite;
                        if (toWrite < read) {
                            truncated = true;
                        }
                    } else {
                        truncated = true;
                    }
                }
            } catch (IOException ignored) {
            }
        }

        String text() {
            String s = buf.toString(StandardCharsets.UTF_8);
            return truncated ? s + "\n... [output truncated at 256 KB]" : s;
        }
    }

    private static void killProcessTree(Process process) {
        try {
            process.descendants().forEach(ph -> {
                try {
                    ph.destroyForcibly();
                } catch (Throwable ignored) {
                }
            });
        } catch (Throwable ignored) {
        }
        try {
            process.destroyForcibly();
        } catch (Throwable ignored) {
        }
    }

    private static void resetDirectory(Path dir) throws IOException {
        if (Files.exists(dir)) {
            try (var stream = Files.walk(dir)) {
                stream.sorted(Comparator.reverseOrder()).forEach(p -> {
                    if (!p.equals(dir)) {
                        try {
                            Files.deleteIfExists(p);
                        } catch (IOException ignored) {
                        }
                    }
                });
            }
        } else {
            Files.createDirectories(dir);
        }
    }

    private static Toolchain probeToolchain(CodeLanguage language) {
        return switch (language) {
            case JAVA -> probeJava();
            case PYTHON -> probeSingle(List.of("python", "python3", "py"), "--version", "Python");
            case C -> probeSingle(List.of("gcc"), "--version", "GCC");
            case CPP -> probeSingle(List.of("g++"), "--version", "G++");
            case JAVASCRIPT -> probeSingle(List.of("node"), "--version", "Node.js");
        };
    }

    private static Toolchain probeJava() {
        String javaHome = System.getProperty("java.home");
        String javacName = IS_WINDOWS ? "javac.exe" : "javac";
        String javaName = IS_WINDOWS ? "java.exe" : "java";

        String javac = null;
        String java = null;
        if (javaHome != null && !javaHome.isBlank()) {
            Path homeJavac = Path.of(javaHome, "bin", javacName);
            Path homeJava = Path.of(javaHome, "bin", javaName);
            if (Files.isRegularFile(homeJavac)) javac = homeJavac.toString();
            if (Files.isRegularFile(homeJava)) java = homeJava.toString();
        }
        if (javac == null && commandWorks("javac", "-version")) javac = "javac";
        if (java == null && commandWorks("java", "-version")) java = "java";

        if (javac != null && java != null) {
            return new Toolchain(true, javac, java, "JDK Ready");
        }
        return new Toolchain(false, null, null, "JDK (javac) not found");
    }

    private static Toolchain probeSingle(List<String> candidates, String flag, String label) {
        for (String cmd : candidates) {
            if (commandWorks(cmd, flag)) {
                return new Toolchain(true, cmd, cmd, label + " Ready");
            }
        }
        return new Toolchain(false, null, null, label + " not installed");
    }

    private static boolean commandWorks(String cmd, String arg) {
        try {
            Process p = new ProcessBuilder(cmd, arg)
                    .redirectErrorStream(true)
                    .start();
            try (InputStream is = p.getInputStream()) {
                is.readAllBytes();
            }
            return p.waitFor(3, TimeUnit.SECONDS) && p.exitValue() == 0;
        } catch (Throwable ignored) {
            return false;
        }
    }
}
