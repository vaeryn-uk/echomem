from __future__ import annotations

from typing import Sequence, TypeVar

from pydantic import BaseModel

T = TypeVar("T")


class PaginationMeta(BaseModel):
    start: int
    end: int
    total: int


def paginate(
    data: Sequence[T], *, limit: int, offset: int, total: int
) -> dict[str, object]:
    """Return a standardized pagination response for the given data."""
    start = offset + 1 if len(data) > 0 else offset
    end = offset + len(data)
    meta = PaginationMeta(start=start, end=end, total=total)
    return {"__meta": meta.model_dump(), "data": data}
