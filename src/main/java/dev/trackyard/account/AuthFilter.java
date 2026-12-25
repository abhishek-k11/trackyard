package dev.trackyard.account;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Finds out who a request comes from: a browser with a session cookie, or an
 * app with "Authorization: Bearer ty_...".
 */
class AuthFilter extends OncePerRequestFilter {

    static final String SESSION_COOKIE = "session";
    private static final String BEARER = "Bearer ";

    private final Accounts accounts;
    private final SecurityContextRepository contexts = new RequestAttributeSecurityContextRepository();

    AuthFilter(Accounts accounts) {
        this.accounts = accounts;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/api/"); // the page itself is public
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        findCaller(request).ifPresent(caller -> {
            SecurityContext context = SecurityContextHolder.createEmptyContext();
            context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                    caller, null, AuthorityUtils.createAuthorityList(roles(caller))));
            SecurityContextHolder.setContext(context);
            // Without this, Spring takes every request for a new login and replaces the
            // CSRF token each time, so requests that overlap would be refused
            contexts.saveContext(context, request, response);
        });
        chain.doFilter(request, response);
    }

    /**
     * With an Authorization header the cookie is ignored. SecurityConfig skips
     * the CSRF check for such requests, which is only safe without the cookie.
     */
    private Optional<Caller> findCaller(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header != null) {
            return header.startsWith(BEARER)
                    ? accounts.findByApiKey(header.substring(BEARER.length()).strip())
                    : Optional.empty();
        }
        Cookie[] cookies = request.getCookies();
        return cookies == null ? Optional.empty() : List.of(cookies).stream()
                .filter(cookie -> cookie.getName().equals(SESSION_COOKIE))
                .findFirst()
                .flatMap(cookie -> accounts.findBySession(cookie.getValue()));
    }

    private static List<String> roles(Caller caller) {
        if (caller.userId() == null) {
            return List.of("KEY");
        }
        return caller.owner() ? List.of("USER", "OWNER") : List.of("USER");
    }
}
