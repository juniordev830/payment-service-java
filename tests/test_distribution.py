import io
import tempfile
import unittest
import zipfile
from pathlib import Path
from scripts.distribution import inspect


def fixture(entries):
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, 'w') as z:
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
