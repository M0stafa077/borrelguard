<p align="center">
  <img src="borrelguard-dragon.png" alt="The Yu-Gi-Oh! card Borrelguard Dragon" width="460" style="display: block; margin: 0 auto;">
</p>

# borrelguard

A Java library that limits how much, how often and how many at once. It works for any resource: uploaded bytes, emails, video minutes, LLM tokens, seats.

You describe a resource and wrap your work. borrelguard checks the limits, reserves an estimate, runs the work, and counts what was really used. It stores the counts in the database that you already have.

- Java 17 or newer
- No runtime dependencies
- PostgreSQL, MySQL, MariaDB, SQL Server, Oracle, SQLite, H2, Redis, or memory

## Quick start

```java
QuotaManager manager = QuotaManager.builder()
        .storage(Storage.postgres(dataSource))
        .build();

manager.define(
        Resource.named("file-upload")
                .quota(Quota.of("storage").limit(10, GB).perMonth())
                .rateLimit(Rate.of(10).perMinute())
                .build()
);

var upload = manager.protect("file-upload", UploadRequest.class)
        .forConsumer(request -> request.userId())
        .reserve(request -> Usage.bytes(request.fileSize()))
        .action(request -> files.upload(request.file()))
        .measure(result -> Usage.bytes(result.actualSize()));

UploadResult result = upload.execute(request);
```

If a limit is reached, `execute` throws a `LimitExceededException` and the upload never starts.

Create the manager, the resources and the protected operations once, when your application starts. All of them are safe for use by many threads.

## Install

borrelguard is not on Maven Central yet. Build it first:

```shell
./mvnw install -DskipTests
```

Then add one dependency:

```xml
<dependency>
    <groupId>io.borrelguard</groupId>
    <artifactId>borrelguard-core</artifactId>
    <version>0.1.0-SNAPSHOT</version>
</dependency>
```

