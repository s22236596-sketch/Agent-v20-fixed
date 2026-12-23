bl_info = {
    "name": "Termux AI Local Bridge",
    "author": "Agent v19",
    "version": (1, 0, 0),
    "blender": (4, 2, 0),
    "location": "View3D > Sidebar > Termux AI",
    "description": "Localhost-only JSON-line bridge for a Termux MCP agent",
    "category": "System",
}

import bpy
import socket
import threading
import queue
import json
import traceback
import io
import contextlib
import time
import hmac

_TOKEN = ""  # Cached on Blender main thread; socket workers never touch bpy.context.
_CLIENT_SLOTS = threading.BoundedSemaphore(4)

_REQUESTS = queue.Queue()
_STOP = threading.Event()
_THREAD = None
_SERVER_SOCKET = None


def _client_loop(conn):
    acquired = _CLIENT_SLOTS.acquire(blocking=False)
    if not acquired:
        try:
            conn.sendall(json.dumps({"ok": False, "error": "Bridge is busy; retry shortly"}).encode() + b"\n")
        except Exception:
            pass
        conn.close()
        return
    try:
        conn.settimeout(190)
        reader = conn.makefile("rb")
        line = reader.readline(1_100_000)
        if not line:
            return
        request = json.loads(line.decode("utf-8"))
        expected = _bridge_token()
        supplied = request.get("token", "")
        if not expected or not isinstance(supplied, str) or not hmac.compare_digest(supplied, expected):
            conn.sendall(json.dumps({"ok": False, "error": "Unauthorized: configure the bridge token in Blender"}).encode() + b"\n")
            return
        if request.get("type") == "ping":
            conn.sendall(json.dumps({"ok": True, "name": "Termux AI Blender Bridge", "port": _port(), "authenticated": True}).encode() + b"\n")
            return
        if request.get("type") != "exec" or not isinstance(request.get("code"), str):
            conn.sendall(json.dumps({"ok": False, "error": "Expected {type: exec, code: ...}"}).encode() + b"\n")
            return
        event = threading.Event()
        result = {}
        _REQUESTS.put((request["code"], event, result))
        if not event.wait(180):
            response = {"ok": False, "error": "Blender main thread did not finish within 180 seconds"}
        else:
            response = result
        conn.sendall(json.dumps(response, ensure_ascii=False).encode("utf-8") + b"\n")
    except Exception as exc:
        try:
            conn.sendall(json.dumps({"ok": False, "error": str(exc)}).encode() + b"\n")
        except Exception:
            pass
    finally:
        try:
            conn.close()
        except Exception:
            pass
        _CLIENT_SLOTS.release()


def _server_loop(host, port):
    global _SERVER_SOCKET
    srv = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    try:
        srv.bind((host, port))
        srv.listen(8)
        srv.settimeout(1.0)
        _SERVER_SOCKET = srv
        while not _STOP.is_set():
            try:
                conn, _addr = srv.accept()
            except socket.timeout:
                continue
            threading.Thread(target=_client_loop, args=(conn,), daemon=True).start()
    except Exception as exc:
        print("Termux AI bridge server error:", exc)
    finally:
        try:
            srv.close()
        except Exception:
            pass
        _SERVER_SOCKET = None


def _drain_requests():
    processed = 0
    while processed < 3:
        try:
            code, event, result = _REQUESTS.get_nowait()
        except queue.Empty:
            break
        output = io.StringIO()
        namespace = {"bpy": bpy, "__name__": "__termux_ai_script__"}
        try:
            with contextlib.redirect_stdout(output), contextlib.redirect_stderr(output):
                exec(compile(code, "<Agent-v19-Blender>", "exec"), namespace, namespace)
            result.update({"ok": True, "stdout": output.getvalue()[-20000:]})
        except Exception:
            result.update({"ok": False, "stdout": output.getvalue()[-20000:], "error": traceback.format_exc()[-12000:]})
        event.set()
        processed += 1
    return 0.05


def _port():
    # The MCP server is configured for this one local bridge endpoint.
    return 8766


