# Responsive Admin Portal Design

## Intent

Make the OctaPoint admin portal usable across desktop, tablet, and mobile. The
immediate issue is that the Tenants page clips the rightmost actions on narrow
screens, preventing admins from approving or rejecting a registration.

## Goals

- Keep all tenant actions reachable without horizontal scrolling on phones.
- Preserve the dense table workflow on desktop.
- Make dashboard and audit-log content readable and operable on narrow screens.
- Keep shared admin navigation and page headers usable at all supported widths.
- Preserve existing Vietnamese copy, API calls, and business behavior.

## Non-goals and anti-goals

- Do not change backend APIs, tenant status transitions, quota rules, or retry
  semantics.
- Do not add sorting, search, pagination, bulk actions, or new admin features.
- Do not redesign the merchant portal or change the overall OctaPoint visual
  identity.
- Avoid layouts that hide important values or require sideways scrolling to
  reach an action on mobile.

## Current state and constraints

- The admin portal has three pages: dashboard, tenant management, and audit
  logs, all inside a shared admin layout.
- The mobile shell currently turns the sidebar navigation into a horizontal
  row at 680px and hides the workspace card.
- The global portal table style enforces a 620px minimum width.
- The Tenants page places a six-column table inside an `overflow-hidden`
  wrapper, so the table can be clipped instead of exposing a usable scroll
  area. Its approve/reject buttons are in the far-right column.
- Audit logs and dashboard settlements already have horizontal-scroll wrappers,
  but their wide tables are still hard to use on a phone.
- Dashboard summary grids and the reconciliation/anchor panels already stack
  responsively and should retain their existing data and actions.

## Approaches

### A. Desktop tables, mobile cards — selected

Keep the desktop table workflow. At compact widths, render tenant, audit-log,
and settlement rows as labeled cards. Tenant approval/rejection, quota editing,
and settlement retry controls remain visible in each card. Keep table overflow
contained on larger screens, with action columns available while scanning.

**Trade-off:** Some row presentation is duplicated between the desktop and
mobile views, but each view can be optimized for its screen and actions remain
immediately accessible.

### B. Tables at every width, with pinned actions

Keep every data set as a table and pin action columns to the right edge, so
actions remain visible while the user scrolls through the other columns.

**Trade-off:** This preserves a single dense representation but still makes
mobile users swipe horizontally to inspect data and creates a cramped reading
area.

## Selected design

Use approach A. The user selected the mobile-card option after comparing
mockups. Continue the existing quiet teal/green palette and established portal
components rather than introducing a new design system.

- **Shared admin shell:** Keep the desktop sidebar and topbar. At mobile widths,
  preserve compact horizontal navigation, prevent header controls from
  colliding, and keep page content within the viewport.
- **Tenants:** Keep a desktop table. At phone and narrow-tablet widths, show each
  tenant as a card with business name/status first, then email and plan, gas
  usage/quota, quota input and Set action, and status-appropriate actions.
  Pending tenants show Duyệt and Từ chối together. Approved and suspended
  tenants retain Khóa and Mở khóa respectively. The mobile view must not
  require horizontal scrolling to reach these controls.
- **Dashboard:** Retain the existing summary and operational panels. On narrow
  screens, stack panels, allow status filters to wrap or scroll within their
  own control row, and show settlement rows as labeled cards with Retry visible
  for FAILED and PAUSED_GAS_QUOTA events. Desktop keeps the table.
- **Audit logs:** Keep the desktop table. Use labeled cards on narrow screens
  for timestamp, actor/role, action, target, result, and details; long values
  remain readable or explicitly expandable rather than silently lost.
- **Responsive threshold:** Start the table-to-card change around 760px, then
  tune only as needed so controls fit without clipping. Retain the existing
  680px shell breakpoint unless verification demonstrates it needs adjustment.
- **Interaction and accessibility:** Keep native buttons and links, provide
  visible keyboard focus, ensure touch targets are comfortable, and preserve
  existing loading, error, disabled, and empty states.

## Constraints

- Use the existing Next.js App Router, React, Tailwind utility classes, and
  `globals.css` patterns.
- Keep state mutations and API integration in the existing page components.
- Do not edit generated files.
- Preserve existing admin authorization and backend-enforced security.

## Validation

- Review Tenants, Dashboard, and Audit Logs at 390px, 768px, and 1280px widths.
- Confirm every tenant action and settlement retry control is visible and
  usable on mobile without horizontal page scrolling.
- Confirm wide desktop tables remain readable and can be scrolled within their
  own container if required.
- Run `npm run lint` and `npm run build` from `frontend/`.
