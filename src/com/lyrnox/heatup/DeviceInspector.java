package com.lyrnox.heatup;

import android.os.Build;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Probes sysfs for CPU policies, GPU nodes and basic device identity.
 * Paths are discovered at runtime; no policy0/policy6/KGSL path is assumed.
 */
public final class DeviceInspector {
    public static final class CpuPolicy {
        public final String name;
        public final String dirPath;
        public final List<Integer> cpus;
        public final String governor;
        public final long minFreqKHz;
        public final long maxFreqKHz;
        public final long curFreqKHz;
        public final long[] availableFreqsKHz;

        CpuPolicy(String name, String dirPath, List<Integer> cpus, String governor,
                  long minFreqKHz, long maxFreqKHz, long curFreqKHz, long[] availableFreqsKHz) {
            this.name = name;
            this.dirPath = dirPath;
            this.cpus = cpus;
            this.governor = governor;
            this.minFreqKHz = minFreqKHz;
            this.maxFreqKHz = maxFreqKHz;
            this.curFreqKHz = curFreqKHz;
            this.availableFreqsKHz = availableFreqsKHz;
        }
    }

    public static final class GpuNodes {
        public final String rootPath;
        public final String freqPath;
        public final String maxFreqPath;
        public final String utilPath;
        public final String tempPath;
        public final String governorPath;
        public final String modelPath;
        public final boolean kgsl;

        GpuNodes(String rootPath, String freqPath, String maxFreqPath, String utilPath,
                 String tempPath, String governorPath, String modelPath, boolean kgsl) {
            this.rootPath = rootPath;
            this.freqPath = freqPath;
            this.maxFreqPath = maxFreqPath;
            this.utilPath = utilPath;
            this.tempPath = tempPath;
            this.governorPath = governorPath;
            this.modelPath = modelPath;
            this.kgsl = kgsl;
        }

        public boolean isAvailable() {
            return rootPath != null && ((freqPath != null && freqPath.length() > 0)
                    || (utilPath != null && utilPath.length() > 0));
        }
    }

    public final List<CpuPolicy> cpuPolicies;
    public final GpuNodes gpu;
    public final int cores;
    public final String hardware;
    public final String socModel;
    public final String kernelVersion;
    public final String androidRelease;
    public final int sdkInt;

    private DeviceInspector(List<CpuPolicy> cpuPolicies, GpuNodes gpu, int cores,
                            String hardware, String socModel, String kernelVersion,
                            String androidRelease, int sdkInt) {
        this.cpuPolicies = Collections.unmodifiableList(cpuPolicies);
        this.gpu = gpu;
        this.cores = cores;
        this.hardware = hardware;
        this.socModel = socModel;
        this.kernelVersion = kernelVersion;
        this.androidRelease = androidRelease;
        this.sdkInt = sdkInt;
    }

    public static DeviceInspector inspect() {
        List<CpuPolicy> policies = discoverCpuPolicies();
        GpuNodes gpu = discoverGpu();
        String hardware = safe(Build.HARDWARE);
        String soc = hardware;
        if (Build.VERSION.SDK_INT >= 31) {
            if (!safe(Build.SOC_MODEL).isEmpty()) soc = Build.SOC_MODEL;
            else if (!safe(Build.SOC_MANUFACTURER).isEmpty()) soc = Build.SOC_MANUFACTURER + " " + hardware;
        }
        String kernel = readFirstLine(new File("/proc/version"));
        if (kernel.isEmpty()) kernel = safe(System.getProperty("os.version"));
        return new DeviceInspector(policies, gpu, Runtime.getRuntime().availableProcessors(),
                hardware, soc, kernel, safe(Build.VERSION.RELEASE), Build.VERSION.SDK_INT);
    }

    public CpuPolicy findPolicyForCpu(int cpu) {
        for (CpuPolicy policy : cpuPolicies) {
            if (policy.cpus.contains(Integer.valueOf(cpu))) return policy;
        }
        return null;
    }

