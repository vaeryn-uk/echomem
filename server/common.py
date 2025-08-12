from enum import Enum

class TranscriptionState(str, Enum):
    NOT_APPLICABLE = "not-applicable"
    PENDING = "pending"
    IN_PROGRESS = "in-progress"
    DONE = "done"
    FAILED = "failed"
