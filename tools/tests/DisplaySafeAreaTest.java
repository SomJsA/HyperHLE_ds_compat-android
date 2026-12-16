/* This Source Code Form is subject to the Mozilla Public License, v. 2.0.
 * https://mozilla.org/MPL/2.0/ */
package org.touchhle.android;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertNotNull;

import android.content.Context;
import android.graphics.Rect;
import android.view.DisplayCutout;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;

import java.util.Collections;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowDisplay;

/** Robolectric 4.14.1, JUnit 4.13.2. Run outside the Android packaging source set. */
@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = {27, 28, 29, 35})
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SuppressWarnings("deprecation")
public class DisplaySafeAreaTest {
    private final Context context = RuntimeEnvironment.getApplication();
    private final WindowManager manager =
            (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);

    @Test public void noAttachedWindowDuringFirstImmersivePass() {
        assertNotNull(manager.getDefaultDisplay());
        assertArrayEquals(new int[4], DisplaySafeArea.launch(null, manager));
        View decor = new View(context);
        assertArrayEquals(new int[4], DisplaySafeArea.live(decor, manager));
        assertArrayEquals(new int[4], DisplaySafeArea.launch(decor, manager));
    }

    @Test @Config(sdk = 28)
    public void android9ReadsWindowCutoutAndRefreshesAfterRotation() throws Exception {
        // Android 9 predates WindowInsets.Builder. Construct platform insets for a test view.
        class Decor extends View {
            WindowInsets root;
            Decor(Context context) { super(context); }
            @Override public WindowInsets getRootWindowInsets() { return root; }
        }
        Decor decor = new Decor(context);
        assertArrayEquals(new int[4], DisplaySafeArea.live(decor, manager));
        java.lang.reflect.Constructor<WindowInsets> make = WindowInsets.class.getConstructor(
                Rect.class, Rect.class, Rect.class, boolean.class, boolean.class, DisplayCutout.class);
        for (int left : new int[]{42, 0}) {
            int right = 42 - left;
            DisplayCutout cutout = new DisplayCutout(new Rect(left, 0, right, 0),
                    Collections.singletonList(new Rect(left == 0 ? 1878 : 0, 0, left == 0 ? 1920 : 42, 80)));
            decor.root = make.newInstance(new Rect(3, 13, 7, 11), new Rect(), new Rect(), false, false, cutout);
            assertArrayEquals(new int[]{left, 0, right, 0}, DisplaySafeArea.launch(decor, manager));
            assertArrayEquals(new int[]{Math.max(3, left), 13, Math.max(7, right), 11},
                    DisplaySafeArea.live(decor, manager));
        }
        decor.root = make.newInstance(new Rect(0, 0, 0, 12), new Rect(), new Rect(), false, false, null);
        assertArrayEquals(new int[4], DisplaySafeArea.launch(decor, manager));
        assertArrayEquals(new int[]{0, 0, 0, 12}, DisplaySafeArea.live(decor, manager));
    }

    @Test @Config(sdk = 29)
    public void android10ReadsDisplayWhenNotAttached() {
        DisplayCutout cutout = new DisplayCutout(new Rect(38, 0, 0, 0),
                Collections.singletonList(new Rect(0, 0, 38, 80)));
        ShadowDisplay display = Shadow.extract(manager.getDefaultDisplay());
        display.setDisplayCutout(cutout);
        assertArrayEquals(new int[]{38, 0, 0, 0}, DisplaySafeArea.launch(null, manager));
    }

    @Test @Config(sdk = 35)
    public void android15CombinesSystemAndCutoutEdges() {
        WindowInsets insets = new WindowInsets.Builder()
                .setInsets(WindowInsets.Type.systemBars(), android.graphics.Insets.of(0, 16, 0, 12))
                .setInsets(WindowInsets.Type.displayCutout(), android.graphics.Insets.of(42, 0, 0, 0))
                .build();
        View decor = new View(context) {
            @Override public WindowInsets getRootWindowInsets() { return insets; }
        };
        assertArrayEquals(new int[]{42, 16, 0, 12}, DisplaySafeArea.live(decor, manager));
    }
}
