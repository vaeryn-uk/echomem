import datetime

from pydantic import BaseModel

from server import llm
from server.llm import ModelOptions

_PROMPT = """
You are an AI assistant called EchoMem. You organize ideas, reminders and other things the user
might want to remember.
 
You will be provided a note provided by the user and you must break down the note into a list of individual thoughts.
Respond in JSON format with the following fields:

* thought - a succinct & accurate description of the thought
* title - a very concise title for the thought, only if it differs from the thought itself.
  This should be a few words in length max, and omit if the thought itself is already small
* todo - true if this is some action that the user should take in the future
* dueDate - if the todo has a concrete date that is needs to be done by. This must be a valid ISO date string (no time).
  Note that some todos may exist without any date, in which case this field should be null.
* tags - a way to group thoughts together. These are themes that carry across multiple thoughts. It's likely
  that a single note will likely share common tags, such as "work" or "orion-project", but not exclusively.
  These will be used for the user to search thoughts in the future. Tags are lower-case with hyphens.

For date calculation, consider that the current date is {date}

When forming thoughts, remember these are going to be presented back to the user that provided the note.
Avoid terms like "the user" or "you" in your responses. It may be that some text given to you does not contain
thoughts worth extracting; it is okay to return nothing.

If the thought has a dueDate, omit date details from the thought text itself.
"""


class ThoughtModel(BaseModel):
    thought: str
    todo: bool
    title: str | None
    dueDate: datetime.date | None
    tags: list[str]


class ThoughtList(BaseModel):
    thoughts: list[ThoughtModel]


def extract_thoughts(text, model_options: ModelOptions) -> ThoughtList:
    prompt = _PROMPT.format(date=datetime.datetime.now().isoformat())
    resp = llm.request(
        text, model_options, instruction=prompt, response_format=ThoughtList
    )

    if not isinstance(resp, ThoughtList):
        msg = f"Invalid LLM response: expected ThoughtList, got {type(resp)}"
        raise RuntimeError(msg)

    return resp
