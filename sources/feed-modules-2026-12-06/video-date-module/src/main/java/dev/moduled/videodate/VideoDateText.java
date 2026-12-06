package dev.moduled.videodate;

/** Small, Android-independent helpers for the date prefix placed in a caption. */
final class VideoDateText {

    private VideoDateText() {
    }

    static String prefix(String date, String caption) {
        if (date == null || date.isEmpty()) {
            return caption == null ? "" : caption;
        }
        String text = caption == null ? "" : caption;
        return date + (text.isEmpty() ? "" : " · ") + text;
    }

    static String withoutPreviousPrefix(String text, String previousPrefix) {
        if (text == null) {
            return "";
        }
        if (previousPrefix == null || previousPrefix.isEmpty()
                || !text.startsWith(previousPrefix)) {
            return text;
        }
        return text.substring(previousPrefix.length());
    }
}
