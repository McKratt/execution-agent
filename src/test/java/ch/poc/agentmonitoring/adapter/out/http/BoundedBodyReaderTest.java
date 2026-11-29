package ch.poc.agentmonitoring.adapter.out.http;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

/**
 * Unit tests of {@link BoundedBodyReader}: size cap, truncation flag, UTF-8 decoding, and the
 * guarantee that the stream is not read beyond the cap.
 */
class BoundedBodyReaderTest {

    @Test
    void should_return_whole_body_when_body_is_smaller_than_cap() throws IOException {
        BoundedBodyReader.Body body = BoundedBodyReader.read(stream("{\"status\":\"UP\"}"), 100);

        assertThat(body.text()).isEqualTo("{\"status\":\"UP\"}");
        assertThat(body.truncated()).isFalse();
    }

    @Test
    void should_not_flag_truncation_when_body_size_equals_cap() throws IOException {
        BoundedBodyReader.Body body = BoundedBodyReader.read(stream("abcde"), 5);

        assertThat(body.text()).isEqualTo("abcde");
        assertThat(body.truncated()).isFalse();
    }

    @Test
    void should_truncate_body_when_body_is_larger_than_cap() throws IOException {
        BoundedBodyReader.Body body = BoundedBodyReader.read(stream("a".repeat(100)), 10);

        assertThat(body.text()).isEqualTo("a".repeat(10));
        assertThat(body.truncated()).isTrue();
    }

    @Test
    void should_read_at_most_cap_plus_one_byte_when_stream_is_endless() throws IOException {
        CountingEndlessStream endless = new CountingEndlessStream();

        BoundedBodyReader.Body body = BoundedBodyReader.read(endless, 1024);

        assertThat(body.truncated()).isTrue();
        assertThat(body.text()).hasSize(1024);
        assertThat(endless.read <= 1025).isTrue();
    }

    @Test
    void should_decode_utf8_when_body_contains_multibyte_characters() throws IOException {
        BoundedBodyReader.Body body = BoundedBodyReader.read(stream("Genève été"), 100);

        assertThat(body.text()).isEqualTo("Genève été");
    }

    @Test
    void should_not_split_multibyte_character_when_cap_falls_inside_it() throws IOException {
        // "aé" = 0x61 0xC3 0xA9: a cap of 2 bytes falls inside "é".
        BoundedBodyReader.Body body = BoundedBodyReader.read(stream("aé"), 2);

        assertThat(body.text()).isEqualTo("a");
        assertThat(body.truncated()).isTrue();
    }

    @Test
    void should_replace_malformed_bytes_when_body_is_not_utf8() throws IOException {
        BoundedBodyReader.Body body = BoundedBodyReader.read(new ByteArrayInputStream(new byte[] { 'o', (byte) 0xFF, 'k' }),
                100);

        assertThat(body.text()).isEqualTo("o�k");
    }

    @Test
    void should_return_empty_body_when_stream_is_null() throws IOException {
        BoundedBodyReader.Body body = BoundedBodyReader.read(null, 10);

        assertThat(body.text()).isEmpty();
        assertThat(body.truncated()).isFalse();
    }

    private static InputStream stream(String text) {
        return new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
    }

    /** Endless stream of 'x' counting the bytes handed out. */
    private static final class CountingEndlessStream extends InputStream {

        private long read;

        @Override
        public int read() {
            read++;
            return 'x';
        }

        @Override
        public int read(byte[] buffer, int offset, int length) {
            for (int i = 0; i < length; i++) {
                buffer[offset + i] = 'x';
            }
            read += length;
            return length;
        }
    }
}