    private static List<CpuPolicy> discoverCpuPolicies() {
        List<CpuPolicy> result = new ArrayList<CpuPolicy>();
        File base = new File("/sys/devices/system/cpu/cpufreq");
        File[] children = base.listFiles();
        if (children == null) return result;
        List<File> dirs = new ArrayList<File>();
        for (File child : children) {
            if (child != null && child.isDirectory() && child.getName().startsWith("policy")) {
                dirs.add(child);
            }
        }
        Collections.sort(dirs, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return suffixNumber(a.getName()) - suffixNumber(b.getName());
            }
        });
        for (File dir : dirs) {
            List<Integer> cpus = new ArrayList<Integer>();
            String related = readFirstLine(new File(dir, "related_cpus"));
            if (related.length() > 0) {
                String[] parts = related.trim().split("\\s+");
                for (String part : parts) {
                    try {
                        cpus.add(Integer.valueOf(part));
                    } catch (Throwable ignored) {
                    }
                }
            }
            if (cpus.isEmpty()) {
                int n = suffixNumber(dir.getName());
                if (n >= 0) cpus.add(Integer.valueOf(n));
            }
            String governor = readFirstLine(new File(dir, "scaling_governor"));
            long min = readLong(new File(dir, "scaling_min_freq"));
            long max = readLong(new File(dir, "scaling_max_freq"));
            long cpuinfoMax = readLong(new File(dir, "cpuinfo_max_freq"));
            if (max <= 0L) max = cpuinfoMax;
            long cur = readLong(new File(dir, "scaling_cur_freq"));
            String avail = readFirstLine(new File(dir, "scaling_available_frequencies"));
            long[] freqs = parseFreqs(avail);
            if (max <= 0L && freqs.length > 0) max = freqs[freqs.length - 1];
            result.add(new CpuPolicy(dir.getName(), dir.getAbsolutePath(), cpus, governor,
                    min, max, cur, freqs));
        }
        return result;
    }

    private static GpuNodes discoverGpu() {
        File kgsl = new File("/sys/class/kgsl/kgsl-3d0");
        if (kgsl.isDirectory()) {
            String root = kgsl.getAbsolutePath();
            String freq = existingPath(root + "/gpuclk");
            String util = existingPath(root + "/gpu_busy_percentage");
            if (freq.length() > 0 || util.length() > 0) {
                return new GpuNodes(root, freq, existingPath(root + "/max_gpuclk"),
                        util, existingPath(root + "/temp"),
                        existingPath(root + "/devfreq/governor"),
                        existingPath(root + "/gpu_model"), true);
            }
        }
        File devfreq = new File("/sys/class/devfreq");
        File[] devfreqChildren = devfreq.listFiles();
        if (devfreqChildren != null) {
            for (File dir : devfreqChildren) {
                if (dir == null || !dir.isDirectory()) continue;
                String lower = dir.getName().toLowerCase(java.util.Locale.US);
                if (!(lower.contains("gpu") || lower.contains("kgsl")
                        || lower.contains("mali") || lower.contains("adreno"))) {
                    continue;
                }
                String root = dir.getAbsolutePath();
                String freq = existingPath(root + "/cur_freq");
                String util = firstExisting(root + "/load", root + "/gpu_load", root + "/utilisation");
                if (freq.length() > 0 || util.length() > 0) {
                    return new GpuNodes(root, freq, existingPath(root + "/max_freq"),
                            util, existingPath(root + "/temp"),
                            existingPath(root + "/governor"), "", false);
                }
            }
        }
        File kernelGpu = new File("/sys/kernel/gpu");
        if (kernelGpu.isDirectory()) {
            String root = kernelGpu.getAbsolutePath();
            String freq = firstExisting(root + "/gpu_freq", root + "/gpu_clock");
            String util = firstExisting(root + "/gpu_utilization", root + "/gpu_load");
            if (freq.length() > 0 || util.length() > 0) {
                return new GpuNodes(root, freq, firstExisting(root + "/gpu_max_clock", root + "/max_freq"),
                        util, existingPath(root + "/temp"),
                        existingPath(root + "/governor"),
                        existingPath(root + "/gpu_model"), false);
            }
        }
        return new GpuNodes(null, "", "", "", "", "", "", false);
    }

    private static String firstExisting(String... paths) {
        for (String path : paths) {
            String found = existingPath(path);
            if (found.length() > 0) return found;
        }
        return "";
    }

    private static String existingPath(String path) {
        if (path == null || path.length() == 0) return "";
        File file = new File(path);
        return file.exists() ? path : "";
    }

    public static long[] parseFreqs(String text) {
        if (text == null || text.trim().length() == 0) return new long[0];
        String[] parts = text.trim().split("\\s+");
        long[] values = new long[parts.length];
        int count = 0;
        for (String part : parts) {
            try {
                long value = Long.parseLong(part.trim());
                if (value > 0L) values[count++] = value;
            } catch (Throwable ignored) {
            }
        }
        long[] result = new long[count];
        System.arraycopy(values, 0, result, 0, count);
        java.util.Arrays.sort(result);
        return result;
    }

    private static int suffixNumber(String name) {
        int i = 0;
        while (i < name.length() && !Character.isDigit(name.charAt(i))) i++;
        if (i >= name.length()) return Integer.MAX_VALUE;
        try {
            return Integer.parseInt(name.substring(i));
        } catch (Throwable ignored) {
            return Integer.MAX_VALUE;
        }
    }

    public static String readFirstLine(File file) {
        BufferedReader reader = null;
        try {
            reader = new BufferedReader(new FileReader(file));
            String line = reader.readLine();
            return line == null ? "" : line.trim();
        } catch (Throwable ignored) {
            return "";
        } finally {
            if (reader != null) {
                try {
                    reader.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    public static long readLong(File file) {
        String text = readFirstLine(file);
        if (text.length() == 0) return -1L;
        try {
            return Long.parseLong(text.trim());
        } catch (Throwable ignored) {
            return -1L;
        }
    }

    public static float readFloat(File file) {
        String text = readFirstLine(file);
        if (text.length() == 0) return Float.NaN;
        text = text.replace("%", "").trim();
        String[] parts = text.split("\\s+");
        if (parts.length == 0) return Float.NaN;
        try {
            return Float.parseFloat(parts[0]);
        } catch (Throwable ignored) {
            return Float.NaN;
        }
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }
}
