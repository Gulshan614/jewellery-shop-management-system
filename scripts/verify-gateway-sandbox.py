"""Local HTTP smoke check. Only run against the isolated sandbox demo on 8081."""
import json
import subprocess
import time
import sys
import urllib.error
import urllib.request
import uuid
from datetime import datetime, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
BASE = 'http://127.0.0.1:8081'
PHP = '/opt/homebrew/opt/php@8.4/bin/php'
checks = []
created = []


def check(condition, description):
    if not condition:
        raise AssertionError(description)
    checks.append(description)


def request(method, path, body=None, token=None, expected=200, headers=None, raw=None):
    data = raw if raw is not None else (json.dumps(body).encode() if body is not None else None)
    h = {'Content-Type': 'application/json', 'Accept': 'application/json'}
    if token:
        h['Authorization'] = 'Bearer ' + token
    h.update(headers or {})
    req = urllib.request.Request(BASE + path, data=data, method=method, headers=h)
    try:
        response = urllib.request.urlopen(req, timeout=20)
    except urllib.error.HTTPError as error:
        response = error
    check(response.code == expected, method + ' ' + path + ' returns ' + str(expected))
    content = response.read()
    return json.loads(content) if content else None


if sys.argv[1:]:
    if sys.argv[1] != '--auto' or len(sys.argv)<3:
        raise SystemExit('Usage: --auto SUBTOTAL [INSTALLMENT ...] (remainder collected automatically)')
    from decimal import InvalidOperation
    from sandbox_receipts import plan, run_demo
    try:
        schedule = plan(sys.argv[2:])
    except (InvalidOperation, ValueError) as error:
        raise SystemExit('Invalid sandbox amounts: ' + str(error))

request('GET', '/api/payment-gateway/sandbox/sessions/' + str(uuid.uuid4()), expected=401)
admin = request('POST', '/api/auth/login', {'email': 'sandbox-admin@example.test', 'password': 'Sandbox-only-password-123'})['accessToken']
run = str(uuid.uuid4()).replace('-', '')[:12]
customer = request('POST', '/api/customers', {'name': 'Gateway Sandbox ' + run,  'phone': '9'+str(uuid.uuid4().int % 1000000000).zfill(9), 'email': run+'@example.test', 'address': 'Sandbox only'}, admin, 201)

if sys.argv[1:]:
    run_demo(schedule, request, check, admin, customer, ROOT, PHP)
    raise SystemExit(0)

for outcome, expected in [('success', 'COMPLETED'), ('failed', 'FAILED'), ('expired', 'PENDING')]:
    order = request('POST', '/api/v1/orders', {'customerId': customer['id'], 'discountAmount': 0, 'items': [{'productId': 1, 'quantity': 1, 'netWeight': 1, 'ratePerGramSnapshot': 100, 'makingChargeSnapshot': 0, 'taxSnapshot': 3}]}, admin, 201)
    invoice = request('POST', '/api/billing/invoices', {'customerId': customer['id'], 'orderId': order['id'], 'items': [{'productId': 1, 'netWeight': 1, 'ratePerGram': 100, 'makingChargeType': 'FIXED', 'makingChargeValue': 0}], 'discountType': 'NONE', 'discountValue': 0}, admin, 201)
    body = {'requestId': str(uuid.uuid4()), 'orderId': order['id'], 'amount': 103}
    session = request('POST', '/api/payment-gateway/sandbox/sessions', body, admin)
    check(session['test'] is True and session['paymentStatus'] == 'PENDING', outcome + ': sandbox pending payment')
    again = request('POST', '/api/payment-gateway/sandbox/sessions', body, admin)
    check(again['paymentId'] == session['paymentId'], outcome + ': idempotent retry keeps payment ID')
    request('POST', '/api/payments/' + str(session['paymentId']) + '/confirm', token=admin, expected=400)
    with urllib.request.urlopen(session['paymentUrl'], timeout=10) as response:
        check(response.status == 200 and b'Sandbox' in response.read(), outcome + ': actual Laravel sandbox checkout renders')
    fixture = subprocess.run([PHP, str(ROOT/'scripts/gateway-sandbox-fixture.php'), 'simulate', body['requestId'], outcome], cwd=ROOT, capture_output=True, timeout=30)
    check(fixture.returncode == 0, outcome + ': upstream sandbox simulator succeeded')
    event = json.loads(fixture.stdout)
    path = '/api/payment-gateway/sandbox/webhook'
    request('POST', path, raw=event['body'].encode(), expected=401)
    for _ in range(2):
        request('POST', path, raw=event['body'].encode(), headers={'X-Signature': event['signature']})
    result = request('GET', '/api/payment-gateway/sandbox/sessions/' + body['requestId'], token=admin)
    check(result['paymentStatus'] == expected, outcome + ': signed callback updates local payment')
    payment = request('GET', '/api/payments/' + str(session['paymentId']), token=admin)
    check(payment['test'] is True, outcome + ': normal Payment response is explicitly marked test')
    result = request('POST', '/api/payment-gateway/sandbox/sessions/' + body['requestId'] + '/reconcile', token=admin)
    check(result['paymentStatus'] == expected, outcome + ': reconciliation preserves state')
    invoice_result = request('GET', '/api/billing/invoices/' + str(invoice['id']), token=admin)
    check(invoice_result['status'] == ('PAID' if outcome == 'success' else 'GENERATED'), outcome + ': invoice state is correct')
    order_result = request('GET', '/api/v1/orders/id/' + str(order['id']), token=admin)
    check(order_result['paymentStatus'] == ('PAID' if outcome == 'success' else 'UNPAID'), outcome + ': Order payment state is correct')
    if outcome == 'success':
        request('POST', '/api/payments/' + str(session['paymentId']) + '/refund', {'amount': 1, 'reason': 'Sandbox is not a bank refund'}, admin, 400)
    created.append({'outcome': outcome, 'payment_id': session['paymentId'], 'request_id': body['requestId'], 'gateway_order_id': session['gatewayOrderId']})

report = {'verified_at': datetime.now(timezone.utc).isoformat(), 'target': BASE, 'upstream': '1c221cfcd2cad3d638b6ecb34574446ff26bb274', 'checks_passed': len(checks), 'failures': 0, 'real_money': False, 'databases': 'isolated H2 demo and upstream SQLite acceptance fixture', 'webhook_delivery': 'actual upstream outbox/signature delivered over loopback HTTP by the local fixture runner; public queue delivery not tested', 'records': created, 'checks': checks}
p = ROOT / 'postman/results' / (datetime.now().date().isoformat()+'-gateway-sandbox-http.json')
p.write_text(json.dumps(report, indent=2) + '\n')
print(str(len(checks)) + ' sandbox HTTP checks passed; zero failures. No real payments or shop records used.')
