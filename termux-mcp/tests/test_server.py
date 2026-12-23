"""Isolated tests for the v19 Termux MCP server. Run with python -m unittest discover."""
from __future__ import annotations

import importlib.util
import json
import os
import tempfile
import threading
import time
import unittest
import urllib.request
import urllib.error
import zipfile
from unittest import mock
from http.server import ThreadingHTTPServer
from pathlib import Path

_TEMP_HOME = tempfile.TemporaryDirectory(prefix="agent-v19-test-home-")
os.environ["HOME"] = _TEMP_HOME.name
os.environ.setdefault("SHELL", "/bin/bash")
_SERVER_PATH = Path(__file__).resolve().parents[1] / "agent" / "server.py"
_SPEC = importlib.util.spec_from_file_location("agent_v19_server_test", _SERVER_PATH)
server = importlib.util.module_from_spec(_SPEC)
assert _SPEC and _SPEC.loader
_SPEC.loader.exec_module(server)


class ServerTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        server.SETTINGS.write_text(json.dumps({"full_access": False}), encoding="utf-8")
        server.SECRETS.write_text(json.dumps({"bearer_token": "test-token", "blender_token": "bridge-token"}), encoding="utf-8")
        os.chmod(server.SETTINGS, 0o600)
        os.chmod(server.SECRETS, 0o600)
        cls.httpd = ThreadingHTTPServer(("127.0.0.1", 0), server.Handler)
        cls.thread = threading.Thread(target=cls.httpd.serve_forever, daemon=True)
        cls.thread.start()
        cls.url = f"http://127.0.0.1:{cls.httpd.server_address[1]}/mcp"

    @classmethod
    def tearDownClass(cls):
        cls.httpd.shutdown()
        cls.httpd.server_close()
        cls.thread.join(timeout=2)
        _TEMP_HOME.cleanup()

    def setUp(self):
        server.SETTINGS.write_text(json.dumps({"full_access": False}), encoding="utf-8")
        for file in server.JOBS.glob("*"):
            if file.is_file():
                file.unlink()

    def request(self, method: str, params: dict | None = None, modern: bool = True, name: str | None = None):
        params = params or {}
        body = {"jsonrpc": "2.0", "id": 1, "method": method, "params": params}
        headers = {"Authorization": "Bearer test-token", "Content-Type": "application/json", "Accept": "application/json"}
        if modern:
            params.setdefault("_meta", {
                "io.modelcontextprotocol/protocolVersion": server.PROTOCOL_CURRENT,
                "io.modelcontextprotocol/clientInfo": {"name": "test", "version": "1"},
                "io.modelcontextprotocol/clientCapabilities": {},
            })
            headers["MCP-Protocol-Version"] = server.PROTOCOL_CURRENT
            headers["Mcp-Method"] = method
            if name is not None:
                headers["Mcp-Name"] = name
            body["params"] = params
        else:
            headers["MCP-Protocol-Version"] = "2025-06-18"
        req = urllib.request.Request(self.url, data=json.dumps(body).encode(), headers=headers, method="POST")
        with urllib.request.urlopen(req, timeout=5) as response:
            return json.loads(response.read().decode())

    def test_full_control_is_off_and_shell_tools_hidden(self):
        self.assertFalse(server.load_settings()["full_access"])
        names = {item["name"] for item in server.TOOLS}
        self.assertNotIn("shell_exec", names)
        result = self.request("tools/list")["result"]
        listed = {tool["name"] for tool in result["tools"]}
        self.assertIn("write_file", listed)
        self.assertNotIn("shell_exec", listed)
        self.assertEqual(result["cacheScope"], "private")
        self.assertGreater(result["ttlMs"], 0)

    def test_full_control_requires_a_real_json_boolean_true(self):
        server.atomic_json(server.SETTINGS, {"full_access": "false"})
        self.assertFalse(server.load_settings()["full_access"])
        server.atomic_json(server.SETTINGS, {"full_access": 1})
        self.assertFalse(server.load_settings()["full_access"])
        server.atomic_json(server.SETTINGS, {"full_access": True})
        self.assertTrue(server.load_settings()["full_access"])

    def test_server_rejects_missing_or_extra_tool_arguments(self):
        with self.assertRaisesRegex(ValueError, "arguments.path is required"):
            server.call_tool("read_file", {})
        with self.assertRaisesRegex(ValueError, "unexpected property"):
            server.call_tool("write_file", {"path": str(Path.home() / "x"), "content": "x", "other": True})

    def test_full_control_is_enforced_at_dispatch_and_exposes_shell_tools_only_after_enable(self):
        with self.assertRaises(PermissionError):
            server.call_tool("shell_exec", {"command": "echo should-not-run"})
        server.atomic_json(server.SETTINGS, {"full_access": True})
        result = self.request("tools/list")["result"]
        listed = {tool["name"] for tool in result["tools"]}
        self.assertIn("shell_exec", listed)
        self.assertIn("start_background_job", listed)
        execution = server.call_tool("shell_exec", {"command": "printf v19-ok"})
        self.assertEqual(execution["exit_code"], 0)
        self.assertIn("v19-ok", execution["output"])

    def test_modern_discovery_and_required_headers(self):
        discovered = self.request("server/discover")["result"]
        self.assertIn(server.PROTOCOL_CURRENT, discovered["protocolVersions"])
        self.assertEqual(discovered["serverInfo"]["version"], server.VERSION)
        self.assertEqual(discovered["cacheScope"], "private")
        body = {"jsonrpc": "2.0", "id": 2, "method": "tools/call", "params": {
            "name": "phone_status", "arguments": {}, "_meta": {
                "io.modelcontextprotocol/protocolVersion": server.PROTOCOL_CURRENT}}}
        req = urllib.request.Request(self.url, data=json.dumps(body).encode(), headers={
            "Authorization": "Bearer test-token", "Content-Type": "application/json",
            "MCP-Protocol-Version": server.PROTOCOL_CURRENT, "Mcp-Method": "tools/call",
            "Mcp-Name": "wrong-name"}, method="POST")
        try:
            with urllib.request.urlopen(req, timeout=5) as response:
                payload = json.loads(response.read().decode())
        except urllib.error.HTTPError as error:
            payload = json.loads(error.read().decode())
            self.assertEqual(error.code, 400)
        self.assertIn("error", payload)

    def test_legacy_2025_initialize_remains_supported(self):
        result = self.request("initialize", {"protocolVersion": "2025-06-18", "capabilities": {},
                                               "clientInfo": {"name": "legacy", "version": "1"}}, modern=False)["result"]
        self.assertEqual(result["protocolVersion"], "2025-06-18")

    def test_model_visible_command_output_masks_both_tokens(self):
        with mock.patch.object(server, "get_secrets", return_value={
                "bearer_token": "long-test-bearer-token-123456",
                "blender_token": "long-test-blender-token-abcdef"}):
            safe = server.redact_sensitive_output(
                "bearer=long-test-bearer-token-123456 bridge=long-test-blender-token-abcdef")
        self.assertNotIn("long-test-bearer-token-123456", safe)
        self.assertNotIn("long-test-blender-token-abcdef", safe)
        self.assertEqual(safe.count("[REDACTED_SECRET]"), 2)

    def test_redaction_masks_json_and_yaml_secret_fields(self):
        sample = '{"api_key": "json-secret-value", "refreshToken": "refresh-secret-value", "safe": "visible"}\npassword: yaml-secret-value\n'
        safe = server.redact_sensitive_output(sample)
        for secret in ("json-secret-value", "refresh-secret-value", "yaml-secret-value"):
            self.assertNotIn(secret, safe)
        self.assertIn("visible", safe)
        self.assertGreaterEqual(safe.count("[REDACTED_SECRET]"), 3)

    def test_write_file_rejects_conflicting_append_and_overwrite(self):
        with self.assertRaisesRegex(ValueError, "mutually exclusive"):
            server.write_file(str(Path.home() / "x.txt"), "x", append=True, overwrite=True)

    def test_redaction_covers_single_userinfo_tokens_query_keys_and_basic_auth(self):
        sample = ("remote=https://ghp_exampletoken@github.com/owner/repo\n"
                  "download=https://host.invalid/file?access_token=secret123&mode=fast\n"
                  "Authorization: Basic dXNlcjpwYXNzd29yZA==\n")
        safe = server.redact_sensitive_output(sample)
        self.assertNotIn("ghp_exampletoken", safe)
        self.assertNotIn("secret123", safe)
        self.assertNotIn("dXNlcjpwYXNzd29yZA==", safe)
        self.assertIn("[REDACTED_CREDENTIALS]", safe)
        self.assertGreaterEqual(safe.count("[REDACTED_SECRET]"), 2)

    def test_tool_dispatch_rejects_invalid_arguments_before_execution(self):
        with self.assertRaisesRegex(ValueError, "does not match"):
            server.call_tool("job_status", {"job_id": "../../etc/passwd"})
        with self.assertRaisesRegex(ValueError, "unexpected property"):
            server.call_tool("phone_status", {"surprise": True})
        with self.assertRaisesRegex(ValueError, "exceeds maxLength"):
            server.validate_tool_arguments("shell_exec", {"command": "x" * 500001})

    def test_read_file_redacts_bearer_tokens_and_credential_urls(self):
        path = Path.home() / "project" / "safe-config.txt"
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(
            "Authorization: Bearer long-test-bearer-token-123456\n"
            "MUSIC_API_KEY=abc123-secret-value\n"
            "origin=https://user:password@example.invalid/repo\n", encoding="utf-8")
        with mock.patch.object(server, "get_secrets", return_value={
                "bearer_token": "long-test-bearer-token-123456", "blender_token": "bridge-token"}):
            content = server.call_tool("read_file", {"path": str(path)})["content"]
        self.assertNotIn("long-test-bearer-token-123456", content)
        self.assertNotIn("abc123-secret-value", content)
        self.assertNotIn("user:password", content)
        self.assertIn("[REDACTED_SECRET]", content)
        self.assertIn("[REDACTED_CREDENTIALS]", content)

    def test_bearer_token_is_required(self):
        req = urllib.request.Request(self.url, data=b'{"jsonrpc":"2.0","id":1,"method":"tools/list","params":{}}',
                                     headers={"Content-Type": "application/json"}, method="POST")
        with self.assertRaises(urllib.error.HTTPError) as error:
            urllib.request.urlopen(req, timeout=5)
        self.assertEqual(error.exception.code, 403)

    def test_file_create_refuses_implicit_overwrite(self):
        path = Path.home() / "project" / "main.py"
        result = server.write_file(str(path), "print('one')")
        self.assertEqual(result["bytes_written"], len("print('one')"))
        with self.assertRaises(FileExistsError):
            server.write_file(str(path), "print('two')")
        server.write_file(str(path), "print('two')", overwrite=True)
        self.assertEqual(path.read_text(encoding="utf-8"), "print('two')")
        self.assertEqual(path.stat().st_mode & 0o777, 0o600)

    def test_private_credentials_and_managed_tool_files_are_blocked(self):
        with self.assertRaises(PermissionError):
            server.read_file(str(server.SECRETS))
        with self.assertRaises(PermissionError):
            server.list_directory(str(server.SECRETS.parent / "agent"))
        with self.assertRaises(PermissionError):
            server.write_file(str(server.SETTINGS), '{"full_access":true}', overwrite=True)
        with self.assertRaises(PermissionError):
            server.write_file(str(server.BASE / "agent" / "server.py"), "tamper", overwrite=True)
        with self.assertRaises(PermissionError):
            server.write_file(str(server.BASE / "projects" / "x"), "managed")
        private = Path.home() / ".ssh"
        private.mkdir(exist_ok=True)
        secret = private / "id_ed25519"
        secret.write_text("private-key-placeholder", encoding="utf-8")
        with self.assertRaises(PermissionError):
            server.read_file(str(secret))
        with self.assertRaises(PermissionError):
            server.list_directory(str(private))
        with self.assertRaises(PermissionError):
            server.read_file(str(Path.home() / ".bashrc"))
        with self.assertRaises(PermissionError):
            server.write_file(str(Path.home() / ".profile"), "# overwrite", overwrite=True)
        with self.assertRaises(PermissionError):
            server.read_file(str(Path.home() / "project" / ".env.production"))
        with self.assertRaises(PermissionError):
            server.read_file(str(Path.home() / "project" / "release-signing.keystore"))
        template = Path.home() / "project" / ".env.example"
        template.write_text("API_URL=https://example.invalid", encoding="utf-8")
        self.assertEqual(server.read_file(str(template))["content"], "API_URL=https://example.invalid")

    def test_search_skips_managed_and_private_directories(self):
        root = Path.home() / "search-root"
        root.mkdir(exist_ok=True)
        (root / "visible-secret-name.txt").write_text("ok", encoding="utf-8")
        private = Path.home() / ".ssh"
        private.mkdir(exist_ok=True)
        (private / "id_ed25519_searchneedle").write_text("secret", encoding="utf-8")
        matches = server.search_files(str(Path.home()), "searchneedle")
        self.assertEqual(matches["matches"], [])

    def test_tool_schemas_have_closed_objects_and_required_properties(self):
        for item in server.TOOLS + server.FULL_TOOLS:
            schema = item["inputSchema"]
            self.assertEqual(schema.get("type"), "object", item["name"])
            self.assertFalse(schema.get("additionalProperties", True), item["name"])
            for required in schema.get("required", []):
                self.assertIn(required, schema.get("properties", {}), item["name"])
            self.assertIn("x-agent-capabilities", item)
            self.assertIn("x-agent-risk", item)

    def test_command_info_does_not_treat_unexecutable_sdk_binary_as_available(self):
        bad_binary = Path.home() / "not-an-executable-binary"
        bad_binary.write_bytes(b"this is not a program")
        os.chmod(bad_binary, 0o700)
        with mock.patch.object(server, "find_tool", return_value=str(bad_binary)):
            result = server.command_info("aapt2")
        self.assertFalse(result["available"])

    def test_delete_symlink_is_refused(self):
        target = Path.home() / "target.txt"
        target.write_text("keep", encoding="utf-8")
        link = Path.home() / "link.txt"
        try:
            link.symlink_to(target)
        except (OSError, NotImplementedError):
            self.skipTest("symlinks are unavailable in this environment")
        with self.assertRaises(PermissionError):
            server.delete_path(str(link))
        self.assertTrue(target.exists())

    def test_path_traversal_outside_termux_home_is_rejected(self):
        with self.assertRaises(PermissionError):
            server.read_file(str(Path.home().parent / "outside.txt"))

    def test_background_job_records_real_exit_code(self):
        result = server.start_job("printf 'job-output'; exit 7")
        job_id = result["job_id"]
        deadline = time.time() + 8
        status = None
        while time.time() < deadline:
            status = server.job_status(job_id)
            if status["exit_code"] is not None:
                break
            time.sleep(0.05)
        self.assertIsNotNone(status)
        self.assertEqual(status["status"], "finished")
        self.assertEqual(status["exit_code"], 7)
        self.assertIn("job-output", server.job_logs(job_id)["output"])

    def test_background_job_preserves_exit_code_when_command_uses_errexit(self):
        result = server.start_job("set -e; false")
        job_id = result["job_id"]
        deadline = time.time() + 8
        status = None
        while time.time() < deadline:
            status = server.job_status(job_id)
            if status["exit_code"] is not None:
                break
            time.sleep(0.05)
        self.assertIsNotNone(status)
        self.assertEqual(status["status"], "finished")
        self.assertEqual(status["exit_code"], 1)

    def test_stop_finished_job_does_not_signal_reused_pid(self):
        result = server.start_job("exit 0")
        job_id = result["job_id"]
        deadline = time.time() + 8
        while time.time() < deadline and not (server.JOBS / f"{job_id}.exit").exists():
            time.sleep(0.05)
        stopped = server.stop_job(job_id)
        self.assertEqual(stopped["status"], "already_finished")
        self.assertEqual(stopped["exit_code"], 0)

    def test_verify_apk_reports_structure_without_claiming_full_verification(self):
        apk = Path.home() / "sample.apk"
        with zipfile.ZipFile(apk, "w") as archive:
            archive.writestr("AndroidManifest.xml", b"manifest")
            archive.writestr("classes.dex", b"dex")
            # Real APKs are larger than the verifier's 1 KB sanity threshold.
            archive.writestr("assets/fixture.bin", b"x" * 2048)
        result = server.verify_apk(str(apk))
        self.assertTrue(result["verified_structure"])
        self.assertFalse(result["fully_verified"])


if __name__ == "__main__":
    unittest.main()
