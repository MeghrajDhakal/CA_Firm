package com.dbhattarai.firm.publicsite.filter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Enforces the 64KB request body limit on public consultation POST endpoints,
 * matching the Express gateway payload guard with a structured HTTP 413 JSON response.
 */
@Component
@Order(100)
public class PayloadSizeLimitFilter extends OncePerRequestFilter {

    public static final String PAYLOAD_TOO_LARGE_ATTR =
            PayloadSizeLimitFilter.class.getName() + ".PAYLOAD_TOO_LARGE";
    private static final long MAX_BYTES = 64L * 1024L;

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if (!"POST".equalsIgnoreCase(request.getMethod())) {
            return true;
        }
        String uri = request.getRequestURI();
        return !("/api/consultations/book".equals(uri)
                || "/api/consultations/quick-callback".equals(uri));
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        long contentLength = request.getContentLengthLong();
        if (contentLength > MAX_BYTES) {
            writePayloadTooLargeResponse(response);
            return;
        }

        SizeLimitedRequestWrapper wrapped = new SizeLimitedRequestWrapper(request, MAX_BYTES);
        filterChain.doFilter(wrapped, response);
    }

    private static void writePayloadTooLargeResponse(HttpServletResponse response) throws IOException {
        response.setStatus(413);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(
                "{\"success\":false,\"error\":\"Request payload exceeds 64KB limit.\"}");
    }

    private static final class SizeLimitedRequestWrapper extends HttpServletRequestWrapper {

        private final long maxBytes;

        private SizeLimitedRequestWrapper(HttpServletRequest request, long maxBytes) {
            super(request);
            this.maxBytes = maxBytes;
        }

        @Override
        public ServletInputStream getInputStream() throws IOException {
            return new CountingServletInputStream(super.getInputStream(), this, maxBytes);
        }

        @Override
        public BufferedReader getReader() throws IOException {
            String encoding = getCharacterEncoding();
            return new BufferedReader(new InputStreamReader(
                    getInputStream(),
                    encoding != null ? encoding : StandardCharsets.UTF_8.name()));
        }
    }

    private static final class CountingServletInputStream extends ServletInputStream {

        private final ServletInputStream delegate;
        private final HttpServletRequest request;
        private final long maxBytes;
        private long bytesRead = 0;

        private CountingServletInputStream(
                ServletInputStream delegate,
                HttpServletRequest request,
                long maxBytes) {
            this.delegate = delegate;
            this.request = request;
            this.maxBytes = maxBytes;
        }

        private void count(long added) throws IOException {
            if (added > 0) {
                bytesRead += added;
                if (bytesRead > maxBytes) {
                    request.setAttribute(PAYLOAD_TOO_LARGE_ATTR, Boolean.TRUE);
                    throw new IOException("Request payload exceeds 64KB limit.");
                }
            }
        }

        @Override
        public int read() throws IOException {
            int b = delegate.read();
            if (b != -1) {
                count(1);
            }
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int n = delegate.read(b, off, len);
            count(n);
            return n;
        }

        @Override
        public boolean isFinished() {
            return delegate.isFinished();
        }

        @Override
        public boolean isReady() {
            return delegate.isReady();
        }

        @Override
        public void setReadListener(ReadListener readListener) {
            delegate.setReadListener(readListener);
        }
    }
}
