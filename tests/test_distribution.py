import io
import tempfile
import unittest
import zipfile
from pathlib import Path
from scripts.distribution import inspect


def fixture(entries):
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, 'w', compression=zipfile.ZIP_DEFLATED) as z:
        for path, data in entries:
            z.writestr(path, data)
    return buf.getvalue()


class InventoryTests(unittest.TestCase):
    def test_actual_nested_notices_and_missing_are_distinguished(self):
        with tempfile.TemporaryDirectory() as tmp:
            jar = Path(tmp) / 'app.jar'
            license_text = b'fixture root license'
            jar.write_bytes(fixture([
                ('META-INF/MANIFEST.MF', b'Main-Class: org.springframework.boot.loader.launch.JarLauncher\nStart-Class: br.com.joao.pagamentos.App\n'),
                ('BOOT-INF/classes/META-INF/LICENSE', license_text),
                ('BOOT-INF/lib/a.jar', fixture([('META-INF/LICENSE.txt', b'license'), ('META-INF/NOTICE.txt', b'notice')])),
                ('BOOT-INF/lib/b.jar', fixture([('a.class', b'fictional')]))
            ]))
            result = inspect(jar, license_text)
            self.assertEqual(result['runtime'][0]['notices'][0]['path'], 'META-INF/LICENSE.txt')
            self.assertEqual(result['runtime'][0]['notices'][1]['path'], 'META-INF/NOTICE.txt')
            self.assertEqual(result['runtime'][1]['notices'], [])
            self.assertEqual(result['missing_embedded_license'], ['b.jar'])
            with self.assertRaises(ValueError):
                inspect(jar, b'wrong license')

    def test_embedded_tomcat_modules_must_match_patched_release(self):
        from scripts.distribution import verify_tomcat_version
        names = ['tomcat-embed-' + module + '-11.0.30.jar'
                 for module in ('core', 'el', 'websocket')]
        verify_tomcat_version([{'jar': name} for name in names])
        for old in (names[:-1], [name.replace('11.0.30', '11.0.27') for name in names],
                    names + ['tomcat-embed-core-11.0.27.jar']):
            with self.assertRaises(ValueError):
                verify_tomcat_version([{'jar': name} for name in old])

    def test_snakeyaml_matches_reviewed_release(self):
        from scripts.distribution import verify_snakeyaml_version
        verify_snakeyaml_version([{'jar': 'snakeyaml-2.7.jar'}])
        for old in ([], ['snakeyaml-2.5.jar'], ['snakeyaml-2.6.jar'],
                    ['snakeyaml-2.7.jar', 'snakeyaml-2.5.jar']):
            with self.assertRaises(ValueError):
                verify_snakeyaml_version([{'jar': name} for name in old])

    def test_inventory_rejects_oversized_archive_before_unpacking(self):
        from unittest.mock import patch
        with tempfile.TemporaryDirectory() as tmp:
            jar = Path(tmp) / 'app.jar'
            jar.write_bytes(fixture([('large.txt', b'x' * 100)]))
            with patch('scripts.distribution.MAX_ARCHIVE_BYTES', 16):
                with self.assertRaisesRegex(ValueError, 'size limit'):
                    inspect(jar, b'fixture')

    def test_inventory_rejects_oversized_nested_payload_before_crc(self):
        from unittest.mock import patch
        with tempfile.TemporaryDirectory() as tmp:
            jar = Path(tmp) / 'app.jar'
            license_text = b'fixture'
            jar.write_bytes(fixture([
                ('META-INF/MANIFEST.MF', b'Main-Class: org.springframework.boot.loader.launch.JarLauncher\nStart-Class: fixture.App\n'),
                ('META-INF/LICENSE', license_text),
                ('BOOT-INF/lib/a.jar', fixture([('data.txt', b'x' * 10_000)])),
            ]))
            with patch('scripts.distribution.MAX_EXPANDED_BYTES', 1024):
                with self.assertRaisesRegex(ValueError, 'expansion limit'):
                    inspect(jar, license_text)

    def test_inventory_refuses_symlinks(self):
        with tempfile.TemporaryDirectory() as tmp:
            jar = Path(tmp) / 'app.jar'
            jar.write_bytes(b'fictional')
            alias = Path(tmp) / 'alias.jar'
            try:
                alias.symlink_to(jar)
            except (OSError, NotImplementedError):
                self.skipTest('Symbolic links unavailable')
            with self.assertRaisesRegex(ValueError, 'regular file'):
                inspect(alias, b'fixture')

    def test_inventory_limits_cumulative_expansion_across_dependencies(self):
        from unittest.mock import patch
        with tempfile.TemporaryDirectory() as tmp:
            jar = Path(tmp) / 'app.jar'
            nested = fixture([('data.txt', b'x' * 600)])
            jar.write_bytes(fixture([
                ('META-INF/MANIFEST.MF', b'Main-Class: org.springframework.boot.loader.launch.JarLauncher\nStart-Class: fixture.App\n'),
                ('META-INF/LICENSE', b'fixture'),
                ('BOOT-INF/lib/a.jar', nested),
                ('BOOT-INF/lib/b.jar', nested),
            ]))
            with patch('scripts.distribution.MAX_EXPANDED_BYTES', 1400):
                with self.assertRaisesRegex(ValueError, 'expansion limit'):
                    inspect(jar, b'fixture')

    def test_inventory_refuses_fifo_without_opening(self):
        import os
        if not hasattr(os, 'mkfifo'):
            self.skipTest('FIFOs unavailable')
        with tempfile.TemporaryDirectory() as tmp:
            fifo = Path(tmp) / 'fixture.jar'
            os.mkfifo(fifo)
            with self.assertRaisesRegex(ValueError, 'regular file'):
                inspect(fifo, b'fixture')

    def test_cli_inventories_same_fixture_bytes(self):
        import hashlib
        import json
        import subprocess
        import sys
        with tempfile.TemporaryDirectory() as tmp:
            jar = Path(tmp) / 'app.jar'
            license_path = Path(tmp) / 'LICENSE'
            license_path.write_bytes(b'fixture')
            nested = fixture([('META-INF/LICENSE', b'synthetic dependency license')])
            names = ['tomcat-embed-' + m + '-11.0.30.jar' for m in ('core', 'el', 'websocket')]
            names.append('snakeyaml-2.7.jar')
            contents = fixture([
                ('META-INF/MANIFEST.MF', b'Main-Class: org.springframework.boot.loader.launch.JarLauncher\nStart-Class: fixture.App\n'),
                ('META-INF/LICENSE', b'fixture'),
                *((f'BOOT-INF/lib/{name}', nested) for name in names),
            ])
            jar.write_bytes(contents)
            command = [sys.executable, 'scripts/distribution.py', str(jar), '--license', str(license_path)]
            result = subprocess.run(command, capture_output=True, text=True, timeout=10, check=True)
            report = json.loads(result.stdout)
            self.assertEqual(report['sha256'], hashlib.sha256(contents).hexdigest())
            self.assertEqual(len(report['runtime']), 4)
            self.assertEqual(report['missing_embedded_license'], [])
            self.assertEqual(jar.read_bytes(), contents)

    def test_smoke_uses_verified_snapshot_not_original_path(self):
        import hashlib
        from unittest.mock import patch
        from scripts.distribution import smoke_verified
        with tempfile.TemporaryDirectory() as tmp:
            jar = Path(tmp) / 'app.jar'
            contents = b'fictional verified artifact'
            jar.write_bytes(contents)
            expected = hashlib.sha256(contents).hexdigest()

            def check(staged):
                self.assertNotEqual(staged, jar)
                jar.write_bytes(b'changed while launching')
                self.assertEqual(staged.read_bytes(), contents)

            with patch('scripts.distribution.smoke', side_effect=check) as call:
                smoke_verified(jar, expected)
                staged = call.call_args.args[0]
                self.assertFalse(staged.exists())
            self.assertEqual(jar.read_bytes(), b'changed while launching')

    def test_smoke_refuses_archive_changed_since_inventory(self):
        import hashlib
        from unittest.mock import patch
        from scripts.distribution import smoke_verified
        with tempfile.TemporaryDirectory() as tmp:
            jar = Path(tmp) / 'app.jar'
            expected = hashlib.sha256(b'verified').hexdigest()
            jar.write_bytes(b'changed')
            with patch('scripts.distribution.smoke') as call:
                with self.assertRaisesRegex(ValueError, 'changed since inventory'):
                    smoke_verified(jar, expected)
                call.assert_not_called()

    def test_cli_summary_omits_dependency_and_archive_identifiers(self):
        import json
        import subprocess
        import sys
        with tempfile.TemporaryDirectory() as tmp:
            jar = Path(tmp) / 'private-name.jar'
            license_path = Path(tmp) / 'LICENSE'
            license_path.write_bytes(b'fixture')
            licensed = fixture([('META-INF/LICENSE', b'fixture dependency'),
                                ('META-INF/NOTICE', b'notice')])
            missing = fixture([('fixture.class', b'fictional')])
            names = ['tomcat-embed-' + m + '-11.0.30.jar' for m in ('core', 'el', 'websocket')]
            names.append('snakeyaml-2.7.jar')
            entries = [
                ('META-INF/MANIFEST.MF', b'Main-Class: org.springframework.boot.loader.launch.JarLauncher\nStart-Class: fixture.App\n'),
                ('META-INF/LICENSE', b'fixture'),
                *((f'BOOT-INF/lib/{name}', licensed) for name in names),
                ('BOOT-INF/lib/private-dependency.jar', missing),
            ]
            contents = fixture(entries)
            jar.write_bytes(contents)
            command = [sys.executable, 'scripts/distribution.py', str(jar),
                       '--license', str(license_path), '--summary-only']
            result = subprocess.run(command, capture_output=True, text=True, timeout=10, check=True)
            self.assertEqual(json.loads(result.stdout), {
                'runtime_dependencies': 5,
                'dependencies_with_embedded_license': 4,
                'dependencies_missing_embedded_license': 1,
                'embedded_notice_files': 8,
            })
            self.assertNotIn('private', result.stdout)
            self.assertEqual(jar.read_bytes(), contents)
            conflicted = subprocess.run(command + ['--smoke'], capture_output=True, text=True, timeout=10)
            self.assertEqual(conflicted.returncode, 2)
            self.assertEqual(conflicted.stdout, '')
            # Summarization never skips dependency version gates.
            jar.write_bytes(fixture(entries[:-2] + [
                ('BOOT-INF/lib/snakeyaml-2.5.jar', licensed),
                entries[-1],
            ]))
            invalid = subprocess.run(command, capture_output=True, text=True, timeout=10)
            self.assertNotEqual(invalid.returncode, 0)
            self.assertEqual(invalid.stdout, '')
            self.assertEqual(invalid.returncode, 2)
            self.assertNotIn('snakeyaml', invalid.stderr)
            self.assertNotIn(str(jar), invalid.stderr)

    def test_inventory_rejects_unsafe_entries_at_both_archive_levels(self):
        import stat
        manifest = ('META-INF/MANIFEST.MF',
                    b'Main-Class: org.springframework.boot.loader.launch.JarLauncher\nStart-Class: fixture.App\n')
        license_entry = ('META-INF/LICENSE', b'fixture')
        link = zipfile.ZipInfo('linked.txt')
        link.create_system = 3
        link.external_attr = (stat.S_IFLNK | 0o777) << 16
        fifo = zipfile.ZipInfo('fifo.txt')
        fifo.create_system = 3
        fifo.external_attr = (stat.S_IFIFO | 0o600) << 16
        unsafe = ['../escape', '/absolute', 'META-INF/../LICENSE', 'a//b',
                  'a/./b', 'C:/drive', 'a\\b', 'a\nb', link, fifo]
        with tempfile.TemporaryDirectory() as tmp:
            jar = Path(tmp) / 'app.jar'
            for entry in unsafe:
                for nested in (False, True):
                    with self.subTest(entry=str(entry), nested=nested):
                        dependency = [('META-INF/LICENSE', b'dep')]
                        outer = [manifest, license_entry]
                        (dependency if nested else outer).append((entry, b'payload'))
                        outer.append(('BOOT-INF/lib/a.jar', fixture(dependency)))
                        contents = fixture(outer)
                        jar.write_bytes(contents)
                        with self.assertRaisesRegex(ValueError, 'Unsafe archive entry'):
                            inspect(jar, b'fixture')
                        self.assertEqual(jar.read_bytes(), contents)

    def test_inventory_accepts_regular_jar_directories_and_unicode(self):
        import stat
        directory = zipfile.ZipInfo('resources/')
        directory.create_system = 3
        directory.external_attr = (stat.S_IFDIR | 0o755) << 16
        with tempfile.TemporaryDirectory() as tmp:
            jar = Path(tmp) / 'app.jar'
            jar.write_bytes(fixture([
                ('META-INF/MANIFEST.MF', b'Main-Class: org.springframework.boot.loader.launch.JarLauncher\nStart-Class: fixture.App\n'),
                ('META-INF/LICENSE', b'fixture'),
                ('BOOT-INF/lib/a.jar', fixture([
                    (directory, b''), ('resources/café.txt', b'value'),
                    ('META-INF/LICENSE', b'dep'),
                ])),
            ]))
            self.assertEqual(len(inspect(jar, b'fixture')['runtime']), 1)

    def test_ambiguous_metadata_is_refused_before_crc(self):
        from unittest.mock import patch
        from scripts.distribution import validate_archive
        import stat
        directory_file = zipfile.ZipInfo('directory/')
        directory_file.create_system = 3
        directory_file.external_attr = (stat.S_IFREG | 0o644) << 16
        fixtures = [
            fixture([(directory_file, b'')]),
            fixture([('directory/', b'invalid directory payload')]),
            fixture([('badNULname', b'x')]).replace(b'badNULname', b'bad\x00ULname'),
        ]
        encrypted = bytearray(fixture([('file.txt', b'x')]))
        # ZIP flag bits: local header offset 6, central directory offset 8.
        encrypted[encrypted.index(b'PK\x03\x04') + 6] |= 1
        encrypted[encrypted.index(b'PK\x01\x02') + 8] |= 1
        fixtures.append(bytes(encrypted))
        for data in fixtures:
            with self.subTest(data=data[:32]):
                with zipfile.ZipFile(io.BytesIO(data)) as archive:
                    with patch.object(archive, 'testzip') as crc:
                        with self.assertRaisesRegex(ValueError, 'Unsafe archive entry'):
                            validate_archive(archive)
                        crc.assert_not_called()
