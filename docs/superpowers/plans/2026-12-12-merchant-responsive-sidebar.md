# Merchant Responsive Sidebar Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Merchant portal shows fixed left sidebar on desktop (≥1024px) and hamburger dropdown on mobile (<1024px), replacing the current always-hamburger behavior.

**Architecture:** `frontend/app/merchant/layout.tsx` renders both `<aside className="portal-sidebar">` (desktop) and the existing topbar hamburger + dropdown (mobile). CSS media queries control visibility. Role filtering, active route highlighting, and logout remain identical to current behavior.

**Tech Stack:** Next.js 16 App Router, React 19, lucide-react, plain CSS in `frontend/app/globals.css`.

**Spec:** docs/superpowers/specs/2026-12-05-merchant-hamburger-nav-design.md (behavior constraints reused)

## Global Constraints

- Keep merchant role filtering (`ownerOnly`) and `aria-current="page"` behavior.
- Keep `tenantStatus` badge and status notice unchanged.
- Do not touch admin layout or backend.
- Verify with `npm run lint` and `npm run build` from `frontend/`.

## Review Focus

| Input / condition | Expected behavior |
|-------------------|-------------------|
| Desktop (≥1024px) viewport, merchant role | Sidebar visible, hamburger hidden, navigation works |
| Mobile (<1024px) viewport, merchant role | Sidebar hidden, hamburger visible, dropdown opens/closes |
| Resize desktop→mobile | Sidebar hides, hamburger shows, no layout shift |
| Resize mobile→desktop | Hamburger hides, sidebar shows, no layout shift |
| Staff role on any viewport | Only non-ownerOnly items in sidebar/dropdown |

---

### Task 1: Add merchant sidebar markup to layout

**Files:**
- Modify: `frontend/app/merchant/layout.tsx`

**Interfaces:**
- Consumes: existing `navItems`, `role`, `pathname`, `tenantStatus`, `email`, `logout` from `useAuthStore`
- Produces: `<aside className="portal-sidebar">` with brand, workspace card, nav, status; topbar hamburger with `aria-expanded`, `aria-controls="portal-nav-menu"`

- [ ] **Step 1.1: Add sidebar rendering**

Restore `<aside className="portal-sidebar">` above `<div className="portal-workspace">` containing:
- Brand link (href="/merchant")
- Workspace card (merchant avatar + name)
- Caption "Quản trị cửa hàng"
- `<nav className="portal-nav">` mapping `visibleItems` to Links with `aria-current="page"`
- `sidebar-status` badge using `tenantStatus`
- `portal-logout` button calling `handleLogout`

- [ ] **Step 1.2: Keep existing topbar hamburger + dropdown**

Keep current mobile dropdown (`#portal-nav-menu`, `.portal-nav-menu`, `.portal-nav-dropdown`) unchanged.

- [ ] **Step 1.3: Update workspace class**

Change wrapper from `portal-workspace--flat` to `portal-workspace` so it receives `margin-left: 258px` on desktop.

- [ ] **Step 1.4: Verify**

Run: `cd frontend && npm run lint && npm run build`
Expected: exit 0.

---

### Task 2: Add responsive CSS for merchant sidebar/hamburger

**Files:**
- Modify: `frontend/app/globals.css`

**Interfaces:**
- Consumes: `.portal-sidebar`, `.portal-workspace`, `.topbar-menu-btn`, `.portal-nav-menu` classes
- Produces: Media query rules hiding/showing elements at 1024px breakpoint for merchant portal

- [ ] **Step 2.1: Add merchant-specific responsive rules**

Add after existing `@media (max-width: 1023px)` block (around line 2289):

```css
@media (max-width: 1023px) {
  .merchant-portal .portal-sidebar {
    display: none;
  }
  .merchant-portal .portal-workspace {
    width: 100%;
    margin-left: 0;
  }
  .merchant-portal .topbar-menu-btn {
    display: grid;
  }
}

@media (min-width: 1024px) {
  .merchant-portal .topbar-menu-btn {
    display: none;
  }
  .merchant-portal .portal-nav-menu {
    display: none !important;
  }
}
```

- [ ] **Step 2.2: Add merchant-portal class to layout root**

Update `frontend/app/merchant/layout.tsx` root `<div>` to include `merchant-portal` class.

- [ ] **Step 2.3: Verify**

Run: `cd frontend && npm run lint && npm run build`
Expected: exit 0.

---

### Task 3: Update responsive E2E checks

**Files:**
- Modify: `frontend/e2e/verify_responsive_layout.py`

**Interfaces:**
- Consumes: `VIEWPORTS`, `MERCHANT_ROUTES`, `MERCHANT_AUTH_STATE`
- Produces: Correct assertions for sidebar visible on desktop, hamburger on mobile

- [ ] **Step 3.1: Update merchant interactive test**

Change merchant hamburger test to only run on mobile viewports (375×812, 768×1024). Add assertion that sidebar is visible on desktop viewports (1024×768, 1440×900).

```python
# Desktop viewports: sidebar visible, hamburger hidden
if vw >= 1024:
    sidebar = page.locator(".portal-sidebar")
    assert sidebar.is_visible()
    menu_btn = page.locator("button.topbar-menu-btn")
    assert not menu_btn.is_visible()
else:
    # Mobile: hamburger test as before
```

- [ ] **Step 3.2: Run E2E test locally (optional, needs Playwright)**

```powershell
cd frontend && python -m pytest e2e/verify_responsive_layout.py -v -k "merchant_menu"
```

Expected: tests pass.

---

### Task 4: Verify full flow

- [ ] **Step 4.1: Manual visual check**

Run:
```powershell
cd frontend && npm run dev
```
Open `http://localhost:3000/merchant` with devtools at 1440×900 (sidebar visible) and 375×812 (hamburger visible).

- [ ] **Step 4.2: Commit**

```bash
git add frontend/app/merchant/layout.tsx frontend/app/globals.css frontend/e2e/verify_responsive_layout.py
git commit -m "SCRUM-0: merchant responsive sidebar + hamburger on mobile"
```