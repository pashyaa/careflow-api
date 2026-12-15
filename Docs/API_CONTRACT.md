# CareFlow REST API Contract

Base URL: `http://localhost:8080/api/v1`

All timestamps are ISO-8601 offsets. JSON request bodies use `Content-Type: application/json`. Validation and business-rule failures return Spring Problem Details with `title`, `status`, `detail`, `type`, and optional `errors`.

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

```json
{
  "title": "Chiller pressure alarm during peak load",
  "description": "Pressure telemetry crossed the high threshold three times after 14:00.",
  "priority": "HIGH",
  "siteId": "10000000-0000-0000-0000-000000000001",
  "assetId": "20000000-0000-0000-0000-000000000001",
  "targetResolutionAt": "2026-08-25T18:00:00+05:30"
}
```

### Assignment request

```json
{
  "technicianId": "30000000-0000-0000-0000-000000000001",
  "changedBy": "Operations Planner"
}
```

### Status request

```json
{
  "status": "IN_PROGRESS",
  "note": "On site; baseline readings captured.",
  "changedBy": "Ananya Rao"
}
```

### Status state machine

| Current | Allowed next status |
|---|---|
| `CANCELLED` | `ASSIGNED`, `CANCELLED` |
| `ASSIGNED` | `IN_PROGRESS`, `ON_HOLD`, `CANCELLED` |
| `IN_PROGRESS` | `ON_HOLD`, `RESOLVED` |
| `ON_HOLD` | `IN_PROGRESS`, `CANCELLED` |
| `RESOLVED` | None in starter |
| `CANCELLED` | None in starter |

ASSIGNED can only be reached through PATCH /work-orders/{id}/assignment; a status request for ASSIGNED returns 409. Assignment is rejected (409) for RESOLVED and CANCELLED work orders. Reassignment is allowed while a work order is ASSIGNED, IN_PROGRESS or ON_HOLD. Starting work requires an assigned technician.

## Dashboard

| Method | Path | Purpose |
|---|---|---|
| `GET` | `/dashboard/summary` | Open, overdue, unassigned, critical, and per-status counts |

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
## Operational endpoints

| Method | Path | Purpose |
|---|---|---|
| `GET` | `/actuator/health` | Application and database health |
| `GET` | `/actuator/info` | Application information |
| `GET` | `/actuator/metrics` | Local operational metrics index |

