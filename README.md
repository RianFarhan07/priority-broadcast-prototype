# Priority Broadcast

A single-page Java and PrimeFaces prototype. You pick customers, write a message and press
**Start Priority Broadcast**. The server sends the messages one by one through a mock external API
(1–2 seconds per call, 10% of calls fail) on a background thread, while the page shows live progress
through AJAX polling, without any full page reload.

The answers to the challenge questions (architecture, scalability, resilience) are in
[ANSWERS.md](ANSWERS.md) (written in Indonesian).

## Contents

- [Run it](#run-it)
- [Configuration](#configuration)
- [Requirements and where they are implemented](#requirements-and-where-they-are-implemented)
- [Design notes](#design-notes)
- [Testing](#testing)
- [Assumptions](#assumptions)
- [Limitations](#limitations)
- [Project structure](#project-structure)
- [Versions](#versions)

## Run it

Either way, the application is at **http://localhost:8080/priority-broadcast/**.

### With Docker (recommended)

Needs only Docker with Compose v2.

```bash
docker compose up --build
```

The first build downloads the Maven and WildFly images (more than 1 GB) and runs the unit tests.
Stop with `Ctrl+C`, then `docker compose down`.

### Without Docker

Needs JDK 17 or newer, with `JAVA_HOME` pointing to it. Maven is not needed: the Maven Wrapper
downloads it.

```bash
./mvnw wildfly:run          # Linux, macOS
.\mvnw.cmd wildfly:run      # Windows
```

This builds the WAR, then downloads and starts WildFly. The first run takes a few minutes and needs
several hundred MB of free disk space. Stop with `Ctrl+C`.

## Configuration

The mock gateway is configured with environment variables. An invalid value is replaced by the
default and logged as a warning.

| Variable | Default | Valid values |
|---|---|---|
| `BROADCAST_FAILURE_RATE` | `0.10` | `0` to `1`, the chance that one call fails |
| `BROADCAST_MIN_DELAY_MS` | `1000` | `0` or more, not above the maximum |
| `BROADCAST_MAX_DELAY_MS` | `2000` | `0` or more |

If the minimum is above the maximum, both delays fall back to their defaults.

Set them in the shell before starting, for example to see more failures:

```bash
BROADCAST_FAILURE_RATE=0.5 docker compose up --build        # bash
```

```powershell
$env:BROADCAST_FAILURE_RATE = "0.5"; docker compose up --build   # PowerShell
```

You can also edit the `environment:` section of `docker-compose.yml`.

## Requirements and where they are implemented

| Requirement from the challenge | Implementation |
|---|---|
| Single page `broadcast.xhtml` | [broadcast.xhtml](src/main/webapp/broadcast.xhtml), set as the welcome file |
| `p:dataTable` with 10 mock customers (Name, Phone Number, Status) | `p:dataTable` with checkbox selection; data in [CustomerRepository](src/main/java/com/example/broadcast/model/CustomerRepository.java) |
| `p:commandButton` "Start Priority Broadcast" | `startButton` in the page, action `BroadcastPage.start()` |
| Real-time progress indicator | `p:progressBar`, a summary line and a status per row, refreshed by `p:poll` every second |
| Triggered by AJAX, no full page refresh | `p:commandButton` and `p:poll` only send partial requests |
| Mock external API, 1–2 s random delay | [MockMessagingGateway](src/main/java/com/example/broadcast/integration/MockMessagingGateway.java) |
| 10% failure rate, status becomes Failed | Same class; [BroadcastService](src/main/java/com/example/broadcast/service/BroadcastService.java) records `FAILED` |
| Background thread, UI not blocked | `ManagedExecutorService`; the Start request returns right away |
| Appropriate JSF scope | [BroadcastPage](src/main/java/com/example/broadcast/web/BroadcastPage.java) is `@ViewScoped`, [BroadcastRegistry](src/main/java/com/example/broadcast/service/BroadcastRegistry.java) is `@SessionScoped` |
| Correct `process` and `update` | See [the table below](#process-and-update) |
| Thread safety | See [Thread safety](#thread-safety) |
| Separation of UI, business logic and integration | Packages `web`, `service`, `integration`, `model` |
| Run instructions | This file |
| Challenge questions | [ANSWERS.md](ANSWERS.md) (in Indonesian) |

## Design notes

### Flow

```
Browser ── AJAX Start ──▶ BroadcastPage ──▶ BroadcastRegistry.tryStart
                                                    │
                                                    ▼
                                            BroadcastService.start ──▶ managed executor thread
                                                    │                          │
                                                    ▼                          ▼
Browser ◀── partial response ──  snapshot ◀──  BroadcastJob  ◀── status ── MessagingGateway.send
        ── AJAX poll (1 s) ───▶
```

### Threading model

- **One background task per broadcast**, which sends the messages one after another. Messages go out
  in table order, there is only one writer, and a run of 10 takes 10–20 seconds. One thread per
  recipient would add nothing here and would not scale.
- **The thread belongs to the server**: the task runs on WildFly's default
  `ManagedExecutorService`. The application never creates threads or thread pools itself.
- **`executor.execute()`** rather than `@Asynchronous` keeps the source of the thread visible and
  lets the service be unit tested with a plain `Executor`.
- **A broadcast always ends.** A failed call fails only its own message. `finish()` runs in a
  `finally` block and marks anything not yet done as `FAILED`, including after an interrupt or an
  unexpected `Error`.

Message states:

```
PENDING ──▶ SENDING ──▶ SENT
   │           │
   └───────────┴──────▶ FAILED
```

### Thread safety

| Shared data | Written by | Read by | Protection |
|---|---|---|---|
| Statuses and `finished` flag in `BroadcastJob` | the worker | web requests | all methods `synchronized`; readers get an immutable `BroadcastSnapshot` |
| Current job in `BroadcastRegistry` | Start requests | all requests of the session | `synchronized`, so check-then-start is atomic |
| Fields of `BroadcastPage` | requests of one tab | requests of one tab | never given to the worker |
| Customer list, gateway settings | nobody | everyone | immutable list, `final` fields |

- The worker never touches `FacesContext`, a JSF component, or a view or session scoped bean. The only
  way data reaches the browser is a poll request reading a snapshot.
- Each request takes **one** snapshot and all getters read it, so the progress bar, the summary and
  the table cannot show different moments.
- Lock order is always registry, then job. The worker takes only the job lock, so there is no
  deadlock.

### Scopes

- **`@ViewScoped` for the page:** the message and the selected rows belong to one tab.
- **`@SessionScoped` for the registry:** the running broadcast belongs to the browser session. It
  survives a refresh, and a second tab cannot start another one; instead it shows the running one.
- Not `@ApplicationScoped` (users would see each other's broadcast) and not `@RequestScoped`
  (progress would be lost on every poll).

### `process` and `update`

A JSF AJAX request goes through Restore View, Apply Request Values, Process Validations, Update Model
Values, Invoke Application and Render Response. `process` says which components take part in the
middle phases; `update` says which components are rendered and sent back.

| Component | `process` | `update` | Why |
|---|---|---|---|
| `startButton` | `@this messageInput customerTable` | `messages broadcastPanel pollContainer` | Only the message and the selection are submitted. If validation fails, the action is skipped and `messages` shows why. On success the panel is re-rendered locked and the poll is re-created with `autoStart="true"`. |
| `poller` | `@this` | `broadcastPanel` | A poll never submits inputs, so it cannot overwrite or validate them. It does not update itself, so its timer is not re-created every second. |

Polling starts when the page or `pollContainer` is rendered while a broadcast is running, and stops
by itself: after each `refresh()` PrimeFaces evaluates `stop` and ends the timer once the broadcast
is finished.

### PrimeFaces components used

| Component | Notable settings |
|---|---|
| `p:dataTable` | `selection` bound to a list, `rowKey`, `p:column selectionBox="true"`; `selectionRowMode="none"` so that clicking a row does not clear the other checkboxes; `selectionDisabled` while running |
| `p:inputTextarea` | `required`, `maxlength="500"` (also enforced by the component on the server) |
| `p:commandButton` | AJAX by default; narrow `process` and `update`; disabled while running |
| `p:progressBar` | static value re-rendered by the poll, `labelTemplate="{value}%"` |
| `p:poll` | `interval="1"`, `autoStart`, `stop`, `listener` |
| `p:tag` | coloured status: neutral, blue, green, red |
| `p:messages` | validation errors and the "already running" notice |

## Testing

### Unit tests

```bash
./mvnw test          # Linux, macOS
.\mvnw.cmd test      # Windows
```

The tests need no server and finish in a few seconds. They cover the mock gateway and its
configuration, the job state machine, snapshot consistency under concurrent writes, the worker
(failures, errors, interrupts, order, non-blocking start) and the atomic start in the registry.

The web layer (`BroadcastPage` and the XHTML) has no automated tests; use the checklist below.

### Manual checklist

| # | Steps | Expected |
|---|---|---|
| 1 | From a clean clone, run `docker compose up --build` | The application opens at the URL above |
| 2 | Open the page | 10 customers, all ticked, status `—`, a sample message |
| 3 | Open DevTools → Network, press Start | Only XHR requests, no new document request, no flicker |
| 4 | While it runs, scroll and look at the Start request time | Start finishes in under 1 s; a fast poll about every second; the page stays usable |
| 5 | Watch until the end | One `SENDING` row moves down the table; progress reaches 100% |
| 6 | Check the result | processed = total = sent + failed; nothing `PENDING` or `SENDING`; unticked customers stay `—` |
| 7 | Try to press Start again while running; open a second tab and press Start there | The button is disabled. A tab opened before the run shows a notice and follows the progress; the log shows only one batch. (A tab opened during the run shows the progress directly, with the button disabled.) |
| 8 | Run with `BROADCAST_FAILURE_RATE=0.5`, then `0` | Many `FAILED`, then all `SENT` |
| 9 | After the end, check Network and the server log | No more poll requests; the log says "Broadcast finished" |
| 10 | Clear the message; then untick every customer | A validation error each time; nothing starts |
| 11 | Refresh during a run, and again after it | Progress continues; the last result stays |

To test step 7 with the notice, open the second tab **before** pressing Start in the first one.

## Assumptions

- "Priority" is treated as the name of the feature. Messages are sent in **table row order**, not in
  the order in which boxes were ticked.
- The **Status** column is the delivery status of the message to that customer. Customers who were
  not selected show `—`.
- The 10% failure rate is a random chance **per call**, so one batch can have no failure, one, or
  several.
- There is one active broadcast per **browser session**. Other tabs of the same browser follow it.
- The last result stays on screen until the next Start. Starting again resends to the ticked
  customers.
- Failure rate and delays are configurable, with the values from the challenge as defaults.

## Limitations

This is a prototype, deliberately kept small.

- Everything is **in memory**: a server restart or an expired session loses the broadcast state.
  After the session has expired, reload the page.
- **Duplicate sends across users or browsers are not prevented**; that needs shared storage.
- No database, authentication, retries, rate limiting, cancel button or real provider integration.
- One sequential worker per broadcast is right for 10 recipients, not for 50,000. See
  [ANSWERS.md](ANSWERS.md).
- Each poll re-renders the whole panel, so a text selection inside it is lost while a broadcast runs.
- The "already running" notice stays until it is closed or the next Start.
- `jakarta.faces.PROJECT_STAGE` is `Development`.

## Project structure

```
src/main/java/com/example/broadcast/
├─ web/          BroadcastPage                      UI state and actions
├─ service/      BroadcastService                   background worker
│                BroadcastRegistry                  one broadcast per session
│                BroadcastJob, BroadcastSnapshot    thread-safe state and its copy
├─ integration/  MessagingGateway                   contract of the external API
│                MockMessagingGateway (+ producer)  simulated provider
└─ model/        Customer, DeliveryStatus, CustomerRepository
src/main/webapp/  broadcast.xhtml, WEB-INF/web.xml
src/test/java/    unit tests
```

Dependencies point one way: `web → service → integration`, and every layer may use `model`.
Only `web` knows about JSF.

## Versions

| Item | Version |
|---|---|
| Java language level | 17 (the Docker image runs on JDK 21) |
| WildFly | 42.0.1.Final (`quay.io/wildfly/wildfly:42.0.1.Final-jdk21`) |
| Jakarta EE API | 11.0.0 (`provided`) |
| Jakarta Faces implementation | Mojarra 4.1 (part of WildFly) |
| PrimeFaces | 16.0.4 (no classifier) |
| JUnit Jupiter | 5.14.5 |
| Apache Maven (wrapper and build image) | 3.9.16, Maven Wrapper 3.3.4 |
| wildfly-maven-plugin | 6.2.1.Final |
