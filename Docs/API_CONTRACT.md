Base URL: `http://localhost:8080/api/v1`

## Conventions

- **Authentication.** Every endpoint except `POST /auth/login`, `GET /actuator/health` and Swagger UI needs `Authorization: Bearer <token>`.
- **Tenant and actor come from the token.** Never send an organization id or a `changedBy` value. Unknown JSON properties are ignored, not rejected, so a stray `changedBy` or `targetResolutionAt` has no effect.
- **Timestamps** are ISO-8601 with an offset. Request bodies use `Content-Type: application/json`.
- **Errors** use Problem Details (`application/problem+json`) with `type`, `title`, `status`, `detail`. Field-level problems add `errors` (field name to message). Version conflicts add `code` and `currentVersion`. See [Error behaviour](#error-behaviour).
- **Concurrency.** Work-order reads return an `ETag`. `PATCH` calls must echo it in `If-Match`. See [Versioning](#versioning-and-concurrency).

## Authentication

| Method | Path | Purpose |
|---|---|---|
| `POST` | `/auth/login` | Exchange email and password for a JWT (public endpoint) |

```json
{ "email": "planner.pat@careflow.local", "password": "Planner#2026" }
```

```json
{ "token": "eyJhbGciOi...", "email": "planner.pat@careflow.local", "roles": ["ROLE_PLANNER"] }
```

The token lifetime is `jwt.expiration` (15 minutes by default). There is no refresh endpoint and no `/auth/me`, so keep `roles` from the login response. Wrong credentials, a missing token, an invalid token and an expired token all return `401`.
The JWT does not carry a roles claim. Take the user's roles from the `roles` array in the login response.

## Work orders

| Method | Path | Purpose |
|---|---|---|
| `POST` | `/work-orders` | Raise a work order |
| `GET` | `/work-orders` | Search, filter, page, and sort work orders |
| `GET` | `/work-orders/{id}` | Read a single work order |
| `PATCH` | `/work-orders/{id}/assignment` | Assign or reassign an active technician |
| `PATCH` | `/work-orders/{id}/status` | Apply an allowed status transition |
| `GET` | `/work-orders/{id}/history` | Read the chronological status audit trail |

### List query parameters

| Parameter | Example | Notes |
|---|---|---|
| `query` | `generator` | Searches reference, title, and description |
| `status` | `IN_PROGRESS` | Exact enum match |
| `priority` | `CRITICAL` | Exact enum match |
| `siteId` | UUID | Site filter |
| `technicianId` | UUID | Assigned-technician filter |
| `page` | `0` | Zero-based |
| `size` | `20` | Capped at 100 |
| `sortBy` | `targetResolutionAt` | Allow-listed field |
| `direction` | `ASC` | `ASC` or `DESC` |

### Create request

`POST /work-orders` (roles: ADMIN, PLANNER). The deadline is **not** an input. The server picks the most specific active SLA policy for the site, asset category and priority, and snapshots the deadlines onto the work order.

```json
{
  "title": "Chiller pressure alarm during peak load",
  "description": "Pressure telemetry crossed the high threshold three times after 14:00.",
  "priority": "HIGH",
  "siteId": "10000000-0000-0000-0000-000000000001",
  "assetId": "20000000-0000-0000-0000-000000000001"
}
```

`assetId` is optional. `title` is max 180 characters and `description` max 4000. Response: `201` with a `Location` header and a work-order body (see [SLA examples](#sla-examples)).

### Assignment request

`PATCH /work-orders/{id}/assignment` (ADMIN, PLANNER). Header `If-Match: "0"` is required.

```json
{ "technicianId": "30000000-0000-0000-0000-000000000001" }
```

A `NEW` order moves to `ASSIGNED` and gets a history row. Reassigning changes the technician, bumps the version and adds a `REASSIGNMENT` history row. Sending the current technician again is a no-op (`200`, same version, no history row).

### Status request

`PATCH /work-orders/{id}/status` (ADMIN, PLANNER, TECHNICIAN). Header `If-Match: "1"` is required.

```json
{ "status": "IN_PROGRESS", "note": "On site; baseline readings captured." }
```

Resolving or cancelling needs evidence:

```json
{
  "status": "RESOLVED",
  "reasonCode": "PART_REPLACED",
  "note": "Replaced the high-pressure switch and re-tested under load."
}
```

### Evidence fields (reason codes)

| Target status | `reasonCode` | `note` |
|---|---|---|
| `RESOLVED` | Required, active `RESOLUTION` code | Required, at least 10 characters |
| `CANCELLED` | Required, active `CANCELLATION` code | Required, at least 10 characters |
| Any other | Must be omitted (otherwise `400`, `errors.reasonCode`) | Optional, max 500 |

Codes are case-insensitive and stored in canonical upper case. List them with `GET /reference/reason-codes?status=RESOLVED` or `CANCELLED`. Each option is `{ id, code, label, secondaryText }`. Seeded codes:

- Resolution: `FIXED`, `PART_REPLACED`, `ADJUSTED`, `NO_FAULT_FOUND`, `CUSTOMER_RESOLVED`.
- Cancellation: `DUPLICATE`, `RAISED_IN_ERROR`, `CUSTOMER_CANCELLED`, `NO_LONGER_REQUIRED`, `OUT_OF_SCOPE`.

### History and server audit identity

`GET /work-orders/{id}/history` returns rows oldest first:

```json
[
  {
    "id": "fae712e8-d800-4db9-b78d-e5b913199cbc",
    "fromStatus": "IN_PROGRESS", "toStatus": "RESOLVED",
    "note": "Replaced the high-pressure switch and re-tested under load.",
    "reasonCode": "PART_REPLACED", "reasonLabel": "Part replaced",
    "changedByUserId": "60000000-0000-0000-0000-000000000001",
    "changedByDisplayName": "Pat Iyer",
    "changedAt": "2026-12-22T11:44:56.835376Z"
  }
]
```
Each row has `eventType` (`STATUS_CHANGE` or `REASSIGNMENT`). `REASSIGNMENT` rows carry `previousTechnicianId`, `previousTechnicianName`, `nextTechnicianId` and `nextTechnicianName`, and have `fromStatus` equal to `toStatus`. These four fields are null on `STATUS_CHANGE` rows.
`changedByUserId` and `changedByDisplayName` are written by the server from the authenticated principal and cannot be supplied or overridden by the client. `reasonCode` and `reasonLabel` are null on non-terminal rows and on rows written before BUG-305.

### Versioning and concurrency

- `GET /work-orders/{id}` and both `PATCH` responses return `ETag: "<version>"`. The body also has `version`.
- Send it back as `If-Match: "3"`. `3` and `W/"3"` are also accepted.
- Missing header: `428`. Non-numeric or negative value: `400`. Stale value: On 409 VERSION_CONFLICT: re-fetch the work order (currentVersion may be missing), show the user what changed, and let them retry.
- Every successful mutation increments `version`. List responses carry `version` per item but no `ETag`.
- Recovery: take `currentVersion` from the 409 (or re-`GET`), re-check the work order is still what the user meant to change, then retry with the new version.
- The CORS config exposes `ETag` to browsers.

Check order: authentication (`401`) comes first. Then body, path and query binding and validation (`400`) run, and these can fail **before** the role check, so a malformed request from a caller whose role is not allowed may get `400` instead of `403`. Next come the role check (`403`), the `If-Match` header (`428`, or `400` if malformed), the lookup (`404`), the version check (`409` version conflict), business rules (`409`) and evidence validation (`400`).

### Status state machine

| Current | Allowed next status |
|---|---|
| `NEW` | `CANCELLED` |
| `ASSIGNED` | `IN_PROGRESS`, `ON_HOLD`, `CANCELLED` |
| `IN_PROGRESS` | `ON_HOLD`, `RESOLVED` |
| `ON_HOLD` | `IN_PROGRESS`, `CANCELLED` |
| `RESOLVED` | None in starter |
| `CANCELLED` | None in starter |

ASSIGNED can only be reached through PATCH /work-orders/{id}/assignment; a status request for ASSIGNED returns 409. Assignment is rejected (409) for RESOLVED and CANCELLED work orders. Reassignment is allowed while a work order is ASSIGNED, IN_PROGRESS or ON_HOLD. Starting work requires an assigned technician.
## SLA

| Method | Path | Roles | Purpose |
|---|---|---|---|
| `GET` | `/sla-policies` | ADMIN, PLANNER | List the tenant's policies |
| `GET` | `/sla-policies/preview?siteId=&assetId=&priority=` | ADMIN, PLANNER | Which policy and deadlines would apply. Saves nothing |
| `POST` | `/sla-policies` | ADMIN | Create a policy (`201`) |
| `PUT` | `/sla-policies/{id}` | ADMIN | Replace a policy. No `If-Match` is needed. Existing work orders keep their snapshot |

The most specific active policy wins. `siteId`, `category` and `priority` are each optional ("applies to any"). Policy `category` is matched against the asset's category. If nothing matches, create and preview return `409` ("No active SLA policy matches…"). `responseMinutes` and `resolutionMinutes` are 1–129600. With `businessHoursOnly`, minutes count only inside the site's working hours, working days and holidays, in the site's time zone (default Asia/Kolkata, 09:00–18:00, Mon–Fri).

### SLA states

| State | Meaning |
|---|---|
| `ON_TRACK` | Running and under 75% of the window used |
| `AT_RISK` | Running and 75% or more of the window used |
| `BREACHED` | Running and strictly past the deadline (exactly at the deadline is still on time) |
| `MET` / `MET_LATE` | Finished before / after the deadline |
| `NOT_TRACKED` | Cancelled, or the response SLA of a legacy work order (no response deadline was recorded) |

`overallState` is the worst of the response and resolution states. The response clock stops the first time the work order leaves `NEW` (assignment counts). States are computed at read time, so the same work order can change state between two `GET`s with no write in between.

### SLA examples

Preview: `GET /sla-policies/preview?siteId=10000000-0000-0000-0000-000000000001&priority=HIGH`

```json
{
  "policyName": "High - default", "policyScope": "PRIORITY",
  "responseMinutes": 120, "resolutionMinutes": 480, "businessHoursOnly": true,
  "timeZone": "Asia/Kolkata",
  "responseDueAt": "2026-12-18T11:30:00+05:30",
  "resolutionDueAt": "2026-12-18T17:30:00+05:30"
}
```

Creation (`201`), raised Friday 2026-12-18 at 09:30 IST. Only the relevant fields are shown:

```json
{
  "id": "…", "referenceNumber": "WO-20261218-1F4C9A02", "status": "NEW", "priority": "HIGH",
  "assignedTechnician": null,
  "targetResolutionAt": "2026-12-18T17:30:00+05:30",
  "version": 0,
  "sla": {
    "policyName": "High - default", "policyScope": "PRIORITY",
    "responseMinutes": 120, "resolutionMinutes": 480, "businessHoursOnly": true,
    "timeZone": "Asia/Kolkata",
    "responseDueAt": "2026-12-18T11:30:00+05:30", "firstResponseAt": null, "responseState": "ON_TRACK",
    "resolutionDueAt": "2026-12-18T17:30:00+05:30", "resolvedAt": null, "resolutionState": "ON_TRACK",
    "overallState": "ON_TRACK"
  }
}
```

Live state: the same work order, assigned at 10:15 (`version` 1, `ETag: "1"`) and read at 15:45. The resolution clock passed its 75% point (15:30), so:

```json
{
  "status": "ASSIGNED", "version": 1,
  "sla": {
    "firstResponseAt": "2026-12-18T10:15:00+05:30", "responseState": "MET",
    "resolutionDueAt": "2026-12-18T17:30:00+05:30", "resolutionState": "AT_RISK",
    "overallState": "AT_RISK"
  }
}
```

Read after 17:30 and unresolved, `resolutionState` and `overallState` become `BREACHED`.

`targetResolutionAt` always equals `sla.resolutionDueAt`.Legacy work orders (created before SLA policies) have null policy fields and a `responseState` of `NOT_TRACKED`. They keep their resolution deadline, so `resolutionState` is still computed: `ON_TRACK`, `BREACHED`, `MET` or `MET_LATE`, or `NOT_TRACKED` if cancelled. They have no at-risk threshold, so they never show `AT_RISK`. `overallState` follows from those two values.
## Dashboard

| Method | Path | Purpose |
|---|---|---|
`GET /dashboard/summary` (ADMIN, PLANNER) returns `openWorkOrders`, `overdueWorkOrders`, `unassignedWorkOrders`, `criticalOpenWorkOrders`, `atRiskWorkOrders`, `breachedWorkOrders`, `statusBreakdown` (map of status to count) and `generatedAt`. All counts are for the caller's tenant.

## Roles

Roles gate endpoints (`403`). Tenant gates rows: another tenant's records look exactly like missing ones (`404`). Roles do not narrow which rows you see inside a tenant. Full rationale: [TENANT_ACCESS_MATRIX.md](TENANT_ACCESS_MATRIX.md).

| Endpoint | Admin | Planner | Technician | Customer viewer |
|---|:-:|:-:|:-:|:-:|
| `POST /auth/login` | public | public | public | public |
| `GET /work-orders`, `/{id}`, `/{id}/history` | yes | yes | yes | yes |
| `POST /work-orders` | yes | yes | no | no |
| `PATCH /work-orders/{id}/assignment` | yes | yes | no | no |
| `PATCH /work-orders/{id}/status` | yes | yes | yes | no |
| `GET /dashboard/summary` | yes | yes | no | no |
| `GET /reference/sites`, `/assets`, `/technicians`, `/reason-codes` | yes | yes | yes | no |
| `GET /sla-policies`, `/sla-policies/preview` | yes | yes | no | no |
| `POST /sla-policies`, `PUT /sla-policies/{id}` | yes | no | no | no |

Role names, as returned in `roles` by `POST /auth/login`, are `ROLE_ADMIN`, `ROLE_PLANNER`, `ROLE_TECHNICIAN` and `ROLE_CUSTOMER_VIEWER`.
## Reference data

| Method | Path | Purpose |
|---|---|---|
| `GET` | `/reference/sites` | Active service-site options |
| `GET` | `/reference/assets?siteId={id}` | Non-retired assets for one **active** site in the caller's tenant |
| `GET` | `/reference/technicians` | Active technician options |

### Asset options: site eligibility (BUG-306)

`GET /reference/assets?siteId={id}` applies the same active tenant-site lookup as
`POST /work-orders` and `GET /sla-policies/preview`. The site must exist, belong to the
caller's organization, and be active.

| `siteId` is… | Status | Body |
|---|---|---|
| Active site in the caller's tenant | `200` | Array of options, excluding `RETIRED` assets, ordered by name |
| Inactive site in the caller's tenant | `404` | Problem Details, `title: "Resource not found"` |
| Site that does not exist | `404` | Identical to the inactive case |
| Site belonging to another tenant (active or inactive) | `404` | Identical to the inactive case |

All three failure cases return the same status, `title`, `type` and `detail` wording
(`Active service site not found: {siteId}`), so a caller cannot tell whether a site is
inactive, missing or owned by another tenant. An empty `200` list is only returned for an active
site that has no non-retired assets.

```json
{
  "type": "https://careflow.local/problems/resource-not-found",
  "title": "Resource not found",
  "status": 404,
  "detail": "Active service site not found: 10000000-0000-0000-0000-000000000099",
  "instance": "/api/v1/reference/assets"
}
```
## Error behaviour

| Status | When | `type` suffix | Notes |
|---|---|---|---|
| `400` | Bean Validation failure on a body (blank title, missing priority…) | `validation-error` | `errors`: `{ "title": "must not be blank" }` |
| `400` | Evidence rules (missing or invalid `reasonCode`, short `note`, `reasonCode` on a non-terminal status) | `validation-error` | `errors` has `reasonCode` and/or `note` |
| `400` | Malformed JSON, empty body, bad enum or bad UUID in a **body** | `invalid-request` | `detail`: `Malformed JSON or invalid request value.` No field-level `errors` |
| `400` | Bad UUID or enum in a **path or query** value, unsupported `sortBy`/`direction`, bad `If-Match` | `invalid-request` | Path/query binding errors include `errors: { "<param>": "<hint>" }` |
| `401` | No token, malformed, expired or bad signature, disabled user, wrong login credentials | `unauthorized` | Same body for all |
| `403` |Authenticated but the role may not call the endpoint | `forbidden` | |
| `404` | Missing id, or a record in another tenant, or an inactive or foreign site | `resource-not-found` | Identical wording either way |
| `409` | Business rule: illegal transition, `ASSIGNED` via the status endpoint, no technician before `IN_PROGRESS`, assigning a terminal order, asset/site mismatch, retired asset, no SLA policy | `business-rule` | Title `Business rule violation` |
| `409` | Stale `If-Match` or lost update race | `version-conflict` | `code: "VERSION_CONFLICT"`. A stale `If-Match` returns `currentVersion` and an `ETag` header. If two requests race and the loser fails at write time, the `409` is the same but `currentVersion` and `ETag` may be absent. Re-`GET` to learn the current version.
| `428` | `If-Match` header missing on a `PATCH` | `precondition-required` | |

All `type` values are `https://careflow.local/problems/<suffix>`.

```json
{
  "type": "https://careflow.local/problems/validation-error",
  "title": "Request validation failed", "status": 400,
  "detail": "One or more request fields are invalid.",
  "errors": { "reasonCode": "A resolution reason code is required.", "note": "A resolution note is required." }
}
```

```json
{
  "type": "https://careflow.local/problems/version-conflict",
  "title": "Version conflict", "status": 409,
  "detail": "This work order was changed by someone else (you had version 0, current is 1). Refresh and try again.",
  "code": "VERSION_CONFLICT", "currentVersion": 1
}
```

```json
{
  "type": "https://careflow.local/problems/precondition-required",
  "title": "Precondition required", "status": 428,
  "detail": "An If-Match header containing the work order version is required."
}
```
## Operational endpoints

| Method | Path | Purpose |
|---|---|---|
| `GET` | `/actuator/health` | Application and database health |
| `GET` | `/actuator/info` | Application information |
| `GET` | `/actuator/metrics` | Local operational metrics index |

## Client integration notes

1. **Login once**, keep `token` and `roles`, and send `Authorization: Bearer <token>` on every call. On any `401`, send the user back to login (there is no refresh).
2. **Drive the UI from `roles`**, but treat `403` as authoritative.
3. **Create form:** call `/reference/sites`, then `/reference/assets?siteId=`, then `/sla-policies/preview` to show the deadline. Don't send a deadline.
4. **Never send** `changedBy`, an organization id or `targetResolutionAt`. They are ignored.
5. **Mutations:** `GET` the work order, keep its `ETag`, send it as `If-Match`, and replace your cached copy and ETag from the `PATCH` response.
6. **On 409 `VERSION_CONFLICT`:** re-fetch (or use `currentVersion`), show the user what changed, and let them retry. Don't loop automatically.
7. **On other 409s:** show `detail`. These are business rules, not retryable by refreshing.
8. **Resolve and cancel dialogs:** load codes from `/reference/reason-codes?status=…` and require a note of at least 10 characters. Map `errors.reasonCode` and `errors.note` to those fields.
9. **Render SLA from `sla.*State`.** Don't compute it client-side. States change with time, so refresh lists periodically.
10. **404 never reveals why:** missing, foreign and inactive look the same.

