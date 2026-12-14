/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. https://mozilla.org/MPL/2.0/
 */
package org.touchhle.android;

/** Select a foreground hint, never a new display resolution or game speed. */
final class GameRefreshPolicy {
    private GameRefreshPolicy() {}

    static final int DEFAULT_CAP = 60;
    private static final int[] LIMITS = {30, 60, 70, 90, 120, 144, 165, 240, 360, 0};

    // Keep the portable configuration range, including explicit zero (uncapped).
    static int cap(Object saved) {
        if (!(saved instanceof Integer)) return DEFAULT_CAP;
        int value = (Integer) saved;
        return value >= 0 && value <= 1000 ? value : DEFAULT_CAP;
    }

    static int[] choices(int current) {
        current = cap(current);
        for (int limit : LIMITS) {
            if (limit == current) return LIMITS.clone();
        }
        // A custom cap imported from another launcher must still be selectable.
        int[] result = java.util.Arrays.copyOf(LIMITS, LIMITS.length + 1);
        result[LIMITS.length - 1] = current;
        result[LIMITS.length] = 0;
        return result;
    }

    static String argument(int limit) {
        limit = cap(limit);
        return limit == 0 ? "--fps-limit=off" : "--fps-limit=" + limit;
    }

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
