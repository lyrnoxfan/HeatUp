package com.lyrnox.heatup;

public final class ModuleInfo {
    public final String name;
    public final boolean requested;
    public final boolean running;
    public final String state;
    public final String error;
    public final String summary;

    public ModuleInfo(String name, boolean requested, boolean running,
                      String state, String error, String summary) {
        this.name = name == null ? "" : name;
        this.requested = requested;
        this.running = running;
        this.state = state == null ? LoadModule.STATE_STOPPED : state;
        this.error = error == null ? "" : error;
        this.summary = summary == null ? "" : summary;
    }
}
