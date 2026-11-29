package ch.poc.agentmonitoring.adapter.out.http;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/**
 * Reads at most a fixed number of bytes of a response body and decodes them as UTF-8. The rest
 * of the stream is never read, so a huge or endless response cannot exhaust memory.
 */
final class BoundedBodyReader {

    private BoundedBodyReader() {
    }

    /**
     * @param in the body stream, may be {@code null} (treated as empty); not closed
     * @param maxBytes maximum number of bytes kept (strictly positive)
     * @return the decoded text (malformed input replaced by U+FFFD) and whether the body was
     *         longer than {@code maxBytes}
     * @throws IOException when reading fails
     */
    static Body read(InputStream in, int maxBytes) throws IOException {
        if (maxBytes <= 0) {
            throw new IllegalArgumentException("maxBytes must be positive");
        }
        if (in == null) {
            return new Body("", false);
        }
        // One extra byte tells whether the body is longer than the cap.
        byte[] bytes = in.readNBytes(maxBytes == Integer.MAX_VALUE ? maxBytes : maxBytes + 1);
        boolean truncated = bytes.length > maxBytes;
        int length = truncated ? maxBytes : bytes.length;
        if (truncated) {
            // Do not cut a multi-byte UTF-8 sequence: drop its leading bytes (at most 3).
            int dropped = 0;
            while (length > 0 && dropped < 3 && (bytes[length] & 0xC0) == 0x80) {
                length--;
                dropped++;
            }
            if (length > 0 && (bytes[length] & 0xC0) != 0xC0 && dropped > 0) {
                // Not a valid sequence start: keep the original cut, the decoder replaces it.
                length = maxBytes;
            }
        }
        return new Body(decode(bytes, length), truncated);
    }

    private static String decode(byte[] bytes, int length) {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPLACE)
                    .onUnmappableCharacter(CodingErrorAction.REPLACE)
                    .decode(ByteBuffer.wrap(bytes, 0, length))
                    .toString();
        }
        catch (CharacterCodingException exception) {
            // Cannot happen with REPLACE actions.
            throw new IllegalStateException(exception);
        }
    }

    /**
     * @param text the decoded (possibly truncated) body
     * @param truncated whether bytes were left unread after the cap
     */
    record Body(String text, boolean truncated) {
    }
}