def _update_token(self, _context):
    global _TOKEN
    _TOKEN = str(getattr(self, "termux_ai_token", "")).strip()


class TERMAI_Preferences(bpy.types.AddonPreferences):
    # Add-on preferences are stored in Blender's user preferences, not inside
    # each .blend file. Install this script as an add-on to configure the token.
    bl_idname = __name__
    termux_ai_token: bpy.props.StringProperty(
        name="Bridge Token", subtype='PASSWORD', default="", update=_update_token)

    def draw(self, context):
        self.layout.prop(self, "termux_ai_token")
        self.layout.label(text="Get token in Termux: cta blender-token")


def _bridge_token():
    return _TOKEN


def _load_preference_token():
    global _TOKEN
    try:
        addon = bpy.context.preferences.addons.get(__name__)
        _TOKEN = str(addon.preferences.termux_ai_token).strip() if addon else ""
    except Exception:
        _TOKEN = ""


class TERMAI_OT_start(bpy.types.Operator):
    bl_idname = "termai.start_bridge"
    bl_label = "Start Termux Bridge"
    bl_description = "Listen only on 127.0.0.1 so other devices cannot connect directly"

    def execute(self, context):
        global _THREAD
        if _THREAD and _THREAD.is_alive():
            self.report({'INFO'}, "Bridge is already running")
            return {'FINISHED'}
        if not _bridge_token():
            self.report({'ERROR'}, "Set the token in Edit > Preferences > Add-ons > Termux AI Local Bridge first")
            return {'CANCELLED'}
        _STOP.clear()
        _THREAD = threading.Thread(target=_server_loop, args=("127.0.0.1", _port()), daemon=True)
        _THREAD.start()
        self.report({'INFO'}, "Starting localhost bridge on port %s" % _port())
        return {'FINISHED'}


class TERMAI_OT_stop(bpy.types.Operator):
    bl_idname = "termai.stop_bridge"
    bl_label = "Stop Termux Bridge"

    def execute(self, context):
        _STOP.set()
        self.report({'INFO'}, "Bridge stop requested")
        return {'FINISHED'}


class TERMAI_PT_panel(bpy.types.Panel):
    bl_label = "Termux AI Bridge"
    bl_idname = "TERMAI_PT_panel"
    bl_space_type = 'VIEW_3D'
    bl_region_type = 'UI'
    bl_category = "Termux AI"

    def draw(self, context):
        layout = self.layout
        layout.label(text="Local connection only: 127.0.0.1")
        layout.label(text="Bridge port: 8766 (fixed localhost endpoint)")
        addon = context.preferences.addons.get(__name__)
        if addon:
            layout.label(text="Token stored in Blender add-on preferences")
            layout.label(text="Get token in Termux: cta blender-token")
        else:
            layout.label(text="Install/enable as an add-on to configure a private token", icon='ERROR')
        row = layout.row(align=True)
        start = row.row(align=True)
        start.enabled = addon is not None and bool(_bridge_token())
        start.operator("termai.start_bridge", icon='PLAY')
        row.operator("termai.stop_bridge", icon='PAUSE')
        layout.label(text="Termux MCP agent connects to this bridge.")
        layout.label(text="Only use with your own trusted local Agent connection.")


_CLASSES = (TERMAI_Preferences, TERMAI_OT_start, TERMAI_OT_stop, TERMAI_PT_panel)


def register():
    for cls in _CLASSES:
        bpy.utils.register_class(cls)
    _load_preference_token()
    if not bpy.app.timers.is_registered(_drain_requests):
        bpy.app.timers.register(_drain_requests, first_interval=0.1, persistent=True)


def unregister():
    global _TOKEN
    _STOP.set()
    _TOKEN = ""
    if bpy.app.timers.is_registered(_drain_requests):
        bpy.app.timers.unregister(_drain_requests)
    for cls in reversed(_CLASSES):
        try:
            bpy.utils.unregister_class(cls)
        except Exception:
            pass


if __name__ == "__main__":
    register()
