# borrelguard

* **Author:** Mostafa Asaad
* **Date:** 2026-12-27
* **Status:** Built as version 0.1.0-SNAPSHOT. The [README](README.md) describes the result. The independent review of this design did not run.

## Overview

borrelguard is a Java library that enforces quotas and rate limits on any resource: uploaded bytes, emails, video minutes, LLM tokens, seats.

Backend teams often write this logic by hand for each system. The counter is the easy part. The hard parts are parallel requests, work whose real cost is known only afterwards, crashes in the middle of the work, and retries.

With borrelguard, the developer defines a resource once and wraps the work once. The library then runs the whole cycle: check the limits, reserve an estimate, do the work, measure the real usage, and correct the count.

## Developer experience

```java
QuotaManager manager = QuotaManager.builder()
        .storage(Storage.redis(redisConfig))
        .build();

manager.define(
        Resource.named("file-upload")
                .quota(Quota.of("storage")
                        .limit(10, GB)
                        .perMonth())
                .rateLimit(Rate.of(10).perMinute())
                .build()
);

var upload = manager.protect("file-upload", UploadRequest.class)
        .forConsumer(request -> request.userId())
        .reserve(request -> Usage.bytes(request.fileSize()))
        .action(request -> storage.upload(request.file()))
        .measure(result -> Usage.bytes(result.actualSize()));

UploadResult result = upload.execute(request);
```

This differs from the first sketch in two places:

1. **`protect` takes the request type.** Without it, Java treats `request` as `Object`, and `request.userId()` does not compile. This was checked with the Java 27 compiler.
2. **The step that describes the work is `action`, not `execute`.** In the first sketch, `execute` meant both "here is the work" and "run it now".

`measure` is optional. Without it, the estimate is the final usage. This suits work with a known cost, such as sending one email.

If the action throws a checked exception, `execute` throws that same type. The library does not wrap it.

## What happens inside `execute`

1. Find the consumer and the estimate from the request.
2. In one atomic storage operation, check the rate limit and every quota, then reserve the estimate. If any check fails, nothing is counted.
3. Run the action. No lock is held while it runs.
4. Measure the real usage and replace the estimate with it.
5. Return the action's result.

## Behavior when things go wrong

| Situation | Behavior |
| :--- | :--- |
| Quota is used up | `QuotaExceededException`, before the action runs |
| Too many requests | `RateLimitExceededException`, before the action runs |
| Real usage is higher than the estimate | The real usage is recorded, the result is returned, and later requests are refused if the limit is passed |
| The action throws | The reservation is released and the exception reaches the caller. An optional `onFailure` step can charge partial usage |
| `measure` throws | The estimate is charged and the result is still returned |
| Storage fails after the action | The result is still returned. The reservation later expires and is charged at its estimate |
| The application crashes during the action | The reservation expires and is charged at its estimate. A resource can choose a refund instead |
| Storage is down before the action | The request is refused. A resource can choose to allow it instead |

Both limit exceptions extend `LimitExceededException`. It carries the consumer, the limit's name, the limit, the current usage, the requested amount, and the time when the consumer can try again. That is enough to build an HTTP 429 response.

## Analysis

These points come from the author's sketch and an initial critique. They are not yet independently reviewed.

**A quota has its own name, so resources can share it.** If `file-upload` and `avatar-upload` both use the quota `storage`, they draw from the same 10 GB. If two definitions of `storage` have different limits, `define` fails at startup.

**Usage must match the quota's unit.** `Usage.bytes` counts against quotas measured in bytes. A resource can have several quotas, such as tokens and money. In that case `reserve` and `measure` return one usage value per unit. A missing or unknown unit is an error, not a silent zero.

**"10 GB per month" limits upload volume, not stored data.** The count resets each month, and deleting a file gives nothing back. A limit on stored data needs a quota that never resets, plus an explicit release when the file is deleted. If the application misses a release, the count stays wrong, so the library also needs an operation that sets usage to its true value.

**Redis is fast but can lose counts.** Eviction or a restart without persistence can erase a month of usage. The documentation must state the required Redis settings. Applications that need durable records should use a SQL storage.

**In a Redis cluster, one atomic operation needs all its keys on the same node.** Every key for one consumer must therefore share a hash tag.

**The wrapped form covers only work that starts and finishes in one method call.** Streaming, asynchronous results, and jobs that finish in another process need a lower-level reservation with an ID. `protect` should be built on top of that operation.

## Goals vs. Non-Goals

* **In-Scope Goals:**
  * One interface for any countable resource.
  * Quotas per hour, per day, per month, from a billing date, or with no reset.
  * Rate limits on the same resource definition.
  * A default limit for each quota, with an optional lookup for each consumer's own limit.
  * Reservation, measurement, expiry, and an optional request key that prevents double charging on retries.
  * Limits on work that runs at the same time.
  * Storage in PostgreSQL, MySQL, MariaDB, SQL Server, Oracle, SQLite, H2, Redis or memory, and a base class for others.
  * An optional cache for refusals, in memory or in Redis.
  * A plain Java core and a thin Spring Boot starter.
  * Documentation that covers every row of the failure table.
* **Out-of-Scope Non-Goals:**
  * Billing, invoices, and prices.
  * Plan and subscription management. The application owns these and supplies the limit.
  * A hosted service or an admin interface.

## Alternatives Weighed

* **[Bucket4j](https://bucket4j.github.io/8.7.0/toc.html):** An established rate limiter that can return unused tokens. The application would still need to track each reservation, its expiry, and its correction.
* **[token-allowance](https://github.com/Ultron03/token-allowance):** It reserves an estimate and settles the real usage, but only for Spring AI `ChatClient` calls.
* **[OpenMeter](https://raw.githubusercontent.com/openmeterio/openmeter/main/README.md):** It covers metering and quotas, but runs as a separate service instead of a library.
* **`try`-with-resources as the main interface:** Rejected in favor of the author's `protect` form, because every caller would have to remember to commit. It stays as the lower-level option.
* **Counting in Redis and copying to SQL later:** Rejected, because a crash of Redis would lose the newest counts without a trace. The cache stores only refusals, so it can't let a consumer pass a limit.
* **A separate SQL script for each database:** Rejected. An `UPDATE` on one row for each consumer works as the lock everywhere, so the databases differ only in their column types.

## Key Decisions & Staging for Next Steps

1. The `protect` form is the main interface. The lower-level reservation supports it.
2. All storages follow one interface and pass the same test suite. SQL and memory share one implementation of the rules. Redis runs the same rules in Lua.
3. Rate limits use a sliding window counter, so a consumer cannot send a double burst around the minute boundary.
4. `GB` means 10^9 bytes and `GIB` means 2^30 bytes. All amounts are stored as whole numbers in the smallest unit.
5. A changed limit applies immediately and keeps the usage so far.
6. An unknown resource name fails when `protect` is called, which should happen at application startup.

The first version is done when two things are true:

* A developer can protect an operation with one dependency and one resource definition.
* Tests with many parallel requests show that reservations never pass the limit.
