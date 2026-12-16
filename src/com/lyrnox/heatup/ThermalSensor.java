package com.lyrnox.heatup;

public final class ThermalSensor {
    public final String id;
    public final String zonePath;
    public final String tempPath;
    public final String type;
    public final String category;
    public final String mode;
    public final boolean readable;
    public final String status;
    public final float raw;
    public final float tempC;
    public final String source;
    public final String reason;

    public ThermalSensor(String id, String zonePath, String tempPath, String type,
                         String category, String mode, boolean readable, String status,
                         float raw, float tempC, String source, String reason) {
        this.id = id;
        this.zonePath = zonePath;
        this.tempPath = tempPath;
        this.type = type == null ? "" : type;
        this.category = category == null ? ThermalClassifier.CAT_UNKNOWN : category;
        this.mode = mode == null ? "unknown" : mode;
        this.readable = readable;
        this.status = status == null ? "invalid" : status;
        this.raw = raw;
        this.tempC = tempC;
        this.source = source == null ? "" : source;
        this.reason = reason == null ? "" : reason;
    }

    public boolean isValid() {
        return "ok".equals(status) && !Float.isNaN(tempC) && !Float.isInfinite(tempC);
    }
}
