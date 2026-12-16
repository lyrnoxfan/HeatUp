package com.lyrnox.heatup;

import android.content.Context;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;

public final class TorchBurner {
    private final Context context;
    private CameraManager cameraManager;
    private String torchId;
    private boolean active;

    public TorchBurner(Context context) {
        this.context = context.getApplicationContext();
    }

    public boolean start() {
        stop();
        try {
            if (cameraManager == null) {
                cameraManager = (CameraManager) context.getSystemService(Context.CAMERA_SERVICE);
            }
            if (cameraManager == null) return false;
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
            if (torchId == null) return false;
            cameraManager.setTorchMode(torchId, true);
            active = true;
        } catch (Throwable t) {
            active = false;
        }
        return active;
    }

    public void stop() {
        if (cameraManager != null && torchId != null) {
            try {
                cameraManager.setTorchMode(torchId, false);
            } catch (Throwable ignored) {
            }
        }
        active = false;
    }

    public boolean isActive() {
        return active;
    }
}
