"""S3AssetStore against moto's S3 server (a local stand-in for R2 / S3; no network, no keys)."""

from urllib.parse import parse_qs, urlparse

import httpx
import pytest
import respx

from studio.config import Settings
from studio.storage import make_store
from studio.storage.local import LocalAssetStore
from studio.storage.s3 import S3AssetStore
from studio.storage.tools import check_bucket, upload_data_dir


@pytest.fixture
def store(s3_server, tmp_path) -> S3AssetStore:
    return S3AssetStore(
        "studio-test",
        tmp_path,
        endpoint_url=s3_server,
        region="us-east-1",
        access_key_id="test",
        secret_access_key="test",
        url_expiry_s=600,
    )


async def keys(store: S3AssetStore, prefix: str) -> list[str]:
    page = store.client.list_objects_v2(Bucket=store.bucket, Prefix=prefix)
    return sorted(o["Key"] for o in page.get("Contents", []))


async def test_s3_store_keeps_the_local_key_layout(store):
    rel, size = await store.put("job-a", "1-0", b"abc", "png")
    assert (rel, size) == ("assets/job-a/1-0.png", 3)
    assert await store.put_input("job-a", "photo", b"me", "jpg") == "inputs/job-a/photo.jpg"
    assert await store.put_upload("up-1", b"ref", "webp") == "uploads/up-1.webp"
    head = store.client.head_object(Bucket="studio-test", Key=rel)
    assert head["ContentType"] == "image/png"
    assert store.exists(rel) and not store.exists("assets/job-a/nope.png")


async def test_s3_store_moves_a_downloaded_file_into_the_bucket(store):
    src = store.temp_dir() / "video.download"
    src.write_bytes(b"movie")
    rel, size = await store.put("job-b", "1-0", src, "mp4")
    assert rel == "assets/job-b/1-0.mp4" and size == 5 and not src.exists()
    body = store.client.get_object(Bucket="studio-test", Key=rel)["Body"].read()
    assert body == b"movie"


async def test_s3_store_fetches_inputs_locally_and_releases_them(store):
    rel = await store.put_input("job-c", "photo", b"face", "jpg")
    path = await store.fetch_local(rel, "job-c")
    assert path.read_bytes() == b"face" and path.is_relative_to(store.temp_dir())
    await store.release_local("job-c")
    assert not path.exists()
    with pytest.raises(ValueError):
        await store.fetch_local("../../etc/passwd", "job-c")
    with pytest.raises(NotImplementedError):
        store.local_path(rel)


async def test_s3_store_deletes_paths_jobs_and_inputs(store):
    await store.put("job-d", "1-0", b"a", "png")
    await store.put("job-d", "1-1", b"b", "png")
    await store.put_input("job-d", "photo", b"c", "jpg")
    await store.delete_paths(["assets/job-d/1-0.png"])
    assert await keys(store, "assets/job-d/") == ["assets/job-d/1-1.png"]
    await store.delete_inputs("job-d")
    assert await keys(store, "inputs/job-d/") == []
    await store.put_input("job-d", "photo", b"c", "jpg")
    await store.delete_job("job-d")
    assert await keys(store, "assets/job-d/") == [] and await keys(store, "inputs/job-d/") == []
    await store.delete_paths([])  # no-op


async def test_presigned_urls_serve_the_file_inline(store):
    rel, _ = await store.put("job-e", "1-0", b"pixels", "png")
    url = store.public_url(rel, "image/png", "job-e-0.png")
    q = parse_qs(urlparse(url).query)
    assert q["X-Amz-Expires"] == ["600"] and "X-Amz-Signature" in q
    async with httpx.AsyncClient() as http:
        r = await http.get(url)
    assert r.status_code == 200 and r.content == b"pixels"
    assert r.headers["content-type"] == "image/png"
    assert r.headers["content-disposition"] == 'inline; filename="job-e-0.png"'
    async with httpx.AsyncClient() as http:  # the bucket itself is private
        assert (await http.get(url.split("?")[0])).status_code == 403


async def test_cdn_base_url_is_used_for_assets_and_uploads_but_not_inputs(store):
    store.public_base_url = "https://img.example.com"
    assert store.public_url("assets/j/1-0.png") == "https://img.example.com/assets/j/1-0.png"
    assert store.public_url("uploads/u.webp") == "https://img.example.com/uploads/u.webp"
    assert "X-Amz-Signature" in store.public_url("inputs/j/photo.jpg")


async def test_sweep_temp_clears_leftovers(store):
    (store.temp_dir() / "x.download").write_bytes(b"1")
    (store.temp_dir() / "jobs" / "j").mkdir(parents=True)
    assert store.sweep_temp() == 2 and not list(store.temp_dir().iterdir())


