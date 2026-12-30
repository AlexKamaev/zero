package app.zerohome.launcher;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.widget.Toast;

import java.util.function.Consumer;

final class QuickActions {
    static final int TORCH_PERMISSION = 2;

    private final Activity activity;
    private final CameraManager cameras;
    private final Consumer<Boolean> torchChanged;
    private String flash;
    private boolean torchOn;
    private final CameraManager.TorchCallback torchCallback = new CameraManager.TorchCallback() {
        @Override
        public void onTorchModeChanged(String cameraId, boolean enabled) {
            if (cameraId.equals(flash)) {
                torchOn = enabled;
                torchChanged.accept(enabled);
            }
        }

        @Override
        public void onTorchModeUnavailable(String cameraId) {
            onTorchModeChanged(cameraId, false);
        }
    };

    QuickActions(Activity activity, Consumer<Boolean> torchChanged) {
        this.activity = activity;
        this.torchChanged = torchChanged;
        cameras = activity.getSystemService(CameraManager.class);
        if (cameras != null) {
            findFlash();
            cameras.registerTorchCallback(torchCallback, new Handler(Looper.getMainLooper()));
        }
    }

    private void findFlash() {
        try {
            for (String id : cameras.getCameraIdList()) {
                CameraCharacteristics info = cameras.getCameraCharacteristics(id);
                if (Boolean.TRUE.equals(info.get(CameraCharacteristics.FLASH_INFO_AVAILABLE))) {
                    if (flash == null) {
                        flash = id;
                    }
                    if (Integer.valueOf(CameraCharacteristics.LENS_FACING_BACK)
                            .equals(info.get(CameraCharacteristics.LENS_FACING))) {
                        flash = id;
                        break;
                    }
                }
            }
        } catch (CameraAccessException | SecurityException unavailable) {
            flash = null;
        }
    }

    void toggleTorch() {
        if (cameras == null) {
            show(R.string.torch_unavailable);
            return;
        }
        if (flash == null) {
            findFlash();
        }
        try {
            if (flash == null) {
                show(R.string.torch_unavailable);
            } else {
                cameras.setTorchMode(flash, !torchOn);
            }
        } catch (SecurityException permission) {
            if (activity.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                activity.requestPermissions(new String[]{Manifest.permission.CAMERA}, TORCH_PERMISSION);
            } else {
                show(R.string.torch_unavailable);
            }
        } catch (CameraAccessException | IllegalArgumentException unavailable) {
            show(R.string.torch_unavailable);
        }
    }

    void openCamera() {
        launch(new Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA),
                "com.sec.android.app.camera", R.string.camera);
    }

    void openCalculator() {
        launch(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALCULATOR),
                "com.sec.android.app.popupcalculator", R.string.calculator);
    }

    void openChrome() {
        launch(null, "com.android.chrome", R.string.chrome);
    }

    void openYouTube() {
        launch(null, "com.google.android.youtube", R.string.youtube);
    }

    void openGmail() {
        launch(null, "com.google.android.gm", R.string.gmail);
    }

    void openTelegram() {
        launch(null, "org.telegram.messenger", R.string.telegram);
    }

    void openWhatsApp() {
        launch(null, "com.whatsapp", R.string.whatsapp);
    }

    void openGallery() {
        launch(null, "com.sec.android.gallery3d", R.string.gallery);
    }

    void openCalendar() {
        launch(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR),
                "com.samsung.android.calendar", R.string.calendar_app);
    }

    void openPhone() {
        launch(new Intent(Intent.ACTION_DIAL), "com.samsung.android.dialer", R.string.phone);
    }

    void openMessages() {
        launch(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MESSAGING),
                "com.google.android.apps.messaging", R.string.messages);
    }

    private void launch(Intent intent, String fallback, int label) {
        if (!tryStart(intent) && !tryStart(activity.getPackageManager().getLaunchIntentForPackage(fallback))) {
            Toast.makeText(activity, activity.getString(R.string.launch_error, activity.getString(label)),
                    Toast.LENGTH_SHORT).show();
        }
    }

    private boolean tryStart(Intent intent) {
        if (intent == null) {
            return false;
        }
        try {
            activity.startActivity(intent);
            return true;
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            return false;
        }
    }

    private void show(int text) {
        Toast.makeText(activity, text, Toast.LENGTH_SHORT).show();
    }

    void close() {
        if (cameras != null) {
            cameras.unregisterTorchCallback(torchCallback);
        }
    }
}
