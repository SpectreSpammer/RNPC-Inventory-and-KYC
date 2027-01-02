# RNPC-Inventory-and-KYC — Handoff / State of Play

**Last updated:** 2 January 2027, 17:48 (Asia/Manila)
**Repo:** `RNPC-Inventory-and-KYC` · branch `master`
*(No HEAD hash here on purpose — it goes stale on every commit, and citing
hashes has twice turned into a problem. Run `git log -1` for the real state.)*
**The GitHub repo is PUBLIC** — `github.com/SpectreSpammer/RNPC-Inventory-and-KYC`,
206 commits, one fork. See section 10 before committing anything with personal
data in it.
**Owner:** Mugiwara — RN PC Repair Shop

> **Read this first if you are a new chat.** This file is the single source of
> truth for what is done, what is half-done, and what is next. Section 7 holds
> the queue; start at the top of it.
>
> **The appointments batch is COMPLETE** as of 18 Dec 14:00, committed, pushed
> and logged. The payment QR fix followed on 19 Dec, verified by five browser
> checks. Nothing is half-built.
>
> **This file is maintained in the repo and updated as part of each commit.**
> Do not replace it by hand: give the changes to Claude Code instead.

---

## 1. How we work (the two-AI loop)

| Role | Who | Does what |
|---|---|---|
| Planner / reviewer | This chat (Claude) | Writes prompts for Claude Code, reviews its reports, writes browser test checklists, writes commit/push/session-log prompts |
| Implementer | Claude Code, in the repo | Reads, edits, builds, runs tests, commits, pushes |
| Operator | Mugiwara | Runs the prompts, runs the app, tests in the browser, reports back with screenshots and terminal output |

**Rules that always apply to Claude Code prompts:**

- Branch must be `master`. Verify before committing.
- **Never force-push.** No `--force`, no `--force-with-lease`. Plain `git push` only.
- Railway is **paused** — do not touch Railway, do not expect a deploy.
- No shell heredocs with regex backreferences.
- Files written UTF-8, no BOM.
- Don't run the app and don't touch the database unless the prompt says so.
- Always `git fetch` and show `rev-list` counts before pushing.
- If a prompt looks truncated, stop and ask rather than guessing.

**Standing instruction from the owner:** after every commit and push, write a
dated markdown session log in `docs/sessions/` named with that day's date,
summarising what was finished. A new file per calendar day; if work runs past
midnight, start the new day's file around 23:45.

---

## 2. Project snapshot

| Thing | Value |
|---|---|
| Stack | Spring Boot 3.3.11, Java 21, Thymeleaf, Spring Security (OAuth2 Google) |
| ORM | Hibernate 6.5.3, `ddl-auto` on |
| Database | MariaDB 10.4.32 via XAMPP, localhost |
| App port | 9090 |
| Build | Maven |
| Tests | 852 passing as of 2 Jan 2027 (`InventoryApplicationTests` excluded) |
| Dev tooling | Spring DevTools active, LiveReload on 35729 |
| Time zone | `TimeZone.setDefault(Asia/Manila)` pinned as the first line of `main()` |
| Deploy | Railway — **paused**. Pushes deploy nothing right now. |

### The project moved off OneDrive (29 Dec)

OneDrive was restoring deleted files and syncing was broken. The project now
lives in a fresh clone in the owner's Downloads folder; do not work in the old
OneDrive copy. A clone holds only what git tracks, so anything ignored or never
committed (local secrets, uploads, some design mockups) has to be copied over
by hand.

### DevTools gotcha — read this before testing anything scheduled

DevTools restarts the app automatically whenever classes change. That fires
`ApplicationReadyEvent`, which **runs the appointment expiry job**. This has
already caught us out once: the expiry ran before the owner could watch it.
If you need to observe a startup job, take a backup first and expect it may
have already run.

### Derived-query gotcha

Spring Data derived query names are validated **at boot, not by unit tests**.
A typo in a repository method name passes `mvn test` and then fails to start.
Always boot the app after adding one.

---

## 3. Completed this session (all committed and pushed)

### Backlog batch — the "easy to hard" four

| # | Item | Commit |
|---|---|---|
| 1 | Sales report read-only check (findings only, no code) | — |
| 2 | Unpaid-order cancel hole + refund-owed fix | `42ecd0f` |
| 3 | Receipt validation on upload (all four paths) | `114d5d2` |
| 4 | Removed the 8 unused PC parts list pages | `6a1dcf6` |
| — | Dashboard says "To be assessed" instead of Php 0.00 | `3a10702` |
| — | Old parts addresses redirect to plain `/computer` | `15ebb10` |
| — | Keep the chosen slot when the booking form is rejected | `2ca5f12` |

**Sales report findings (not yet fixed — see backlog):**
- Kept diagnostic fees on cancelled repairs are counted nowhere.
- Repair income is dated by the repair date, not by when payment arrived.
- A Completed repair counts as income even if unpaid.
- No cancelled repair currently has a cost, so nothing is lost today.

### Appointments batch

| Step | What | Commit |
|---|---|---|
| 1 + 2 | Recognise `EXPIRED` status, pin the time zone | `2d7e8e6` |
| 3 | Say why a reschedule was refused (`RescheduleResult` enum) | `05e4925` |
| 4 | Expire missed bookings and close their repairs | `c284923` |
| 5 | Revive an expired booking without losing its fee | `440087b` |
| 6 | Scheduler — daily cron + startup run | `2678bc7` (log `84bb703`) |

**The appointments batch is complete, and fully verified.** All step 6 browser
checks and all seven step 5 revive checks pass. Log corrections: `f0f8904`
(step 6 checks), `6eb040d` (revive checks).

Step 7 (a separate fee-credit column and a "use my credit" option) was
**deleted from the plan**. Simpler replacement: the admin reschedules an
EXPIRED booking and the same record returns to Pending still carrying its fee.

**Design decisions locked in during this batch:**
- Expired is a real status in the database, not just a UI label.
- The reservation fee on an expired booking is **kept, not refunded**
  (`refund_status = NOT_REFUNDABLE`). It can only be carried into a reschedule.
- Job order numbers keep incrementing through cancelled and expired bookings,
  for audit purposes. No renumbering.
- Customer notice wording, settled after one wrong draft:
  *"You missed your appointment on &lt;date&gt; at &lt;time&gt;. Your reservation
  fee isn't refunded — message the shop and we'll rebook it for you."*
  (The earlier "put it towards a new booking" was wrong — it sent the customer
  to a form that would charge a second fee.)
- `RepairRecord.isVisible()` was split into `isVisibleToCustomer()` and
  `isVisibleToAdmin()`. Repairs behind an expired booking are admin-visible,
  customer-hidden.
- Old stranded repairs behind pre-step-4 cancelled bookings stay hidden, via a
  "no longer PENDING" condition, so they don't flood the admin list.

### Bugs Claude Code found and fixed on its own initiative

Worth knowing these existed — they suggest where else to look:

- `confirmAppointment` had no status guard, so a stale browser tab could revive
  an expired booking.
- `rnpc_appointments.status` was a native MySQL ENUM that `ddl-auto` would
  never alter. Needed hand SQL.
- Rescheduling a Confirmed booking re-hid its repair record.
- A repeated admin cancel recalculated an appointment's refund.
- `/appointment/calendar` listed every customer's name to any signed-in user.
- An earlier bug showed the user's raw email address in the top-right instead of
  their display name, on several pages.

### Earlier work this session (clients, repairs, uploads, layout)

