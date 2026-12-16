package com.lyrnox.heatup;

import android.content.Context;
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
 * must run on a worker thread. Root denial/timeout is reported, never hidden.
 */
public final class RootController {
    public static final class Result {
        public final boolean success;
        public final boolean rootAvailable;
        public final String message;
        public final String stateFile;

        public Result(boolean success, boolean rootAvailable, String message, String stateFile) {
            this.success = success;
            this.rootAvailable = rootAvailable;
            this.message = message == null ? "" : message;
            this.stateFile = stateFile == null ? "" : stateFile;
        }
    }

    private static final class ProcessResult {
        int exitCode = -1;
        boolean timedOut;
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

    public boolean isRootAvailable() {
        Boolean cached = rootAvailableCache;
        if (cached != null) return cached.booleanValue();
        ProcessResult r = runSu("id", 6000);
        boolean ok = !r.timedOut && r.exitCode == 0 && r.output.contains("uid=0");
        rootAvailableCache = Boolean.valueOf(ok);
        return ok;
    }

    public Result apply(int appPid) {
        if (!isRootAvailable()) {
            Log.i("HeatUpRoot", "apply skipped: root unavailable");
            return new Result(false, false, "Root 未授权或不可用", "");
        }
        File script = ensureScript();
        if (script == null) {
            return new Result(false, true, "无法释放 root 脚本", "");
        }
        ProcessResult r = runSu("sh '" + script.getAbsolutePath() + "' apply " + appPid, 15000);
        if (r.timedOut) {
            Log.i("HeatUpRoot", "apply timeout");
            return new Result(false, true, "Root 命令超时", "");
        }
        if (r.exitCode != 0) {
            Log.i("HeatUpRoot", "apply failed: " + compact(r.output));
            return new Result(false, true, "Root 应用失败: " + compact(r.output), "");
        }
        String stateFile = parseValue(r.output, "STATE_FILE=");
        if (stateFile.length() > 0) {
            RootStateManager.markApplied(context, stateFile);
            String applied = parseLineStarting(r.output, "APPLIED ");
            Log.i("HeatUpRoot", "apply ok " + applied + " state=" + stateFile);
            return new Result(true, true, applied.length() > 0 ? applied : "Root 性能模式已生效", stateFile);
        }
        if (r.output.contains("NO_CHANGES")) {
            RootStateManager.clear(context);
            Log.i("HeatUpRoot", "apply no changes");
            return new Result(true, true, "Root 已授权，当前无需修改", "");
        }
        return new Result(true, true, "Root 命令完成", "");
    }

    public Result restore() {
        if (!isRootAvailable()) {
            return new Result(false, false, "Root 未授权或不可用", "");
        }
        File script = ensureScript();
        if (script == null) {
            return new Result(false, true, "无法释放 root 脚本", "");
        }
        ProcessResult r = runSu("sh '" + script.getAbsolutePath() + "' restore", 12000);
        if (r.timedOut) {
            return new Result(false, true, "Root 恢复超时", "");
        }
        if (r.exitCode != 0) {
            return new Result(false, true, "Root 恢复失败: " + compact(r.output), "");
        }
        RootStateManager.clear(context);
        Log.i("HeatUpRoot", "restore ok");
        return new Result(true, true, "Root 设置已恢复", "");
    }

    public Result recover() {
        if (!isRootAvailable()) {
            return new Result(false, false, "Root 未授权或不可用", "");
        }
        File script = ensureScript();
        if (script == null) {
            return new Result(false, true, "无法释放 root 脚本", "");
        }
        ProcessResult r = runSu("sh '" + script.getAbsolutePath() + "' recover", 12000);
        if (r.timedOut) {
            return new Result(false, true, "Root 恢复超时", "");
        }
        if (r.exitCode != 0) {
            return new Result(false, true, "Root 恢复失败: " + compact(r.output), "");
        }
        RootStateManager.clear(context);
        Log.i("HeatUpRoot", "recover ok");
        return new Result(true, true, "已恢复遗留的 Root 设置", "");
    }

    private File ensureScript() {
        File script = new File(context.getFilesDir(), "heatup_root.sh");
        InputStream in = null;
        FileOutputStream out = null;
        try {
            in = context.getAssets().open("heatup_root.sh");
            out = new FileOutputStream(script);
            byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) > 0) {
                out.write(buffer, 0, n);
            }
            out.flush();
            return script;
        } catch (Throwable t) {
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
        }
    }

    private ProcessResult runSu(String command, int timeoutMs) {
        ProcessResult result = new ProcessResult();
        Process process = null;
        try {
            ProcessBuilder pb = new ProcessBuilder("su", "-c", command);
            pb.redirectErrorStream(true);
            process = pb.start();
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
                    break;
                } catch (IllegalThreadStateException notExited) {
                    if (System.currentTimeMillis() >= deadline) {
                        result.timedOut = true;
                        try {
                            process.destroy();
                        } catch (Throwable ignored) {
                        }
                        break;
                    }
                    try {
                        Thread.sleep(50L);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        result.timedOut = true;
                        try {
                            process.destroy();
                        } catch (Throwable ignored) {
                        }
                        break;
                    }
                }
            }
            try {
                reader.join(500L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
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
            if (process != null && result.timedOut) {
                try {
                    process.destroy();
                } catch (Throwable ignored) {
                }
            }
        }
        return result;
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

    private static String compact(String text) {
        if (text == null) return "";
        String single = text.replace('\n', ' ').trim();
        return single.length() > 160 ? single.substring(0, 160) : single;
    }
}
