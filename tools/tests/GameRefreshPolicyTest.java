/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. https://mozilla.org/MPL/2.0/
 */
package org.touchhle.android;

/** Compile with GameRefreshPolicy.java and run on a desktop JVM. */
public final class GameRefreshPolicyTest {
    private static void check(float expected, int cap, boolean surface, float... rates) {
        float result = GameRefreshPolicy.target(cap, surface, rates);
        if (result != expected) throw new AssertionError("cap=" + cap + " surface=" + surface
                + " expected=" + expected + " actual=" + result);
    }

    private static void checkCaps() {
        for (Object invalid : new Object[]{null, "120", true, -1, 1001, 1.5f}) {
            if (GameRefreshPolicy.cap(invalid) != 60) throw new AssertionError("bad default");
        }
        int[] expected = {30, 60, 70, 90, 120, 144, 165, 240, 360, 0};
        for (int limit : expected) {
            int[] choices = GameRefreshPolicy.choices(limit);
            if (!java.util.Arrays.equals(choices, expected)) throw new AssertionError("picker order");
            choices[0] = -1;
        }
        for (int cap = 0; cap <= 1000; cap++) {
            if (GameRefreshPolicy.cap(cap) != cap) throw new AssertionError("lost saved limit " + cap);
            String argument = cap == 0 ? "--fps-limit=off" : "--fps-limit=" + cap;
            if (!argument.equals(GameRefreshPolicy.argument(cap))) throw new AssertionError(argument);
            int count = 0;
            for (int item : GameRefreshPolicy.choices(cap)) if (item == cap) count++;
            if (count != 1) throw new AssertionError("selection count=" + count + " cap=" + cap);
        }
        if (!"--fps-limit=60".equals(GameRefreshPolicy.argument(-1))) throw new AssertionError();
    }

    public static void main(String[] args) {
        checkCaps();
        check(120, 120, true, 60, 90, 120, 144);
        check(144, 144, true, 120, 144, 165);
        check(144, 360, true, 60, 144);
        check(0, 120, true, 60);
        check(165, 144, false, 60, 120, 165);
        for (boolean surface : new boolean[]{false, true}) {
            check(0, 0, surface);
            check(0, 0, surface, 59.94f, 60, 60.01f, Float.NaN, Float.POSITIVE_INFINITY);
            check(0, 30, surface, 90, 120);
            check(0, 60, surface, 120, 60);
            check(0, -1, surface, 90, 120);
            check(144, 0, surface, 90, 144, 120, 60);
            check(90, 120, surface, 60, 90);
            check(120, 120, surface, 144, 120, 90);
        }
        check(90, 70, false, 144, 120, 60, 90);
        check(70, 70, true, 144, 120, 60, 90);
    }
}
