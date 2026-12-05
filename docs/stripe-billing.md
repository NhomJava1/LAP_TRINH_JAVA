# Stripe subscription billing

Core keeps Stripe credentials on the server. Without a complete configuration it reports billing as `UNAVAILABLE` and rejects plan changes with `503 BILLING_UNAVAILABLE`; it never substitutes the estimated transaction fee for a payment.

Configure these backend environment variables to enable subscription checkout:

- `STRIPE_SECRET_KEY`: a Stripe test-mode secret key for local acceptance, or a restricted production key in production.
- `STRIPE_WEBHOOK_SECRET`: the signing secret for the configured webhook endpoint.
- `STRIPE_PRICE_STARTER`, `STRIPE_PRICE_GROWTH`, and `STRIPE_PRICE_ENTERPRISE`: recurring Stripe Price IDs for each plan. Create all three in the same Stripe account and currency.
- `STRIPE_SUCCESS_URL` and `STRIPE_CANCEL_URL`: absolute merchant portal URLs for Checkout return and cancellation.

To exercise the flow in Stripe test mode, start Core with those test values, then forward Stripe CLI events to `POST /api/webhooks/stripe`:

```sh
stripe listen --forward-to localhost:8080/api/webhooks/stripe
```

Configure the endpoint to deliver `checkout.session.completed`, `checkout.session.expired`, `customer.subscription.created`, `customer.subscription.updated`, `customer.subscription.deleted`, `invoice.created`, `invoice.finalized`, `invoice.paid`, `invoice.payment_failed`, `invoice.voided`, `invoice.marked_uncollectible`, `payment_intent.succeeded`, and `payment_intent.payment_failed`. The CLI signing secret is local to that listener and must match `STRIPE_WEBHOOK_SECRET`.

The merchant plan endpoint requires an owner JWT, an approved tenant, and an `Idempotency-Key`. It creates a hosted subscription Checkout Session for a tenant without an active subscription, or requests a subscription item price change with proration for an active subscription. Core updates the tenant's selected plan from signed subscription events. Invoices and payment intents are kept by Stripe IDs and webhook event IDs are stored once; Stripe's signature timestamp tolerance is five minutes.

Local provider contract and webhook tests use deterministic fixtures and Stripe's signature helper. They do not contact Stripe. Before live acceptance, use a dedicated Stripe sandbox, verify the portal return URLs, deliver each configured webhook event, and compare persisted invoice/payment state with the sandbox Dashboard. No live Stripe verification is included in the local test result.
