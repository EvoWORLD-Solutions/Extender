package com.android.internal.compat10;

import android.hardware.Camera;
import android.hardware.CameraInfo;
import android.hardware.CameraStatus;
import android.hardware.ICameraService;
import android.hardware.ICameraServiceListener;
import android.hardware.camera2.impl.CameraMetadataNative;
import android.os.Binder;
import android.os.IBinder;
import android.os.RemoteException;
import android.os.ServiceSpecificException;
import android.util.Log;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Paths;

/**
 * KitKat camera service for CameraManager. every camera has only old API, so Android 10 legacy layer
 * (camera2/legacy) make camera2 on android.hardware.Camera
 * @hide
 */
final class KkCamera extends ICameraService.Default {
    private final Binder mBinder = new Binder();
    private final String[] mParameters = new String[8];

    @Override public IBinder asBinder() { return mBinder; }

    @Override public int getNumberOfCameras(int type) { return Camera.getNumberOfCameras(); }

    @Override public CameraInfo getCameraInfo(int cameraId) {
        final Camera.CameraInfo in = new Camera.CameraInfo();
        try {
            Camera.getCameraInfo(cameraId, in);
        } catch (RuntimeException e) {
            throw new ServiceSpecificException(ICameraService.ERROR_ILLEGAL_ARGUMENT, e.toString());
        }
        final CameraInfo out = new CameraInfo();
        out.info = in;
        return out;
    }

    @Override public CameraStatus[] addListener(ICameraServiceListener listener) throws RemoteException {
        final CameraStatus[] all = new CameraStatus[Camera.getNumberOfCameras()];
        for (int i = 0; i < all.length; i++) {
            all[i] = new CameraStatus();
            all[i].cameraId = Integer.toString(i);
            all[i].status = ICameraServiceListener.STATUS_PRESENT;
        }
        return all;
    }

    @Override public boolean supportsCameraApi(String cameraId, int version) { return version == API_VERSION_1; }

    @Override public boolean isHiddenPhysicalCamera(String cameraId) { return false; }

    // what camera can do. from file made once on this phone, because to ask we must open the camera
    @Override public synchronized String getLegacyParameters(int cameraId) {
        if (cameraId < 0 || cameraId >= mParameters.length) {
            throw new ServiceSpecificException(ICameraService.ERROR_ILLEGAL_ARGUMENT, "no camera " + cameraId);
        }
        if (mParameters[cameraId] == null) {
            try {
                mParameters[cameraId] =
                        new String(Files.readAllBytes(Paths.get("/system/etc/compat10/camera" + cameraId + ".txt"))).trim();
            } catch (IOException e) {
                Log.w(KkServices.TAG, "no saved parameters of camera " + cameraId + ", opening it: " + e);
                Camera camera = null;
                try {
                    camera = Camera.open(cameraId);
                    mParameters[cameraId] = camera.getParameters().flatten();
                } catch (RuntimeException failed) {
                    throw new ServiceSpecificException(ICameraService.ERROR_DISCONNECTED, failed.toString());
                } finally {
                    if (camera != null) camera.release();
                }
            }
        }
        return mParameters[cameraId];
    }

    @Override public CameraMetadataNative getCameraCharacteristics(String cameraId) {
        throw new ServiceSpecificException(ICameraService.ERROR_DEPRECATED_HAL, "only the old camera API");
    }

    @Override public void setTorchMode(String cameraId, boolean enabled, IBinder client) {
        throw new ServiceSpecificException(ICameraService.ERROR_INVALID_OPERATION, "no torch switch in KitKat's camera service");
    }
}
