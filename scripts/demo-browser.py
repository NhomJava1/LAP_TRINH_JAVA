"""Optional real-browser acceptance: python scripts/demo-browser.py (requires Playwright)."""
import json
import re
import time
from pathlib import Path
from playwright.sync_api import sync_playwright

root = Path(__file__).resolve().parent.parent
accounts = json.loads((root / '.demo/accounts.local.json').read_text())
env = {}
for line in (root / '.env').read_text().splitlines():
    match = re.match(r'^([A-Z_]+)=(.*)$', line)
    if match:
        env[match[1]] = match[2].strip().strip("\"'")
output = root / '.demo/screenshots'
output.mkdir(parents=True, exist_ok=True)
checks = []

with sync_playwright() as p:
    browser = p.chromium.launch(headless=True)
    page = browser.new_page(viewport={"width": 1440, "height": 1000})
    errors = []
    page.on('pageerror', lambda error: errors.append(str(error)))

    def login(email, password, destination):
        page.context.clear_cookies()
        page.goto('http://localhost:3000/login', wait_until='networkidle')
        page.evaluate('localStorage.clear()')
        page.reload(wait_until='networkidle')
        page.locator('input[type=email]').fill(email)
        page.locator('input[type=password]').fill(password)
        page.locator('button[type=submit]').click()
        page.wait_for_url(f'**/{destination}', timeout=20000)

    def visit(path, api_path, label):
        with page.expect_response(lambda response: api_path in response.url and response.status == 200):
            page.goto(f'http://localhost:3000{path}', wait_until='domcontentloaded')
        page.wait_for_timeout(500)
        assert page.locator('h1').count() > 0, label
        page.screenshot(path=str(output / f'{label}.png'), full_page=True)
        checks.append(label)

    login(accounts['owner'], accounts['password'], 'merchant')
    for path, api, label in [
        ('/merchant', '/api/portal/dashboard', 'merchant-dashboard'),
        ('/merchant/history', '/api/portal/transactions', 'merchant-history'),
        ('/merchant/analytics', '/api/portal/analytics', 'merchant-analytics'),
        ('/merchant/api-keys', '/api/portal/api-keys', 'merchant-keys'),
        ('/merchant/rule-config', '/api/portal/rules', 'merchant-rules'),
        ('/merchant/settings', '/api/portal/billing', 'merchant-settings'),
    ]:
        visit(path, api, label)
    page.goto('http://localhost:3000/merchant/transactions', wait_until='networkidle')
    inputs = page.locator('form input')
    customer = f'BROWSER-{int(time.time())}'
    inputs.nth(0).fill(customer)
    inputs.nth(1).fill(f'ORDER-{int(time.time())}')
    page.locator('input[type=number]').fill('100000')
    with page.expect_response(lambda response: '/api/portal/transactions/issue' in response.url) as issued:
        page.locator('button[type=submit]').click()
    assert issued.value.status == 200
    assert issued.value.json()['balance'] == 100
    page.get_by_role('tab', name='Đổi điểm', exact=True).click()
    inputs.nth(1).fill(f'REDEEM-{int(time.time())}')
    page.locator('input[type=number]').fill('30')
    with page.expect_response(lambda response: '/api/portal/transactions/redeem' in response.url) as redeemed:
        page.locator('button[type=submit]').click()
    assert redeemed.value.status == 200
    assert redeemed.value.json()['remainingBalance'] == 70
    checks.append('browser-issue-redeem')
    page.goto('http://localhost:3000/merchant/history', wait_until='domcontentloaded')
    page.get_by_text(customer, exact=True).first.wait_for()
    deadline = time.monotonic() + 180
    while time.monotonic() < deadline:
        rows = page.locator('tr').filter(has_text=customer)
        if rows.filter(has_text='SETTLED').count() >= 2:
            break
        page.wait_for_timeout(2000)
    else:
        raise AssertionError('Browser-created transactions did not settle')
    page.screenshot(path=str(output / 'browser-settled.png'), full_page=True)

    login(accounts['staff'], accounts['password'], 'merchant')
    visit('/merchant/history', '/api/portal/transactions', 'staff-history')
    page.goto('http://localhost:3000/merchant/transactions', wait_until='networkidle')
    assert page.locator('button[type=submit]').is_disabled()
    checks.append('staff-cannot-write')

    login(env['DEFAULT_ADMIN_EMAIL'], env['DEFAULT_ADMIN_PASSWORD'], 'admin')
    for path, api, label in [
        ('/admin', '/api/admin/dashboard', 'admin-dashboard'),
        ('/admin/tenants', '/api/admin/tenants', 'admin-tenants'),
        ('/admin/audit-logs', '/api/admin/audit-logs', 'admin-audit'),
    ]:
        visit(path, api, label)
    assert not errors, errors
    browser.close()

(root / '.demo/browser-acceptance.json').write_text(json.dumps({"checks": checks}, indent=2))
print(f'Browser acceptance passed: {len(checks)} checks; screenshots in .demo/screenshots')
