package com.lyrnox.heatup;

import android.content.Context;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;

public final class TorchBurner implements LoadModule {
    private final Context context;
    private volatile boolean requested;
    private volatile boolean active;
    private volatile String error = "";
    private CameraManager cameraManager;
    private String torchId;

    public TorchBurner(Context context) {
        this.context = context.getApplicationContext();
    }

    @Override
    public void start() {
        stop();
        requested = true;
        error = "";
        try {
            if (cameraManager == null) {
                cameraManager = (CameraManager) context.getSystemService(Context.CAMERA_SERVICE);
            }
            if (cameraManager == null) {
                error = "相机服务不可用";
                return;
            }
            if (torchId == null) {
                String fallback = null;
                for (String id : cameraManager.getCameraIdList()) {
                    CameraCharacteristics characteristics = cameraManager.getCameraCharacteristics(id);
                    Boolean hasFlash = characteristics.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                    if (hasFlash == null || !hasFlash) continue;
                    Integer facing = characteristics.get(CameraCharacteristics.LENS_FACING);
                    if (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) {
                        torchId = id;
                        break;
                    }
                    if (fallback == null) fallback = id;
                }
                if (torchId == null) torchId = fallback;
            }
            if (torchId == null) {
                error = "设备无可用闪光灯";
                return;
            }
            cameraManager.setTorchMode(torchId, true);
            active = true;
        } catch (Throwable t) {
            error = t.getClass().getSimpleName() + ": " + String.valueOf(t.getMessage());
            active = false;
        }
    }

    @Override
    public void stop() {
        if (cameraManager != null && torchId != null) {
            try {
                cameraManager.setTorchMode(torchId, false);
            } catch (Throwable ignored) {
            }
        }
        active = false;
        requested = false;
    }

    @Override
    public boolean isRequested() {
        return requested;
    }

    @Override
    public boolean isRunning() {
        return active;
    }

    @Override
    public String getName() {
        return "闪光灯";
    }

    @Override
    public String getState() {
        if (active) return STATE_RUNNING;
        if (requested && error != null && error.length() > 0) return STATE_UNAVAILABLE;
        return STATE_STOPPED;
    }

    @Override
    public String getError() {
        return error == null ? "" : error;
    }

    @Override
    public String getSummary() {
        if (active) return "闪光灯";
        if (error != null && error.length() > 0) return "不可用: " + error;
        return "停止";
    }

    public boolean isActive() {
        return active;
    }
}
