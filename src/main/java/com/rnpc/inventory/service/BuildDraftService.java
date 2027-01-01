package com.rnpc.inventory.service;

import com.rnpc.inventory.entity.BuildDraft;
import com.rnpc.inventory.repository.BuildDraftRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The build in progress kept against the account. A write says which version of the draft it was made
 * from, and is refused if the draft has changed since - on another device or in another tab - so that
 * nothing is overwritten unseen.
 */
@Service
public class BuildDraftService {

    /**
     * What a write came to. Either way, version and picks are the draft as it now stands: after a
     * refusal they are the other build, and writing again from that version replaces it. The version
     * is null while the account has no draft.
     */
    public record Outcome(boolean saved, Long version, Map<String, Integer> picks) {
    }

    private final BuildDraftRepository repo;

    @Autowired
    public BuildDraftService(BuildDraftRepository repo) {
        this.repo = repo;
    }

    public Optional<BuildDraft> find(Long userId) {
        return repo.findById(userId);
    }

    /**
     * Keeps these picks. It never empties a draft: only {@link #clear} does that, so that an empty
     * screen - after a logout, say - cannot be saved over the account's build.
     */
    public Outcome save(Long userId, Long baseVersion, Map<String, Integer> picks) {
        if (picks == null || picks.isEmpty()) {
            throw new IllegalArgumentException("A save cannot empty the draft.");
        }
        picks.forEach((slot, id) -> {
            if (!BuildDraft.SLOTS.contains(slot) || id == null || id < 1) {
                throw new IllegalArgumentException("Invalid selection: " + slot + "/" + id);
            }
        });
        return write(userId, baseVersion, picks);
    }

    /** The customer emptying their build on purpose. */
    public Outcome clear(Long userId, Long baseVersion) {
        return write(userId, baseVersion, Map.of());
    }

    /**
     * Empties the draft if an order just placed holds exactly these picks: that build is bought, and
     * is no longer in progress. Any difference leaves the draft alone.
     */
    public boolean clearIfOrdered(Long userId, Map<String, Integer> ordered) {
        BuildDraft draft = repo.findById(userId).orElse(null);
        if (draft == null || draft.getPicks().isEmpty() || !draft.getPicks().equals(ordered)) {
            return false;
        }
        // From the version just read, so a change landing meanwhile is not wiped.
        return clear(userId, draft.getVersion()).saved();
    }

    private Outcome write(Long userId, Long baseVersion, Map<String, Integer> picks) {
        BuildDraft draft = repo.findById(userId).orElse(null);
        if (draft == null) {
            if (picks.isEmpty()) return new Outcome(true, null, Map.of());
            draft = new BuildDraft(userId);
        } else if (draft.getPicks().equals(picks)) {
            // Already so - as when a save arrived but its answer did not, and it is sent again.
            return saved(draft);
        } else if (!Objects.equals(draft.getVersion(), baseVersion)) {
            return refused(draft);
        }

        draft.setPicks(picks);
        draft.setUpdatedAt(LocalDateTime.now());
        try {
            return saved(repo.saveAndFlush(draft));
        } catch (OptimisticLockingFailureException | DataIntegrityViolationException e) {
            // Another write landed between the read above and this one.
            BuildDraft current = repo.findById(userId).orElseThrow(() -> e);
            return current.getPicks().equals(picks) ? saved(current) : refused(current);
        }
    }

    private static Outcome saved(BuildDraft draft) {
        return new Outcome(true, draft.getVersion(), draft.getPicks());
    }

    private static Outcome refused(BuildDraft draft) {
        return new Outcome(false, draft.getVersion(), draft.getPicks());
    }
}
