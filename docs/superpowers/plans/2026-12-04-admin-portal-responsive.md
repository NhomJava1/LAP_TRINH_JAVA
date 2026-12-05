# Responsive Admin Portal Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Make all three admin pages usable on desktop, tablet, and mobile, with tenant actions reachable without horizontal scrolling on narrow screens.

**Architecture:** Keep the existing Next.js admin routes, API calls, state transitions, and desktop table workflow. Add an admin-only responsive shell scope and render compact labeled cards for tenant, audit, and settlement records below the chosen narrow-screen breakpoint; preserve loading, error, empty, and busy states in both views.

**Tech Stack:** Next.js 16 App Router, React 19, TypeScript, Tailwind CSS 4 utilities, `frontend/app/globals.css`, existing `apiFetch`.

**Spec:** `docs/superpowers/specs/2026-12-04-admin-portal-responsive-design.md`

## Global Constraints

- Preserve existing Vietnamese copy, API calls, and business behavior.
- Do not change backend APIs, tenant status transitions, quota rules, or retry semantics.
- Do not add sorting, search, pagination, bulk actions, or new admin features.
- Do not redesign the merchant portal or change the overall OctaPoint visual identity.
- Avoid layouts that hide important values or require sideways scrolling to reach an action on mobile.
- Use 900px as the table-to-card breakpoint. This is an implementation call within the spec's instruction to tune the breakpoint for fit: at 768px the existing 232px sidebar leaves only about 536px for the workspace. Retain the existing 680px shell breakpoint unless verification demonstrates it needs adjustment.
- Keep native buttons and links, provide visible keyboard focus, ensure touch targets are comfortable, and preserve loading, error, disabled, and empty states.
- Do not edit generated files.

## Review Focus

- **Pending tenant actions at narrow widths:** both Duyệt and Từ chối must remain visible and call APPROVED and REJECTED respectively. Verify in Task 2 at 390px.
- **Quota editing and non-pending tenant actions:** zero remains valid, negative values show the existing validation error, and APPROVED/SUSPENDED tenants retain Khóa/Mở khóa. Verify in Task 2 at 390px and 1280px.
- **Settlement actions and filters:** FAILED and PAUSED_GAS_QUOTA show Retry; other statuses do not, and filters remain usable without page-level horizontal overflow. Verify in Task 3 at 390px and 1280px.
- **Long audit values:** long target IDs and details remain accessible and do not widen the page; details must not disappear silently. Verify in Task 4 at 390px.
- **Loading, error, and empty states:** responsive layouts must preserve the existing states instead of rendering malformed or blank card/table regions. Verify in Tasks 2–4.

---

### Task 1: Scope and tune the shared admin shell

**Files:**
- Modify: `frontend/app/admin/layout.tsx`
- Modify: `frontend/app/globals.css`

**Interfaces:**
- Produces: `.admin-portal` root class used to scope admin-only responsive CSS; merchant pages keep existing shared portal styles.
- Consumes: existing `portal-shell`, `portal-sidebar`, `portal-nav`, `portal-topbar`, and `portal-main` structure.

- [ ] **Step 1: Add the admin-only root scope**

Add `admin-portal` to the admin root `portal-shell` element. Do not change route guards, navigation items, auth state, or logout behavior.

- [ ] **Step 2: Tune responsive shell rules**

In `globals.css`, scope any new admin-specific rules to `.admin-portal`. Keep the desktop sidebar/topbar; retain the compact horizontal mobile navigation and ensure the breadcrumb, admin avatar, page controls, and content do not cause page-level horizontal overflow. Keep focus indicators visible.

- [ ] **Step 3: Verify the shared shell**

Run the app with an existing admin session and inspect `/admin`, `/admin/tenants`, and `/admin/audit-logs` at 390px, 768px, and 1280px. Confirm navigation remains reachable, header controls do not overlap, and the merchant portal is unaffected.

---

### Task 2: Make tenant management responsive

**Files:**
- Modify: `frontend/app/admin/tenants/page.tsx`
- Modify: `frontend/app/globals.css`

**Interfaces:**
- Consumes: existing `TenantItem`, `updateStatus(id, status)`, `updateGasQuota(id, fallbackQuota)`, loading/error/busy state, and `/api/admin/tenants` responses.
- Produces: desktop table plus a narrow-screen card view from the same tenant data and handlers.

- [ ] **Step 1: Make the page heading and refresh control wrap**

Adjust the tenant page heading/action row so the title, explanatory copy, and Làm mới button stack or wrap cleanly at 390px. Preserve the existing button action.

- [ ] **Step 2: Add the narrow-screen tenant cards**

