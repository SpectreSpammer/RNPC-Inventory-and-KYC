package com.rnpc.inventory.templates;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The PC builder keeps the build in progress in the tab's sessionStorage. The script is not run here -
 * the clicks are checked in a browser. This reads the page for what keeping and restoring rely on.
 */
class BuildDraftTest {

    @Test
    void everyChangeToThePicksIsKept() throws IOException {
        String page = builder();
        assertTrue(page.contains("function refreshAfterSelectionChange() {\n    saveDraft();\n"));
        assertTrue(page.contains("selected[pickerCategory] = part;\n    refreshAfterSelectionChange();"));
        assertTrue(page.contains("delete selected[category];\n    refreshAfterSelectionChange();"));
        assertTrue(page.contains("clearSelections();\n    refreshAfterSelectionChange();"));
    }

    @Test
    void thePicksAreRestoredWhenThePageLoads() throws IOException {
        String page = builder();
        assertTrue(page.contains("    restoreDraft();\n"));
        assertTrue(page.indexOf("    restoreDraft();\n") < page.indexOf("    activateCategory('CPU');"));
    }

    @Test
    void aSavedBuildReplacesThePicksAndLeavesTheAddress() throws IOException {
        String page = builder();
        assertTrue(page.contains("clearSelections();\n"
                + "                    applySelections(selections);\n"
                + "                    refreshAfterSelectionChange();"));
        assertTrue(page.contains("params.delete('loadBuildId');"));
        assertTrue(page.contains("history.replaceState("));
    }

    @Test
    void loadingASavedBuildAsksBeforeTakingPicksAway() throws IOException {
        String page = builder();
        // Asked only for slots that hold a part the saved build does not have in that slot.
        assertTrue(page.contains(
                "return selected[category] && selected[category].componentId !== selections[category];"));
        assertTrue(page.contains(
                "const answer = replaced.length > 0 ? askBeforeLoading(replaced) : Promise.resolve(true);"));
        // Either answer takes the saved build off the address. Saying no, or a logout in another tab
        // while the question was open, then leaves the picks alone.
        assertTrue(page.contains("return answer.then(function (load) {\n                    forgetLoadBuildId();"));
        int refused = page.indexOf("if (!load || signedOutAt() !== signedOutBefore) return;");
        assertTrue(refused > 0);
        assertTrue(refused < page.indexOf("                    clearSelections();"));

        // The app's own popup. Only its load button says yes; every other way of closing it says no.
        assertTrue(page.contains("<div class=\"modal fade\" id=\"loadBuildModal\""));
        assertTrue(page.contains("data-bs-dismiss=\"modal\">Keep my current build</button>"));
        assertTrue(page.contains("let load = false;\n"
                + "        document.getElementById('loadBuildConfirmBtn').onclick = function () {\n"
                + "            load = true;"));
        assertFalse(page.contains("confirm('Load"));
    }

    @Test
    void loggingOutForgetsThePicks() throws IOException {
        String landing = Files.readString(Path.of("src/main/resources/static/index.html"));
        assertTrue(landing.contains("params.has('signedOut')"));
        assertTrue(landing.contains("sessionStorage.removeItem('rnpcBuildDraft');"));
        assertTrue(landing.contains("localStorage.setItem('rnpcSignedOutAt'"));

        // Other tabs: an open builder empties at once, and an older draft is not restored.
        String page = builder();
        assertTrue(page.contains("const DRAFT_KEY = 'rnpcBuildDraft';"));
        assertTrue(page.contains("const SIGNED_OUT_KEY = 'rnpcSignedOutAt';"));
        assertTrue(page.contains("if (event.key === SIGNED_OUT_KEY) resetBuild();"));
        assertTrue(page.contains("if (draft.savedAt <= Number(localStorage.getItem(SIGNED_OUT_KEY))) {"));
    }

    @Test
    void theOldResumeAfterSignInIsGone() throws IOException {
        for (String file : List.of("templates/build/buildPc.html", "static/index.html")) {
            assertFalse(Files.readString(Path.of("src/main/resources", file)).contains("pendingOrder"), file);
        }
    }

    private static String builder() throws IOException {
        return Files.readString(Path.of("src/main/resources/templates/build/buildPc.html")).replace("\r\n", "\n");
    }
}
