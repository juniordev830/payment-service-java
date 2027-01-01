"""Inventory the actual executable and launch it locally with synthetic records."""
import argparse
import hashlib
import io
import json
import os
import re
import secrets
import socket
import statistics
import stat
import subprocess
import tempfile
import time
import urllib.error
import urllib.parse
import urllib.request
import zipfile
from pathlib import Path

NOTICE = re.compile(r'(?:^|/)(?:licen[cs]e|notice|copying|copyright|third[-_ ]?party)[^/]*$', re.I)
LICENSE = re.compile(r'(?:^|/)(?:licen[cs]e|copying)[^/]*$', re.I)


def digest(data):
    return hashlib.sha256(data).hexdigest()


MAX_ARCHIVE_BYTES = 128 * 1024 * 1024
MAX_EXPANDED_BYTES = 512 * 1024 * 1024
MAX_ARCHIVE_ENTRIES = 100_000


def read_archive_snapshot(path):
    # Do not open an uncontrolled device or FIFO. O_NONBLOCK and O_NOFOLLOW,
    # where available, also protect against swaps after the initial check.
    initial = path.lstat()
    if not stat.S_ISREG(initial.st_mode):
        raise ValueError('Archive must be a regular file')
    flags = os.O_RDONLY | getattr(os, 'O_BINARY', 0) | getattr(os, 'O_NONBLOCK', 0) | getattr(os, 'O_NOFOLLOW', 0)
    with os.fdopen(os.open(path, flags), 'rb') as stream:
        opened = os.fstat(stream.fileno())
        if not stat.S_ISREG(opened.st_mode) or (opened.st_dev, opened.st_ino) != (initial.st_dev, initial.st_ino):
            raise ValueError('Archive must be an unchanged regular file')
        if opened.st_size > MAX_ARCHIVE_BYTES:
            raise ValueError('Archive size limit exceeded')
        data = stream.read(MAX_ARCHIVE_BYTES + 1)
        final = os.fstat(stream.fileno())
        if len(data) > MAX_ARCHIVE_BYTES:
            raise ValueError('Archive size limit exceeded')
        if (opened.st_size, opened.st_mtime_ns, opened.st_ctime_ns) != (final.st_size, final.st_mtime_ns, final.st_ctime_ns) or len(data) != opened.st_size:
            raise ValueError('Archive changed during inspection')
    return data


def validate_archive(archive, remaining=MAX_EXPANDED_BYTES):
    entries = archive.infolist()
    if len(entries) > MAX_ARCHIVE_ENTRIES:
        raise ValueError('Archive entry limit exceeded')
    for entry in entries:
        # JAR member names are relative slash-separated paths. Reject ambiguous
        # or special-file metadata even though this inspector never extracts.
        name = entry.orig_filename
        parts = name.removesuffix('/').split('/')
        mode = stat.S_IFMT(entry.external_attr >> 16) if entry.create_system == 3 else 0
        expected = stat.S_IFDIR if entry.is_dir() else stat.S_IFREG
        invalid_path = (not name or any(part in ('', '.', '..') for part in parts)
                        or '\\' in name or ':' in name
                        or any(ord(char) < 32 or ord(char) == 127 for char in name))
        if invalid_path:
            reason = 'invalid relative member path'
        elif mode not in (0, expected):
            reason = f'contradictory or special Unix type ({mode:o}, expected {expected:o})'
        elif entry.is_dir() and entry.file_size != 0:
            reason = 'directory carries data'
        elif entry.flag_bits & 1:
            reason = 'encrypted member'
        else:
            continue
        # Escaped, bounded diagnostics are local-only; summary-mode stays generic.
        raise ValueError(f'Unsafe archive entry: {reason}; member={ascii(name[:160])}')
    expanded = sum(entry.file_size for entry in entries)
    if expanded > min(remaining, MAX_EXPANDED_BYTES):
        raise ValueError('Archive expansion limit exceeded')
    if len({entry.filename for entry in entries}) != len(entries) or archive.testzip():
        raise ValueError('Duplicate or corrupt archive entry')
    return expanded