Archiving instead of deleting customers; delete-customer cascades to repairs
but **never** to completed sales; view-customer-details button; photo
validation; model name optional until Completed; admin/user layout audit; the
`/appointment/calendar` admin-only fix.

Commits: `be84ad6`, `6e206ee`, `3b3d68d`, `c78ce20`, `796dae0`, `52b4371`,
`d9057ee`. Session logs: `a5e59d3`, `b931413`, `1c2ae6d`, `f9f4282`, `ce8d97d`,
`65079b2`, `f0899be`, `f5b19ab`, `08f7c91`, `2ff09e3`, `1c626e4`, `a9d23e0`.

---

## 4. Appointments step 6 — shipped, with results on record

**Status: committed `2678bc7`, pushed. Log commit `84bb703`.**

**Files in the commit (7):**

```
src/main/java/com/rnpc/inventory/config/SchedulingConfig.java          (new)
src/main/java/com/rnpc/inventory/service/AppointmentExpiryScheduler.java (new)
src/main/java/com/rnpc/inventory/service/AppointmentExpiryService.java   (modified)
src/test/java/com/rnpc/inventory/InventoryApplicationTests.java
src/test/java/com/rnpc/inventory/service/AppointmentExpirySchedulerTest.java (new)
CLAUDE.md
AGENTS.md
```

**What it does:** `@EnableScheduling`, a daily cron at 00:10 Asia/Manila, plus a
run on `ApplicationReadyEvent`. Gated behind the property
`app.appointment-expiry.enabled` so it can be switched off.

**683 tests pass (7 new).**

> **Critical:** `InventoryApplicationTests` sets
> `app.appointment-expiry.enabled=false`. That test boots a **full context
> against the dev database**. Without the flag, running the test suite would
> expire real bookings. Do not remove it.
>
> **But note:** the step 6 build ran `./mvnw.cmd -o` with
> `InventoryApplicationTests` **excluded**, so the 683 count is without it. The
> flag is therefore belt-and-braces right now — the test it protects is not
> being exercised locally. Worth deciding later whether to point that test at a
> throwaway schema so it can run for real.

### Browser checks for step 6

| # | Check | Result |
|---|---|---|
| 1 | `logs/app.log` contains `Appointment expiry (startup run): expired 3 missed appointment(s).` | **PASS** — logged 03:48:30 |
| 2 | `/appointment` as admin: Total 7, Confirmed 2, Pending 1, Cancelled 1, Expired 3. Rows 2, 3, 4 grey Expired, "Not refundable", View + Reschedule only | **PASS** |
| 3 | `/repair`: Total 17 (was 14), Cancelled 4. Three new nami san rows dated Sep 17, Sep 19, Oct 5, all Cancelled, cost "—" | **PASS** — JO-00002, JO-00003, JO-00008 |
| 4 | As Test User 2 (nami san): those three must NOT appear in Repair History; bell holds three missed-appointment notices | **PASS** |
| 5 | Second restart: no expiry line at INFO, `/appointment` numbers unchanged | **PASS** — clean boot 03:59, no line |

**Check 4 detail.** On `/appointment` as Test User 2: Total 5, Confirmed 2,
Pending 0, Cancelled 0, **Expired 3**. Appointments 2, 3 and 4 show Expired with
the hint "Message the shop to rebook" and View only — no Cancel, no Reschedule
on the customer side.

On `/repair` as Test User 2: **2 records only** (JO-00009 Pending, JO-00001
Released). JO-00002, JO-00003 and JO-00008 are correctly hidden.

The bell holds three notices with the agreed wording:
"You missed your appointment on Oct 05, 2026 at 01:32 PM. Your reservation fee
isn't refunded — message the shop and we'll rebook it for you." — and the same
for Sep 19 02:16 PM and Sep 17 03:00 PM.

Two observations, neither blocking:
- Appointments 1 and 5 are Confirmed with dates already past, and correctly show
  "Appointment time has passed" rather than expiring. Expiry only touches
  Pending, by design.
- Test User 2's account sees both nami san's and robin's records (JO-00001 is
  robin's in the admin list). That is how the test data links client records to
  the account, not a step 6 regression — but worth checking during the clean
  test pass that one user account really should own two client records.

### Step 5 revive checks — ALL RUN, 19 Dec 02:30-02:40

Run against appointments 3, 4 and 5.

| # | Check | Result |
|---|---|---|
| 1 | Reschedule revives to Pending | **PASS** — same appointment id, new future date, no new row |
| 2 | `refund_status` through a revive | **PASS** — stays `NOT_REFUNDABLE`, which is what the spec asked for |
| 3 | Repair reopens | **PASS** — JO-00003 went `CANCELLED` → `PENDING` on reschedule |
| 4 | Reschedule notification | **PASS** |
| 5 | Repeat reschedule | **PASS** — three bookings rescheduled, consistent |
| 6 | Confirm a revived booking | **PASS** |
| 7 | Customer cancel | **PASS** |

**Step 5 works. No code defect found.**

### The repair visibility rule — established 19 Dec, document this

**A repair is visible to the customer only while its appointment is Confirmed.**

- Reschedule reopens the repair in the database straight away
  (`CANCELLED` → `PENDING`), but the customer still cannot see it.
- Confirming the new slot is what makes it reappear for them.
- Proven end to end: JO-00003 was invisible at Pending, appeared the moment
  appointment 3 was confirmed. JO-00009 was visible while appointment 5 was
  Confirmed and vanished when it was rescheduled to Pending.

**Scope:** the rule applies only to repairs created from an appointment.
Walk-in and admin-entered repairs are always visible to their customer, so the
rule will not explain one of those going missing.

Two false alarms were chased before this was understood: a suspected bug in
`followRescheduledSlot`, and a theory about duplicate "nami san" client
records. Both ruled out by direct queries. **Check this rule before reporting a
repair as missing.**

A UX consequence worth a decision: rescheduling an already-Confirmed booking
makes the customer's repair disappear from their list until the new slot is
confirmed. Defensible, but it may read as a glitch to a customer. Added to the
backlog as a question, not a bug.

### Check 2 — refund status after revive: SETTLED, no action

`refund_status` stays `NOT_REFUNDABLE` through a revive. This was briefly
recorded as a spec discrepancy. It is not: the step 5 brief asked to **"never
downgrade NOT_REFUNDABLE"**, and CLAUDE.md and AGENTS.md already document that a
revive keeps the payment and refund status. Nothing to decide and nothing to
correct.

The behaviour is also the right one on its merits — it stops a customer missing
an appointment, having it revived, cancelling, and reclaiming the fee.

### Check 7 — the cancel warning, corrected

Earlier noted as "no warning that the fee stays kept". That is too strong. The
customer **does** get a notification after cancelling:
"Your appointment on 2026-12-31 11:13 was cancelled. The reservation payment was
already kept after a missed appointment, so it is not refundable."
What is missing is a warning **before** they confirm the cancel. Smaller issue
than first recorded.

### Regression check passed on the way through

Rescheduling a Confirmed booking leaves its repair open in the database
(JO-00009 stayed `PENDING`). The earlier fix for that is holding.

### Session log

`docs/sessions/2026-12-18.md` initially recorded all five checks as still
pending, because the commit prompt was written before the checks finished.
Corrected in `f0f8904`; the log now records all five as passed. Claude Code
independently re-verified checks 1 and 5 against `logs/app.log` before editing.

---

## 5. Database

The data is throwaway test data and a clean wipe is pending, so no snapshot of
it is kept here.

Database is `rnpc`. Log in with `mysql -u root -p` from `C:\xampp\mysql\bin`
and press Enter at the password prompt; root has no password.

### Hand-run SQL executed so far

