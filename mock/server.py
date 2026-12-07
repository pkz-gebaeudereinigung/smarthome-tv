"""Synthetic loopback-only Home Assistant subset. Run with python mock/server.py."""
import base64
import hashlib
import html
import os
import time
import re
import secrets
from pathlib import Path
from urllib.parse import urlencode

from aiohttp import web

MEDIA = Path(__file__).parent / "media"
CLIENT = "http://127.0.0.1:38745/"
REDIRECT = CLIENT + "callback"


def application():
    started = time.monotonic()
    live = os.getenv("SMARTTV_QA_LIVE") == "1"
    counts = dict(manifest=0, segment=0, refresh=0)
    codes = {}
    refresh_tokens = set()
    access_tokens = set()
    routes = web.RouteTableDef()

    @routes.get("/.well-known/oauth-authorization-server")
    async def metadata(request):
        return web.json_response({"code_challenge_methods_supported": ["S256"]})

    @routes.get("/auth/authorize")
    async def authorize(request):
        q = request.query
        if (q.get("client_id") != CLIENT or q.get("redirect_uri") != REDIRECT
                or q.get("code_challenge_method") != "S256" or not q.get("code_challenge") or not q.get("state")):
            raise web.HTTPBadRequest()
        nonce = secrets.token_urlsafe(32)
        codes[nonce] = (q["code_challenge"], q["state"], False)
        return web.Response(text=f'<form method="post"><input type="hidden" name="nonce" value="{html.escape(nonce)}"><button autofocus>Authorize synthetic household</button></form>', content_type="text/html")

    @routes.post("/auth/authorize")
    async def approve(request):
        nonce = (await request.post()).get("nonce")
        if nonce not in codes:
            raise web.HTTPForbidden()
        challenge, state, used = codes.pop(nonce)
        if used:
            raise web.HTTPForbidden()
        code = secrets.token_urlsafe(32)
        codes[code] = (challenge, state, True)
        raise web.HTTPFound(REDIRECT + "?" + urlencode({"state": state, "code": code}))

    @routes.post("/auth/token")
    async def token(request):
        form = await request.post()
        if form.get("client_id") != CLIENT:
            raise web.HTTPForbidden()
        data = {}
        if form.get("grant_type") == "authorization_code":
            challenge, _, approved = codes.pop(form.get("code"), (None, None, False))
            got = base64.urlsafe_b64encode(hashlib.sha256(form.get("code_verifier", "").encode()).digest()).decode().rstrip("=")
            if not approved or got != challenge:
                raise web.HTTPForbidden()
            refresh = secrets.token_urlsafe(32)
            refresh_tokens.add(refresh)
            data["refresh_token"] = refresh
        elif form.get("grant_type") != "refresh_token" or form.get("refresh_token") not in refresh_tokens:
            raise web.HTTPForbidden()
        if form.get("grant_type") == "refresh_token":
            counts["refresh"] += 1
        access = secrets.token_urlsafe(32)
        access_tokens.add(access)
        return web.json_response(dict(data, access_token=access, expires_in=1800, token_type="Bearer"))

    @routes.get("/api/websocket")
    async def websocket(request):
        ws = web.WebSocketResponse()
        await ws.prepare(request)
        await ws.send_json({"type": "auth_required", "ha_version": "2026.10.0"})
        auth = await ws.receive_json()
        if auth.get("type") != "auth" or auth.get("access_token") not in access_tokens:
            await ws.send_json({"type": "auth_invalid"})
            return ws
        await ws.send_json({"type": "auth_ok"})
        async for message in ws:
            if message.type != web.WSMsgType.TEXT:
                break
            cmd = message.json()
            typ = cmd["type"]
            if typ == "get_panels":
                result = {"lovelace": {"component_name": "lovelace", "title": "House"},
                          "settings": {"component_name": "config", "title": "Settings"}}
            elif typ == "auth/current_user":
                result = {"id": "fixture-viewer"}
            elif typ == "lovelace/config" and "url_path" not in cmd:
                result = {"views": [
                    {"title": "Overview", "path": "overview", "cards": [
                        {"type": "entities", "entities": ["sensor.studio"]}, {"type": "custom:fixture-map"}]},
                    {"title": "Restricted", "path": "restricted", "visible": [{"user": "fixture-admin"}]}]}
            elif typ == "get_states":
                result = [{"entity_id": "sensor.studio", "state": "21", "attributes": {"friendly_name": "Studio", "unit_of_measurement": "°C"}},
                          {"entity_id": "camera.test_pattern", "state": "idle", "attributes": {"friendly_name": "Test pattern"}}]
            elif typ == "camera/stream" and cmd.get("entity_id") == "camera.test_pattern" and cmd.get("format") == "hls":
                result = {"url": "/fixture-media/index.m3u8"}
            else:
                await ws.send_json({"id": cmd["id"], "type": "result", "success": False, "error": {"code": "unauthorized"}})
                continue
            await ws.send_json({"id": cmd["id"], "type": "result", "success": True, "result": result})
        return ws

    @routes.get("/api/camera_proxy/camera.test_pattern")
    async def snapshot(request):
        if request.headers.get("Authorization", "").removeprefix("Bearer ") not in access_tokens:
            raise web.HTTPUnauthorized()
        return web.FileResponse(MEDIA / "snapshot.jpg")

    @routes.get("/fixture-status")
    async def fixture_status(request):
        return web.json_response(counts)

    @routes.get("/fixture-media/{name}")
    async def media(request):
        name = request.match_info["name"]
        if live and name == "index.m3u8":
            counts["manifest"] += 1
            first = int(time.monotonic() - started)
            lines = ["#EXTM3U", "#EXT-X-VERSION:3", "#EXT-X-TARGETDURATION:1",
                     f"#EXT-X-MEDIA-SEQUENCE:{first}", f"#EXT-X-DISCONTINUITY-SEQUENCE:{(first+2)//3}"]
            for seq in range(first, first + 5):
                if seq % 3 == 0:
                    lines.append("#EXT-X-DISCONTINUITY")
                lines.extend(["#EXTINF:1.0,", f"live-{seq}.ts"])
            return web.Response(text="\n".join(lines)+"\n", content_type="application/vnd.apple.mpegurl",
                                headers={"Cache-Control": "no-store"})
        if live and (match := re.fullmatch(r"live-([0-9]{1,12})\.ts", name)):
            counts["segment"] += 1
            return web.FileResponse(MEDIA / f"index{int(match[1]) % 3}.ts")
        if name not in {"index.m3u8", "index0.ts", "index1.ts", "index2.ts"}:
            raise web.HTTPNotFound()
        return web.FileResponse(MEDIA / name)

    app = web.Application()
    app.add_routes(routes)
    return app


if __name__ == "__main__":
    web.run_app(application(), host="127.0.0.1", port=18123, access_log=None)
