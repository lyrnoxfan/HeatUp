package com.lyrnox.heatup;

import android.content.Context;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.os.Handler;
import android.os.Looper;

public final class TorchBurner implements LoadModule {
    private final Context context;
    private final Handler callbackHandler = new Handler(Looper.getMainLooper());
    private volatile boolean requested;
    private volatile boolean active;
    private volatile String error = "";
    private CameraManager cameraManager;
    private String torchId;
    private boolean callbackRegistered;
    private final CameraManager.TorchCallback torchCallback = new CameraManager.TorchCallback() {
        @Override
        public void onTorchModeChanged(String cameraId, boolean enabled) {
            if (!requested || cameraId == null || torchId == null || !cameraId.equals(torchId)) return;
            active = enabled;
            if (!enabled) {
                error = "闪光灯被系统关闭";
            } else if ("闪光灯被系统关闭".equals(error)) {
                error = "";
            }
        }

        @Override
        public void onTorchModeUnavailable(String cameraId) {
            if (!requested || cameraId == null || torchId == null || !cameraId.equals(torchId)) return;
            active = false;
            error = "闪光灯不可用";
        }
    };

    public TorchBurner(Context context) {
        this.context = context.getApplicationContext();
    }

    @Override
    public synchronized void start() {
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
            if (!callbackRegistered) {
                try {
                    cameraManager.registerTorchCallback(torchCallback, callbackHandler);
                    callbackRegistered = true;
                } catch (Throwable ignored) {
                }
            }
            cameraManager.setTorchMode(torchId, true);
            active = true;
        } catch (Throwable t) {
            error = t.getClass().getSimpleName() + ": " + String.valueOf(t.getMessage());
            active = false;
        }
    }

    @Override
    public synchronized void stop() {
        if (cameraManager != null && torchId != null) {
            try {
                cameraManager.setTorchMode(torchId, false);
            } catch (Throwable ignored) {
            }
        }
        if (cameraManager != null && callbackRegistered) {
            try {
                cameraManager.unregisterTorchCallback(torchCallback);
            } catch (Throwable ignored) {
            }
            callbackRegistered = false;
        }
        active = false;
        requested = false;
        error = "";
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
        if (requested) return STATE_STARTING;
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
        if (requested) return "启动中";
        return "停止";
    }

    public boolean isActive() {
        return active;
    }
}
