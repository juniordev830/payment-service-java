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
