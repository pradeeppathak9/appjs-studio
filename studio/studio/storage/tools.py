"""`studio storage check | upload`: prove a bucket works, then copy DATA_DIR into it (docs/STORAGE.md)."""

import asyncio
import uuid
from collections.abc import Callable
from dataclasses import dataclass, field
from pathlib import Path

import httpx

from studio.storage.s3 import S3AssetStore

KEPT = ("assets", "inputs", "uploads")
# what restyle-web sends when it follows the API's redirect to the bucket
WEB_HEADERS = "authorization,x-app-key,x-device-id"


async def check_bucket(
    store: S3AssetStore, origin: str | None = None, say: Callable[[str], None] = print
) -> bool:
    """Do what Studio does with a bucket, on a throwaway job's files; True when every step works.

    `origin` is a web app's origin (https://...) whose CORS access is checked too.
    """
    job = f"check-{uuid.uuid4()}"
    key = f"assets/{job}/1-0.png"
    body = b"studio storage check"
    ok = True

    async def step(name: str, run) -> bool:
        nonlocal ok
        try:
            await run()
        except Exception as e:
            ok = False
            say(f"FAIL  {name}: {str(e) or type(e).__name__}")
            return False
        say(f"ok    {name}")
        return True

    def expect(cond: bool, message: str) -> None:
        if not cond:
            raise RuntimeError(message)

    async def write():
        await store.put(job, "1-0", body, "png")
        await store.put_input(job, "photo", body, "jpg")
        expect(await asyncio.to_thread(store.size, key) == len(body), "the stored size is wrong")

    async def read():
        path = await store.fetch_local(key, job)
        expect(path.read_bytes() == body, "the file came back different")

    async def presigned():
        # an input key: those are presigned even with S3_PUBLIC_BASE_URL
        r = await http.get(store.public_url(f"inputs/{job}/photo.jpg", "image/webp", "check.webp"))
        expect(r.status_code == 200 and r.content == body, f"HTTP {r.status_code}: {r.text[:200]}")
        expect(r.headers.get("content-type") == "image/webp", "the content type override was ignored")
        expect("check.webp" in r.headers.get("content-disposition", ""), "the filename was ignored")

    async def private():
        url = store.public_url(f"inputs/{job}/photo.jpg").split("?")[0]
        r = await http.get(url)
        # usually 403, but stores differ
        expect(400 <= r.status_code < 500, f"an unsigned request got HTTP {r.status_code}, not a refusal")

    async def public_base():
        r = await http.get(store.public_url(key))
        expect(r.status_code == 200 and r.content == body, f"HTTP {r.status_code} from S3_PUBLIC_BASE_URL")

    async def cors():
        r = await http.options(
            store.public_url(key),
            headers={
                "Origin": origin,
                "Access-Control-Request-Method": "GET",
                "Access-Control-Request-Headers": WEB_HEADERS,
            },
        )
        allowed = {h.strip().lower() for h in r.headers.get("access-control-allow-headers", "").split(",")}
        expect(
            r.is_success and r.headers.get("access-control-allow-origin") in (origin, "*"),
            f"HTTP {r.status_code}, the origin is not allowed: add the CORS rule",
        )
        # "*" never covers Authorization, but browsers drop that header on the redirect
        missing = set() if "*" in allowed else set(WEB_HEADERS.split(",")) - allowed
        expect(not missing, f"the CORS rule doesn't allow the headers {', '.join(sorted(missing))}")

    async def delete():
        await store.delete_job(job)
        for k in (key, f"inputs/{job}/photo.jpg"):
            expect(not await asyncio.to_thread(store.exists, k), f"{k} is still there")

    async with httpx.AsyncClient(timeout=30) as http:
        if not await step("write", write):
            return False
        try:
            await step("read", read)
            await step("presigned URL", presigned)
            await step("private without a signature", private)
            if store.public_base_url:
                await step("S3_PUBLIC_BASE_URL", public_base)
            if origin:
                await step(f"CORS for {origin}", cors)
        finally:
            await store.release_local(job)
            await step("list and delete", delete)
    return ok


@dataclass
class UploadResult:
    uploaded: int = 0
    skipped: int = 0  # already in the bucket with the same size
    bytes: int = 0
    failed: list[str] = field(default_factory=list)


def upload_data_dir(
    store: S3AssetStore, root: Path, dry_run: bool = False, say: Callable[[str], None] = print
) -> UploadResult:
    """Copy assets/, inputs/ and uploads/ under `root` to the same keys. Local files stay. Safe to repeat."""
    result = UploadResult()
    root = root.resolve()
    for path in sorted(p for sub in KEPT for p in (root / sub).rglob("*")):
        if not path.is_file() or path.suffix == ".part":
            continue
        key = path.relative_to(root).as_posix()
        try:
            size = path.stat().st_size
            if store.size(key) == size:
                result.skipped += 1
                continue
            if not dry_run:
                store.copy_in(key, path)
                if store.size(key) != size:
                    raise RuntimeError("the stored size is wrong")
        except Exception as e:
            result.failed.append(key)
            say(f"FAIL  {key}: {e}")
            continue
        result.uploaded += 1
        result.bytes += size
        say(f"{'would copy' if dry_run else 'copied'}  {key}  ({size} bytes)")
    return result