def inspect(jar, root_license):
    runtime, missing = [], []
    snapshot = read_archive_snapshot(jar)
    with zipfile.ZipFile(io.BytesIO(snapshot)) as outer:
        remaining = MAX_EXPANDED_BYTES - validate_archive(outer)
        manifest = outer.read('META-INF/MANIFEST.MF').decode()
        if 'Main-Class: org.springframework.boot.loader.launch.JarLauncher' not in manifest or 'Start-Class: ' not in manifest:
            raise ValueError('Not an executable Spring Boot JAR')
        if not any(outer.read(path) == root_license for path in
                   ('BOOT-INF/classes/META-INF/LICENSE', 'META-INF/LICENSE') if path in outer.namelist()):
            raise ValueError('Application MIT license missing')
        for entry in sorted(outer.namelist()):
            if not entry.startswith('BOOT-INF/lib/') or not entry.endswith('.jar'):
                continue
            name = entry.removeprefix('BOOT-INF/lib/')
            if not re.fullmatch(r'[A-Za-z0-9_.-]+\.jar', name):
                raise ValueError('Unexpected runtime entry')
            data = outer.read(entry)
            with zipfile.ZipFile(io.BytesIO(data)) as nested:
                remaining -= validate_archive(nested, remaining)
                notices = [{'path': path, 'sha256': digest(nested.read(path))}
                           for path in sorted(nested.namelist())
                           if NOTICE.search(path) and not path.endswith('/')]
                if not any(LICENSE.search(notice['path']) for notice in notices):
                    missing.append(name)
                runtime.append({'jar': name, 'sha256': digest(data), 'notices': notices})
    if not runtime:
        raise ValueError('No runtime dependencies')
    return {'jar': jar.name, 'sha256': digest(snapshot), 'runtime': runtime,
            'missing_embedded_license': missing}


def summarize_inventory(inventory):
    """Share counts without revealing paths, filenames, or hashes."""
    runtime = inventory['runtime']
    missing = len(inventory['missing_embedded_license'])
    return {
        'runtime_dependencies': len(runtime),
        'dependencies_with_embedded_license': len(runtime) - missing,
        'dependencies_missing_embedded_license': missing,
        'embedded_notice_files': sum(len(item['notices']) for item in runtime),
    }


def verify_tomcat_version(runtime):
    expected = {'tomcat-embed-' + module + '-11.0.30.jar'
                for module in ('core', 'el', 'websocket')}
    actual = {item['jar'] for item in runtime if item['jar'].startswith('tomcat-embed-')}
    if actual != expected:
        raise ValueError(f'Expected patched Tomcat modules {sorted(expected)}, found {sorted(actual)}')


def verify_snakeyaml_version(runtime):
    actual = {item['jar'] for item in runtime if item['jar'].startswith('snakeyaml-')}
    if actual != {'snakeyaml-2.7.jar'}:
        raise ValueError(f'Expected SnakeYAML 2.7, found {sorted(actual)}')


def smoke_verified(jar, expected_sha256):
    """Launch only the bytes inventoried, from a private temporary directory."""
    snapshot = read_archive_snapshot(jar)
    if digest(snapshot) != expected_sha256:
        raise ValueError('Archive changed since inventory')
    with tempfile.TemporaryDirectory() as directory:
        staged = Path(directory) / 'verified.jar'
        with staged.open('xb') as stream:
            stream.write(snapshot)
        smoke(staged)


def smoke(jar, *, launch=None):
    # Exercise both mutually exclusive configurations in separate processes/databases.
    for owner_mode in (False, True):
        smoke_mode(jar, launch=launch, owner_mode=owner_mode)


