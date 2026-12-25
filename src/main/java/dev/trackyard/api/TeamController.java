package dev.trackyard.api;

import dev.trackyard.account.Caller;
import dev.trackyard.account.Teams;
import dev.trackyard.account.Teams.ApiKey;
import dev.trackyard.account.Teams.Member;
import dev.trackyard.account.Teams.NewApiKey;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** SecurityConfig lets every member read this, but only the owner change it. */
@RestController
@RequestMapping("/api/team")
public class TeamController {

    private final Teams teams;
    private final DemoLimits demoLimits;

    public TeamController(Teams teams, DemoLimits demoLimits) {
        this.teams = teams;
        this.demoLimits = demoLimits;
    }

    public record Team(List<Member> members, List<ApiKey> apiKeys) {
    }

    public record KeyRequest(@NotBlank @Size(max = 100) String name) {
    }

    public record NewInvite(String token) {
    }

    @GetMapping
    public Team get(@AuthenticationPrincipal Caller caller) {
        return new Team(teams.members(caller.teamId()), teams.apiKeys(caller.teamId()));
    }

    @PostMapping("/invites")
    @ResponseStatus(HttpStatus.CREATED)
    public NewInvite invite(@AuthenticationPrincipal Caller caller) {
        demoLimits.refuseInDemo(caller); // it would be a way around closed sign-ups
        return new NewInvite(teams.invite(caller.teamId()));
    }

    @DeleteMapping("/members/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeMember(@AuthenticationPrincipal Caller caller, @PathVariable UUID id) {
        requireFound(teams.removeMember(caller.teamId(), id), "No member with this id who can be removed");
    }

    /** The answer holds the secret key. It is never shown again. */
    @PostMapping("/keys")
    @ResponseStatus(HttpStatus.CREATED)
    public NewApiKey createKey(@AuthenticationPrincipal Caller caller, @Valid @RequestBody KeyRequest request) {
        return teams.createApiKey(caller.teamId(), request.name().strip());
    }

    @DeleteMapping("/keys/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteKey(@AuthenticationPrincipal Caller caller, @PathVariable UUID id) {
        requireFound(teams.deleteApiKey(caller.teamId(), id), "No API key with this id");
    }

    private static void requireFound(boolean found, String message) {
        if (!found) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, message);
        }
    }
}
