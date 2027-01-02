# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Working agreement

**Do not run the app, do not touch the database, and do not commit.** The owner runs and reviews the
app themselves through IntelliJ and keeps control of when it starts, when the DB is hit, and what
enters git history. Write the change, verify it statically, report, and stop.

Note that `./mvnw.cmd test` is **not** safe under that rule: `InventoryApplicationTests.contextLoads`
boots a full Spring context and connects to the dev database. Run only narrowly scoped unit tests by
name (`-Dtest=SalesReportServiceTest`) that mock their collaborators and need no context.

To verify work without running anything: compile, read the templates, and where behaviour genuinely
needs proving, write a mock-based unit test or build a throwaway harness outside the repo. Then hand
the owner the steps to check it ("stop the app in IntelliJ, rebuild, restart, reload /sales").

On Railway, "after deploy" SQL means **once the new deployment shows ACTIVE**, not when the push
goes out: the old build keeps serving traffic throughout the build, and breaks if its columns are
dropped early.

`master` has GitHub branch protection (a pull request, passing Code Scanning, and signed commits),
but this is a solo repo and the owner's pushes deliberately bypass it - GitHub's "Bypassed rule
violations" notice on push is expected here, not a problem to fix or flag. Don't report it.

## File encoding: UTF-8, no BOM

**Every text file in this repo must be saved as UTF-8 without a BOM.** Spring Boot reads Thymeleaf
templates as UTF-8 and `spring-boot-starter-parent` compiles sources as UTF-8, so anything else is
silently wrong until it reaches a browser.

This has already broken twice, both times a single cp1252 byte written where UTF-8 was expected:

- `templates/support/detail.html` - four bare `0xB7` (cp1252 `·` MIDDLE DOT), which rendered the
  ticket header as `SUP-00003 � Appointment`. **Fixed** by re-encoding to `0xC2 0xB7`.
- `templates/admin/dashboard.html` - one bare `0x97` (cp1252 `—` EM DASH) used as the null-date
  placeholder in the recent-orders table, which rendered `�` for any order with a null
  `createdAt`. **Fixed** by re-encoding to `0xE2 0x80 0x94`.

A lone high byte like this is *not valid UTF-8 at all*, so the decoder substitutes U+FFFD. Correctly
encoded punctuation is fine and already used elsewhere - `sales/salesReport.html` contains `—`, `–`,
`·`, `×` and `›` as proper multi-byte sequences.

Two things to watch: an editor set to the Windows ANSI codepage will reintroduce this silently, and
two of the four occurrences in `detail.html` were inside `#temporals.format(...)` **pattern
strings**, where an HTML entity such as `&middot;` is not a safe substitute. To check a file:
`python -c "open('path','rb').read().decode('utf-8')"` - it raises if the file is broken.

## Project overview

Spring Boot 3.3.11 (Java 21) server-rendered shop-management app for RN PC, a PC and cellphone
repair shop. Thymeleaf + MySQL/MariaDB, Google-only sign-in.

It is much more than an inventory CRUD app. It covers: a ten-category parts inventory, a PC builder
with saved builds, customer orders with checkout and a build timeline, appointments, repair records
with warranty tracking, support tickets, notifications, per-user search, a sales report, and
separate customer and admin dashboards.

## Common commands

```
./mvnw.cmd clean package            # build (Windows; use ./mvnw on POSIX shells)
./mvnw.cmd -o compile               # fast compile check - the usual way to verify a change
./mvnw.cmd test -Dtest=SalesReportServiceTest   # a single, context-free test class
```

`./mvnw.cmd spring-boot:run` starts the app, but see the working agreement above - don't.

The app listens on `${PORT:9090}` - 9090 locally, and whatever Railway injects when deployed.

## Database

`spring.datasource.url` is `jdbc:mysql://${MYSQLHOST:localhost}:${MYSQLPORT:3306}/${MYSQLDATABASE:rnpc}`
with `${MYSQLUSER:root}` / `${MYSQLPASSWORD:}`. Locally that resolves to XAMPP's bundled MariaDB with
no password; on Railway the MySQL plugin injects those five env vars, so the same properties file
works unmodified in both places.

`spring.jpa.hibernate.ddl-auto=update`, so `@Entity` changes apply on next start. There are no
migration scripts, and no rollback - be deliberate about entity edits.

Secrets (the Google OAuth client id and secret) live in `application-secrets.properties`, which is gitignored and
imported optionally, so the app still starts when it's missing.

**Time zone is pinned to `Asia/Manila`**: the first line of `InventoryApplication.main` calls
`TimeZone.setDefault(...)`, so every `now()` / `LocalDate.now()` and the timestamps written to
`DATETIME` columns are Manila time on any host, and the daily expiry job's cron must carry
`zone = "Asia/Manila"` too. Nothing changes locally (the dev machine is already UTC+8). Railway rows
written while its container ran in UTC will display eight hours later once this is live.

## Database changes not in migrations

There are **no migration scripts**. `ddl-auto=update` creates everything below automatically on a
fresh start, so a local dev database needs nothing done by hand. The DDL is recorded here for a
managed database where `ddl-auto` is off or schema changes are reviewed - and as the record of what
has been applied by hand so far.

`ddl-auto=update` only ever **adds**; it never drops or alters an existing column. So a column whose
type or nullability changes in an entity will *not* be updated on an existing database.

**Two columns added to the existing `rnpc_orders`** (`Order.buildStage` / `fulfilmentMethod`, both
`@Enumerated(STRING)` with no `@Column`, so Hibernate's default `VARCHAR(255)`, both nullable -
`buildStage` is null until an admin marks the order paid):

```sql
ALTER TABLE rnpc_orders
    ADD COLUMN build_stage       VARCHAR(255) NULL,
    ADD COLUMN fulfilment_method VARCHAR(255) NULL;
```

**Two columns added to the existing `rnpc_appointments`** (by `d48f703`; `Appointment.serviceType` /
`deviceCategory`, both explicitly `VARCHAR(32)` and nullable - the table itself predates these):

```sql
ALTER TABLE rnpc_appointments
    ADD COLUMN service_type    VARCHAR(32) NULL,
    ADD COLUMN device_category VARCHAR(32) NULL;
```

**One column added to the existing `rnpc_repair_records`** (customers batch 6;
`RepairRecord.receivedByEmployeeId`, `@Enumerated` not involved - plain `String`, so Hibernate's
default `VARCHAR(255)`, nullable - set only for a repair created from a walk-in ticket, see Walk-in
tickets):

```sql
ALTER TABLE rnpc_repair_records
    ADD COLUMN received_by_employee_id VARCHAR(255) NULL;
```

**One column added to the existing `rnpc_clients`** (customers batch D1; `Client.archivedAt`, a
`java.util.Date`, so Hibernate's default `DATETIME(6)`, nullable - set only when a customer with sales
is removed, see Removing a customer). `ddl-auto=update` adds it at the next start; for a managed
database it is safe to run before the new build, because the old build ignores the column:

```sql
ALTER TABLE rnpc_clients
    ADD COLUMN archived_at DATETIME(6) NULL;
```

**Four columns added to each of the existing `rnpc_orders` and `rnpc_appointments`** (phone matching
step 1; the embedded `TypedContact`, all nullable, null on every record made before it - **not yet
applied to either database**). `ddl-auto=update` adds them at the next start; for a managed database
they are safe to run before the new build, because the old build ignores them:

```sql
ALTER TABLE rnpc_orders
    ADD COLUMN contact_name    VARCHAR(255) NULL,
    ADD COLUMN contact_number  VARCHAR(255) NULL,
    ADD COLUMN contact_email   VARCHAR(255) NULL,
    ADD COLUMN contact_address TEXT NULL;

ALTER TABLE rnpc_appointments
    ADD COLUMN contact_name    VARCHAR(255) NULL,
    ADD COLUMN contact_number  VARCHAR(255) NULL,
    ADD COLUMN contact_email   VARCHAR(255) NULL,
    ADD COLUMN contact_address TEXT NULL;
```

**Two columns added to the existing `rnpc_clients`** (walk-in linking step 1; `Client.linkedAt`, a
`java.util.Date`, and `linkedBy`, a `String`, both nullable - when and how the record was created, or
last linked or unlinked by hand;
null on every record made before this - **applied locally by
`ddl-auto`, not yet on Railway**). `ddl-auto=update` adds them at the next start; for a managed
database they are safe to run before the new build:

```sql
ALTER TABLE rnpc_clients
    ADD COLUMN linked_at DATETIME(6) NULL,
    ADD COLUMN linked_by VARCHAR(255) NULL;
```

**One new table for the build in progress** (`BuildDraft`; **applied locally by `ddl-auto`, not yet on
Railway**). For a managed database it is safe to run before the new build:

```sql
CREATE TABLE rnpc_build_drafts (
    user_id         BIGINT      NOT NULL,
    cpu_id          INTEGER     NULL,
    gpu_id          INTEGER     NULL,
    motherboard_id  INTEGER     NULL,
    ram_id          INTEGER     NULL,
    storage_ssd_id  INTEGER     NULL,
    storage_hdd_id  INTEGER     NULL,
    psu_id          INTEGER     NULL,
    case_id         INTEGER     NULL,
    cooler_id       INTEGER     NULL,
    version         BIGINT      NULL,
    updated_at      DATETIME(6) NOT NULL,
    PRIMARY KEY (user_id)
) ENGINE=InnoDB;
```

**Three new tables for support tickets.** `data` is `LONGBLOB` - set explicitly via
`columnDefinition`, and also what Hibernate would infer for a `@Lob byte[]` on MySQL:

```sql
CREATE TABLE rnpc_support_tickets (
    id          BIGINT       NOT NULL AUTO_INCREMENT,
    user_id     BIGINT       NOT NULL,
    topic       VARCHAR(32)  NOT NULL,
    message     TEXT         NOT NULL,
    status      VARCHAR(32)  NOT NULL,
    created_at  DATETIME(6)  NOT NULL,
    updated_at  DATETIME(6)  NULL,
    version     BIGINT       NULL,
    PRIMARY KEY (id),
    KEY idx_support_ticket_user (user_id),
    CONSTRAINT fk_support_ticket_user FOREIGN KEY (user_id) REFERENCES users (id)
) ENGINE=InnoDB;

CREATE TABLE rnpc_support_replies (
    id          BIGINT       NOT NULL AUTO_INCREMENT,
    ticket_id   BIGINT       NOT NULL,
    author_id   BIGINT       NOT NULL,
    message     TEXT         NOT NULL,
    created_at  DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_support_reply_ticket FOREIGN KEY (ticket_id) REFERENCES rnpc_support_tickets (id),
    CONSTRAINT fk_support_reply_author FOREIGN KEY (author_id) REFERENCES users (id)
) ENGINE=InnoDB;

CREATE TABLE rnpc_support_attachments (
    id            BIGINT       NOT NULL AUTO_INCREMENT,
    ticket_id     BIGINT       NOT NULL,
    filename      VARCHAR(255) NOT NULL,
    content_type  VARCHAR(255) NOT NULL,
    size          BIGINT       NOT NULL,
    data          LONGBLOB     NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_support_attachment_ticket FOREIGN KEY (ticket_id) REFERENCES rnpc_support_tickets (id)
) ENGINE=InnoDB;
```

`users.id` is `BIGINT AUTO_INCREMENT`, which is what all three foreign keys reference. With 10 MB
attachments going into a `LONGBLOB`, the practical ceiling is the server's `max_allowed_packet`
(16 MB on XAMPP's MariaDB 10.4), not the column type.

**`rnpc_laptop_parts`, redesigned** (the laptop redesign, batches 1-7 - see Laptop parts below). The
table predates the redesign: `laptop_part_id`, `brand`, `part_name`, `stocks`, `price`,
`description`, `created_at` and `image_file_name` are the original columns, and `ddl-auto` added the
other 45, all nullable. On a fresh database `ddl-auto` creates the whole table as below. This is
Hibernate 6.5's own DDL for the entity (MySQL and MariaDB dialects are identical), reordered by
group; `FLOAT(53)` is a `DOUBLE`, `BIT` a boolean:

```sql
CREATE TABLE rnpc_laptop_parts (
    laptop_part_id         INTEGER NOT NULL AUTO_INCREMENT,
    part_type              VARCHAR(32) NULL,
    part_condition         VARCHAR(32) NULL,
    brand                  VARCHAR(255) NULL,
    part_name              VARCHAR(255) NULL,
    compatible_models      VARCHAR(500) NULL,
    part_number            VARCHAR(64) NULL,
    warranty_days          INTEGER NULL,
    stocks                 INTEGER NOT NULL,
    price                  FLOAT(53) NOT NULL,
    description            TEXT NULL,
    created_at             DATETIME(6) NULL,
    image_file_name        VARCHAR(255) NULL,
    lcd_connector          VARCHAR(255) NULL,
    lcd_mounting           VARCHAR(255) NULL,
    lcd_panel_type         VARCHAR(255) NULL,
    lcd_refresh_rate_hz    INTEGER NULL,
    lcd_resolution         VARCHAR(255) NULL,
    lcd_size_inches        FLOAT(53) NULL,
    lcd_surface            VARCHAR(255) NULL,
    lcd_touch              BIT NULL,
    kb_backlit             BIT NULL,
    kb_color               VARCHAR(255) NULL,
    kb_layout              VARCHAR(255) NULL,
    kb_with_frame          BIT NULL,
    kb_with_palmrest       BIT NULL,
    battery_capacity_wh    FLOAT(53) NULL,
    battery_cells          INTEGER NULL,
    battery_chemistry      VARCHAR(255) NULL,
    battery_voltage        FLOAT(53) NULL,
    charger_connector_tip  VARCHAR(255) NULL,
    charger_current_a      FLOAT(53) NULL,
    charger_includes_cord  BIT NULL,
    charger_output_voltage FLOAT(53) NULL,
    charger_wattage        INTEGER NULL,
    ram_capacity_gb        INTEGER NULL,
    ram_speed_mts          INTEGER NULL,
    ram_type               VARCHAR(255) NULL,
    storage_capacity_gb    INTEGER NULL,
    storage_form_factor    VARCHAR(255) NULL,
    storage_interface      VARCHAR(255) NULL,
    storage_type           VARCHAR(255) NULL,
    casing_color           VARCHAR(255) NULL,
    casing_panel           VARCHAR(255) NULL,
    hinge_side             VARCHAR(255) NULL,
    dc_jack_tip_size       VARCHAR(255) NULL,
    dc_jack_type           VARCHAR(255) NULL,
    wifi_bluetooth_version VARCHAR(255) NULL,
    wifi_form_factor       VARCHAR(255) NULL,
    wifi_standard          VARCHAR(255) NULL,
    touchpad_color         VARCHAR(255) NULL,
    touchpad_connector     VARCHAR(255) NULL,
    touchpad_with_bracket  BIT NULL,
    PRIMARY KEY (laptop_part_id)
) ENGINE=InnoDB;
```

Two things about that table are deliberate:

- `part_type` and `part_condition` are `VARCHAR(32)`, set via `columnDefinition`, **not** a native
  MySQL `ENUM`. Hibernate 6 can generate `ENUM('LCD', ...)` for `@Enumerated(STRING)`, and
  `ddl-auto` cannot alter that when a `PartType` constant is added.
- The entity maps **every** redesign column nullable, `part_type` and `part_condition` included.
  `ddl-auto` adding a `NOT NULL` column to a populated table fills it with `''`, which an enum
  cannot load, so those two are made `NOT NULL` by hand instead (below).

**Applied by hand** - `ddl-auto` never drops or alters. The entity no longer maps `category` and
`storage_size` (the pre-redesign model, retired in batch 7) or the seven `fan_*` / `mb_*` columns
(the Fan / Heatsink and Motherboard types, removed in batch 5). Hibernate ignores unmapped columns,
so they are harmless until dropped. The `fan_*` / `mb_*` columns only exist on a database that ran a
batch 1-4 build (the local one); a database first deployed at batch 7 or later, like Railway, never
has them:

```sql
-- Only where they exist (local): the removed Fan / Heatsink and Motherboard types.
ALTER TABLE rnpc_laptop_parts
    DROP COLUMN fan_assembly,
    DROP COLUMN fan_connector_pins,
    DROP COLUMN fan_voltage,
    DROP COLUMN mb_onboard_cpu,
    DROP COLUMN mb_gpu,
    DROP COLUMN mb_onboard_ram,
    DROP COLUMN mb_tested_status;

-- Everywhere the table predates the redesign: the pre-redesign model.
ALTER TABLE rnpc_laptop_parts
    DROP COLUMN category,
    DROP COLUMN storage_size;

-- Must return 0 before the next statement.
SELECT COUNT(*) FROM rnpc_laptop_parts WHERE part_type IS NULL OR part_condition IS NULL;

ALTER TABLE rnpc_laptop_parts
    MODIFY COLUMN part_type      VARCHAR(32) NOT NULL,
    MODIFY COLUMN part_condition VARCHAR(32) NOT NULL;
```

Order matters: `category` / `storage_size` may only be dropped, and the `NOT NULL` applied, once
the running build is batch 7 or later. An older build still maps those two columns (dropping them
breaks every `/laptop` query), and its untyped `/laptop/create` form inserts a null `part_type`.
The `fan_*` / `mb_*` drops are safe on any batch 5+ build. On Railway, wait for the deployment to
show ACTIVE - see the working agreement.

**Applied (September 2026).** Both databases are done; the statements above are kept as the record
of what ran, not as work outstanding:

- **Local (XAMPP MariaDB):** dropped `fan_assembly`, `fan_connector_pins`, `fan_voltage`,
  `mb_onboard_cpu`, `mb_gpu`, `mb_onboard_ram`, `mb_tested_status`, `category` and `storage_size`;
  `part_type` and `part_condition` are `NOT NULL`.
- **Railway (MySQL):** dropped `category` and `storage_size`; `part_type` and `part_condition` are
  `NOT NULL`. The `fan_*` / `mb_*` columns never existed there - the entity stopped mapping them
  before the redesign's first deploy, so `ddl-auto` never created them.

**`rnpc_cellphone_parts`, redesigned** (the cellphone redesign, batches 1-6 - see Cellphone parts
below). The table predates the redesign: `cellphone_part_id`, `brand`, `part_name`, `category`,
`storage_size`, `stocks`, `price`, `description`, `created_at` and `image_file_name` are the original
columns, and `ddl-auto` added the rest, all nullable. `description` was created as Hibernate's
default `VARCHAR(255)`; the entity now says `TEXT` via `columnDefinition`, but `ddl-auto` will not
alter an existing column (see the optional `MODIFY` below). On a fresh database `ddl-auto` creates
the whole table as below (Hibernate 6.5's own DDL, reordered by group; `FLOAT(53)` is a `DOUBLE`,
`BIT` a boolean). `category` and `storage_size` are not in it because the entity no longer maps them:

```sql
CREATE TABLE rnpc_cellphone_parts (
    cellphone_part_id        BIGINT NOT NULL AUTO_INCREMENT,
    part_type                VARCHAR(32) NULL,
    part_condition           VARCHAR(32) NULL,
    brand                    VARCHAR(255) NULL,
    part_name                VARCHAR(255) NULL,
    compatible_models        VARCHAR(500) NULL,
    part_number              VARCHAR(64) NULL,
    warranty_days            INTEGER NULL,
    stocks                   INTEGER NOT NULL,
    price                    FLOAT(53) NOT NULL,
    description              TEXT NULL,
    created_at               DATETIME(6) NULL,
    image_file_name          VARCHAR(255) NULL,
    screen_panel_type        VARCHAR(255) NULL,
    screen_grade             VARCHAR(255) NULL,
    screen_size_inches       FLOAT(53) NULL,
    screen_with_frame        BIT NULL,
    screen_touch_included    BIT NULL,
    battery_capacity_mah     INTEGER NULL,
    battery_voltage          FLOAT(53) NULL,
    battery_chemistry        VARCHAR(255) NULL,
    port_connector           VARCHAR(255) NULL,
    port_on_flex             BIT NULL,
    port_with_mic            BIT NULL,
    cover_material           VARCHAR(255) NULL,
    cover_color              VARCHAR(255) NULL,
    cover_with_lens          BIT NULL,
    housing_color            VARCHAR(255) NULL,
    housing_with_buttons     BIT NULL,
    housing_with_back_glass  BIT NULL,
    flex_function            VARCHAR(255) NULL,
    camera_position          VARCHAR(255) NULL,
    camera_megapixels        FLOAT(53) NULL,
    camera_module            BIT NULL,
    fingerprint_position     VARCHAR(255) NULL,
    fingerprint_with_flex    BIT NULL,
    sensor_kind              VARCHAR(255) NULL,
    sensor_under_display     BIT NULL,
    PRIMARY KEY (cellphone_part_id)
) ENGINE=InnoDB;
```

The same two deliberate choices as the laptop table: `part_type` / `part_condition` are
`VARCHAR(32)` via `columnDefinition` rather than a native `ENUM`, and every redesign column is
nullable in the entity, so those two are made `NOT NULL` by hand.

**To apply by hand** (cellphone batch 6 - **not yet run on either database**). `ddl-auto` never drops
or alters, and Hibernate ignores unmapped columns, so `category` and `storage_size` are harmless
until dropped. Run these in order, and read the timing notes below the block first:

```sql
-- 1. Anywhere, any time (widening VARCHAR(255) -> TEXT is compatible with the old build too).
--    Check first: SHOW COLUMNS FROM rnpc_cellphone_parts LIKE 'description';  - skip if already text.
ALTER TABLE rnpc_cellphone_parts MODIFY COLUMN description TEXT NULL;

-- 2. Only once the running build is cellphone batch 6 or later: the pre-redesign model.
ALTER TABLE rnpc_cellphone_parts
    DROP COLUMN category,
    DROP COLUMN storage_size;

-- 3. Must return 0 before the next statement.
SELECT COUNT(*) FROM rnpc_cellphone_parts WHERE part_type IS NULL OR part_condition IS NULL;

-- 3a. Only if step 3 returned rows (expected on Railway if it holds pre-redesign parts): give them a
--     type and a condition. OTHER / NEW is the neutral choice; pick real values per row if you prefer.
UPDATE rnpc_cellphone_parts SET part_type = 'OTHER' WHERE part_type IS NULL;
UPDATE rnpc_cellphone_parts SET part_condition = 'NEW' WHERE part_condition IS NULL;

-- 4. Only once step 3 (or 3a) leaves nothing null.
ALTER TABLE rnpc_cellphone_parts
    MODIFY COLUMN part_type      VARCHAR(32) NOT NULL,
    MODIFY COLUMN part_condition VARCHAR(32) NOT NULL;
```

Timing. **Local (XAMPP MariaDB):** the columns already exist (the redesign's typed rows were created
there), so steps 1-4 all work - but only after IntelliJ has been stopped and restarted on the batch 6
code. The old build still maps `category` / `storage_size` (dropping them breaks every `/cellphone`
query) and its `/cellphone/create` form inserts a null `part_type`. **Railway (MySQL):** nothing is
safe *before the push* except step 1. The redesign's columns (`part_type`, `part_condition` and all
the spec columns) **do not exist there until the new build has started once**, because `ddl-auto`
adds them at startup - so step 3's `SELECT` and step 4 fail with "unknown column" if run early. Wait
for the deployment to show **ACTIVE**, then run 2, 3, (3a) and 4. Any pre-redesign row on Railway
will have a null `part_type` / `part_condition` at that point, which is what 3a is for.

