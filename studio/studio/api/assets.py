import asyncio
from uuid import UUID, uuid4

from fastapi import APIRouter, Depends
from fastapi.responses import FileResponse, RedirectResponse

from studio.auth.service import AppRole, Principal
from studio.deps import AppState, get_state, signed_in
from studio.errors import NotFoundError
from studio.media.gifs import make_gif

router = APIRouter(tags=["jobs"])


def serve_file(state: AppState, rel_path: str, mime_type: str, filename: str):
    if url := state.store.public_url(rel_path, mime_type, filename):
        # a presigned URL (or the CDN's); cache the redirect for less than the URL lives
        ttl = min(300, max(0, state.settings.s3_url_expiry_s - 60))
        return RedirectResponse(url, status_code=307, headers={"Cache-Control": f"private, max-age={ttl}"})
    path = state.store.local_path(rel_path)
    if not path.is_file():
        raise NotFoundError("file is gone")
    return FileResponse(
        path,
        media_type=mime_type,
        filename=filename,
        content_disposition_type="inline",
        headers={"Cache-Control": "private, max-age=3600"},
    )


# Drawing a GIF is a second or two of CPU: not too many at once, so other requests stay quick.
_drawing = asyncio.Semaphore(2)


async def drawn_gif(state: AppState, source: str, effect: str, path: str, keep) -> None:
    """Make sure the GIF of the stored picture `source` is at `path`: drawn the first time and handed to
    `keep`, which stores it there."""
    if await asyncio.to_thread(state.store.exists, path):
        return
    async with _drawing:
        if await asyncio.to_thread(state.store.exists, path):  # another request drew it meanwhile
            return
        tmp = f"gif-{uuid4()}"  # its own temporary folder: the worker clears a job's
        try:
            local = await state.store.fetch_local(source, tmp)
            gif = await asyncio.to_thread(lambda: make_gif(local.read_bytes(), effect))
        except FileNotFoundError as e:
            raise NotFoundError("file is gone") from e
        finally:
            await state.store.release_local(tmp)
        await keep(gif.data)


async def serve_gif(state: AppState, job, effect: str):
    """The job's first picture as a GIF with `effect`, kept with the job's files (and deleted with them)."""
    assets = (await state.repo.assets_for([job.id])).get(job.id, [])
    if job.status != "succeeded" or not assets or not assets[0].mime_type.startswith("image/"):
        raise NotFoundError("this job has no finished picture")
    name = f"{job.attempt}-gif-{effect}"

    async def keep(data: bytes) -> None:
        await state.store.put(str(job.id), name, data, "gif")

    path = f"assets/{job.id}/{name}.gif"
    await drawn_gif(state, assets[0].path, effect, path, keep)
    return serve_file(state, path, "image/gif", f"{job.id}.gif")


@router.get("/v1/assets/{asset_id}", response_class=FileResponse)
async def get_asset(asset_id: UUID, p: Principal = Depends(signed_in), state: AppState = Depends(get_state)):
    found = await state.repo.get_asset(asset_id)
    if not found:
        raise NotFoundError("asset not found")
    asset, job = found
    await state.generations.visible(p, job)
    return serve_file(
        state, asset.path, asset.mime_type, f"{job.id}-{asset.idx}.{asset.path.rsplit('.', 1)[-1]}"
    )


@router.get("/v1/inputs/{input_id}", response_class=FileResponse)
async def get_input(input_id: UUID, p: Principal = Depends(signed_in), state: AppState = Depends(get_state)):
    found = await state.repo.get_input(input_id)
    if not found:
        raise NotFoundError("input not found")
    item, job = found
    role = await state.generations.visible(p, job)
    if item.role != "input" and role < AppRole.editor:
        raise NotFoundError("input not found")
    return serve_file(
        state, item.path, item.mime_type, f"{job.id}-{item.slot}.{item.path.rsplit('.', 1)[-1]}"
    )
