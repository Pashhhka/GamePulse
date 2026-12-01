package com.gamepulse.identity.infrastructure;

import com.gamepulse.identity.api.ApiProblem;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;

final class AuthRequestFilter extends OncePerRequestFilter {
    private static final int MAX_BODY_BYTES = 8192;

    private final RequestMatcher registration;
    private final RequestMatcher login;
    private final RequestMatcher profile;
    private final HandlerExceptionResolver problems;
    private final AuthRateLimiter limiter = new AuthRateLimiter(10_000, System::nanoTime);

    AuthRequestFilter(RequestMatcher registration, RequestMatcher login, RequestMatcher profile,
                      HandlerExceptionResolver problems) {
        this.registration = registration;
        this.login = login;
        this.profile = profile;
        this.problems = problems;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        boolean isRegistration = registration.matches(request);
        boolean isLogin = login.matches(request);
        if (!isRegistration && !isLogin && !profile.matches(request)) {
            chain.doFilter(request, response);
            return;
        }

        long delay = isRegistration || isLogin
                ? limiter.retryAfter(request.getRemoteAddr(), isRegistration ? "register" : "login") : 0;
        if (delay > 0) {
            response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(delay));
            problems.resolveException(request, response, null, ApiProblem.RATE_LIMIT_EXCEEDED.failure());
            return;
        }

        if (request.getContentLengthLong() > MAX_BODY_BYTES) {
            problems.resolveException(request, response, null, ApiProblem.REQUEST_TOO_LARGE.failure());
            return;
        }
        byte[] body = request.getInputStream().readNBytes(MAX_BODY_BYTES + 1);
        if (body.length > MAX_BODY_BYTES) {
            problems.resolveException(request, response, null, ApiProblem.REQUEST_TOO_LARGE.failure());
            return;
        }
        chain.doFilter(new BufferedRequest(request, body), response);
    }

    private static final class BufferedRequest extends HttpServletRequestWrapper {
        private final ServletInputStream input;

        private BufferedRequest(HttpServletRequest request, byte[] body) {
            super(request);
            ByteArrayInputStream bytes = new ByteArrayInputStream(body);
            this.input = new ServletInputStream() {
                @Override
                public int read() {
                    return bytes.read();
                }

                @Override
                public int read(byte[] buffer, int offset, int length) {
                    return bytes.read(buffer, offset, length);
                }

                @Override
                public boolean isFinished() {
                    return bytes.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener listener) {
                    throw new IllegalStateException("Auth request bodies are read synchronously");
                }
            };
        }

        @Override
        public ServletInputStream getInputStream() {
            return input;
        }

        @Override
        public BufferedReader getReader() throws IOException {
            String encoding = getCharacterEncoding() == null ? "UTF-8" : getCharacterEncoding();
            return new BufferedReader(new InputStreamReader(input, encoding));
        }
    }
}
