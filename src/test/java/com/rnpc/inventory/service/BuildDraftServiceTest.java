package com.rnpc.inventory.service;

import com.rnpc.inventory.entity.BuildDraft;
import com.rnpc.inventory.repository.BuildDraftRepository;
import com.rnpc.inventory.service.BuildDraftService.Outcome;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** The account's build in progress, over a mocked repository. No Spring context, no database. */
class BuildDraftServiceTest {

    private static final Long USER = 5L;

    private final BuildDraftRepository repo = mock(BuildDraftRepository.class);
    private final BuildDraftService service = new BuildDraftService(repo);

    private static BuildDraft stored(long version, Map<String, Integer> picks) {
        BuildDraft draft = new BuildDraft(USER);
        draft.setPicks(picks);
        draft.setVersion(version);
        return draft;
    }

    private BuildDraft has(long version, Map<String, Integer> picks) {
        BuildDraft draft = stored(version, picks);
        when(repo.findById(USER)).thenReturn(Optional.of(draft));
        return draft;
    }

    /** Writes succeed, counting the version up as the database would. */
    private void writesSucceed() {
        when(repo.saveAndFlush(any())).thenAnswer(call -> {
            BuildDraft draft = call.getArgument(0);
            draft.setVersion(draft.getVersion() == null ? 0L : draft.getVersion() + 1);
            return draft;
        });
    }

    private void writesNothing() {
        verify(repo, never()).saveAndFlush(any());
    }

    @Test
    void everySlotIsKeptAndAnAbsentOneIsEmptied() {
        Map<String, Integer> all = new LinkedHashMap<>();
        for (String slot : BuildDraft.SLOTS) {
            all.put(slot, all.size() + 1);
        }
        BuildDraft draft = stored(0, all);
        assertEquals(all, draft.getPicks());
        assertEquals(BuildDraft.SLOTS, List.copyOf(draft.getPicks().keySet()));

        draft.setPicks(Map.of("GPU", 7));
        assertEquals(Map.of("GPU", 7), draft.getPicks());
    }

    @Test
    void theFirstSaveCreatesTheAccountsDraft() {
        when(repo.findById(USER)).thenReturn(Optional.empty());
        writesSucceed();

        Outcome outcome = service.save(USER, null, Map.of("CPU", 1));

        assertEquals(new Outcome(true, 0L, Map.of("CPU", 1)), outcome);
        var written = org.mockito.ArgumentCaptor.forClass(BuildDraft.class);
        verify(repo).saveAndFlush(written.capture());
        assertEquals(USER, written.getValue().getUserId());
        assertNotNull(written.getValue().getUpdatedAt());
    }

    @Test
    void aSaveFromTheCurrentVersionReplacesThePicks() {
        has(3, Map.of("CPU", 1, "GPU", 2));
        writesSucceed();

        Outcome outcome = service.save(USER, 3L, Map.of("CPU", 9));

        assertEquals(new Outcome(true, 4L, Map.of("CPU", 9)), outcome);
    }

    @Test
    void aSaveFromAnOlderVersionIsRefusedAndAnswersWithTheOtherBuild() {
        has(3, Map.of("CPU", 1));

        Outcome outcome = service.save(USER, 2L, Map.of("CPU", 9));

        assertEquals(new Outcome(false, 3L, Map.of("CPU", 1)), outcome);
        writesNothing();
    }

    /** A page that loaded before the account had a draft knows of no version. */
    @Test
    void aSaveThatNeverSawTheDraftIsRefused() {
        has(0, Map.of("CPU", 1));

        assertFalse(service.save(USER, null, Map.of("CPU", 9)).saved());
        writesNothing();
    }

    @Test
    void sendingWhatIsAlreadyStoredSucceedsWhateverTheVersion() {
        has(3, Map.of("CPU", 1));

        assertEquals(new Outcome(true, 3L, Map.of("CPU", 1)), service.save(USER, 2L, Map.of("CPU", 1)));
        writesNothing();
    }

    /** There is nothing to overwrite. */
    @Test
    void aSaveGoesThroughWhenTheAccountHasNoDraftWhateverTheVersion() {
        when(repo.findById(USER)).thenReturn(Optional.empty());
        writesSucceed();

        assertTrue(service.save(USER, 8L, Map.of("CPU", 1)).saved());
    }

    @Test
    void aSaveCannotEmptyTheDraft() {
        assertThrows(IllegalArgumentException.class, () -> service.save(USER, 3L, Map.of()));
        assertThrows(IllegalArgumentException.class, () -> service.save(USER, 3L, null));
        verifyNoInteractions(repo);
    }

