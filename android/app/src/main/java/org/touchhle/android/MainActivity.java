/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 *
 * Parts of this file are derived from SDL 2's Android project template, which
 * has a different license. Please see vendor/SDL/LICENSE.txt for details.
 */
package org.touchhle.android;

import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.res.AssetManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.system.Os;
import android.os.Bundle;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.Display;
import android.view.OrientationEventListener;
import android.content.Context;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.widget.RelativeLayout;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.graphics.Bitmap;
import android.view.PixelCopy;

import org.libsdl.app.DeadSpaceControllerManager;
import org.libsdl.app.SDLActivity;
import org.libsdl.app.SDLControllerManager;
import org.libsdl.app.SDLSurface;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * A wrapper class over SDLActivity
 */

public class MainActivity extends SDLActivity {
    private static final String TAG = "touchHLE";

    @Override
    public File getExternalFilesDir(String type) {
        if (type == null) return RuntimeStorage.dataBase(this);
        return super.getExternalFilesDir(type);
    }

    private final Runnable immersiveModeRunnable = this::applyImmersiveMode;
    private boolean showFps;
    private boolean frameBurstEnabled;
    private volatile File frameBurstDir;
    private boolean logStats;
    private int statsLogTick;
    private Handler fpsHandler;
    private TextView fpsOverlay;
    private boolean menuCounter;
    private Button rotateScreenButton;
    private OrientationEventListener orientationListener;
    private int lockedLandscapeSide;
    private int pendingLandscapeSide = -1;
    private int stableLandscapeSide = -1;
    private AlertDialog pauseDialog;
    private boolean gameProcessExitScheduled;
    private boolean manualPause;
    private ControllerGyroscope padGyro;
    static native void nativePadAngularRate(float pitch, float yaw, boolean available);
    private int pendingGamepadPauseDevice = Integer.MIN_VALUE;
    private int pendingGamepadPauseKey = KeyEvent.KEYCODE_UNKNOWN;
    private int pauseGamepadButton;

    private void clearPendingGamepadPause() {
        pendingGamepadPauseDevice = Integer.MIN_VALUE;
        pendingGamepadPauseKey = KeyEvent.KEYCODE_UNKNOWN;
    }
    private boolean activityResumed;
    private ControllerVibration padVibration;
    private GameRefreshRate gameRefreshRate;

    private int gameFrameLimit() {
        return GameRefreshPolicy.cap(getIntent().getIntExtra(
                LauncherActivity.KEY_CAP, GameRefreshPolicy.DEFAULT_CAP));
    }

