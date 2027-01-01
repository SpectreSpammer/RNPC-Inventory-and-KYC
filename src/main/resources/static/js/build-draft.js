/*
 * The PC builder's build in progress. Everyone's is kept in the tab's sessionStorage, so it survives
 * leaving the page, reloading and signing in. A signed-in person's is also kept against the account
 * (BuildDraftController), and that copy is the one that counts.
 *
 * Only slot -> part id is kept; the parts are looked up in the catalog again, so prices are current
 * and a deleted part drops out.
 *
 * The page supplies:
 *   accountId            the signed-in account's id, or null
 *   read()               the picks on screen, slot -> id
 *   apply(picks)         replaces the picks on screen (without counting as a change)
 *   render()             redraws the builder
 *   listed(slot, id)     whether that part is still in the catalog
 *   ask(question, screen, other)  the popup; resolves true to keep the screen's build, false for the
 *                        other one, null if it was dismissed by a logout
 *   dismiss()            closes that popup
 *   status(text)         a line about saving, or null to hide it
 *   dropped(slots)       names parts that have left the catalog
 */
function createBuildDraft(builder) {
    'use strict';

    const DRAFT_KEY = 'rnpcBuildDraft';
    // When the last logout happened, written by the landing page (static/index.html).
    const SIGNED_OUT_KEY = 'rnpcSignedOutAt';
    const URL = '/build/draft';

    const SIGNED_OUT = "You're signed out, so changes are only kept in this tab.";
    const NOT_SAVED = "Your last change isn't saved to your account yet.";
    const NOT_LOADED = "Couldn't load your account's build. Changes are only kept in this tab.";

    let accountId = builder.accountId;
    let synced = false;         // the account's draft has been read, so writes may be sent
    let owner = null;           // whose account draft this tab's copy follows
    let version = null;         // the account draft's version, as this page last knew it
    let accepted = {};          // the picks the account held then
    let sent = null;            // the picks of the last write sent
    let changes = 0;            // changes made on this page...
    let saved = 0;              // ...and how many of them the account has
    let cleared = false;        // emptied on purpose: only then is Clear All's route called
    let sending = null;         // the write in flight
    let asking = false;
    let pending = null;         // a question not yet answered, which a reload must ask again
    let questions = 0;
    let record = null;          // what the tab held when the page loaded

    function isEmpty(picks) {
        return Object.keys(picks).length === 0;
    }

    function same(a, b) {
        const slots = Object.keys(a);
        return slots.length === Object.keys(b).length
            && slots.every(function (slot) { return a[slot] === b[slot]; });
    }

    function listedOnly(picks) {
        const listed = {};
        Object.keys(picks || {}).forEach(function (slot) {
            if (builder.listed(slot, picks[slot])) listed[slot] = picks[slot];
        });
        return listed;
    }

    // Storage can be switched off in the browser; the builder then works as before, just not kept.
    function stored() {
        try {
            const kept = JSON.parse(sessionStorage.getItem(DRAFT_KEY));
            if (!kept) return null;
            // Kept before a logout made in another tab, so it belonged to whoever signed out.
            if (kept.savedAt <= Number(localStorage.getItem(SIGNED_OUT_KEY))) {
                sessionStorage.removeItem(DRAFT_KEY);
                return null;
            }
            return kept;
        } catch (e) {
            return null;
        }
    }

    // A copy with no owner is one picked while signed out.
    function keep() {
        const copy = { savedAt: Date.now(), picks: builder.read() };
        if (owner !== null) {
            copy.owner = owner;
            copy.base = version;
            copy.sent = sent;
            copy.dirty = !synced || changes !== saved;
            copy.cleared = cleared;
            if (pending) copy.question = pending;
        }
        try {
            sessionStorage.setItem(DRAFT_KEY, JSON.stringify(copy));
        } catch (e) { }
    }

    function write(clearing, picks) {
        return fetch(clearing ? URL + '/clear' : URL, {
            method: clearing ? 'POST' : 'PUT',
            headers: { 'Content-Type': 'application/json', 'X-Requested-With': 'XMLHttpRequest' },
            body: JSON.stringify({ version: version, picks: clearing ? null : picks }),
            keepalive: true     // finishes even if the customer leaves the page at once
        }).then(function (res) {
            if (res.status !== 200 && res.status !== 409) return { status: res.status };
            return res.json().then(function (body) { return { status: res.status, body: body }; });
        });
    }

    // Sends what has changed, one request at a time.
    function send() {
        if (sending) return sending;
        if (!synced || asking || changes === saved) return Promise.resolve();

        const picks = builder.read();
        const clearing = isEmpty(picks);
        // An empty screen alone never empties the account's build: only a deliberate clear does.
        if (clearing && !cleared) {
            saved = changes;
            keep();
            return Promise.resolve();
        }

        const covers = changes;
        let failed = false;
        sent = picks;
        keep();
        sending = write(clearing, picks).then(function (answer) {
            if (!synced) return undefined;  // logged out meanwhile
            if (answer.status === 200) {
                version = answer.body.version;
                accepted = picks;
                saved = covers;
                builder.status(null);
                keep();
                return undefined;
            }
            if (answer.status === 409) {
                // "pick" if a part was chosen that the account does not have, else a removal.
                const now = builder.read();
                const picked = Object.keys(now).some(function (slot) { return now[slot] !== accepted[slot]; });
                return settle(answer.body, picked ? 'pickRefused' : 'changeRefused');
            }
            failed = true;
            if (answer.status === 401) {
                synced = false;
                builder.status(SIGNED_OUT);
                keep();
            } else {
                builder.status(NOT_SAVED);
            }
            return undefined;
        }, function () {
            failed = true;
            builder.status(NOT_SAVED);
        }).then(function () {
            sending = null;
            return failed ? undefined : send();
        });
        return sending;
    }

    // The screen and the account hold different builds: the customer says which to keep.
    function settle(server, question) {
        const screen = builder.read();
        const other = listedOnly(server.picks);
        version = server.version;
        accepted = other;
        if (same(screen, other)) {
            saved = changes;
            cleared = false;
            pending = null;
            keep();
            return Promise.resolve();
        }
        pending = question;
        asking = true;
        questions++;
        keep();
        return builder.ask(question, screen, other).then(function (keepScreen) {
            asking = false;
            if (keepScreen === null || accountId === null) return;
            pending = null;
            if (keepScreen) {
                changes++;
                if (isEmpty(screen)) cleared = true;
            } else {
                builder.apply(other);
                builder.render();
                saved = changes;
                cleared = false;
            }
            keep();
        });
    }

    // What to do with the account's draft when the page has just loaded.
    function merge(server) {
        const mine = builder.read();
        const theirs = listedOnly(server.picks);
        const gone = Object.keys(server.picks || {}).filter(function (slot) { return !(slot in theirs); });
        synced = true;
        owner = accountId;
        version = server.version;
        accepted = theirs;

        // Changes made on this account in this tab that never reached it.
        const unsent = record && record.owner === accountId && record.dirty
            && (!isEmpty(mine) || record.cleared);
        // Picked while signed out, or changed after another account's session ended.
        const signedOutPicks = record && !unsent && !isEmpty(mine)
            && (record.owner === undefined || (record.owner !== accountId && record.dirty));

        let question = Promise.resolve();
        // Left unanswered by a reload or by leaving the page: nothing is sent until it is answered.
        if (record && record.owner === accountId && record.question) {
            cleared = !!record.cleared;
            changes++;
            question = settle(server, record.question === 'signedIn' ? 'signedIn' : 'unsent');
        } else if (unsent) {
            cleared = !!record.cleared;
            // Nothing else has written since, or the account holds what this tab last sent.
            if (record.base === server.version || (record.sent && same(server.picks, record.sent))) {
                changes++;
            } else {
                changes++;
                question = settle(server, 'unsent');
            }
        } else if (signedOutPicks) {
            changes++;
            if (!isEmpty(theirs)) question = settle(server, 'signedIn');
        } else {
            builder.apply(theirs);
            builder.render();
            // Written back, so a deleted part drops out of the draft too.
            if (gone.length > 0 && !isEmpty(theirs)) changes++;
        }

        if (gone.length > 0) builder.dropped(gone);
        keep();
        return question.then(send);
    }

    function readAccount() {
        return fetch(URL, { headers: { 'X-Requested-With': 'XMLHttpRequest' } })
            .then(function (res) { return res.ok ? res.json() : Promise.reject(); });
    }

    return {
        signedIn: function () {
            return accountId !== null;
        },

        /** Puts the tab's copy on screen. Call once, before the first render. */
        restore: function () {
            record = stored();
            if (!record) return;
            builder.apply(listedOnly(record.picks));
            if (accountId !== null && record.owner !== undefined) {
                // Kept as they were, in case the account's draft cannot be read.
                owner = record.owner;
                version = record.base;
                sent = record.sent;
                cleared = !!record.cleared;
                pending = record.question || null;
            }
        },

        /** Reads the account's draft. Resolves once any question about it has been answered. */
        load: function () {
            if (accountId === null) return Promise.resolve();
            return readAccount().then(function (server) {
                return accountId === null ? undefined : merge(server);
            }, function () {
                builder.status(NOT_LOADED);
            });
        },

        /** The customer changed a pick, or with onPurpose emptied the build. */
        changed: function (onPurpose) {
            changes++;
            if (onPurpose) cleared = true;
            else if (!isEmpty(builder.read())) cleared = false;
            keep();
            send();
        },

        /** Waits for writes to finish. Resolves false if a question is open or came up meanwhile. */
        flush: function () {
            const before = questions;
            const openAlready = asking;
            const patience = new Promise(function (resolve) { setTimeout(resolve, 4000); });
            return Promise.race([send(), patience]).then(function () {
                return !openAlready && !asking && questions === before;
            });
        },

        /** For a page brought back by Back: takes up what has changed on the account since. */
        refresh: function () {
            if (!synced || sending || asking || changes !== saved) return;
            readAccount().then(function (server) {
                if (!synced || changes !== saved || server.version === version) return;
                version = server.version;
                accepted = listedOnly(server.picks);
                builder.apply(accepted);
                builder.render();
                keep();
            }, function () { });
        },

        /** Stops all writing to the account and forgets the tab's copy. Sends nothing. */
        loggedOut: function () {
            accountId = null;
            owner = null;
            synced = false;
            version = null;
            accepted = {};
            sent = null;
            record = null;
            changes = saved = 0;
            cleared = false;
            asking = false;
            pending = null;
            builder.status(null);
            builder.dismiss();
            try {
                sessionStorage.removeItem(DRAFT_KEY);
            } catch (e) { }
        }
    };
}
