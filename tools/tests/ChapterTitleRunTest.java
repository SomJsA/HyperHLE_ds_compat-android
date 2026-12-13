package org.touchhle.android;

public final class ChapterTitleRunTest {
    private static void check(String text, String expected) {
        ChapterTitleRun run = new ChapterTitleRun(text);
        String initial = "";
        int position = 0;
        for (int i = 0; i < run.size(); i++) {
            if (run.start(i) != position || run.end(i) <= position) throw new AssertionError(text);
            if (run.highlight(i)) initial += text.substring(position, run.end(i));
            position = run.end(i);
        }
        if (position != text.length() || !expected.equals(initial)) throw new AssertionError(text);
    }
    public static void main(String[] args) {
        check("", "");
        check(" \t\u3000", "");
        check("当初善意", "当");
        check("\u3000\u00a0Happy", "H");
        check("\ufeff  A\u030aring", "A\u030a");
        check("\ud840\udc00一", "\ud840\udc00");
        check("か\u3099めん", "か\u3099");
        check("Étage", "É");
    }
}
