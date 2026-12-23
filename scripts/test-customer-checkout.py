"""Run only on the persistent local sandbox. Exercise the browser receipt route and JMS polling."""
import http.cookiejar
import json
import re
import time
import uuid
from pathlib import Path
from urllib.request import build_opener, ProxyHandler, HTTPCookieProcessor, Request
from urllib.parse import urlsplit

root = Path(__file__).resolve().parents[1]
cfg = dict(s.split('=',1) for s in (root/'src/test/resources/application-gateway-sandbox.properties').read_text().splitlines() if '=' in s and not s.startswith('#'))
http = build_opener(ProxyHandler({}), HTTPCookieProcessor(http.cookiejar.CookieJar()))
api = 'http://127.0.0.1:8084/api/'
desk = 'payment-gateway/sandbox/desk/'
sessions = 'payment-gateway/sandbox/sessions'
def call(url, body=None, headers=None):
    request=Request(url, data=json.dumps(body).encode() if body is not None else None,
                    headers={'Content-Type':'application/json','Accept':'application/json',**(headers or {})})
    with http.open(request,timeout=15) as response:
        return json.load(response)

auth=call(api+'auth/login',dict(email=cfg['INITIAL_ADMIN_EMAIL'],password=cfg['INITIAL_ADMIN_PASSWORD']))
def jms(path,body=None):
    return call(api+path,body,{'Authorization':'Bearer '+auth['accessToken']})

def create(subtotal,tax):
    customer=jms('customers',dict(name='Checkout Demo',phone='9'+str(uuid.uuid4().int%1000000000).zfill(9),
        email=uuid.uuid4().hex+'@example.test',address='Sandbox only'))
    from sandbox_receipts import order_body
    order=jms('orders',order_body(jms('products?active=true&size=100'),customer,subtotal))
    invoice=jms(desk+'orders/'+str(order['id'])+'/bill',{})
    return order['id'],invoice['id']

session_ids={}
def checkout(order,invoice,amount):
    session=jms(sessions,dict(requestId=str(uuid.uuid4()),orderId=order,invoiceId=invoice,amount=amount))
    url=session['paymentUrl']
    assert session['test'] and urlsplit(url).netloc=='127.0.0.1:8090'
    assert re.fullmatch(r'http://127\.0\.0\.1:8090/sandbox/pay/TST[A-Z0-9]{16}',url)
    session_ids[url]=session['requestId']
    return url

def page(url):
    with http.open(url,timeout=15) as response:
        html=response.read().decode()
    assert 'data:image/svg+xml;base64,' in html and 'upi://pay' not in html
    csrf=re.search(r'name="csrf-token" content="([^"]+)"',html).group(1)
    ref=re.search(r"el\('utr'\).value='([0-9]{12})'",html).group(1)
    return lambda value: call(url+'/receipt',dict(reference=value),{'X-CSRF-TOKEN':csrf}),ref

if __name__=='__main__':
    order,invoice=create(194.08,5.82)
    url=checkout(order,invoice,99.90)
    send,ref=page(url)
    assert call(url+'/progress')['status']=='pending'
    wrong=str((int(ref)+1)%10**12).zfill(12)
    assert send(wrong)['attempts']==2
    assert call(url+'/progress')['status']=='pending'
    assert send(ref)['status']=='paid'
    assert send(ref)['status']=='paid'
    assert call(url+'/progress')['reference']==ref
    print('Test QR, wrong reference, valid reference, retry and receipt verified.',flush=True)
    jms(sessions+'/'+session_ids[url]+'/reconcile',{})
    for _ in range(40):
        entries=jms(desk+'history/'+str(invoice))
        assert len(entries)==1
        if entries[0]['status']=='COMPLETED': break
        time.sleep(4)
    assert entries[0]['status']=='COMPLETED'
    assert jms('orders/'+str(order))['paymentStatus']=='PARTIALLY_PAID'
    print('Automatic JMS partial payment verified without manual confirmation.',flush=True)
    url=checkout(order,invoice,100)
    send,ref=page(url)
    assert send(ref)['status']=='paid'
    jms(sessions+'/'+session_ids[url]+'/reconcile',{})
    for _ in range(40):
        if jms('billing/invoices/'+str(invoice))['status']=='PAID': break
        time.sleep(4)
    assert jms('orders/'+str(order))['paymentStatus']=='PAID'
    assert jms('billing/invoices/'+str(invoice))['status']=='PAID'
    entries=jms(desk+'history/'+str(invoice))
    assert len(entries)==2 and all(r['status']=='COMPLETED' for r in entries)
    print('Two distinct credits. Invoice and order paid.')
