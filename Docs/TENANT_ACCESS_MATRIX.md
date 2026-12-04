# Tenant access matrix

**Status:** current behaviour, recorded as a documented product decision (CF-7).
**Not a proposal.** Any tighter model (technicians limited to their own work orders, viewers limited to one
customer or site) is a scope-review item. It is not implemented, and no test assumes it.

## The two boundaries

1. **Tenant (row level).** Every read and write is scoped to the caller's organization, taken from the
   authenticated user, never from the request. A record that belongs to another tenant is answered exactly
   like a record that does not exist: `404`, same problem body, same wording. An administrator is
   tenant-wide, not global.
2. **Role (endpoint level).** Roles decide which endpoints may be called (`403` otherwise). Inside one
   tenant, roles do **not** change which rows are visible. No credentials or an invalid token gives `401`.

## Which endpoints each role may call

| Endpoint | Administrator | Planner | Technician | Customer viewer |
|---|:-:|:-:|:-:|:-:|
| `GET /work-orders`, `GET /work-orders/{id}`, `GET /work-orders/{id}/history` | yes | yes | yes | yes |
| `POST /work-orders` | yes | yes | no | no |
| `PATCH /work-orders/{id}/assignment` | yes | yes | no | no |
| `PATCH /work-orders/{id}/status` | yes | yes | yes | no |
| `GET /dashboard/summary` | yes | yes | no | no |
| `GET /reference/sites`, `/assets`, `/technicians`, `/reason-codes` | yes | yes | yes | no |
| `GET /sla-policies`, `GET /sla-policies/preview` | yes | yes | no | no |
| `POST /sla-policies`, `PUT /sla-policies/{id}` | yes | no | no | no |

"no" means `403` for an authenticated caller. The source of truth is the `@PreAuthorize` on each controller,
and `RoleAccessMatrixIntegrationTest` checks every cell for both tenants.

## What technicians can see and do today

- **Every work order in their tenant**, including ones assigned to other technicians, in the list, detail and
  history. Nothing restricts the list to their own assignments (the optional `technicianId` filter is a
  convenience, not a rule). User accounts are not linked to technician records, so "assigned to me" cannot be
  derived yet.
- **Can change the status of any work order in the tenant**, not only their own. The history records the
  technician's user as the actor.
- Can read the tenant's reference lists (sites, assets, technicians, reason codes).
- Cannot create or assign work orders, and gets `403` on the dashboard and SLA policy endpoints.

## What customer viewers can see today

- **Every work order in their tenant, across all customers and sites.** Viewers are not limited to one
  customer's records.
- Full work-order detail: description, site (including customer name), asset, SLA snapshot and state.
- **Assigned technician details, including name and email.**
- **History with who acted** (display name and user id) and any reason code.
- Read-only. Viewers get `403` on all write endpoints, the dashboard, reference lists and SLA policies.

Reason codes are global reference data and identical for every tenant.

## Why this is documented rather than changed

The tenant boundary is the only row-level rule. Tightening it needs product decisions that are not made yet:
how a user maps to a technician, how a viewer maps to a customer or site, and whether technician contact details
and history actor names should be shown to viewers. Until then the behaviour above is intentional.

## Tests that pin this behaviour

| Test | What it proves |
|---|---|
| `RoleAccessMatrixIntegrationTest` | Every endpoint x role x tenant: success, `403`, `401`. |
| `TenantIsolationIntegrationTest` | Tenant-specific reads and aggregates (including the dashboard at-risk and breached counts), same-tenant success, foreign records answered as missing. |
| `TenantWideVisibilityIntegrationTest` | Current in-tenant visibility described above. |

`TenantWideVisibilityIntegrationTest` is expected to be rewritten, not loosened, if a tighter model is approved.