```sql
-- LOCAL ONLY. Railway still needs this one.
ALTER TABLE rnpc_appointments MODIFY COLUMN status VARCHAR(32) NOT NULL;

-- Typo fix: cost was 290000
UPDATE rnpc_repair_records SET cost = 2900 WHERE job_order_number = 'JO-00011';
```

Backup taken before step 6: `C:\rnpc-backups\rnpc_before_expiry.sql`

---

## 6. Infrastructure and ops

### Backups — needs a permanent fix

`C:\rnpc-backups\backup-rnpc.bat` runs as a scheduled task at 12:30 PM.

- 20 Nov to 13 Dec: produced ~24 `.FAILED` 0-byte files, because MySQL wasn't
  running at that hour.
- Since 14 Dec: succeeding (14, 15, 16, 17 Dec, 137–142 KB each) — but only
  because XAMPP happened to be open at midday.

**The permanent fix has NOT been done:** tick the **Service** checkbox next to
MySQL in the XAMPP Control Panel, run as administrator. Until that is done,
backups depend on luck.

The `.FAILED` files won't be auto-cleaned (the script's `forfiles` only matches
`rnpc_*.sql`) and are safe to delete by hand.

### Railway — parked by decision, not by accident

**URL:** not recorded in this public file; see the Railway dashboard.
**Project:** `splendid-gentleness` / production. Trial expired; MySQL and the
app are both offline, last deploy marked REMOVED (3 months ago). The
`mysql-volume` still shows 35% used, so the data looks intact, but that is not
proof — Railway says trial volumes can be deleted 30 days after credits expire,
and that window has passed.

**The owner's plan, stated 19 Dec:** finish development locally first, then pay
for a plan, then hand the link to friends and a VA for testing, then buy a
domain. Do not spend time on Railway before that.

**Restated 2 Jan 2027:** this Railway deploy is **SIT/UAT**. Production is a
separate deploy on the owner's own domain; section 12 lists what it waits for.

Railway refused a redeploy until a plan is selected, so **Free is not actually
available on this account** despite the pricing page showing it. Cheapest real
option is Hobby, $5/month, card required. Free would also be a poor fit: 0.5 GB
per service is tight for Spring Boot, and services sleep after 5-10 quiet
minutes.

**Order to bring it back when the time comes:**
1. Select a plan.
2. Redeploy MySQL (its Deployments → HISTORY → ⋮ → Redeploy). "REMOVED" refers
   to the old running copy, not the volume. Never pick anything saying delete
   or wipe.
3. Once online, check the Database tab for `rnpc_` tables. If empty, skip
   step 4 — the app recreates tables and the PC parts catalogs itself.
4. Run **both** ALTERs below. Without the first the appointment expiry job fails
   on its first write; without the second, creating a support ticket fails.
5. Deploy the app from the **latest commit**, not a redeploy of the old one.
6. After it shows ACTIVE, run the cellphone-parts and contact-number SQL listed
   in CLAUDE.md.

```sql
ALTER TABLE rnpc_appointments MODIFY COLUMN status VARCHAR(32) NOT NULL;
ALTER TABLE rnpc_notifications MODIFY COLUMN entity_type VARCHAR(32) NULL;
```

Railway's `rnpc_appointments.status` is still the old 3-value ENUM
(`CANCELLED`, `CONFIRMED`, `PENDING`). `ddl-auto` will not change it.
`rnpc_notifications.entity_type` was created before support tickets existed, so
its ENUM should lack `SUPPORT_TICKET` (found 2 Jan by comparing the schema the
old and current code generate; not yet seen on Railway).

Console login, using the password Railway already holds:

```
mysql -uroot -p"$MYSQL_ROOT_PASSWORD" "$MYSQLDATABASE"
```

---

## 12. Before the client domain

**Railway is the SIT/UAT environment:** friends and co-developers test there.
**Production is a separate, later deploy** on the owner's own domain, for real
clients. This list is the gate for that second deploy, kept apart from the
general backlog. **Each item is built, deployed to UAT and tested there before it
goes to production, never straight to production** (owner, 2 Jan 2027). Security
items for this gate are kept privately, outside the repo. Nothing here is done
yet.

**Before testers arrive on UAT:** it must not be payable. **Built 2 Jan and
passed by the owner locally** (five checks, then the notices on the booking
review step and its popup). Unless `APP_PAYMENTS_LIVE=true`, the payment QR is a
"do not pay" placeholder and the payment and receipt screens carry a "test site"
notice. **Leave that variable unset on UAT and set it only on production.** The
local app shows the placeholder too, unless `app.payments.live=true` is in the
local secrets file. Testers use made-up details.

**Decided 2 Jan, do not revisit: the notice goes only where someone could
actually pay** (checkout, booking, their confirm popups, and Upload Receipt). The
order and appointment pages also show the payment method and reference number
after submission, and deliberately carry no notice. A notice on every screen that
mentions a payment becomes wallpaper, and people stop reading it where it matters.
Upload Receipt covers the one place they might act from those pages.

### Payments

1. **Mark Paid checks the order's status**, so it cannot revive a cancelled one.
2. **One order per payment:** "Paid" cannot be sent twice, and a reference number
   already used is refused or flagged. Nothing checks this today, for orders or
   bookings.
3. **Stock:** placing an order neither checks nor reduces it.
4. **Reservation payment:** the booking page asks for one without saying how
   much, and no amount is stored.
5. **Expired session at checkout** stops the order instead of placing it as a
   guest's.
6. **A written routine for staff:** match the reference and amount in the bank
   app before Mark Paid, and how a refund is sent and recorded.
7. **Confirm the QR's account** is the one meant to receive client money.

### Data and operations

8. **Uploads survive a redeploy** (receipts are payment evidence). **Built 2 Jan and
   passed by the owner locally** (part photo added, shown and deleted; checkout QR
   still shows). Not yet tried on UAT. On Railway: one volume mounted at `/data`, then
   `APP_UPLOADDIRECTORY=/data/images` and
   `APP_PROFILEPHOTODIRECTORY=/data/profile-photos`. Check on UAT: upload a part
   photo and a receipt, redeploy, and both still open. If uploads fail with a
   permission error, set `RAILWAY_RUN_UID=0`. Files uploaded before the volume
   existed are gone.
9. **Backups** of the production database and uploads, with a restore tried.
10. **Production is its own environment:** its own database with nothing copied
    from UAT, its own Google client and secret, no test accounts, and the consent
    screen published.
11. **Privacy notice, terms, and refund and cancellation policy** on the site.
    Check what the Data Privacy Act of 2012 and BIR invoicing rules require of
    the shop; this list is not legal advice.
12. **Finish the history cleanup** in section 10.

Not a gate, but clients will notice: the landing and login pages on a phone.

---

## 7. Pending tasks

### Submenus in the desktop icon strip — DONE

**Checked by the owner in the running app, 28 Dec, and passed:** admin and
customer pop-outs, closing, a short window, tooltips, the expanded sidebar and
the 375px slide-over. Detail in that day's session log.

With the sidebar shrunk to its 76px icon strip, no submenu could be opened
(admin: Appointments, Tickets, Parts, Customers; customer: Build a PC,
Appointment). Each now opens as a **pop-out beside its icon**; the strip stays
narrow. Owner's decisions: never open on page load (the current section's icon
is highlighted instead), and a followed link leaves the strip collapsed. All in
`layout-app.html`; the Maven suite runs no JavaScript, so check it in a browser.
Every icon in the strip also has a hover tooltip, committed separately so it can
be reverted alone.

### Immediate

