package com.lyrnox.heatup;

import android.content.Context;
import android.os.Build;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;

/**
 * Executes the bundled safe root helper through su. All calls are blocking and
 * must run on a worker thread. Root denial, timeout and script errors are
 * reported to the caller and logged; recovery state is never cleared on failure.
 */
public final class RootController {
    public static final class Result {
        public final boolean success;
        public final boolean rootAvailable;
        public final String message;
        public final String stateFile;
        public final int exitCode;
        public final long durationMs;

        public Result(boolean success, boolean rootAvailable, String message, String stateFile) {
            this(success, rootAvailable, message, stateFile, success ? 0 : -1, 0L);
        }

        public Result(boolean success, boolean rootAvailable, String message, String stateFile,
                      int exitCode, long durationMs) {
            this.success = success;
            this.rootAvailable = rootAvailable;
            this.message = message == null ? "" : message;
            this.stateFile = stateFile == null ? "" : stateFile;
            this.exitCode = exitCode;
            this.durationMs = durationMs;
        }
    }

    private static final class ProcessResult {
        int exitCode = -1;
        boolean timedOut;
        long durationMs;
        String output = "";
    }

    private static volatile Boolean rootAvailableCache;
    private final Context context;

    public RootController(Context context) {
        this.context = context.getApplicationContext();
    }

    public static void resetRootCache() {
        rootAvailableCache = null;
    }

    /**
     * Runs a read-only root shell command (used by the monitor to read nodes
     * blocked for untrusted apps). Returns empty string when root is unavailable
     * or the command fails; never changes system state.
     */
    public String runReadOnly(String command, int timeoutMs) {
        if (!isRootAvailable()) return "";
        ProcessResult r = runSu(command, timeoutMs);
        if (r.timedOut || r.exitCode != 0) {
            Log.w("HeatUpRoot", "readOnly failed exit=" + r.exitCode + " timedOut=" + r.timedOut
                    + " durationMs=" + r.durationMs);
            return "";
        }
        return r.output;
    }

    public boolean isRootAvailable() {
        Boolean cached = rootAvailableCache;
        if (cached != null) return cached.booleanValue();
        ProcessResult r = runSu("id", 6000);
        boolean ok = !r.timedOut && r.exitCode == 0 && r.output.contains("uid=0");
        rootAvailableCache = Boolean.valueOf(ok);
        Log.i("HeatUpRoot", "root probe ok=" + ok + " exit=" + r.exitCode
                + " timedOut=" + r.timedOut + " durationMs=" + r.durationMs);
        return ok;
    }

    public Result apply(int appPid) {
        if (!isRootAvailable()) {
            String msg = "Root 未授权或不可用";
            RootStateManager.recordError(context, "apply_no_root", msg);
            Log.i("HeatUpRoot", "apply skipped: root unavailable");
            return new Result(false, false, msg, "");
        }
        File script = ensureScript();
        if (script == null) {
            String msg = "无法释放 root 脚本";
            RootStateManager.recordError(context, "apply_script", msg);
            return new Result(false, true, msg, "");
        }
        RootStateManager.markApplyStarted(context);
        Log.i("HeatUpRoot", "apply start pid=" + appPid + " script=" + script.getAbsolutePath());
        ProcessResult r = runSuWithLockRetry(
                "sh '" + script.getAbsolutePath() + "' apply " + appPid, 15000, "apply");
        logProcess("apply", r);
        if (r.timedOut) {
            String msg = "Root 命令超时（" + r.durationMs + "ms）";
            RootStateManager.markOperationError(context, "apply_timeout", msg);
            return new Result(false, true, msg, "", r.exitCode, r.durationMs);
        }
        if (r.exitCode != 0) {
            String msg = "Root 应用失败: " + extractError(r.output);
            RootStateManager.markOperationError(context, "apply_failed", msg);
            return new Result(false, true, msg, "", r.exitCode, r.durationMs);
        }
        String stateFile = parseValue(r.output, "STATE_FILE=");
        if (stateFile.length() > 0) {
            RootStateManager.markApplied(context, stateFile);
            String applied = parseLineStarting(r.output, "APPLIED ");
            Log.i("HeatUpRoot", "apply ok " + applied + " state=" + stateFile
                    + " durationMs=" + r.durationMs);
            return new Result(true, true,
                    applied.length() > 0 ? applied : "Root 性能模式已生效",
                    stateFile, r.exitCode, r.durationMs);
        }
        if (r.output.contains("NO_CHANGES")) {
            RootStateManager.clear(context);
            Log.i("HeatUpRoot", "apply no changes durationMs=" + r.durationMs);
            return new Result(true, true, "Root 已授权，当前无需修改", "",
                    r.exitCode, r.durationMs);
        }
        String msg = "Root 命令输出异常: " + compact(r.output, 160);
        RootStateManager.markOperationError(context, "apply_output", msg);
        Log.i("HeatUpRoot", "apply unexpected output: " + compact(r.output, 300));
        return new Result(false, true, msg, "", r.exitCode, r.durationMs);
    }