For Spring Boot, use `borrelguard-spring-boot-starter` instead. See [Spring Boot](#spring-boot).

## Recipes

### Work with a known cost

If you know the cost in advance, there is nothing to measure:

```java
manager.define(Resource.named("email").quota(Quota.of("emails").limit(500).perDay()).build());

manager.consume("email", userId);
manager.consume("email", userId, Usage.items(20));
```

### LLM tokens and money

You know the real number of tokens only after the call. Reserve a high estimate, then measure:

```java
Unit cent = Unit.of("cents");

manager.define(Resource.named("chat")
        .quota(Quota.of("tokens").limit(1_000_000, TOKEN).perMonth())
        .quota(Quota.of("budget").limit(2_000, cent).perMonth())
        .maxConcurrent(3)
        .build());

var chat = manager.protect("chat", ChatRequest.class)
        .forConsumer(request -> request.userId())
        .reserve(request -> Usage.tokens(4_000).and(Usage.of(5, cent)))
        .action(request -> llm.complete(request.prompt()))
        .measure(answer -> Usage.tokens(answer.tokens()).and(Usage.of(answer.cents(), cent)));
```

A usage must have an amount for every quota of the resource. Otherwise you get an error, and not a silent zero.

### Limits that depend on the plan

```java
Quota.of("reports").limitPerConsumer(userId -> plans.monthlyReports(userId)).perMonth();
Rate.perConsumer(userId -> plans.requestsPerMinute(userId)).perMinute();
```

borrelguard asks for the limit on every request, so a plan change works immediately and keeps the usage so far. Return `Quota.UNLIMITED` for a plan without a limit.

### Periods

| Method                                                                         | The count starts again                                 |
| :----------------------------------------------------------------------------- | :----------------------------------------------------- |
| `perMinute()`, `perHour()`, `perDay()`, `perWeek()`, `perMonth()`, `perYear()` | With the calendar, in UTC or in the zone that you pass |
| `perBillingMonth(userId -> signUpDate)`                                        | On each consumer's own day of the month                |
| `perLast(Duration.ofHours(24))`                                                | Never. It counts the most recent stretch of time       |
| `neverResets()`                                                                | Never. You give usage back                             |
| `per(window)`                                                                  | By your own rule                                       |

### Things that are given back

A monthly quota on uploads limits how much a user _uploads_. To limit how much they _store_, use a quota that never resets:

```java
manager.define(Resource.named("seat").quota(Quota.of("seats").limit(25).neverResets()).build());

manager.consume("seat", teamId);                    // somebody joins
manager.giveBack("seat", teamId, Usage.one());      // somebody leaves
manager.setUsage("seat", teamId, Usage.items(12));  // repair a wrong count
```

### One quota for several resources

Create the quota once and pass the same object:

```java
Quota storage = Quota.of("storage").limit(10, GB).perMonth();

manager.define(Resource.named("photo").quota(storage).build());
manager.define(Resource.named("video").quota(storage).build());
```

### Limits for a user and for their team

Put one protected operation inside the other. If the inner one refuses, the outer one gives its reservation back:

```java
var forUser = manager.protect("user-email", Email.class)
        .forConsumer(email -> email.userId())
        .action(email -> mailer.send(email));

var forTeam = manager.protect("team-email", Email.class)
        .forConsumer(email -> email.teamId())
        .action(email -> forUser.execute(email));
```

### Retries

With a request key, the same request is counted once, even if it comes again:

```java
manager.protect("report", ReportRequest.class)
        .forConsumer(request -> request.userId())
        .requestKey(request -> request.orderNumber())
        .action(request -> reports.create(request));
```

This is an idempotency key for the count only. The work itself runs again. Never take the key from a client that you don't trust, because a request with an old key is free.

### Asynchronous work

```java
var chat = manager.protect("chat", ChatRequest.class)
        .forConsumer(request -> request.userId())
        .reserve(request -> Usage.tokens(4_000))
        .asyncAction(request -> llm.completeAsync(request.prompt()))   // returns a CompletionStage
        .measure(answer -> Usage.tokens(answer.tokens()));

CompletableFuture<Answer> answer = chat.execute(request);
```

### Work that ends somewhere else

For streams, queues and long jobs, handle the reservation yourself:

```java
Reservation reservation = manager.reserve("video-render", userId, Usage.of(10, MINUTE));
queue.send(new RenderJob(userId, reservation.id()));

// Later, in another process:
manager.resume("video-render", job.userId(), job.reservationId()).commit(Usage.of(video.length()));
```

Set `reservationTimeout` on the resource if the work can take longer than 15 minutes.

### Show the usage

```java
LimitStatus storage = manager.usage("file-upload", userId).quota("storage");
storage.used();
storage.remaining();
storage.resetsAt();
```

## Storage

```java
Storage.postgres(dataSource);
Storage.mysql(dataSource);
Storage.mariadb(dataSource);
Storage.sqlServer(dataSource);
Storage.oracle(dataSource);
Storage.sqlite(dataSource);
Storage.h2(dataSource);
Storage.jdbc(dataSource);       // finds out which of these it is
Storage.redis(jedis::eval);     // works with any Redis client
Storage.inMemory();             // for tests, and for applications with one instance
```

**SQL.** borrelguard creates three small tables when it starts. To create them with a migration tool, turn that off and print the statements:

```java
JdbcStorage.Builder builder = JdbcStorage.builder(dataSource).createTables(false);
builder.schemaSql().forEach(System.out::println);
```

borrelguard uses its own short transactions and its own connection. It holds no lock while your work runs. If your code already holds a connection, the pool must have a second one free.

**Redis.** You need Redis 5 or newer, and a cluster works too. Redis can lose data. If a month of usage matters to you, turn on persistence and set `maxmemory-policy` to `noeviction`. For clients other than Jedis, see the examples in [`RedisScripting`](borrelguard-core/src/main/java/io/borrelguard/storage/redis/RedisScripting.java).

**Another database.** Extend [`TransactionalStorage`](borrelguard-core/src/main/java/io/borrelguard/storage/TransactionalStorage.java). It contains all the rules, so you write only the reads and writes. [`MemoryStorage`](borrelguard-core/src/main/java/io/borrelguard/storage/memory/MemoryStorage.java) is a short example, and [`StorageContract`](borrelguard-core/src/test/java/io/borrelguard/storage/StorageContract.java) is a test suite that you can run against yours. For another SQL database, a `SqlDialect` is enough.

### Cache

A cache is optional. It remembers refusals for a few seconds, so that a blocked consumer who keeps trying doesn't reach your database every time:

```java
QuotaManager.builder()
        .storage(Storage.postgres(dataSource))
        .cache(Cache.inMemory())            // or Cache.redis(jedis::eval)
        .build();
```

The storage still decides about every request that passes, so a cache can't let anybody go over a limit. If the cache fails, borrelguard asks the storage.

## When something goes wrong

| Situation                               | What happens                                                                                                                                             |
| :-------------------------------------- | :------------------------------------------------------------------------------------------------------------------------------------------------------- |
| A limit is reached                      | `QuotaExceededException`, `RateLimitExceededException` or `ConcurrencyLimitExceededException`. The work doesn't start and nothing is counted             |
| The work uses more than its estimate    | The real usage is counted and you get the result. The next request is refused if the limit is passed                                                     |
| The work throws an exception            | The estimate is given back and you get the same exception. Use `measureFailure` to count something anyway                                                |
| `measure` throws an exception           | The estimate stays counted, you get the result, and an error is logged                                                                                   |
| The application crashes during the work | The estimate stays counted. Use `whenWorkCrashes(CrashPolicy.REFUND)` to give it back after the timeout. A place in `maxConcurrent` is always given back |
| The storage is down before the work     | `StorageException`. Use `whenStorageFails(StorageFailurePolicy.ALLOW)` to let requests through without counting                                          |
| The storage is down after the work      | You get the result, the estimate stays counted, and a warning is logged                                                                                  |

Every `LimitExceededException` tells you the `status()` of the limit, how much was `requested()`, and how long to wait in `retryAfter()`.

## Spring Boot

The starter works with Spring Boot 4 and with Spring Boot 3.5. Define your resources as beans and inject the `QuotaManager`:

```java
@Bean
Resource email() {
    return Resource.named("email").quota(Quota.of("emails").limit(500).perDay()).build();
}
```

It uses your `DataSource` if you have one. In a Spring MVC application, a reached limit becomes an HTTP 429 response with a `Retry-After` header.

All settings are optional:

```yaml
borrelguard:
  storage: auto # auto, jdbc, redis or memory
  cache: none # none, memory or redis
  cache-refusals-for: 5s
  remember-requests-for: 1d
  clean-up-every: 10m
  jdbc:
    table-prefix: borrelguard_
    create-tables: true
  web:
    enabled: true # the HTTP 429 response
```

### `@BorrelLimit`

If you like annotations, put the limits on your own method. This is a shortcut for `protect(...)`:

```java
@BorrelLimit(resource = "upload",
        consumer = "#request.userId",
        reserve = "#request.size",
        measure = "#result.storedBytes")
public UploadResult store(UploadRequest request) { ... }
```

> **Warning:** a call from inside the same class skips the Spring proxy, so **no limit is checked**. Call the method from another bean, or use `protect(...)`.

| Attribute        | What it says                                                                                       |
| :--------------- | :------------------------------------------------------------------------------------------------- |
| `resource`       | The name of the resource. Required, and the only attribute that is plain text                      |
| `consumer`       | Who uses it. Required                                                                              |
| `reserve`        | The estimate. Without it, a call uses one item                                                     |
| `measure`        | The real usage. It can use `#result`. Without it, the estimate is final                            |
| `measureFailure` | What to count when the method fails. It can use `#failure`. Without it, failed work is free        |
| `requestKey`     | What makes a call unique, so that a retry is counted once. Never take it from an untrusted client  |

All attributes except `resource` are Spring expressions. They see the parameters by name (`#request`) and by position (`#p0`).

`reserve`, `measure` and `measureFailure` return a `Usage` or a whole number. A number is in the base unit of the quota, for example bytes. If the quotas of the resource have different units, return a `Usage`.

`requestKey` is an idempotency key for the count only. The method itself runs again.

If the method returns a `CompletableFuture` or a `CompletionStage`, the usage is counted when the work is done, and a reached limit fails the future. Other asynchronous types, such as `Mono`, don't work.

The limits are checked before `@Transactional` opens a transaction. A mistake, such as an unknown resource or a private method, stops the application when it starts.

## Metrics

```java
QuotaManager.builder()
        .storage(storage)
        .listener(new LimitListener() {
            @Override
            public void onRefused(LimitExceededException refusal) {
                metrics.counter("quota.refused", "resource", refusal.resource()).increment();
            }
        })
        .build();
```

With the Spring Boot starter, define the listener as a bean.

## Good to know

- **Requests of one consumer wait for each other** while borrelguard counts them. This takes a few short SQL statements, and different consumers don't affect each other. If one consumer is very busy, for example a single ID for the whole application, use Redis.
- **Rate limits and** `perLast` **are estimates.** They need two counters instead of one row for each request. They assume that the usage in the previous period was spread evenly.
- **The clocks of your servers must agree,** because each server decides in which period a request belongs.
- **The largest amount is 2<sup>53</sup> - 1,** about 9 petabytes in bytes.

## Packages

| Package                                          | What is in it                                                      |
| :----------------------------------------------- | :----------------------------------------------------------------- |
| `io.borrelguard`                                 | `QuotaManager`, where you start, `Reservation` and `LimitListener` |
| `io.borrelguard.limit`                           | `Resource`, `Quota`, `Rate` and the policies                       |
| `io.borrelguard.usage`                           | `Usage`, `Unit` and `LimitStatus`                                  |
| `io.borrelguard.operation`                       | What `protect` returns                                             |
| `io.borrelguard.exception`                       | Every exception                                                    |
| `io.borrelguard.window`                          | The periods, and `Window` for your own rule                        |
| `io.borrelguard.storage`                         | `Storage`, with one package each for `jdbc`, `redis` and `memory`  |
| `io.borrelguard.storage.model`                   | The data that a storage handles. You need it only to write one     |
| `io.borrelguard.cache`                           | `Cache`                                                            |

## Build

```shell
./mvnw verify
```

The tests start real databases in Docker. Without Docker, those tests are skipped.

## License

[MIT](LICENSE)
