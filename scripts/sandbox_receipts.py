"""Exercise arbitrary installments through the local Laravel sandbox only."""
from decimal import Decimal, ROUND_HALF_UP
import json
import subprocess
from urllib.parse import urlsplit
import urllib.request
import uuid


def money(value):
    n = Decimal(str(value))
    if not n.is_finite() or n <= 0 or n > 999999999 or n != n.quantize(Decimal('.01')):
        raise ValueError('Use positive INR amounts with up to two decimal places.')
    return n


def plan(args):
    subtotal = money(args[0])
    tax = (subtotal * Decimal('.03')).quantize(Decimal('.01'), rounding=ROUND_HALF_UP)
    total = subtotal + tax
    parts = [money(v) for v in args[1:]]
    if sum(parts) < total:
        parts.append(total - sum(parts))
    if sum(parts) != total or any(not 1 <= n <= 100000 for n in parts):
        raise ValueError('Installments including the remaining balance must be INR 1–100000 and fit the bill.')
    return subtotal, tax, total, parts


def order_body(products, customer, subtotal):
    ring = next(p for p in products['content'] if p['name'] == 'Demo ring')
    cents = int(money(subtotal) * 100)
    qty = (cents + 504999) // 505000
    return dict(customerId=customer['id'], discountAmount=(qty*505000-cents)/100,
                items=[dict(productId=ring['id'], quantity=qty)])


def create_bill(request, admin, customer, subtotal):
    products = request('GET', '/api/products?active=true&size=100', token=admin)
    order = request('POST', '/api/orders', order_body(products, customer, subtotal), admin, 201)
    invoice = request('POST', '/api/payment-gateway/sandbox/desk/orders/'+str(order['id'])+'/bill', {}, admin)
    return order, invoice


def run_demo(schedule, request, check, admin, customer, root, php):
    subtotal, tax, total, parts = schedule
    order, invoice = create_bill(request, admin, customer, subtotal)
    check(money(invoice['grandTotal']) == money(order['totalAmount']) == total, 'Bill and order match')
    print(f"Sandbox order {order['id']} | invoice {invoice['id']} | INR {total:.2f}", flush=True)
    paid = Decimal(0)
    sessions = '/api/payment-gateway/sandbox/sessions'
    rows = []
    for amount in parts:
        key = str(uuid.uuid4())
        body = {'requestId': key, 'orderId': order['id'], 'amount': float(amount)}
        session = request('POST', sessions, body, admin)
        check(session['test'] is True and session['paymentStatus'] == 'PENDING', 'Pending sandbox charge')
        url = urlsplit(session['paymentUrl'])
        check((url.scheme, url.netloc) == ('http', '127.0.0.1:8090'), 'Loopback checkout')
        class NoRedirect(urllib.request.HTTPRedirectHandler):
            def redirect_request(self, *args):
                return None
        with urllib.request.build_opener(NoRedirect).open(url.geturl(), timeout=10) as page:
            check(b'Sandbox' in page.read(), 'Sandbox checkout rendered')
        fixture = subprocess.run([php, str(root/'scripts/gateway-sandbox-fixture.php'),
                                  'simulate', key, 'success'], capture_output=True, timeout=30, cwd=root)
        check(fixture.returncode == 0, 'Laravel test simulator')
        event = json.loads(fixture.stdout)
        # Relay the actual signed outbox event twice to exercise duplicate delivery.
        for _ in range(2):
            request('POST', '/api/payment-gateway/sandbox/webhook', raw=event['body'].encode(),
                    headers={'X-Signature': event['signature']})
        request('POST', sessions+'/'+key+'/reconcile', token=admin)
        payment = request('GET', '/api/payments/'+str(session['paymentId']), token=admin)
        check(payment['test'] is True and payment['status']=='COMPLETED'
              and money(payment['amount']) == amount, 'Confirmed test receipt')
        paid += amount
        due = total - paid
        inv = request('GET', '/api/billing/invoices/'+str(invoice['id']), token=admin)
        current = request('GET', '/api/orders/'+str(order['id']), token=admin)
        check(inv['status'] == ('GENERATED' if due else 'PAID'), 'Invoice status')
        check(current['paymentStatus'] == ('PARTIALLY_PAID' if due else 'PAID'), 'Order status')
        ledger = request('GET','/api/payments/invoice/'+str(invoice['id']),token=admin)
        check(len(ledger)==len(rows)+1 and sum(money(p['amount']) for p in ledger
              if p['status']=='COMPLETED' and p['test'])==paid, 'No missing or duplicate credits')
        row = dict(amount=str(amount), received=str(paid), due=str(due),
                   payment=payment['status'], invoice=inv['status'], order=current['paymentStatus'])
        rows.append(row)
        print(row, flush=True)
    path = root/'.local/payment-gateway'/('demo-'+str(order['id'])+'-'+uuid.uuid4().hex[:8]+'.json')
    path.write_text(json.dumps(dict(sandbox=True, real_money=False, total=str(total), receipts=rows),indent=2))
    print('Verified sandbox report:',path)
