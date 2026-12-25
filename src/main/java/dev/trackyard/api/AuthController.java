package dev.trackyard.api;

import dev.trackyard.account.Accounts;
import dev.trackyard.account.Accounts.Profile;
import dev.trackyard.account.Caller;
import dev.trackyard.account.LoginLimiter;
import dev.trackyard.account.Teams;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Duration;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final Accounts accounts;
    private final Teams teams;
    private final LoginLimiter limiter;

    public AuthController(Accounts accounts, Teams teams, LoginLimiter limiter) {
        this.accounts = accounts;
        this.teams = teams;
        this.limiter = limiter;
    }

    /** With an {@code invite}, the team name is not used. */
    public record SignUpRequest(String email, String password, String teamName, String invite) {
    }

    public record LoginRequest(String email, String password) {
    }

    public record Invite(String teamName) {
    }

    /**
     * Who is logged in, or 204 for nobody. The dashboard asks this first.
     *
     * @param csrf reading it makes sure the browser gets the CSRF cookie
     */
    @GetMapping("/me")
    public ResponseEntity<Profile> me(@AuthenticationPrincipal Caller caller, CsrfToken csrf) {
        csrf.getToken();
        return caller == null || caller.userId() == null
                ? ResponseEntity.noContent().build()
                : ResponseEntity.ok(accounts.profile(caller.userId()));
    }

    @PostMapping("/signup")
    public ResponseEntity<Profile> signUp(@RequestBody SignUpRequest body, HttpServletRequest request) {
        try {
            UUID userId = accounts.signUp(body.email(), body.password(), body.teamName(), body.invite());
            return loggedIn(HttpStatus.CREATED, userId, request);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        } catch (DuplicateKeyException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This email already has an account. Log in instead.");
        }
    }

    @PostMapping("/login")
    public ResponseEntity<Profile> logIn(@RequestBody LoginRequest body, HttpServletRequest request) {
        String who = body.email() + " " + request.getRemoteAddr();
        if (limiter.isBlocked(who)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                    "Too many wrong passwords. Try again in 15 minutes.");
        }
        UUID userId = accounts.checkPassword(body.email(), body.password()).orElseThrow(() -> {
            limiter.failed(who);
            return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "The email or password is wrong");
        });
        limiter.succeeded(who);
        return loggedIn(HttpStatus.OK, userId, request);
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logOut(
            @CookieValue(name = "session", required = false) String token, HttpServletRequest request) {
        if (token != null) {
            accounts.endSession(token);
        }
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, sessionCookie("", Duration.ZERO, request))
                .build();
    }

    /** Lets the sign-up page show which team an invite is for. */
    @GetMapping("/invites/{token}")
    public Invite invite(@PathVariable String token) {
        return teams.invitedTo(token).map(Invite::new).orElseThrow(() -> new ResponseStatusException(
                HttpStatus.NOT_FOUND, "This invite link has expired or was already used. Ask for a new one."));
    }

    private ResponseEntity<Profile> loggedIn(HttpStatus status, UUID userId, HttpServletRequest request) {
        String token = accounts.startSession(userId);
        return ResponseEntity.status(status)
                .header(HttpHeaders.SET_COOKIE, sessionCookie(token, Accounts.SESSION_LENGTH, request))
                .body(accounts.profile(userId));
    }

    /** HttpOnly hides the cookie from JavaScript, and Lax stops other websites from using it in forms. */
    private static String sessionCookie(String token, Duration age, HttpServletRequest request) {
        return ResponseCookie.from("session", token)
                .path("/")
                .httpOnly(true)
                .secure(request.isSecure())
                .sameSite("Lax")
                .maxAge(age)
                .build()
                .toString();
    }
}
