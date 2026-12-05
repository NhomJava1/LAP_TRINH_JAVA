# Auth-aware home navigation design

## Intent

When a signed-in user follows the OctaPoint link from a portal, keep the public landing page but replace its login and registration actions with a link to the user's portal.

## Approaches

- Redirect signed-in users from `/` to their portal. This is direct, but prevents them from viewing the public landing page while signed in.
- Keep `/` public and make its header actions depend on authentication. This preserves the landing page and gives signed-in users a clear route back to their workspace. **Chosen.**

## Design

Use the persisted auth store after hydration. Signed-out users keep the existing Login and Register links. Signed-in ADMIN users see a link to `/admin`; MERCHANT and STAFF users see a link to `/merchant`. Avoid showing signed-out actions before auth hydration completes, so they do not flash for signed-in users.

This is presentation and navigation only; existing server/API authorization remains authoritative. Do not add automatic redirects or change login/session validation.
