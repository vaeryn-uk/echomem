import dataclasses
import datetime
from enum import Enum
from typing import Any


class JobState(str, Enum):
    NOT_APPLICABLE = "not-applicable"
    PENDING = "pending"
    IN_PROGRESS = "in-progress"
    DONE = "done"
    FAILED = "failed"


@dataclasses.dataclass
class Job:
    state: JobState
    cmd: "JobCmd"
    queued_at: datetime
    profile: str
    note: str | None = None
    started_at: datetime.datetime | None = None
    completed_at: datetime.datetime | None = None
    args: dict | None = None

    @staticmethod
    def new(
        cmd: "JobCmd", profile_id: str, note_id: str | None = None, **kwargs
    ) -> "Job":
        return Job(
            state=JobState.PENDING,
            cmd=cmd,
            profile=profile_id,
            note=note_id,
            queued_at=datetime.datetime.now(),
            args=kwargs,
        )

    @staticmethod
    def from_json_dict(data: dict[str, Any]):
        obj = Job.__new__(Job)

        if "state" in data:
            obj.state = JobState(data["state"])
        if "cmd" in data:
            obj.cmd = JobCmd(data["cmd"])
        if "queuedAt" in data and data["queuedAt"] is not None:
            obj.queued_at = datetime.datetime.fromisoformat(data["queuedAt"])
        if "startedAt" in data and data["startedAt"] is not None:
            obj.started_at = datetime.datetime.fromisoformat(data["startedAt"])
        if "completedAt" in data and data["completedAt"] is not None:
            obj.completed_at = datetime.datetime.fromisoformat(data["completedAt"])
        if "args" in data:
            obj.args = data["args"]
        if "profile" in data:
            obj.profile = data["profile"]
        if "note" in data:
            obj.note = data["note"]

        if not obj.state or obj.queued_at is None or obj.profile is None:
            msg = f"cannot create job from with invalid json data: {data!s}"
            raise ValueError(msg)

        return obj

    def get_arg(self, arg: str) -> Any:
        return self.args[arg] if self.args is not None and arg in self.args else None

    def start(self) -> None:
        self.started_at = datetime.datetime.now()
        self.state = JobState.IN_PROGRESS

    def done(self) -> None:
        self.completed_at = datetime.datetime.now()
        self.state = JobState.DONE

    def fail(self) -> None:
        self.state = JobState.FAILED

    def __str__(self) -> str:
        parts = [
            f"{self.cmd.value} ({self.state.value})",
            f"profile={self.profile}",
        ]

        if self.note:
            parts.append(f"note={self.note}")

        parts.append(f"queued={self.queued_at}")

        if self.started_at:
            parts.append(f"started={self.started_at}")

        if self.completed_at:
            parts.append(f"completed={self.completed_at}")

        return ", ".join(parts)

    def to_json_dict(self) -> dict:
        return {
            "state": self.state.value,
            "cmd": self.cmd.value,
            "queuedAt": self.queued_at.isoformat(),
            "startedAt": self.started_at.isoformat() if self.started_at else None,
            "completedAt": self.completed_at.isoformat() if self.completed_at else None,
            "args": self.args,
            "profile": self.profile,
            "note": str(self.note) if self.note else None,
        }

    def subsequent_jobs(self) -> list["Job"]:
        if self.cmd == JobCmd.Transcribe:
            return [Job.new(JobCmd.ExtractThoughts, self.profile, self.note)]

        return []


class JobCmd(str, Enum):
    Transcribe = "transcribe"
    ExtractThoughts = "extract-thoughts"