**Context that reorders everything below:** the owner intends to hand the app
to **friends and a VA for testing** once development is done. That makes two
things urgent that were previously theoretical — other people's data in the
same database, and phone usability.

### Before anyone else touches the app

1. ~~The walk-in record claiming bug, step 1~~ — **DONE.** Committed, pushed,
   all browser checks passed. Detail in section 11.
2. ~~Make the profile email read-only~~ — **DONE.** Committed, pushed, forged
   POST confirmed dropped. Detail in section 11.
3. ~~Step 2a — staff Link and Unlink~~ — **DONE.** Committed, pushed, seven
   browser checks passed including a 403 on a direct POST from a customer.
4. ~~Step 2b — the link offer at the point of entry~~ — **DONE.** Committed,
   pushed, seven browser checks passed. Detail in section 11.
5. ~~Step 2c — label linked records in the Add repair form~~ — **DONE.**
   Committed; twelve browser checks passed. Detail in section 11.
6. **The same link offer on admin checkout**, which step 2b did not cover.
7. One minute, whenever convenient: make a guest booking and confirm the new
   record is stamped "Guest, at booking". That stamp went in after the step 1
   test round and has never been seen in a browser.
8. ~~Small-screen layout~~ — **DONE; browser checks passed 28 Dec, not yet
   tried on a real phone.** At 768px
   and below the shared layout slides its menu over the page, and the top bar
   makes room for search. Twelve pages already did this in three copies; there
   is now one, in `layout-app.html`. **Correction to an earlier note:** the
   repair-form client search box was 29px wide at 375px only with the sidebar
   expanded — one tap on the menu button made it 217px. It is 293px now.
   Still cramped: the PC builder's banner and step bar.
   Checked in a browser: desktop pages unchanged and the icon strip still
   remembered; at 375px the menu slides over, opens its submenus and closes
   on an outside tap, the Orders table scrolls inside its card, and the
   repair-form client search box is usable (the input cuts off a long label;
   the full selection is shown below it).
9. **Decide VA admin access.** Only the shop's Gmail is set up as an admin
   account. Decide whether the VA needs one before testing starts.
10. **Mark Paid can revive a cancelled order.** Now item 1 of section 12.

**Keeping this file current:** it lives at the repo root as `RNPC-handoff.md`
and is updated as part of each commit. It is repo-safe by design — the removal
specifics live in `RNPC-private-removal-list.md`, and the security items in
`RNPC-private-security.md`. Both stay **outside** the repo and must never be
committed. Before committing an update, check that no
filename, folder, branch, pull request or commit hash tied to a still-reachable
item has crept back in, and that nothing beyond "Mugiwara" identifies the owner.

### When rested, not at the end of a session

12. **History cleanup.** Items tracked privately, followed by a GitHub Support
   request. A rewrite on a public repo with a live fork — do it rested.

### Housekeeping

13. **MySQL as a Windows service** so backups stop depending on XAMPP being
   open at 12:30. Also delete the ~24 `.FAILED` backup files.
14. The old-layout conversions. Notifications (30 Dec), checkout and order
    confirmation (31 Dec) are done; the landing and login pages remain.
15. **The data wipe and clean test pass.** The owner wants this once features
   are finished — and it should happen before testers get real-looking data.

### Working order the owner asked for

Easy first, in small steps, then medium, then hard.

**Easy** — minutes each, no decisions: raw values leaking to the UI
(`Php 40390.0`, `STORAGE_SSD`, `PAID`, `PENDING`); the confirmation heading
always reading "Order Placed";
the Expired stat card using Pending's orange; MySQL as a service;
`MariaDBDialect` to silence HHH000511; `.gitattributes` for line endings.

**Medium** — real logic: Mark Paid reviving a cancelled
order and the duplicate-order double-press; notifications (unread
highlighting, paging, date format); "Request Receipt" dead from the admin
dashboard and bell; repeated admin cancel
re-sending the notice; unstyled modal buttons; and
checking the file type of parts photos.

**Hard** — needs planning first: converting
order confirmation; the landing and login pages; the history
rewrite; the sales report fixes; the data wipe.

### Backlog — appointments polish

- No No-show status; Cancelled currently covers both cases.
- Expired stat card uses Pending's orange. Grey would read better.
- A repeated admin cancel still re-sends the "cancelled" notice.
- No warning **before** a customer confirms cancelling a revived booking that
  the fee stays kept. They are told afterwards, by notification.
- Rescheduling a Confirmed booking hides the customer's repair until the new
  slot is confirmed. Correct per the visibility rule, but may confuse a
  customer. Decide whether to show it with a "awaiting confirmation" note.
- Notification date formatting is inconsistent: reschedule notices read
  "2027-02-17 14:35" while missed notices read "Oct 05, 2026 at 01:32 PM".

### URGENT — found in the 19 Dec audit, not yet fixed

1. ~~Wrong payment QR code~~ — **FIXED, all five checks passed.** The served
   image was always a bare QR of the Maribank account, and an InstaPay code
   that GCash, BPI and RCBC can all scan. The real faults were the visible
   "(Testing only…)" text and no label telling a customer what they were
   scanning. Both fixed; all four methods now show the code with "This code
   pays our Maribank account. Scan it with GCash, BPI, RCBC or any InstaPay
   app."
2. ~~No viewport meta tag~~ — **WRONG DIAGNOSIS, reverted.** 85 pages already
   had it. Adding it to the few that lacked it, with the sidebar fixed at
   264px, would leave ~110px of content on a 375px phone. Recorded in
   CLAUDE.md as an outstanding task: viewport plus a small-screen sidebar,
   done together. **Done 28 Dec** (item 8 in section 7).
3. ~~A PC build in progress is lost~~ — **DONE 31 Dec**, three commits, all
   pushed.
   - **Kept for the tab** (`sessionStorage`) across the sidebar, F5, checkout
     then Cancel and signing in; "Load in Picker" replaces the picks. Picks are
     kept after ordering. **Checked by the owner in the running app — passed.**
     Since 2 Jan the signed-in build is also saved to the account, and an order
     that matches it empties it (see the account backlog item below).
   - **Signing in from the builder's popup returns to the builder**, customer
     and admin; other sign-ins land where they did. **Checked by the owner —
     passed.** An admin already signed in was still signed in after the rebuild
     and restart that brought in the new handler.
   - **Logout clears the picks**, in every tab. An expired session does not.
     **Checked by the owner in the running app — passed:** every tab and every
     route; signed-out picks survive visiting the home page and signing in; an
     admin's logout lands as usual, with no `?signedOut` left in the address.
4. **"Request Receipt" does nothing** when the order popup is opened from the
   admin dashboard or from the bell on most pages.
5. **Double orders** — "Paid" stays clickable while the order is being sent.
   **Cause confirmed in the code 30 Dec:** nothing disables "Paid" after
   "Yes, I've Paid". It used to send again with no popup; since the guard on
   "Paid" (item 7) a second press asks for confirmation again, so a second
   order now takes a second "Yes".
6. **Expired session at checkout** — a customer whose sign-in lapses on the
   checkout page places the order as a guest, so it never appears in their
   Orders (unless staff later link that client record to their account).
   **Read from the code, not reproduced.**
