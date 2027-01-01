"""Exercise TLS and owner credential replacement against the actual local JAR."""
import argparse
import hashlib
import http.client
import os
from pathlib import Path
import secrets
import socket
import ssl
import subprocess
import tempfile
import time


def fingerprint(token):
    return hashlib.sha256(token.encode('ascii')).hexdigest()


def check_session(jar, root, current, rejected):
    # A separate config tree keeps token material out of command lines and logs.
    config = root / 'mounted' / 'PAYMENT_OWNER_TOKENS'
    replacement = root / 'next'
    replacement.write_text('fixture:' + fingerprint(current), encoding='ascii')
    replacement.chmod(0o600)
    replacement.replace(config)
    trusted = ssl.create_default_context(cafile=str(root / 'cert.pem'))
    trusted.minimum_version = ssl.TLSVersion.TLSv1_2
    with socket.socket() as sock:
        sock.bind(('127.0.0.1', 0))
        port = sock.getsockname()[1]

    def status(path, token=None):
        client = http.client.HTTPSConnection('127.0.0.1', port, context=trusted, timeout=4)
        try:
            headers = {} if token is None else {'Authorization': 'Bearer ' + token}
            client.request('GET', '/api/pagamentos' + path, headers=headers)
            response = client.getresponse()
            response.read()
            return response.status
        finally:
            client.close()

    args = ['java', '-jar', str(jar), '--server.address=127.0.0.1', f'--server.port={port}',
            '--spring.config.import=configtree:./mounted/', '--spring.h2.console.enabled=false',
            '--spring.datasource.url=jdbc:h2:mem:local_tls_fixture', '--server.ssl.enabled=true',
            '--server.ssl.enabled-protocols=TLSv1.2,TLSv1.3',
            '--server.ssl.certificate=file:cert.pem', '--server.ssl.certificate-private-key=file:key.pem']
    env = {key: os.environ[key] for key in ('PATH', 'JAVA_HOME', 'LANG', 'SystemRoot') if key in os.environ}
    with tempfile.TemporaryFile(dir=root) as log:
        child = subprocess.Popen(args, cwd=root, env=env, stdout=log, stderr=subprocess.STDOUT)
        try:
            deadline = time.monotonic() + 60
            while time.monotonic() < deadline:
                if child.poll() is not None:
                    raise RuntimeError('Local HTTPS service exited during startup')
                try:
                    if status('/status') == 200:
                        break
                except ConnectionRefusedError:
                    pass
                time.sleep(.25)
            else:
                raise RuntimeError('Local HTTPS service failed readiness check')
            if status('') != 401 or status('', rejected) != 401 or status('', current) != 200:
                raise RuntimeError('Unexpected owner authorization result')
        finally:
            child.terminate()
            try:
                child.wait(timeout=10)
            except subprocess.TimeoutExpired:
                child.kill()
                child.wait()
            log.seek(0)
            output = log.read()
            for token in (current, rejected):
                if token.encode() in output or fingerprint(token).encode() in output:
                    raise RuntimeError('Credential material appeared in logs')


def verify(jar):
    with tempfile.TemporaryDirectory() as tmp:
        root = Path(tmp)
        (root / 'mounted').mkdir(mode=0o700)
        subprocess.run(['openssl', 'req', '-x509', '-newkey', 'rsa:2048', '-nodes',
                        '-days', '1', '-subj', '/CN=localhost', '-addext', 'subjectAltName=IP:127.0.0.1',
                        '-keyout', 'key.pem', '-out', 'cert.pem'], cwd=root, check=True,
                       stdout=subprocess.DEVNULL, stderr=subprocess.PIPE)
        first, second = secrets.token_hex(32), secrets.token_hex(32)
        check_session(jar.resolve(), root, first, second)
        check_session(jar.resolve(), root, second, first)
    print('OK: loopback HTTPS, certificate verification, mounted configuration, restart and revocation')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('jar', type=Path)
    verify(parser.parse_args().jar)
