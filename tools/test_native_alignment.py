import runpy
import unittest
from pathlib import Path

relro_safe = runpy.run_path(str(Path(__file__).with_name("Verify-CortoNativeAlignment.py")))["relro_safe"]


class NativeRelroTest(unittest.TestCase):
    def test_padding_beyond_load_with_separate_writable_page_is_safe(self):
        relro = {"address": 0x5C40, "memorySize": 0x3C0}
        loads = [
            {"address": 0x5C40, "memorySize": 0x390, "flags": 6},
            {"address": 0x9FD0, "memorySize": 0x10, "flags": 6},
        ]
        self.assertTrue(relro_safe(relro, loads))

    def test_writable_tail_inside_protected_page_is_rejected(self):
        relro = {"address": 0xDFaf0, "memorySize": 0x1510}
        loads = [{"address": 0xDFaf0, "memorySize": 0x4510, "flags": 6}]
        self.assertFalse(relro_safe(relro, loads))

    def test_separate_writable_load_on_same_page_is_also_rejected(self):
        relro = {"address": 0x5C40, "memorySize": 0x3C0}
        loads = [
            {"address": 0x5C40, "memorySize": 0x390, "flags": 6},
            {"address": 0x7000, "memorySize": 0x10, "flags": 6},
        ]
        self.assertFalse(relro_safe(relro, loads))
