package ch.poc.remediation.support;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Pattern;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingRequestWrapper;
import org.springframework.web.util.ContentCachingResponseWrapper;

/**
 * Records, as text, what really crosses the wire to {@code /mcp}: request line, headers (the value of Authorization is
 * replaced), body, then status, headers and body of the answer. For the tests that document the protocol; imported by
 * the test that needs it, so it exists only in its own Spring context.
 */
@TestConfiguration(proxyBeanMethods = false)
public class WireCapture {

    private static final List<String> EXCHANGES = new CopyOnWriteArrayList<>();
    private static final Pattern A_JWT = Pattern.compile("eyJ[A-Za-z0-9_-]{10,}(\\.[A-Za-z0-9_-]*)*");

    public static List<String> exchanges() {
        return Collections.unmodifiableList(EXCHANGES);
    }

    public static void clear() {
        EXCHANGES.clear();
    }

    @Bean
    FilterRegistrationBean<OncePerRequestFilter> wireCaptureFilter() {
        var registration = new FilterRegistrationBean<OncePerRequestFilter>(new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                    FilterChain chain) throws ServletException, IOException {
                if (!request.getRequestURI().equals("/mcp")) {
                    chain.doFilter(request, response);
                    return;
                }
                var cachedRequest = new ContentCachingRequestWrapper(request, 1 << 20);
                var cachedResponse = new ContentCachingResponseWrapper(response);
                try {
                    chain.doFilter(cachedRequest, cachedResponse);
                }
                finally {
                    if (!cachedRequest.isAsyncStarted()) {
                        EXCHANGES.add(describe(cachedRequest, cachedResponse));
                    }
                    cachedResponse.copyBodyToResponse();
                }
            }
        });
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }

    private static String describe(ContentCachingRequestWrapper request, ContentCachingResponseWrapper response) {
        var text = new StringBuilder();
        text.append(request.getMethod()).append(' ').append(request.getRequestURI()).append('\n');
        Collections.list(request.getHeaderNames()).forEach(name -> {
            var lower = name.toLowerCase();
            if (lower.equals("host") || lower.equals("user-agent") || lower.equals("connection")
                    || lower.equals("content-length") || lower.equals("accept-encoding") || lower.equals("http2-settings")
                    || lower.equals("upgrade")) {
                return;
            }
            var value = lower.equals("authorization") ? "Bearer <redacted>" : request.getHeader(name);
            text.append(name).append(": ").append(value).append('\n');
        });
        text.append('\n').append(new String(request.getContentAsByteArray(), StandardCharsets.UTF_8)).append("\n\n");
        text.append("HTTP ").append(response.getStatus()).append('\n');
        response.getHeaderNames().forEach(name -> {
            if (!name.equalsIgnoreCase("Content-Length") && !name.equalsIgnoreCase("Date")
                    && !name.equalsIgnoreCase("Keep-Alive") && !name.equalsIgnoreCase("Connection")
                    && !name.equalsIgnoreCase("Vary")) {
                text.append(name).append(": ").append(response.getHeader(name)).append('\n');
            }
        });
        text.append('\n').append(new String(response.getContentAsByteArray(), StandardCharsets.UTF_8));
        return A_JWT.matcher(text).replaceAll("<jwt>");
    }
}