7. **Closed: "Paid" on checkout seemed to send the form with no Confirm Payment
   popup** — found 30 Dec, closed 31 Dec. **Not a page fault and not the mouse:
   most likely operator error during repeated testing** (clicking through the
   popup without registering it).
   - **What was seen:** in the owner's Brave, about 4 times in 5, on both the old
     and the converted page, signed in and out, with and without extensions.
   - **The discriminator is the keyboard.** Tab to "Paid" and press Space: the
     popup opens and stays, showing "Delivery to: no address entered" in red.
     The page waits for an answer.
   - **Recording** (two tries on each page): the popup opened all four times,
     and each time there was one click on "Paid", then one on "Yes, I've Paid"
     0.4 to 3 seconds after the popup finished opening. No extra click.
   - **Not extra clicks from the mouse:** in that window size the two buttons are
     about 500px (old page) and 600px (converted) apart, so the pointer was moved
     to "Yes" before it was clicked.
   - **Guard kept:** if the popup cannot be opened, "Paid" sends nothing and says
     to refresh. That covers Bootstrap not loading, which does send the form
     without a popup (reproduced). **Checked by the owner, 31 Dec:** with
     `bootstrap.bundle.min.js` blocked the message shows and nothing is sent;
     unblocked, the popup opens and Cancel sends nothing.

### Backlog — UI and UX

- **Delete a saved build — done, checked by the owner 2 Jan.** An × on each My
  Builds card, asking first in the app's own popup. The popup names the right
  build, Keep it and Esc leave it alone, and Delete build removes only that
  card, which stays gone after a reload. The delete route already existed and
  checks the owner; only the button was missing. It now has tests
  (`SavedBuildDeleteTest`).
- My Builds showed plain browser buttons because it did not load the button or
  badge styles. **Fixed, and checked by the owner in the running app, 2 Jan:**
  New Build, Load in Picker and Order Build are blue, and Duplicate Build is
  white with a border.
- Still on the old layout: the landing page (`index.html`, 286 lines, a static
  file not a template) and `login/login.html`, which was found in the audit and
  has two sign-in mockups already. Do them together.
- One state, two labels: the Orders list calls an order "Awaiting Payment"
  (`status-badge.html`, and the Status filter on both Orders pages) while the
  popup calls the same order "Payment Verification"
  (`orderConfirmation.html`, its badge and box heading).
- The support ticket card is visibly plainer than the booking and repair cards:
  no section panels, icons or coloured headings (`support/detail.html ::
  ticketDetail`). It looks the same on `/support`, so it is older than the
  notifications conversion. Bring it up to the same standard.
- On `/support`, clicking View All while a ticket is part-written reloads the
  page and discards the draft (it is a plain link to `/support?all=true`).
- Raw values leak to the UI: "Php 40390.0", `STORAGE_SSD`, `PAID`, `PENDING`.
  **Seen on screen 29 Dec:** the checkout order summary shows "Php 8760.0" on
  the line item above a Total of "Php 8,760.00" (`orderCheckout.html`; the
  Total is already formatted), and the order Details popup shows "Php 4300.0"
  (`orderConfirmation.html`, whose line items, total and confirmation
  sentences all print the raw number).
  **Confirmed again 30 Dec:** the order confirmation page and the admin order
  Details popup both show "Php 10000.0". The popup is the same card as the page
  (`orderConfirmation.html :: orderCard`), so one fix covers both.
  The admin's "placed order" notification carries the same raw number
  (`OrderController.placeOrderInternal`, "(Php " + the total). It is stored
  text, so fixing it changes new notifications only.
- The confirmation heading always reads "Order Placed", even for an old or
  cancelled order.
- ~~Bootstrap is loaded twice on three templates~~ — **DONE 29 Dec, clicked
  through by the owner in the running app.** This line used to say it could leave a
  stuck grey backdrop behind popups. It could not: the second copy had a wrong
  `integrity` hash, so the browser blocked it and it never ran, and no backdrop
  stuck in testing even with the hash corrected. Do not add the second copy
  back with a good hash: the top menu then closes as soon as it is clicked.
- On the notifications page, pressing Cancel in a popup opened from inside the
  detail popup closes both. It happens with one copy of Bootstrap too, so
  removing the second copy neither caused nor fixed it.
- Unread highlighting on notifications never shows — they are marked read
  before the page is drawn.
- A failed popup load puts an error page, or the whole Orders page, inside the
  popup.
- No paging on notifications; every one is listed.
- A radio button that holds keyboard focus is changed by arrow keys meant for
  scrolling, so a choice can flip without being noticed (on checkout, after
  clicking "Delivery", the down arrow selects "Pickup"). Normal browser
  behaviour; it affects **every radio group in the app**, not just fulfilment.
  The Confirm Payment popup's fulfilment line only guards checkout.
- The landing page's `?error` message never fires.
- `/computer` free-text search covers only brand and model.
- Category tabs on `/computer` don't update the address bar.
- ~~The 404 page shows a stack trace~~ — **local only; it was not a public
  leak.** The trace comes from DevTools, which is on when the app runs from
  IntelliJ. The built jar leaves DevTools out and shows no trace and no error
  message. A plain error page replaced the Whitelabel one on 29 Dec; it shows
  the trace only when DevTools supplies it. It still matters in two cases:
  **testers using the app on the owner's machine** while it runs from IntelliJ
  (they see full traces), and **a Railway start command that does not run the
  jar** (`spring-boot:run`, for one). Nothing in the repo sets a start command,
  so check the service's deploy settings before redeploying. Railway ran the
  packaged jar in September (deploy log of 9 Sep), so DevTools was off in
  production then. Do not set `include-stacktrace=never` in
  `application.properties`: it removes the local traces too.
- Parts and laptop delete modals have unstyled buttons.
- The PC builder's sign-in popup (`fragments/auth.html`) looks unstyled: its
  Google button and divider are styled only in the login page and the static
  landing page, and `/build` loads neither. (`demo.css` had them too, but
  `/build` never loaded it, so deleting that file changed nothing here.) Read
  from the code, not seen on screen.
- ~~An upload over 10 MB returns an empty response~~ — **DONE 29 Dec, checked by
  the owner in the running app.** Every upload box now refuses a too-large file
  in the browser; one global handler shows a "too large, nothing was saved" page
  as the backstop; the support controller's handler, which never ran, is gone.
  Past about 50 MB with the browser check bypassed, the connection is still
  reset. `max-swallow-size` is 51 MB so that a refused upload is never read
  further than the largest one the app accepts.
- Parts photos (all the parts forms) are not checked for file type or content:
  anything up to 10 MB is stored as a part's photo. Client photos, repair photos
  and receipts are checked. Admin-only upload routes.
- An empty file counts as "no upload" with no warning to the user.
- Placing an order does not check stock: an out-of-stock part cannot be added in
  the builder, but one that sells out after it was picked, or one from a saved
  build, can still be ordered. Read from the code, not reproduced.

### Backlog — orders, sales, data

- Mark Paid moves an order straight to Order Confirmed, skipping a step.
- Nullable cost (batch 1b) — needs hand SQL.
- A "Diagnostic fees" line in the sales report.
- The three sales report findings in section 3.
- **At the data wipe, not before:** the Xendit code was removed on 29 Dec, so
  two columns on `rnpc_orders` are no longer used. They are harmless where they
  are. Optional, on each database, and only once the running build is the one
  without the two fields (an older build still reads them):

  ```sql
  ALTER TABLE rnpc_orders
      DROP COLUMN payment_session_id,
      DROP COLUMN payment_link_url;
  ```

### Backlog — the build in progress saved to the account — DONE 2 Jan

All five commits are pushed. What the owner has not checked is listed under
commits 1, 4 and 5.

- **Keep the build in progress against the account, like a shopping cart**
  (Shopee), so it survives logout, closing the browser and moving to another
  device. Asked for by the owner 31 Dec; design agreed 1 Jan 2027.

**Design**