def smoke_mode(jar, *, launch=None, owner_mode=False):
    with tempfile.TemporaryDirectory() as directory:
        with socket.socket() as sock:
            sock.bind(('127.0.0.1', 0))
            port = sock.getsockname()[1]
        names = ('fixture_a', 'fixture_b') if owner_mode else ('PAYMENT_READ_TOKEN', 'PAYMENT_ADMIN_TOKEN')
        tokens = {key: secrets.token_hex(32) for key in names}
        env = {key: os.environ[key] for key in ('PATH', 'JAVA_HOME', 'LANG', 'LC_ALL', 'SystemRoot') if key in os.environ}
        if owner_mode:
            env['PAYMENT_OWNER_TOKENS'] = ','.join(f'{name}:{digest(token.encode("ascii"))}'
                                                   for name, token in tokens.items())
        else:
            env.update(tokens)
        base = f'http://127.0.0.1:{port}/api/pagamentos'
        opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))

        def request(path='', token=None, method='GET', payload=None, key=None):
            headers = {}
            if token:
                headers['Authorization'] = 'Bearer ' + tokens[token]
            if key:
                headers['Idempotency-Key'] = key
            if payload is not None:
                headers['Content-Type'] = 'application/json'
            req = urllib.request.Request(base + path, method=method, headers=headers,
                                         data=None if payload is None else json.dumps(payload).encode())
            try:
                with opener.open(req, timeout=3) as response:
                    raw = response.read()
                    return response.status, json.loads(raw) if raw and 'json' in response.headers.get('Content-Type', '') else raw
            except urllib.error.HTTPError as exc:
                return exc.code, None

        with open(Path(directory) / 'server.log', 'w+b') as log:
            command = launch or ['java', '-jar', str(jar.resolve())]
            child = subprocess.Popen([*command, '--server.address=127.0.0.1',
                                      f'--server.port={port}', '--spring.datasource.url=jdbc:h2:mem:fixture',
                                      '--spring.h2.console.enabled=false',
                                      '--payment.demo.max-records-per-owner=1'], cwd=directory, env=env,
                                     stdout=log, stderr=subprocess.STDOUT)
            try:
                for _ in range(100):
                    if child.poll() is not None:
                        raise RuntimeError('Server exited during startup')
                    try:
                        if request('/status')[0] == 200:
                            break
                    except OSError:
                        pass
                    time.sleep(.2)
                else:
                    raise RuntimeError('Local service did not start')
                assert child.poll() is None
                assert request()[0] == 401
                payload = {'valor': 12.34, 'moeda': 'brl'}
                read, admin = names
                key = 'synthetic-operation'
                if owner_mode:
                    verify_owner_flow(request, read, admin, payload, key)
                else:
                    verify_shared_flow(request, read, admin, payload, key)
                # Explicit malformed or ambiguous filters must not silently broaden results.
                for path in ('?status=', '?page=', '?size=', '?status=PENDENTE&status=APROVADO',
                             '?page=0&%70age=1', '?size=1&size=1', '?status%5B%5D=PENDENTE',
                             '/resumo/moeda?moeda=BRL&status=',
                             '/resumo/moeda?moeda=BRL&moeda=BRL',
                             '?statuz=RECUSADO', '?Status=RECUSADO', '?status%5B0%5D=RECUSADO',
                             '/resumo?status=RECUSADO', '/resumo?moeda=USD',
                             '/resumo/moeda?moeda=BRL&statuz=RECUSADO',
                             '/resumo/moedas?moeda=USD', '/resumo/moedas?status=PENDENTE&page=1'):
                    assert request(path, read)[0] == 400, path
                assert request('?status=APROVADO&page=0&size=1', read)[0] == 200
                # Single-record aggregate, sequential loopback calls; not a production load test.
                for _ in range(3):
                    assert request('/resumo', read)[0] == 200
                durations = []
                for _ in range(20):
                    started = time.perf_counter()
                    assert request('/resumo', read)[0] == 200
                    durations.append((time.perf_counter() - started) * 1000)
                mode = 'owner' if owner_mode else 'shared'
                print(f'Loopback {mode} /resumo, 20 sequential calls: median={statistics.median(durations):.3f} ms '
                      f'p95={sorted(durations)[18]:.3f} ms max={max(durations):.3f} ms')
            finally:
                child.terminate()
                try:
                    child.wait(timeout=10)
                except subprocess.TimeoutExpired:
                    child.kill()
                    child.wait()

            # No credentials, digests or idempotency keys should appear in process logs.
            log.seek(0)
            output = log.read()
            assert b'synthetic-operation' not in output
            for token in tokens.values():
                assert token.encode('ascii') not in output
                assert digest(token.encode('ascii')).encode('ascii') not in output


def verify_shared_flow(request, read, admin, payload, key):
    assert request('/resumo/capacidade', read) == (200, {'limite': 1, 'registros': 0, 'restantes': 1})
    assert request('/resumo/capacidade?status=PENDENTE', read)[0] == 400
    assert request('', read, 'POST', payload, key)[0] == 403
    status, created = request('', admin, 'POST', payload, key)
    assert status == 201 and created['status'] == 'PENDENTE'
    assert request('', admin, 'POST', payload, key) == (200, created)
    assert request('', admin, 'POST', payload)[0] == 507
    assert request('', admin, 'POST', payload, 'fixture-over-limit')[0] == 507
    assert request('', admin, 'POST', dict(payload, valor=13), key)[0] == 409
    assert request('/resumo', read)[1]['total'] == 1
    assert request('/resumo/capacidade', read) == (200, {'limite': 1, 'registros': 1, 'restantes': 0})
    assert request('/resumo/moedas', read) == (200, [
        {'moeda': 'BRL', 'quantidade': 1, 'valorTotalRegistrado': 12.34}])
    assert request('/resumo/moedas?status=APROVADO', read) == (200, [])
    identity = '/' + str(created['id'])
    assert request(identity, read)[1] == created
    status, changed = request(identity + '/status', admin, 'PUT', {'status': 'APROVADO'})
    assert status == 200 and changed['status'] == 'APROVADO'
    assert request('', admin, 'POST', payload, key) == (200, changed)
    assert request('/resumo', read)[1]['total'] == 1
    assert request('/resumo/moedas', read) == (200, [
        {'moeda': 'BRL', 'quantidade': 1, 'valorTotalRegistrado': 12.34}])
    assert request('/resumo/moedas?status=PENDENTE', read) == (200, [])
    assert request('/resumo/capacidade', read) == (200, {'limite': 1, 'registros': 1, 'restantes': 0})
    print('Local launch: authorization, capacity, replay, conflict, transition and total verified on loopback.')


