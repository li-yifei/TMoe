"""Exercise Gradle cache lookup without connecting to a device."""
import runpy
import tempfile
import unittest
from pathlib import Path

cached_jar = runpy.run_path(str(Path(__file__).with_name("verify-device.py")))["cached_jar"]


class CachedJarTest(unittest.TestCase):
    def setUp(self):
        cache = tempfile.TemporaryDirectory()
        self.addCleanup(cache.cleanup)
        self.cache = Path(cache.name)

    def add(self, name, folder):
        path = self.cache / "org.smali" / "dexlib2" / "2.5.2" / folder / name
        path.parent.mkdir(parents=True)
        path.touch()
        return path

    def lookup(self):
        return cached_jar(self.cache, "org.smali", "dexlib2", "2.5.2")

    def test_classifiers_are_ignored(self):
        self.add("dexlib2-2.5.2-sources.jar", "source")
        with self.assertRaisesRegex(RuntimeError, "Resolve"):
            self.lookup()
        self.add("dexlib2-2.5.2-javadoc.jar", "docs")
        binary = self.add("dexlib2-2.5.2.jar", "binary")
        self.assertEqual(self.lookup(), binary)

    def test_ambiguous_binaries_still_fail(self):
        for folder in ("one", "two"):
            self.add("dexlib2-2.5.2.jar", folder)
        with self.assertRaisesRegex(RuntimeError, "Multiple"):
            self.lookup()
