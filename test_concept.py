"""Exercise the installed-style CLI against a disposable home. Run with uv run test_concept.py."""

import json
import os
import subprocess
import tempfile
import unittest
from pathlib import Path
from zipfile import ZipFile


class PublishTest(unittest.TestCase):
    def setUp(self):
        home = tempfile.TemporaryDirectory()
        self.addCleanup(home.cleanup)
        self.home = Path(home.name)
        self.project = self.home / "Poster design"
        self.project.mkdir()
        subprocess.run(["git", "init", "-q", self.project], check=True)
        self.root = self.home / ".local/share/muxmote/concepts"
        self.site = self.project / "preview"
        self.site.mkdir()
        (self.site / "index.html").write_text('<link rel="stylesheet" href="design.css">Hello')
        (self.site / "design.css").write_text("body{background:gold}")

    def publish(self, *args):
        env = dict(os.environ, HOME=str(self.home), UV_CACHE_DIR=subprocess.check_output(["uv", "cache", "dir"], text=True).strip())
        return subprocess.run([Path(__file__).with_name("concept"), "publish", *args], env=env, cwd=self.site, capture_output=True, text=True)

    def test_isolated_pages_and_images(self):
        (self.site / ".secret.json").write_text("private")
        (self.site / "notes.md").write_text("unrelated")
        icon = Path(__file__).parent / "art/icon/muxmote.svg"
        result = self.publish(".", icon, "--title", "Two options")
        self.assertEqual(result.returncode, 0, result.stderr)
        page, image = map(json.loads, (self.root / "index.jsonl").read_text().splitlines())
        self.assertEqual(page["project"], self.project.name)
        self.assertEqual(image["title"], "Two options · 2")
        self.assertNotEqual(page["id"], image["id"])
        for item in (page, image):
            self.assertRegex(item["id"], "^[a-f0-9]{32}$")
            self.assertTrue((self.root / f"{item['id']}.jpg").read_bytes().startswith(b"\xff\xd8"))
        (self.site / "design.css").unlink()
        with ZipFile(self.root / f"{page['id']}.zip") as archive:
            self.assertEqual(set(archive.namelist()), {"index.html", "design.css"})
            self.assertIn(b"gold", archive.read("design.css"))
        with ZipFile(self.root / f"{image['id']}.zip") as archive:
            self.assertIn(b"image.svg", archive.read("index.html"))
            self.assertEqual(archive.read("image.svg"), icon.read_bytes())

    def test_refuses_symlinks_and_repo_roots(self):
        (self.site / "leak.json").symlink_to(self.project / ".git/config")
        self.assertIn("symlink", self.publish(".").stderr)
        (self.project / "index.html").touch()
        self.assertIn("dedicated", self.publish("..").stderr)
        self.assertFalse((self.root / "index.jsonl").exists())


if __name__ == "__main__":
    unittest.main()
