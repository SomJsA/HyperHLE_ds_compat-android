package org.touchhle.android;

/** One guest canvas per launch. Keep the manual choice when switching presets. */
final class ResolutionPolicy {
    static final int SMART = 0, ORIGINAL = 1, CUSTOM = 2;
    final int mode, scale;
    final boolean fullFrame, stretch;

    // Preserve the historic 4x request when loading existing profiles.
    // 1 is the backend's single-sample (off) path.
    static int msaaSamples(Object value) {
        if (value instanceof Integer) {
            int samples = (Integer) value;
            if (samples == 1 || samples == 2 || samples == 4) return samples;
        }
        return 4;
    }

    // The native Android ES 1.1 backend can only allocate a single-sample
    // drawable. Preserve the ES2 preference while playing with basic lighting.
    static int launchMsaa(int preference, boolean advancedLighting) {
        return advancedLighting ? msaaSamples(preference) : 1;
    }

    static int renderPercent(Object value) {
        if (!(value instanceof Integer)) return 100;
        int n = (Integer)value;
        return n >= 100 && n <= 200 && n % 25 == 0 ? n : 100;
    }

    static int migrate(int stored, boolean hadScale, boolean recommended, int scale,
                       boolean full, boolean stretch) {
        if (stored >= SMART && stored <= CUSTOM) return stored;
        if (!stretch && !full && scale == 1) return ORIGINAL;
        if (stretch || !full || (hadScale && !recommended)) return CUSTOM;
        return SMART;
    }

    ResolutionPolicy(int mode, int recommended, int scale, boolean fullFrame, boolean stretch) {
        this.mode = mode == CUSTOM || mode == ORIGINAL ? mode : SMART;
        int requested = this.mode == CUSTOM ? scale : this.mode == ORIGINAL ? 1 : recommended;
        this.scale = Math.max(1, Math.min(8, requested));
        this.stretch = this.mode == CUSTOM && stretch;
        this.fullFrame = this.mode == SMART || (this.mode == CUSTOM && fullFrame && !stretch);
    }
}