Render each tenant as a labeled card at 900px and below. Show business name and status first, followed by email/phone/plan, gas usage and quota input/Set action, then the status-appropriate action buttons. Keep Duyệt and Từ chối together for PENDING tenants; retain Khóa for APPROVED and Mở khóa for SUSPENDED. Use comfortable touch targets and retain disabled state while that tenant is busy.

- [ ] **Step 3: Keep the desktop table usable**

Keep the existing table above 900px, but replace the clipping `overflow-hidden` behavior with a contained horizontal-scroll wrapper if the table exceeds available width. Keep the action column sticky/reachable while scrolling. Do not change table data or status behavior.

- [ ] **Step 4: Preserve loading, error, and empty states in both views**

Ensure loading and no-tenant messages remain visible without empty card shells; keep API errors visible above the list.

- [ ] **Step 5: Verify tenant workflows**

At 390px, confirm a PENDING tenant shows both actions without horizontal scrolling and that clicking them still sends APPROVED or REJECTED. Confirm quota zero is accepted, a negative quota shows the existing error, and the Set action stays visible. At 1280px, confirm the desktop table and actions remain usable. Check loading, error, and empty states.

---

### Task 3: Make dashboard settlement controls responsive

**Files:**
- Modify: `frontend/app/admin/page.tsx`
- Modify: `frontend/app/globals.css`

**Interfaces:**
- Consumes: existing dashboard, metrics, reconciliation, anchor, settlement state, filters, `handleRetry`, `handleRunReconcile`, and `handleCreateAnchor`.
- Produces: existing desktop settlement table plus labeled settlement cards on narrow screens; all current actions keep their existing API calls.

- [ ] **Step 1: Make status filters wrap or stay within their own row**

Keep all five filter choices (`Tất cả`, PENDING, SETTLED, FAILED, PAUSED_GAS_QUOTA) accessible at 390px without widening the page. Preserve selected-state styling and `loadData` behavior.

- [ ] **Step 2: Add narrow-screen settlement cards**

Show event type, customer, sequence, gas, status, digest/error, and the existing Retry button in labeled cards at 900px and below. Keep Retry visible for FAILED and PAUSED_GAS_QUOTA only, with the current busy label and disabled behavior. Retain the desktop table above 900px and keep its action column reachable while scrolling.

- [ ] **Step 3: Preserve operational panels and data states**

Keep summary metrics and reconciliation/anchor panels responsive and preserve their existing buttons, status values, loading/error handling, and empty messages. Ensure settlement cards and filters do not overflow the viewport.

- [ ] **Step 4: Verify dashboard controls**

At 390px, confirm each filter is usable and FAILED/PAUSED_GAS_QUOTA show Retry while PENDING/SETTLED do not. At 1280px, confirm the table remains usable. Check empty settlement, error, and busy-action states.

---

### Task 4: Make audit logs readable on narrow screens

**Files:**
- Modify: `frontend/app/admin/audit-logs/page.tsx`
- Modify: `frontend/app/globals.css`

**Interfaces:**
- Consumes: existing `AuditLogItem`, audit-log API response, loading/error state, and `loadLogs`.
- Produces: existing desktop table plus labeled audit cards on narrow screens; no new API or filtering behavior.

- [ ] **Step 1: Make the audit page heading and refresh control wrap**

Allow the title, description, and Làm mới button to stack/wrap at 390px without clipping.

- [ ] **Step 2: Add narrow-screen audit cards**

Show timestamp, actor/role, action, target type/ID, result, and details with clear labels. Long IDs and details must wrap or remain available through an explicit accessible disclosure; do not rely on hover-only title text on mobile. Retain the desktop table above 900px.

- [ ] **Step 3: Preserve loading, error, and empty states**

Keep the existing state messages visible in the correct responsive view.

- [ ] **Step 4: Verify audit logs**

At 390px, inspect a record with long target ID and details; confirm all values remain available without page-level horizontal scrolling. At 1280px, confirm the desktop table still works. Check loading, error, and empty states.

---

### Task 5: Run admin portal regression checks

**Files:**
- No source files unless verification exposes a defect.

- [ ] **Step 1: Run the frontend linter**

Run from `frontend/`: `npm run lint`

Expected: ESLint exits successfully with no new errors.

- [ ] **Step 2: Build the frontend**

Run from `frontend/`: `npm run build`

Expected: Next.js production build completes successfully.

- [ ] **Step 3: Complete viewport verification**

Inspect `/admin`, `/admin/tenants`, and `/admin/audit-logs` at 390px, 768px, and 1280px. Confirm there is no page-level horizontal overflow; only larger desktop table containers may scroll horizontally. Confirm all actions remain visible, keyboard focus is apparent, and the merchant portal has no visual regression.