    public Result restore() {
        if (!isRootAvailable()) {
            String msg = "Root 未授权或不可用";
            RootStateManager.recordError(context, "restore_no_root", msg);
            return new Result(false, false, msg, "");
        }
        File script = ensureScript();
        if (script == null) {
            String msg = "无法释放 root 脚本";
            RootStateManager.recordError(context, "restore_script", msg);
            return new Result(false, true, msg, "");
        }
        Log.i("HeatUpRoot", "restore start");
        ProcessResult r = runSuWithLockRetry(
                "sh '" + script.getAbsolutePath() + "' restore", 12000, "restore");
        logProcess("restore", r);
        if (r.timedOut) {
            String msg = "Root 恢复超时（" + r.durationMs + "ms）";
            RootStateManager.markOperationError(context, "restore_timeout", msg);
            return new Result(false, true, msg, "", r.exitCode, r.durationMs);
        }
        if (r.exitCode != 0) {
            String msg = "Root 恢复失败: " + extractError(r.output);
            RootStateManager.markOperationError(context, "restore_failed", msg);
            return new Result(false, true, msg, "", r.exitCode, r.durationMs);
        }
        RootStateManager.clear(context);
        Log.i("HeatUpRoot", "restore ok durationMs=" + r.durationMs);
        return new Result(true, true, "Root 设置已恢复", "", r.exitCode, r.durationMs);
    }

    public Result recover() {
        if (!isRootAvailable()) {
            String msg = "Root 未授权或不可用";
            RootStateManager.recordError(context, "recover_no_root", msg);
            return new Result(false, false, msg, "");
        }
        File script = ensureScript();
        if (script == null) {
            String msg = "无法释放 root 脚本";
            RootStateManager.recordError(context, "recover_script", msg);
            return new Result(false, true, msg, "");
        }
        Log.i("HeatUpRoot", "recover start");
        ProcessResult r = runSuWithLockRetry(
                "sh '" + script.getAbsolutePath() + "' recover", 12000, "recover");
        logProcess("recover", r);
        if (r.timedOut) {
            String msg = "Root 恢复超时（" + r.durationMs + "ms）";
            RootStateManager.markOperationError(context, "recover_timeout", msg);
            return new Result(false, true, msg, "", r.exitCode, r.durationMs);
        }
        if (r.exitCode != 0) {
            String msg = "Root 恢复失败: " + extractError(r.output);
            RootStateManager.markOperationError(context, "recover_failed", msg);
            return new Result(false, true, msg, "", r.exitCode, r.durationMs);
        }
        RootStateManager.clear(context);
        Log.i("HeatUpRoot", "recover ok durationMs=" + r.durationMs);
        return new Result(true, true, "已恢复遗留的 Root 设置", "", r.exitCode, r.durationMs);
    }

