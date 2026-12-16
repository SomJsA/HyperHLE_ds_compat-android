package org.touchhle.android;

public final class ResolutionPolicyTest {
    static void check(boolean value) { if (!value) throw new AssertionError(); }
    public static void main(String[] args) {
        for (int saved : new int[]{1, 2, 4, 8}) {
            check(ResolutionPolicy.launchMsaa(saved, false) == 1);
            check(ResolutionPolicy.launchMsaa(saved, true) == Math.min(saved, 4));
            check(ResolutionPolicy.launchMsaa(saved, false) == 1);
        }
        for (int percent : new int[]{100,125,150,175,200}) check(ResolutionPolicy.renderPercent(percent) == percent);
        for (Object bad : new Object[]{null, 0, 1, 115, 225, "125", false}) check(ResolutionPolicy.renderPercent(bad) == 100);
        check(ResolutionPolicy.msaaSamples(8) == 4);
        for (int samples : new int[]{1,2,4}) check(ResolutionPolicy.msaaSamples(samples) == samples);
        for (Object bad : new Object[]{null, 0, -1, 7, 16, "8", false}) check(ResolutionPolicy.msaaSamples(bad) == 4);
        check(ResolutionPolicy.migrate(-1, false, false, 3, true, false) == 0);
        check(ResolutionPolicy.migrate(-1, true, true, 3, true, false) == 0);
        check(ResolutionPolicy.migrate(-1, true, false, 3, true, false) == 2);
        check(ResolutionPolicy.migrate(-1, true, false, 1, false, false) == 1);
        check(ResolutionPolicy.migrate(-1, true, true, 3, true, true) == 2);
        for (int mode=0;mode<3;mode++) {
            check(ResolutionPolicy.migrate(mode, true, false, 6, true, false) == mode);
            for (int recommended=1;recommended<=8;recommended++) {
                ResolutionPolicy plain = new ResolutionPolicy(mode, recommended, 6, true, false);
                check(plain.scale == (mode == 0 ? recommended : mode == 1 ? 1 : 6));
                check(plain.fullFrame == (mode != 1) && !plain.stretch);
                ResolutionPolicy stretched = new ResolutionPolicy(mode, recommended, 99, true, true);
                check(stretched.stretch == (mode == 2));
                check(stretched.fullFrame == (mode == 0));
                check(stretched.scale <= 8);
            }
        }
        System.out.println("Resolution migration and three render modes passed");
    }
}
