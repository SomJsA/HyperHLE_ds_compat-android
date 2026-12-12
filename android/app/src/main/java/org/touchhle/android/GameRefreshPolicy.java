/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. https://mozilla.org/MPL/2.0/
 */
package org.touchhle.android;

/** Select a foreground hint, never a new display resolution or game speed. */
final class GameRefreshPolicy {
    private GameRefreshPolicy() {}

    static boolean eligible(int cap) {
        return cap == 0 || cap > 60;
    }

    static float target(int cap, boolean useSurface, float[] rates) {
        if (!eligible(cap)) return 0;
        float highest = 0;
        float atLeastCap = Float.POSITIVE_INFINITY;
        for (float rate : rates) {
            // Ignore near-60 timings and invalid display reports.
            if (!(rate > 60.5f && rate < Float.POSITIVE_INFINITY)) continue;
            highest = Math.max(highest, rate);
            if (rate >= cap) atLeastCap = Math.min(atLeastCap, rate);
        }
        if (cap == 0 || cap >= highest) return highest;
        // Surface accepts a content rate. The older window API needs a supported mode.
        return useSurface ? cap : atLeastCap;
    }
}
