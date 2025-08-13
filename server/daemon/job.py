import dataclasses
import datetime
from enum import Enum
from typing import Optional, Any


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
    started_at: Optional[datetime] = None
    completed_at : Optional[datetime] = None
    args : Optional[dict] = None

    @staticmethod
    def new(cmd: "JobCmd", **kwargs) -> "Job":
        return Job(
            state=JobState.PENDING,
            cmd=cmd,
            queued_at=datetime.datetime.now(),
            args=kwargs,
        )

    @staticmethod
    def from_json_dict(data : dict[str, Any]):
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

        if not obj.state or obj.queued_at is None:
            raise ValueError(f"cannot create job from with invalid json data: {str(data)}")

        return obj

    def get_arg(self, arg: str) -> Any:
        return self.args[arg] if self.args is not None and arg in self.args else None

    def start(self):
        self.started_at = datetime.datetime.now()
        self.state = JobState.IN_PROGRESS

    def done(self):
        self.completed_at = datetime.datetime.now()
        self.state = JobState.DONE

    def fail(self):
        self.state = JobState.FAILED

    def to_json_dict(self) -> dict:
        return {
            "state": self.state.value,
            "cmd": self.cmd.value,
            "queuedAt": self.queued_at.isoformat(),
            "startedAt": self.started_at.isoformat() if self.started_at else None,
            "completedAt": self.completed_at.isoformat() if self.completed_at else None,
            "args": self.args,
        }

class JobCmd(str, Enum):
    Transcribe = "transcribe"
    Summarize = "summarize"