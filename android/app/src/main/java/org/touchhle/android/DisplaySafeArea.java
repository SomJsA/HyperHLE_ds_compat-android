/* This Source Code Form is subject to the Mozilla Public License, v. 2.0.
 * https://mozilla.org/MPL/2.0/ */
package org.touchhle.android;

import android.os.Build;
import android.view.Display;
import android.view.DisplayCutout;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;

/** Physical pixel insets for host controls. Never shrink the guest drawable. */
final class DisplaySafeArea {
    private DisplaySafeArea() {}

    private static WindowInsets rootInsets(View decor) {
        return decor == null ? null : decor.getRootWindowInsets();
    }

    /** The initial immersive pass can run before the decor is attached. */
    @SuppressWarnings("deprecation")
    static int[] launch(View decor, WindowManager manager) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return new int[4];

        DisplayCutout cutout;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Display display = manager == null ? null : manager.getDefaultDisplay();
            cutout = display == null ? null : display.getCutout();
        } else {
            // Android 9 exposes the cutout on WindowInsets only.
            WindowInsets root = rootInsets(decor);
            cutout = root == null ? null : root.getDisplayCutout();
        }
        if (cutout == null) return new int[4];
        return new int[]{cutout.getSafeInsetLeft(), cutout.getSafeInsetTop(),
                cutout.getSafeInsetRight(), cutout.getSafeInsetBottom()};
    }

    /** Read fresh insets after attachment, rotation and immersive mode changes. */
    @SuppressWarnings("deprecation")
    static int[] live(View decor, WindowManager manager) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return new int[4];
        WindowInsets insets = rootInsets(decor);
        if (insets == null) {
            return Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ? launch(decor, manager) : new int[4];
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            android.graphics.Insets combined = insets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            return new int[]{combined.left, combined.top, combined.right, combined.bottom};
        }
        int[] safe = {insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom()};
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            DisplayCutout cutout = insets.getDisplayCutout();
            if (cutout != null) {
                safe[0] = Math.max(safe[0], cutout.getSafeInsetLeft());
                safe[1] = Math.max(safe[1], cutout.getSafeInsetTop());
                safe[2] = Math.max(safe[2], cutout.getSafeInsetRight());
                safe[3] = Math.max(safe[3], cutout.getSafeInsetBottom());
            }
        }
        return safe;
    }
}
