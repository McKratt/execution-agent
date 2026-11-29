package ch.poc.agentmonitoring.adapter.out.ai;

import java.util.regex.Pattern;

/**
 * Wraps text coming from a monitored application (probe body excerpts, fetched bodies) in an
 * {@code <untrusted-data>} block before it is shown to the model (contract section 1.2).
 * <p>
 * Any opening or closing marker found inside the content is neutralised first, so that the
 * content cannot close the block and pretend to be instructions.
 */
final class UntrustedContent {

    static final String REMOVED_MARKER = "[removed-marker]";

    /** {@code <untrusted-data} and {@code </untrusted-data}, case-insensitive, tolerant to blanks. */
    private static final Pattern MARKER = Pattern.compile("<\\s*/?\\s*untrusted-data", Pattern.CASE_INSENSITIVE);

    /** Characters that could break out of the {@code source} attribute. */
    private static final Pattern UNSAFE_ATTRIBUTE_CHARACTERS = Pattern.compile("[\"<>\\r\\n]");

    private UntrustedContent() {
    }

    /**
     * @param targetName name of the target the content comes from
     * @param path path the content was read from
     * @param content the untrusted content
     * @return the content wrapped in an {@code <untrusted-data>} block
     */
    static String wrap(String targetName, String path, String content) {
        String source = "target=" + sanitizeAttribute(targetName) + " path=" + sanitizeAttribute(path);
        return "<untrusted-data source=\"" + source + "\">\n" + neutralize(content) + "\n</untrusted-data>";
    }

    /**
     * @param content untrusted content, may be {@code null}
     * @return the content where every untrusted-data marker is replaced by {@value #REMOVED_MARKER}
     */
    static String neutralize(String content) {
        if (content == null) {
            return "";
        }
        return MARKER.matcher(content).replaceAll(REMOVED_MARKER);
    }

    private static String sanitizeAttribute(String value) {
        if (value == null) {
            return "";
        }
        return UNSAFE_ATTRIBUTE_CHARACTERS.matcher(value).replaceAll("_");
    }
}
