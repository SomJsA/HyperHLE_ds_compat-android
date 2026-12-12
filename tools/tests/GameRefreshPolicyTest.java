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

    public static void main(String[] args) {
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
