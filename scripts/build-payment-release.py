"""Build the committed revision only. Keep local config and stale classes out of the release."""
from pathlib import Path
import hashlib
import os
import shutil
import subprocess
import tempfile
import zipfile

root = Path(__file__).resolve().parents[1]


def git(*args):
    return subprocess.check_output(['git', *args], cwd=root, text=True).strip()


if git('status', '--porcelain', '--untracked-files=no', '--', 'src', '.mvn', 'pom.xml', 'mvnw'):
    raise SystemExit('Commit changes to build inputs before packaging.')
revision = git('rev-parse', 'HEAD')
with tempfile.TemporaryDirectory(prefix='jms-package-') as folder:
    work = Path(folder)
    git('archive', '--format=zip', '-o', str(work/'source.zip'), revision,
        'src', '.mvn', 'mvnw', 'pom.xml')
    with zipfile.ZipFile(work/'source.zip') as archive:
        archive.extractall(work)
    maven = ['mvn'] if os.getenv('JMS_USE_RUNNER_MAVEN') == 'true' else ['sh', './mvnw']
    subprocess.run([*maven, 'verify'], cwd=work, check=True)
    jar, = (work/'target').glob('*.jar')
    with zipfile.ZipFile(jar) as archive:
        paths = set(archive.namelist())
        base = 'BOOT-INF/classes/'
        app = base+'com/myhourly/jewellery/'
        needed = {base+'static/gateway.html', app+'payment/service/OrderPaymentStatusAdapter.class',
                  app+'billing/service/OrderCancelledInvoiceListener.class',
                  app+'payment/gateway/GatewayController.class'}
        blocked = [p for p in paths if p.startswith(('BOOT-INF/lib/h2-',base+'application-'))
                   or p.endswith(('.env','.key','.pem','SandboxLauncher.class',
                                  'order/service/impl/OrderPaymentStatusAdapter.class'))]
        if blocked or needed-paths or archive.testzip():
            raise SystemExit(f'Unexpected release contents {blocked}, missing {needed-paths}')
    dest = root/'target'/'release'/revision[:12]
    dest.mkdir(parents=True, exist_ok=True)
    artifact = dest/jar.name
    shutil.copyfile(jar, artifact)
    digest = hashlib.sha256(artifact.read_bytes()).hexdigest()
    (dest/'SHA256SUMS').write_text(f'{digest}  {jar.name}\n')
    (dest/'REVISION').write_text(revision+'\n')
    print(artifact)
