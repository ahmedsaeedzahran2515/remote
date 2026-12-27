import unittest
from build_db import decode_nec_raw, parse_flipper, valid


def ir(proto, a, c, name="X"):
    return f"Filetype: IR signals file\nVersion: 1\n#\nname: {name}\ntype: parsed\nprotocol: {proto}\naddress: {a}\ncommand: {c}\n"


class BuildDbTest(unittest.TestCase):
    def test_irplus_bytes_are_swapped_not_reversed(self):
        self.assertEqual(parse_flipper(ir("NECext", "02 02 00 00", "AF 50 00 00", "POWER"), True), [("POWER", "0x020250AF")])

    def test_normal_files_are_lsb_first(self):
        self.assertEqual(parse_flipper(ir("NEC", "01 00 00 00", "10 00 00 00")), [("X", "0x807F08F7")])
        self.assertEqual(parse_flipper(ir("NECext", "40 40 00 00", "0A F5 00 00")), [("X", "0x020250AF")])

    def test_bad_input_is_skipped(self):
        self.assertEqual(parse_flipper(ir("NEC", "ZZ", "10 00")), [("X", None)])
        self.assertEqual(parse_flipper(ir("NECext", "40 40 00 00", "0A 0A 00 00")), [("X", None)])
        self.assertEqual(parse_flipper(ir("RC5", "01 00", "10 00")), [("X", None)])

    def test_raw(self):
        us = [9000, 4500]
        for i in range(31, -1, -1):
            us += [560, 1690 if 0x10EF708F >> i & 1 else 560]
        self.assertEqual(decode_nec_raw(us + [560]), [0x10, 0xEF, 0x70, 0x8F])
        self.assertIsNone(decode_nec_raw(us[:40]))
        self.assertTrue(valid([1, 2, 3, 0xFC]))


if __name__ == "__main__":
    unittest.main()