    /** Writes the asset atomically so a crash cannot leave a truncated script. */
    private File ensureScript() {
        File script = new File(context.getFilesDir(), "heatup_root.sh");
        File tmp = new File(context.getFilesDir(), "heatup_root.sh.tmp");
        InputStream in = null;
        FileOutputStream out = null;
        try {
            in = context.getAssets().open("heatup_root.sh");
            out = new FileOutputStream(tmp);
            byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) > 0) {
                out.write(buffer, 0, n);
            }
            out.flush();
            try {
                out.getFD().sync();
            } catch (Throwable ignored) {
            }
            out.close();
            out = null;
            if (tmp.renameTo(script)) {
                return script;
            }
            if (script.exists()) {
                // Fallback for filesystems where rename over an existing file fails.
                script.delete();
                if (tmp.renameTo(script)) {
                    return script;
                }
            }
            Log.e("HeatUpRoot", "ensureScript rename failed");
            return null;
        } catch (Throwable t) {
            Log.e("HeatUpRoot", "ensureScript failed: " + t.getClass().getSimpleName()
                    + ": " + t.getMessage());
            return null;
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (Throwable ignored) {
                }
            }
            if (out != null) {
                try {
                    out.close();
                } catch (Throwable ignored) {
                }
            }
            if (tmp.exists() && !tmp.equals(script)) {
                tmp.delete();
            }
        }
    }

    private ProcessResult runSu(String command, int timeoutMs) {
        ProcessResult result = new ProcessResult();
        long startMs = System.currentTimeMillis();
        Process process = null;
        boolean finished = false;
        try {
            ProcessBuilder pb = new ProcessBuilder("su", "-c", command);
            pb.redirectErrorStream(true);
            process = pb.start();
            try {
                process.getOutputStream().close();
            } catch (Throwable ignored) {
            }
            final List<String> lines = new ArrayList<String>();
            final InputStream input = process.getInputStream();
            Thread reader = new Thread(new Runnable() {
                @Override
                public void run() {
                    BufferedReader br = null;
                    try {
                        br = new BufferedReader(new InputStreamReader(input));
                        String line;
                        while ((line = br.readLine()) != null) {
                            synchronized (lines) {
                                lines.add(line);
                            }
                        }
                    } catch (Throwable ignored) {
                    } finally {
                        if (br != null) {
                            try {
                                br.close();
                            } catch (Throwable ignored) {
                            }
                        }
                    }
                }
            }, "HeatRootReader");
            reader.setDaemon(true);
            reader.start();
            long deadline = System.currentTimeMillis() + timeoutMs;
            while (true) {
                try {
                    result.exitCode = process.exitValue();
                    finished = true;
                    break;
                } catch (IllegalThreadStateException notExited) {
                    if (System.currentTimeMillis() >= deadline) {
                        result.timedOut = true;
                        killProcess(process);
                        break;
                    }
                    try {
                        Thread.sleep(50L);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        result.timedOut = true;
                        killProcess(process);
                        break;
                    }
                }
            }
            try {
                reader.join(1000L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (reader.isAlive()) {
                try {
                    input.close();
                } catch (Throwable ignored) {
                }
            }
            StringBuilder sb = new StringBuilder();
            synchronized (lines) {
                for (String line : lines) {
                    if (sb.length() > 0) sb.append('\n');
                    sb.append(line);
                }
            }
            result.output = sb.toString();
        } catch (Throwable t) {
            result.output = t.getClass().getSimpleName() + ": " + String.valueOf(t.getMessage());
            result.exitCode = -1;
        } finally {
            if (process != null) {
                if (!finished) killProcess(process);
                try {
                    process.getInputStream().close();
                } catch (Throwable ignored) {
                }
                try {
                    process.getErrorStream().close();
                } catch (Throwable ignored) {
                }
                try {
                    process.getOutputStream().close();
                } catch (Throwable ignored) {
                }
            }
        }
        result.durationMs = System.currentTimeMillis() - startMs;
        return result;
    }

    /** Retries briefly when another root operation currently holds the script lock. */
    private ProcessResult runSuWithLockRetry(String command, int timeoutMs, String operation) {
        ProcessResult r = runSu(command, timeoutMs);
        int attempt = 0;
        while (!r.timedOut && r.exitCode != 0
                && r.output.contains("another root operation is running") && attempt < 4) {
            attempt++;
            Log.i("HeatUpRoot", operation + " lock busy, retry " + attempt);
            try {
                Thread.sleep(250L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            r = runSu(command, timeoutMs);
        }
        return r;
    }

    private static void killProcess(Process process) {
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                process.destroyForcibly();
            } else {
                process.destroy();
            }
        } catch (Throwable ignored) {
        }
    }

    private static void logProcess(String operation, ProcessResult r) {
        Log.i("HeatUpRoot", operation + " exit=" + r.exitCode + " timedOut=" + r.timedOut
                + " durationMs=" + r.durationMs + " output=" + compact(r.output, 400));
    }

    private static String parseValue(String output, String prefix) {
        if (output == null) return "";
        String[] lines = output.split("\\r?\\n");
        for (String line : lines) {
            if (line.startsWith(prefix)) {
                return line.substring(prefix.length()).trim();
            }
        }
        return "";
    }

    private static String parseLineStarting(String output, String prefix) {
        if (output == null) return "";
        String[] lines = output.split("\\r?\\n");
        for (String line : lines) {
            if (line.startsWith(prefix)) return line.trim();
        }
        return "";
    }

    private static String extractError(String output) {
        if (output == null) return "";
        String[] lines = output.split("\\r?\\n");
        for (String line : lines) {
            if (line.startsWith("ERROR:")) {
                String msg = line.substring("ERROR:".length()).trim();
                if (msg.length() > 0) return compact(msg, 160);
            }
        }
        return compact(output, 160);
    }

    private static String compact(String text, int max) {
        if (text == null) return "";
        String single = text.replace('\n', ' ').replace('\r', ' ').trim();
        return single.length() > max ? single.substring(0, max) : single;
    }
}
