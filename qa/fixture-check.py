"""Decode the live synthetic fixture with host FFmpeg, independently of Android."""
import asyncio
import os
import sys
from pathlib import Path

from aiohttp import ClientSession, web

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "mock"))
from server import application


async def check():
    os.environ["SMARTTV_QA_LIVE"] = "1"
    runner = web.AppRunner(application(), access_log=None)
    await runner.setup()
    try:
        await web.TCPSite(runner, "127.0.0.1", 0).start()
        base = f"http://127.0.0.1:{runner.addresses[0][1]}"
        ffmpeg = await asyncio.create_subprocess_exec("ffmpeg", "-v", "error", "-i", base+"/fixture-media/index.m3u8",
            "-t", "2", "-an", "-f", "framemd5", "-", stdout=asyncio.subprocess.PIPE)
        out, _ = await asyncio.wait_for(ffmpeg.communicate(), 25)
        assert ffmpeg.returncode == 0
        frames = [line.split(b",")[-1].strip() for line in out.splitlines() if not line.startswith(b"#")]
        assert len(set(frames)) >= 10
        async with ClientSession() as c:
            async with c.get(base+"/fixture-status") as r:
                counts = await r.json()
            await asyncio.sleep(3)
            async with c.get(base+"/fixture-status") as r:
                assert await r.json() == counts
        print(f"Host decoder: {len(frames)} frames, {len(set(frames))} distinct frame hashes; {counts}")
    finally:
        await runner.cleanup()


asyncio.run(check())