def test_make_store_picks_the_configured_store(tmp_path, s3_server):
    assert isinstance(make_store(Settings(_env_file=None, data_dir=tmp_path)), LocalAssetStore)
    with pytest.raises(RuntimeError, match="S3_BUCKET"):
        make_store(Settings(_env_file=None, data_dir=tmp_path, asset_store="s3"))
    s3 = make_store(
        Settings(
            _env_file=None,
            data_dir=tmp_path,
            asset_store="s3",
            s3_bucket="studio-test",
            s3_endpoint_url=s3_server,
            s3_access_key_id="test",
            s3_secret_access_key="test",
            s3_public_base_url="https://img.example.com/",
        )
    )
    assert isinstance(s3, S3AssetStore) and s3.public_base_url == "https://img.example.com"
    assert (tmp_path / "tmp").is_dir()


async def test_deleting_works_past_one_page_without_v2_listing_or_batch_deletes(store):
    for i in range(5):
        await store.put("job-p", f"1-{i}", b"x", "png")
    calls = []
    events = store.client.meta.events
    events.register("before-call.s3", lambda model, **kw: calls.append(model.name))
    events.register("before-parameter-build.s3.ListObjects", lambda params, **kw: params.update(MaxKeys=2))
    await store.delete_job("job-p")
    assert await keys(store, "assets/job-p/") == []
    assert calls.count("DeleteObject") == 5 and "DeleteObjects" not in calls
    assert calls.count("ListObjects") >= 3


async def test_check_bucket_passes_and_leaves_nothing_behind(store):
    origin = "https://restyle.example.com"
    store.client.put_bucket_cors(
        Bucket=store.bucket,
        CORSConfiguration={
            "CORSRules": [
                {
                    "AllowedOrigins": [origin],
                    "AllowedMethods": ["GET", "HEAD"],
                    "AllowedHeaders": ["x-app-key", "x-device-id", "accept", "authorization"],
                }
            ]
        },
    )
    lines: list[str] = []
    try:
        assert await check_bucket(store, origin, lines.append), lines
    finally:
        store.client.delete_bucket_cors(Bucket=store.bucket)
    assert len(lines) == 6 and all(line.startswith("ok") for line in lines)
    assert await keys(store, "assets/check-") == [] and await keys(store, "inputs/check-") == []


async def test_check_bucket_reports_a_wrong_bucket(store):
    store.bucket = "not-there"
    lines: list[str] = []
    assert not await check_bucket(store, say=lines.append)
    assert len(lines) == 1 and lines[0].startswith("FAIL  write")


@respx.mock
async def test_check_bucket_reports_an_origin_without_a_cors_rule(store):
    respx.options(url__startswith=store.client.meta.endpoint_url).respond(403)
    respx.route().pass_through()
    lines: list[str] = []
    assert not await check_bucket(store, "https://other.example.com", lines.append)
    failed = [line for line in lines if line.startswith("FAIL")]
    assert len(failed) == 1 and "add the CORS rule" in failed[0]


async def test_upload_data_dir_copies_once_and_keeps_the_local_files(store, tmp_path):
    root = tmp_path / "data"
    local = LocalAssetStore(root)
    await local.put("job-u", "1-0", b"pixels", "png")
    await local.put_input("job-u", "photo", b"face", "jpg")
    await local.put_upload("up-u", b"cover", "webp")
    (root / "tmp" / "x.download").write_bytes(b"1")
    (root / "assets" / "job-u" / "1-1.png.abc.part").write_bytes(b"1")

    def quiet(_):
        return None

    dry = upload_data_dir(store, root, dry_run=True, say=quiet)
    assert (dry.uploaded, dry.skipped) == (3, 0) and not store.exists("assets/job-u/1-0.png")
    first = upload_data_dir(store, root, say=quiet)
    assert (first.uploaded, first.skipped, first.bytes, first.failed) == (3, 0, 15, [])
    assert await keys(store, "assets/job-u/") == ["assets/job-u/1-0.png"]
    head = store.client.head_object(Bucket=store.bucket, Key="uploads/up-u.webp")
    assert head["ContentType"] == "image/webp"
    assert local.local_path("inputs/job-u/photo.jpg").is_file()
    again = upload_data_dir(store, root, say=quiet)
    assert (again.uploaded, again.skipped) == (0, 3)


@respx.mock
@pytest.mark.parametrize(("status", "passes"), [(400, True), (403, True), (200, False)])
async def test_check_bucket_wants_unsigned_requests_refused(store, status, passes):
    respx.get(url__regex=r"/inputs/check-[^?]+$").respond(status)
    respx.route().pass_through()
    lines: list[str] = []
    assert await check_bucket(store, say=lines.append) is passes
    failed = [line for line in lines if line.startswith("FAIL")]
    assert len(failed) == (0 if passes else 1) and all("not a refusal" in line for line in failed)
