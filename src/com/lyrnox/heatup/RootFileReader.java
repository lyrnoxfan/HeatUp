package com.lyrnox.heatup;

import android.content.Context;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Read-only batch file reader via su for sysfs/proc nodes blocked by SELinux.
 * Only fixed paths discovered by DeviceInspector are read; nothing is written.
 */
public final class RootFileReader {
    private final RootController root;
    private volatile boolean availableChecked;
    private volatile boolean available;

    public RootFileReader(Context context) {
        this.root = new RootController(context.getApplicationContext());
    }

    public boolean isAvailable() {
        if (!availableChecked) {
            available = root.isRootAvailable();
            availableChecked = true;
        }
        return available;
    }

    public void resetAvailability() {
        availableChecked = false;
        available = false;
    }

    public Map<String, String> readFiles(String[] paths, int timeoutMs) {
        Map<String, String> result = new LinkedHashMap<String, String>();
        if (paths == null || paths.length == 0 || !isAvailable()) return result;
        StringBuilder cmd = new StringBuilder();
        cmd.append("for p in");
        int count = 0;
        for (String path : paths) {
            if (path == null || path.length() == 0 || path.indexOf('\n') >= 0
                    || path.indexOf('\r') >= 0) {
                continue;
            }
            String quoted = path.replace("'", "'\\''");
            cmd.append(" '").append(quoted).append("'");
            count++;
        }
        if (count == 0) return result;
        cmd.append("; do if [ -f \"$p\" ]; then echo \"@@BEGIN:$p\"; cat \"$p\" 2>/dev/null; echo; echo \"@@END:$p\"; else echo \"@@MISSING:$p\"; fi; done");
        String out = root.runReadOnly(cmd.toString(), timeoutMs);
        if (out == null || out.length() == 0) return result;
        String current = null;
        StringBuilder buffer = new StringBuilder();
        String[] lines = out.split("\\r?\\n", -1);
        for (String line : lines) {
            if (line.startsWith("@@BEGIN:")) {
                current = line.substring("@@BEGIN:".length());
                buffer.setLength(0);
            } else if (line.startsWith("@@END:")) {
                String path = line.substring("@@END:".length());
                if (current != null && current.equals(path)) {
                    result.put(current, buffer.toString());
                }
                current = null;
                buffer.setLength(0);
            } else if (line.startsWith("@@MISSING:")) {
                current = null;
                buffer.setLength(0);
            } else if (current != null) {
                if (buffer.length() > 0) buffer.append('\n');
                buffer.append(line);
            }
        }
        return result;
    }
}