def verify_owner_flow(request, a, b, payload, key):
    assert request('/resumo/capacidade', a) == (200, {'limite': 1, 'registros': 0, 'restantes': 1})
    status, first = request('', a, 'POST', payload, key)
    assert status == 201
    assert request('/resumo/capacidade', a) == (200, {'limite': 1, 'registros': 1, 'restantes': 0})
    assert request('/resumo/capacidade', b) == (200, {'limite': 1, 'registros': 0, 'restantes': 1})
    status, other = request('', b, 'POST', payload, key)
    assert status == 201
    for record in (first, other):
        assert set(record) == {'id', 'valor', 'moeda', 'status', 'criadoEm'}
        assert (1 << 52) <= record['id'] < (1 << 53)
    assert first['id'] != other['id']
    first_path, other_path = '/' + str(first['id']), '/' + str(other['id'])
    assert request(first_path, a) == (200, first)
    assert request(other_path, b) == (200, other)
    assert request(first_path, b)[0] == 404
    assert request(other_path, a)[0] == 404
    assert request(first_path + '/status', b, 'PUT', {'status': 'CANCELADO'})[0] == 404
    assert request('', a, 'POST', payload, key) == (200, first)
    assert request('', a, 'POST', payload)[0] == 507
    assert request('', b, 'POST', payload, 'fixture-over-limit')[0] == 507
    assert request('', b, 'POST', payload, key) == (200, other)
    assert request('', a, 'POST', dict(payload, valor=13), key)[0] == 409
    status, changed = request(first_path + '/status', a, 'PUT', {'status': 'APROVADO'})
    assert status == 200 and changed['id'] == first['id'] and changed['status'] == 'APROVADO'
    assert request('', a, 'POST', payload, key) == (200, changed)
    assert request('?moeda=BRL&status=APROVADO&size=1', a) == (200, [changed])
    assert request('?moeda=BRL&status=APROVADO&size=1', b) == (200, [])
    assert request('/resumo', a)[1]['total'] == 1
    assert request('/resumo', b)[1]['total'] == 1
    assert request('/resumo/moeda?moeda=BRL&status=APROVADO', b)[1]['quantidade'] == 0
    assert request('/resumo/moedas?status=APROVADO', a) == (200, [
        {'moeda': 'BRL', 'quantidade': 1, 'valorTotalRegistrado': 12.34}])
    assert request('/resumo/moedas?status=APROVADO', b) == (200, [])
    print('Local owner launch: opaque receipts, isolated reads/writes/summaries, per-owner capacity and replay verified on loopback.')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('jar', type=Path)
    parser.add_argument('--license', type=Path, default=Path('LICENSE'))
    output = parser.add_mutually_exclusive_group()
    output.add_argument('--smoke', action='store_true')
    output.add_argument('--summary-only', action='store_true',
                        help='Offline inventory counts without names, paths or hashes')
    args = parser.parse_args()
    try:
        inventory = inspect(args.jar, args.license.read_bytes())
        verify_tomcat_version(inventory['runtime'])
        verify_snakeyaml_version(inventory['runtime'])
    except (OSError, ValueError, KeyError, RuntimeError, zipfile.BadZipFile, NotImplementedError):
        if args.summary_only:
            parser.exit(2, 'Inventory validation failed; run detailed inventory locally for diagnostics.\n')
        raise
    report = summarize_inventory(inventory) if args.summary_only else inventory
    print(json.dumps(report, indent=2))
    if args.smoke:
        smoke_verified(args.jar, inventory['sha256'])