    private void updateRefreshHint() {
        if (gameRefreshRate != null) {
            gameRefreshRate.setActive(activityResumed && hasWindowFocus() && !manualPause && !isFinishing());
        }
    }
    private ChapterOverlayView chapterOverlay;
    private SaveNodeMonitor saveNodeMonitor;
    private final Runnable fpsUpdateRunnable = this::updateFpsOverlay;
    /**
     * R7 automatic full-frame: ask the native presenter to derive the guest
     * frame from the real drawable instead of the emulated 3:2 panel.
     */
    private boolean fullFrame;
    /** Last safe-area insets actually reported by the system, in physical px. */
    private int[] safeInsets = new int[]{0, 0, 0, 0};

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        LauncherLanguage.initialize(this);
        HdTextLanguage.initialize(this);
        String selectedLanguage = getIntent().getStringExtra("hd_text_language");
        HdTextLanguage.forLaunch(selectedLanguage);
        LauncherLanguage.forGame(getIntent().getStringExtra("ui_language"),HdTextLanguage.selected());
        Log.i(TAG,"[DSlanguage] native="+HdTextLanguage.nativeLocale()+" pause="+(LauncherLanguage.english()?"en":"zh"));
        if (getIntent().getBooleanExtra(SaveNodeMonitor.KEY_ENABLED, false)) {
            boolean pictures = getIntent().getBooleanExtra(SaveNodeMonitor.KEY_IMAGES, true);
            saveNodeMonitor = new SaveNodeMonitor(this,
                    getIntent().getStringExtra(SaveNodeMonitor.KEY_SESSION), pictures ? this::captureSaveNodePicture : null);
            saveNodeMonitor.start();
        }
        pauseGamepadButton = GamepadBindings.parse(
                getIntent().getStringExtra(GamepadBindings.KEY))[7];
        if (getIntent().getBooleanExtra(GamepadBindings.VIBRATION, false)) {
            padVibration = new ControllerVibration();
        }
        super.onCreate(savedInstanceState);
        if (android.os.Build.VERSION.SDK_INT >= 31
                && getIntent().getBooleanExtra(LauncherActivity.KEY_AIM_GYRO, false)) {
            padGyro = new ControllerGyroscope();
        }
        lockCurrentLandscapeSide();
        int cap = gameFrameLimit();
        if (mSurface != null && GameRefreshPolicy.eligible(cap)) {
            gameRefreshRate = new GameRefreshRate(this, mSurface, cap);
        }
        frameBurstEnabled = getIntent().getBooleanExtra("dump_frames", false);
        showFps = frameBurstEnabled || getIntent().getBooleanExtra("show_fps", true);
        logStats = getIntent().getBooleanExtra("stats_log", false);
        applyImmersiveMode();
        scheduleImmersiveMode();
        if (mLayout!=null) {
            menuFocus=new MenuFocus();
            mLayout.addView(menuFocus,new RelativeLayout.LayoutParams(-1,-1));
            mLayout.addView(new OfflineIapView(this), new RelativeLayout.LayoutParams(-1,-1));
        }
        if (showFps) {
            installFpsOverlay();
        }
        if (chapterOverlayEnabled()) {
            try {
                chapterOverlay = new ChapterOverlayView(this,
                        getIntent().getBooleanExtra("viewport_stretch", false), fullFrame);
                chapterOverlay.setSafeInsets(safeInsets[0], safeInsets[1], safeInsets[2], safeInsets[3]);
                mLayout.addView(chapterOverlay, new RelativeLayout.LayoutParams(
                        RelativeLayout.LayoutParams.MATCH_PARENT, RelativeLayout.LayoutParams.MATCH_PARENT));
            } catch (RuntimeException | LinkageError error) {
                chapterOverlay = null;
                Log.e(TAG, "[DSchapter-view] unavailable; retaining original chapter display", error);
            }
        }
        installRotationConfirmation();
    }

    @Override
    protected void onStart() {
        super.onStart();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (orientationListener != null) orientationListener.enable();
        activityResumed=true;
        if (padGyro != null) padGyro.resume(this);
        if (padVibration != null) padVibration.resume(this);
        updateRefreshHint();
        if (chapterOverlay != null) { chapterOverlay.setRunning(!manualPause); }
        if (manualPause) {
            pauseNativeThread();
        } else {
            retryDeferredSurface();
        }
        scheduleImmersiveMode();
        if (showFps || logStats) {
            startFpsUpdates();
        }
    }

    @Override
    protected void onPause() {
        if (padGyro != null) padGyro.suspend();
        if (padVibration != null) padVibration.suspend();
        DeadSpaceControllerManager.releaseTriggers();
        activityResumed=false;
        updateRefreshHint();
        clearPendingGamepadPause();
        rotationObservation++;
        stableLandscapeSide = -1;
        pendingLandscapeSide = -1;
        if (rotateScreenButton != null) rotateScreenButton.setVisibility(View.GONE);
        if (chapterOverlay != null) { chapterOverlay.setRunning(false); }
        stopFpsUpdates();
        if (orientationListener != null) orientationListener.disable();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (padGyro != null) padGyro.suspend();
        if (padVibration != null) padVibration.suspend();
        if (gameRefreshRate != null) {
            gameRefreshRate.close();
            gameRefreshRate = null;
        }
        if (orientationListener != null) orientationListener.disable();
        stopFpsUpdates();
        if (pauseDialog != null) {
            pauseDialog.dismiss();
            pauseDialog = null;
        }
        scheduleGameProcessExit();
        // SDL onDestroy() sends SDL_QUIT and then waits for the native thread.
        // If our in-game pause menu still owns the native pause semaphore, that
        // thread cannot consume SDL_QUIT and the UI thread blocks in join().
        // Release the manual pause before delegating teardown to SDL.
        resumeFromMenu();
        super.onDestroy();
    }

    private int landscapeSideForRotation(int rotation) {
        return naturalLandscape
                ? (rotation == Surface.ROTATION_180 ? 1 : 0)
                : (rotation == Surface.ROTATION_270 ? 1 : 0);
    }

    private boolean naturalLandscape;
    private int rotationObservation;

    private void lockCurrentLandscapeSide() {
        Display display = getWindowManager().getDefaultDisplay();
        android.graphics.Point size = new android.graphics.Point();
        display.getSize(size);
        int rotation = display.getRotation();
        naturalLandscape = ((rotation == Surface.ROTATION_0 || rotation == Surface.ROTATION_180)
                == (size.x > size.y));
        lockedLandscapeSide = landscapeSideForRotation(display.getRotation());
        setRequestedOrientation(lockedLandscapeSide == 0
                ? ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                : ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE);
    }

    /**
     * Real drawable extent in physical pixels, landscape ordered.
     *
     * <p>Read from the actual display rather than a device table: the same APK
     * then follows an external display, a wide notch phone, a 4:3 tablet, a
     * square folded window or a foldable's continuous area with no per-device
     * code. Returns {@code null} when the system reports nothing usable, in
     * which case the native side keeps the original 3:2 frame.
     */
    private int[] measuredDrawable() {
        android.util.DisplayMetrics metrics = new android.util.DisplayMetrics();
        WindowManager manager = getWindowManager();
        if (manager == null) {
            return null;
        }
        Display display = manager.getDefaultDisplay();
        if (display == null) {
            return null;
        }
        display.getRealMetrics(metrics);
        if (metrics.widthPixels <= 0 || metrics.heightPixels <= 0) {
            return null;
        }
        return DisplayFrameGeometry.landscape(metrics.widthPixels, metrics.heightPixels);
    }

    /**
     * Hand the measured drawable and safe area to the native presenter before
     * the guest starts.
     *
     * <p>The rendered background covers the whole drawable including any sensor
     * cutout; the insets are only the region host-drawn controls stay inside, so
     * a non-drawable sensor area is never converted into an application-drawn
     * black bar.
     */
    private void configureDisplayFrame() {
        android.content.SharedPreferences preferences =
                getSharedPreferences(LauncherActivity.PREFS, MODE_PRIVATE);
        fullFrame = getIntent().hasExtra("fullframe")
                ? getIntent().getBooleanExtra("fullframe", true)
                : LaunchReview.fullFrame(preferences);
        if (getIntent().getBooleanExtra("viewport_stretch", false)) {
            // The legacy stretch mode deliberately distorts the original frame;
            // it and the automatic full-frame candidate are mutually exclusive.
            fullFrame = false;
        }
        int[] drawable = measuredDrawable();
        int[] insets = DisplaySafeArea.launch(getWindow().peekDecorView(), getWindowManager());
        safeInsets = insets;
        if (fullFrame) {
            setEnv("TOUCHHLE_DS_FULLFRAME", "1");
        } else {
            setEnv("TOUCHHLE_DS_FULLFRAME", "0");
        }
        if (drawable == null) {
            unsetEnv("TOUCHHLE_DS_FULLFRAME_DRAWABLE");
            Log.w(TAG, "[DSdisplay] no usable drawable reported; the original 3:2 frame is kept");
        } else {
            setEnv("TOUCHHLE_DS_FULLFRAME_DRAWABLE", DisplayFrameGeometry.formatDrawable(drawable[0], drawable[1]));
        }
        setEnv("TOUCHHLE_DS_SAFE_INSETS", DisplayFrameGeometry.formatInsets(insets[0], insets[1], insets[2], insets[3]));
        if (drawable != null) {
            int[] points = fullFrame ? DisplayFrameGeometry.guestPoints(drawable[0], drawable[1])
                    : new int[]{480, 320};
            int scale = Math.max(1, Math.min(8, getIntent().getIntExtra("scale_hack",
                    LaunchReview.recommendedScale(this, BuildConfig.BUNDLED_TEXTURES ? 8 : 3))));
            int[] internal = DisplayFrameGeometry.internalPixels(points, scale);
            int[] safe = DisplayFrameGeometry.safeRect(drawable[0], drawable[1],
                    insets[0], insets[1], insets[2], insets[3]);
            Log.i(TAG, "[DSdisplay] fullframe=" + fullFrame
                    + " drawable=" + drawable[0] + "x" + drawable[1]
                    + " guest=" + (points == null ? "original" : points[0] + "x" + points[1])
                    + " internal=" + internal[0] + "x" + internal[1]
                    + " scale=" + scale
                    + " safe=" + safe[2] + "x" + safe[3] + "+" + safe[0] + "+" + safe[1]
                    + " insets=" + DisplayFrameGeometry.formatInsets(insets[0], insets[1], insets[2], insets[3])
                    + " narrow=" + DisplayFrameGeometry.isNarrow(drawable[0], drawable[1]));
        }
    }

    /**
     * Place host-drawn controls (chapter/tutorial/objective/subtitle panels, the
     * FPS readout and the rotation confirmation) inside the reported safe area.
     * The guest's own rendered background is never inset.
     */
    private void applySafeArea(int left, int top, int right, int bottom) {
        safeInsets = new int[]{left, top, right, bottom};
        if (chapterOverlay != null) {
            chapterOverlay.setSafeInsets(left, top, right, bottom);
        }
        if (fpsOverlay != null && fpsOverlay.getLayoutParams() instanceof RelativeLayout.LayoutParams) {
            RelativeLayout.LayoutParams params = (RelativeLayout.LayoutParams) fpsOverlay.getLayoutParams();
            params.topMargin = dp(14) + top;
            params.rightMargin = dp(16) + right;
            fpsOverlay.setLayoutParams(params);
            placeFpsOverlay();
        }
        if (rotateScreenButton != null
                && rotateScreenButton.getLayoutParams() instanceof RelativeLayout.LayoutParams) {
            RelativeLayout.LayoutParams params =
                    (RelativeLayout.LayoutParams) rotateScreenButton.getLayoutParams();
            params.topMargin = dp(20) + top;
            params.rightMargin = dp(20) + right;
            rotateScreenButton.setLayoutParams(params);
        }
    }

    private void installRotationConfirmation() {        rotateScreenButton = new Button(this);
        rotateScreenButton.setText("↻");
        rotateScreenButton.setTextSize(24f);
        rotateScreenButton.setContentDescription("确认翻转横屏 / Confirm screen rotation");
        rotateScreenButton.setAllCaps(false);
        rotateScreenButton.setVisibility(View.GONE);
        rotateScreenButton.setOnClickListener(view -> {
            if (pendingLandscapeSide < 0 || pendingLandscapeSide == lockedLandscapeSide) return;
            lockedLandscapeSide = pendingLandscapeSide;
            pendingLandscapeSide = -1;
            stableLandscapeSide = -1;
            rotateScreenButton.setVisibility(View.GONE);
            setRequestedOrientation(lockedLandscapeSide == 0
                    ? ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                    : ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE);
        });
        RelativeLayout.LayoutParams buttonParams = new RelativeLayout.LayoutParams(dp(52), dp(52));
        buttonParams.addRule(RelativeLayout.ALIGN_PARENT_RIGHT);
        buttonParams.addRule(RelativeLayout.ALIGN_PARENT_TOP);
        buttonParams.setMargins(0, dp(20), dp(20), 0);
        mLayout.addView(rotateScreenButton, buttonParams);
        orientationListener = new OrientationEventListener(this) {
            @Override public void onOrientationChanged(int orientation) {
                int side = LandscapeRotation.side(orientation, naturalLandscape);
                if (side < 0 || side == lockedLandscapeSide) {
                    rotationObservation++;
                    pendingLandscapeSide = -1;
                    stableLandscapeSide = -1;
                    rotateScreenButton.setVisibility(View.GONE);
                    return;
                }
                if (side != stableLandscapeSide) {
                    final int observation = ++rotationObservation;
                    stableLandscapeSide = side;
                    final int observed = side;
                    rotateScreenButton.postDelayed(() -> {
                        if (activityResumed && rotationObservation == observation
                                && stableLandscapeSide == observed && lockedLandscapeSide != observed) {
                            pendingLandscapeSide = observed;
                            rotateScreenButton.setVisibility(View.VISIBLE);
                        }
                    }, 700);
                }
            }
        };
        if (!orientationListener.canDetectOrientation()) orientationListener = null;
    }

    private void scheduleGameProcessExit() {
        if (gameProcessExitScheduled) return;
        gameProcessExitScheduled = true;
        // Death Space's termination delegate can re-enter the guest scheduler
        // and never return to std::process::exit(). SDL then waits forever in
        // onDestroy(). MainActivity runs in the dedicated :game process, so
        // give the guest a short chance to flush state, then reap only that
        // process. LauncherActivity remains responsive in the default process.
        Thread exitThread = new Thread(() -> {
            try {
                Thread.sleep(2000);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            if (saveNodeMonitor != null) saveNodeMonitor.finish();
            android.os.Process.killProcess(android.os.Process.myPid());
        }, "touchHLE-game-exit");
        exitThread.setDaemon(true);
        exitThread.start();
    }

    @Override
    public void onBackPressed() {
        if (OfflineIapView.dismiss()) return;
        if (pauseDialog != null && pauseDialog.isShowing()) {
            // Let the current confirmation layer cancel. Never create a second
            // dialog while the current layer owns the back action.
            pauseDialog.cancel();
            return;
        }
        pauseForMenu();
        // System Back is the host return path. Start owns the in-game pause
        // page and is handled separately in handleGamepadPause().
        confirmReturnToLauncher();
    }

    private void noteActivePad(int deviceId) {
        if (!activityResumed || manualPause || !hasWindowFocus() || menuFocus == null) return;
        if (padGyro != null) padGyro.select(deviceId);
        if (padVibration != null && padVibration.select(deviceId)) {
            // Drop any pulse queued for the previous device and wake the
            // existing foreground menu timer. No dedicated polling thread.
            nativeTakePadPulse();
            menuFocus.removeCallbacks(menuFocus);
            menuFocus.post(menuFocus);
        }
    }

    @Override
    public boolean dispatchGenericMotionEvent(android.view.MotionEvent event) {
        if ((padVibration != null || padGyro != null) && event.isFromSource(android.view.InputDevice.SOURCE_JOYSTICK)
                && event.getActionMasked() == android.view.MotionEvent.ACTION_MOVE
                && (Math.abs(event.getX()) >= 0.25f || Math.abs(event.getY()) >= 0.25f
                || Math.abs(event.getAxisValue(android.view.MotionEvent.AXIS_Z)) >= 0.25f
                || Math.abs(event.getAxisValue(android.view.MotionEvent.AXIS_RZ)) >= 0.25f
                || event.getAxisValue(android.view.MotionEvent.AXIS_LTRIGGER) > 0.25f
                || event.getAxisValue(android.view.MotionEvent.AXIS_RTRIGGER) > 0.25f
                || event.getAxisValue(android.view.MotionEvent.AXIS_GAS) > 0.25f
                || event.getAxisValue(android.view.MotionEvent.AXIS_BRAKE) > 0.25f)) {
            noteActivePad(event.getDeviceId());
        }
        return super.dispatchGenericMotionEvent(event);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if ((padVibration != null || padGyro != null) && event.getAction() == KeyEvent.ACTION_DOWN
                && GamepadInput.isGamepad(event)) {
            noteActivePad(event.getDeviceId());
        }
        int button = GamepadInput.button(event);
        if (handlePauseDialogGamepad(event, button)) return true;
        if (DeadSpaceControllerManager.handleDpadKey(event)) return true;
        if (button == 7) {
            // Select/Back is the host-level return action. Start is reserved
            // for the in-game pause page. Keeping these paths separate avoids
            // one physical button both pausing the guest and returning through
            // the Android launcher layer.
            if (event.getAction() == KeyEvent.ACTION_UP && event.getRepeatCount() == 0) {
                if (OfflineIapView.dismiss()) return true;
                if (pauseDialog != null && pauseDialog.isShowing()) pauseDialog.cancel();
                else {
                    pauseForMenu();
                    confirmReturnToLauncher();
                }
            }
            return true;
        }
        if (handleGamepadPause(event, button) || DeadSpaceControllerManager.handleTriggerKey(event)) return true;
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK) {
            if (event.getAction() == KeyEvent.ACTION_UP
                    && event.getRepeatCount() == 0) {
                onBackPressed();
            }
            return true;
        }
        // Some Bluetooth stacks deliver face/shoulder buttons through the
        // Activity dispatch path while the SDL surface has temporarily lost
        // Android focus.  Forward those physical controller events directly
        // to SDL once.  This keeps A available to the Rust frontend scanner
        // (CARD_* / BTN_OK / BTN_CONTINUE) and to normal gameplay, without
        // turning touchscreen or keyboard input into a controller action.
        if (forwardGamepadButtonToSdl(event, button)) return true;
        return super.dispatchKeyEvent(event);
    }

    private boolean forwardGamepadButtonToSdl(KeyEvent event, int button) {
        if (mSurface == null || !GamepadInput.isGamepad(event)) return false;
        switch (event.getKeyCode()) {
            case KeyEvent.KEYCODE_BUTTON_A:
            case KeyEvent.KEYCODE_BUTTON_B:
            case KeyEvent.KEYCODE_BUTTON_X:
            case KeyEvent.KEYCODE_BUTTON_Y:
            case KeyEvent.KEYCODE_BUTTON_L1:
            case KeyEvent.KEYCODE_BUTTON_R1:
            case KeyEvent.KEYCODE_BUTTON_THUMBL:
            case KeyEvent.KEYCODE_BUTTON_THUMBR:
                break;
            default:
                return false;
        }
        if (button < 0) return false;
        if (event.getAction() != KeyEvent.ACTION_DOWN && event.getAction() != KeyEvent.ACTION_UP) return false;
        if (event.getRepeatCount() > 0) return true;
        // Bypass the View focus chain first.  SDL's normal helper checks
        // isDeviceSDLJoystick() before it forwards the event, and that check
        // can briefly be false during a Bluetooth reconnect or Activity
        // focus transition even though the fixed controller adapter is ready.
        int nativeResult = event.getAction() == KeyEvent.ACTION_DOWN
                ? SDLControllerManager.onNativePadDown(event.getDeviceId(), event.getKeyCode())
                : SDLControllerManager.onNativePadUp(event.getDeviceId(), event.getKeyCode());
        boolean handled = nativeResult == 0;
        if (!handled) {
            handled = SDLActivity.handleKeyEvent(mSurface, event.getKeyCode(), event, null);
        }
        if (handled && event.getAction() == KeyEvent.ACTION_DOWN
                && event.getRepeatCount() == 0) {
            Log.i(TAG, "[DSpad] direct SDL button=" + button
                    + " key=" + event.getKeyCode());
        }
        return handled;
    }

    private boolean handlePauseDialogGamepad(KeyEvent event, int button) {
        boolean dpad = event.getKeyCode() == KeyEvent.KEYCODE_DPAD_UP
                || event.getKeyCode() == KeyEvent.KEYCODE_DPAD_DOWN
                || event.getKeyCode() == KeyEvent.KEYCODE_DPAD_LEFT
                || event.getKeyCode() == KeyEvent.KEYCODE_DPAD_RIGHT;
        if (pauseDialog == null || !pauseDialog.isShowing()
                || (button < 0 && !(dpad && GamepadInput.isGamepad(event)))) return false;
        if (event.getAction() != KeyEvent.ACTION_DOWN && event.getAction() != KeyEvent.ACTION_UP) return true;
        if (event.getRepeatCount() > 0) return true;
        if (button == 0) { // A confirms the focused pause/confirmation control.
            if (event.getAction() == KeyEvent.ACTION_UP) {
                View focused = pauseDialog.getWindow() == null ? null
                        : pauseDialog.getWindow().getDecorView().findFocus();
                if (focused instanceof Button && focused.isShown() && focused.isEnabled()) {
                    focused.performClick();
                }
            }
            return true;
        }
        if (button == 1 || button == 7) { // B / Select cancels the current layer.
            if (event.getAction() == KeyEvent.ACTION_UP) pauseDialog.cancel();
            return true;
        }
        int direction = 0;
        switch (event.getKeyCode()) {
            case KeyEvent.KEYCODE_DPAD_UP: direction = View.FOCUS_UP; break;
            case KeyEvent.KEYCODE_DPAD_DOWN: direction = View.FOCUS_DOWN; break;
            case KeyEvent.KEYCODE_DPAD_LEFT: direction = View.FOCUS_LEFT; break;
            case KeyEvent.KEYCODE_DPAD_RIGHT: direction = View.FOCUS_RIGHT; break;
            default: break;
        }
        if (direction != 0 && event.getAction() == KeyEvent.ACTION_DOWN) {
            View focus = pauseDialog.getWindow() == null ? null
                    : pauseDialog.getWindow().getDecorView().findFocus();
            View next = focus == null ? null : focus.focusSearch(direction);
            if (next == null || !next.isFocusable() || !next.isShown()) {
                ArrayList<View> controls = new ArrayList<>();
                if (pauseDialog.getWindow() != null) {
                    collectPauseControls(pauseDialog.getWindow().getDecorView(), controls);
                }
                int index = focus == null ? -1 : controls.indexOf(focus);
                boolean forward = direction == View.FOCUS_DOWN || direction == View.FOCUS_RIGHT;
                if (!controls.isEmpty()) {
                    if (index < 0) index = forward ? -1 : controls.size();
                    int candidate = forward ? index + 1 : index - 1;
                    if (candidate >= 0 && candidate < controls.size()) next = controls.get(candidate);
                }
            }
            if (next != null && next.isFocusable()) next.requestFocus();
            return true;
        }
        return direction != 0;
    }

    private void collectPauseControls(View view, List<View> controls) {
        if (view instanceof Button && view.isShown() && view.isFocusable()) controls.add(view);
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                collectPauseControls(group.getChildAt(i), controls);
            }
        }
    }

    private boolean handleGamepadPause(KeyEvent event, int button) {
        if (button != pauseGamepadButton) return false;
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
            pendingGamepadPauseDevice = event.getDeviceId();
            pendingGamepadPauseKey = event.getKeyCode();
        } else if (event.getAction() == KeyEvent.ACTION_UP
                && pendingGamepadPauseDevice == event.getDeviceId()
                && pendingGamepadPauseKey == event.getKeyCode()) {
            clearPendingGamepadPause();
            if (!event.isCanceled()) {
                if (pauseDialog != null && pauseDialog.isShowing()) pauseDialog.cancel();
                else nativeRequestGamepadPause();
            }
        }
        return true;
    }

    // SDL can receive the final landscape size before Android finishes updating
    // getRequestedOrientation(). It then skips that callback and leaves its
    // resume gate closed indefinitely, even after a game menu is dismissed.
    private final class GameSurface extends SDLSurface {
        private SurfaceHolder deferredHolder;
        private Surface deferredSurface;
        private int deferredFormat, deferredWidth, deferredHeight;

        GameSurface(Context context) {
            super(context);
        }

        private void clearDeferred() {
            deferredHolder = null;
            deferredSurface = null;
        }

        @Override
        public void surfaceCreated(SurfaceHolder holder) {
            clearDeferred();
            super.surfaceCreated(holder);
        }

        @Override
        public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
            clearDeferred();
            super.surfaceChanged(holder, format, width, height);
            if (!mIsSurfaceReady && width > height && height > 0 && holder.getSurface().isValid()) {
                deferredHolder = holder;
                deferredFormat = format;
                deferredWidth = width;
                deferredHeight = height;
                deferredSurface = holder.getSurface();
                Log.i(TAG, "[DSsurface] deferred landscape " + width + "x" + height
                        + " requested=" + getRequestedOrientation());
                post(this::retryDeferredLandscape);
            }
        }

        @Override
        public void surfaceDestroyed(SurfaceHolder holder) {
            clearDeferred();
            super.surfaceDestroyed(holder);
        }

        void retryDeferredLandscape() {
            SurfaceHolder holder = deferredHolder;
            if (holder == null || mSurface != this || holder != getHolder() || mIsSurfaceReady
                    || !activityResumed || manualPause || !hasWindowFocus()
                    || isFinishing() || isDestroyed() || !isAttachedToWindow()) return;
            Surface surface = holder.getSurface();
            if (surface != deferredSurface || !surface.isValid()) return;
            android.graphics.Rect frame = holder.getSurfaceFrame();
            if (frame.width() != deferredWidth || frame.height() != deferredHeight) return;
            int orientation = getRequestedOrientation();
            if (orientation != ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                    && orientation != ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
                    && orientation != ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE) return;

            // Let SDL validate the same live surface and apply its normal focus,
            // lifecycle and semaphore checks. Never force readiness or nativeResume.
            clearDeferred();
            super.surfaceChanged(holder, deferredFormat, deferredWidth, deferredHeight);
            Log.i(TAG, "[DSsurface] retried landscape ready=" + mIsSurfaceReady);
        }
    }

    @Override
    protected SDLSurface createSDLSurface(Context context) {
        return new GameSurface(context);
    }

    private void retryDeferredSurface() {
        if (mSurface instanceof GameSurface) ((GameSurface) mSurface).retryDeferredLandscape();
    }

    private void pauseForMenu() {
        if (!manualPause) {
            nativePrepareCaptionMenu();
            manualPause = true;
            if (padGyro != null) padGyro.clear();
            if (padVibration != null) padVibration.clear();
            updateRefreshHint();
            if (chapterOverlay != null) { chapterOverlay.setRunning(false); }
            pauseNativeThread();
        }
    }

    private void resumeFromMenu() {
        if (manualPause) {
            nativeResumeCaptionMenu();
            manualPause = false;
            updateRefreshHint();
            if (chapterOverlay != null) { chapterOverlay.setRunning(true); }
            resumeNativeThread();
            retryDeferredSurface();
        }
    }

    private void showPauseMenu() {
        // Keep Resume reachable outside the scrolling body on short landscape windows.
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.VERTICAL);
        controls.setPadding(dp(16), 0, dp(16), dp(8));
        scroll.addView(controls);
        TextView credits = new TextView(this);
        credits.setText(LauncherLanguage.text(
                "DeadSpaceMobile-Restored\n基于 touchHLE 与 HyperHLE\n项目开发：SomJs\n特别感谢：lxyun_2（腹黑小喵）、MisakaCharlotte（是的呀啊）、特洛克·洛克莱斯、天雷本雷、豆沙包里有磁\n死亡空间贴吧汉化组：https://tieba.baidu.com/wxf/341915?kw=%E6%AD%BB%E4%BA%A1%E7%A9%BA%E9%97%B4&fr=sharewise\nSomJs · Bilibili：https://space.bilibili.com/34237026\n问题反馈 / Bug reports：https://github.com/SomJsA/DeadSpaceMobile-Restored/issues",
                "DeadSpaceMobile-Restored\nBuilt on touchHLE and HyperHLE\nDevelopment: SomJs\nThanks: lxyun_2, MisakaCharlotte, Trok-Lockles, Tianlei Benlei, Dou Sha Bao\nDead Space Tieba translation team: https://tieba.baidu.com/wxf/341915?kw=%E6%AD%BB%E4%BA%A1%E7%A9%BA%E9%97%B4&fr=sharewise\nSomJs · Bilibili: https://space.bilibili.com/34237026\nBug reports: https://github.com/SomJsA/DeadSpaceMobile-Restored/issues"));
        credits.setTextSize(10);
        credits.setTextColor(Color.LTGRAY);
        credits.setPadding(dp(12), dp(8), dp(12), dp(10));
        credits.setVisibility(android.view.View.GONE);
        android.widget.Button subtitleSettings = new android.widget.Button(this);
        subtitleSettings.setText(LauncherLanguage.text("字幕显示设置 · 位置 / 字号 / 颜色 / 透明度","Subtitle display · position / size / colour / opacity"));
        subtitleSettings.setOnClickListener(view -> {
            AlertDialog settings = chapterOverlay == null ? null : chapterOverlay.subtitleSettings(this::showPauseMenu);
            if (settings != null) { showTrackedPauseDialog(settings); }
            else { Toast.makeText(this, LauncherLanguage.text("高清字幕组件未启用","HD subtitles are not enabled"), Toast.LENGTH_SHORT).show(); }
        });
        if (chapterOverlay != null) controls.addView(subtitleSettings);
        controls.addView(pauseAction(LauncherLanguage.text("返回启动器", "Return to launcher"),
                this::confirmReturnToLauncher));
        controls.addView(pauseAction(LauncherLanguage.text("退出游戏", "Exit game"), this::confirmExitGame));
        if (saveNodeMonitor != null) {
            LinearLayout panel = new LinearLayout(this); panel.setPadding(dp(20), dp(4), dp(20), dp(4));
            Button mark = new Button(this); mark.setText(LauncherLanguage.text("标记最近一次游戏存档","Mark latest game save"));
            mark.setOnClickListener(v -> {
                EditText label = new EditText(this); label.setHint(LauncherLanguage.text("例如：第二章电梯前","Example: before the Chapter 2 elevator"));
                label.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(120)});
                new AlertDialog.Builder(this).setTitle(LauncherLanguage.text("给已有存档打标签","Label an existing save")).setMessage(LauncherLanguage.text("标签对应最近写入的游戏存档。","The label is attached to the most recently written game save."))
                        .setView(label).setPositiveButton(LauncherLanguage.text("保存标签","Save label"), (d, which) -> saveNodeMonitor.mark(label.getText().toString(), (node, error) ->
                                runOnUiThread(() -> Toast.makeText(this, error == null ? LauncherLanguage.text("已归档并标记最近游戏存档","Latest game save archived and labeled") : LauncherLanguage.text("标记失败：","Label failed: ") + error.getMessage(), Toast.LENGTH_LONG).show())))
                        .setNegativeButton(LauncherLanguage.text("取消","Cancel"), null).show();
            });
            panel.addView(mark); controls.addView(panel);
        }
        controls.addView(pauseAction(LauncherLanguage.text("关于 DeadSpaceMobile-Restored", "About DeadSpaceMobile-Restored"),
                () -> credits.setVisibility(credits.getVisibility() == android.view.View.VISIBLE
                        ? android.view.View.GONE : android.view.View.VISIBLE)));
        controls.addView(credits);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(LauncherLanguage.text("游戏已暂停","Game paused"))
                .setView(scroll)
                .setPositiveButton(LauncherLanguage.text("继续游戏","Resume game"), (d, which) -> resumeFromMenu())
                .setOnCancelListener(d -> resumeFromMenu())
                .create();
        showTrackedPauseDialog(dialog);
    }

    private Button pauseAction(String label, Runnable action) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setMinHeight(dp(48));
        button.setFocusable(true);
        button.setFocusableInTouchMode(true);
        button.setOnClickListener(v -> action.run());
        return button;
    }

    private void captureSaveNodePicture(File node, SaveNodeArchive archive) {
        runOnUiThread(() -> {
            if (Build.VERSION.SDK_INT < 26 || mSurface == null || mSurface.getWidth() <= 0 || mSurface.getHeight() <= 0 || isFinishing()) {
                recordNodePicture(node, archive, null, "surface-unavailable"); return;
            }
            double scale = Math.min(1.0, 960.0 / Math.max(mSurface.getWidth(), mSurface.getHeight()));
            Bitmap bitmap = Bitmap.createBitmap(Math.max(1, (int) (mSurface.getWidth() * scale)),
                    Math.max(1, (int) (mSurface.getHeight() * scale)), Bitmap.Config.ARGB_8888);
            try {
                PixelCopy.request(mSurface, bitmap, result -> {
                    if (result == PixelCopy.SUCCESS) recordNodePicture(node, archive, bitmap, "post-save-observation");
                    else { bitmap.recycle(); recordNodePicture(node, archive, null, "pixel-copy-error-" + result); }
                }, new Handler(Looper.getMainLooper()));
            } catch (Exception error) { bitmap.recycle(); recordNodePicture(node, archive, null, "pixel-copy-unavailable"); }
        });
    }

    private void recordNodePicture(File node, SaveNodeArchive archive, Bitmap bitmap, String status) {
        Thread writer = new Thread(() -> {
            try {
                if (bitmap != null) {
                    File image = new File(node, "thumbnail.jpg");
                    try (FileOutputStream output = new FileOutputStream(image)) {
                        if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 82, output)) throw new IOException("Could not encode node image");
                        output.getFD().sync();
                    }
                }
                archive.attachment(node, bitmap == null ? null : "thumbnail.jpg", status);
            } catch (Exception error) { Log.w(TAG, "Save node picture unavailable", error); }
            finally { if (bitmap != null) bitmap.recycle(); }
        }, "save-node-picture");
        writer.setDaemon(true); writer.start();
    }

    private void confirmExitGame() {
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(LauncherLanguage.text("退出游戏？","Exit game?"))
                .setMessage(LauncherLanguage.text("未写入存档的进度可能丢失。确认退出到桌面？","Unsaved progress may be lost. Exit to the home screen?"))
                .setPositiveButton(LauncherLanguage.text("退出","Exit"), (d, which) -> {
                    resumeFromMenu();
                    nativeSendQuit();
                    finish();
                })
                .setNegativeButton(LauncherLanguage.text("取消","Cancel"), (d, which) -> showPauseMenu())
                .setOnCancelListener(d -> showPauseMenu())
                .create();
        showTrackedPauseDialog(dialog);
    }

    private void confirmReturnToLauncher() {
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(LauncherLanguage.text("返回启动器？","Return to launcher?"))
                .setMessage(LauncherLanguage.text("未写入存档的进度可能丢失。确认结束当前游戏并返回启动器？","Unsaved progress may be lost. End this game and return to the launcher?"))
                .setPositiveButton(LauncherLanguage.text("返回启动器","Return to launcher"), (d, which) -> returnToLauncher())
                .setNeutralButton(LauncherLanguage.text("暂停选项","Pause options"), (d, which) -> showPauseMenu())
                .setNegativeButton(LauncherLanguage.text("取消","Cancel"), (d, which) -> resumeFromMenu())
                .setOnCancelListener(d -> resumeFromMenu())
                .create();
        showTrackedPauseDialog(dialog);
    }

    private void showTrackedPauseDialog(AlertDialog dialog) {
        AlertDialog previous = pauseDialog;
        pauseDialog = dialog;
        if (previous != null && previous.isShowing()) {
            // dismiss does not invoke the cancellation listener or resume the
            // game while moving between the pause and confirmation layers.
            previous.dismiss();
        }
        dialog.setOnDismissListener(d -> {
            if (pauseDialog == dialog) {
                pauseDialog = null;
            }
        });
        dialog.setOnShowListener(d -> {
            Button positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            if (positive != null) {
                positive.setFocusable(true);
                positive.setFocusableInTouchMode(true);
                positive.requestFocus();
            }
            if (dialog.getWindow() != null) {
                dialog.getWindow().getDecorView().setFocusableInTouchMode(true);
            }
        });
        dialog.setOnKeyListener((window, code, event) ->
                handlePauseDialogGamepad(event, GamepadInput.button(event))
                        || handleGamepadPause(event, GamepadInput.button(event)));
        dialog.setCanceledOnTouchOutside(false);
        dialog.show();
        // Some Android releases invoke the OnShowListener before the button
        // hierarchy has acquired focus. Apply the same default once more after
        // show so A/Start always has a deterministic target.
        Button positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        if (positive != null && dialog.getWindow() != null
                && dialog.getWindow().getDecorView().findFocus() == null) {
            positive.setFocusable(true);
            positive.setFocusableInTouchMode(true);
            positive.requestFocus();
        }
    }

    private void returnToLauncher() {
        resumeFromMenu();
        // Begin the existing SDL shutdown before the launcher is visible.
        // onDestroy can run later when the next Activity is already open.
        if (!SDLActivity.mBrokenLibraries && SDLActivity.mSDLThread != null) {
            SDLActivity.nativeSendQuit();
        }
        scheduleGameProcessExit();
        startActivity(new Intent(this, LauncherActivity.class));
        finish();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        if (!hasFocus && padGyro != null) padGyro.clear();
        if (!hasFocus && padVibration != null) padVibration.clear();
        if (!hasFocus) DeadSpaceControllerManager.releaseTriggers();
        super.onWindowFocusChanged(hasFocus);
        updateRefreshHint();
        if (hasFocus) {
            retryDeferredSurface();
            scheduleImmersiveMode();
        }
    }

    @Override
    public void onSystemUiVisibilityChange(int visibility) {
        super.onSystemUiVisibilityChange(visibility);
        if ((visibility & View.SYSTEM_UI_FLAG_FULLSCREEN) == 0) {
            scheduleImmersiveMode();
        }
    }

    /**
     * SDL asks Android for a non-fullscreen window after the activity's first
     * immersive-mode pass. Re-assert after the decor view is attached and once
     * more after the native window settles, otherwise Android 15 leaves the
     * status bar visible on top of the game.
     */
    private void scheduleImmersiveMode() {
        View decor = getWindow().getDecorView();
        decor.removeCallbacks(immersiveModeRunnable);
        decor.post(immersiveModeRunnable);
        decor.postDelayed(immersiveModeRunnable, 250);
        decor.postDelayed(immersiveModeRunnable, 1000);
        decor.postDelayed(immersiveModeRunnable, 2000);
    }

    @SuppressWarnings("deprecation")
    private void applyImmersiveMode() {
        Window window = getWindow();
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_FULLSCREEN);
        window.clearFlags(WindowManager.LayoutParams.FLAG_FORCE_NOT_FULLSCREEN);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            WindowManager.LayoutParams attributes = window.getAttributes();
            attributes.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            window.setAttributes(attributes);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false);
            WindowInsetsController controller = window.getInsetsController();
            if (controller != null) {
                controller.hide(WindowInsets.Type.systemBars());
                controller.setSystemBarsBehavior(
                        WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        }
        View decor = window.getDecorView();
        decor.setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        decor.requestApplyInsets();
        // Re-read the live safe area after every immersive-mode pass: rotation
        // between the two landscape sides moves the cutout, and API 30+ reports
        // a foldable hinge here too.
        int[] insets = DisplaySafeArea.live(decor, getWindowManager());
        applySafeArea(insets[0], insets[1], insets[2], insets[3]);
    }
    private static final String BUNDLED_IPA_ASSET = "touchHLE_bundled/DeadSpace.ipa";
    private static final String BUNDLED_IPA_ID_ASSET = "touchHLE_bundled/bundle.id";
    private static final String BUNDLED_TEXTURE_ASSET = "touchHLE_textures";

    private boolean chapterOverlayEnabled() {
        return getIntent().getBooleanExtra("overlay_enabled", getIntent().getBooleanExtra("chapter_overlay",
                true));
    }

    @Override
    protected String[] getLibraries() {
        return new String[]{
            "SDL2",
            "touchHLE"
        };
    }

    /**
     * The Android release carries its game payload inside the APK. Copy it
     * once to the app's external files directory, then hand the absolute path
     * to touchHLE so the normal iOS bundle/IPA loader opens it directly.
     */
    @Override
    protected String[] getArguments() {
        DeadSpaceControllerManager.install();
        try {RuntimeStorage.checkConfiguration(this);}
        catch(IOException error){runOnUiThread(()->{Toast.makeText(this,error.getMessage(),Toast.LENGTH_LONG).show();finish();});return new String[]{"--help"};}
        try {
            prepareChapterTestSaveSeed();
            File ipa = null;
            String requestedIpaPath = getIntent().getStringExtra("ipa_path");
            if (requestedIpaPath != null && !requestedIpaPath.trim().isEmpty()) {
                File requestedIpa = new File(requestedIpaPath);
                if (requestedIpa.isFile() && requestedIpa.canRead()) {
                    ipa = requestedIpa;
                    Log.i(TAG, "Launching IPA from explicit path: " + ipa.getAbsolutePath());
                } else {
                    Log.w(TAG, "Ignoring unreadable IPA path: " + requestedIpaPath);
                }
            }
            if (ipa == null) {
                ipa = ensureBundledIpaCopied();
            }
            if (ipa != null) {
                Log.i(TAG, "Launching IPA: " + ipa.getAbsolutePath());
                // Dead Space ships Simplified Chinese assets as CHS_CN. Android reports
                // the region language as bare "zh"; provide explicit BCP-47 tags so
                // the game selects the Chinese string table on a fresh profile.
                int scale = getIntent().getIntExtra("scale_hack", LaunchReview.recommendedScale(this, BuildConfig.BUNDLED_TEXTURES ? 8 : 3));
                scale = Math.max(1, Math.min(8, scale));
                int fpsCap = gameFrameLimit();
                boolean debugLogs = getIntent().getBooleanExtra("debug_logs", false);
                boolean dumpFrames = getIntent().getBooleanExtra("dump_frames", false);
                boolean pcCompat = getIntent().getBooleanExtra("pc_compat", true);
                boolean fastPresent = getIntent().getBooleanExtra(
                        "fast_present", BuildConfig.FAST_PRESENT);
                boolean skipReadback = getIntent().getBooleanExtra("skip_readback", false);
                boolean gpuPresentCopy = getIntent().getBooleanExtra("gpu_present_copy", false);
                boolean bundledTextures = getIntent().getBooleanExtra("bundled_textures", BuildConfig.BUNDLED_TEXTURES);
                File bundledTextureDir = null;
                int markerTier = getIntent().getIntExtra(MarkerTextures.KEY, 0);
                if (markerTier != 0) {
                    bundledTextureDir = MarkerTextures.tier(getFilesDir(), markerTier);
                    if (bundledTextureDir == null) throw new IOException(LauncherLanguage.text(
                            "纹理不完整。请选择原版或重新导入 vandal.marker。", "Textures missing. Choose Original or re-import vandal.marker."));
                    android.util.Log.i("touchHLE", "[DSmarker] tier=" + markerTier);
                } else if (bundledTextures) {
                    bundledTextureDir = ensureBundledTexturesCopied();
                    android.util.Log.i("touchHLE", "[DSresources] runtime uses managed HD textures dir="
                            + bundledTextureDir.getAbsolutePath() + " variant=" + BuildConfig.PACKAGE_VARIANT);
                }
                int fsrMode = getIntent().getIntExtra("present_fsr", 0);
                boolean aaEnabled = getIntent().getBooleanExtra("aa", false);
                boolean stretchViewport = getIntent().getBooleanExtra("viewport_stretch", false);
                int sharpenTenths = getIntent().getIntExtra("present_sharpen", 0);
                boolean safeBlackFloor = getIntent().getBooleanExtra("safe_black_floor", false);
                int safeBlackGray = Math.max(0, Math.min(160,
                        getIntent().getIntExtra("safe_black_gray", 75)));
                boolean fsr3AhbProbe = getIntent().getBooleanExtra("fsr3_ahb_probe", false);
                boolean fsr3Force = getIntent().getBooleanExtra("fsr3_force", false);
                boolean fsr3FrameGeneration = getIntent().getBooleanExtra("fsr3_fg", false);
                boolean fsr3RealDepth = getIntent().getBooleanExtra("fsr3_real_depth", false);
                boolean fsr3GpuDepth = getIntent().getBooleanExtra("fsr3_gpu_depth", false);
                boolean fsr3Async = getIntent().getBooleanExtra("fsr3_async", false);
                boolean fsr3DirectOutput = getIntent().getBooleanExtra(
                        "fsr3_direct_output", false);
                boolean fsr3DiagReadback = getIntent().getBooleanExtra(
                        "fsr3_diag_readback", false);
                boolean fsr3Trace = getIntent().getBooleanExtra("fsr3_trace", false);
                boolean fsr3FgSynthetic = getIntent().getBooleanExtra(
                        "fsr3_fg_synthetic", false);
                boolean fsr3FgProbe = getIntent().getBooleanExtra("fsr3_fg_probe", false);
                configureRuntimeOptions(
                        scale, fpsCap, debugLogs, dumpFrames, pcCompat,
                        skipReadback, fsrMode, aaEnabled, sharpenTenths, stretchViewport,
                        safeBlackFloor, safeBlackGray,
                        gpuPresentCopy, fsr3AhbProbe, fsr3FrameGeneration, fsr3RealDepth,
                        fsr3GpuDepth, fsr3Async, fsr3DirectOutput, fsr3DiagReadback,
                        fsr3Trace, fsr3Force,
                        fsr3FgSynthetic, fsr3FgProbe, bundledTextureDir);
                // Must run before the native thread starts so the very first
                // guest frame already uses the measured drawable.
                configureDisplayFrame();

                List<String> args = new ArrayList<>();
                // The selected HD language also controls the guest locale. This
                // keeps native menus/text and the Canvas overlay on the same
                // language after a launcher choice.
                args.add("--preferred-languages=" + HdTextLanguage.preferredLanguages());
                args.add("--scale-hack=" + scale);
                // Share the PC movement region in original landscape guest points.
                args.add("--stick-to-touch=30,190,120,110");
                args.add("--disable-analog-stick-tilt-controls");
                args.add(GameRefreshPolicy.argument(fpsCap));
                if (debugLogs) {
                    args.add("--print-fps");
                }
                if (fastPresent) {
                    args.add("--fast-present");
                }
                args.add(ipa.getAbsolutePath());
                return args.toArray(new String[0]);
            }
        } catch (IOException e) {
            Log.e(TAG, "[DSresources] runtime launch refused variant=" + BuildConfig.PACKAGE_VARIANT
                    + (e instanceof ResourceException ? (" kind=" + ((ResourceException) e).kind
                    + " affected=" + ((ResourceException) e).affected) : "") + ": " + e.getMessage(), e);
            final String message = ResourceRecovery.localizedError(e);
            runOnUiThread(() -> {
                Toast.makeText(
                        this,
                        message,
                        Toast.LENGTH_LONG
                ).show();
                finish();
            });
        }

        // Never expose touchHLE's desktop-style app picker in the Android
        // release. Surface the packaging error and return to the launcher.
        return new String[0];
    }

    /** Test-only one-shot import: create files with the application's UID,
     * rather than inheriting ADB shell ownership on emulated external storage. */
    private void prepareChapterTestSaveSeed() throws IOException {
        if (!BuildConfig.APPLICATION_ID.endsWith(".chaptertest")) { return; }
        File seed = new File(getCacheDir(), "chapter-save-seed.zip");
        if (!seed.isFile()) { return; }
        File base = getExternalFilesDir(null);
        if (base == null) { throw new IOException("External save directory unavailable"); }
        String prefix = base.getCanonicalPath() + File.separator;
        int files = 0;
        byte[] buffer = new byte[16384];
        try (java.util.zip.ZipInputStream zip = new java.util.zip.ZipInputStream(new FileInputStream(seed))) {
            java.util.zip.ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                String name = entry.getName();
                if (entry.isDirectory()) { continue; }
                if (!(name.startsWith("touchHLE_sandbox/com.ea.deadspace.bv/")
                        || name.equals("touchHLE_options.txt"))) {
                    throw new IOException("Unexpected save entry: " + name);
                }
                File target = new File(base, name);
                if (!target.getCanonicalPath().startsWith(prefix)) {
                    throw new IOException("Save entry escapes test directory");
                }
                File parent = target.getParentFile();
                if (!parent.isDirectory() && !parent.mkdirs()) {
                    throw new IOException("Cannot create test save directory");
                }
                try (FileOutputStream output = new FileOutputStream(target)) {
                    int count;
                    while ((count = zip.read(buffer)) != -1) { output.write(buffer, 0, count); }
                }
                files++;
            }
        }
        if (!seed.renameTo(new File(getCacheDir(), "chapter-save-seed.applied.zip"))) {
            throw new IOException("Cannot mark test save import complete");
        }
        Log.i(TAG, "[DSchapter-seed] Imported " + files + " files with app ownership");
    }

    private void configureRuntimeOptions(
            int scale, int fpsCap, boolean debugLogs, boolean dumpFrames,
            boolean pcCompat, boolean skipReadback, int fsrMode,
            boolean aaEnabled, int sharpenTenths, boolean stretchViewport,
            boolean safeBlackFloor, int safeBlackGray,
            boolean gpuPresentCopy, boolean fsr3AhbProbe,
            boolean fsr3FrameGeneration, boolean fsr3RealDepth,
            boolean fsr3GpuDepth, boolean fsr3Async, boolean fsr3DirectOutput,
            boolean fsr3DiagReadback, boolean fsr3Trace, boolean fsr3Force,
            boolean fsr3FgSynthetic, boolean fsr3FgProbe, File bundledTextureDir) {
        int[] sticks=GamepadBindings.options(getIntent().getStringExtra(GamepadBindings.STICKS),
                GamepadBindings.parse(getIntent().getStringExtra(GamepadBindings.KEY)));
        setEnv("TOUCHHLE_DS_ANDROID_STICKS",GamepadBindings.encode(sticks));
        setEnv("TOUCHHLE_DS_PAD_RUMBLE", getIntent().getBooleanExtra(GamepadBindings.VIBRATION, false) ? "1" : "0");
        setEnv("TOUCHHLE_DS_ANDROID_MANUAL_SPRINT", getIntent().getBooleanExtra(GamepadBindings.MANUAL_SPRINT, false) ? "1" : "0");
        android.util.Log.i("DSandroidPad","LT="+(sticks[0]==0?"hold":"toggle")
                +" firing="+(sticks[1]==1?"toggle":"split")+" gain="+sticks[2]+" deadzones="+sticks[3]+"/"+sticks[6]);
        setEnv("TOUCHHLE_DS_ANDROID_GAMEPAD", GamepadBindings.serialize(
                GamepadBindings.parse(getIntent().getStringExtra(GamepadBindings.KEY))));
        boolean useAdvancedLighting = getIntent().getBooleanExtra(LaunchReview.LIGHTING,
                LaunchReview.lighting(getSharedPreferences(LauncherActivity.PREFS,MODE_PRIVATE)));
        setEnv("TOUCHHLE_DS_NATIVE_EFFECTS", useAdvancedLighting ? "1" : "0");
        File base = getExternalFilesDir(null);
        if (base == null) {
            base = getFilesDir();
        }
        File diagnostics = new File(base, "diagnostics");
        diagnostics.mkdirs();
        // Android-only side-flick guard. The launcher owns this independent
        // setting; disabling it restores the original continuous sensor input.
        setEnv("TOUCHHLE_DS_TILT_PULSE",
                getIntent().getBooleanExtra("tilt_pulse", false) ? "1" : "0");
        int tiltThreshold = TiltGestureSettings.clamp(getIntent().getIntExtra("tilt_threshold_mg",
                getIntent().hasExtra("tilt_threshold_g100") ? getIntent().getIntExtra("tilt_threshold_g100", 32) * 10 : TiltGestureSettings.DEFAULT_MILLI_G));
        int tiltCooldown = Math.max(100, Math.min(1000,
                getIntent().getIntExtra("tilt_cooldown_ms", 380)));
        setEnv("TOUCHHLE_DS_TILT_THRESHOLD_G", String.format(Locale.US, "%.3f", tiltThreshold / 1000.0));
        setEnv("TOUCHHLE_DS_TILT_COOLDOWN_MS", Integer.toString(tiltCooldown));
        if (bundledTextureDir != null) {
            String textureDir = bundledTextureDir.getAbsolutePath();
            setEnv("TOUCHHLE_DS_TEXDIR", textureDir);
            // PVRTC uploads use the compressed-texture override path; without
            // this second variable the 4x PNGs exist but never replace most
            // in-game textures.
            setEnv("TOUCHHLE_DS_TEX_OVERRIDE", textureDir);
        } else {
            unsetEnv("TOUCHHLE_DS_TEXDIR");
            unsetEnv("TOUCHHLE_DS_TEX_OVERRIDE");
        }
        if (chapterOverlayEnabled()) {
            setEnv("TOUCHHLE_DS_CHAPTER_OVERLAY", "1");
            setEnv("TOUCHHLE_DS_SUBTITLE_OVERLAY", "1");
            setEnv("TOUCHHLE_DS_OBJECTIVE_OVERLAY", "1");
        } else {
            unsetEnv("TOUCHHLE_DS_CHAPTER_OVERLAY");
            unsetEnv("TOUCHHLE_DS_SUBTITLE_OVERLAY");
            unsetEnv("TOUCHHLE_DS_OBJECTIVE_OVERLAY");
        }
        if (BuildConfig.SAVE_LAB) {
            File labBase = new File(getFilesDir(), "save-lab");
            labBase.mkdirs();
            setEnv("TOUCHHLE_DS_CONTROL_INBOX", new File(labBase, "save-lab-control.txt").getAbsolutePath());
            setEnv("TOUCHHLE_DS_FRONTEND_GUARD", "1");
            setEnv("TOUCHHLE_DS_FRONTEND_NAV", "1");
            setEnv("TOUCHHLE_DS_RUN_ID", "ANDROID-SAVE-LAB");
        }

        // PC mainline is authoritative for content rendering. These texture,
        // fog and depth repairs remain enabled in every Android quality
        // preset; compatibility mode only disables the opening projection fix
        // and lowers the guest screen scale.
        setEnv("TOUCHHLE_DS_DEPTH_SIZE", "24");
        setEnv("TOUCHHLE_DS_PAD_GYRO", getIntent().getBooleanExtra(LauncherActivity.KEY_AIM_GYRO, false) ? "1" : "0");
        setEnv("TOUCHHLE_DS_AUDIO_BUFFER_BLOCKS", Integer.toString(getIntent().getIntExtra(LauncherActivity.KEY_AUDIO_BLOCKS, 6)));
        setEnv("TOUCHHLE_DS_RENDER_SHORT_EDGE", Integer.toString(getIntent().getIntExtra(LauncherActivity.KEY_SHORT_EDGE, 0)));
        setEnv("TOUCHHLE_DS_NATIVE_SUBTITLE_LAYOUT",
                getIntent().getBooleanExtra(LauncherActivity.KEY_CLASSIC_HD, false) ? "1" : "0");
        setEnv("TOUCHHLE_DS_SUPERSAMPLE", Integer.toString(ResolutionPolicy.renderPercent(
                getIntent().getIntExtra(LauncherActivity.KEY_SUPERSAMPLE, 100))));
        int msaa = ResolutionPolicy.msaaSamples(getIntent().getIntExtra(LauncherActivity.KEY_MSAA, 4));
        int launchSamples = ResolutionPolicy.launchMsaa(msaa, useAdvancedLighting);
        android.util.Log.i("DSmsaa", "lighting=" + useAdvancedLighting
                + " saved=" + msaa + " requested=" + launchSamples);
        setEnv("TOUCHHLE_DS_MSAA", Integer.toString(launchSamples));
        setEnv("TOUCHHLE_DS_MSAA_CLEAR_DEPTH", "1");
        unsetEnv("TOUCHHLE_DS_MSAA_PROBE");
        unsetEnv("TOUCHHLE_DS_MSAA_FBO_DEPTH");
        unsetEnv("TOUCHHLE_DS_MSAA_DRAWABLE_ONLY");
        setEnv("TOUCHHLE_DS_NO_FOG", "0");
        setEnv("TOUCHHLE_DS_NO_FOG_ORTHO", "1");
        setEnv("TOUCHHLE_DS_NO_FOG_SCREEN", "0");
        setEnv("TOUCHHLE_DS_NO_FOG_HASH", "7027023c,56c62e8a");
        unsetEnv("TOUCHHLE_DS_NO_FOG_HASH_COUNT");
        unsetEnv("TOUCHHLE_DS_NO_FOG_BLEND");

        // The asteroid d1feb687:600 must retain GL_LESS and depth writes.
        // Only full-screen background atlases use the scoped coplanar repair.
        unsetEnv("TOUCHHLE_DS_DEPTH_LEQUAL");
        setEnv("TOUCHHLE_DS_DEPTH_LEQUAL_HASH",
                "25a08a82,cee43546,36497762,1d5cccb8,8c12a704,87127d0f,"
                        + "e70efc97,2131afd5,18c949fb,f4d178fa");
        setEnv("TOUCHHLE_DS_DEPTH_LEQUAL_NOWRITE", "1");
        unsetEnv("TOUCHHLE_DS_DEPTH_ALWAYS_HASH_COUNT");
        unsetEnv("TOUCHHLE_DS_CLEAR_DEPTH_HASH_COUNT");
        unsetEnv("TOUCHHLE_DS_CLEAR_OPENING_DEPTH");
        unsetEnv("TOUCHHLE_DS_DST_FILL_HASH_COUNT");
        unsetEnv("TOUCHHLE_DS_NODEPTH_ALL");

        setEnv("TOUCHHLE_DS_NO_CULL_HASH_COUNT", "02d3486c:405");
        unsetEnv("TOUCHHLE_DS_FORCE_NO_CULL");
        unsetEnv("TOUCHHLE_DS_FLIP_WINDING_HASH_COUNT");
        unsetEnv("TOUCHHLE_DS_TEXNODEPTH");
        unsetEnv("TOUCHHLE_DS_TEXNODEPTH_HASH");
        setEnv("TOUCHHLE_DS_TEXNODEPTH_HASH_COUNT",
                "56c62e8a:6,56c62e8a:36,7027023c:6,7027023c:36");

        unsetEnv("TOUCHHLE_DS_TEXFILTER");
        unsetEnv("TOUCHHLE_DS_TEXFILTER_HASH");
        setEnv("TOUCHHLE_DS_TEXFILTER_LINEAR_HASH", "25a08a82");
        setEnv("TOUCHHLE_DS_TEXFILTER_LINEAR_MAX_COUNT", "6");
        setEnv("TOUCHHLE_DS_OPENING_FOG_FIX", "1");
        setEnv("TOUCHHLE_DS_BLOOD_DEPTH_FIX", "1");
        setEnv("TOUCHHLE_DS_BLOOD_SIZE", "0.5");
        unsetEnv("TOUCHHLE_DS_TEXWRAP_HASH");
        unsetEnv("TOUCHHLE_DS_TEXMAT_IDENTITY_HASH_COUNT");
        unsetEnv("TOUCHHLE_DS_PRETRANSFORM_TEX_HASH");
        setEnv("TOUCHHLE_DS_AUTO_OPENING_MIPS", "1");
        setEnv("TOUCHHLE_DS_AUTO_MIPS_ALL", "0");
        setEnv("TOUCHHLE_DS_TEX_UPLOAD_FINISH", "1");

        setEnv("TOUCHHLE_DS_CG_GLYPH_SCALE", "0.68");
        setEnv("TOUCHHLE_DS_CG_GLYPH_DY", "0");
        setEnv("TOUCHHLE_DS_ALPHA_AS_WHITE", "0");
        if (pcCompat) {
            unsetEnv("TOUCHHLE_DS_PROJ_Z_SCALE");
            unsetEnv("TOUCHHLE_DS_NO_PROJ_Z_FIX");
            setEnv("TOUCHHLE_DS_SCREEN_SCALE", "2");
        } else {
            unsetEnv("TOUCHHLE_DS_PROJ_Z_SCALE");
            setEnv("TOUCHHLE_DS_NO_PROJ_Z_FIX", "1");
            setEnv("TOUCHHLE_DS_SCREEN_SCALE", "1");
        }

        if (skipReadback) {
            setEnv("TOUCHHLE_DS_SKIP_READBACK_FINISH", "1");
        } else {
            unsetEnv("TOUCHHLE_DS_SKIP_READBACK_FINISH");
        }

        if (fsrMode > 0) {
            setEnv("TOUCHHLE_DS_PRESENT_FSR", Integer.toString(Math.min(2, fsrMode)));
        } else {
            unsetEnv("TOUCHHLE_DS_PRESENT_FSR");
        }
        if (aaEnabled) {
            setEnv("TOUCHHLE_DS_AA", "1");
        } else {
            unsetEnv("TOUCHHLE_DS_AA");
        }
        if (sharpenTenths > 0) {
            setEnv("TOUCHHLE_DS_PRESENT_SHARPEN",
                    String.format(Locale.US, "%.1f", sharpenTenths / 10.0));
        } else {
            unsetEnv("TOUCHHLE_DS_PRESENT_SHARPEN");
        }
        if (safeBlackFloor) {
            setEnv("TOUCHHLE_DS_SAFE_BLACK_FLOOR", "1");
            setEnv("TOUCHHLE_DS_SAFE_BLACK_GRAY", Integer.toString(Math.max(0, Math.min(160, safeBlackGray))));
        } else {
            unsetEnv("TOUCHHLE_DS_SAFE_BLACK_FLOOR");
            unsetEnv("TOUCHHLE_DS_SAFE_BLACK_GRAY");
        }

        if (gpuPresentCopy) {
            setEnv("TOUCHHLE_DS_GPU_PRESENT_COPY", "1");
        } else {
            unsetEnv("TOUCHHLE_DS_GPU_PRESENT_COPY");
        }
        // The community FSR3 Vulkan port uses Vulkan 1.2 core entry points and
        // is only supported from Android 12 / API 31. AHardwareBuffer itself
        // exists earlier, but exposing the option on API 26-30 would only crash
        // or silently fall back after doing bridge work.
        boolean fsr3Capable = Fsr3Capabilities.supportsBasicVulkanPath(this);
        if (fsr3AhbProbe && (fsr3Capable || fsr3Force)) {
            setEnv("TOUCHHLE_DS_FSR3_AHB", "1");
            if (fsr3Force && !fsr3Capable) {
                setEnv("TOUCHHLE_DS_FSR3_FORCE_UNSUPPORTED", "1");
                Log.w(TAG, "FSR3 force-enable requested despite failed capability probe");
            } else {
                unsetEnv("TOUCHHLE_DS_FSR3_FORCE_UNSUPPORTED");
            }
            if (fsr3FrameGeneration) {
                setEnv("TOUCHHLE_DS_FSR3_FG", "1");
            } else {
                unsetEnv("TOUCHHLE_DS_FSR3_FG");
            }
            if (fsr3RealDepth) {
                setEnv("TOUCHHLE_DS_FSR3_REAL_DEPTH", "1");
            } else {
                unsetEnv("TOUCHHLE_DS_FSR3_REAL_DEPTH");
            }
            if (fsr3GpuDepth) {
                setEnv("TOUCHHLE_DS_FSR3_GPU_DEPTH", "1");
            } else {
                unsetEnv("TOUCHHLE_DS_FSR3_GPU_DEPTH");
            }
            if (fsr3Async) {
                setEnv("TOUCHHLE_DS_FSR3_ASYNC", "1");
            } else {
                unsetEnv("TOUCHHLE_DS_FSR3_ASYNC");
            }
            if (fsr3DirectOutput) {
                setEnv("TOUCHHLE_DS_FSR3_DIRECT_OUTPUT", "1");
            } else {
                unsetEnv("TOUCHHLE_DS_FSR3_DIRECT_OUTPUT");
            }
            if (fsr3DiagReadback) {
                setEnv("TOUCHHLE_DS_FSR3_DIAG_READBACK", "1");
            } else {
                unsetEnv("TOUCHHLE_DS_FSR3_DIAG_READBACK");
            }
            if (fsr3Trace) {
                setEnv("TOUCHHLE_DS_FSR3_TRACE", "1");
            } else {
                unsetEnv("TOUCHHLE_DS_FSR3_TRACE");
            }
            if (fsr3FrameGeneration && fsr3FgSynthetic) {
                setEnv("TOUCHHLE_DS_FSR3_FG_SYNTHETIC", "1");
            } else {
                unsetEnv("TOUCHHLE_DS_FSR3_FG_SYNTHETIC");
            }
            if (fsr3FrameGeneration && fsr3FgProbe) {
                setEnv("TOUCHHLE_DS_FSR3_FG_PROBE", "1");
            } else {
                unsetEnv("TOUCHHLE_DS_FSR3_FG_PROBE");
            }
        } else {
            unsetEnv("TOUCHHLE_DS_FSR3_AHB");
            unsetEnv("TOUCHHLE_DS_FSR3_FORCE_UNSUPPORTED");
            unsetEnv("TOUCHHLE_DS_FSR3_FG");
            unsetEnv("TOUCHHLE_DS_FSR3_REAL_DEPTH");
            unsetEnv("TOUCHHLE_DS_FSR3_GPU_DEPTH");
            unsetEnv("TOUCHHLE_DS_FSR3_ASYNC");
            unsetEnv("TOUCHHLE_DS_FSR3_DIRECT_OUTPUT");
            unsetEnv("TOUCHHLE_DS_FSR3_DIAG_READBACK");
            unsetEnv("TOUCHHLE_DS_FSR3_TRACE");
            unsetEnv("TOUCHHLE_DS_FSR3_FG_SYNTHETIC");
            unsetEnv("TOUCHHLE_DS_FSR3_FG_PROBE");
        }
        if (stretchViewport) {
            setEnv("TOUCHHLE_DS_VIEWPORT_STRETCH", "1");
        } else {
            unsetEnv("TOUCHHLE_DS_VIEWPORT_STRETCH");
        }

        if (debugLogs) {
            setEnv("TOUCHHLE_DS_LOG_FOG", "1");
            setEnv("TOUCHHLE_DS_PROJ_TRACE", "1");
            setEnv("TOUCHHLE_DS_DRAW_LOG", "120");
            setEnv("TOUCHHLE_DS_LOG_GLYPHS", "1");
            setEnv("TOUCHHLE_DS_LOG_SKIN", "1");
            setEnv("TOUCHHLE_DS_DEPTH_TRACE", "1");
            // Per-draw texture-coordinate tracing writes tens of lines per
            // frame and has caused launcher input ANRs plus multi-hundred-MB
            // logs. It remains available as an explicit environment override
            // for targeted diagnostics, never as part of general debug logs.
            unsetEnv("TOUCHHLE_DS_TEXTURE_TRACE");
            unsetEnv("TOUCHHLE_DS_PIXEL_TRACE");
            unsetEnv("TOUCHHLE_DS_TEXFLAT_HASH");
            unsetEnv("TOUCHHLE_DS_TEXNODEPTH_HASH");
        } else {
            unsetEnv("TOUCHHLE_DS_LOG_FOG");
            unsetEnv("TOUCHHLE_DS_PROJ_TRACE");
            unsetEnv("TOUCHHLE_DS_TEXTURE_TRACE");
            unsetEnv("TOUCHHLE_DS_DRAW_LOG");
            unsetEnv("TOUCHHLE_DS_LOG_GLYPHS");
            unsetEnv("TOUCHHLE_DS_LOG_SKIN");
            unsetEnv("TOUCHHLE_DS_DEPTH_TRACE");
            unsetEnv("TOUCHHLE_DS_PIXEL_TRACE");
            unsetEnv("TOUCHHLE_DS_TEXFLAT_HASH");
        }
        int shadowBoostPercent = Math.max(0, Math.min(100, getIntent().getIntExtra("shadow_boost", 0)));
        setEnv("TOUCHHLE_DS_SHADOW_BOOST", String.format(Locale.US, "%.2f", shadowBoostPercent / 100.0));
        Log.i(TAG, "Deprecated shadow visibility experiment: " + shadowBoostPercent + "%");
        // The runtime verifies the original code and calibrates each entry before use.
        setEnv("TOUCHHLE_DS_SKIN_MATH", "host");
        applyDiagnosticEnvOverrides(getIntent().getStringExtra("diagnostic_env"));
        // The native settings.sb read view and --preferred-languages must
        // match the snapshot even when every HD component is disabled.
        setEnv("TOUCHHLE_DS_PLAY_LANGUAGE", HdTextLanguage.nativeLocale());

        // Do not run the legacy periodic PPM dumper during a manual capture.
        unsetEnv("TOUCHHLE_DS_DUMP_FRAMES");
        unsetEnv("TOUCHHLE_DS_DUMP_FRAME_EVERY");
        unsetEnv("TOUCHHLE_DS_FRAME_DUMP_DIR");
        frameBurstDir = null;
        if (dumpFrames) {
            File frames = new File(diagnostics, "frames");
            if (frames.isDirectory() || frames.mkdirs()) {
                setEnv("TOUCHHLE_DS_FRAME_DUMP_DIR", frames.getAbsolutePath());
                frameBurstDir = frames;
            }
        }

        try (FileOutputStream output = new FileOutputStream(
                new File(diagnostics, "session.log"), true)) {
            String line = new java.util.Date()
                    + " scale=" + scale
                    + " cap=" + (fpsCap == 0 ? "unlimited" : fpsCap)
                    + " debug=" + debugLogs
                    + " dumps=" + dumpFrames
                    + " pcCompat=" + pcCompat
                    + " fsr=" + fsrMode
                    + " aa=" + aaEnabled
                    + " sharpen=" + sharpenTenths
                    + " stretch=" + stretchViewport
                    + " gpuCopy=" + gpuPresentCopy
                    + " fsr3Ahb=" + fsr3AhbProbe
                    + " fsr3Force=" + fsr3Force
                    + " fsr3Fg=" + fsr3FrameGeneration
                    + " fsr3Depth=" + fsr3RealDepth
                    + " fsr3Async=" + fsr3Async
                    + " fsr3Direct=" + fsr3DirectOutput
                    + " fsr3Diag=" + fsr3DiagReadback
                    + " fsr3Trace=" + fsr3Trace
                    + " fsr3FgSynthetic=" + fsr3FgSynthetic
                    + " fsr3FgProbe=" + fsr3FgProbe + "\n";
            output.write(line.getBytes(StandardCharsets.UTF_8));
            output.getFD().sync();
        } catch (IOException e) {
            Log.w(TAG, "Could not write diagnostics session log", e);
        }
    }

    private void applyDiagnosticEnvOverrides(String spec) {
        if (spec == null || spec.isEmpty() || spec.length() > 4096) {
            return;
        }
        for (String item : spec.split("@@")) {
            int equals = item.indexOf('=');
            if (equals <= 0) {
                continue;
            }
            String key = item.substring(0, equals).trim();
            String value = item.substring(equals + 1).trim();
            if (!key.startsWith("TOUCHHLE_DS_")) {
                Log.w(TAG, "Ignoring non-touchHLE diagnostic environment key: " + key);
                continue;
            }
            if ("__UNSET__".equals(value)) {
                unsetEnv(key);
            } else {
                setEnv(key, value);
            }
        }
    }

    private static void setEnv(String name, String value) {
        try {
            Os.setenv(name, value, true);
        } catch (Throwable t) {
            Log.w(TAG, "Could not set environment variable " + name, t);
        }
    }

    private static void unsetEnv(String name) {
        try {
            Os.unsetenv(name);
        } catch (Throwable t) {
            Log.w(TAG, "Could not unset environment variable " + name, t);
        }
    }

    private void installFpsOverlay() {
        if (fpsOverlay != null || mLayout == null) {
            return;
        }
        TextView view = new TextView(this);
        view.setText("FPS --\nframe --");
        view.setTextSize(14);
        view.setTextColor(Color.rgb(92, 232, 255));
        view.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        view.setGravity(Gravity.START);
        view.setPadding(dp(12), dp(7), dp(12), dp(7));
        GradientDrawable background = new GradientDrawable();
        background.setColor(Color.argb(205, 3, 11, 16));
        background.setCornerRadius(dp(8));
        background.setStroke(dp(1), Color.rgb(57, 167, 192));
        view.setBackground(background);
        view.setClickable(frameBurstEnabled);
        if (frameBurstEnabled) {
            view.setContentDescription(LauncherLanguage.text("连续转储 32 帧", "Capture 32 frames"));
            view.setOnClickListener(v -> requestFrameBurst());
        }
        view.setFocusable(false);
        view.setElevation(dp(20));
        RelativeLayout.LayoutParams params = new RelativeLayout.LayoutParams(
                RelativeLayout.LayoutParams.WRAP_CONTENT,
                RelativeLayout.LayoutParams.WRAP_CONTENT);
        params.addRule(RelativeLayout.ALIGN_PARENT_TOP);
        params.addRule(RelativeLayout.ALIGN_PARENT_RIGHT);
        params.topMargin = dp(14);
        params.rightMargin = dp(16);
        mLayout.addView(view, params);
        view.bringToFront();
        fpsOverlay = view;
        view.addOnLayoutChangeListener((v, l, t, r, b, oldL, oldT, oldR, oldB) -> placeFpsOverlay());
        mLayout.addOnLayoutChangeListener((v, l, t, r, b, oldL, oldT, oldR, oldB) -> placeFpsOverlay());
    }

    private void placeFpsOverlay() {
        if (fpsOverlay == null || mLayout == null) return;
        int offset = menuCounter
                ? DisplayFrameGeometry.menuPanelTop(mLayout.getHeight(), safeInsets[1],
                        fpsOverlay.getHeight(), dp(4)) - fpsOverlay.getTop()
                : DisplayFrameGeometry.fpsTranslation(
                mLayout.getWidth(), mLayout.getHeight(), fpsOverlay.getLeft(),
                fpsOverlay.getTop(), fpsOverlay.getHeight(), safeInsets[3]);
        if (fpsOverlay.getTranslationY() != offset) fpsOverlay.setTranslationY(offset);
    }

    private void requestFrameBurst() {
        File dir = frameBurstDir;
        if (dir == null || mSurface == null || mSurface.getWidth() <= 0 || mSurface.getHeight() <= 0) {
            Toast.makeText(this, LauncherLanguage.text("画面或转储目录未就绪", "Display or capture folder not ready"),
                    Toast.LENGTH_SHORT).show();
            return;
        }
        long estimate = 32L * 4L * mSurface.getWidth() * mSurface.getHeight();
        if (dir.getUsableSpace() < estimate + 128L * 1024 * 1024) {
            Toast.makeText(this, LauncherLanguage.text("剩余空间不足，未开始转储", "Not enough free space to capture"),
                    Toast.LENGTH_SHORT).show();
            return;
        }
        int left = nativeFrameBurst(true);
        if (left < 0) {
            Toast.makeText(this, LauncherLanguage.text("转储已停止，请检查存储空间并重启游戏",
                    "Capture stopped. Check storage and restart the game."), Toast.LENGTH_SHORT).show();
        } else {
            Log.i(TAG, "[DSframeDump] remaining=" + left + " dir=" + dir.getAbsolutePath());
        }
    }

    private void startFpsUpdates() {
        if (fpsHandler == null) {
            fpsHandler = new Handler(Looper.getMainLooper());
        }
        fpsHandler.removeCallbacks(fpsUpdateRunnable);
        fpsHandler.post(fpsUpdateRunnable);
    }

    private void stopFpsUpdates() {
        if (fpsHandler != null) {
            fpsHandler.removeCallbacks(fpsUpdateRunnable);
        }
    }

    private void setCounterMode(boolean menu) {
        if (fpsOverlay == null || menuCounter == menu) return;
        menuCounter = menu;
        fpsOverlay.setSingleLine(menu);
        fpsOverlay.setTextSize(menu ? 11 : 14);
        int x = dp(menu ? 6 : 12);
        int y = dp(menu ? 3 : 7);
        fpsOverlay.setPadding(x, y, x, y);
        placeFpsOverlay();
    }

    private void updateFpsOverlay() {
        try {
            long frames = nativeGetFrameCounter();
            long packed = nativeGetFrameStats();
            if (fpsOverlay != null) setCounterMode(nativeFrontendVisible());
            double average = (packed & 0xffffL) / 10.0;
            double onePercentLow = ((packed >>> 16) & 0xffffL) / 10.0;
            double minimum = ((packed >>> 32) & 0xffffL) / 10.0;
            if (average > 0.0) {
                double frameMs = 1000.0 / average;
                if (fpsOverlay != null) {
                    fpsOverlay.setText(String.format(Locale.US,
                            "FPS %.1f  1%% low %.1f" + (menuCounter ? "  " : "\n")
                                    + "min %.1f  %.1f ms  #%d",
                            average, onePercentLow, minimum, frameMs, frames));
                }
                if (logStats && (++statsLogTick % 4) == 0) {
                    // Sample only when stats logging is requested. A refresh hint,
                    // Display's reported rate and submitted game frames can differ.
                    Display display = mSurface == null ? null : mSurface.getDisplay();
                    float hz = display != null && display.isValid() ? display.getRefreshRate() : -1f;
                    float hint = gameRefreshRate == null ? 0f : gameRefreshRate.requestedFps();
                    Log.i(TAG, String.format(Locale.US,
                            "[DSstats] fps=%.1f low=%.1f min=%.1f frame_ms=%.2f frames=%d"
                                    + " cap=%d requested_fps=%.2f display_hz=%.2f",
                            average, onePercentLow, minimum, frameMs, frames,
                            gameFrameLimit(), hint, hz));
                }
            } else if (fpsOverlay != null) {
                fpsOverlay.setText(String.format(Locale.US, "FPS --" + "\n" + "frame %d", frames));
            }
        } catch (Throwable t) {
            if (fpsOverlay != null) {
                fpsOverlay.setText("FPS --" + "\n" + "waiting for renderer");
            }
        }
        if (frameBurstEnabled && fpsOverlay != null) {
            int left = frameBurstDir == null ? -1 : nativeFrameBurst(false);
            String note = left < 0 ? LauncherLanguage.text("转储不可用", "Capture unavailable")
                    : left == 0 ? LauncherLanguage.text("点按抓取 32 帧", "Tap for 32 frames")
                    : LauncherLanguage.text("待抓取 ", "Frames left ") + left;
            fpsOverlay.append((menuCounter ? "  " : "\n") + note);
        }
        if (fpsHandler != null) {
            fpsHandler.postDelayed(fpsUpdateRunnable, 500);
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private static native void nativePrepareCaptionMenu();
    private static native void nativeResumeCaptionMenu();
    private static native int nativeFrameBurst(boolean trigger);
    private static native long nativeGetFrameCounter();
    private static native long nativeGetFrameStats();
    private static native boolean nativeFrontendVisible();
    private static native void nativeRequestGamepadPause();
    private static native long nativeMenuFocus();
    private static native int nativeTakePadPulse();
    private MenuFocus menuFocus;
    // Normalized guest button bounds only. Never run the guest on the UI thread.
    private final class MenuFocus extends android.view.View implements Runnable {
        final android.graphics.Paint line=new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        long rect;
        MenuFocus(){
            super(MainActivity.this);
            setClickable(false);setFocusable(false);setEnabled(false);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            line.setColor(0xff7af6ff);
            line.setStrokeWidth(Math.max(2f,getResources().getDisplayMetrics().density*1.8f));
            line.setStyle(android.graphics.Paint.Style.STROKE);
        }
        @Override protected void onWindowVisibilityChanged(int state){
            super.onWindowVisibilityChanged(state);
            removeCallbacks(this);
            if(state==VISIBLE) post(this);
        }
        @Override protected void onDetachedFromWindow(){
            removeCallbacks(this);
            super.onDetachedFromWindow();
        }
        @Override public void run(){
            if(!isAttachedToWindow()||getWindowVisibility()!=VISIBLE)return;
            long next=nativeMenuFocus();
            if(next!=rect){rect=next;invalidate();}
            boolean activePad = padVibration != null && padVibration.ready() && activityResumed
                    && !manualPause && MainActivity.this.hasWindowFocus();
            if (activePad) padVibration.pulse(nativeTakePadPulse());
            postDelayed(this,activePad ? 24 : rect == 0 ? 120 : 32);
        }
        @Override protected void onDraw(android.graphics.Canvas canvas){
            if(rect==0)return;
            float w=getWidth()/65535f,h=getHeight()/65535f;
            canvas.drawRoundRect((rect&65535)*w,((rect>>>16)&65535)*h,
                ((rect>>>32)&65535)*w,((rect>>>48)&65535)*h,8,8,line);
        }
    }

    private File ensureBundledIpaCopied() throws IOException {
        return BundledGameResources.ipa(this);
    }

    private File ensureBundledTexturesCopied() throws IOException {
        return BundledGameResources.texturesForGame(this);
    }

    private static String readAssetText(AssetManager assets, String path) throws IOException {
        try (InputStream input = assets.open(path)) {
            byte[] bytes = new byte[4096];
            int count = input.read(bytes);
            if (count < 0) {
                return "";
            }
            return new String(bytes, 0, count, StandardCharsets.UTF_8);
        }
    }

    private static String readFileText(File file) throws IOException {
        try (FileInputStream input = new FileInputStream(file)) {
            byte[] bytes = new byte[4096];
            int count = input.read(bytes);
            if (count < 0) {
                return "";
            }
            return new String(bytes, 0, count, StandardCharsets.UTF_8);
        }
    }
}
