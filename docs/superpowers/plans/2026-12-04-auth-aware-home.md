# Auth-aware Home Navigation Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Show logged-in users a link to the portal for their role instead of Login and Register actions on the public home page.

**Architecture:** Keep `app/page.tsx` as a server-rendered landing page and move only its account actions into a small client component. The component reads the persisted Zustand auth store after hydration and selects the portal destination from the role.

**Tech Stack:** Next.js 16 App Router, React 19, TypeScript, Zustand persist, existing global CSS.

**Spec:** `docs/superpowers/specs/2026-12-04-auth-aware-home-design.md`

## Global Constraints

- Signed-out users keep the existing Login and Register links.
- Signed-in ADMIN users see a link to `/admin`; signed-in MERCHANT and STAFF users see a link to `/merchant`.
- Do not show signed-out actions until auth-store hydration completes.
- This change affects presentation/navigation only; existing server/API authorization remains authoritative.
- Do not add automatic redirects or change login/session validation.

## Review Focus

- Persisted auth state is not hydrated yet: signed-out actions must not flash before the role is known.
- ADMIN role with a token: the sole action must point to `/admin`.
- MERCHANT role with a token: the sole action must point to `/merchant`.
- STAFF role with a token: the sole action must point to `/merchant`.
- Missing token or role: retain both existing signed-out actions.

---

### Task 1: Add role-aware home account actions

**Files:**
- Create: `frontend/app/homeAuthActions.mjs` (pure role/auth-state decision helper with JSDoc types)
- Create: `frontend/app/HomeAuthActions.tsx`
- Modify: `frontend/app/page.tsx` (replace the static header navigation with the client component)
- Test: `frontend/test/homeAuthActions.test.mjs`

**Interfaces:**
- Produces: `resolveHomeActions(input: { hasHydrated: boolean; token: string | null; role: 'ADMIN' | 'MERCHANT' | 'STAFF' | null }): HomeAccountAction[]` from `frontend/app/homeAuthActions.mjs`, where `HomeAccountAction` is `{ href: string; label: string; className: 'button button-quiet' | 'button button-primary'; showArrow: boolean }`.
- Consumes: `useAuthStore()` fields `token`, `role`, and `hasHydrated` from `frontend/store/autoStore.ts`, passed to `resolveHomeActions`.
- Produces: a header `<nav aria-label="Điều hướng chính">` that renders the correct actions after hydration.

- [ ] **Step 1: Write the auth-state decision tests**

-  In `frontend/test/homeAuthActions.test.mjs`, cover unhydrated state (no actions), signed-out state (Login and Register, including a missing token and a missing role), ADMIN route, MERCHANT route, and STAFF route. Assert the exact action objects, including `href`, Vietnamese `label`, `className`, and `showArrow`.

- [ ] **Step 2: Run the tests and verify they fail for the missing resolver**

  Run `node --experimental-strip-types --test test/homeAuthActions.test.mjs` from `frontend/`.
  Expected: all five tests fail because `resolveHomeActions` is not implemented yet.

- [ ] **Step 3: Implement the pure auth-state decision helper**

  Implement `resolveHomeActions` in `frontend/app/homeAuthActions.mjs` with the exact JSDoc input and output types above. Return no actions before hydration; otherwise return signed-out links if token or role is missing, or one role-specific portal action when both are present.

- [ ] **Step 4: Run the tests and verify they pass**

  Run `node --experimental-strip-types --test test/homeAuthActions.test.mjs` from `frontend/`.
  Expected: all five tests pass.

- [ ] **Step 5: Implement and wire the client navigation**

  Add `HomeAuthActions` as a client component. Read `token`, `role`, and `hasHydrated` from `useAuthStore()`, call `resolveHomeActions`, and render the returned links. Reuse the existing button classes and Vietnamese labels. Import the component in `frontend/app/page.tsx` and replace only its static header `<nav>`, keeping the landing page server-rendered.

- [ ] **Step 6: Verify the five auth-state cases in the browser**

  At `/`, verify: (1) before hydration no account links are shown; (2) signed out shows Login and Register; (3) ADMIN with a token shows only `/admin`; (4) MERCHANT with a token shows only `/merchant`; and (5) STAFF with a token shows only `/merchant`.

- [ ] **Step 7: Run frontend validation**

  Run `npm run lint` and `npm run build` from `frontend/`. Both commands must pass.
