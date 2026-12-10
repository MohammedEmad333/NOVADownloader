import unittest

from resolved_ffmpeg_version import resolved_version


HEADER = "releaseRuntimeClasspath - Resolved configuration for runtime for variant: release\n"
MODULE = "dev.ffmpegkit-maintained:ffmpeg-kit-full:"


class ResolvedFFmpegVersionTest(unittest.TestCase):
    def test_reads_selected_direct_version(self):
        for prefix in ("+--- ", "\\--- "):
            self.assertEqual(resolved_version(HEADER + prefix + MODULE + "8.1.7\n"), "8.1.7")

    def test_reads_conflict_resolution_not_requested_version(self):
        self.assertEqual(resolved_version(HEADER + "+--- " + MODULE + "8.1.7 -> 8.1.9 (*)\n"), "8.1.9")

    def test_rejects_unresolved_or_unsupported_versions(self):
        for value in ("8.1.7 FAILED", "8.1.9-SNAPSHOT", "8.1.7 -> 8.1.9 FAILED", ""):
            with self.subTest(value=value), self.assertRaises(ValueError):
                resolved_version(HEADER + "\\--- " + MODULE + value + "\n")

    def test_rejects_missing_nested_or_ambiguous_records(self):
        line = "+--- " + MODULE + "8.1.7\n"
        for report in (HEADER, HEADER + "|    " + line, HEADER + line + line,
                       HEADER + HEADER + line, line):
            with self.subTest(report=report), self.assertRaises(ValueError):
                resolved_version(report)