- Its own table, `rnpc_build_drafts`: one row per user, the nine part ids, a
  version and an updated time. Not a flag on saved builds, and not listed in My
  Builds. No names or prices; no expiry.
- Written on every change, one request at a time. Signed out, the picks stay in
  `sessionStorage` as now; signed in, the account's draft is the one that counts.
- Signed-out picks that differ from the account's draft: **ask** which to keep.
  Nothing is saved until answered.
- Two devices clashing: a save from an out-of-date version is refused and the
  customer is **asked**, in words for that moment — their pick did not save, and
  why. Not the sign-in wording.
- Clear All empties the account's draft (the row stays), through a route of its
  own; the save route refuses an empty draft. **Logout clears the tab only and
  must never write to the draft table.** Clear All and logout are separate
  functions. Guaranteed on the server and tested there: no JavaScript test
  runtime (owner, 2 Jan).
- Removing the last part with its × also empties the build on purpose, so it uses
  Clear All's route (agreed 2 Jan). Logout still sends nothing.
- An order that matches the draft clears it. This replaces "picks kept after
  ordering", which was decided for the tab-only design.
- The dashboard card says "Continue your build" when a draft exists.
- Parts deleted from the catalog drop out of a draft; say so when it happens.
- Both questions use the app's own popup, not a browser dialog (owner, 2 Jan).
  The sign-in one shows the two part lists side by side, with their totals.

**Commits**

1. Ask before "Load in Picker" / "Continue Build" takes picks away — **built
   and pushed.** Checked by the owner in the running app, 2 Jan:
   - The question is the app's own popup and names the parts — **passed.**
   - "Keep my current build" and Esc both keep the picks — **passed.**
   - "Load saved build" replaces them — **passed.**
   - From the dashboard's "Continue Build" — **not checked**: the button was not
     on the owner's dashboard. It is hidden only while a paid order has an
     unfinished build (orders awaiting payment do not hide it). It opens the
     same address as "Load in Picker".
2. Table and service, with tests — **built and pushed 2 Jan.** Clear
   All is version-checked like a save, so an out-of-date page cannot wipe what
   was picked elsewhere. Table created locally, 12 columns, confirmed by the
   owner from the startup log (2 Jan).
3. Save route (signed in only, JSON only) and Clear All's route — **built and
   pushed 2 Jan.** `BuildDraftRoutesTest` runs them behind the real
   `SecurityConfig`: a logged-out session cannot save, the save route refuses an
   empty draft, and only Clear All's route can empty one. **Checked by the owner
   in the running app, 2 Jan — passed:** a signed-out save got 401; the draft
   read back with the picked CPU; an empty save got 400 and the CPU survived.
4. The builder loads and saves the draft, with both questions, Clear All in the
   app's own popup, and the dashboard card — **built and pushed 2 Jan.**
   **Checked by the owner in the running app, 2 Jan:**
   - Clear All's popup: "Keep my build" and "Clear all" both correct — **passed.**
   - Picks survived closing Brave completely and reopening it — **passed.**
   - Two devices: the clash popup appeared, would not close on Esc or an outside
     click and asked again after F5. "Use the other one" and "Keep this screen's
     build" both resolved correctly, and the losing side's part was gone after a
     reload — **passed.**
   - Sign-in question: both builds shown with totals, the account's draft
     untouched while it was open, "Use my account's build" restored the four
     saved parts — **passed.**
   - Logout: the second tab emptied by itself and the draft was unchanged (same
     version, nothing written); signing in again restored the parts with no
     question — **passed.**
   - The × on the last part did empty the account's draft, unlike logout —
     **passed.**
   - "Load in Picker" asked first and named only what would be lost —
     **passed.**
   - A deleted part was named in the Build Summary and the rest kept —
     **passed.** The owner prefers that inline notice to a popup.
   - The dashboard card saying "Continue your build" — **not checked**: the
     account used has a paid order still being built (ORD-00011), which takes
     that card.

   Also not run by the owner, only on the mock server: "Keep what I just picked"
   on the sign-in question, and Continue to Summary while a question is open.

   Choices made while building, for the owner to change if wanted:
   - A paid order with an unfinished build still shows on the dashboard card
     ahead of the draft.
   - Deleted parts are written out of the draft, unless none would be left.
   - A saved build with no part still sold no longer replaces the picks.
   - Continue to Summary waits for the last pick to be saved, and stays put if
     that raises the two-device question.
   - A device that is only looking does not update by itself; it catches up on
     reload or Back.
5. Clear the draft when a matching order is placed — **built and pushed 2 Jan.**
   "Matching" is exactly the same part in every slot. A guest's order touches
   nothing: their picks stay in the tab, and would go to the account if they then
   signed in to an empty draft. **Checked by the owner in the running app,
   2 Jan:**
   - A matching order emptied the draft, and the other browser saw it empty —
     **passed.**
   - A non-matching order (two parts ordered, three in the draft) left the draft
     alone — **passed.**
   - The dashboard card no longer offering "Continue your build" after the
     matching order — **not checked**, for the same reason as above.

### Backlog — non-repair IT work through General Consultation

When the booking service is General Consultation, hide the Device Type dropdown
and show only the concern field, with a placeholder such as "Website creation,
SEO, setting up servers, etc", so the shop can take non-repair IT work.

What the code does today:
- **Device Type is required** on every booking, and a consultation only accepts
  Desktop or Laptop.
- **A consultation creates a repair record**, like every booking. The job slip
  and the Released status assume a physical device, so both need a decision
  before this is built.

### Old-layout conversion — audit results, 19 Dec

Three of the four are converted, and the old `fragments/nav.html` sidebar and
`demo.css` are deleted (31 Dec); the landing page is left. At the audit all four
used those two files plus plain Bootstrap, and hardcoded the title, heading, badges, buttons and modals. Modern
pages take the sidebar, topbar, bell and popup from `layout-app`, plus
`page-header`, `status-badge` and `money`.

| Page | File | Copy from | Risk | Why |
|---|---|---|---|---|
| ~~Notifications~~ **done 30 Dec** | `notificationIndex.html` | `search/searchResults.html` | **Low** | Mostly removes code — drops its own popup and script for the shared ones |
| ~~Checkout~~ **done 31 Dec** | `orderCheckout.html` | `appointments/appointmentCreate.html` | **Medium** | Multipart POST to `/order/place`, receipt upload, QR script, confirm-payment popup. Self-contained though |
| ~~Confirmation~~ **done 31 Dec** | `orderConfirmation.html` | `appointments/appointmentView.html` | **High** | Its `orderCard` block is also the popup on Orders, both dashboards, search and the bell — one change moves five surfaces |
| Landing | `index.html` | nothing close | **High** | Static file, not a template. A rewrite, and it needs decisions first |

**Recommended order: ~~Notifications~~ → ~~Checkout~~ → ~~Confirmation~~ → Landing.**

**Decided 30 Dec:** the shared sidebar gets no Notifications entry. The bell's
"View All" is the route, as on other platforms.

**Mockups** (richer than first thought):
- Landing — complete, in `gpt/Landingpage/claude-redesign/` (desktop plus
  `landing page home.png` for phone). Older concepts: `Landingpage.png`,
  `Services.png`, `Build a pc.png`.
- Confirmation and Notifications — partial panels inside `User Interface.png`,
  an early nine-screen concept branded "RCBC".
- Checkout — none.
- `User Dashboard v2.png` is the customer dashboard already in the current
  shell.

**Decisions needed before the landing page:**
- The mockup promises anyone can browse parts, but `/computer`, `/laptop` and
  `/cellphone` are admin-only.