**`rnpc_appointments.status`, widened for EXPIRED** (appointments batch, step 1). Hibernate 6 created
this column as a native `ENUM('CANCELLED','CONFIRMED','PENDING')` (Railway's saved startup log shows
it), and `ddl-auto` never alters one, so the new `EXPIRED` value cannot be written until it is a plain
string. The entity now says `VARCHAR(32)` via `columnDefinition`, like `part_type`, so a fresh database
gets the right type. `refund_status` needs nothing: `NOT_REFUNDABLE` is already in its enum.

- **Local (XAMPP MariaDB): applied.** The column is `varchar(32)`.
- **Railway (MySQL): not yet applied.** It still has the three-value `ENUM`. Run this when Railway is
  unpaused, and **before the build that switches the expiry job on** (appointments step 6) - without it the job's first
  `EXPIRED` write fails (the run rolls back and logs, and the app still starts). It is safe at any other
  time, before or after any build, because converting an `ENUM` to `VARCHAR` keeps every stored value:

```sql
-- Check first: SHOW COLUMNS FROM rnpc_appointments LIKE 'status';  - skip if the Type is already varchar.
ALTER TABLE rnpc_appointments MODIFY COLUMN status VARCHAR(32) NOT NULL;
```

**Client contact numbers** (customers batch 2 - **not yet run on either database**). New and edited
clients now store a Philippine mobile as `0917 234 5678` (eleven digits, grouped 4-3-4) and are
matched on digits alone (see Clients under Feature slices). Rows from before that hold whatever was
typed. No schema change - this only reformats data, and only after the new build is running:

- **Local:** after IntelliJ has been stopped and restarted on the new code.
- **Railway:** once the deployment shows **ACTIVE**. Running it earlier is harmful, not just
  pointless: the old build still matches contact numbers as exact strings, so once a stored
  `09172345678` becomes `0917 234 5678` it would stop matching what customers type and create
  duplicate clients.

Nothing in it touches `rnpc_clients` until step 3. Steps 1 and 2 only read. Temporary tables vanish
when the session ends; each is referenced once per query, which MySQL requires. It needs
`REGEXP_REPLACE` (MariaDB 10.0.5+, MySQL 8+ - both databases here qualify).

```sql
-- 1. Work out each client's digits-only match key (the same rule as PhoneNumbers.matchKey:
--    +63 becomes 0, a bare 639... mobile becomes 09..., a 10-digit 9... becomes 09...).
CREATE TEMPORARY TABLE tmp_client_keys AS
SELECT client_id,
       CASE
         WHEN REPLACE(contact_number, ' ', '') LIKE '+63%'
              THEN CONCAT('0', IF(SUBSTRING(digits, 3, 1) = '0', SUBSTRING(digits, 4), SUBSTRING(digits, 3)))
         WHEN digits REGEXP '^639[0-9]{9}$' THEN CONCAT('0', SUBSTRING(digits, 3))
         WHEN digits REGEXP '^9[0-9]{9}$'   THEN CONCAT('0', digits)
         ELSE digits
       END AS key_digits
FROM (SELECT client_id, contact_number,
             REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(contact_number, ' ', ''), '-', ''), '(', ''), ')', ''), '+', '') AS digits
      FROM rnpc_clients
      WHERE contact_number IS NOT NULL AND contact_number REGEXP '[0-9]') d;

CREATE TEMPORARY TABLE tmp_dup_keys AS
SELECT key_digits FROM tmp_client_keys GROUP BY key_digits HAVING COUNT(*) > 1;

-- 2. LOOK BEFORE YOU UPDATE: clients whose numbers are the same phone once normalised.
--    Read-only. Zero rows means there is nothing to merge - go to step 3.
SELECT k.key_digits, c.client_id, c.full_name, c.contact_number, c.email, c.created_at, c.user_id,
       (SELECT COUNT(*) FROM rnpc_repair_records r WHERE r.client_id = c.client_id) AS repairs,
       (SELECT COUNT(*) FROM rnpc_orders o WHERE o.client_id = c.client_id)         AS orders,
       (SELECT COUNT(*) FROM rnpc_appointments a WHERE a.client_id = c.client_id)   AS appointments
FROM tmp_client_keys k
JOIN tmp_dup_keys d  ON d.key_digits = k.key_digits
JOIN rnpc_clients c  ON c.client_id = k.client_id
ORDER BY k.key_digits, c.client_id;

-- 3. Reformat every client that is NOT in a clash. An eleven-digit mobile becomes 0917 234 5678;
--    anything else keeps what was typed with runs of spaces collapsed.
UPDATE rnpc_clients c
JOIN tmp_client_keys k     ON k.client_id = c.client_id
LEFT JOIN tmp_dup_keys d   ON d.key_digits = k.key_digits
SET c.contact_number = CASE
      WHEN k.key_digits REGEXP '^09[0-9]{9}$'
        THEN CONCAT(LEFT(k.key_digits, 4), ' ', SUBSTRING(k.key_digits, 5, 3), ' ', SUBSTRING(k.key_digits, 8, 4))
      ELSE TRIM(REGEXP_REPLACE(c.contact_number, '[[:space:]]+', ' '))
    END
WHERE d.key_digits IS NULL;

DROP TEMPORARY TABLE tmp_client_keys;
DROP TEMPORARY TABLE tmp_dup_keys;
```

**If step 2 returns rows, this is what it means.** It changes nothing. Each group of rows is two or
more clients that the app now treats as one phone. Step 3 deliberately skips them (they stay in
their old spelling), so a clash never blocks the other clients, but until you merge them:

- walk-in tickets, admin and signed-out bookings attach to the **lowest unlinked `client_id`** in
  the group (the app used to throw on this); signed-in bookings follow the rules under Clients,
  and
- the client form saves either of them, with a notice naming the other.

Two records sharing a number is now normal (see Clients under Feature slices), so merge only pairs
that really are one person entered twice.

Merge by hand, one group at a time: pick the client to keep, repoint the history, then delete the
other. **Do not delete the extra client from the Customers page first** - removing a customer
deletes its unfinished repairs, unpaid orders and appointments (and archives, rather than deletes, a
client that has sales; see Removing a customer). After merging, re-run steps 1-3.

```sql
-- keep = the client to keep, drop = the duplicate (values from step 2).
UPDATE rnpc_repair_records SET client_id = :keep WHERE client_id = :drop;
UPDATE rnpc_orders         SET client_id = :keep WHERE client_id = :drop;
UPDATE rnpc_appointments   SET client_id = :keep WHERE client_id = :drop;
-- If only the duplicate is linked to a sign-in account (user_id not null), carry it over:
UPDATE rnpc_clients k JOIN rnpc_clients x ON x.client_id = :drop
   SET k.user_id = x.user_id WHERE k.client_id = :keep AND k.user_id IS NULL;
DELETE FROM rnpc_clients WHERE client_id = :drop;
```

`users.contact_number` (the profile page) is not matched against clients, so it is not part of this;
it is reformatted whenever the user next saves their profile.

## Sign-in and authorization

Google-only OAuth2/OIDC. There is no username/password login, no local sign-up, and no passwords
stored (`users.password` remains in the schema but is unused).

⚠️ **`users.email` is Google's and is never edited.** Sign-in finds the account by it, so a changed
address locks the owner out (the next sign-in tries to create a second account under their
`username` and the database refuses it) and hands the account, admin role included, to whoever owns
the new address; a changed shop-admin address also stops the app booting, because
`ensureAdminEmail` does the same thing. The profile page shows it read-only from the `accountEmail`
model attribute, and `ProfileDto` has no email field, so a submitted one has nowhere to bind.
Everything else identifies an account by `username`. Test: `ProfileEmailReadOnlyTest`.

- **Where a sign-in lands** is `security/SignInSuccessHandler`: `/` for everyone (where
  `DashboardController` sends an admin on to `/admin/dashboard`), except a sign-in started from the PC
  builder's popup, which returns to `/build`, admin or customer. The popup's button goes to
  `GET /build/sign-in`, which notes it in the session (read once, good for ten minutes). Saved
  requests are ignored and the destination is always one of those two fixed addresses. Test:
  `SignInLandingTest`, a whole code flow through the real `SecurityConfig`.
- `CustomOidcUserService` is the class that actually runs, because Google's registration requests
  the `openid` scope. It rejects a missing or unverified email, auto-creates a CUSTOMER `User` on
  first sign-in (username = email, full name from the Google profile, `googleId` = subject),
  backfills `googleId` on pre-seeded accounts, and sets `nameAttributeKey` to `"email"` so
  `authentication.getName()` is the email everywhere.
- `CustomOAuth2UserService` is the same logic for a plain (non-OIDC) provider. Nothing triggers it
  today; it's there for a future provider.
- `DataInitializer` pre-registers `rnpcandcellphonerepairshop@gmail.com` as ADMIN via
  `UserService.ensureAdminEmail`, so that email gets ADMIN on its first Google sign-in instead of
  defaulting to CUSTOMER. It also seeds the eight PC-component catalogs.

**Authorization is hand-rolled in application code, with three exceptions in the filter chain**
(the parts routes, the customer and ticket routes, then the repair write routes - all below).
`SecurityConfig` still ends in `anyRequest().permitAll()`. Every controller re-implements its own `isSignedIn`/`isAdmin` pair
checking for `ROLE_ADMIN`, and `GlobalNavAttributes` (a `@ControllerAdvice`) exposes
`navAuthenticated`/`navIsAdmin`/`hasProfilePhoto` to every template. **This is the single most important thing to
know before touching any page: adding a new controller does NOT make it protected.** There's no
`thymeleaf-extras-springsecurity6` dependency, so `sec:authorize` is not available in templates -
use `${navIsAdmin}`.

### The parts routes are the filter-chain exception

The eleven parts controllers had no admin check of their own, which left every route on them open
to anonymous users, `POST /cpu/create`, `PUT /cpu/update/{id}` and
`DELETE /cpu/delete/{id}` included. They are now denied in the filter chain instead, via
`ADMIN_ONLY_PARTS_PATHS` in `SecurityConfig`:

```
/computer, /computer/**, /cpu/**, /motherboard/**, /gpu/**, /ram/**, /storage/**,
/psu/**, /case/**, /cooler/**, /laptop/**, /cellphone/**        -> hasRole("ADMIN")
```

That rule is ordered **before** the catch-all `permitAll` - Spring matches in order, so moving it
after would silently disable it. `hasRole("ADMIN")` matches the `ROLE_ADMIN` authority
`CustomOidcUserService` already grants; Spring adds the `ROLE_` prefix itself. Enforcing here
rather than per method covers every HTTP verb and every handler added to those controllers later,
without depending on roughly seventy individual guards.

These controllers still have **no** `isAdmin` method of their own - the filter chain is the only
thing protecting them, so don't remove or narrow that rule on the assumption a controller check
exists behind it.

### The customer and walk-in ticket routes are the second exception

`ClientController` (`/client`) and `TicketController`'s create and slip routes had no admin check
either, so anyone - signed in or not - could list every client's name, contact number, email and
address, create or delete clients, create tickets, and open any job-order slip by guessing an id.
They are denied in the filter chain the same way, via `ADMIN_ONLY_CUSTOMER_PATHS`, ordered right
after the parts rule and before the catch-all `permitAll`:

```
/client, /client/**, /ticket/create,
/ticket/{id:[0-9]+}, /ticket/{id:[0-9]+}/modal, /ticket/{id:[0-9]+}/pdf,
/appointment/calendar                                                    -> hasRole("ADMIN")
```

