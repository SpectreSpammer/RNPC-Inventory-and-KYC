package com.rnpc.inventory.templates;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The PC builder keeps the build in progress in the tab and, signed in, against the account. The
 * scripts are not run here - the clicks are checked in a browser. This reads the page and
 * build-draft.js for what keeping, restoring, clearing and logging out rely on.
 */
class BuildDraftTest {

    @Test
    void everyChangeToThePicksIsKept() throws IOException {
        String page = builder();
        assertTrue(page.contains("function refreshAfterSelectionChange() {\n    saveDraft();\n"));
        assertTrue(page.contains("function saveDraft() {\n    buildDraft.changed(false);\n}"));
        assertTrue(page.contains("selected[pickerCategory] = part;\n    refreshAfterSelectionChange();"));
        assertTrue(pageFunction(page, "removePart").contains("refreshAfterSelectionChange();"));
    }

    @Test
    void thePicksAreOnScreenBeforeTheAccountIsReadAndASavedBuildLoadsAfter() throws IOException {
        String page = builder();
        int restored = page.indexOf("    buildDraft.restore();\n");
        int rendered = page.indexOf("    activateCategory('CPU');");
        int read = page.indexOf("    buildDraft.load().then(function () {");
        assertTrue(restored > 0 && restored < rendered && rendered < read);
        // "Load in Picker" compares with the account's build, so it waits for it.
        assertTrue(page.contains("grid.classList.remove('draft-loading');\n        loadSavedBuildFromAddress();"));
        assertTrue(page.contains("const ACCOUNT_ID = /*[[${draftOwner}]]*/ null;"));
        assertTrue(page.contains("src=\"@{/js/build-draft.js}\"") || page.contains("th:src=\"@{/js/build-draft.js}\""));
    }

    @Test
    void aSavedBuildReplacesThePicksAndLeavesTheAddress() throws IOException {
        String page = builder();
        assertTrue(page.contains("clearSelections();\n"
                + "                    applySelections(selections);\n"
                + "                    refreshAfterSelectionChange();"));
        assertTrue(page.contains("params.delete('loadBuildId');"));
        assertTrue(page.contains("history.replaceState("));
        // One with nothing left for sale takes nothing away.
        assertTrue(page.indexOf("if (Object.keys(selections).length === 0) {")
                < page.indexOf("const replaced = picksReplacedBy(selections);"));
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
        assertTrue(refused < page.indexOf("                    clearSelections();\n                    applySelections"));

        // The app's own popup. Only its load button says yes; every other way of closing it says no.
        assertTrue(page.contains("<div class=\"modal fade\" id=\"loadBuildModal\""));
        assertTrue(page.contains("data-bs-dismiss=\"modal\">Keep my current build</button>"));
        assertTrue(page.contains("let load = false;\n"
                + "        document.getElementById('loadBuildConfirmBtn').onclick = function () {\n"
                + "            load = true;"));
        assertFalse(page.contains("confirm('Load"));
    }

    @Test
    void clearAllAsksInTheAppsOwnPopup() throws IOException {
        String page = builder();
        assertFalse(page.contains("confirm('Clear"));
        assertTrue(page.contains("<div class=\"modal fade\" id=\"clearBuildModal\""));
        assertTrue(page.contains("data-bs-dismiss=\"modal\">Keep my build</button>"));
        assertTrue(page.contains("askBeforeClearing().then(function (clear) {\n"
                + "            if (clear) clearBuildOnPurpose();"));
    }

    @Test
    void removingTheLastPartGoesTheSameWayAsClearAll() throws IOException {
        assertTrue(pageFunction(builder(), "removePart").contains(
                "if (Object.keys(selected).length === 0) {\n        clearBuildOnPurpose();"));
    }