- The sign-in copy says booking needs a Google account, but guests can book.
- Shop address, contact number and Facebook page are placeholders.
- The mockup uses a different font and a darker blue than the app.
- The Order Details panel shows things the app has no data for: quantities,
  item pictures, a time per step, and Print.

**Shared work worth doing once, before the conversions:**
- One helper for the topbar data (name, role, bell). Three pages need it and
  `AppointmentController` already has a private version.
- One "Request Receipt" handler for orders that doesn't fire twice on
  appointment pages.
- One payment block (QR, reference, receipt) shared by checkout and booking.
- Page tests — checkout and confirmation have them now (`CheckoutPageTest`,
  `OrderPageTest`); the landing page has none.

**Confirmation page, in three commits** (decided 31 Dec): (1) the shared popup
keeps a card's ids apart from the page's — **done**; (2) move the page to the
shared layout, with the same card style as the popup on Orders — **done**;
(3) delete `nav.html` and `demo.css` — **done**. The card's own content (raw "Php 8760.0", badge
wording) is left for later. The card is drawn two ways, the full page and the
popup fragment, not five.

Commit 1 also fixed live faults, reproduced in a test copy: after opening
another record from the bell, the booking form's "Upload the Receipt" label fed
the hidden popup, an appointment page's Upload Receipt and Reschedule buttons
greyed out the screen with no window on it, and the support ticket page's Reply
and Status labels did nothing. A draft of the converted page without the fix
sent Mark as Paid and a receipt upload to the page's order instead of the
popup's.

Checked by the owner in the running app, 31 Dec:

- **Booking form receipt label — passed.** After viewing an order from the bell
  and closing it, the file went into the booking form's own box and showed in
  the Appointment Summary. The booking was not submitted.
- **Appointment page Upload Receipt — not checked.** No appointment was awaiting
  a receipt, so the button was not on the page. The admin's Reschedule button on
  an appointment page goes through the same mechanism, if a check is wanted.
- **Converted confirmation page — passed.** Sidebar, top bar and bell work, the
  menu button collapses and expands, and the card matches the Orders popup apart
  from its width.
- **After the deletion — passed.** The landing page is unchanged, still on the
  old design, and the order page works as admin.
- The support labels are **not yet checked in the running app.**

### Backlog — housekeeping

- `MariaDBDialect` to silence the HHH000511 warning.
- `.gitattributes` for line endings.

---

## 8. Test accounts and conventions

| Account | Use |
|---|---|
| Test Admin | Admin views, `/appointment`, `/repair`, `/client` |
| Test User | Customer views |
| Test User 2 (nami san) | The customer who owns the expired bookings — use for visibility checks |

**Making a bad-upload test file.** A 0-byte file is treated as "no file chosen"
and will *look* like a validation failure when it isn't. This cost us an hour.
Make a real one:

```
echo this is not an image > "%USERPROFILE%\Downloads\notapicture.jpg"
```

Use `Downloads`, not `Desktop` — OneDrive redirects the Desktop path and it
fails.

---

## 10. Public repo exposure — audited 19 Dec, partly actioned

The repo is public with one fork. A full audit ran on 19 Dec. **No credentials,
API keys, customer IDs, receipts or profile photos are committed.** Profile
photos go to `private/profile-photos/` and are properly ignored. Secrets use
environment variables; `application-secrets.properties` was never committed.

### Done

`.gitignore` hardened in `1408f29`: `public/images/*` plus `.env`, `*.log`,
`*.sql`, `*.pem`, `*.key`, `*.p12`, `*.jks`, `application-*.properties`.
Negation lines keep the QR and five drive photos the app serves. No tracked
file was untracked — 463 before and after.

Session log redacted so it no longer points at anything still reachable.

**Workflow change:** a new part photo you want committed so it reaches Railway
will no longer appear in `git status`. Add it with `git add -f`.

### Still outstanding

**THIS FILE IS SAFE TO COMMIT.** The specifics deliberately are not here. A
small number of items still need removing from history; they are listed in
`RNPC-private-removal-list.md`, which is **kept outside the repo** and must
never be committed. Naming them in a tracked file would point people straight
at them while they are still reachable.

What is safe to record here:

- A few items need history removal, plus a **GitHub Support request
  afterwards** — a force-push does not clear cached commits or pull-request
  copies.
- The fork holds master from June 2025 and is not a leak path for any of them.

**Do not attempt a history rewrite while tired.** Public repo, live fork,
force-push — that is how work disappears.

### The payment QR

`public/images/maribank-qr.png` is the served code: QR only, 720x720 PNG with
a 60px quiet zone, verified to decode identically to the original. Because
`public/images/*` is ignored, adding an image there needs `git add -f`.

### QR browser checks — all passed, 19 Dec 03:40-03:46

1. Checkout, all four methods — heading names the method, same code and label
   each time, no "Testing only".
2. Booking, all four methods — same.
3. Signed out — the served code loads; the old unused image no longer does.
4. After an upload error — the QR and the selected method both survive, form
   fields preserved.
5. Scanned with the GCash app — resolves to the Maribank account.

Both corrections are applied. All four methods show the code with the label
"This code pays our Maribank account. Scan it with GCash, BPI, RCBC or any
InstaPay app." `payment-qr.js` is the single place to wire in real GCash, BPI
and RCBC codes when they arrive. `PublicImages.java` holds an allow-list — a
new image will not load unless it is added there, and `PublicImagesTest` now
fails if a listed QR is missing or not public.

## 11. Client record linking — steps 1, 2a, 2b and 2c DONE

**Steps 1, 2a, 2b and 2c are committed, pushed and logged. 745 tests passing.
Every browser check passed.**

### The bug

Any Google account could claim an unclaimed customer record by typing its phone
number into a booking. Automatic, no prompt, no staff step. The claimer then
saw repairs with costs, technician and photos, orders, appointments, receipts
and contact details — and could cancel bookings, forfeiting the fee, or replace
a receipt, which deletes the original. Locally 7 of 14 records were claimable,
6 with history.

Two further leaks found in the same audit:
- **Reverse leak:** once a record was linked, anyone else booking with that
  number, even signed out, appeared inside the owner's account.
- **Walk-in door:** a stranger books with someone's number before that person
  has a record; that person later comes in as a walk-in and their repair lands
  on the stranger's account.

### The rule now implemented

**An account may only ever be linked to a record created for it. Never to one
that already existed.**

- Signed in: use the account's own record if it has one; otherwise create a new
  linked record, even when the number matches an existing one. Never set
  `user_id` on an existing record.
- Signed out: use or create only unlinked records.
- Admin bookings and walk-in tickets: use or create only unlinked records. Link
  nothing.
- Duplicate phone numbers are now normal. The form's refusal
  (`rejectDuplicateNumber` in `ClientController`) became a post-save notice
  naming the other record. Nothing else assumed uniqueness; the database never
  required it.
- `linkToUser` and `findByContactNumber` are gone, so nothing can reintroduce
  the bug.
- New columns `linked_at` and `linked_by` record who created a link and when.
  For staff-created records read "linked by" as "entered by". A reused record
  is not restamped. Both columns exist locally as of 20 Dec.
- Existing links were deliberately left alone — the data is being wiped anyway.

The rule lives in `ClientService.clientForBooking`.

**Accepted cost:** an account holder will not see walk-in work unless staff link
it, by hand (step 2a) or at the counter (step 2b).

### Browser checks — all passed, 20 Dec 05:00-05:15