Blocked requests behave exactly as for the parts routes below: anonymous -> `/login`, signed-in
non-admin -> `/`, and scripted requests (`X-Requested-With: XMLHttpRequest`) get `401` / `403`.

⚠️ **`/ticket/view` is deliberately left open in the filter chain.** It used to be the customer's own
Repair History, scoped per user by `TicketController.showTicketView`; since repairs batch A1 it is the
admin ticket list, and the controller itself redirects anyone who is not an admin to `/repair`. That
is why the slip routes are matched on a numeric id: a bare `/ticket/{id}` would also match
`/ticket/view` and lock out whoever the controller would have redirected. No customer-facing page uses the slip or its modal (the
notification dropdown's repair links go to `/repair/{id}/modal`, not `/ticket/...`).

As with the parts controllers, `ClientController` and `TicketController` still have **no** `isAdmin`
check of their own for these routes - the filter chain is the only thing protecting them. Add new
admin-only client or ticket routes to `ADMIN_ONLY_CUSTOMER_PATHS`.

`/appointment/calendar` is in the same list because it names every customer with their appointment
time, and anyone could open it. Only that exact path: the rest of `/appointment` is used by customers
and stays open. `AppointmentController.showCalendar` has no check of its own.

Tested by `AdminOnlyCustomerRoutesSecurityTest`, which runs the real `SecurityConfig` in a minimal
web context (stub controllers, mocked user services, no Spring Boot app and no database) for a list,
create, delete and slip route as anonymous, non-admin and admin, plus the scripted carve-out and the
`/ticket/view` control.

### The repair write routes are the third exception

`RepairRecordController`'s write routes had only a controller-level `isAdmin` check (a non-admin was
silently redirected). They are now also denied in the filter chain, via `ADMIN_ONLY_REPAIR_PATHS`,
ordered after the customer rule and before the catch-all `permitAll`:

```
/repair/create, /repair/edit/**, /repair/update/**,
/repair/removePhoto/**, /repair/delete/**                       -> hasRole("ADMIN")
```

⚠️ **This is a list of specific paths, not `/repair/**`**, because customers use the rest of that
tree: `GET /repair` is their own Repair History and `GET /repair/{id}/modal` is the detail they open
from it (`RepairRecordController` scopes both per user - a non-owner of the modal is redirected).
Both stay `permitAll` in the chain, as does `/ticket/view`. `/ticket/{id}/modal`, the other
repair-adjacent route, was already covered by the numeric slip rule in `ADMIN_ONLY_CUSTOMER_PATHS`.
The controller keeps its `isAdmin` checks as a second layer. A new admin-only repair route must be
added to `ADMIN_ONLY_REPAIR_PATHS`. Tested by `AdminOnlyRepairRoutesSecurityTest`, built the same way
as `AdminOnlyCustomerRoutesSecurityTest`.

**The rest of this section applies to all three rules.**

**Where a blocked request goes.** `exceptionHandling` supplies both halves, and the two cases are
genuinely different:

- **Anonymous** (an `AuthenticationException`) -> the authentication entry point redirects to
  `/login`.
- **Signed in but not an admin** (an `AccessDeniedException`) -> the access denied handler
  redirects to `/`.

Without those handlers both cases render Spring's default 403 page.

**Scripted-request carve-out.** Both handlers consult one shared `wantsMachineResponse(request)`
predicate; when it returns true they send `401`/`403` instead of redirecting, so a `fetch` never
receives an HTML sign-in page it would render into the DOM or follow and report as success. It is
one predicate rather than a `DelegatingAuthenticationEntryPoint` because there is no delegating
equivalent for the denied side, and the two paths must not disagree about what counts as scripted.

It returns true for either:

- `X-Requested-With: XMLHttpRequest`, or
- an `Accept` header that mentions `application/json` **and** does not mention `text/html` (a
  browser navigation sends `text/html`, so it never matches).

⚠️ **A bare `fetch(url)` gets neither** - its default `Accept` is `*/*` and `X-Requested-With` is
an explicit opt-in. A fetch that wants a status code back has to ask:

```js
fetch(url, { method: 'DELETE', headers: { 'X-Requested-With': 'XMLHttpRequest' } })
```

The `removePhoto` handler in all ten `*EditParts.html` templates does exactly this and checks
`res.ok`. Before that it sent no header, so an expired session returned a 302 that `fetch` followed
into a 200 plus login-page HTML, and the handler called `window.location.reload()` as though the
delete had succeeded.

⚠️ **Every `removePhoto` controller method must return a 303 See Other, never a bare `"redirect:"`
string, via `util.Redirects.seeOther(...)`.** A plain `"redirect:/xxx/edit/{id}"` view name renders
as a 302 - `RedirectView` calls `HttpServletResponse.sendRedirect()`, which hard-codes 302 regardless
of the original request method. Browsers preserve the original HTTP method when they follow a
301/302, *except* for POST, which they convert to GET. `removePhoto` is called by `fetch` with a
real `DELETE` (see the script above), not a form submission, so a 302 there gets re-sent by the
browser as `DELETE /xxx/edit/{id}` - a route that only has a `GET` mapping - which 405s even though
the photo was already removed. `fetch`'s `res.ok` reflects that 405, not the successful delete, so
`remove-photo-script` shows "The photo could not be removed" on a call that actually succeeded. A
303 does not have this problem: browsers always follow it as `GET`, for every original method. This
was found via `ClientController.removePhoto` (the alert fired every time despite the photo being
removed) and traced with a throwaway probe server + the browser pane's real `fetch()`, confirming
the exact method-preserved-on-302 / converted-on-303 behaviour before the fix, since it depends on
browser behaviour rather than the HTTP spec text alone. It affects all twelve `removePhoto` handlers
identically (the ten parts controllers, `ClientController`, and `RepairRecordController` - the last
one used to be masked by `repairEdit.html`'s own pre-conversion script, which never checked
`res.ok`; that script is gone and the form now uses the shared one). `CpuPartsControllerTest` and
`ClientControllerTest.removePhotoRedirectsWithSeeOther` guard this; every future `removePhoto` needs
the same `Redirects.seeOther(...)` return, not a copy-pasted `"redirect:"` string. Nothing else
needs this - `create`/`update`/the form-submitted `delete` all arrive as POST (a real POST, or PUT
via the hidden `_method` field, which is still a wire-level POST), and POST already converts to GET
on a 302.

**These handlers only see Spring Security's own exceptions.** `SupportController` throws
`ResponseStatusException(UNAUTHORIZED / FORBIDDEN)` from inside the controller. That is a Spring
**MVC** exception, resolved by `DispatcherServlet`, and it never reaches `ExceptionTranslationFilter`
- so those routes still return bare 401/403 and are unaffected by the redirects above.

## Architecture

Standard layered Spring MVC, server-rendered throughout:

```
Controller (@Controller) → Service (business logic + file I/O) → Repository (Spring Data JPA) → Entity
                         ↘ DTO (validation + form binding) ↗
```

### Parts inventory - per-category slices

`CpuPartsController` (`/cpu`), `GpuPartsController` (`/gpu`), `MotherboardPartsController`
(`/motherboard`), `RamPartsController` (`/ram`), `StoragePartsController` (`/storage`),
`PsuPartsController` (`/psu`), `CasePartsController` (`/case`), `CoolerPartsController` (`/cooler`),
`CellphonePartsController` (`/cellphone`), and `LaptopPartsController` (`/laptop`).

**Laptop and Cellphone are no longer near-identical slices.** Since their redesigns each is one
controller over many part types (twelve and ten), with per-type forms and validation groups - see
Laptop parts and Cellphone parts below. Everything else in this section describes the other eight.

Each has the identical route set: `GET /` (a redirect to plain `/computer`, which opens on the full
list; the eight separate list pages were removed), `GET /create` + `POST /create`,
`GET /edit/{id}` + `PUT /update/{id}`, `DELETE /delete/{id}`, and most also
`DELETE /removePhoto/{id}`. PUT/DELETE from HTML forms work via
`spring.mvc.hiddenmethod.filter.enabled=true` plus the `HiddenHttpMethodFilter` bean in `WebConfig`
(forms POST with a hidden `_method` field).

**When adding a parts category, copy the controller/service/dto/entity/repository quintet rather
than generalizing it** - the codebase intentionally duplicates this pattern per category instead of
sharing a generic CRUD layer.

⚠️ **A new category also needs its path added to `ADMIN_ONLY_PARTS_PATHS` in `SecurityConfig`.**
These controllers carry no admin check of their own, so a new one is world-writable until that
entry exists - see the filter-chain exception under Sign-in and authorization. It also needs a query
in `PublicImages.PART_QUERIES`, or its photos will not load (see Who may load an uploaded file).

DTOs carry the Bean Validation (`@NotEmpty`, `@Pattern` allow-lists for dropdowns, `@Min`, `@Size`)
plus a `MultipartFile imageFile`. Controllers validate with `@Valid` + `BindingResult` (Laptop and
Cellphone use a `SmartValidator` instead). The photo is optional everywhere.

`PartsController` is separate and owns just `GET /computer`, a read-only combined view of all eight
PC-component catalogs. There is no `ComputerPartsController` and no `Computers` entity.

### The parts inventory page (`/computer`)

`products/allParts.html` is converted to `fragments/layout-app.html` (sidebar keyed
`active='pc-parts'`), matching `gpt/admin/computer.png`. Styling is in `static/css/parts.css`.

`PartsController.showPartsList` supplies, beyond the existing `parts` and `categories`:
`currentUsername`, `currentRole`, `unreadNotifications` and `recentNotifications` for the shared
topbar, plus `lowStockLimit`, which **reuses `AdminDashboardService.LOW_STOCK_LIMIT`** rather than
restating "5 or fewer" - keep it that way so the page and the admin dashboard can't disagree. The
route is admin-only via the filter chain, so the controller populates the admin inbox
unconditionally and carries no `isAdmin` check of its own.

**The page is still entirely client-side.** The whole catalog is inlined into the page as
`ALL_PARTS` and filtered, sorted and paginated in the browser; the conversion added **no new query
and no new repository call**. Every count on the page is derived from `ALL_PARTS` rather than
passed in, so the stat cards and chip counts cannot drift from the rows actually rendered.

What the page offers:

- **Stock-filter cards** - All parts / Low stock / Out of stock, which double as the stock filter.
  They are `<button aria-pressed>` with a Showing/Show label, written as bespoke markup because
  `stat-card.html` renders only a static card or a link, neither of which can toggle.
- **Category chips with counts**, which recount whenever the stock filter changes, so a chip never
  offers a category with nothing behind it.
- **Attribute filter** - one select beside the chips, shown only once a category is picked. It
  replaced an 8-section accordion, but **the facet logic is unchanged and lives in the template's
  own script**: `CATEGORY_FIELD_MAP` (the one facet per category), `coolerSupportedSockets` (parses
  a compound string like `"LGA1851/1700/1200, AM5/AM4"` into individual sockets against
  `CANONICAL_SOCKETS`), `caseTowerClassLabel`, `storageCategoryLabel`, and
  `ATTRIBUTE_VALUE_EXCLUSIONS` (Intel is excluded from the GPU brand list). Options come from the
  chosen category under the current stock filter, and a selection invalidated by a category or
  stock change resets rather than sticking.
- **Search** on brand or model, **sort** by Category, Name, Price (both directions) or Stock, and
  **pagination at 25 rows per page** with a condensed pager (first, last and a window around the
  current page) - 609 parts is 25 pages, and rendering them all wraps the footer.
- **Empty state** with a Clear filters button resetting category, stock, search and facet.

`?category=` is honoured on load, which is how the create and edit pages' Cancel buttons return to
a filtered view (`@{/computer(category='CPU Cooler')}`). Don't break it.

#### The view modal

Matches `gpt/admin/View part - centred modal@1x.png`. One shared modal populated on click, since
the rows are rendered by JS; it reads the part from `ALL_PARTS` and fetches nothing.

- **Key specs** are three tinted tiles chosen per category via `KEY_SPECS_BY_CATEGORY`. CPU pairs
  cores and threads into one synthetic tile. A designated key that is missing or empty is replaced
  by the next available field rather than rendering an empty tile; `Brand` and `Model` are excluded
  from that fallback because they are already the modal's title and subtitle.
- **Unit suffixes are display-only** - no entity or stored value changes. Most field keys already
  declare their unit (`Base Clock(Ghz)`, `Max GPU Length(mm)`, `Seq. Read(MB/s)`, `Speed(MT/s)`),
  so the unit is taken from the key, the parenthetical is stripped off the label, and `Ghz` is
  normalised to `GHz`. Only three bare-number keys need `EXPLICIT_UNITS`: PSU `Wattage` and GPU
  `Recommended PSU` take `W`, PSU `Warranty` takes `years`.
  ⚠️ **`Warranty` means two different things.** `PsuParts.warrantyYears` is an `int` and renders
  "3 years", but `StorageParts.warranty` is a **String already reading "5 years"** - it is
  deliberately absent from `EXPLICIT_UNITS`, and `withUnit` only appends to a value that is
  actually numeric. That double guard is what stops "5 years years" and "16GB GB".
- Empty and null values render as **"Not set"** in muted grey, not a blank cell.
- `Notes` and `Notable Features` render as a **paragraph block**, not a grid cell - they're prose.
- The photo area shows the image, or a labelled placeholder tile carrying the category.
- The footer's **Edit part** links to the existing `/{cat}/edit/{id}`, and **Delete** reuses the
  shared confirmation modal (which posts `_method=delete`, replacing the old inline `confirm()`).
  ⚠️ That handoff hides the view modal and opens the confirmation on its `hidden.bs.modal` event
  **deferred by a `setTimeout(..., 0)`**. Without the deferral Bootstrap's own hidden-cleanup runs
  last and strips `.modal-open` from `<body>`, leaving the page behind scrollable while the
  confirmation is open.

### Laptop parts (`/laptop`)

One table (`rnpc_laptop_parts`), one entity (`LaptopParts`), one DTO, one controller - over twelve
part types. The redesign replaced a single untyped form whose "part name" was really a type
(`LCD|Keyboard|Trackpad|Ram|SSD|M.2`) and whose "category" was a laptop type (Notebook, Gaming
Laptop, ...). Both old fields, their templates (`laptopCreateParts.html`, `laptopEditParts.html`)
and `GET/POST /laptop/create` are gone.

**`LaptopParts.PartType`** - label, URL slug and a Bean Validation group per constant, in this order
(also the order of the Add dropdowns, the chips and the Type sort):

| Type (slug) | Spec fields - **bold** = required | Compatible models |
|---|---|---|
| LCD / Screen (`lcd`) | **size** (11.6-17.3 in), **resolution**, **panel type**, **connector** (30-pin eDP, 40-pin eDP, 40-pin LVDS), refresh rate, surface, touch, mounting | required |
| Keyboard (`keyboard`) | **layout** (US, UK), backlit, color, with palmrest, with frame | required |
| Battery (`battery`) | **capacity Wh**, **voltage V**, cells, chemistry | required |
| Charger (`charger`) | **wattage**, **output voltage**, current, **connector tip**, includes cord | optional |
| RAM (`ram`) | **type**, **capacity GB**, speed MT/s | optional |
| Storage (`storage`) | **type**, **capacity GB** (1000 = 1TB), **form factor**, interface | optional |
| Casing (`casing`) | **panel** (A cover (lid), B bezel, C palmrest, D bottom), color | required |
| Hinges (`hinges`) | **side** (Left, Right, Pair) | required |
| DC Jack / Port (`dc-jack`) | **type**, tip size | required |
| Wi-Fi Card (`wifi-card`) | **standard**, **form factor**, Bluetooth version | optional |
| Touchpad (`touchpad`) | connector (text), with bracket, color | required |
| Other (`other`) | none - its forms have no specs section | optional |

There is no Fan / Heatsink or Motherboard type: the shop does not stock them - board work is a
repair service - and both were removed in batch 5. Their columns are listed for dropping under
"Database changes not in migrations".

**Common fields**, on every type: brand (dropdown; `LaptopPartsDto.BRAND_PATTERN` is the one source
for both the allow-list and the options), part name (free text, e.g. "Inspiron 15 3000 battery"),
compatible models, part number (optional; battery codes go here), **condition**
(`LaptopParts.PartCondition`: New, OEM pull, Refurbished - column `part_condition`, because
`CONDITION` is reserved in MySQL), warranty days (optional), notes, stock (`@Min(0)`), price and an
optional photo. Notes is the entity's `notes` field, mapped onto the pre-existing `description`
column (`ddl-auto` cannot rename), and bound on the forms as the DTO's `description`.

**Routes.** `GET/POST /laptop/{slug}/create` resolves the type with `PartType.fromSlug`; an unknown
slug is a 404. The type comes **only** from the path: the DTO has no `partType` field, so a posted
one is ignored. `GET /laptop/edit/{id}` and `PUT /laptop/update/{id}` keep their id-only URLs and
dispatch on the **stored** type, so an edit can never change it. `FORM_TEMPLATES` in the controller
maps each type to its template prefix: `products/laptop/<prefix>Create.html` / `<prefix>Edit.html`,
24 templates, all on `fragments/parts-form.html`. They are deliberately identical in shape (Part
details, "<Type> specs", Stock and price, Notes, Photo) - when changing one, change them all.