    /** Clearing empties the account's build too; logging out must never do that. */
    @Test
    void clearingAndLoggingOutAreSeparate() throws IOException {
        String page = builder();
        String clearing = pageFunction(page, "clearBuildOnPurpose");
        String loggingOut = pageFunction(page, "forgetBuildAfterLogout");

        assertTrue(clearing.contains("buildDraft.changed(true);"));
        assertEquals(page.indexOf("changed(true)"), page.lastIndexOf("changed(true)"));
        assertFalse(loggingOut.contains("changed("), loggingOut);
        assertFalse(loggingOut.contains("clearBuildOnPurpose"), loggingOut);
        assertFalse(loggingOut.contains("refreshAfterSelectionChange"), loggingOut);
        // Writing is stopped before the screen is emptied.
        assertTrue(loggingOut.indexOf("buildDraft.loggedOut();") < loggingOut.indexOf("clearSelections();"));

        String script = script();
        String stop = script.substring(script.indexOf("loggedOut: function () {"));
        assertTrue(stop.contains("accountId = null;"), stop);
        assertTrue(stop.contains("synced = false;"), stop);
        for (String call : List.of("send(", "write(", "fetch(", "keep(")) {
            assertFalse(stop.contains(call), call);
        }
        // And an empty screen by itself is never sent as a clear.
        assertTrue(script.contains("if (clearing && !cleared) {"));
    }

    @Test
    void theQuestionAboutTwoBuildsCannotBeDismissed() throws IOException {
        String page = builder();
        String popup = page.substring(page.indexOf("id=\"draftChoiceModal\""), page.indexOf("fragments/auth :: authModal"));
        assertTrue(popup.contains("data-bs-backdrop=\"static\" data-bs-keyboard=\"false\""));
        assertFalse(popup.contains("btn-close"), popup);
        assertFalse(popup.contains("data-bs-dismiss"), popup);
        assertTrue(page.contains("Your last pick wasn't saved."));
        assertTrue(page.contains("Which build do you want to keep?"));
    }

    /** Without this a reload would send the screen's picks to the account unanswered. */
    @Test
    void anUnansweredQuestionIsKeptWithTheTabAndAskedAgain() throws IOException {
        String script = script();
        assertTrue(script.contains("if (pending) copy.question = pending;"));
        assertTrue(script.contains("pending = record.question || null;"));
        int again = script.indexOf("if (record && record.owner === accountId && record.question) {");
        assertTrue(again > 0 && again < script.indexOf("} else if (unsent) {"));
    }

    @Test
    void loggingOutForgetsThePicks() throws IOException {
        String landing = Files.readString(Path.of("src/main/resources/static/index.html"));
        assertTrue(landing.contains("params.has('signedOut')"));
        assertTrue(landing.contains("sessionStorage.removeItem('rnpcBuildDraft');"));
        assertTrue(landing.contains("localStorage.setItem('rnpcSignedOutAt'"));

        // Other tabs: an open builder empties at once, and an older copy is not restored.
        String page = builder();
        assertTrue(page.contains("const SIGNED_OUT_KEY = 'rnpcSignedOutAt';"));
        assertTrue(page.contains("if (event.key === SIGNED_OUT_KEY) forgetBuildAfterLogout();"));
        String script = script();
        assertTrue(script.contains("const DRAFT_KEY = 'rnpcBuildDraft';"));
        assertTrue(script.contains("if (kept.savedAt <= Number(localStorage.getItem(SIGNED_OUT_KEY))) {"));
    }

    @Test
    void theOldResumeAfterSignInIsGone() throws IOException {
        for (String file : List.of("templates/build/buildPc.html", "static/index.html")) {
            assertFalse(Files.readString(Path.of("src/main/resources", file)).contains("pendingOrder"), file);
        }
    }

    private static String pageFunction(String page, String name) {
        int start = page.indexOf("function " + name + "(");
        assertTrue(start > 0, name);
        return page.substring(start, page.indexOf("\n}\n", start));
    }

    private static String builder() throws IOException {
        return Files.readString(Path.of("src/main/resources/templates/build/buildPc.html")).replace("\r\n", "\n");
    }

    private static String script() throws IOException {
        return Files.readString(Path.of("src/main/resources/static/js/build-draft.js")).replace("\r\n", "\n");
    }
}
