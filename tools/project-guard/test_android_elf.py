import importlib.util
from pathlib import Path
import struct
import unittest

spec = importlib.util.spec_from_file_location('guard', Path(__file__).with_name('guard.py'))
guard = importlib.util.module_from_spec(spec)
spec.loader.exec_module(guard)


def elf(align=16384, addr=0x4000, kind=1):
    data = bytearray(64 + 2 * 56)
    data[:6] = b'\x7fELF\x02\x01'
    struct.pack_into('<HH', data, 16, 3, 183)
    struct.pack_into('<Q', data, 32, 64)
    struct.pack_into('<HHH', data, 52, 64, 56, 2)
    struct.pack_into('<IIQQQQQQ', data, 64, kind, 4, 0, 0, 0, 64, 64, 16384)
    struct.pack_into('<IIQQQQQQ', data, 120, kind, 5, 0, addr, 0, 120, 120, align)
    return data


class AndroidPageSizeTests(unittest.TestCase):
    def test_aligned(self):
        self.assertEqual(guard.android_arm64_load_alignment(elf(), 'example.so'), 16384)
        self.assertEqual(guard.android_arm64_load_alignment(elf(65536, 65536), 'example.so'), 16384)

    def test_reject_one_bad_segment(self):
        for data in (elf(4096), elf(0), elf(24576, 24576), elf(addr=4096)):
            with self.assertRaisesRegex(guard.GuardError, '16 KiB'):
                guard.android_arm64_load_alignment(data, 'example.so')

    def test_reject_invalid_headers(self):
        for data in (b'ELF', elf()[:-1], elf(kind=2)):
            with self.assertRaises(guard.GuardError):
                guard.android_arm64_load_alignment(data, 'example.so')
