"""Run payment regression against the disposable JMS sandbox only."""
import json
from pathlib import Path
import secrets
import subprocess
import tempfile
from urllib.request import build_opener, ProxyHandler

root = Path(__file__).resolve().parents[1]
cfg = dict(line.split('=', 1) for line in
           (root/'src/test/resources/application-gateway-sandbox.properties').read_text().splitlines()
           if '=' in line and not line.startswith('#'))
url = 'http://127.0.0.1:8081'
with build_opener(ProxyHandler({})).open(url+'/gateway.html', timeout=5) as page:
    if page.geturl() != url+'/gateway.html' or b'SANDBOX' not in page.read().upper():
        raise SystemExit('Start the temporary JMS sandbox on 8081 first.')
run = secrets.token_hex(5)
data = dict(base_url=url, admin_email=cfg['INITIAL_ADMIN_EMAIL'],
            admin_password=cfg['INITIAL_ADMIN_PASSWORD'], staff_email='staff'+run+'@example.test',
            staff_password=secrets.token_hex(10)+'Ab2!', run_id=run,
            customer_phone='9'+str(secrets.randbelow(10**9)).zfill(9))
with tempfile.NamedTemporaryFile(mode='w', suffix='.json') as file:
    json.dump([data], file)
    file.flush()
    result = subprocess.run(['postman','collection','run','postman/collections/payment-regression',
                             '-d',file.name,'--no-report-events','--bail','failure',
                             '--timeout-request','15000'], cwd=root)
    raise SystemExit(result.returncode)