**Validation** runs through an injected `SmartValidator`, not `@Valid`, because the group depends on
the type: `validate(dto, result, Default.class, type.getGroup())`. `Default` holds the shared rules
(brand, lengths, stock, price); every type group in `PartType.Groups` extends `Typed`, which makes
condition required. String dropdowns have exact `@Pattern` allow-lists that mirror the templates'
options (with an empty alternative for optional ones); numeric dropdowns are `@Positive` instead.
Sanity ranges, both ends inclusive: battery capacity 10-150 Wh, battery voltage 3-20 V, charger
output voltage 5-48 V, charger current 0.5-10 A.

**Service.** `LaptopPartsService` stores blank text as null and, before every save, nulls each spec
field that belongs to another type - a tampered or stale form can never leave another type's specs
on a part.

**`LaptopPartView`** builds everything the list page and View modal show, in Java: the type label
and tile code, the Key spec line (e.g. `15.6" FHD IPS, 30-pin eDP`, `42 Wh, 11.4 V`,
`DDR4, 8GB, 3200 MT/s`; blank parts skipped, "Not set" when empty), the spec rows with units and
Yes/No, and three key-spec tiles. Tiles are the type's first three spec rows unless `TILE_ROWS` picks
others (LCD: Size, Resolution, Connector; Charger: Wattage, Output voltage, Connector tip; Keyboard:
Layout, Backlit, With palmrest). Types with fewer than three specs are padded with Condition,
Warranty, Part number. A spec shown as a tile is not repeated in the "<Type> specs" list, and the
modal hides that list when it ends up empty.

**List page** (`products/laptopParts.html`, styled from `parts.css`) works like `/computer`: the
controller serializes `LaptopPartView` rows into `ALL_PARTS` and the page filters, sorts and pages
them client-side. Stock cards (`LOW_STOCK_LIMIT` reused), one chip per type in enum order with its
count (shown at 0, recounted by the stock filter), search over brand, part name, part number and
compatible models, the same sort options as `/computer`, 25 rows a page, a Clear filters empty
state, and an Add dropdown in both the header and the no-parts empty state.

**A null `part_type` should not exist** - the untyped form is gone and the column is `NOT NULL`
once the hand-run SQL is applied. If one appears anyway it is treated as Other everywhere
(`LaptopPartView.typeOf`, `LaptopPartsController.storedType`): listed and viewed as Other, edited
with the Other form, and saved back as `OTHER`. Nothing throws.

Tests (context-free, run by name): `LaptopPartsDtoValidationTest`, `LaptopPartViewTest`,
`LaptopPartsServiceTest`.

### Cellphone parts (`/cellphone`)

One table (`rnpc_cellphone_parts`), one entity (`CellphoneParts`), one DTO, one controller - over ten
part types, built batch-for-batch on the laptop redesign and deliberately **not** sharing code with
it (`CellphonePartView` duplicates `LaptopPartView`, and so on). The redesign replaced a single
untyped form whose "part name" was a fixed list (`Super AMOLED Display|Li-Ion Battery|...`) and
whose "category" and "storage size" described the same thing twice. Those two fields, the old
templates (`cellphoneCreateParts.html`, `cellphoneEditParts.html`) and `GET/POST /cellphone/create`
are gone.

**`CellphoneParts.PartType`** - label, URL slug and a Bean Validation group per constant, in this
order (also the order of the Add dropdown, the chips and the Type sort). Bold = required:

| Type (slug) | Spec fields | Compatible models |
|---|---|---|
| LCD / Screen (`lcd`) | **panel type** (OLED, AMOLED, Super AMOLED, LCD IPS, TFT), **grade** (Original, Service pack, Aftermarket incell, Aftermarket OLED), size (3-8 in), with frame, touch included | required |
| Battery (`battery`) | **capacity mAh** (500-10000), voltage V (3-5), chemistry (Li-ion, Li-polymer) | required |
| Charging board (`charging-board`) | **connector** (USB-C, Lightning, Micro-USB), on flex cable, with microphone | required |
| Back glass (`back-glass`) | **material** (Glass, Plastic, Glass with frame), color (Black, White, Blue, Green, Gold, Silver, Purple), with camera lens | required |
| Housing / frame (`housing`) | color (same list as Back glass), with buttons, with back glass | required |
| Flex cable (`flex-cable`) | **function** (Power/volume, Home button, Proximity, Antenna, Main board, Loudspeaker) | required |
| Camera (`camera`) | **position** (Rear main, Rear ultrawide, Rear telephoto, Front), resolution MP (0.3-200), full module | required |
| Fingerprint (`fingerprint`) | **position** (Rear-mounted, Side / power button, Under display optical, Under display ultrasonic), with flex cable | required |
| Sensor (`sensor`) | **kind** (Proximity, Face ID dot projector, Gyroscope, Ambient light), under display | required |
| Other (`other`) | none - its forms have no specs section | optional |

⚠️ **SCREEN's slug is `lcd`, not `screen`.** It was copied from the laptop enum in batch 1, so the
routes are `/cellphone/lcd/create` and the chip key / `?type=` value is `lcd`, while the template
prefix in `FORM_TEMPLATES` is `screen` (`screenCreate.html`). The Add dropdown builds its links from
`t.slug`, so it is always right; hand-written URLs and tests have to use `lcd`. The dropdown label
is likewise "LCD / Screen".

**Common fields**, on every type: brand (dropdown of Samsung, Apple, Xiaomi, Oppo, Vivo, OnePlus,
Realme; `CellphonePartsDto.BRAND_PATTERN` is the one source for both the allow-list and the
options), part name (free text, e.g. "Galaxy A12 battery"), compatible models, part number
(optional), **condition** (the shared `PartCondition` enum: New, OEM pull, Refurbished - column
`part_condition`, because `CONDITION` is reserved in MySQL), warranty days (optional), notes, stock
(`@Min(0)`), price and an optional photo. Notes is the entity's `notes` field, mapped onto the
pre-existing `description` column and bound on the forms as the DTO's `description`.

**Routes.** `GET/POST /cellphone/{slug}/create` resolves the type with `PartType.fromSlug`; an
unknown slug is a 404. The type comes **only** from the path: the DTO has no `partType` field, so a
posted one is ignored. `GET /cellphone/edit/{id}` and `PUT /cellphone/update/{id}` keep their id-only
URLs and dispatch on the **stored** type, so an edit can never change it. `FORM_TEMPLATES` in the
controller maps each type to its template prefix: `products/cellphone/<prefix>Create.html` /
`<prefix>Edit.html` (`screen`, `battery`, `chargingBoard`, `backGlass`, `housing`, `flexCable`,
`camera`, `fingerprint`, `sensor`, `other`), 20 templates, all on `fragments/parts-form.html`. They
are deliberately identical in shape (Part details, "<Type> specs", Stock and price, Notes, Photo;
Other has no specs section) - when changing one, change them all. The photo is optional on every
form. Delete and remove-photo keep their id-only routes.

**Validation** runs through an injected `SmartValidator`, not `@Valid`, because the group depends on
the type: `validate(dto, result, Default.class, type.getGroup())`. `Default` holds the shared rules
(brand, lengths, stock, price); every type group in `PartType.Groups` extends `Typed`, which makes
condition required. `compatibleModels` is `@NotEmpty` for every group except Other. String
dropdowns have exact `@Pattern` allow-lists that mirror the templates' options (with an empty
alternative for optional ones). Sanity ranges, both ends inclusive: screen size 3-8 in, battery
capacity 500-10000 mAh, battery voltage 3-5 V, camera resolution 0.3-200 MP - plausibility guards
against a slipped decimal or a wrong-form value, not sold options.

**Service.** `CellphonePartsService` stores blank text as null and, before every save, nulls each
spec field that belongs to another type - a tampered or stale form can never leave another type's
specs on a part. Other has no fields of its own, so it needs no block: the per-type `!=` clauses
already clear everything for it.

**`CellphonePartView`** builds everything the list page and View modal show, in Java: the type label
and tile code (`SCR`, `BAT`, `CHG`, `BAK`, `HSG`, `FLX`, `CAM`, `FGR`, `SNS`, `OTH`), the Key spec
line, the spec rows with units and Yes/No, and three key-spec tiles. Unlike the laptop view there is
no `TILE_ROWS` override: tiles are always the type's first three spec rows, and a type with fewer
than three is padded with Condition, Warranty, Part number. A spec shown as a tile is not repeated
in the "<Type> specs" list, and the modal hides that list when it ends up empty.

| Type | Key spec (blank parts skipped) | Tiles |
|---|---|---|
| Screen | `AMOLED 6.1", Service pack` | Panel type, Size, Grade (the list keeps With frame, Touch included) |
| Battery | `4000 mAh, 3.85 V` | Capacity, Voltage, Chemistry |
| Charging board | `USB-C, on flex` | Connector, On flex, With microphone |
| Back glass | `Glass, Black` | Material, Color, With camera lens |
| Housing / frame | `Black, with buttons` | Color, With buttons, With back glass |
| Flex cable | `Power/volume` | Function, Condition, Warranty |
| Camera | `Rear main, 50 MP` | Position, Resolution, Full module |
| Fingerprint | `Under display optical` | Position, With flex cable, Condition |
| Sensor | `Proximity, under display` | Kind, Under display, Condition |
| Other | (empty, shown as "Not set") | Condition, Warranty, Part number |

**List page** (`products/cellphoneParts.html`, styled from `parts.css`) works like `/laptop`: the
controller serializes `CellphonePartView` rows into `ALL_PARTS` and the page filters, sorts and
pages them client-side. Stock cards (`LOW_STOCK_LIMIT` reused), one chip per type in enum order with
its count (shown at 0, recounted by the stock filter), search over brand, part name, part number
and compatible models, the same sort options as `/computer`, 25 rows a page, a Clear filters empty
state, and an Add dropdown in both the header and the no-parts empty state. `?type=<slug>` is
honoured on load (an unknown one falls back to All); the edit pages' back link and the update
redirect use it to return to the part's own type, and the chip key is the slug for exactly that
reason.

**A null `part_type` should not exist** - the untyped form is gone and the column is `NOT NULL`
once the hand-run SQL is applied. If one appears anyway it is treated as Other everywhere
(`CellphonePartView.typeOf`, `CellphonePartsController.storedType`): listed and viewed as Other,
edited with the Other form, and saved back as `OTHER`. Nothing throws.

Tests (context-free, run by name): `CellphonePartsDtoValidationTest`, `CellphonePartViewTest`,
`CellphonePartsServiceTest`.

### The Customers list page (`/client`)

`clients/clientIndex.html` is converted to `fragments/layout-app.html` (sidebar keyed
`active='customers'`), copying the parts list pages' shell (`products/laptopParts.html`) where the
pattern fits: page header, toolbar, table, 25-per-page pager, count line, both empty states and the
delete confirmation, all styled from `parts.css`. Clients have no type, so there are deliberately no
chips-as-filters, no `?type=` restore and no stock/stat cards - the parts pattern is followed only as
far as it fits.

**`clientCreate.html` and `clientEdit.html`** (customers batch 4) are on `fragments/parts-form.html`
too, the same shape as the laptop and cellphone forms - one "Client details" section, a Photo
section, the shared `actions` fragment - matching `gpt/admin/Add client@1x.png` with two exceptions:
the header is written out in each template with the same `pf-*` classes rather than calling
`parts-form :: header` (which hardcodes the text "Back to parts", and stays as it is for the other
forms), so the link reads "Back to customers" and the "CLI" badge stays; and the upload hint says
PNG/JPG rather than the mockup's "PNG, JPG or WebP", since WebP was never actually accepted (below). `clientEdit.html` had no shell at all before this -
no sidebar, no topbar, a bare centered Bootstrap form.

Full name and contact number are required; **email and address are optional** (`ClientDto` carries
no `@NotEmpty` for either - `@Email` and `@Size` are satisfied by null or blank on their own).
`Client.email` / `Client.address` were already nullable, so this needed no schema change.
`ClientService` stores a blank value as null rather than `""`. Two display templates rendered a
label or a line with nothing next to it when a client had no address or email
(`orders/orderConfirmation.html`, `appointments/appointmentView.html`); both now hide the row
instead, the same way `appointmentView.html` already hides its other optional fields.

**Photo validation matches `ProfilePhotoService`'s own rules** and lives in one place,
`util/ImageUploadValidator` (shared with the repair photos; `ClientService.validatePhoto` just calls
it), checked before `handleFileUpload` writes the file: at most 5 MB, and the declared content type
and file name are never trusted - the bytes must decode via `ImageIO` as PNG or JPEG and be no more
than 16 million pixels. It throws `ImageUploadValidator.InvalidPhotoException`, an
`IllegalArgumentException` subclass. Unlike `ProfilePhotoService`, the file is stored as uploaded
rather than re-encoded; this only screens it first. The controller catches the exception and rejects
it onto `imageFile`, the same pattern `ProfileController` already uses for the same exception.
`ProfilePhotoService` keeps its own copy of these rules (it also re-encodes to PNG) and is not routed
through the validator.

Neither form refuses a number another client already has: after saving,
`ClientController.noteSharedNumber` flashes a `sharedNumberNotice` naming one other record, shown on
the list page. `data-phone-format` from batch 2b stays on the contact number field, and a successful
save on either form redirects to `/client`.

`ClientController.showClientList` builds `ClientView` rows the way `LaptopPartsController` builds
`LaptopPartView` rows: read every client, then every repair record in **one** query via
`RepairRecordService.getRepairRecordsGroupedByClient()` (grouped by client id), and pass each
client's own list into `ClientView.from(client, repairs)` - one query total, not a count and a list
per client.

**`ClientView`** decides every display string in Java, mirroring `LaptopPartView`:

- **Initials** for the avatar - first letter of the first and of the last word, upper-cased ("Nand
  Test" -> "NT", "robin" -> "R"), "?" when the name is blank.
- **Contact number** shown in its canonical form via `PhoneNumbers.format`, plus a `contactDigits`
  field (`PhoneNumbers.matchKey`) the list page's search compares against, so a phone-shaped query
  matches on digits alone - `09991234567` finds a client stored as `0999 123 4567`, and a `+63`
  spelling matches too.
- **Job order chips**, capped at `ClientView.MAX_CHIPS` (2): only the repairs `RepairRecord
  .isVisibleToAdmin()` allows into Repair History become chips - the same rule the repair list itself uses -
  so a chip never names a job order the admin cannot open from it. Beyond the cap, `moreLabel` is
  `"+N more"` and `allJobOrders` (the tooltip, and part of search) lists every visible job order.
- **`repairCount` vs `jobOrderCount`** are deliberately different numbers. `jobOrderCount` is the
  visible count shown as chips; `repairCount` is every repair record including hidden ones. The
  delete confirmation no longer reads it (it reads `ClientDeleteSummary`, see Removing a customer).
- **`added` / `addedEpoch`** - a formatted date for display and the raw epoch millis for sorting.

**The list page itself is client-side**, like `/computer` and `/laptop`: `ALL_CLIENTS` is the
serialized `ClientView` array, and the page's own script filters, sorts and paginates it in the
browser - no query beyond the one above.

- **Search** covers name, contact number, email and job order number as substring text, plus the
  digits-only comparison against `contactDigits`; a query containing letters (e.g. `"nand2"`) is
  never treated as a phone number, so it does not match every number that happens to contain a 2.
- **Sort**: Newest added (default, by `addedEpoch` descending), Oldest, Name (A-Z, locale-aware,
  case-insensitive), Most job orders (by `jobOrderCount` descending, ties broken by newest).
- **Pager**: 25 rows a page, the same condensed first/last/window pattern as the parts pages.
- **The eye action** ("View customer") opens the customer details page, `/client/view/{id}`. The
  old `/repair?clientId={id}` drill-down, which `RepairRecordController.showRepairList` serves, is
  that page's "View repairs" button. The edit and delete actions are titled "Edit customer" and
  "Delete customer".
- **Job order cell**: at most two chips plus `"+N more"` (its `title` carries the full list) so it
  can never overflow its row; a long address is truncated to one line the same way, with the full
  text in its own `title`.

`static/css/clients.css` holds only what `parts.css` doesn't already provide - the round avatar, the
chips and "+N more" note, the address truncation, and letting the email wrap under the name.
`parts.css` itself is unchanged.

Tests (context-free, run by name): `ClientViewTest`, plus `ClientServiceTest`, `ClientControllerTest`
and `PhoneNumbersTest` from customers batch 2.

**Archived tab** (customers batch C2): `/client` has Active (N) and Archived (N) tabs, plain links with `?view=archived` (any other value is Active); archived rows come from `ClientService.getArchivedClients()` (newest archived first), show "Removed" contact and address and only the View icon, and an archived client's details page links back to that tab. Tests: `ClientTabsControllerTest` and `ClientTabsRenderTest`.

**Customer details** (customers batch C1): `GET /client/view/{id}` renders `clients/clientView.html`, a
read-only page (contact details, the photo or ID from the admin-only `/files/client/{id}/photo`, the
linked sign-in account or "Walk-in client", and the client's job orders as `AdminRepairView` rows
without their remarks). It is **admin-only** through the existing `/client/**` rule in
`ADMIN_ONLY_CUSTOMER_PATHS`, so `SecurityConfig` did not change, and an unknown id is a 404 (the edit
route still throws). An **archived** client (see Removing a customer) stays reachable here, read-only:
an "Archived customer" banner with the archived date, the name, contact fields and photo reading
"Removed", the kept job orders, and no Edit, Add repair or Delete buttons. An active client gets a
red outline **Delete customer** button at the right end of the header row, set apart from the others,
which opens the same confirmation as the Customers list. Tests: `ClientControllerTest`,
`ClientDetailsControllerTest` and `ClientPagesRenderTest`.

**Removing a customer** (customers batch D1). "Delete customer" keeps every sale and removes
everything else. The route is unchanged - `DELETE /client/delete/{id}`, POSTed with `_method=delete`
from the list's modal or the details page's - and the work is
`ClientService.removeClient`, one `@Transactional` method.

- **Sales (always kept).** Repairs: COMPLETED, RELEASED, or CANCELLED with cost above zero. Orders:
  PAID, CANCELLATION_REQUESTED, refund PENDING, or AWAITING_PAYMENT with an uploaded receipt.
  Appointments: CONFIRMED, refund NOT_REFUNDABLE or PENDING, or PENDING with an uploaded receipt. A
  record that also matches a non-sale rule is still a sale, and an appointment that a kept repair
  points at (`appointment_id`) is kept too, or the foreign key would fail. A record with no status is
  treated as a sale.
- **Everything else is deleted, with its stored files**, in foreign-key order: PENDING, IN_PROGRESS
  and zero-cost CANCELLED repairs (hidden appointment repairs included), then AWAITING_PAYMENT orders
  without a receipt and CANCELLED orders (their items go with them), then PENDING appointments
  without a receipt and CANCELLED ones, then the client row.
- **The customer entry.** No sales: the client row is deleted. Sales: it is **archived** -
  `archived_at` set, contact number, email, address and photo cleared, the full name kept, and
  **`user_id` kept**. The sign-in account is never deleted or unlinked, so the customer still sees
  their kept orders, repairs, appointments and receipts on their own pages (those scope by
  `client.user`). Saved builds and support tickets are never touched. The typed contact
  copies on every kept order and appointment are cleared in the same transaction (see Typed contact
  details).
- **Files** (client photo, repair photos, order and appointment receipts, all under `public/images/`)
  are deleted only in a `TransactionSynchronization.afterCommit`, so a failed or rolled-back removal
  loses none.
- **Archived clients are hidden.** `ClientService.getActiveClients()` feeds the Customers list and the
  repair client pickers (the repair edit picker also offers the repair's own client when archived,
  so a kept sale can still be saved), and `findAllByContactNumber` skips archived clients, so a new
  booking, ticket or checkout is filed under a fresh client (a returning customer ends up linked to
  both). `/client/edit`, `/client/update` and `/client/delete` return 404 for an archived client.
- **Messages.** `ClientDeleteSummary` decides the confirmation sentence for both the list (serialized
  into `DELETE_INFO`) and the details page; success redirects to `/client` with a `removedMessage`
  flash ("nami san was removed. 8 sale records were kept."), and any failure with a `removeError` flash
  - never a 500, because the removal is one transaction.
- **Known gap.** Notifications about a deleted order, repair or appointment are not cleaned up, and
  opening one still 500s (its modal looks the record up by id). Existing behaviour, left for its own
  batch.

Tests (context-free, run by name): `ClientRemovalServiceTest`, `ClientDeleteSummaryTest`,
`ClientRemovalControllerTest`, `RepairClientPickerTest` and `ClientRemovalRenderTest`.

### Walk-in tickets (`/ticket/create`)

`tickets/ticketCreate.html` (customers batch 5) is converted to `fragments/layout-app.html` (sidebar
keyed `active='new-ticket'`) and `fragments/parts-form.html`, matching
`gpt/admin/"Create walk-in ticket@1x.png"`. The mockup puts two whole sections - Client and Job
order - side by side rather than stacking them, which none of the existing parts-form pages do, so
`parts-form.css` gained a layout variant: `.pf-split` (a two-column grid of `.pf-split-col`s, each a
plain field stack, not the two-up `.pf-grid` the parts forms use inside one section) and
`.pf-split-col h2`. Parts/laptop/cellphone/client forms don't use it and are unaffected.
`static/css/tickets.css` holds the one page-specific rule this page needs beyond that (the footer
note's padding) - the same `.tickets-page .pf-form-note` pattern `clients.css` already established
for `.clients-page`. The header is written out in the template with the same `pf-*` classes as
`fragments/parts-form :: header` (a "TKT" badge, and the text "Back to tickets" - the shared fragment
hardcodes "Back to parts", so it is not called here and stays unchanged for the other forms). Both the header's back link and the footer's Cancel go to `/ticket/view`, not
`/repair` as the pre-conversion template did - functionally the same admin listing, but the one
under this feature's own path, matching the sidebar's "View Tickets" and the mockup's "Back to
tickets".

**Email, address and brand are optional** (`TicketDto` carries no `@NotEmpty` for any of the three -
`@Email` and `@Size` are satisfied by null or blank on their own, and brand has no format constraint
at all to begin with). Full name, contact number, device type, model name and issue description stay
required. Since a ticket-created repair's `brand` can now be blank where it never could be before
(admin-created repairs still require it via `RepairRecordDto`), `tickets/ticketPrint.html` and
`repairs/repairIndex.html` - the two places that concatenate `deviceType + brand + modelName` into
one display string - now check `#strings.isEmpty(repair.brand)` first, so a blank brand doesn't
leave a dangling " - " or an empty parenthesis.

**A walk-in ticket goes on an unlinked record** with the typed number (matched via
`PhoneNumbers.matchKey`), or a new one - never one linked to a sign-in account (`ClientService
.clientForBooking`, see Clients under Feature slices) unless staff tick a matching account on the form
(see Linking at the counter, under Clients). On a match, `ClientService.fillMissingDetails`
keeps every value the record already has and fills in only the blank fields - the typed name, email
and address are a gap-filler, never an overwrite, so a walk-in typo can never silently replace a
client's real details.

**`tickets/ticketPrint.html` (customers batch 6) is now converted** to `fragments/layout-app.html`,
matching `gpt/admin/"Ticket created - screen@1x.png"` (the page) and
`gpt/admin/"Client copy - what the paper shows@1x.png"` (the print output) - a prior version of
this file argued for leaving it unconverted, on the reasoning that its primary output is a printed
slip rather than a screen; that stood until these two mockups were approved and handed over with
an explicit instruction to convert it, which supersedes it. `/ticket/{id}` is reached right after
`POST /ticket/create` (the repair is always PENDING) and also from the repair edit form's "View client
copy" link (any status), so it has two wordings: a PENDING repair keeps "Ticket created" and the
"Saved and logged as Pending" banner exactly, and any other status reads "Client copy" in the title and
heading and "Client copy for JO-00005. Status: Completed." in the banner
(`TicketController.showTicket` sets `freshTicket` and `statusWords`).

The `.slip` fragment (`ticketSlip`, also served bare by `GET /ticket/{id}/modal` for a future
print-from-elsewhere caller - see Legacy tickets) is what prints: `Serial` now always shows a row,
with a muted "Not recorded" rather than being hidden when blank, and `Estimated cost` shows
"To be assessed" when `repair.cost <= 0` instead of "Php 0.00" (reuses `fragments/money :: amount`
otherwise) - both matching the paper mockup. Everything outside `.slip` - the back link, the
"Ticket created" header and its buttons, the green confirmation banner, and the entire right
column (Ticket details, What next) - is `.no-print`, plus the "Client copy" card's own
title/subtitle/Print-button row. `tickets.css`'s `@media print` block hides those, and `.sidebar` /
`.topbar` directly (layout-app's own classes - a class added at the calling
`th:replace="~{fragments/layout-app :: sidebar(...)}"` never reaches the fragment's actual root
tag, since `th:replace` discards the calling element entirely) - plus resets `.main`'s
`height:100vh`/`overflow-y:auto` for print, which would otherwise risk clipping content to one
viewport height. **Remarks are never on the slip** - they are shop-only (the edit form and the admin
modal say so), and the slip is the screen preview, the paper copy and `/ticket/{id}/modal` all at
once; Fix Applied, Recommendation and Technician still print. `TicketPagesRenderTest` guards it.

`GET /ticket/{id}/pdf` (`TicketController.showClientCopyPdf`, admin-only via its own `ADMIN_ONLY_CUSTOMER_PATHS` entry - a numeric `{id}` is one path segment, so the slip rule does not cover it; an unknown id is a 404) serves the slip as an inline A5 portrait PDF built by `ClientCopyPdfService` with PDFBox 3.0.8 and the standard fonts (characters outside WinAnsi print as `?`), taking cost and status wording from `AdminRepairView` exactly as the slip does; the repair edit form's "View client copy" link opens it, and `ClientCopyPdfServiceTest` reads the PDF back with `PDFTextStripper`.

`RepairRecord.receivedByEmployeeId` is a new nullable column (see Database changes not in
migrations), set only by `TicketController.createTicket` to the acting admin's employee label
(`User.getEmployeeLabel()`, e.g. "Test Admin-12345") - the same `xxxByEmployeeId`/`getEmployeeLabel`
pattern `Order.verifiedByEmployeeId` and `Appointment.verifiedByEmployeeId` already use. It's null
for every other way a `RepairRecord` is created (direct admin entry, or sourced from an
appointment), since neither is "received" at a counter the way a walk-in ticket is - the "Ticket
details" card only shows the row when it's present.

The page-header's title/subtitle/buttons row does **not** call `page-header::header` - see its
`actions` gotcha under Thymeleaf gotchas already hit here.

Tests (context-free, run by name): `TicketControllerTest`, `RepairRecordServiceTest`'s
`createFromTicket*` tests, plus `ClientServiceTest`'s `fillMissingDetails*` tests and
`PhoneNumbersTest` from customers batch 2.

### Customer repair pages (`/repair`)

A signed-in non-admin gets their own pair of templates, built from `gpt/User/"Customer - Repair
history@1x.png"` and `"Customer - Repair details@1x.png"` (repairs batch U1), the way `/order`
splits `orderIndex.html` from `adminOrderIndex.html`. Admins and signed-out visitors get
`repairs/repairIndex.html` (see Admin repair pages) and an admin the `repairDetail :: repairCard`
fragment; `/ticket/view` redirects a customer here.

- **`repairs/customerRepairIndex.html`** is returned by `RepairRecordController.showRepairList` only
  when the user is signed in and not an admin. Title "Repair History"; six stat cards (Total,
  Pending, In Progress, Completed, Released, Cancelled) that are `<button>`s filtering by status -
  `stat-card-styles` is reused but the `stat-card` fragment cannot toggle, so the markup is bespoke;
  search, Device, Status, From/To, Sort by (Newest, Oldest, Status, Cost high to low) and a "Clear
  filters" link shown only while a filter is active. Styled by `static/css/customer-repairs.css`.
  The rows are rendered server-side (so the existing `status-badge` and `money` fragments are used
  as they are) and the page script filters, sorts and counts from `ALL_REPAIRS`, the serialized
  `RepairView` list, by toggling/reordering those rows by `data-id` - it never builds a row.
  `?status=` is honoured for the five enum values only.
- **`repairs/repairDetail.html :: customerRepairCard`** is returned by `showRepairModal` for a
  non-admin. Body and a Close button only: the "Repair details" header and X belong to the host
  modal (the list's own, or `layout-app`'s shared `notifDetailModal`, which titles it "Details"),
  so the fragment links its own CSS and `badge-styles`. The ownership and `isVisibleToCustomer()` check is
  unchanged - another customer's repair still redirects to `/repair`.
- **`dto/RepairView`** decides every string in Java, like `ClientView` / `LaptopPartView`:
  status label (Pending / In Progress / Completed / Released / Cancelled, never the raw enum), the
  plain-words sentence, the four progress steps (Received, In progress, Completed, Released;
  PENDING fills 1 ... RELEASED 4, CANCELLED 0), the date ("Sep 18, 2026"), the device
  (`RepairRecord.getDeviceLabel()`), cost, and a placeholder for each empty detail field
  ("Not assigned yet", "No warranty set", "Not recorded yet", "None"). Warranty text reuses
  `DashboardController.warrantyDaysRemaining` ("n days left" / "Expires today" / "Expired").
  A cost of 0 reads "To be assessed" in muted italic, never "Php 0.00". **On a CANCELLED repair the
  cost is the diagnostic fee the shop kept** (waived once the client goes ahead, when Cost holds only
  the repair price): an amount above zero reads "Php 1,500.00 (diagnostic fee)" and 0 - cancelled with
  no check-up - reads a muted "—". One rule in `RepairView` (`costSuffix` / `costPlaceholder`,
  shared by `AdminRepairView`), so the customer and admin list and modal all follow it; no fee amount
  is ever hard-coded - the code only reads Cost.
- ⚠️ **Remarks never reach a customer.** `RepairView` has no remarks field (nor the client's name or
  phone), and the customer templates read only `RepairView` (plus `repair.status` for the badge).
  Do not add one: `RepairViewTest.remarksAndClientDetailsAreNotCarriedAnywhereOnTheView` guards it.
  Photos are shown only when the repair has one; with none the whole block is omitted.

Tests (context-free, run by name): `RepairViewTest`, and the customer cases at the end of
`RepairRecordControllerTest`, and `CustomerRepairTemplatesTest`, which renders the list and the
fragment with the real Thymeleaf engine (no Spring context) and checks for remarks, client details
and the word "null" outside scripts and styles.

### Admin repair pages (`/repair` and `/ticket/view`)

The admin side of the same slice (repairs batch A1), built from `gpt/admin/"Admin - Repair list@1x.png"`,
`"Admin - Ticket list ( ticket view)@1x.png"` and `"Admin - Repair details@1x.png"`. The edit and add
forms follow it - see Admin edit and add repair forms.

- **`repairs/repairIndex.html`** is now the admin list and nothing else. It is one template in two
  modes, set by the `ticketMode` model attribute: `RepairRecordController.showRepairList` serves it
  with `ticketMode=false` and `TicketController.showTicketView` with `ticketMode=true`. Ticket mode
  is wording and navigation only - title "Tickets", "New Ticket" -> `/ticket/create`, "Total
  Tickets", the "Ticket #" / "Received" headers, ticket text in the search, empty state and footer -
  and the same rows, filters and actions. The sidebar item is picked by the `active` param the page
  passes to `layout-app :: sidebar` (`view-ticket` in ticket mode, `repairs` otherwise); the shell
  needed no change.
- Built like the customer list: six stat cards that are `<button>`s filtering by status, a toolbar
  (search over job order, client, device and issue; Device; Status; From/To; Sort by Newest, Oldest,
  Status, Client name, Cost high to low; "Clear filters" while a filter is active), rows rendered
  server-side so the `money` and `status-badge` fragments are used as they are, and a script that
  filters, sorts and counts from `ALL_REPAIRS` (the serialized `AdminRepairView` list) by hiding and
  reordering those rows by `data-id`. Styling is `customer-repairs.css` (shared, unchanged) plus
  `admin-repairs.css` for what only the admin has - the Action cell and the details modal. The
  markup and script are duplicated from `customerRepairIndex.html` rather than extracted, so that
  template stayed untouched.
- **Action** holds Edit (`/repair/edit/{id}`), Delete - the original inline `DELETE` form with its
  `confirm('Are you sure?')`, unchanged - and View, in that order. Client is a link to
  `/repair?clientId={id}` in both modes. With `?clientId=` the title is "{client} - Repair History"
  (or "- Tickets"), "Back to Clients" and "View All Repairs" ("View All Tickets" in ticket mode)
  appear, and the Client column is dropped as redundant. `?status=` is honoured for the five enum
  values; the old `DONE` ("Completed & Released") value is gone - no link used it (the admin
  dashboard links `/repair?status=IN_PROGRESS` and `/ticket/view?status=PENDING`).
- **`/ticket/view` is admin-only in practice.** A signed-in non-admin, or a signed-out visitor, is
  redirected to `/repair` (the customer's Repair History). The route is still `permitAll` in the
  filter chain - the controller does the redirect, as it does the admin check.
- **`repairs/repairDetail.html :: repairCard`**, the admin fragment returned by `showRepairModal`,
  reads only `adminView` (model attribute name chosen so it can never be confused with the
  customer's `view`). Header, plain-words sentence (the shop's wording: "Received and waiting for a
  technician."), status pill, four-step progress, a Client and Contact line, the details, a **Shop
  remarks (not shown to the client)** section, the technician photo only when there is one, and
  Edit repair / Close buttons. The "Repair details" header and X belong to the host modal.
- **`dto/AdminRepairView`** is the one view model allowed to carry the client name, the contact
  number (`PhoneNumbers.format`) and the shop remarks. It shares with `RepairView` only what is the
  same for both audiences and holds nothing private - `statusLabel`, `stepsFilled`, `STEP_LABELS`,
  the `Step` / `Field` types and the warranty wording - and has its own sentences, its own date
  format ("Oct 03, 2026", day padded, as the admin design shows) and its own search text. Its
  detail-only getters, and above all the contact number and remarks, are `@JsonIgnore`d so nothing
  private is serialized into the page's `ALL_REPAIRS`.
- ⚠️ **Customer view models never carry remarks, client name or phone** - `RepairView` stays free of
  them and an `AdminRepairView` must never be handed to a customer template. Fallbacks that never
  print "null": "Not assigned yet", "No warranty set" / days left / "Expired", "Not recorded yet",
  "None", "No remarks", "Not provided" (contact), "Unknown client", cost "To be assessed" when it is 0.

Tests (context-free, run by name): `AdminRepairViewTest`, `AdminRepairPagesControllerTest` (which
template and mode each audience gets, and the `/ticket/view` redirect) and `AdminRepairTemplatesTest`
(renders the fragment and the list in both modes: remarks, client and contact present, no "null",
the six counts, the Tickets wording and the active sidebar item).

### Admin edit and add repair forms (`/repair/edit/{id}`, `/repair/create`)

Repairs batch A2, built from `gpt/admin/"Admin - Edit repair@1x.png"`. `repairs/repairEdit.html` and
`repairs/repairCreate.html` are now on `fragments/layout-app.html` (Repairs active) and
`fragments/parts-form.html`'s stylesheet, with one card per section - "Client and device", "Issue
and findings", "Status and cost", "Photo for technician reference" - and `static/css/repair-form.css`
for what parts-form does not provide (the wider page, the Record card, date inputs, the photo box,
the left-aligned Save / Cancel row). Both used to be bare Bootstrap pages.

- **What is reused from parts-form:** its stylesheet (`pf-card`, `pf-field`, `pf-grid`, `pf-error`,
  `pf-prefix`), the `current-photo` fragment and the shared **`remove-photo-script`** (a 303-aware
  `DELETE` that sends `X-Requested-With` and checks `res.ok`). **The old inline remove-photo script
  in `repairEdit.html` is gone** - it sent no header and never checked `res.ok`. What is not reused:
  parts-form's `header` (it hardcodes "Back to parts" and a parts-code badge) and `errors` (it says
  "This part could not be saved."), so the header is written out with the same `pf-*` classes and
  errors show under each field, as they always did.
- **Edit** shows a status pill (same `status-badge` colours as the list), a read-only Job order
  number (not a posted field), and a **Record** card: Received (`createdAt`), Received by
  (`RepairRecord.receivedByEmployeeId`, the same stored label the ticket page prints - the row is
  left out entirely when it is null or blank, and so is Received when `createdAt` is null), **View
  client copy** (`/ticket/{id}`, opened in a new tab so the form keeps its unsaved entries) and **Delete repair**, a separate form beside the main one (forms
  cannot nest) that keeps the list's `confirm('Are you sure?')` and `DELETE` flow exactly. The
  controller adds the saved record as `repair` (on the error re-render too, so the header and Record
  card always describe the saved repair, not the posted values) and the shell attributes.
- **Add** is the same fields without the job order, Record card or Remove button, and still
  preselects `?clientId=`.
- **Nothing about validation, the DTO, cost or status handling changed.** The model attribute is
  still `repairRecordDto`, every message is the same, and the Fix and Cost group rules for Completed
  or Released apply exactly as before. Cost is still a primitive `double` prefilled with 0, so its
  help text reads "Leave at 0 until assessed" - **when cost becomes nullable (batch 1b) that and the
  Cancelled hint's "Leave it at 0" become "Leave it blank"**. The client is picked in **one search box**
  (`static/js/client-picker.js`): a `role="combobox"` text input over a `role="listbox"` of
  `dto/ClientOption` entries, with the chosen id in a hidden `clientId` field, which is all that is
  posted. Entries are sorted by name, then number, each reading "name · number · Walk-in client" or
  "· linked to email", as the customer details page words it, because records may share a name and a
  number; ones that would still read alike get the date added, then the record number. Typing
  searches the name and number only. Only a click, or Enter on an entry reached with the arrows,
  changes the choice; Enter in the box never submits; closing the list puts the chosen label back.
  `?clientId=` preselects only a client the list offers. The suite runs no JavaScript, so the
  script's tests are `src/test/js/client-picker-test.html`, opened in a browser.
  ⚠️ **Whenever `client-picker.js` changes, run that page by hand in a browser** - it is not in the
  Maven suite, so nothing else will catch a break. An account
  with no email is named by its holder plus "(no email)", never by username. The photo note "PNG or JPEG, up to 5 MB." is printed under the
  Photo heading, because repair photos are validated by the shared `util/ImageUploadValidator` (see
  Repairs).
- ⚠️ **The Cancelled cost hint** under Cost (id `cancelledCostHint`, driven by the Status select id
  `status`, model attribute `repairRecordDto`) shows only while the saved or posted status is
  CANCELLED and is toggled by a small script as the select changes. `RepairFormCancelledHintTest`
  guards it; keep those ids.

Tests (context-free, run by name): `RepairFormsRenderTest` (renders both forms through a real
`ThymeleafViewResolver` behind the real controller in a standalone MockMvc - `th:field` needs
Spring's request context, so a bare template engine is not enough - and checks the optional markers,
the Record card, no empty Received by row, the shared remove-photo script and no "null") and
`RepairFormCancelledHintTest`. The browser halves - the hint toggle and the remove-photo button -
have no test and are checked by hand.

### Feature slices

- **PC builder** - `BuildController` (`/build`), `SavedBuildController` (`/build/my-builds`, with
  duplicate/load/delete). Build slots are `CPU`, `GPU`, `MOTHERBOARD`, `RAM`, `STORAGE_SSD`,
  `STORAGE_HDD`, `PSU`, `CASE`, `COOLER`. The seven *required* slots are defined once in
  `OrderService.REQUIRED_BUILD_SLOTS` (GPU and the second storage slot are optional); reuse
  `OrderService.countFilledBuildSlots` / `hasAllBuildCategories` / `isFullBuild` rather than
  re-listing categories.
  **The build in progress** is slot -> part id, kept by `static/js/build-draft.js`: in the tab's
  `sessionStorage` (`rnpcBuildDraft`) for everyone, and for a signed-in person also against the
  account, which is the copy that counts. So it survives leaving the page and reloading, and once
  signed in, logout, closing the browser and moving to another device. A new way of changing `selected` must go through `refreshAfterSelectionChange`, and
  emptying the build on purpose through `clearBuildOnPurpose`. `?loadBuildId=` ("Load in Picker",
  the dashboard's "Continue Build") replaces the picks once the account's build has loaded, and is
  then taken off the address.
  If loading would take away a part already picked (`picksReplacedBy`) it asks first, in the page's
  own popup (`#loadBuildModal`), not a browser `confirm()`; only "Load saved build" replaces them.
  The popup does not freeze the page, so a logout in another tab while it is open loads nothing.
  **Logging out clears the tab and nothing else.** Every logout lands on `/?signedOut`, where the
  landing page removes the tab's copy and notes the time in `localStorage` (`rnpcSignedOutAt`); a
  builder open in another tab empties at once (`forgetBuildAfterLogout`, which stops all writing
  first and sends nothing), and an older copy there is not restored. Keep that address if
  `logoutSuccessUrl` changes. A session that only expires leaves the tab's copy.
  ⚠️ **`forgetBuildAfterLogout` and `clearBuildOnPurpose` must stay separate** - the second empties
  the account's build. Clear All (after its own popup, `#clearBuildModal`) and the × on the last
  part use it.
  Test: `BuildDraftTest`; Maven runs no JavaScript, so check it in a browser after changing it.
  **Deleting a saved build** is the × on its My Builds card. A popup (`#deleteBuildModal`) repeats
  the card's name, date and total, since builds can share a name, then calls
  `DELETE /build/my-builds/{id}`, which only the owner can do (403 otherwise). Test:
  `SavedBuildDeleteTest`; check the clicks in a browser.
  **The build kept against the account** is `BuildDraftService` over `rnpc_build_drafts`: one row
  per user holding only part ids. `BuildDraftController` serves it at `/build/draft` (`GET`, `PUT`
  to save, `POST /clear` for Clear All; 401 signed out, JSON writes only, 409 with the stored build
  when out of date), and the chain leaves those routes open, so the controller does the check.
  Every write names the version it was made from; one from an older version is refused and answered
  with the stored build, except that sending what is already stored succeeds. `save` refuses an
  empty set of picks, so only `clear` can empty a draft, and an emptied row stays. The service does
  not read the catalog: a deleted part drops out where the page shows the draft (the builder says
  which, and saves the rest back).
  **The builder writes on every change, one request at a time**, and asks - in `#draftChoiceModal`,
  which cannot be dismissed - before either side is lost: picks made signed out that differ from
  the account's build, or a write refused because another device or tab wrote first. Nothing is
  sent while a question is open, and an unanswered one is kept with the tab's copy and asked again
  after a reload.
  **An order holding exactly the draft's picks empties it** (`BuildDraftService.clearIfOrdered`,
  from `/order/place` for a signed-in account, admins included; a failure is logged and never fails
  the order). Any difference leaves the draft, and a guest's order touches none - their picks stay
  in the tab.
  Tests: `BuildDraftServiceTest`, `BuildDraftRoutesTest`, `BuildDraftTest` and
  `OrderClearsDraftTest`.
- **Orders** - `OrderController` (`/order`). Checkout re-reads brand/model/price from the live
  catalog in `OrderService.resolveSelections`, so a tampered client-side price can never be
  persisted. There is no payment gateway: a checkout submit is the customer's payment claim
  (bank + reference number + optional receipt image) after paying by QR code, and an admin
  verifies it manually and marks the order PAID.
  **Cancelling** (`PUT /order/cancel/{id}`): admin, the owning customer or the session that placed it
  (`RecordAccess.canViewOrder`), anyone else 404; within 7 days of placing. A refund is recorded as
  owed (`RefundStatus.PENDING`) whenever a **paid** order is cancelled - by an admin, or by an admin
  approving or cancelling one with a request pending. An order never marked PAID records none. The
  owner's cancel on a paid order only files a request, and **while it is pending only an admin can
  act** - a repeat cancel does nothing, so it never skips the approval. Cancelling a cancelled order
  changes nothing and notifies nobody. Tests: `OrderCancelAccessTest`, `OrderServiceCancelTest`.
- **Appointments** - `AppointmentController` (`/appointment`), with a customer view, an admin view
  and a calendar. `Appointment.ServiceType` (`DESKTOP_REPAIR`, `LAPTOP_REPAIR`, `CELLPHONE_REPAIR`,
  `PC_LAPTOP_CLEANING`, `GENERAL_CONSULTATION`) is the app's richest service taxonomy, and
  `DeviceCategory` refines the device. Appointments have a payment flow (method, reference,
  receipt, verification, refund status) but **no amount field**, so they carry no revenue.
  `Appointment.Status` is `PENDING, CONFIRMED, CANCELLED, EXPIRED`. `EXPIRED` (a PENDING booking whose
  slot passed unconfirmed; the reservation fee is kept) is written by the expiry job (below) and
  recognised on every page. It refuses Confirm and Cancel, and the customer cannot reschedule it; only an admin reschedule moves it (back to
  PENDING). The column must be widened on Railway first - see "Database changes not in migrations".
  A refused reschedule redirects to the list with a red `rescheduleError` banner giving the reason
  (admin and customer alike; same-day past times are refused too), the date inputs carry `min` = today
  and open blank when the stored slot has passed, and `rescheduleAsAdmin` / `rescheduleAsCustomer`
  return an `AppointmentService.RescheduleResult` instead of a boolean.
  `AppointmentExpiryService.expireMissedAppointments()` (appointments step 4) expires every PENDING
  booking whose slot has passed - EXPIRED, refund NOT_REFUNDABLE where a payment exists, the customer
  sent `Appointment.getMissedMessage()`, and the repair it created closed - in one transaction.
  `AppointmentExpiryScheduler` (appointments step 6; `SchedulingConfig` carries `@EnableScheduling`) calls
  it **daily at 00:10, `zone = "Asia/Manila"`**, and **once on `ApplicationReadyEvent`** so a machine that
  was off overnight catches up. A run never throws: a failure rolls that run back, is logged at ERROR
  ("Appointment expiry (...) failed; no booking was changed") and the app still starts; the next run
  tries again. A run that expires something logs one INFO line with the count, and one that finds nothing
  logs at DEBUG only. `app.appointment-expiry.enabled=false` switches both runs off - and
  `InventoryApplicationTests` sets it, because that test boots a full context against the dev database
  and would otherwise run the startup expiry. **On Railway the `status` ALTER under "Database changes
  not in migrations" must be applied before this build is deployed**, or every run fails and logs.
  Cancelling a booking, by an admin or the
  customer, now closes its repair too (`RepairRecordService.closeForAppointment`), but only while that
  repair is still PENDING, so work in progress is never cancelled. `RepairRecord.isVisible()` is split
  in two: `isVisibleToCustomer()` (no appointment, or the appointment is CONFIRMED) and
  `isVisibleToAdmin()` (that, plus the repair of an EXPIRED or CANCELLED booking once it is no longer
  PENDING; an old never-closed PENDING repair behind a cancelled booking stays hidden). Use the admin
  rule for admin lists, totals and chips, and the customer rule for anything a customer can open.
  A refund is decided only the first time a paid booking is cancelled (`applyCancellation` acts only on
  NOT_APPLICABLE), so a fee already kept, owed or REFUNDED is never recalculated - a revived booking
  cancelled weeks ahead stays NOT_REFUNDABLE, and a repeated cancel changes nothing. An admin reschedule
  of an EXPIRED booking revives it (back to PENDING) with its payment and refund status intact, and
  resets its repair to PENDING only while that repair is still CANCELLED with a cost of exactly 0, so an
  admin's manual edits are never overwritten. Every successful reschedule, by an admin or the customer,
  moves a still-PENDING repair's date to the new slot (`RepairRecordService.followRescheduledSlot`);
  one already in progress or finished keeps its date. `Appointment.getMissedMessage()` leaves out the
  "reservation fee isn't refunded" line when no payment is on record, and the appointment page and the
  cancel notice say a fee kept after a missed appointment is the reason, not the 5-hour or confirmed rule.
- **Repairs** - `RepairRecordController` (`/repair`). `RepairRecord.deviceType` is an allow-list of
  `Cellphone|Laptop|Desktop`; `cost` is the revenue. A repair created from an appointment is hidden
  from Repair History until that appointment is CONFIRMED - see `RepairRecord.isVisibleToCustomer()`
  (and `isVisibleToAdmin()`, under Appointments), which `RepairRecordService` filters on. Write routes are admin-only in the filter
  chain (see the third exception under Sign-in and authorization). A customer sees
  their own pair of pages, built from `RepairView` - see Customer repair pages - and an admin sees
  the list and details built from `AdminRepairView` - see Admin repair pages.
  **Brand is optional and the fix is required only for COMPLETED or RELEASED** (repairs batch 1a): a
  fresh walk-in ticket has no fix and maybe no brand, and an appointment-sourced repair has no brand
  or model at all, so neither can be mandatory while the repair is PENDING or IN_PROGRESS.
  `RepairRecordDto.fix` is `@NotEmpty` in the `RepairRecordDto.FixRequired` group, and
  `RepairRecordController.validate` runs `Default` plus that group only when
  `RepairRecordDto.requiresFix(status)` - through the injected `SmartValidator` instead of `@Valid`,
  the same approach the laptop and cellphone controllers use for their per-type groups. Brand and
  serial number are stored as null when blank (`RepairRecordService.blankToNull`), never `""`.
  **The model name is required only once the repair is COMPLETED or RELEASED** (`@NotBlank` in the `FixRequired` group, so "The model name is required once the repair is Completed or Released." lands on `modelName`); a blank model is stored as null.
  **Cost must be greater than zero once the repair is COMPLETED or RELEASED** (missing, zero and
  negative all give "A cost greater than zero is required once the repair is Completed or
  Released." on the `cost` field, so the form keeps every other entry). In every other status -
  PENDING, IN_PROGRESS, CANCELLED - 0.0 is still fine and only a negative value is refused ("The
  cost cannot be negative"). The two cost rules live in different groups, `FixRequired` (the
  finished-repair group: fix and cost) and `NotFinished`, so a negative cost on a finished repair
  shows the required-cost message once and not also "cannot be negative";
  `RepairRecordController.validate` picks `Default` + one of them from `requiresFix(status)`.
  ⚠️ **A cleared cost field is a binding error, not a validation one.** `cost` is a primitive
  `double`, so a posted `""` fails to convert (`typeMismatch`, "Failed to convert property value of
  type 'java.lang.String' to required type 'double' ... empty String") and Bean Validation never
  looks at the field. `RepairRecordController.initBinder` therefore binds a blank or whitespace-only
  cost as 0.0 **for every status**: COMPLETED and RELEASED then reject that 0 with the required-cost
  message, and the other statuses accept it as a cost of 0. A non-numeric value such as "abc" is still
  Spring's generic `typeMismatch` in every status. Nullable cost (batch 1b) removes this workaround.
  ⚠️ **Repairs batch 1b (cost becomes a nullable `Double`) must preserve this rule:** null, zero and
  negative all rejected when finished. The finished-repair rule already carries `@NotNull` with the
  same message (a no-op on a primitive) because `@Positive` treats null as valid; the `initBinder`
  editor can then be deleted, since a blank binds to null and `@NotNull` rejects it. The tests in
  `RepairRecordControllerTest` (zero, negative, missing and cleared cost for both statuses, on edit
  and create) are the contract to keep green. Only `RepairRecordService.applyDto` ever sets
  COMPLETED or RELEASED - via the validated create and update routes - while the ticket and
  appointment flows set PENDING, so nothing else bypasses the rule today; `applyDto` itself does not
  re-check, so a future second caller would.
  **Device type, brand and model are joined for display in exactly one place**, on `RepairRecord`:
  `getBrandModel()`, `getDeviceLabel()` (`Laptop (Acer Aspire 5)`) and `deviceSummary(separator)`.
  Each skips null or blank parts, so nothing prints the word "null" or leaves a dangling separator.
  Use them (`repairIndex.html`, `repairDetail.html`, the slip, `TicketController.ticketSubtitle`, the
  customer dashboard's warranty row, `searchResults.html`, `SearchService`) rather than joining the
  fields in a template. Tests: `RepairRecordTest`, `RepairRecordControllerTest` (a fresh ticket opens
  and saves from `/repair/edit/{id}` as PENDING or IN_PROGRESS; COMPLETED or RELEASED without a fix
  is refused), `RepairRecordServiceTest`. **Repair photos are validated like client photos** by the shared
  `util/ImageUploadValidator` (5 MB, PNG or JPEG by the bytes, 16 million pixels):
  `RepairRecordService.saveRepairRecord` / `updateRepairRecord` screen a new upload first thing, before
  the record is touched or any file written, and `RepairRecordController` turns the
  `InvalidPhotoException` into a field error on `imageFile` with every other entry kept (tested by
  `RepairPhotoUploadTest`). No new upload is unaffected and photos already stored are not re-checked.
  A file over the 10 MB multipart cap never reaches the controller: see Upload size limits under
  Uploads and static resources.
- **Support tickets** - `SupportController`, `SupportTicketService`, and three entities. This slice
  does *not* follow the per-category quintet pattern; it's one controller over three tables. See
  its own section below.
- **Notifications** - `NotificationController` (`/notification`), plus a topbar dropdown.
  `Notification.EntityType` is `ORDER`, `REPAIR`, `APPOINTMENT`, `SUPPORT_TICKET`; each maps to a
  `/{thing}/{id}/modal` fragment endpoint that the UI fetches into a shared modal. **Adding an
  `EntityType` means adding its URL to the one JS map** in `fragments/layout-app.html`
  (`notifFragmentUrls`). `notifications/notificationIndex.html` uses the same handler, popup and map:
  never give it a second one, because two Bootstrap instances on one popup can leave the grey
  backdrop stuck. Its own script only does "Request Receipt", which the shared handler does not.
  Test: `NotificationPageTest`.
  ⚠️ **A fetched card can carry the same ids as the page under it** (another order's confirm
  buttons, the booking form's receipt box), and a button or label reaches the first one on the page -
  so a popup button could act on the page's record. The shared handler therefore prefixes every id in
  the card with `popup-` as it arrives, along with the `for` and `data-bs-target` pointing at it. So
  never look a card's id up by its original name from a page script, and a card that refers to its
  own ids any other way (`aria-labelledby`, `href="#…"`) needs the handler taught that first. No
  page adds renaming of its own. `PopupCardIdsTest` guards the templates; Maven runs no JavaScript,
  so check the clicks in a browser after changing it.
- **Search** - `SearchController` (`/search`, `/search/suggest`), signed-in customers only (admins
  are redirected). `SearchService` filters only the four already-per-user lists (orders, repairs,
  appointments, saved builds) in memory; it never calls a get-all method or a repository directly.
- **Sales report** - `SalesReportController` (`/sales`), admin-only. `SalesReportService` makes one
  pass over all orders and repairs and buckets everything by day. Revenue counts only PAID orders
  (on `verifiedAt`, falling back to `createdAt`) and COMPLETED/RELEASED repairs (on `repairDate`).
  It also derives a per-service breakdown (`SalesServiceRow`: a full build is one `Custom PC Build`
  line, a parts-only order is one line per item category, a repair is one line per device type) and
  the outstanding balances that are deliberately *not* revenue (AWAITING_PAYMENT orders owed to the
  shop, PENDING refunds owed by it). See its own section below.
- **Dashboards** - `DashboardController` owns `/`: anonymous visitors get
  `forward:/index.html` (the static landing page), admins are redirected to `/admin/dashboard`
  (`AdminDashboardController`), and customers get `dashboard.html`. The customer Build Progress
  card has exactly four states resolved server-side into one `buildProgressState` attribute -
  `ACTIVE_ORDER` (a PAID order with a live build stage), else `DRAFT` (the account's build in
  progress has a part still sold: "Continue your build", with saved builds behind "View All
  Builds"), else `SAVED_BUILD`, else `EMPTY` - so the template branches once with `th:switch`.
  Test: `DashboardBuildCardTest`.
- **Clients** - `ClientController` (`/client`). A `Client` is the billing/contact record; a `User`
  is the sign-in account, and `Client.user` is what makes a customer's own orders, repairs and
  appointments visible to them.
  ⚠️ **An account is only ever linked to a record created for it, never to one that already existed**
  - a typed phone number proves nothing. Checkout and booking both call
  `ClientService.clientForBooking`: signed in, the account's own record (the one with the typed
  number, else its oldest), or a new one created already linked, with `linkedAt` / `linkedBy`; signed
  out, and for **staff** acting for someone (walk-in ticket, admin booking or checkout), an
  **unlinked** record with that number or a new one - never a linked one, since a stranger may have
  typed that number first. Every record these flows create carries `linkedAt` / `linkedBy`
  ("Customer, at booking", "Guest, at checkout", "Staff {label}, walk-in ticket", and "Staff
  {label}, added by hand" from the Customers page), linked or not; a reused or edited record is not
  restamped. The customer details page shows the stamp as **"Recorded"**, on walk-in records too -
  keep that heading neutral, since a stamp may be an origin, a link or an unlink. So **two or more
  records may share a number** - never write code that
  assumes one. **Only staff Link and Unlink set `user` on an existing record** (below); no booking,
  checkout or ticket does. Walk-in work stays unseen by an account holder until staff link it, or
  tick the account at the counter. Tests: `BookingLinkTest`.
  **Linking at the counter** (the walk-in ticket form, and the booking form **for an admin only** -
  the same page serves customers and guests). When the typed number matches a customer account (same
  rule as the Link button), `static/js/account-match.js` offers it through `POST
  /client/account-matches` (admin-only; a POST so the number stays out of URLs), with the shared
  wording in `fragments/account-match.html`. Never pre-ticked, and changing the number drops the
  tick. Ticked, the job is filed under the account's own record with that number (not restamped), else
  a **new** linked record stamped "Staff {label}, linked at the counter, ..."; an unlinked record
  with the number is never reused then, since that would expose its history. The server rechecks the
  match (a mismatch saves nothing) and ignores `linkUserId` from a non-admin. The admin checkout does
  not offer it. Tests: `CounterLinkTest` and `CounterLinkRenderTest`.
  **Link and Unlink** (`POST /client/link/{id}` with `userId`, `POST /client/unlink/{id}`; admin-only
  through `/client/**`) are on the customer details page. The only accounts offered are **customer**
  accounts whose contact number matches the record's - on their profile or on a record already theirs
  (`ClientService.accountsMatching`); there is deliberately no search or free choice, and
  `linkAccount` works the match out again, so a posted account id cannot force one. An account with no
  email is never offered, here or at the counter (nobody can sign in to it), and a record already
  linked to one keeps its Unlink button. Linking shows the
  account the record's **whole** history, and the confirmation says so. Nothing is moved or copied.
  Both actions set `linkedAt` / `linkedBy` ("Staff {label}, linked by hand" / "unlinked by hand");
  unlinking keeps the stamp. An archived record offers neither. Tests: `ClientLinkTest` and
  `ClientLinkSecurityTest`.
  **Contact numbers have one format and one matcher, `util/PhoneNumbers`** - do not write a second
  copy. A Philippine mobile is stored and shown as `0917 234 5678` (eleven digits, grouped 4-3-4);
  anything else keeps what was typed, cleaned of stray characters. Two numbers are the same phone
  when their `matchKey` (digits only, spaces / dashes / brackets ignored, `+63` read as `0`) is
  equal, so `09172345678`, `0917-234-5678` and `+639172345678` all match. The five DTOs that take a
  number (`ClientDto`, `TicketDto`, `AppointmentDto`, `CheckoutDto`, `ProfileDto`) share one
  `PhoneNumbers.PATTERN`. `ClientService` is where it is applied: `saveClient` / `updateClient` store
  the formatted form, `findAllByContactNumber` compares digits in Java and returns every match,
  **oldest first**, and `findOtherWithContactNumber` backs the shared-number notice on the client
  forms. `rnpc_clients.contact_number` is not unique. The by-hand
  SQL for existing rows is under "Database changes not in migrations".
  **The field formats itself as it is typed** via one shared script, `static/js/phone-format.js`,
  attached to any input carrying `data-phone-format` (client create/edit, walk-in ticket,
  appointment, checkout, profile) - never copy its logic into a template and never hardcode a field
  id. It mirrors `PhoneNumbers` (display only; the server still formats and validates, so if they
  disagree the server wins): 4-3-4 grouping for a number starting `09`, `+63` read as `0`, stray
  characters stripped, at most eleven digits, and anything it cannot recognise (a landline, a number
  still too short to tell) left as typed. It never blocks a key or clears the field, and it keeps the
  caret by counting digits before it, so mid-number edits do not jump to the end. Two deliberate
  details: a Backspace / Delete that only removes the space between groups removes the neighbouring
  digit instead (otherwise the reformat puts the space back and the key seems dead), and the
  "10-digit 9... gains its 0" rule is skipped while deleting so the leading 0 can still be edited. It
  leaves a `readOnly` field alone, because the profile page shows a masked value in one; that page's
  `maskPhone` hides digits 5-9 by digit position, since the stored number now contains spaces.
- **Typed contact details** - an order or appointment keeps the name, number, email and address the
  person typed (`entity/TypedContact`, embedded in `Order` and `Appointment`). Pages, lists and
  notifications read `getContact()`, **never `record.getClient()`'s details**: a booking is filed
  under whichever client its number matches, so the record can belong to someone else. A typed copy
  is used whole, blanks included, so a stored address never fills a gap; the client record is used
  only where there is no copy (older records, and after a removal). Admin screens add
  "Customer record: {name}" when the names differ (`getRecordNameIfDifferent()`) - never show that
  line to anyone else. Repairs carry no copy. Booking names and emails are limited to 255
  characters. Tests: `TypedContactTest`, `TypedContactRenderTest` and `BookingTypedContactTest`.
- **Legacy tickets** - `TicketController` (`/ticket`) is a separate, older print-a-ticket feature,
  unrelated to the support tickets above. Its create and print pages are covered under Walk-in
  tickets.

### Support tickets

`SupportController` is not annotated with a class-level `@RequestMapping`; every route carries its
full path, and customer and admin routes live side by side in the one class:

| Route | Who | Notes |
|---|---|---|
| `GET /support` | customer | Form + their own tickets. Signed-out → `redirect:/login`; **an admin is redirected to `/admin/support`**. `?all=true` shows every ticket instead of the latest 5 |
| `POST /support` | customer | An admin hitting this gets `403` - staff must not file tickets |
| `GET /admin/support` | admin | Full inbox. Non-admin → `redirect:/` |
| `GET /support/tickets/{id}` | either | `SupportTicketService.accessible(...)` scopes it - a customer can only open their own, an admin any |
| `GET /support/tickets/{id}/modal` | either | Returns `support/detail :: ticketDetail`, the same fragment the full page uses, for the notification modal |
| `POST /support/tickets/{id}/reply` | admin | `403` for anyone else |
| `GET /support/tickets/{ticketId}/attachments/{id}` | either | Streams the blob with `Content-Disposition: attachment`, `nosniff`, `no-store` |

Unlike most controllers here, the guards throw `ResponseStatusException` (401/403) rather than
redirecting - `requireSignedIn(...)`, plus `admin(...)` checks per route.

Three entities, all created by `ddl-auto=update` on first run:

- **`SupportTicket`** → `rnpc_support_tickets`, with index `idx_support_ticket_user` on `user_id`.
  `Long id`; `@ManyToOne User user`; `Topic topic` and `Status status` as `VARCHAR(32)`;
  `String message` as `TEXT`; `LocalDateTime createdAt` (not null) / `updatedAt` (nullable);
  `@Version Long version`. `getReference()` derives `SUP-%05d` from the id - it is **not** a
  column. `Topic` = ORDER, REPAIR, APPOINTMENT, WARRANTY, GENERAL; `Status` = OPEN, IN_PROGRESS,
  ANSWERED, CLOSED, each with a display label.
- **`SupportReply`** → `rnpc_support_replies`. `Long id`; `@ManyToOne SupportTicket ticket`;
  `@ManyToOne User author`; `String message` as `TEXT`; `LocalDateTime createdAt`. Replies are
  admin-only, so `author` is always a staff account.
- **`SupportAttachment`** → `rnpc_support_attachments`. `Long id`; `@ManyToOne SupportTicket
  ticket`; `filename`, `contentType`, `long size`; and `byte[] data` as
  `@Lob @Basic(fetch = LAZY) @Column(columnDefinition = "LONGBLOB")`. **Attachment bytes live in
  the database**, unlike every other upload in this app, which goes to `public/images/`.
  `SupportAttachmentRepository.Summary` is a projection (`id`, `filename`, `size`) so listing a
  ticket's attachments never loads the blobs - use it rather than fetching the entity.

`SupportTicketService` holds the rules: at most 5 files, 10 MB each; **magic-byte sniffing**
(`detectType`) accepts only PNG, JPEG and PDF, so the declared content type is never trusted;
filenames are stripped of paths and control characters and capped at 200 chars. `respond(...)`
compares `dto.getVersion()` against the ticket's `@Version` and rejects a stale edit, and refuses
to set ANSWERED without a reply body. Creating a ticket calls `notifyAdmin`, replying calls
`notifyCustomer`, both with `Notification.EntityType.SUPPORT_TICKET`.

`max-request-size` is 51MB, while `max-file-size` is 10MB, so that five full-size attachments fit
in one request. The form checks count and size in the browser; a request over the server's limits
never reaches this controller (see Upload size limits).

### Sales report

The page (`sales/salesReport.html`) is converted to `layout-app`, and its styling lives in
`static/css/sales-report.css` - it used to be a standalone Bootstrap page with ~700 lines of inline
`<style>`.

`SalesReportService` makes **one pass** over all orders and all repairs and buckets everything by
day into `SalesDayRow`. Beyond revenue it derives two things from that same pass, with no extra
query and no new entity:

- **Per-service breakdown** (`SalesServiceRow`: `name`, `source`, `revenue`, `count`, carried as a
  list on each day row). There is no service catalog in this app, so a "service" is derived: a
  **full build order is one line** (`Custom PC Build`, using `OrderService.isFullBuild`), a
  **parts-only order is one line per `OrderItem` category**, and a **repair is one line per
  `deviceType`**. **Invariant: service lines sum to exactly the same total as Orders Revenue +
  Repairs Revenue.** A build counted as both one build *and* eight components would break the card
  silently - keep that invariant if you extend this.
- **Outstanding balances**, which are deliberately *not* revenue: `unpaidRev`/`unpaidCount` for
  AWAITING_PAYMENT orders (owed to the shop, bucketed on `createdAt`) and `refundRev`/`refundCount`
  for cancelled orders whose `refundStatus` is still PENDING (owed by the shop, bucketed on
  `verifiedAt` since there is no `cancelledAt` column).

All of this lives on **`SalesDayRow`, not `SalesMonthRow`**, because the page's `filteredRows()`
re-aggregates from day rows for both the yearly and monthly views - one source of truth, so a month
can never disagree with the days inside it.

An order in `CANCELLATION_REQUESTED` is currently counted as neither revenue nor outstanding.

The page filters client-side over the whole payload; move it server-side once volume grows.

### Entities and tables

Almost every table is prefixed `rnpc_` (`rnpc_orders`, `rnpc_order_items`, `rnpc_repair_records`,
`rnpc_appointments`, `rnpc_clients`, `rnpc_notifications`, `rnpc_saved_builds`,
`rnpc_saved_build_items`, `rnpc_build_drafts`, `rnpc_support_tickets`, `rnpc_support_replies`,
`rnpc_support_attachments`, and one `rnpc_*_parts` table per category). The exception is `User`,
which maps to plain `users`, with a `Role` enum (`ADMIN`, `CUSTOMER`) stored via
`@Enumerated(EnumType.STRING)`.

`User.getEmployeeId()` returns the Google subject id, falling back to the internal `User.id` for an
account that has never signed in with Google. That's what `Order.verifiedByEmployeeId` and the
appointment equivalents record against; there is no separate HR/employee table.

## Templates and the design system

`fragments/layout-app.html` is the current shared shell, converted from an approved mockup. It
provides the `assets`, `scripts`, `sidebar(active, currentUsername, currentRole)`,
`topbar(currentUsername, currentRole, unreadNotifications, recentNotifications)`, `notifDetailModal`,
`app-styles` and `app-script` fragments. The sidebar renders a customer or staff menu off
`${navIsAdmin}`. Supporting fragments: `page-header`, `stat-card`, `appointment-ui`.

**On a phone (768px and below)** the menu button slides the sidebar over the page, and the top bar
hides the user's name so search can shrink. Both live only in `fragments/layout-app.html`
(`app-styles`, `app-script`): never give a page its own copy, or two scripts will toggle one button.
A new page on the shell needs the viewport tag, and a wide table needs a scrolling wrapper
(`.table-scroll` in `table-card-styles`). Guarded by `SlideOverMenuTest`, which runs no JavaScript,
so check the menu in a browser after changing it.

**In the icon strip** (wider than 768px, sidebar collapsed) a submenu opens as a pop-out beside its
icon, on its own `popout` class, so the accordion's `show` state is left for the full sidebar. It is
never open on page load (the current section's icon is highlighted instead), and it closes on a click
or focus elsewhere, Escape, scrolling the menu, resizing or expanding. Also only in
`fragments/layout-app.html`, and also untested by Maven: check it in a browser.
Each strip icon also gets its name as a hover tooltip (`title`), only while the strip is showing.

The brand mark is the image at `static/img/rn-pc-logo.png` (it used to be the letters "RN"), and
the shop name reads "RN PC", not "RNPC". The topbar avatar shows the uploaded profile photo when
`${hasProfilePhoto}` is true and otherwise the first letter of the shown name (see The name shown
for a person); `GlobalNavAttributes`
sets that flag for every page - see Profile photos.

Current nav layout, which is not symmetric between the two menus:

- **Customer:** Dashboard, Build a PC (accordion: Build a PC / My Builds), Orders, Appointment
  (accordion), Repairs, **Contact Support** (`/support`), My Profile.
- **Admin:** Dashboard, then Operations (Orders, Appointments accordion, Repairs, Tickets
  accordion), Inventory (Parts accordion, PC Builder), Customers, Reports (Sales Report), System
  (**My Profile**).
- **Support Tickets** (`/admin/support`) sits inside the admin **Tickets** accordion, alongside the
  legacy New Ticket / View Tickets entries - so that accordion mixes the support system and the
  legacy repair-intake system.
- **Notifications was removed from both sidebars.** It is still reachable at `/notification` via
  the topbar bell dropdown's "View All" (`notifications/notificationIndex.html`, on the shared
  layout, styled by `static/css/notifications.css`). That is on purpose - the owner decided the
  bell is the route, so don't add a sidebar entry. Don't assume a missing sidebar entry means a
  missing route.

**The migration to it is well past half done.** Converted: `dashboard.html`, `admin/dashboard.html`,
all five `appointments/`, both `orders/` index pages, `build/`, `repairs/repairIndex.html`,
`repairs/customerRepairIndex.html`, `repairs/repairEdit.html`, `repairs/repairCreate.html`,
`sales/salesReport.html`, `search/searchResults.html`,
`profile/profileEdit.html`, all three
`support/`, all three `clients/`, both `tickets/`, `notifications/notificationIndex.html`,
`orders/orderCheckout.html`, `orders/orderConfirmation.html`, and all 63 `products/` templates
(below). Still unconverted: `login/login.html`.
When converting a page, follow one that's already done rather than inventing a new structure.

**The order page** (`orderConfirmation.html`, `GET /order/{id}`) is the shared layout around the
`orderCard` fragment, which is also what `GET /order/{id}/modal` returns for every popup - the Orders
lists, dashboards, search and the bell - so a change to the card moves both. The page loads the same
stylesheets as the Orders page to look like that popup. "Request Receipt" is the page's own script.
Test: `OrderPageTest`.

**Checkout** (`orderCheckout.html`, styled by `static/css/checkout.css`) is reached only by `POST
/order/review`, and `/order/place` renders it again when the form has errors - both add the shell's
data through `OrderController.addPageShell`. Its form field names are the contract with
`/order/place`; `CheckoutPageTest` lists them. The Confirm Payment popup repeats what is about to be
sent - payment method, reference number and fulfilment ("Pickup at the shop", or "Delivery to:" the
address, red when none is entered) - so keep it in step with the form.
⚠️ **"Paid" fails closed.** It never sends the form itself. A small inline script right after the form
holds every submit and calls `window.openPaymentConfirmation`, which the popup script sets only once
the popup is built; if that is not there it shows "Couldn't load the confirmation step. Refresh the
page and try again." Only "Yes, I've Paid" sends (`form.submit()`). Keep the inline script free of
anything downloaded, or a blocked CDN would let a payment through unconfirmed.

`products/` holds 63 templates, all converted: 19 at the top level, 24 in `products/laptop/` and 20
in `products/cellphone/`.

- `allParts.html`; the 16 create and edit forms of the eight PC categories
  (`cpuCreateParts.html` / `cpuEditParts.html` and so on, all on `fragments/parts-form.html`, CPU
  being the reference pair); `laptopParts.html` and the 24 per-type laptop forms in
  `products/laptop/`; `cellphoneParts.html` and the 20 per-type cellphone forms in
  `products/cellphone/`.

Page-specific CSS goes in `static/css/<page>.css` (see `profile.css`, `sales-report.css`,
`support.css`, `parts.css`); shared tokens live in `theme.css`. **No inline `style` attributes** -
the converted pages use modifier classes, and SVG/`progress` attributes for genuinely dynamic bars.

`/order` is one controller method returning two templates: `orders/orderIndex.html` for customers
and `orders/adminOrderIndex.html` for admins. They share the shell, stat-card row, search box and
table structure but differ in stat semantics (Total Spent vs Revenue), columns (the admin adds
Customer and Verified at) and actions (the admin gets Mark Paid, Update Stage, Mark Refunded,
Approve/Deny Cancellation). Keep both in sync when changing shared behaviour.

### Thymeleaf gotchas already hit here

- **Avoid `T(...)` static calls in templates.** They caused a stale-class failure on the admin order
  page. Precompute in the controller and pass a map instead - that's why `buildStageLabels` and
  `stageOptionsByOrder` exist.
- `th:if` does **not** gate a `th:replace` on the same element - wrap it in a `th:block`.
- Keep a whole ternary inside one `${...}` and avoid escaped quotes in a branch; both have caused
  SpEL parse errors here.
- `card.html` / `table-card.html` / `empty-state.html` take content via cross-file `~{::#id}`
  fragment expressions, which is why several converted pages reproduce their classes directly
  instead of calling them.
- ⚠️ **`page-header::header`'s `actions` param only works with a `~{::#id}` source element in a
  *different* template.** A same-template self-reference (`actions=~{::#ticketActions}` plus a
  sibling `<div id="ticketActions" hidden>` in the same file) renders the source element **twice** -
  once where it's textually written, once at the actions slot - and both copies carry the source's
  own `hidden` attribute into their output (`th:replace` substitutes the *whole* calling tag with
  the target's own tag and attributes, not just its content), so both end up invisible. Confirmed in
  `build/buildPc.html` and again in `tickets/ticketPrint.html`: write the `rn-page-header`/
  `rn-page-header-text`/`rn-page-header-actions` markup directly instead of calling the fragment,
  reusing its CSS classes (and the `page-header-styles` fragment) without the broken param.

### The error page

`templates/error.html` (styles in `static/css/error.css`) is what an error reaching `/error` shows.
It is standalone on purpose - no `layout-app`, no database, nothing from the model beyond `status`
and `trace` - and because a popup can drop its markup into another page, every CSS rule is scoped to
an `error-` class. The trace block appears only when Spring supplies one, which is DevTools on a
developer's machine; the built jar shows no trace and no message.

⚠️ **Do not set `server.error.include-stacktrace=never`** in `application.properties`: it overrides
DevTools and removes the local traces. An upload over the multipart limits shows this page with
status 413 and "Nothing was saved" (see Upload size limits). Test: `ErrorPageRenderTest`.

## Uploads and static resources

Product, repair, order and appointment images are written by the services directly (no storage
abstraction) to `app.upload-directory`, by default `public/images/`, resolved **relative to the
process working directory** - i.e. the project root, not `src/main/resources/static`. Filenames are
timestamp-prefixed (`System.currentTimeMillis() + "_" + originalFilename`).

**A host that wipes its disk on redeploy** (Railway) needs one volume holding both kinds of upload:
mount it, say at `/data`, and set `APP_UPLOADDIRECTORY=/data/images` and
`APP_PROFILEPHOTODIRECTORY=/data/profile-photos`. Never mount it over `public/images/`, which holds
committed files. `StoredFiles` reads the upload folder first and then `public/images/`, so the payment
QR and committed part photos still show. A new service that writes an upload takes the same
`uploadDirectory` field and goes in `UploadDirectoryTest.SERVICES`; never write the folder name into
it.

Two deliberate exceptions: support-ticket attachments live in the database (above), and profile
photos, below.

`spring.servlet.multipart.max-file-size=10MB`, `max-request-size=51MB` (five support attachments
plus overhead).

### Upload size limits

Three layers, outermost first.

1. **In the browser**, `static/js/upload-limit.js` empties a file box as soon as a file over its
   limit is chosen and says why, so nothing typed is lost. The default is 10 MB (parts photos);
   `data-max-mb="5"` on receipts, client photos and repair photos; `data-own-size-check` on the two
   pages with a check of their own (support, profile photo). `layout-app :: scripts` loads it. A new
   upload box outside `products/` must say which it is, or `UploadLimitTemplatesTest` fails. Maven does not run
   the script, so check it in a browser after changing it.
2. **The app's own 5 MB rules** (`ImageUploadValidator`, `ProfilePhotoService`) answer with a form
   message. Parts photos have no size rule of their own.
3. **The multipart limits.** Spring refuses these before it picks a controller, so a handler inside
   a controller, or an advice limited to some packages, **never runs**. `config/UploadTooLargeAdvice`
   is deliberately unrestricted and shows `error.html` with status 413, not a redirect (checkout
   cannot be redirected back to). Tomcat must still read the rest of a refused upload for the browser
   to see that page: `server.tomcat.max-swallow-size=51MB`, the same as `max-request-size`, so a
   refused request is never read further than the largest accepted one. Past about 50 MB the
   connection is reset and the browser shows its own error. Test: `UploadTooLargeServerTest` (a real
   Tomcat, no database).

### Who may load an uploaded file

**Nothing under `public/images/` is a static resource** (batch S1). `WebConfig` has no resource
mapping for it, and `files/FileController` serves every file and decides who may have it.

| Route | Who | What |
|---|---|---|
| `GET /images/{name}` | anyone | parts photos and the shop's own files only |
| `GET /files/client/{id}/photo` | admin | client photo or ID |
| `GET /files/repair/{id}/photo` | admin, or the owning customer | repair photo |
| `GET /files/order/{id}/receipt` | admin, the owning customer, or the session that placed it | order receipt |
| `GET /files/appointment/{id}/receipt` | the same, for the booking | appointment receipt |

- **A refused file is a 404, never a 403**, the same as an unknown one.
- **`/images/` is an allow-list** (`files/PublicImages`), because every kind of upload shares one
  folder and the name does not say which kind it is: a name is public only if a parts record uses it
  or it is in `SHOP_FILES` (`maribank-qr.png`, the payment QR code), and no client, repair, order or
  appointment uses it. A leftover file no record points at is refused. No file was moved or renamed.
  ⚠️ **A new parts category must be added to `PublicImages.PART_QUERIES`** or its photos will not
  load, and a new kind of private upload to `PRIVATE_QUERIES`; `PublicImagesTest` fails if an entity
  with an `imageFileName` / `receiptFileName` field is in neither list.
- **Templates** link a private file by record id (`/files/...`), never by file name. The client and
  repair edit forms use `parts-form :: current-photo-at`; parts forms keep `current-photo`.
- **Content type** comes from the file's bytes (`files/StoredFiles`). Only pictures are shown inline;
  anything else is sent as a download (a receipt stored before receipts were screened may not be a
  picture). Private files carry `Cache-Control: private, no-store`.
- **Receipts are screened on upload** by the shared `util/ImageUploadValidator`, like client and repair
  photos (5 MB, PNG or JPEG by the bytes, 16 million pixels), on checkout, booking and the later
  "Upload Receipt". On the checkout and booking forms a refused one is an error on the receipt field
  with every other entry kept, checked before the client is found or created; on the later upload it
  is a `receiptError` banner on the list it returns to. Nothing is written and an earlier receipt is
  kept; receipts already stored are not re-checked. A file over the 10 MB multipart cap is covered
  under Upload size limits. Tests: `ReceiptUploadValidationTest`, `ReceiptScreeningServiceTest`.
- **Who owns what** is one class, `util/RecordAccess`, used by these routes and by the record pages:
  **`GET /order/{id}` and `GET /appointment/{id}` are admin-or-owner too**, with a 404 for everyone
  else. A guest has no account, so placing an order or booking remembers the id in the HTTP session
  and that session can see the page and its receipt. A repair photo is refused to its owner while the
  repair is still hidden from them (`RepairRecord.isVisibleToCustomer()`).
- ⚠️ `public/images/*` is gitignored except for the files `.gitignore` negates, but uploads committed
  before that rule are still tracked in git.

Tests (context-free): `FileControllerTest`, `FilesSecurityTest`, `PublicImagesTest` and
`PlacedRecordAccessTest`.

### Payment QR codes

Checkout and appointment booking show a QR for the selected payment method.
`static/js/payment-qr.js` is the one list of which method gets which code and what the line under it
says. Today all four methods share the Maribank account's InstaPay code
(`public/images/maribank-qr.png`), and the
line says it pays the Maribank account and can be scanned from GCash, BPI, RCBC or any InstaPay app.
To give a method its own code: put the real image in `public/images/`, add the file name to
`PublicImages.SHOP_FILES` and a `!public/images/...` line to `.gitignore`, then point the method at
it in `payment-qr.js`. Never label a code as another bank's account. `PublicImagesTest` fails if the
list names a file that is missing or not public.

**Only a live site shows it.** `app.payments.live` (env `APP_PAYMENTS_LIVE`) is false unless set, and
only production sets it: UAT and local leave it off (to see the real code on your own machine, set
it in `application-secrets.properties`). While off, `StoredFiles` answers every file in
`SHOP_FILES`, wherever it is stored, with `resources/payments/test-site-qr.png`, and
`fragments/test-site :: notice` shows on every screen that asks for payment or a receipt. A new such
screen must include that notice (`CheckoutPageTest` lists them); a page with no `paymentsLive`
attribute counts as not live. Tests: `PaymentCodeTest` and `CheckoutPageTest`.

### The name shown for a person

One order everywhere (batch S1): **full name, then the Google first name, then the username**. It
lives in `User.getDisplayName(googleFirstName)`; `util/DisplayNames.of(user, authentication)` supplies
the Google first name of the signed-in person. For someone else's account (the support inbox) use
`user.getDisplayName()` - their Google first name is not stored. The topbar prints
`navDisplayName` from `GlobalNavAttributes`, never the username. **`currentUsername` still holds the
username on most pages, on purpose**: the order and appointment templates compare it to decide what a
customer owns, so do not put a display name in it there. "Signed by" labels
(`User.getEmployeeLabel(googleFirstName)`) follow the same order and are stored when the action
happens. The Customer details "Sign-in account" row deliberately shows the email.
Tests: `DisplayNamesTest`, `DisplayNameControllersTest` and `DisplayNameRenderTest`.

### Profile photos

`ProfilePhotoService` stores **exactly one PNG per user**, named after the account id:
`./private/profile-photos/<userId>.png`. The directory is gitignored (`/private/profile-photos/`)
and the path is overridable with `app.profile-photo-directory`, which is what you'd point at a
mounted volume for a multi-instance deploy - the default is relative to the working directory, so
it is **not** shared between instances.

The upload is never stored as received. `save(...)` rejects anything over 5 MB, decodes it with
`ImageIO`, requires the detected format to be `png` or `jpeg` (the declared content type is not
trusted), rejects images over 16 million pixels, then **re-encodes to PNG** and writes via a temp
file plus an atomic move. That re-encode is the point: the original filename and all EXIF are
discarded, so nothing the user supplied is ever served back.

Reading goes through `GET /profile/photo` on `ProfileController`, which serves the signed-in user's
own photo as `image/png` with `Cache-Control: no-store` and `X-Content-Type-Options: nosniff`.
There is no route to fetch another account's photo.

`ProfileController` also answers `GET /profile` as an alias for `/profile/edit`.

**`hasProfilePhoto` is a `@ModelAttribute` on `GlobalNavAttributes`**, not something each controller
sets itself - it used to be set only by `ProfileController`'s own `profileModel(...)`, which meant
`layout-app`'s topbar avatar showed the uploaded photo only on the profile page and fell back to the
initial everywhere else. `GlobalNavAttributes` computes it from `Authentication` the same way it
already did `navAuthenticated`/`navIsAdmin`: look up the `User` by username, then
`ProfilePhotoService.exists(userId)`; false for anyone signed out or with no stored photo.
`ProfileController` still sets its own copy in `profileModel(...)` (it already has the `User` loaded
there), and that value wins - Spring keeps the last write to a `Model` key - but no other controller
has to.

## Open items (not yet fixed)

Found and deliberately left for their own batches. Do not fix one as a side effect of other work.

- **`/computer` searches only brand and model**, while the removed list pages searched every column
  (the socket on CPUs, the efficiency rating on PSUs). Worth adding to `/computer` later.
- **Still cramped on a phone.** The PC builder's banner and step bar don't fit at 375px.
  `static/index.html` is on the old layout and has no viewport tag, and neither does `/preview`.
- **Mark Paid doesn't check the order's status.** `OrderService.markAsPaid` will set any order PAID, so
  an old tab can revive a cancelled order, or silently drop a pending cancellation request.

## Known dead code

- `UserService.getRedirectUrl` hardcodes `http://localhost:9090/...` and has **no callers**.
- `CustomOAuth2UserService` never fires while Google is the only provider.
- The `mssql-jdbc` dependency in `pom.xml` is unused.

## Root-level `.txt` files

`Controller.txt`, `Dto.txt`, `Models.txt`, `create.txt`, `edit.txt`, `index.txt`, `repository.txt`
at the repo root are working/reference notes, not part of the build (no `src/` file depends on
them). `gpt/` holds design mockups the recent UI work is built from - also not part of the build.
