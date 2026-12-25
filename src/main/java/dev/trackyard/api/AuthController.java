package dev.trackyard.api;

import dev.trackyard.account.AccountProperties;
import dev.trackyard.account.Accounts;
import dev.trackyard.account.Accounts.Profile;
import dev.trackyard.account.AttemptLimiter;
import dev.trackyard.account.Caller;
import dev.trackyard.account.Teams;
import dev.trackyard.demo.DemoTeams;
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
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final Accounts accounts;
    private final Teams teams;
    private final DemoTeams demos;
    private final AccountProperties settings;
    /** Slows down password guessing. */
    private final AttemptLimiter wrongPasswords = new AttemptLimiter(10, Duration.ofMinutes(15));
    private final AttemptLimiter newDemos = new AttemptLimiter(10, Duration.ofHours(1));

    public AuthController(Accounts accounts, Teams teams, DemoTeams demos, AccountProperties settings) {
        this.accounts = accounts;
        this.teams = teams;
        this.demos = demos;
        this.settings = settings;
    }

    /** With an {@code invite}, the team name is not used. */
    public record SignUpRequest(String email, String password, String teamName, String invite) {
    }

    public record LoginRequest(String email, String password) {
    }

    public record Invite(String teamName) {
    }

    /** What the login page should offer. */
    public record Options(boolean signup, boolean demo) {
    }

    public record PasswordRequest(String current, String next) {
    }

    public record DemoStarted(Profile profile, UUID runId) {
    }

    @GetMapping("/options")
    public Options options() {
        return new Options(settings.signup(), settings.demo());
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
        if (!settings.signup() && body.invite() == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You need an invite link to join");
        }
        try {
            UUID userId = accounts.signUp(body.email(), body.password(), body.teamName(), body.invite());
            return loggedIn(HttpStatus.CREATED, userId, request).body(accounts.profile(userId));
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        } catch (DuplicateKeyException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This email already has an account. Log in instead.");
        }
    }

    @PostMapping("/login")
    public ResponseEntity<Profile> logIn(@RequestBody LoginRequest body, HttpServletRequest request) {
        // With the address, so nobody can lock out someone else
        String who = body.email() + " " + request.getRemoteAddr();
        if (wrongPasswords.isBlocked(who)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                    "Too many wrong passwords. Try again in 15 minutes.");
        }
        UUID userId = accounts.checkPassword(body.email(), body.password()).orElseThrow(() -> {
            wrongPasswords.count(who);
            return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "The email or password is wrong");
        });
        wrongPasswords.reset(who);
        return loggedIn(HttpStatus.OK, userId, request).body(accounts.profile(userId));
    }

    @PostMapping("/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void changePassword(@AuthenticationPrincipal Caller caller, @RequestBody PasswordRequest body,
            @CookieValue(name = "session", required = false) String token) {
        if (caller == null || caller.userId() == null || token == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Log in first");
        }
        String who = caller.userId().toString();
        if (wrongPasswords.isBlocked(who)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                    "Too many wrong passwords. Try again in 15 minutes.");
        }
        try {
            if (!accounts.changePassword(caller.userId(), body.current(), body.next(), token)) {
                wrongPasswords.count(who);
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Your current password is wrong");
            }
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
        wrongPasswords.reset(who);
    }

    /** Lets a visitor in without an account, in a new team with examples. */
    @PostMapping("/demo")
    public ResponseEntity<DemoStarted> startDemo(HttpServletRequest request) {
        if (!settings.demo()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "There is no demo here");
        }
        String who = request.getRemoteAddr();
        if (newDemos.isBlocked(who)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                    "Too many demos were started from your network. Try again in an hour.");
        }
        newDemos.count(who);
        DemoTeams.Demo demo = demos.create();
        return loggedIn(HttpStatus.CREATED, demo.userId(), request)
                .body(new DemoStarted(accounts.profile(demo.userId()), demo.runId()));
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

    private ResponseEntity.BodyBuilder loggedIn(HttpStatus status, UUID userId, HttpServletRequest request) {
        String token = accounts.startSession(userId);
        return ResponseEntity.status(status)
                .header(HttpHeaders.SET_COOKIE, sessionCookie(token, Accounts.SESSION_LENGTH, request));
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
