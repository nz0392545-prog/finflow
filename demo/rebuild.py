"""From the source root: python demo/rebuild.py [path to FinFlow-Demo/demo/lib]
Requires Python 3.9+, JDK 17+, Node 20+, npm. Only downloads missing dependencies.
"""
import hashlib
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import urllib.request
import zipfile

root = Path(__file__).resolve().parents[1]
web = root/'eladmin-web'
target = root/'demo'/'target'/'FinFlow-Demo'
lib = target/'demo'/'lib'
lib.mkdir(parents=True, exist_ok=True)
cache = Path(sys.argv[1]) if len(sys.argv)>1 else lib
packages = {
    'com.alibaba.fastjson2:fastjson2:2.0.66':'2d865acc55cf64c6db551ad6966f00a3029680f78c4db28b21f90da6758af326',
    'com.h2database:h2:2.2.224':'b9d8f19358ada82a4f6eb5b174c6cfe320a375b5a9cb5a4fe456d623e6e55497',
    'org.springframework:spring-beans:5.3.39':'b6697a5d8facb81aa75e5a46d959d4256da9ce3b40d33f3b5bbd42a8b1ed5722',
    'org.springframework:spring-core:5.3.39':'3a1ddcf05420a9181bd9cacb6062a3edc493e14d555961ad50e1a6360eb1e75f',
    'org.springframework:spring-jcl:5.3.39':'adbe656fc622e2457fefa09529d4b7c1126a3c4ff1c9306907764fcc93f1b725',
    'org.springframework:spring-jdbc:5.3.39':'f314077e4196a4199a1d7b252db644f39fa6541bb7dc6e92bbb9001d6714d7d9',
    'org.springframework:spring-tx:5.3.39':'defdd2e72eb88729e40bc6773c6860d3c52136c46861d27806379562ffc4b21b',
}
for coords, digest in packages.items():
    group, name, version = coords.split(':')
    file = f'{name}-{version}.jar'
    url = 'https://repo.maven.apache.org/maven2/' + group.replace('.','/') + f'/{name}/{version}/{file}'
    if (cache/file).is_file():
        data = (cache/file).read_bytes()
    else:
        with urllib.request.urlopen(url, timeout=45) as res:
            data = res.read()
    if hashlib.sha256(data).hexdigest() != digest:
        raise ValueError(f'Checksum mismatch for {file}')
    (lib/file).write_bytes(data)
vite = web/'node_modules/vite/bin/vite.js'
if not vite.is_file():
    subprocess.run([shutil.which('npm.cmd' if os.name=='nt' else 'npm') or 'npm','ci'],cwd=web,check=True)
subprocess.run(['node',str(vite),'build','--config','finflow.vite.mjs'],cwd=web,check=True)
src = root/'eladmin/eladmin-system/src/main/java/vip/eladmin/system/finflow'
with tempfile.TemporaryDirectory() as scratch:
    compiler = ['javac'] if shutil.which('javac') else ['java','-m','jdk.compiler/com.sun.tools.javac.Main']
    subprocess.run(compiler+['-encoding','UTF-8','-source','8','-target','8','-cp',os.pathsep.join(str(f) for f in lib.glob('*.jar')),
                             '-d',scratch,str(src/'FinFlowService.java'),str(src/'Policy.java'),
                             str(root/'demo/src/LocalDemo.java')],check=True)
    with zipfile.ZipFile(target/'demo/finflow-demo.jar','w',zipfile.ZIP_DEFLATED) as jar:
        for f in Path(scratch).rglob('*.class'):
            jar.write(f,f.relative_to(scratch))
for folder,dest in [('dist','demo/dist'),('launch','.'),('licenses','licenses')]:
    shutil.copytree(root/'demo'/folder,target/dest,dirs_exist_ok=True)
(target/'sql').mkdir(exist_ok=True)
shutil.copy2(root/'sql/finflow.sql',target/'sql')
shutil.copy2(root/'LICENSE',target)
shutil.copy2(web/'node_modules/vue/LICENSE',target/'licenses/Vue-MIT.txt')
print('Demo built in',target)
