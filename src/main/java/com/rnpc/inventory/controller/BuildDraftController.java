package com.rnpc.inventory.controller;

import com.rnpc.inventory.entity.User;
import com.rnpc.inventory.service.BuildDraftService;
import com.rnpc.inventory.service.UserService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

/**
 * The signed-in account's build in progress, for the PC builder. The filter chain leaves /build open,
 * so each route checks for a signed-in account itself and answers 401 without one.
 * <p>
 * Saving and emptying are separate routes, and the save refuses an empty build: an empty screen can
 * never be saved over what the account holds. The write routes take JSON only, which another site's
 * form cannot send (the app has no CSRF token).
 */
@RestController
@RequestMapping("/build/draft")
public class BuildDraftController {

    /** What is sent and answered: the version the picks were made from, and slot -> part id. */
    public record Draft(Long version, Map<String, Integer> picks) {
    }

    private final BuildDraftService drafts;
    private final UserService userService;

    @Autowired
    public BuildDraftController(BuildDraftService drafts, UserService userService) {
        this.drafts = drafts;
        this.userService = userService;
    }

    @GetMapping
    public Draft read(Authentication authentication) {
        return drafts.find(accountId(authentication))
                .map(draft -> new Draft(draft.getVersion(), draft.getPicks()))
                .orElseGet(() -> new Draft(null, Map.of()));
    }

    /** 400 for no picks, 409 with the stored build if it changed since the version sent. */
    @PutMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Draft> save(@RequestBody Draft sent, Authentication authentication) {
        Long userId = accountId(authentication);
        try {
            return answer(drafts.save(userId, sent.version(), sent.picks()));
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    /** Clear All: the only route that empties a draft. Any picks sent with it are ignored. */
    @PostMapping(path = "/clear", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Draft> clear(@RequestBody Draft sent, Authentication authentication) {
        return answer(drafts.clear(accountId(authentication), sent.version()));
    }

    private static ResponseEntity<Draft> answer(BuildDraftService.Outcome outcome) {
        return ResponseEntity.status(outcome.saved() ? HttpStatus.OK : HttpStatus.CONFLICT)
                .body(new Draft(outcome.version(), outcome.picks()));
    }

    private Long accountId(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        return userService.findByUsername(authentication.getName())
                .map(User::getId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
    }
}
