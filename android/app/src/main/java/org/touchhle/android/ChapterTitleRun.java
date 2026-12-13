package org.touchhle.android;

import java.text.BreakIterator;
import java.util.Arrays;
import java.util.Locale;

/** Immutable glyph boundaries shared by title fitting and drawing. */
final class ChapterTitleRun {
    final String text;
    private final int[] ends;
    private final int firstVisible;

    ChapterTitleRun(String text) {
        this.text = text;
        BreakIterator it = BreakIterator.getCharacterInstance(Locale.ROOT);
        it.setText(text);
        int[] offsets = new int[text.length()];
        int count = 0, initial = -1;
        int start = it.first();
        for (int end = it.next(); end != BreakIterator.DONE; end = it.next()) {
            int cp = text.codePointAt(start);
            if (initial < 0 && !Character.isWhitespace(cp) && !Character.isSpaceChar(cp)
                    && Character.getType(cp) != Character.FORMAT) {
                initial = count;
            }
            offsets[count++] = end;
            start = end;
        }
        ends = Arrays.copyOf(offsets, count);
        firstVisible = initial;
    }

    int size() { return ends.length; }
    int start(int index) { return index == 0 ? 0 : ends[index - 1]; }
    int end(int index) { return ends[index]; }
    boolean highlight(int index) { return index == firstVisible; }
}
