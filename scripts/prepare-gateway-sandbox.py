"""Prepare pinned upstream and private test-only configuration; no live credentials."""
import base64
import secrets
import shutil
import subprocess
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
PRIVATE = ROOT / '.local/payment-gateway'
UPSTREAM = PRIVATE / 'upi-gateway'
REVISION = '1c221cfcd2cad3d638b6ecb34574446ff26bb274'
PHP = '/opt/homebrew/opt/php@8.4/bin/php'

if not Path(PHP).is_file():
    raise SystemExit('Install PHP 8.4 first: brew install php@8.4')
PRIVATE.mkdir(parents=True, exist_ok=True)
PRIVATE.chmod(0o700)
if not UPSTREAM.exists():
    subprocess.run(['git', 'clone', 'https://github.com/mynkdev-21/upi-gateway.git', str(UPSTREAM)], check=True)
    subprocess.run(['git', '-C', str(UPSTREAM), 'checkout', '--detach', REVISION], check=True)
if not (UPSTREAM / 'vendor/autoload.php').is_file():
    raise SystemExit('The pinned runtime needs Composer dependencies. Run composer install in the upstream directory, then retry.')
env = UPSTREAM / '.env'
if not env.exists():
    database = UPSTREAM / 'database/sandbox-acceptance.sqlite'
    database.touch()
    props = {
        'APP_ENV': 'testing', 'APP_NAME': 'JMS-Gateway-Sandbox',
        'APP_KEY': 'base64:' + base64.b64encode(secrets.token_bytes(32)).decode(),
        'APP_DEBUG': 'false', 'APP_URL': 'http://127.0.0.1:8090',
        'DB_CONNECTION': 'sqlite', 'DB_DATABASE': str(database.resolve()),
        'SESSION_DRIVER': 'file', 'SESSION_SECURE_COOKIE': 'false',
        'CACHE_STORE': 'file', 'QUEUE_CONNECTION': 'database',
        'LOG_CHANNEL': 'single', 'LOG_LEVEL': 'warning',
    }
    env.touch(mode=0o600)
    env.write_text('\n'.join(k + '=' + v for k, v in props.items()) + '\n')
# Never overwrite a gateway installation or inspect a developer's JMS secrets.
if not (PRIVATE / 'jms-gateway.properties').exists():
    subprocess.run([PHP, str(ROOT / 'scripts/gateway-sandbox-fixture.php'), 'setup'], check=True, cwd=ROOT)
print('Test-only runtime ready at .local/payment-gateway/. Private settings are ignored by Git.')
print('Use PHP 8.4 to run the local server; no bank/provider credentials are configured.')
