package dev.moduled.videodate;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public final class VideoDateTextTest {

    @Test
    public void prefixesCaptionAndHandlesAnEmptyCaption() {
        assertEquals("May 4 · Hello", VideoDateText.prefix("May 4", "Hello"));
        assertEquals("May 4", VideoDateText.prefix("May 4", ""));
    }

    @Test
    public void replacesOnlyThePreviouslyAppliedPrefix() {
        String displayed = "May 4 · Hello";
        String caption = VideoDateText.withoutPreviousPrefix(displayed, "May 4 · ");
        assertEquals("Jun 8 · Hello", VideoDateText.prefix("Jun 8", caption));
    }

    @Test
    public void leavesTextUntouchedWhenTheOldPrefixIsAbsent() {
        assertEquals("Hello", VideoDateText.withoutPreviousPrefix("Hello", "May 4 · "));
        assertEquals("Hello", VideoDateText.withoutPreviousPrefix("Hello", null));
    }
}