    @Test
    void anUnknownSlotOrAnImpossibleIdIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> service.save(USER, null, Map.of("MONITOR", 1)));
        assertThrows(IllegalArgumentException.class, () -> service.save(USER, null, Map.of("CPU", 0)));
        Map<String, Integer> noId = new LinkedHashMap<>();
        noId.put("CPU", null);
        assertThrows(IllegalArgumentException.class, () -> service.save(USER, null, noId));
        verifyNoInteractions(repo);
    }

    @Test
    void clearingEmptiesTheDraftAndKeepsItsRow() {
        BuildDraft draft = has(3, Map.of("CPU", 1));
        writesSucceed();

        Outcome outcome = service.clear(USER, 3L);

        assertEquals(new Outcome(true, 4L, Map.of()), outcome);
        verify(repo).saveAndFlush(draft);
        verify(repo, never()).delete(any());
        verify(repo, never()).deleteById(any());
    }

    @Test
    void clearingFromAnOlderVersionIsRefused() {
        has(3, Map.of("CPU", 1));

        assertEquals(new Outcome(false, 3L, Map.of("CPU", 1)), service.clear(USER, 2L));
        writesNothing();
    }

    @Test
    void clearingWhenThereIsNothingToClearWritesNothing() {
        when(repo.findById(USER)).thenReturn(Optional.empty());
        assertEquals(new Outcome(true, null, Map.of()), service.clear(USER, null));

        has(4, Map.of());
        assertEquals(new Outcome(true, 4L, Map.of()), service.clear(USER, 1L));
        writesNothing();
    }

    /** Two writes from the same version: the database takes one, and the other is told. */
    @Test
    void aWriteThatLosesARaceIsRefusedWithWhatIsStoredNow() {
        when(repo.findById(USER))
                .thenReturn(Optional.of(stored(3, Map.of("CPU", 1))))
                .thenReturn(Optional.of(stored(4, Map.of("CPU", 2))));
        when(repo.saveAndFlush(any())).thenThrow(new OptimisticLockingFailureException("changed"));

        Outcome outcome = service.save(USER, 3L, Map.of("CPU", 9));

        assertEquals(new Outcome(false, 4L, Map.of("CPU", 2)), outcome);
    }

    @Test
    void aFirstSaveThatLosesARaceIsRefusedToo() {
        when(repo.findById(USER))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(stored(0, Map.of("CPU", 2))));
        when(repo.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("duplicate key"));

        assertEquals(new Outcome(false, 0L, Map.of("CPU", 2)), service.save(USER, null, Map.of("CPU", 9)));
    }

    /** With no row to answer with, it was not a race: the failure is not hidden. */
    @Test
    void anyOtherWriteFailureIsNotSwallowed() {
        when(repo.findById(USER)).thenReturn(Optional.empty());
        DataIntegrityViolationException failure = new DataIntegrityViolationException("no such table");
        when(repo.saveAndFlush(any())).thenThrow(failure);

        assertSame(failure, assertThrows(DataIntegrityViolationException.class,
                () -> service.save(USER, null, Map.of("CPU", 1))));
    }

    @Test
    void anOrderOfExactlyTheDraftEmptiesIt() {
        BuildDraft draft = has(3, Map.of("CPU", 1, "RAM", 2));
        writesSucceed();

        assertTrue(service.clearIfOrdered(USER, Map.of("RAM", 2, "CPU", 1)));
        assertEquals(Map.of(), draft.getPicks());
    }

    @Test
    void anOrderWithMoreFewerOrOtherPartsLeavesTheDraft() {
        has(3, Map.of("CPU", 1, "RAM", 2));

        assertFalse(service.clearIfOrdered(USER, Map.of("CPU", 1)));
        assertFalse(service.clearIfOrdered(USER, Map.of("CPU", 1, "RAM", 2, "GPU", 3)));
        assertFalse(service.clearIfOrdered(USER, Map.of("CPU", 1, "RAM", 9)));
        writesNothing();
    }

    @Test
    void thereIsNothingToClearWithoutADraft() {
        when(repo.findById(USER)).thenReturn(Optional.empty());
        assertFalse(service.clearIfOrdered(USER, Map.of("CPU", 1)));

        has(4, Map.of());
        assertFalse(service.clearIfOrdered(USER, Map.of()));
        writesNothing();
    }

    /** A pick made on another device as the order went in is not wiped with it. */
    @Test
    void aDraftChangedWhileBeingClearedIsKept() {
        when(repo.findById(USER))
                .thenReturn(Optional.of(stored(3, Map.of("CPU", 1))))
                .thenReturn(Optional.of(stored(4, Map.of("CPU", 2))));

        assertFalse(service.clearIfOrdered(USER, Map.of("CPU", 1)));
        writesNothing();
    }

    @Test
    void findReturnsTheAccountsDraft() {
        BuildDraft draft = has(2, Map.of("RAM", 3));

        assertSame(draft, service.find(USER).orElseThrow());
        assertNull(service.find(99L).orElse(null));
    }
}