| Check | Result |
|---|---|
| Signed-out booking on a linked number | **PASS** — new unlinked record; the appointment points at it, the linked record untouched |
| Admin booking for a customer | **PASS** — new unlinked record, nothing linked to the admin |
| Walk-in ticket on a linked number | **PASS** — new unlinked record, stamped "Staff …, walk-in ticket" |
| Second walk-in, same number | **PASS** — reuses the record, no third row, not restamped |
| Client form with a duplicate number | **PASS** — saves, with a notice naming the other record |
| Signed-in customer with an existing record | **PASS** — reuses it, no second record |

Not separately tested: the edit variant of the duplicate-number form, and a
signed-in booking by someone with no record of their own against a number that
matches an existing walk-in. Both low risk.

**Testing lesson:** the first attempt looked like a failure — no new record,
booking visible in the account — but the booking had been made while signed
in, which is correct behaviour. Use a private window and confirm the header
shows no account before concluding anything about a signed-out path.

### Guest stamp, added after the checks

Guest-created records were getting no provenance while staff-created ones were.
Now stamped "Guest, at booking" / "Guest, at checkout".

**Correction, 28 Dec:** this section used to say a guest booking would let you
see the stamp. It could not. The customer details page printed the stamp only for
linked records, and a guest's record is unlinked (linking it replaces the stamp),
so no walk-in record's stamp could be read there. The page now shows every stamp,
under **"Recorded"** — one neutral heading, because a stamp may be an origin, a
link or an unlink. Checked by the owner in the running app, 28 Dec, and passed.

**"Guest, at booking" has still never been seen rendered:** no record carries a
guest stamp yet. What changed is that it can now render.

Records added from the **Customers page** are stamped "Staff …, added by hand",
seen on the details page on 28 Dec.

### Step 2a — staff Link and Unlink: DONE

On the client details page, admin only. A Link button appears **only** where
the record's contact number already belongs to a customer account — either on
its profile or on a record that account owns. No search, no way to pick an
arbitrary account, so the path step 1 closed cannot be reopened by hand.

Matching counts a number on a linked record as well as the profile number,
because Google sign-up supplies no phone number: profile-only matching would
miss every customer who has only ever booked online.

The confirmation states that linking shares the record's **whole** history —
every repair, order, appointment, receipt and the contact details on them,
including anything a guest booked with that number — and warns that *a
matching number only means someone typed it*. Unlink has a lighter
confirmation saying what the customer stops seeing and that nothing is
deleted.

Both actions stamp `linked_at` and `linked_by`. Unlink clears `user_id` but
keeps the stamp. Neither is reachable by a non-admin, confirmed by a direct
POST returning 403.

All seven browser checks passed, 20 Dec 19:43-19:51.

### Step 2b — the link offer at the point of entry: DONE

Committed in `89de079`.

- The walk-in ticket and admin booking forms show, as the number is typed, that
  it matches a customer account, naming the holder and their email, with an
  unticked box to link it. The box clears if the number changes.
- Where the account already owns a record with that number, the job files onto
  that record rather than creating another. **Consequence to know at a
  counter:** the slip then shows that record's name, not what was typed.
- The warning is lighter than the client page's, because a yes either adds
  today's job to a record they already see or links a record containing only
  today's job. That holds only because a yes never reuses an unlinked record.
- The offer renders only for admins; the lookup endpoint returns 403 to a
  customer. Both confirmed in the browser.
- All seven checks passed.

**Accounts with no email are never offered** (28 Dec), on the client page or at
the counter: sign-in matches by email, so nobody can open one. An existing link
to one is left alone and keeps Unlink, but cannot be made again once removed.

**Still open:** the same offer on admin checkout.

### Step 2c — one client search box on the repair forms: DONE

Committed in `279b92e`. The Add and Edit repair forms pick the client in one
search box over the whole list, narrowing by name and number. Entries read
"name · number · Walk-in client" or "· linked to email", so records sharing a
name are told apart. Nothing is auto-selected, Enter in the box never saves,
and the chosen id travels in a hidden field. An interim filter box over the old
dropdown was never committed.

Twelve browser checks passed, including that the selection survives a failed
server-side validation, and that a repair on an unlinked walk-in record stays
invisible to an account holding the same phone number.

**Run `src/test/js/client-picker-test.html` in a browser whenever
`client-picker.js` changes.** The Maven suite runs no JavaScript.

**At phone width** the box was 29px wide with the sidebar expanded and 217px
once the menu button was tapped. With the slide-over menu it is 293px.

### The profile email — DONE

The profile page let a user edit their account email while sign-in matched
accounts by that email. A customer who changed it locked **themselves** out at
the next sign-in and blocked the real owner of that address from ever having an
account. An admin who changed it handed admin access to whoever owned the new
address — **every** sign-in, not just the first — and a changed shop-admin
address would stop the app starting.

Fixed by removing the field rather than ignoring it: the address is displayed,
not submitted, so there is nothing to bind. A forged parameter reaches nothing
and the rest of the save proceeds normally instead of failing validation.
Records added from the Customers page are now stamped too, so every client
record records how it came to exist.

Verified in the browser: a forged email POST is dropped while the save
succeeds; the field cannot be typed into; sign-out and sign-in lands on the
right account; hand-added records read "Staff …, added by hand".

**If you ever retest this page, confirm the build first.** The first run of
these checks was against a stale build and convincingly appeared to show the
fix failing — it produced a comma-joined email and a validation error, and led
to a wrong diagnosis. `document.querySelector('[name=email]')` must return
`null` before any result on this page means anything.

---

## 9. Lessons worth not relearning

- **Quote the right HEAD.** Commit prompts have twice quoted a stale hash.
  Always re-check HEAD before writing a commit prompt.
- **Put the test results in the commit prompt.** A prompt written before the
  browser checks finish will tell Claude Code to log them as outstanding, and
  it has no way to know better. Update the log step before sending, or expect a
  correction round. This happened on step 6.
- **A 0-byte file is not a failed validation.** See section 8.
- **DevTools will run your startup job before you're ready.** Back up first.
- **Predictions about row counts have been wrong twice.** Query the table,
  don't guess how many records a job will touch.
- **Claude Code catches bad instructions.** When it pushes back on wording or a
  hash, it has been right every time so far.
- **Check the visibility rule before calling a missing repair a bug.** Two
  false alarms came from forgetting that a repair only shows to the customer
  while its appointment is Confirmed. Query the database first; the UI absence
  usually means Pending, not broken.
- **Verify severity before escalating it.** Four calls were wrong in one
  night, all from inferring rather than checking: a `followRescheduledSlot`
  bug, duplicate client records, a spec conflict, and a "live data leak" at a
  public URL that turned out to be a bare QR. Claude Code caught every one by
  reading the file. Query or read first; assert after.
- **Read the spec before declaring something off-spec.** Check 2 was recorded
  as a spec discrepancy and an open decision. The step 5 brief actually said
  "never downgrade NOT_REFUNDABLE", and the docs already matched. Claude Code
  found this by reading the files. Three wrong calls were made on step 5 in one
  night — all from reasoning about the code rather than querying or reading it.
- **Confirm the build before testing, and before writing an attack script.**
  A whole round of profile-email testing ran against a build four hours old and
  appeared to prove the fix had failed. Worse, the "forged value" script was
  written for that stale build, where it *would* have locked an account out —
  only an HTML validation quirk stopped it. Verify the running code first.
- **A public commit advertises what it removed.** Claude Code declined to put
  the hashes of the redaction commits into the public session log, because a
  removal commit's diff shows exactly what was taken out. Worth remembering for
  any cleanup work.
- **Confirm which record you are testing.** A revive check meant for
  appointment 3 was run against 5, then 4, which muddied two rounds of
  evidence. Name the appointment id in the step and re-read the row before
  clicking.
