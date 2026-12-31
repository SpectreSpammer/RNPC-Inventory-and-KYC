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
                + "                applySelections(result.selections || {});\n"
                + "                refreshAfterSelectionChange();\n"
                + "                forgetLoadBuildId();"));
        assertTrue(page.contains("params.delete('loadBuildId');"));
        assertTrue(page.contains("history.replaceState("));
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
