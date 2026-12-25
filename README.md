# Trackyard

[![Tests](https://github.com/abhishek-k11/trackyard/actions/workflows/ci.yml/badge.svg)](https://github.com/abhishek-k11/trackyard/actions/workflows/ci.yml)

A distributed job engine, named after the yard where trains are sorted and sent down the right track. Apps hand it slow work through an API, and a pool of workers runs that work reliably, even when a worker crashes halfway.

Jobs can run alone or as steps of a workflow, in order or side by side. The queue is built from scratch on PostgreSQL, with no scheduler library.

A web dashboard shows everything live, and has a visual builder where you draw workflows like a transit map.

[![Watch the demo: a worker is killed, and the job survives](docs/thumbnail.png)](docs/demo.mp4)

The demo takes one minute and has no sound. A real worker process is killed, and only the waiting is sped up.

![The front page, where you can crash a worker and watch its job survive](docs/home.png)

![The overview, with finished and failed jobs, schedules and the latest runs](docs/overview.png)

![A workflow run, with a map of its steps and a timeline](docs/run.png)

- **Survives crashes.** If a worker dies, another one takes over its jobs within about 25 seconds.
- **Fast.** 7,566 jobs per second on a laptop with 4 workers, and each job ran exactly once ([load test](#load-test)).
- **Workflows** with parallel steps, schedules, retries, and steps that use each other's results.
- **Run history and live logs.** See at a glance which workflow often fails, and what a job is doing right now.
- **Alerts** in Slack or by email when a workflow fails.
- **AI help (optional)** that explains why a job failed and what to do.
- **Real steps included:** web requests, adding up tables, writing text and sending email. Your own are one small class.
- **Live dashboard** in dark or light, with accounts, teams and API keys.
- **Tested** against a real PostgreSQL on every push, with metrics and alerts for Prometheus and Grafana.

**Stack:** Java 25, Spring Boot 4.2, PostgreSQL 19, Flyway, Angular 22, Tailwind CSS 4, Foblex Flow, Prometheus, Grafana, k6, Docker

## Run it

You only need Docker Desktop.

```powershell
docker compose up --build
```

This starts the database, the API with the dashboard, and two workers. The first build downloads libraries, so it takes a few minutes.

Then open **http://localhost:8080** and create an account. The front page also has a small simulation where you can crash a worker. The first person to sign up owns everything that was made before accounts existed. Everyone after that gets a team of their own, unless they use an invite link.

Press **Add the examples** on the first page, then run one and watch each step change colour. Under **Workflows** you can also draw your own.

## Try the API (PowerShell)

Create an API key on the **Team** page, then use it here:

```powershell
$headers = @{ Authorization = "Bearer PASTE-YOUR-KEY" }
```

Add a job, then look at it:

```powershell
$job = Invoke-RestMethod http://localhost:8080/api/jobs -Headers $headers -Method Post -ContentType application/json -Body '{"type":"demo.sleep","payload":{"seconds":5}}'
Invoke-RestMethod "http://localhost:8080/api/jobs/$($job.id)" -Headers $headers
```

**Retries:** this job fails twice, then works. It takes about 40 seconds (waits of 10 and 30).

```powershell
Invoke-RestMethod http://localhost:8080/api/jobs -Headers $headers -Method Post -ContentType application/json -Body '{"type":"demo.flaky","payload":{"failures":2}}'
```

**Crash recovery:** start a 60-second job and kill the worker that has it.

```powershell
$job = Invoke-RestMethod http://localhost:8080/api/jobs -Headers $headers -Method Post -ContentType application/json -Body '{"type":"demo.sleep","payload":{"seconds":60}}'
Start-Sleep 2
$worker = (Invoke-RestMethod "http://localhost:8080/api/jobs/$($job.id)" -Headers $headers).lockedBy
docker kill ($worker.Split('-')[0])
```

Within about 25 seconds the other worker logs `Recovered job` and starts it again. Bring the killed worker back with `docker compose up -d`.

**Workflows:** `b` and `c` run side by side after `a`, and `d` waits for both.

```powershell
$body = @'
{"name": "diamond", "steps": [
  {"name": "a", "type": "demo.sleep", "payload": {"seconds": 3}},
  {"name": "b", "type": "demo.sleep", "payload": {"seconds": 5}, "dependsOn": ["a"]},
  {"name": "c", "type": "demo.flaky", "payload": {"failures": 1}, "dependsOn": ["a"]},
  {"name": "d", "type": "demo.sleep", "payload": {"seconds": 1}, "dependsOn": ["b", "c"]}
]}
'@
$workflow = Invoke-RestMethod http://localhost:8080/api/workflows -Headers $headers -Method Post -ContentType application/json -Body $body
$run = Invoke-RestMethod "http://localhost:8080/api/workflows/$($workflow.id)/runs" -Headers $headers -Method Post
(Invoke-RestMethod "http://localhost:8080/api/runs/$($run.id)" -Headers $headers).steps | Format-Table name, status, attempts
```

Repeat the last line to watch it move.

## Workflows

![The builder, where you draw a workflow](docs/builder.png)

![The list of workflows, with a bar for each of the latest runs](docs/workflows.png)

These job types come with it. The dashboard has a form for each, so you only need the JSON for the API.

| Type | What it does |
|---|---|
| `http.request` | Calls a web address and returns the answer |
| `table.summary` | Counts, totals and averages of a table, also per group. Takes CSV text or a list from a web request |
| `text.write` | Writes a message or report from earlier results |
| `email.send` | Sends an email, once an [email server](#email-optional) is set |
| `demo.sleep` | Waits |
| `demo.flaky` | Fails on purpose, to practise with retries |

**Web requests** look like this:

```json
{"method": "POST", "url": "https://example.com/api/orders", "headers": {"X-Shop": "7"}, "body": {"item": 42}}
```

Answers such as 500 or 429 are tried again, and answers such as 404 fail at once. Every call sends the job's id as `Idempotency-Key`. Addresses inside your own network are refused, unless you set `TRACKYARD_HTTP_ALLOW_PRIVATE=true`. Headers are stored with the job and everyone in the team can read them, so be careful with secrets.

**Use the result of an earlier step** by writing its name between double braces. `{{Fetch order}}` is the whole result, and `{{Fetch order.body.items.0}}` is a part of it.

**Start by itself** at set times. Pick one in the builder, or send a cron schedule to the API: `"schedule": {"cron": "0 9 * * 1-5", "zone": "Asia/Kolkata"}`. A time is skipped while the last run is still going.

## API

Every request needs a login or an API key, and only reaches the data of its own team.

| Request | What it does |
|---|---|
| `POST /api/jobs` | Adds a job |
| `GET /api/jobs?status=DEAD&type=demo.flaky&limit=50` | Lists jobs, newest first |
| `GET /api/jobs/{id}` | Shows one job |
| `GET /api/jobs/{id}/log` | Shows what the job wrote while it worked |
| `POST /api/jobs/{id}/retry` | Runs a dead job again |
| `POST /api/jobs/{id}/cancel` | Stops a job that isn't finished |
| `POST /api/jobs/{id}/explain` | Explains a failed job with AI, if there is a key |
| `GET /api/stats` | Counts jobs by status |
| `GET /api/activity?period=day` | Counts what finished in the last hour or day |
| `POST /api/workflows` | Saves a workflow |
| `GET /api/workflows` | Lists workflows |
| `GET /api/workflows/{id}` | Shows one workflow |
| `PUT /api/workflows/{id}` | Changes a workflow. Runs that already started are not affected |
| `DELETE /api/workflows/{id}` | Deletes a workflow and all its runs |
| `POST /api/workflows/{id}/runs` | Starts a run |
| `GET /api/workflows/{id}/runs` | Lists its runs, newest first |
| `GET /api/runs/latest?each=20` | Shows the newest runs of each workflow (default 1, up to 20) |
| `GET /api/runs/{id}` | Shows a run with every step and its result |
| `POST /api/runs/{id}/cancel` | Stops a run |
| `GET /api/job-types` | Lists the job types you can use |
| `GET /api/events` | Sends a `change` event whenever one of the team's jobs changes (Server-Sent Events) |
| `GET /api/auth/options`, `POST /api/auth/demo` | Says if demos are on, and starts one (no login needed) |
| `GET /api/team` | Lists members and API keys |
| `POST /api/team/keys`, `DELETE /api/team/keys/{id}` | Creates and deletes API keys (owner only) |
| `GET /api/team/alerts`, `PUT /api/team/alerts` | Shows and changes who gets alerts (owner only) |
| `POST /api/team/alerts/test` | Sends a test alert (owner only) |
| `POST /api/team/invites`, `DELETE /api/team/members/{id}` | Invites and removes people (owner only) |

Fields for a new job. Only `type` is required.

| Field | Meaning |
|---|---|
| `type` | Which handler runs it |
| `payload` | Any JSON for the handler |
| `priority` | Higher goes first (default 0) |
| `maxAttempts` | 1 to 20 (default 4) |
| `runAt` | Don't start before this time, such as `2027-01-01T09:00:00Z` |
| `idempotencyKey` | Sending the same key again returns the first job instead of adding another |

## How it works

![A worker is killed in the middle of a job, and another one takes over and finishes it](docs/crash.gif)

```
        add                  claim, heartbeat, save result
App ---------> API ---> PostgreSQL <------------------ Workers (1, 2, 3...)
```

A job moves `PENDING` → `RUNNING` → `COMPLETED`. A failed job goes back to `PENDING` with a longer wait each time, and to `DEAD` when it runs out of attempts.

| Problem | Answer | Where |
|---|---|---|
| Two steps finish at the same moment | Updates to one run take turns, so the step after them always starts, once | `JobRepository.lockRun` |
| Two workers want the same job | `FOR UPDATE SKIP LOCKED` lets only one have it | `JobRepository.claim` |
| PostgreSQL may run a subquery with `LIMIT` once per row, so a worker that asked for 3 jobs could get 50 | The jobs are chosen in a `MATERIALIZED` query, which runs once. A test forces the bad query plan | `JobRepository.claim`, `JobEngineTest` |
| A worker crashes | Workers send a heartbeat every 5 seconds. After 20 seconds of silence, another worker takes the job back | `JobRepository.recoverAbandoned` |
| A worker that only seemed dead comes back | Each run is identified by worker and attempt number, so an old run can't overwrite a newer one | `JobRepository.STILL_MINE` |
| Dashboards and idle workers must react at once, but they are separate processes | `JobNews` sends `NOTIFY`, and `NewsListener` hears it. Dashboards get it through Server-Sent Events | `JobNews`, `ChangeFeed` |
| `NOTIFY` in every transaction makes all commits wait in one line | The news is sent separately, in groups, at most 20 times a second | `JobNews` |
| One team must never see another's data | The team comes from the login, never from the request, and every query filters by it | `Caller`, `TeamTest` |
| Another website sends a request with your cookie | Changes need a CSRF token that other sites can't read | `SecurityConfig` |
| Someone reads the database | Passwords use bcrypt. Sessions, API keys, invites and reset links are stored only as hashes | `Secrets` |
| Someone tests which emails have an account | Asking for a reset link always gives the same answer, equally fast | `AuthController.forgot` |
| An alert must not get lost when a worker crashes, or when Slack is down | It is an ordinary job, added in the same transaction that marks the run as failed. So it also gets the retries | `JobRepository.updateRun`, `AlertHandler` |
| Jobs that log a lot would slow down, and an interrupted one could break its database connection | Lines are collected in memory, and one thread saves them in groups, at most 5 times a second | `JobLogs` |
| Is it healthy, and since when not? | Workers measure waiting time, run time and outcomes. Alerts watch the queue | `JobMetrics`, `QueueMetrics` |
| Several workers see that a schedule is due | One of them locks the workflow, starts it and sets the next time in one transaction | `WorkflowRepository.startNextDue` |
| Users make a worker call private machines | The address is looked up first, private ones are refused, and redirects aren't followed | `HttpHandler.checkAddress` |
| Finished jobs fill up the database | They are deleted after 30 days, in small batches | `Cleanup` |
| Job data may hold secrets, and error text may try to trick the AI | Secrets are hidden before anything is sent. The answer is only shown as text, and nothing acts on it | `Redactor`, `FailureHelper` |
| A job hangs | It's interrupted after 10 minutes | `Worker.heartbeat` |
| A worker is stopped for a deploy | It finishes its jobs or hands them back | `Worker.stop` |

**Workflow steps are ordinary jobs**, so they get the same retries and crash recovery. If a step ends up `DEAD`, the steps after it are `CANCELLED`, other branches still finish, and the run is `FAILED`. Retrying the dead job continues the run from there.

**Jobs run at least once, not exactly once.** If a worker crashes after doing the work but before saving the result, the job runs again. Handlers must be safe to repeat.

## AI help with failures (optional)

Trackyard works fully without this. With an API key, a failed job gets the button **Explain with AI**, which says what went wrong, the likely cause and what to do.

1. Create a key in the [Claude Console](https://platform.claude.com). It needs credit on the account.
2. Make a file named `.env` next to `docker-compose.yml`, or open the one you have, and add this line. Git ignores the file. On a server, use `deploy/.env` instead.
   ```
   TRACKYARD_AI_KEY=your-key
   ```
3. Start again: `docker compose up -d`, or `bash deploy/install.sh` on a server.

It sends the error and the payload of that one job to Anthropic, and only when someone presses the button. Values that look like passwords or keys are hidden first, but it can't recognise every secret. Answers are saved, so asking again is free. It uses Claude Haiku 5.5, and `TRACKYARD_AI_MODEL` picks another model.

## Alerts

On the **Team** page, the owner can enter a Slack address or email addresses. When a run of a workflow fails, they get a message with the steps that failed, the errors and a link. Every failed run sends one, and **Send a test** shows at once whether it works.

- **Slack:** make an [incoming webhook](https://docs.slack.dev/messaging/sending-messages-using-incoming-webhooks) and paste its address. It is stored in the database as it is, because it has to be used, but the API never shows it again.
- **Email:** needs an [email server](#email-optional).

## Email (optional)

With an email server, workflows can send emails, alerts can arrive by email, and people can reset a forgotten password. Add these lines to the file `.env` next to `docker-compose.yml` (on a server: `deploy/.env`), then start again:

```
TRACKYARD_EMAIL_HOST=smtp.example.com
TRACKYARD_EMAIL_USER=you@example.com
TRACKYARD_EMAIL_PASSWORD=your-password
```

`TRACKYARD_EMAIL_PORT` (587) and `TRACKYARD_EMAIL_FROM` (the user) can be changed too. For Gmail, use `smtp.gmail.com` with an app password, not your normal one.

## Add your own job type

```java
@Component
public class SendEmailHandler implements JobHandler {

    @Override
    public String type() {
        return "email.send";
    }

    @Override
    public Object run(Job job, JobLog log) throws Exception {
        log.write("Sending to 3 people"); // shown live on the dashboard
        // do the work; throw an exception if it fails
        return Map.of("sent", true); // later steps can use this, or return null
    }
}
```

## Develop

With JDK 25 and Maven installed, run only the database in Docker:

```powershell
docker compose up -d db
mvn spring-boot:run
```

For the dashboard, use Node.js 24 or newer. It runs on http://localhost:4200 and reloads when you change the code:

```powershell
cd web
npm install
npm start
```

Run the tests with `mvn test`. They start their own PostgreSQL, so Docker must be running.

## Load test

```powershell
docker compose build
powershell -ExecutionPolicy Bypass -File loadtest\run.ps1
```

**Results** on a laptop with an Intel i7-11800H, with 20,000 empty jobs per round. "Before" is with `NOTIFY` in every transaction, "after" is with grouped news (`JobNews`).

| | Before | After |
|---|---|---|
| 1 worker, jobs finished per second | 1,813 | 3,842 |
| 2 workers | 1,930 | 5,920 |
| 4 workers | 1,874 | 7,566 |
| Waiting time before a job starts, median | 251 ms | 26 ms |
| Waiting time, 99% start within | 499 ms | 50 ms |

In every round, each job ran exactly once. The waiting time was measured with 2 workers and 100 new jobs per second. The full numbers are in [`before.md`](loadtest/results/before.md) and [`results.md`](loadtest/results/results.md).

It takes about 5 minutes and uses its own temporary database. It measures how many jobs per second 1, 2 and 4 workers finish, how long jobs wait before they start, and whether every job ran exactly once. The results go to `loadtest/results/results.md`.

## Monitoring

```powershell
docker compose --profile monitoring up -d
```

Open **http://localhost:3030** for the Grafana dashboard: speed, waiting time, failures, busy slots and alerts. Prometheus collects the numbers every 5 seconds from every API and worker container, and finds new workers by itself.

There are three alerts, in `monitoring/alerts.yml`: no worker is running, jobs are piling up, and too many jobs fail.

**See it react to a crash.** Create an API key on the **Team** page and send jobs for 5 minutes:

```powershell
$env:TRACKYARD_KEY = "PASTE-YOUR-KEY"
docker compose run --rm traffic
```

In a second window, kill a worker, wait a minute while jobs pile up, then bring it back and watch the queue empty:

```powershell
docker kill trackyard-worker-1
docker compose up -d
```

Metrics are served on port 8081, which is only open inside Docker. The public port answers just `/livez` and `/readyz`.

## Put it online

You need an Ubuntu server with about 4 GB of memory, and a domain or subdomain that points to its IP address. Open ports 80 and 443 in the server's firewall. Then run this on the server, in the project folder:

```bash
bash deploy/install.sh trackyard.example.com
```

It installs Docker if needed, makes a random database password and starts everything. Caddy gets the HTTPS certificate and renews it. After a `git pull`, run the same command again to update.

Online, visitors press **Try the demo** and get a team of their own with examples. Each demo can have 500 jobs and 20 workflows, and is deleted after a day. Creating normal accounts is switched off there.

To try the demo on your own computer:

```powershell
docker compose -f docker-compose.yml -f deploy/local-demo.yml up --build -d
```

Visitors of the demo can't use web requests, emails or alerts, so nobody can misuse the server.

The Grafana dashboard isn't public. To see it, run `ssh -L 3030:localhost:3030 ubuntu@YOUR-SERVER` and open http://localhost:3030.

## Known limits

- Without an email server, forgotten passwords can't be reset.
- The limits on wrong passwords and new demos are kept in memory, so they reset on a restart.
- The online setup makes no database backups. That's fine for a demo, but not for real data.
- A result can be up to 64 KB, and the answer to a web call up to 24 KB.
- A log keeps the first 500 lines of each attempt. If a worker crashes, its last lines can be missing.
- A handler that ignores interrupts can't be stopped and keeps its slot.
